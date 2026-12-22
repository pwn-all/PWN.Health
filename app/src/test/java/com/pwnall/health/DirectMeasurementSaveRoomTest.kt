package com.pwnall.health

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * A device sync is repeated, and the journal must not grow with each repetition: a glucose meter
 * answers every sync with its whole memory, and a ring's snapshot can be saved twice. Run on Room
 * over SQLite, through [saveGlucoseTransfer] and [saveDirectBleStepSync], the two writes the
 * devices page makes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class DirectMeasurementSaveRoomTest {
    private lateinit var db: StepsDb
    private val zone = TimeZone.getDefault()

    @Before
    fun open() {
        // A believed meter record is dated in the phone's zone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    }

    @After
    fun close() {
        db.close()
        TimeZone.setDefault(zone)
    }

    private suspend fun measurementRows() = db.dao().journalAround(KIND_MEASUREMENT, 0L, Long.MAX_VALUE)

    private fun reading(sequence: Int, minute: Int, mmolL: Double, clockSet: Boolean = true) = GlucoseRecord(
        GlucoseMeasurement(
            sequenceNumber = sequence,
            baseTime = LocalDateTime.of(2026, 9, 4, 10, minute),
            concentration = mmolL / 1_000.0,
            concentrationUnit = GlucoseConcentrationUnit.MOLES_PER_LITER,
            type = 1,
            sampleLocation = 1,
            deviceClockSet = clockSet,
        ),
        context = null,
    )

    private suspend fun save(records: List<GlucoseRecord>) =
        db.saveGlucoseTransfer(records, title = "Glucose", deviceName = "Meter", sourceId = "BLE_0123456789abcdef")

    @Test
    fun aMeterSendingItsWholeMemoryAgainWritesNothingTheSecondTime() = runBlocking {
        val memory = listOf(reading(7, minute = 7, mmolL = 5.5), reading(8, minute = 40, mmolL = 6.1))

        assertEquals(2, save(memory))
        assertEquals(0, save(memory))
        assertEquals(2, measurementRows().size)
    }

    /**
     * A meter running fast: its newest record is disbelieved by a sync a minute after the test and
     * dated by the phone, believed by the next sync and dated by the meter. Two payloads and two
     * times, one record; the batch save alone would write it twice.
     */
    @Test
    fun aRecordWhoseClockWasJudgedAgainBetweenSyncsIsSavedOnce() = runBlocking {
        assertEquals(1, save(listOf(reading(7, minute = 7, mmolL = 5.5, clockSet = false))))
        assertEquals(0, save(listOf(reading(7, minute = 7, mmolL = 5.5, clockSet = true))))
        assertEquals(1, measurementRows().size)
    }

    /** After a reinstall the reading comes back from Health Connect: no source, one figure. */
    @Test
    fun aReadingRestoredFromHealthConnectIsNotSavedAgainByTheMeter() = runBlocking {
        db.dao().insertJournalEntries(
            listOf(
                JournalEntry(
                    day = "2026-09-04",
                    occurredAt = LocalDateTime.of(2026, 9, 4, 10, 7).toInstant(ZoneOffset.UTC).toEpochMilli(),
                    kind = KIND_MEASUREMENT,
                    title = "Glucose",
                    calories = 0.0,
                    measurementPayloadJson = """{"concentrationMmolL":5.5}""",
                ),
            ),
        )

        assertEquals(0, save(listOf(reading(7, minute = 7, mmolL = 5.5))))
        // Another figure at that minute is another reading.
        assertEquals(1, save(listOf(reading(9, minute = 7, mmolL = 7.2))))
    }

    /** A reading deleted here is not written back by the meter's next sync, however its clock is judged. */
    @Test
    fun aDeletedReadingIsNotWrittenBackByTheNextSync() = runBlocking {
        assertEquals(1, save(listOf(reading(7, minute = 7, mmolL = 5.5))))
        db.deleteJournalEvent(measurementRows().single().id)

        assertEquals(0, save(listOf(reading(7, minute = 7, mmolL = 5.5))))
        assertEquals(0, save(listOf(reading(7, minute = 7, mmolL = 5.5, clockSet = false))))
        assertEquals(1, save(listOf(reading(8, minute = 9, mmolL = 5.5))))
    }

    /** Dated by the sync, two records of one value are two readings: the moment is not theirs. */
    @Test
    fun twoRecordsOfOneValueFromAMeterWithoutAClockAreBothSaved() = runBlocking {
        val memory =
            listOf(reading(7, minute = 7, mmolL = 5.5, clockSet = false), reading(8, 40, 5.5, clockSet = false))

        assertEquals(2, save(memory))
        assertEquals(0, save(memory))
    }

    /** A composition that carries no weight is known by its body fat, and one with another is another. */
    @Test
    fun aCompositionWithoutAWeightIsKnownByItsBodyFat() {
        val composition = JournalEntry(
            day = "2026-09-04",
            occurredAt = 1_788_000_000_000L,
            kind = KIND_MEASUREMENT,
            title = "Body composition",
            calories = 0.0,
            bodyFatPercent = 20.5,
            measurementSource = "BLUETOOTH_BCS",
        )
        assertTrue(sameDirectReading(composition, composition))
        assertFalse(sameDirectReading(composition.copy(bodyFatPercent = 22.0), composition))
        // A weight restored from Health Connect, without the fat, is still the weighing it came from.
        val weighed = composition.copy(measurementWeightKg = 80.4)
        assertTrue(sameDirectReading(weighed.copy(bodyFatPercent = null, measurementSource = null), weighed))
    }

    /**
     * The watch's pulse is the average of its ten minutes: deleted here, a second sync inside them
     * does not write it back, though the day's steps are still taken. A meter's record is told from
     * another meter's at the same number and clock by its figure.
     */
    @Test
    fun aDeletedWatchPulseIsNotWrittenBackByTheNextSync() = runBlocking {
        val steps = DirectBleDaySteps(sourceId = "BLE_0123456789abcdef", day = "2026-09-04", steps = 4_000)
        val pulse = JournalEntry(
            day = "2026-09-04",
            occurredAt = 1_788_000_000_000L,
            kind = KIND_MEASUREMENT,
            title = "Heart rate",
            calories = 0.0,
            measurementHeartRateBpm = 72,
            measurementSource = "BLUETOOTH_BANGLEJS",
            measurementPayloadJson = """{"schema":1,"watch":"BLE_0123456789abcdef","tenMinutes":2980000,"bpm":72}""",
        )
        db.saveDirectBleStepSync(listOf(steps), pulse)
        db.deleteJournalEvent(measurementRows().single().id)

        db.saveDirectBleStepSync(listOf(steps.copy(steps = 4_200)), pulse.copy(occurredAt = pulse.occurredAt + 120_000))

        assertEquals(emptyList<JournalEntry>(), measurementRows())
        assertEquals(listOf(4_200L), db.dao().allDirectBleDays().map { it.steps })
        val record = """{"sequenceNumber":1,"baseTime":"2000-01-01T00:00","concentration":0.0055}"""
        val meter = pulse.copy(measurementSource = "BLUETOOTH_GLS", measurementPayloadJson = record)
        assertFalse(
            meter.deviceReadingTombstoneKeys() ==
                meter.copy(measurementPayloadJson = record.replace("0.0055", "0.008")).deviceReadingTombstoneKeys(),
        )
    }

    /**
     * After a reinstall the reading comes back from Health Connect without the device's name. Deleted
     * then, it stays deleted: the meter's next sync does not write it back, and a scale's weighing
     * of that second is named alike whoever brought it.
     */
    @Test
    fun aRestoredReadingDeletedHereIsNotWrittenBackByTheDevice() = runBlocking {
        val at = LocalDateTime.of(2026, 9, 4, 10, 7).toInstant(ZoneOffset.UTC).toEpochMilli()
        val restored = JournalEntry(
            day = "2026-09-04",
            occurredAt = at,
            kind = KIND_MEASUREMENT,
            title = "Glucose",
            calories = 0.0,
            measurementPayloadJson = """{"concentrationMmolL":5.5}""",
        )
        db.dao().insertJournalEntries(listOf(restored))
        db.deleteJournalEvent(measurementRows().single().id)

        assertEquals(0, save(listOf(reading(7, minute = 7, mmolL = 5.5))))
        val weighed = restored.copy(measurementPayloadJson = null, measurementWeightKg = 70.0)
        assertTrue(
            weighed.deviceReadingTombstoneKeys().single() in
                weighed.copy(occurredAt = at + 400, measurementSource = "BLUETOOTH_SCALE").deviceReadingTombstoneKeys(),
        )
    }

    /**
     * Health Connect keeps a weighing's body fat as a record of its own and brings it back on its
     * own: the deleted weighing names each figure it held, and a device's marker another phone left
     * goes once the reading is live here.
     */
    @Test
    fun aDeletedReadingNamesEveryFigureAndALiveRowTakesItsMarkerBack() = runBlocking {
        val at = LocalDateTime.of(2026, 9, 4, 8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val composition = JournalEntry(
            day = "2026-09-04",
            occurredAt = at,
            kind = KIND_MEASUREMENT,
            title = "Body composition",
            calories = 0.0,
            measurementWeightKg = 80.4,
            bodyFatPercent = 20.5,
            measurementSource = "BLUETOOTH_BCS",
        )
        val bodyFatBack = composition.copy(measurementWeightKg = null, measurementSource = null)
        assertTrue(bodyFatBack.deviceReadingTombstoneKeys().single() in composition.deviceReadingTombstoneKeys())

        db.dao().insertJournalEntries(listOf(bodyFatBack))
        db.dao().saveTombstone(JournalTombstone(composition.deviceReadingTombstoneKeys().first(), 1L))
        db.dao().saveTombstone(JournalTombstone(bodyFatBack.deviceReadingTombstoneKeys().single(), 1L))
        db.dao().dropTombstonesOfLiveRows()

        assertEquals(
            listOf(composition.deviceReadingTombstoneKeys().first()),
            db.dao().allTombstones().map { it.recordKey },
        )
    }

    /** A ring's history that came back short of a day already saved lowers nothing; a longer one raises it. */
    @Test
    fun aRingHistoryThatCameBackShortLowersNoDay() = runBlocking {
        val day = DirectBleDaySteps(sourceId = "COLMI_0123456789abcdef", day = "2026-09-04", steps = 8_412)
        db.saveDirectBleStepSync(listOf(day), null)

        db.saveDirectBleStepSync(listOf(day.copy(steps = 100)), null)
        assertEquals(listOf(8_412L), db.dao().allDirectBleDays().map { it.steps })
        db.saveDirectBleStepSync(listOf(day.copy(steps = 9_000)), null)
        assertEquals(listOf(9_000L), db.dao().allDirectBleDays().map { it.steps })
    }

    @Test
    fun aRingSnapshotSavedTwiceKeepsOneJournalRow() = runBlocking {
        val syncedAt = LocalDateTime.of(2026, 9, 4, 21, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val day = DirectBleDaySteps(sourceId = "COLMI_0123456789abcdef", day = "2026-09-04", steps = 8_412)
        val entry = JournalEntry(
            day = "2026-09-04",
            occurredAt = syncedAt,
            kind = KIND_MEASUREMENT,
            title = "Ring history",
            calories = 0.0,
            measurementSource = "BLUETOOTH_COLMI",
            measurementPayloadJson = """{"schema":1,"syncedAt":$syncedAt,"steps":8412}""",
            note = "COLMI R02",
        )

        db.saveDirectBleStepSync(listOf(day), entry)
        db.saveDirectBleStepSync(listOf(day), entry)

        assertEquals(1, measurementRows().size)
    }
}

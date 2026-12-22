package com.pwnall.health

import android.content.Context
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.units.Mass
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.ZoneOffset

/**
 * Another app's records read whole from a Health Connect that answers from a script: a record written
 * again under a new id — the store on a new phone, or the app put back — is the row its old id left,
 * one for one; and a workout deleted here is not filed again from the copy a second app published.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RecordsUnderNewIdsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("health_sync", Context.MODE_PRIVATE)
    private val now: Instant = Instant.parse("2026-11-01T12:00:00Z")
    private val at: Instant = Instant.parse("2026-10-30T07:00:00Z")
    private lateinit var db: StepsDb
    private var page: List<Record> = emptyList()

    private val client = Proxy.newProxyInstance(
        HealthConnectClient::class.java.classLoader,
        arrayOf(HealthConnectClient::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getChangesToken" -> "token"

            "readRecords" -> ReadRecordsResponse::class.java.constructors.single { it.parameterCount == 2 }
                .newInstance(page, null)

            else -> throw AssertionError("unexpected call: ${method.name}")
        }
    } as HealthConnectClient

    private fun metadata(app: String, id: String) = Metadata::class.java.constructors.single { it.parameterCount == 7 }
        .newInstance(0, id, DataOrigin(app), at, null, 0L, null) as Metadata

    private fun weighing(id: String) =
        WeightRecord(
            time = at,
            zoneOffset = ZoneOffset.UTC,
            weight = Mass.kilograms(70.0),
            metadata = metadata(SCALE, id),
        )

    private fun ride(app: String, id: String) = ExerciseSessionRecord(
        startTime = at,
        startZoneOffset = ZoneOffset.UTC,
        endTime = at.plusSeconds(3_600),
        endZoneOffset = ZoneOffset.UTC,
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        metadata = metadata(app, id),
    )

    private fun row(marker: String) = JournalEntry(
        day = "2026-10-30",
        occurredAt = at.toEpochMilli(),
        kind = KIND_MEASUREMENT,
        title = "Weight",
        calories = 0.0,
        measurementWeightKg = 70.0,
        measurementSource = "HEALTH_CONNECT",
        healthConnectRecordKey = marker,
    )

    @Before
    fun open() {
        prefs.edit(commit = true) { clear() }
        db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    private suspend fun readWeighings() = HealthImport(context, db, client, now).read(WeightRecord::class) {
            record,
            marker,
        ->
        row(marker).copy(occurredAt = record.time.toEpochMilli(), measurementWeightKg = record.weight.inKilograms)
    }

    private suspend fun readRides() = HealthImport(context, db, client, now).read(ExerciseSessionRecord::class) {
            record,
            marker,
        ->
        JournalEntry(
            day = "2026-10-30",
            occurredAt = record.endTime.toEpochMilli(),
            kind = KIND_ACTIVITY,
            title = "Ride",
            calories = 300.0,
            durationMinutes = 60.0,
            measurementSource = "HEALTH_CONNECT",
            healthConnectRecordKey = marker,
        )
    }

    private suspend fun markers() = db.dao().allJournal().map { it.healthConnectRecordKey }.sortedBy { it }

    /** The scale's weighing written again under a new id is the row its old id left: one row, renamed. */
    @Test
    fun aRecordWrittenAgainUnderANewIdIsTheRowItsOldIdLeft() = runBlocking {
        db.dao().insertJournalEntries(listOf(row("$PREFIX$SCALE:old-1")))
        page = listOf(weighing("new-1"))

        readWeighings()

        assertEquals(listOf("$PREFIX$SCALE:new-1"), markers())
    }

    /** One for one: a record whose old id still stands in the read is not anybody's replacement. */
    @Test
    fun aSecondRecordAlikeIsASecondRow() = runBlocking {
        db.dao().insertJournalEntries(listOf(row("$PREFIX$SCALE:old-1")))
        page = listOf(weighing("old-1"), weighing("new-1"))

        readWeighings()

        assertEquals(listOf("$PREFIX$SCALE:new-1", "$PREFIX$SCALE:old-1"), markers())
    }

    /** A row a person corrected keeps what they wrote, under the record's new id. */
    @Test
    fun aCorrectedRowKeepsWhatWasWrittenInIt() = runBlocking {
        db.dao().insertJournalEntries(listOf(row("$PREFIX$SCALE:old-1").copy(note = "after the run", editedAt = 1L)))
        page = listOf(weighing("new-1"))

        readWeighings()

        val kept = db.dao().allJournal().single()
        assertEquals("$PREFIX$SCALE:new-1", kept.healthConnectRecordKey)
        assertEquals("after the run", kept.note)
    }

    /** A ride deleted here leaves its span, and the copy a second app published of it is not filed again. */
    @Test
    fun aDeletedRideIsNotFiledAgainFromAnotherAppsCopy() = runBlocking {
        page = listOf(ride(WATCH, "w-1"))
        readRides()
        db.deleteJournalEvent(db.dao().allJournal().single().id)
        // Read whole again, as an update or a forgotten token has it read.
        prefs.edit(commit = true) { clear() }

        page = listOf(ride(WATCH, "w-1"), ride(SERVICE, "s-1"))
        readRides()

        assertEquals(emptyList<String?>(), markers())
    }

    private companion object {
        const val PREFIX = HEALTH_IMPORT_MARKER_PREFIX
        const val SCALE = "com.example.scale"
        const val WATCH = "com.example.watch"
        const val SERVICE = "com.example.service"
    }
}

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
import java.io.ByteArrayOutputStream

/**
 * A backup restored onto a journal Health Connect has already filled — after a reinstall, the rows it
 * adopted back cut down to what it carries; or rows under an older spelling of their marker — merges
 * into one row for one event, and never overwrites a row somebody wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RestoreMeetsHealthConnectTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var source: StepsDb
    private lateinit var target: StepsDb

    @Before
    fun open() {
        source = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        target = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    }

    @After
    fun close() {
        source.close()
        target.close()
    }

    private suspend fun exported(): ByteArray =
        ByteArrayOutputStream().also { LocalBackup.export(source, it, null, null, null, SOURCE) }.toByteArray()

    private suspend fun StepsDb.restore(bytes: ByteArray, install: String) =
        LocalBackup.import(this, bytes.inputStream(), null, null, null, install)

    /**
     * A reinstall's first exchange adopts the rows it published back, cut down to what Health Connect
     * carries; the backup restored after it completes them instead of putting a fuller twin beside
     * each. A meal gets its portion, catalogue pointer and note back, a workout its sets, and a period
     * adopted at midnight stays one start. A row corrected since is left as corrected.
     */
    @Test
    fun aRestoreCompletesWhatAReinstallAdoptedRatherThanTwinningIt() = runBlocking {
        val meal = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_EAT,
            title = "Cappuccino",
            subtitle = "Cafe",
            calories = 120.0,
            servingG = 250.0,
            foodSource = "catalog:cappuccino",
            note = "oat milk",
        )
        val workout = JournalEntry(
            day = DAY,
            occurredAt = AT + 60 * MINUTE,
            kind = KIND_ACTIVITY,
            title = "Bench press",
            calories = 50.0,
            durationMinutes = 30.0,
            measurementPayloadJson = """{"sets":[{"reps":5,"kg":80.0}]}""",
        )
        val period =
            JournalEntry(day = DAY, occurredAt = AT + 2 * MINUTE, kind = KIND_CYCLE, title = "Period", calories = 0.0)
        val walk =
            JournalEntry(
                day = DAY,
                occurredAt = AT + 5 * MINUTE,
                kind = KIND_EAT,
                title = "Tea",
                calories = 2.0,
                note = "green",
            )
        source.dao().insertJournalEntries(listOf(meal, workout, period, walk))
        target.dao().insertJournalEntries(
            listOf(
                meal.copy(subtitle = "", servingG = 0.0, foodSource = null, note = ""),
                workout.copy(measurementPayloadJson = null),
                period.copy(occurredAt = AT - 10 * 60 * MINUTE),
                walk.copy(note = "", editedAt = AT + DAY_MS),
            ),
        )

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        assertEquals(4, rows.size)
        val cup = rows.single { it.kind == KIND_EAT && it.title == "Cappuccino" }
        assertEquals(listOf("Cafe", "catalog:cappuccino", "oat milk"), listOf(cup.subtitle, cup.foodSource, cup.note))
        assertEquals(250.0, cup.servingG, 0.0)
        assertEquals(workout.measurementPayloadJson, rows.single { it.kind == KIND_ACTIVITY }.measurementPayloadJson)
        assertEquals(1, rows.count { it.kind == KIND_CYCLE })
        // Corrected here since: the correction stands, blank note and all.
        assertEquals("", rows.single { it.title == "Tea" }.note)
    }

    /** A tea logged as food comes back from Health Connect as a cup of caffeine, which the backup completes. */
    @Test
    fun aTeaThatCameBackAsACupIsOneRow() = runBlocking {
        val tea = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_EAT,
            title = "Black tea",
            calories = 0.0,
            servingG = 250.0,
            caffeineMg = 50.0,
            foodSource = "catalog:black_tea",
        )
        source.dao().insertJournalEntries(listOf(tea))
        val cup = tea.copy(kind = KIND_CAFFEINE, servingG = 50.0, caffeineMg = null, foodSource = null)
        target.dao().insertJournalEntries(listOf(cup))

        target.restore(exported(), TARGET)

        val row = target.dao().allJournal().single()
        assertEquals(Triple(KIND_EAT, 250.0, "catalog:black_tea"), Triple(row.kind, row.servingG, row.foodSource))
        // And the other way round, the backup first: the restored tea answers for the cup that comes home.
        assertTrue(row.isTheTeaOf(cup))
        assertFalse(row.isTheTeaOf(cup.copy(servingG = 80.0)))
        assertFalse(row.copy(calories = 40.0).isTheTeaOf(cup))
    }

    /** Two phones' "Lunch" made of other foods are two dishes, however many times the file is read. */
    @Test
    fun aRestoredDishTakesNoOtherDishsName() = runBlocking {
        fun dish(food: String, at: Long) = SavedDish(savedDishKey("Lunch"), "Lunch", "$food=100.0", at)
        source.dao().saveSavedDish(dish("beef_taco", 2L))
        target.dao().saveSavedDish(dish("borscht", 1L))

        repeat(2) { target.restore(exported(), TARGET) }

        assertEquals(
            mapOf("Lunch" to "borscht=100.0", "Lunch 2" to "beef_taco=100.0"),
            target.dao().allSavedDishes().associate { it.name to it.items },
        )
    }

    /**
     * A record's marker under its older spelling is the same record: a backup naming the day's heart
     * rate with the app it came from puts no second row beside today's spelling, and a tombstone under
     * the old spelling holds the new one back.
     */
    @Test
    fun aMarkerUnderAnOlderSpellingIsTheSameRecord() = runBlocking {
        fun heart(day: String, marker: String) = JournalEntry(
            day = day,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Heart rate",
            calories = 0.0,
            measurementHeartRateBpm = 61,
            healthConnectRecordKey = marker,
        )
        source.dao().insertJournalEntries(
            listOf(
                heart(DAY, "Health Connect:com.watch:heart:$DAY"),
                heart("2026-11-17", "Health Connect:heart:2026-11-17").copy(occurredAt = AT - DAY_MS),
            ),
        )
        target.dao().insertJournalEntries(listOf(heart(DAY, "Health Connect:heart:$DAY")))
        target.dao().saveTombstone(JournalTombstone("Health Connect:com.watch:heart:2026-11-17", 1L))

        target.restore(exported(), TARGET)

        assertEquals(listOf("Health Connect:heart:$DAY"), target.dao().allJournal().map { it.healthConnectRecordKey })
    }

    /**
     * Only a row that is evidently Health Connect's cut-down copy is completed: a workout with a note
     * of its own is somebody's, and another one in its hour does not overwrite it; a row deleted here
     * completes nothing; a weighing adopted under Health Connect's title is still the same weighing.
     */
    @Test
    fun onlyACutDownCopyIsCompleted() = runBlocking {
        val run = JournalEntry(
            day = DAY,
            occurredAt = AT + 45 * MINUTE,
            kind = KIND_ACTIVITY,
            title = "Running",
            calories = 300.0,
            durationMinutes = 45.0,
            note = "Intervals",
        )
        val weighing = JournalEntry(
            day = DAY,
            occurredAt = AT + 3 * 60 * MINUTE,
            kind = KIND_MEASUREMENT,
            title = "Weight",
            calories = 0.0,
            measurementWeightKg = 75.0,
        )
        val yoga = JournalEntry(
            day = DAY,
            occurredAt = AT + 5 * 60 * MINUTE,
            kind = KIND_ACTIVITY,
            title = "Yoga",
            calories = 90.0,
            durationMinutes = 30.0,
            note = "mine",
        )
        source.dao().insertJournalEntries(
            listOf(
                run.copy(occurredAt = AT + 30 * MINUTE, durationMinutes = 15.0, note = ""),
                weighing,
                yoga.copy(occurredAt = yoga.occurredAt - 10 * MINUTE, note = "theirs"),
            ),
        )
        target.dao().insertJournalEntries(listOf(run, weighing.copy(title = "Body measurement"), yoga))

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        // The phone's own run stands as it was, the other one beside it.
        assertEquals(
            listOf(15.0, 45.0),
            rows.filter { it.title == "Running" }.mapNotNull { it.durationMinutes }.sorted(),
        )
        assertEquals("Intervals", rows.single { it.durationMinutes == 45.0 }.note)
        assertEquals(listOf("Weight"), rows.filter { it.kind == KIND_MEASUREMENT }.map { it.title })
        // The same length in the same hour, but with a note of its own: somebody's, and kept.
        assertEquals(listOf("mine", "theirs"), rows.filter { it.title == "Yoga" }.map { it.note }.sorted())
    }

    /**
     * Health Connect hands back what it carries of a reading and an act: a cuff's figures without its
     * device, an act's log without the rest it said. The restore completes those, a workout whose note
     * Health Connect carried too, and leaves two walks back to back two walks, and a deleted row's note
     * off the row that took its place.
     */
    @Test
    fun whatHealthConnectCarriesStillMatches() = runBlocking {
        val cuff = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Blood pressure",
            calories = 0.0,
            measurementPayloadJson = """{"systolic":128,"diastolic":80,"device":"cuff-1"}""",
        )
        val act = JournalEntry(
            day = DAY,
            occurredAt = AT + MINUTE,
            kind = KIND_CYCLE_LOG,
            title = "Sex",
            calories = 0.0,
            measurementPayloadJson = """{"cycle":"SEX_UNPROTECTED","pain":true}""",
        )
        val lift = JournalEntry(
            day = DAY,
            occurredAt = AT + 60 * MINUTE,
            kind = KIND_ACTIVITY,
            title = "Bench press",
            calories = 50.0,
            durationMinutes = 30.0,
            note = "Intervals",
            measurementPayloadJson = """{"sets":[{"reps":5,"kg":80.0}]}""",
        )
        fun walk(endMinute: Long) = JournalEntry(
            day = DAY,
            occurredAt = AT + endMinute * MINUTE,
            kind = KIND_ACTIVITY,
            title = "Walk",
            calories = 40.0,
            durationMinutes = 30.0,
        )
        source.dao().insertJournalEntries(listOf(cuff, act, lift, walk(150)))
        target.dao().insertJournalEntries(
            listOf(
                cuff.copy(title = "Reading", measurementPayloadJson = """{"systolic":128,"diastolic":80}"""),
                act.copy(measurementPayloadJson = """{"cycle":"SEX_UNPROTECTED"}"""),
                lift.copy(measurementPayloadJson = null),
                walk(180),
            ),
        )

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        assertEquals(1, rows.count { it.kind == KIND_MEASUREMENT })
        assertEquals(cuff.measurementPayloadJson, rows.single { it.kind == KIND_MEASUREMENT }.measurementPayloadJson)
        assertEquals(act.measurementPayloadJson, rows.single { it.kind == KIND_CYCLE_LOG }.measurementPayloadJson)
        assertEquals(lift.measurementPayloadJson, rows.single { it.title == "Bench press" }.measurementPayloadJson)
        assertEquals(2, rows.count { it.title == "Walk" })
    }

    /**
     * What a measurement brings back in part is completed whole: a weight's row gets its height back.
     * A meter's mg/dL reading returned in mmol/L is the same reading.
     */
    @Test
    fun aPartCompletesAndAnotherUnitIsTheSame() = runBlocking {
        val both = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Measurement",
            calories = 0.0,
            measurementWeightKg = 75.0,
            measurementHeightCm = 180,
        )
        val glucose = JournalEntry(
            day = DAY,
            occurredAt = AT + MINUTE,
            kind = KIND_MEASUREMENT,
            title = "Glucose",
            calories = 0.0,
            measurementPayloadJson = """{"concentrationMgDl":90.0}""",
        )
        source.dao().insertJournalEntries(listOf(both, glucose))
        target.dao().insertJournalEntries(
            listOf(
                both.copy(measurementHeightCm = null),
                glucose.copy(title = "Blood glucose", measurementPayloadJson = """{"concentrationMmolL":4.995}"""),
            ),
        )

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        assertEquals(2, rows.size)
        assertEquals(180, rows.single { it.measurementWeightKg == 75.0 }.measurementHeightCm)
    }

    /**
     * A tympanic reading comes back as an ear's, a plank as calisthenics: the restore still finds the
     * reading it is, and gives the workout its own exercise back.
     */
    @Test
    fun whatHealthConnectRenamesIsStillTheSame() = runBlocking {
        val ear = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Temperature",
            calories = 0.0,
            measurementPayloadJson = """{"temperatureC":37.2,"type":"TYMPANUM","device":"thermo-1"}""",
        )
        val plank = JournalEntry(
            day = DAY,
            occurredAt = AT + MINUTE,
            kind = KIND_ACTIVITY,
            title = "Plank",
            calories = 10.0,
            durationMinutes = 3.0,
            activityCode = "PLANK",
            met = 2.8,
        )
        source.dao().insertJournalEntries(listOf(ear, plank))
        target.dao().insertJournalEntries(
            listOf(
                ear.copy(title = "Body temperature", measurementPayloadJson = """{"temperatureC":37.2,"type":"EAR"}"""),
                plank.copy(activityCode = "CALISTHENICS", met = 3.8),
            ),
        )

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        assertEquals(2, rows.size)
        assertEquals("PLANK" to 2.8, rows.single { it.kind == KIND_ACTIVITY }.let { it.activityCode to it.met })
    }

    /** A panel's glucose came back as a glucose reading; the panel restored is that reading, not a second one. */
    @Test
    fun aPanelsGlucoseIsThePanel() = runBlocking {
        val panel = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_LABS,
            title = "Blood panel",
            calories = 0.0,
            measurementPayloadJson = """{"concentrationMmolL":5.4,"cholesterolMmolL":4.8}""",
        )
        source.dao().insertJournalEntries(listOf(panel))
        target.dao().insertJournalEntries(
            listOf(
                panel.copy(
                    kind = KIND_MEASUREMENT,
                    title = "Glucose",
                    measurementPayloadJson = """{"concentrationMmolL":5.4}""",
                ),
            ),
        )

        target.restore(exported(), TARGET)

        assertEquals(listOf(KIND_LABS), target.dao().allJournal().map { it.kind })
    }

    /**
     * A period's end deleted here is paired over the whole file: the start it closes is already here,
     * and an earlier start the file holds is restored rather than taken for that end's start.
     */
    @Test
    fun aDeletedPeriodEndPairsWithItsOwnStartAcrossTheFile() = runBlocking {
        fun boundary(kind: String, day: String) = JournalEntry(
            day = day,
            occurredAt = java.time.LocalDate.parse(
                day,
            ).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            kind = kind,
            title = "Period",
            calories = 0.0,
        )
        val start = boundary(KIND_CYCLE, "2026-02-01")
        source.dao().insertJournalEntries(
            listOf(boundary(KIND_CYCLE, "2026-01-01"), start, boundary(KIND_CYCLE_END, "2026-02-05")),
        )
        target.dao().insertJournalEntries(listOf(start))
        target.dao().saveTombstone(JournalTombstone("${PERIOD_END_TOMBSTONE_PREFIX}2026-02-05", 1L))

        target.restore(exported(), TARGET)

        assertEquals(
            listOf("2026-01-01" to KIND_CYCLE, "2026-02-01" to KIND_CYCLE),
            target.dao().allJournal().map { it.day to it.kind }.sortedBy { it.first },
        )
    }

    /**
     * A period moved here since the file was written does not come back beside its new days: the file's
     * old start would take the new end. The day marked here already is no second mark, an end that
     * closes a period left open here closes it, and a period of its own comes in whole.
     */
    @Test
    fun aBackupsPeriodsFitBesideTheOnesHere() = runBlocking {
        fun boundary(kind: String, day: String, hour: Int) = JournalEntry(
            day = day,
            occurredAt = java.time.LocalDate.parse(
                day,
            ).atTime(hour, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(),
            kind = kind,
            title = "Period",
            calories = 0.0,
        )
        source.dao().insertJournalEntries(
            listOf(
                boundary(KIND_CYCLE, "2026-01-01", 8),
                boundary(KIND_CYCLE_END, "2026-01-05", 8),
                boundary(KIND_CYCLE, "2026-02-01", 8),
                boundary(KIND_CYCLE_END, "2026-02-05", 8),
                boundary(KIND_CYCLE, "2026-03-01", 8),
                boundary(KIND_CYCLE_END, "2026-03-05", 8),
            ),
        )
        target.dao().insertJournalEntries(
            listOf(
                boundary(KIND_CYCLE, "2026-02-03", 9),
                boundary(KIND_CYCLE_END, "2026-02-07", 9),
                boundary(KIND_CYCLE, "2026-03-01", 9),
            ),
        )

        val summary = target.restore(exported(), TARGET)

        assertEquals(
            listOf("2026-01-01" to "2026-01-05", "2026-02-03" to "2026-02-07", "2026-03-01" to "2026-03-05"),
            cyclePeriods(target.dao().allJournal()).map { it.start.toString() to it.end.toString() },
        )
        assertEquals(6, target.dao().allJournal().size)
        assertEquals(1, summary.clashingPeriods)
        assertEquals(0, summary.heldBack)
    }

    /** Two dishes another app filed at one moment are two rows, though they weigh alike. */
    @Test
    fun twoDishesOfOneMomentFromOneAppAreBothRestored() = runBlocking {
        fun dish(title: String, id: String) = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_EAT,
            title = title,
            calories = 95.0,
            measurementSource = "HEALTH_CONNECT",
            healthConnectRecordKey = "Health Connect:com.food:$id",
        )
        val apple = dish("Apple", "a1")
        source.dao().insertJournalEntries(listOf(apple, dish("Boiled egg", "e1")))
        target.dao().insertJournalEntries(listOf(apple))

        target.restore(exported(), TARGET)

        assertEquals(listOf("Apple", "Boiled egg"), target.dao().allJournal().map { it.title }.sorted())
    }

    /**
     * A weighing adopted here is the file's only where their figures agree: 75 kg is not the file's
     * 70 kg at the same moment. A glass is its moment and its volume, whatever language names it.
     */
    @Test
    fun aReadingIsTheFilesOnlyWhereItsFiguresAgree() = runBlocking {
        val weighing = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Weight",
            calories = 0.0,
            measurementWeightKg = 70.0,
            measurementPayloadJson = """{"fasting":true}""",
        )
        val glass = JournalEntry(
            day = DAY,
            occurredAt = AT + MINUTE,
            kind = KIND_WATER,
            title = "Water",
            calories = 0.0,
            servingG = 250.0,
            note = "with lemon",
        )
        source.dao().insertJournalEntries(listOf(weighing, glass))
        target.dao().insertJournalEntries(
            listOf(
                weighing.copy(measurementWeightKg = 75.0, measurementPayloadJson = null),
                glass.copy(title = "Agua", note = ""),
            ),
        )

        target.restore(exported(), TARGET)

        val rows = target.dao().allJournal()
        assertEquals(listOf(70.0, 75.0), rows.mapNotNull { it.measurementWeightKg }.sorted())
        assertEquals(listOf("with lemon"), rows.filter { it.kind == KIND_WATER }.map { it.note })
    }

    /**
     * On a new phone the store, or the app put back, writes another app's history again under ids of
     * its own. The backup's records are the rows here that hold what they were, one for one: two
     * apples alike are the two here, and the egg nothing here holds comes in.
     */
    @Test
    fun aBackupsRecordsAreTheRowsHereUnderNewIds() = runBlocking {
        fun dish(title: String, kcal: Double, id: String) = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_EAT,
            title = title,
            calories = kcal,
            measurementSource = "HEALTH_CONNECT",
            healthConnectRecordKey = "Health Connect:com.food:$id",
        )
        source.dao().insertJournalEntries(
            listOf(dish("Apple", 95.0, "a1"), dish("Apple", 95.0, "a2"), dish("Egg", 78.0, "e1")),
        )
        target.dao().insertJournalEntries(listOf(dish("Apple", 95.0, "n1"), dish("Apple", 95.0, "n2")))

        target.restore(exported(), TARGET)

        assertEquals(listOf("Apple", "Apple", "Egg"), target.dao().allJournal().map { it.title }.sorted())
    }

    /** A device's reading deleted here is held back from another phone's backup as well. */
    @Test
    fun aDeviceReadingDeletedHereStaysOutOfAnotherPhonesBackup() = runBlocking {
        val weighing = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_MEASUREMENT,
            title = "Weight",
            calories = 0.0,
            measurementWeightKg = 70.0,
            measurementSource = "BLUETOOTH_SCALE",
        )
        source.dao().insertJournalEntries(listOf(weighing))
        target.dao().saveTombstone(JournalTombstone(weighing.deviceReadingTombstoneKeys().single(), 1L))

        target.restore(exported(), TARGET)

        assertEquals(emptyList<JournalEntry>(), target.dao().allJournal())
    }

    private companion object {
        const val SOURCE = "restore-meets-source"
        const val TARGET = "restore-meets-target"
        const val DAY = "2026-11-18"
        const val AT = 1_795_000_000_000L
        const val MINUTE = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE
    }

    /** The watch's hour and the exercises logged in it are one workout, whichever of the two the backup brings. */
    @Test
    fun aRestoredWorkoutIsNotCountedBesideTheWatchs() = runBlocking {
        val pushDay = listOf(20, 40, 60).map { end ->
            JournalEntry(
                day = DAY,
                occurredAt = AT + end * MINUTE,
                kind = KIND_ACTIVITY,
                title = "Exercise $end",
                calories = 50.0,
                activityCode = "BENCH_PRESS",
                durationMinutes = 20.0,
            )
        }
        val watch = JournalEntry(
            day = DAY,
            occurredAt = AT,
            kind = KIND_ACTIVITY,
            title = "Strength",
            calories = 150.0,
            activityCode = "HEALTH_CONNECT",
            durationMinutes = 60.0,
            healthConnectRecordKey = "Health Connect:com.watch:one",
        )
        source.dao().insertJournalEntries(pushDay)
        target.dao().insertJournalEntries(listOf(watch))

        target.restore(exported(), TARGET)

        assertEquals(pushDay.map { it.title }, target.dao().allJournal().map { it.title }.sorted())
        assertTrue(target.dao().isTombstoned("Health Connect:com.watch:one"))

        // And back: the watch's is the backup's, the exercises are here.
        source.dao().allJournal().forEach { source.dao().deleteJournalEntry(it.id) }
        source.dao().insertJournalEntries(listOf(watch.copy(healthConnectRecordKey = "Health Connect:com.watch:two")))
        target.restore(exported(), TARGET)
        assertEquals(3, target.dao().allJournal().size)
    }

    /** A training log read before the workout was saved here gives way to it, but not to a bare hour of strength. */
    @Test
    fun aTrainingLogReadFirstGivesWayToTheSessionSavedHere() = runBlocking {
        val told = List(3) {
            JournalEntry(
                day = DAY,
                occurredAt = AT,
                kind = KIND_ACTIVITY,
                title = "Lift $it",
                calories = 50.0,
                activityCode = "BENCH_PRESS",
                durationMinutes = 20.0,
                healthConnectRecordKey = "File import:Strong:2026-11-17T080000:Lift $it",
            )
        }
        target.dao().insertJournalEntries(told)
        val saved = told.first().copy(
            title = "Bench press",
            occurredAt = AT + 60 * MINUTE,
            durationMinutes = 60.0,
            healthConnectRecordKey = null,
        )

        val _ = target.saveJournalEvent(saved)
        assertEquals(4, target.dao().allJournal().size)
        val _ = target.saveJournalEvent(saved.copy(sets = 5, reps = 25))
        assertEquals(listOf("Bench press", "Bench press"), target.dao().allJournal().map { it.title })
        assertEquals(5, target.dao().lastActivityOf("BENCH_PRESS", null)?.sets)
        assertEquals(null, target.dao().lastActivityOf("BENCH_PRESS", target.dao().allJournal().maxOf { it.id })?.sets)

        // A backup with the workout in it finds the log's account here, and the other way about.
        source.dao().insertJournalEntries(listOf(saved.copy(sets = 5, reps = 25)))
        val backup = exported()
        target.dao().allJournal().forEach { target.dao().deleteJournalEntry(it.id) }
        target.dao().insertJournalEntries(told)
        target.restore(backup, TARGET)
        assertEquals(listOf("Bench press"), target.dao().allJournal().map { it.title })
        source.dao().allJournal().forEach { source.dao().deleteJournalEntry(it.id) }
        source.dao().insertJournalEntries(
            told.map {
                it.copy(healthConnectRecordKey = it.healthConnectRecordKey + "x")
            },
        )
        target.restore(exported(), TARGET)
        assertEquals(listOf("Bench press"), target.dao().allJournal().map { it.title })
    }
}

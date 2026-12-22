package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * A workout something else wrote down — another app's file, a machine's console — as it reaches the journal and
 * as it comes back out of the form that corrects it: under its own name, with its own minutes and energy.
 */
class BroughtWorkoutTest {
    private val zone = ZoneId.of("Europe/Prague")
    private val profile = UserProfile(sex = "MALE", weightKg = 80.0, heightCm = 180, birthDate = "1996-06-15")

    private val header =
        """"title","start_time","end_time","description","exercise_title","superset_id","exercise_notes",""" +
            """"set_index","set_type","weight_kg","reps","distance_km","duration_seconds","rpe""""

    private fun hevy(vararg rows: String, imperial: Boolean = false): List<JournalEntry> {
        val file = checkNotNull(readWorkoutExport((listOf(header) + rows).joinToString("\n"), zone, imperial))
        return importedJournalEntries(file, zone, imperial, "Weight")
    }

    private fun set(name: String, index: Int, type: String, kg: String, reps: Int) =
        """"Upper A","5 Dec 2025, 11:37","5 Dec 2025, 12:55","","$name",,"",$index,"$type",$kg,$reps,,,"""

    /** The form over a saved [row], nothing typed, the way it opens. */
    private fun form(row: JournalEntry, estimate: Double, payload: String = "") = EditorForm(
        kind = KIND_ACTIVITY,
        note = "",
        food = FoodState(),
        chatFoods = emptyList(),
        foodPicked = null,
        activityCode = checkNotNull(row.activityCode),
        spec = ACTIVITY_CATALOG.first { it.code == row.activityCode },
        specTitle = "The catalogue's name",
        typedWorkout = payload.isEmpty(),
        duration = (row.durationMinutes ?: 0.0).asTypedInput(),
        sets = row.sets?.toString().orEmpty(),
        reps = row.reps?.toString().orEmpty(),
        load = row.loadKg?.asTypedInput().orEmpty(),
        loadUnitFactor = 1.0,
        workoutCalories = estimate,
        restingKcalPerHour = 72.0,
        workoutSetsJson = payload,
        machineKcal = row.consoleKcal(),
        machinePayload = row.measurementPayloadJson?.takeIf { it.isMachinePayload() }.orEmpty(),
        measurementMode = "WEIGHT",
        measurementTitle = "Measurement",
        weightKg = 80.0,
        heightCm = 180,
        heartRateBpm = 72,
        sleepStartMinute = 0,
        sleepEndMinute = 0,
        girthCm = emptyMap(),
        touchedGirth = emptySet(),
        measurementSource = "MANUAL",
        bodyFatPercent = null,
    )

    private fun EditorForm.over(row: JournalEntry) =
        journalEntry(row, LocalDate.of(2026, 11, 3), LocalTime.of(10, 0), zone)

    @Test
    fun aFilesLiftCorrectedKeepsItsNameItsMinutesAndItsWarmUpsApart() {
        val bench = hevy(
            set("Bench Press (Barbell)", 0, "warmup", "40", 10),
            set("Bench Press (Barbell)", 1, "normal", "80", 5),
            set("Bench Press (Barbell)", 2, "normal", "85", 4),
        ).single()
        assertEquals(78.0, bench.durationMinutes ?: 0.0, 1e-9)

        // Ended again untouched, as the session does it: its sets time nothing, the file timed the whole.
        val sets = decodeSetsFromJson(bench.measurementPayloadJson)
        assertEquals(listOf(true, false, false), sets.map { it.warmup })
        val again = sets.aggregate()
        assertEquals(2 to 9, again.sets to again.reps)
        assertEquals(82.5, again.load, 1e-9)
        assertEquals(78.0, again.durationMinutes + bench.untimedMinutes(), 1e-9)
        assertEquals(bench.measurementPayloadJson, sets.encodeToJson())

        // Sets timed by hand to more than the file's whole are no reason for the row to grow.
        val timed = sets.map { it.copy(actualSeconds = 1_800) }
        val longer = bench.copy(measurementPayloadJson = timed.encodeToJson())
        assertEquals(78.0, timed.aggregate().durationMinutes + longer.untimedMinutes(), 1e-9)

        val saved = form(bench, 200.0, checkNotNull(bench.measurementPayloadJson)).over(bench)
        assertEquals("Bench Press (Barbell)", saved.title)
        assertEquals(bench.met, saved.met)
        assertEquals(bench.durationMinutes, saved.durationMinutes)
    }

    @Test
    fun aFilesRunKeepsTheEnergyItStated() {
        val run = JournalEntry(
            id = 7,
            day = "2026-11-02",
            occurredAt = 0L,
            kind = KIND_ACTIVITY,
            title = "Morning tempo 10K",
            calories = 620.0,
            activityCode = "RUN",
            durationMinutes = 47.0 + 1.0 / 3,
            healthConnectRecordKey = "File import:Garmin:2026-11-02T070000:activity",
        )

        assertEquals(620.0, run.statedEnergy(run.durationMinutes!!.asTypedInput().number()) ?: 0.0, 0.0)
        assertEquals(310.0, run.statedEnergy(run.durationMinutes / 2) ?: 0.0, 1e-9)
        assertNull(run.copy(met = 7.5).statedEnergy(47.0))
        assertNull(run.copy(healthConnectRecordKey = null).statedEnergy(47.0))

        val noted = form(run, 620.0).copy(note = "Windy").over(run)
        assertEquals("Morning tempo 10K", noted.title)
        assertEquals(620.0, noted.calories, 0.0)
        // No MET: with one, the next weigh-in would work the figure out again.
        assertNull(noted.met)
        assertEquals(run.durationMinutes, noted.durationMinutes)
        // Named another exercise by hand, it is that exercise.
        val ride = form(run, 300.0)
            .copy(activityCode = "CYCLING", spec = ACTIVITY_CATALOG.first { it.code == "CYCLING" })
            .over(run)
        assertEquals("The catalogue's name", ride.title)
        assertTrue((ride.met ?: 0.0) > 0.0)
    }

    /** Thirty minutes at 322 kcal on the console is 322 less half an hour of rest, however often it is opened. */
    @Test
    fun aConsolesCountIsWrittenLessTheRestOfItsMinutes() {
        val frame = """{"schema":1,"machineType":"ROWER","totalEnergyKcal":322}"""
        val taken = MachineResult(30.0, 322, note = "", payloadJson = frame, type = FitnessMachineType.ROWER)
        val resting = profile.restingKcalPerHour()

        val row = machineEntry(NamedResources(), profile, taken).copy(id = 3)
        assertEquals(322 - resting / 2, row.calories, 1e-9)
        assertEquals(322, row.consoleKcal())
        assertTrue(row.hasMachineEnergy())

        val again = form(row, 1.0).copy(restingKcalPerHour = resting).over(row)
        assertEquals(row.calories, again.calories, 1e-9)
        assertEquals(322, again.consoleKcal())
        // A note added years and kilograms later leaves the figure as it was; other minutes are counted anew.
        val later = form(row, 1.0).copy(restingKcalPerHour = resting * 2)
        assertEquals(row.calories, later.copy(note = "A headwind").over(row).calories, 1e-9)
        assertEquals(322 - resting * 2, later.copy(duration = "60").over(row).calories, 1e-9)
        assertEquals(0.0, netConsoleCalories(10, 72.0, 60.0), 0.0)
    }

    /** A sensor's row stands at its start and a typed one at its end: named a walk, it is over at ten, as it was. */
    @Test
    fun aSensorsRowNamedAnotherExerciseKeepsItsHours() {
        val start = LocalDate.of(2026, 11, 3).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val pod = JournalEntry(
            id = 5,
            day = "2026-11-03",
            occurredAt = start,
            kind = KIND_ACTIVITY,
            title = "Run",
            calories = 300.0,
            activityCode = "BLUETOOTH_RSCS",
            durationMinutes = 60.0,
        )
        val opened = form(pod.copy(activityCode = "WALK"), 200.0)

        val walk = opened.over(pod)
        assertEquals("WALK", walk.activityCode)
        assertEquals(start + 3_600_000L, walk.occurredAt)
        val later = Instant.ofEpochMilli(start).plusSeconds(86_400)
        assertEquals(pod.sessionInterval(later), walk.sessionInterval(later))
    }

    @Test
    fun aForeignNameFindsItsOwnExercise() {
        assertEquals("WALK", activityCodeFor("Walking (Treadmill)"))
        assertEquals("WALK", activityCodeFor("Incline Walk"))
        assertEquals("RUN", activityCodeFor("Running (Treadmill)"))
        assertEquals("RUN", activityCodeFor("Treadmill"))
        assertEquals("STRENGTH", activityCodeFor("Farmer's Walk"))
        assertEquals("STRENGTH", activityCodeFor("Standing Cable Glute Kickback"))
        assertEquals("TRICEPS_DUMBBELL", activityCodeFor("Triceps Kickback (Dumbbell)"))
        assertEquals("STRENGTH", activityCodeFor("Lateral Band Walk"))
        assertEquals("TRICEPS_DUMBBELL", activityCodeFor("Close Grip Bench Press"))
        assertEquals("BENCH_PRESS", activityCodeFor("Bench Press (Barbell)"))
        assertEquals("SEATED_ROW", activityCodeFor("Iso-Lateral Row (Machine)"))
        assertEquals("SEATED_ROW", activityCodeFor("Seated Cable Row"))
        assertEquals(activityCodeFor("Cable Biceps Curl"), activityCodeFor("Seated Cable Biceps Curl"))
        assertEquals("ROWING_MACHINE", activityCodeFor("Rowing (Machine)"))
        assertEquals("LUNGES", activityCodeFor("Walking Lunge"))
    }

    @Test
    fun anHourIsAnHourInItsOwnLanguage() {
        assertEquals(75 * 60, spanSeconds("1 Std 15 Min"))
        assertEquals(75 * 60, spanSeconds("1 sa 15 dk"))
        assertEquals(65 * 60, spanSeconds("1小时5分"))
        assertEquals(48 * 60 + 8, spanSeconds("48m 8s"))
        assertEquals(75 * 60, spanSeconds("1ч 15м"))
    }

    @Test
    fun aStampWithANoBreakSpaceIsReadAndAnEndAnAgeAwayIsNot() {
        val stamp = "\"Jun 19, 2026, 9:40\u202FAM\",\"Jun 19, 2026, 10:10\u202FAM\""
        val row = hevy(""""Legs",$stamp,"","Squat (Barbell)",,"",0,"normal",80,5,,,""").single()
        assertEquals("2026-06-19", row.day)
        assertEquals(30.0, row.durationMinutes ?: 0.0, 1e-9)

        val broken = hevy(
            """"Legs","5 Dec 2025, 11:37","12 Jan 2162, 18:35","","Squat (Barbell)",,"",0,"normal",80,5,,,""",
        ).single()
        assertEquals(1.5, broken.durationMinutes ?: 0.0, 1e-9)
    }

    @Test
    fun aDistanceIsWordedInTheReadersUnit() {
        val swim = """"Pool","5 Dec 2025, 11:37","5 Dec 2025, 12:07","","Swimming",,"",0,"normal",,,0.46,1200,"""
        assertEquals("Pool · 0.46 km", hevy(swim).single().subtitle)
        assertEquals("Pool · 0.29 mi", hevy(swim, imperial = true).single().subtitle)
    }
}

package com.pwnall.health

import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** One workout two sources kept is counted once, and what leaves for Health Connect says what it was. */
class WorkoutTwiceTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-11-30T00:00:00Z")

    private fun row(at: String, minutes: Double, key: String? = null, offset: Int? = null) = JournalEntry(
        day = at.take(10),
        occurredAt = Instant.parse(at).toEpochMilli(),
        kind = KIND_ACTIVITY,
        title = "Row",
        calories = 100.0,
        activityCode = if (key?.startsWith("Health") == true) "HEALTH_CONNECT" else "BENCH_PRESS",
        durationMinutes = minutes,
        healthConnectRecordKey = key,
        zoneOffsetSeconds = offset,
    )

    private fun watch(at: String, minutes: Double, offset: Int? = null) =
        row(at, minutes, "Health Connect:com.watch:1", offset)

    /** Three exercises logged by the player end to end are the hour the watch kept, and a stretch inside it is not. */
    @Test
    fun aWatchsSessionIsTheOneLoggedHere() {
        val session = watch("2026-11-03T18:01:00Z", 59.0)
        val pushDay = listOf("18:20", "18:40", "19:00").map { row("2026-11-03T$it:00.500Z", 20.0) }

        assertTrue(pushDay.coverSession(session, now, berlin))
        assertFalse(listOf(row("2026-11-03T18:20:00.500Z", 10.0)).coverSession(session, now, berlin))
        assertFalse(pushDay.coverSession(watch("2026-11-03T21:00:00Z", 60.0), now, berlin))
        // Typed for a past day: midday is where such a row is put, not when it was.
        assertFalse(
            listOf(row("2026-11-03T11:00:00Z", 60.0)).coverSession(watch("2026-11-03T10:00:00Z", 60.0), now, berlin),
        )
    }

    /** The day's summary counts a file's session as the one workout it was, whatever was done in it. */
    @Test
    fun aFilesExercisesAreOneWorkout() {
        val legs = listOf("Squat: paused", "Deadlift").map {
            row("2026-11-03T17:00:00Z", 15.0, "File import:Strong:2026-11-03T180000:$it")
        }
        assertEquals(setOf("Strong:2026-11-03T180000"), legs.map { it.fileSession }.toSet())
        assertNull(watch("2026-11-03T18:01:00Z", 59.0).fileSession)
        assertNull(row("2026-11-03T18:01:00Z", 59.0).fileSession)
        // A health export's two runs of a day are two workouts, not two exercises of one.
        assertNull(row("2026-11-03T18:01:00Z", 59.0, "File import:Fitbit:activity:2026-11-03T190100").fileSession)
    }

    /** Kept by the player in New York and read back at home: the hours are the same moment, whatever the clocks say. */
    @Test
    fun aSessionKeptWithoutAZoneIsKnownByItsMoment() {
        val session = watch("2026-11-03T22:01:00Z", 59.0, offset = -5 * 3600)
        assertTrue(listOf(row("2026-11-03T23:00:00Z", 60.0)).coverSession(session, now, berlin))
    }

    /** A ride on a gym's bike is an indoor one in Health Connect, and a walk on its treadmill a walk. */
    @Test
    fun aMachinesWorkoutLeavesAsWhatItWasDoneOn() {
        fun on(code: String, type: String) = row("2026-11-03T18:00:00Z", 30.0)
            .copy(activityCode = code, measurementPayloadJson = """{"machineType":"$type"}""")
            .healthConnectExerciseType()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY, on("CYCLING", "INDOOR_BIKE"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL, on("RUN", "TREADMILL"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, on("WALK", "TREADMILL"))
        // A row of the machine's own, named for no exercise, is told by the effort it was costed at.
        val belt = row("2026-11-03T18:00:00Z", 30.0)
            .copy(activityCode = "BLUETOOTH_FTMS", measurementPayloadJson = """{"machineType":"TREADMILL"}""")
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, belt.copy(met = 3.5).healthConnectExerciseType())
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            belt.copy(met = 9.8).healthConnectExerciseType(),
        )
    }

    /** Eight in the morning on one side of a border and eight on the other are an hour apart, and two walks. */
    @Test
    fun twoWalksAtOneHourOfTwoZonesAreTwo() {
        val here = row("2026-11-03T08:00:00Z", 60.0, offset = 3600)
        val watch = watch("2026-11-03T08:00:00Z", 60.0, offset = 0)
        assertFalse(listOf(here).coverSession(watch, now, berlin))
    }

    /** The player's session and the training log's copy of it are one workout; another evening's stays. */
    @Test
    fun aTrainingLogDoesNotRepeatASessionKeptHere() {
        val kept = listOf("17:20", "17:40", "18:00").map { row("2026-11-03T$it:00Z", 20.0) }
        val told = List(3) { row("2026-11-03T17:01:00Z", 19.0, "File import:Strong:2026-11-03T180100:$it") }
        val other = List(2) { row("2026-11-04T17:01:00Z", 19.0, "File import:Strong:2026-11-04T180100:$it") }

        assertEquals(other, (told + other).withoutSessionsKeptHere(kept, now, berlin))
        assertEquals(told, told.withoutSessionsKeptHere(emptyList(), now, berlin))
        // A run of that hour is no account of the lifts.
        val run = row("2026-11-03T18:00:00Z", 60.0).copy(activityCode = "RUN")
        assertEquals(told, told.withoutSessionsKeptHere(listOf(run), now, berlin))
    }

    /** A file stamps every exercise of a workout with its start, on the clock of the place it was done in. */
    @Test
    fun aFilesExercisesAreTheSessionOnTheClockItWasKeptBy() {
        val file = List(4) { row("2026-11-03T17:00:00Z", 15.0, "File import:Strong:$it") }
        // Six in the evening in New York, and six in the evening is what the file says.
        val session = watch("2026-11-03T23:04:00Z", 58.0, offset = -5 * 3600)

        assertTrue(file.coverSession(session, now, berlin))
        assertFalse(file.coverSession(session.copy(zoneOffsetSeconds = 3600), now, berlin))
        val published = session.copy(occurredAt = Instant.parse("2026-11-03T23:00:20Z").toEpochMilli())
        assertEquals(listOf(published), file.sessionsTheSetsReplace(listOf(published), now, berlin))
    }

    /** A session its app made longer costs more, as far as anything here can tell until the energy is asked again. */
    @Test
    fun aLengthenedSessionsEnergyGrowsWithIt() {
        val short = watch("2026-11-03T18:00:00Z", 5.0).copy(calories = 25.0)
        assertEquals(300.0, short.refreshedFromImport(short.copy(durationMinutes = 60.0))!!.calories, 1e-9)
        assertNull(short.refreshedFromImport(short))
    }

    @Test
    fun everyExerciseLeavesAsAKindOfItsOwn() {
        val nameless = ACTIVITY_CATALOG.map { it.code }
            .filter { healthConnectExerciseType(it) == ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT }
        assertEquals(emptyList<String>(), nameless)

        fun machine(code: String, type: FitnessMachineType) = row("2026-11-03T18:00:00Z", 30.0)
            .copy(activityCode = code, measurementPayloadJson = """{"machineType":"${type.name}"}""")
            .healthConnectExerciseType().let(::catalogueActivityCode)
        assertEquals("CYCLING", machine("BLUETOOTH_FTMS", FitnessMachineType.INDOOR_BIKE))
        assertEquals("ROWING_MACHINE", machine("BLUETOOTH_CONCEPT2_PM5", FitnessMachineType.UNKNOWN))
        assertEquals("RUN", machine("BLUETOOTH_FTMS", FitnessMachineType.TREADMILL))
    }

    /** Sets of 10, 8 and 6 stay three numbers, and a superset goes round by round. */
    @Test
    fun aPlanKeepsItsSetsAndItsRounds() {
        fun exercise(code: String, vararg reps: Int, superset: Int? = null) = RoutineExercise(
            routineId = 1,
            position = 0,
            activityCode = code,
            durationMinutes = 5.0,
            sets = reps.size,
            superset = superset,
            setsJson = routineSetsJson(reps.map { RoutineSet(reps = it, restSeconds = 60) }),
        )

        fun RoutineBlock.reps() = plannedExerciseBlock(this).steps
            .mapNotNull { (it.completionGoal as? ExerciseCompletionGoal.RepetitionsGoal)?.repetitions }

        assertEquals(listOf(10, 8, 6), RoutineBlock(listOf(exercise("BENCH_PRESS", 10, 8, 6))).reps())
        val pair = listOf(exercise("BENCH_PRESS", 10, 9, superset = 1), exercise("BARBELL_ROW", 5, 4, superset = 1))
        assertEquals(listOf(10, 5, 9, 4), RoutineBlock(pair, superset = true).reps())
        val plain =
            RoutineExercise(routineId = 1, position = 0, activityCode = "SQUATS", durationMinutes = 9.0, sets = 3)
        assertEquals(3, plannedExerciseBlock(RoutineBlock(listOf(plain.copy(reps = 12)))).repetitions)
        // No reps to reach is not a goal of nought, which Health Connect refuses with the whole plan.
        assertEquals(3, plannedExerciseBlock(RoutineBlock(listOf(plain.copy(reps = 0)))).steps.size)
    }

    /** A file's row of that evening says nothing of whose clock two walks of the morning were on. */
    @Test
    fun aFilesOtherWorkoutDoesNotMakeTwoWalksOne() {
        val here = row("2026-11-03T08:00:00Z", 60.0, offset = 3600)
        val evening = row("2026-11-03T19:00:00Z", 30.0, "File import:Strong:2026-11-03T200000:Squat")
        val watch = watch("2026-11-03T08:00:00Z", 60.0, offset = 0)
        assertFalse(listOf(here, evening).coverSession(watch, now, berlin))
    }

    /** Yoga typed for yesterday stands at its midday, and hides no run a file has from that hour. */
    @Test
    fun aWorkoutTypedForAPastDayHidesNoRunOfAFile() {
        val yoga = row("2026-11-03T11:00:00Z", 60.0)
        val run = row("2026-11-03T10:10:00Z", 45.0, "File import:Fitbit:activity:2026-11-03T111000")
        assertEquals(listOf(run), listOf(run).withoutWorkoutsHere(listOf(yoga), now, berlin))
        val kept = yoga.copy(occurredAt = yoga.occurredAt + 30_000)
        assertEquals(emptyList<JournalEntry>(), listOf(run).withoutWorkoutsHere(listOf(kept), now, berlin))
    }

    /** The watch's run and the running app's, in one export: the one that measured its energy stays. */
    @Test
    fun aRunTwoAppsWroteIntoOneFileIsOne() {
        fun told(at: String, minutes: Double) =
            row("2026-11-03T$at:00Z", minutes, "File import:Apple Health:activity:$at").copy(met = 9.8)
        val app = told("08:01", 31.0)
        val watch = told("08:00", 30.0).copy(met = null)
        val evening = told("18:00", 30.0)
        assertEquals(listOf(watch, evening), listOf(app, watch, evening).withoutWorkoutsTwice(now, berlin))
        // A log of days and no hours puts both of a day's runs at its midday.
        val dated = listOf(told("11:00", 30.0), told("11:00", 45.0).copy(title = "Second"))
        assertEquals(dated, dated.withoutWorkoutsTwice(now, berlin))
        val noon = row("2026-11-03T11:40:00Z", 40.0)
        assertEquals(dated, dated.withoutWorkoutsHere(listOf(noon), now, berlin))
        assertFalse(listOf(noon).coverSession(dated.last(), now, berlin))
        // Nor does one of theirs hide the run a watch kept over the midday.
        val watched = told("11:05", 30.0)
        assertEquals(listOf(watched), listOf(watched).withoutWorkoutsHere(dated, now, berlin))
    }

    /** A watch's hour gives way to the exercises logged in it, unless it was put right by hand. */
    @Test
    fun aWatchsAccountOfWorkoutsLoggedHereIsKnown() {
        val session = watch("2026-11-03T18:01:00Z", 59.0)
        val pushDay = listOf("18:20", "18:40", "19:00").map { row("2026-11-03T$it:00Z", 20.0) }
        val corrected = session.copy(editedAt = 1L)
        assertEquals(listOf(session), (pushDay + session + corrected).toldWholeOf(pushDay, now, berlin))
        assertTrue(listOf(session).toldWholeOf(pushDay.take(1), now, berlin).isEmpty())
    }

    /** Yoga logged at the hour the watch kept a run is no account of it; a run on a treadmill is. */
    @Test
    fun aRunIsNotToldByAnHourOfYoga() {
        val session = watch("2026-11-03T18:00:00Z", 60.0).copy(activityCode = "HEALTH_CONNECT_STEPS")
        val yoga = row("2026-11-03T19:00:00Z", 60.0).copy(activityCode = "YOGA")
        assertFalse(listOf(yoga).coverSession(session, now, berlin))
        assertTrue(listOf(yoga.copy(activityCode = "RUN")).coverSession(session, now, berlin))
        // Warmed up on the belt, then lifted: the watch called the hour one or the other.
        val halves = listOf("18:30" to "RUN", "19:00" to "SQUATS")
            .map { (at, code) -> row("2026-11-03T$at:00Z", 30.0).copy(activityCode = code) }
        assertTrue(halves.coverSession(session, now, berlin))
        assertTrue(halves.coverSession(session.copy(activityCode = "HEALTH_CONNECT"), now, berlin))
    }

    /** A file that stamps the instant is read by it alone; one with a wall clock may be of another zone. */
    @Test
    fun aFilesInstantIsNotReadAsAWallClock() {
        val session = watch("2026-11-03T23:00:00Z", 60.0, offset = -5 * 3600)
        fun file(stamp: String) = listOf(row("2026-11-03T17:00:00Z", 60.0, "File import:Fitbit:activity:$stamp"))
        assertTrue(file("2026-11-03T180000").coverSession(session, now, berlin))
        assertFalse(file("1793725200000").coverSession(session, now, berlin))
    }

    /** The history of one training log moved to another, and both exports read: the minute it began tells. */
    @Test
    fun aSessionInTwoTrainingLogsIsOne() {
        fun log(app: String, at: String) =
            List(3) { row("2026-11-03T$at:00Z", 15.0, "File import:$app:2026-11-03T${at.replace(":", "")}00:$it") }
        val here = log("Strong", "17:00")
        assertTrue(log("Hevy", "17:00").withoutSessionsKeptHere(here, now, berlin).isEmpty())
        assertEquals(log("Hevy", "18:30"), log("Hevy", "18:30").withoutSessionsKeptHere(here, now, berlin))
        // One log read twice is told apart by its markers, and a day without an hour by nothing.
        assertEquals(here, here.withoutSessionsKeptHere(here, now, berlin))
        assertEquals(
            log("Hevy", "11:00"),
            log("Hevy", "11:00").withoutSessionsKeptHere(log("Strong", "11:00"), now, berlin),
        )
    }

    /** A backup's first freestyle of a day is not this phone's first of that day. */
    @Test
    fun aRestoredSessionKeepsANameOfItsOwn() {
        fun set(
            title: String,
            session: String,
        ) = row("2026-11-03T18:00:00Z", 10.0).copy(title = title, subtitle = session)
        val here = listOf(set("Squat", "Freestyle #1"))
        val file = listOf(set("Row", "Freestyle #1"), set("Curl", "Freestyle #1"), set("Dip", "Freestyle #2"))
        assertEquals(
            listOf("Freestyle #3", "Freestyle #3", "Freestyle #2"),
            file.withSessionsOfTheirOwn(here, emptyList()).map { it.subtitle },
        )
        // Its other exercise is the one here: the session is this one, and is made whole.
        assertEquals(file, file.withSessionsOfTheirOwn(here, here))
    }

    /** A stair machine costs more than a house's stairs, by whichever road it came. */
    @Test
    fun aStairMachineOfAFileIsCostedAsOne() {
        val stairs = ACTIVITY_CATALOG.first { it.code == "STAIRS" }
        listOf(
            "StairMaster",
            "Step-Mill",
            "Stair Machine (Floors)",
            "Stair Climbing Machine",
            "Stair Treadmill",
        ).forEach {
            assertEquals("STAIRS", activityCodeFor(it))
            assertEquals(it, 9.3, importedMet(stairs, it), 0.0)
        }
        assertEquals(stairs.met, importedMet(stairs, "Stairs"), 0.0)
        val row = ACTIVITY_CATALOG.first { it.code == "ROWING_MACHINE" }
        assertEquals(row.met, importedMet(row, "Stairmaster and row"), 0.0)
    }

    /** Between two steps of a template stands the rest the player counts, and none after the last. */
    @Test
    fun aPlanKeepsTheRestBetweenItsSteps() {
        fun step(code: String, rest: Int) = RoutineBlock(
            listOf(RoutineExercise(routineId = 1, position = 0, activityCode = code, durationMinutes = 5.0, sets = 1)),
            restSeconds = rest,
        )
        val blocks = plannedExerciseBlocks(listOf(step("BENCH_PRESS", 90), step("SQUATS", 0), step("BARBELL_ROW", 60)))

        assertEquals(4, blocks.size)
        val rest = blocks[1].steps.single()
        assertEquals(PlannedExerciseStep.EXERCISE_PHASE_REST, rest.exercisePhase)
        assertEquals(90L, (rest.completionGoal as ExerciseCompletionGoal.DurationGoal).duration.seconds)
    }
}

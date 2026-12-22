package com.pwnall.health

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.SensorBuilder
import java.time.LocalDate
import java.time.ZoneId

/** One exercise of a template done as planned, as Log writes it. */
internal fun plannedOutcome(exercise: RoutineExercise): RoutineOutcome =
    plannedOutcomes(listOf(RoutineBlock(listOf(exercise)))).single()

/**
 * A session against the clock where nobody watches it: the rest between a superset's rounds, the cues
 * the phone's alarm gives for a page off the screen, the set a tracker counts, and what reaches the
 * journal of it all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RoutineSessionTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    private val profile = UserProfile(sex = "MALE", weightKg = 80.0, heightCm = 180, birthDate = "1996-06-15")
    private val sensors = shadowOf(context.getSystemService(SensorManager::class.java))

    private fun planned(code: String, vararg sets: RoutineSet) = RoutineExercise(
        routineId = 1,
        position = 0,
        activityCode = code,
        durationMinutes = routineSetsMinutes(sets.toList()),
        setsJson = routineSetsJson(sets.toList()),
    )

    private val press = planned("BENCH_PRESS", RoutineSet(10, 60.0, restSeconds = 90), RoutineSet(8, 60.0))
    private val plank = planned("PLANK", RoutineSet(seconds = 60, restSeconds = 30), RoutineSet(seconds = 45))

    @After
    fun close() = db.close()

    @Test
    fun aSupersetRestsBetweenItsRoundsForTheLongerOfItsRests() {
        val phases = routinePhases(
            listOf(RoutineBlock(listOf(press, plank), superset = true, restSeconds = 120), RoutineBlock(listOf(plank))),
        )

        val round = phases.drop(1).take(6)
        assertEquals(listOf("BENCH_PRESS", "PLANK", null, "BENCH_PRESS", "PLANK", null), round.map(::codeOf))
        assertEquals(listOf(90, 120), round.filter { it.kind == PhaseKind.REST }.map { it.seconds })
        // After a timed set the rest runs out by itself; it is the plank's, the round's last.
        assertFalse(round[2].manual)
        assertEquals(round[1].index, round[2].owner)
    }

    private fun codeOf(phase: RoutinePhase) = phase.exercise?.activityCode

    /** The page's minutes, the plan's on the calendar and the journal's are one figure, rests and all. */
    @Test
    fun aTemplateSaysTheMinutesItsSessionIsLoggedWith() {
        val blocks = listOf(
            RoutineBlock(listOf(press, plank), superset = true, restSeconds = 120),
            RoutineBlock(listOf(plank.copy(position = 2))),
        )
        val rows = routineRows(blocks)
        val served = routinePhases(blocks).filter { it.kind != PhaseKind.READY }.sumOf { it.seconds } / 60.0

        val logged = sessionRows(context.resources, profile, plannedOutcomes(blocks), LocalDate.now(), 0L)

        assertEquals(served, plannedMinutes(rows), 1e-9)
        assertEquals(served, logged.sumOf { it.durationMinutes ?: 0.0 }, 1e-9)
        val totals = routineTotals(blocks, profile.restingKcalPerHour(), profile.weightKg)
        assertEquals(Math.round(logged.sumOf { it.calories }).toInt(), totals.kcal)
        assertEquals(Math.round(served).toInt(), totals.minutes)
    }

    @Test
    fun theClockEndsEveryStretchUpToTheFirstThatWaits() {
        val phases = routinePhases(listOf(RoutineBlock(listOf(plank), restSeconds = 20), RoutineBlock(listOf(press))))

        // Get ready 5, 60, rest 30, 45, rest 20 — and then a set of reps, which waits.
        val ends = clockedEnds(phases, 0, startedAt = 1_000L)
        assertEquals(listOf(1, 2, 3, 4, 5), ends.map { it.first })
        assertEquals(listOf(6_000L, 66_000L, 96_000L, 141_000L, 161_000L), ends.map { it.second })
        // Nothing for a set of reps; the rest after it is told once its suggested time is up, and is the last.
        assertTrue(clockedEnds(phases, 5, startedAt = 0L).isEmpty())
        assertEquals(listOf(7 to 90_000L), clockedEnds(phases, 6, startedAt = 0L))
        // While the set is asked about, the rest after it runs from the end of the set.
        assertEquals(7 to 95_000L, restBehindQuestion(phases, 5, askedAt = 5_000L))
        assertNull(restBehindQuestion(phases, 4, askedAt = 5_000L))
    }

    @Test
    @Suppress("DEPRECATION") // The shadow's plain fields; what replaces them is not in every version it runs.
    fun aRestThatEndsBehindADarkScreenIsToldAndTheNextOneBooked() {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val now = SystemClock.elapsedRealtime()
        val recents = shadowOf(context.getSystemService(ActivityManager::class.java))
        recents.setAppTasks(listOf(Shadow.newInstanceOf(ActivityManager.AppTask::class.java)))

        SessionAlarm.book(
            context,
            "Push day",
            listOf(SessionCue(now + 60_000, "Rest"), SessionCue(now + 90_000, "Plank")),
        )
        val first = checkNotNull(alarms.scheduledAlarms.single())
        assertEquals(now + 60_000, first.triggerAtMs)
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, first.type)

        SessionAlarm.ring(context, shadowOf(first.operation).savedIntent)
        assertNotNull(notices.getNotification(NotificationIds.WORKOUT_SESSION))
        val second = checkNotNull(alarms.scheduledAlarms.single())
        assertEquals(now + 90_000, second.triggerAtMs)

        SessionAlarm.cancel(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(notices.getNotification(NotificationIds.WORKOUT_SESSION))
        // Held back past both, it tells the one that goes on now, and books nothing gone by.
        SystemClock.setCurrentTimeMillis(now + 100_000)
        SessionAlarm.ring(context, shadowOf(first.operation).savedIntent)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        val told = notices.getNotification(NotificationIds.WORKOUT_SESSION)
        assertEquals("Plank", told.extras.getString(android.app.Notification.EXTRA_TEXT))
        SessionAlarm.cancel(context)
        // Swiped out of Recents, the session is gone: nothing is told of it, and nothing more booked.
        recents.setAppTasks(emptyList())
        SystemClock.setCurrentTimeMillis(now + 60_000)
        SessionAlarm.ring(context, shadowOf(first.operation).savedIntent)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(notices.getNotification(NotificationIds.WORKOUT_SESSION))
        // An intent with nothing in it says nothing.
        SessionAlarm.ring(context, Intent())
        assertNull(notices.getNotification(NotificationIds.WORKOUT_SESSION))
        // And a phone that does not let the app notify is known to say nothing.
        assertTrue(SessionAlarm.canRing(context))
        shadowOf(context).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(SessionAlarm.canRing(context))
    }

    @Test
    fun aSetGoesOnBeingCountedThroughAPauseAndTheNextOneStartsAfresh() {
        sensors.addSensor(SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build())
        val trackers = SetTrackers(context)

        trackers.follow(1, "JUMP_ROPE", running = true)
        val first = checkNotNull(trackers.of(1))
        assertNull(trackers.of(2))
        assertEquals(1, sensors.listeners.size)

        trackers.follow(1, "JUMP_ROPE", running = true, paused = true)
        assertTrue(sensors.listeners.isEmpty())
        trackers.follow(1, "JUMP_ROPE", running = true)
        assertTrue(first === trackers.of(1))
        assertEquals(1, sensors.listeners.size)

        // The same exercise, a set later: another count.
        trackers.follow(3, "JUMP_ROPE", running = true)
        assertFalse(first === trackers.of(3))
        assertEquals(1, sensors.listeners.size)
        // And nothing listens over a rest, or for an exercise no phone can follow.
        trackers.follow(4, "", running = false)
        assertNull(trackers.of(4))
        assertTrue(sensors.listeners.isEmpty())

        // One come back to half a minute in was done in part before anything listened.
        trackers.follow(5, "JUMP_ROPE", running = true) { 30_000L }
        assertTrue(checkNotNull(trackers.of(5)).interrupted)
        assertTrue(sensors.listeners.isEmpty())
        trackers.stop()
    }

    /** The question about a set is neither set nor rest, and nothing runs out behind it but the rest it stands over. */
    @Test
    fun theStretchAfterAQuestionBeginsWhereItShould() {
        val rest = RoutinePhase(PhaseKind.REST, 60)
        assertEquals(10_000L, begunAfterQuestion(rest, askedAt = 10_000L, now = 40_000L))
        assertEquals(140_000L, begunAfterQuestion(rest, askedAt = 10_000L, now = 200_000L))
        assertEquals(10_000L, begunAfterQuestion(rest.copy(manual = true), askedAt = 10_000L, now = 200_000L))
        assertEquals(40_000L, begunAfterQuestion(RoutinePhase(PhaseKind.EXERCISE, 60), 10_000L, 40_000L))
        assertEquals(40_000L, begunAfterQuestion(null, askedAt = 10_000L, now = 40_000L))
    }

    @Test
    fun aFreestyleSetWaitingForItsRepsKeepsItsWeightInAnotherUnitAndCanBeDropped() {
        val pound = loadUnitFactor(imperial = true)
        val begun = FreestyleState(code = "BENCH_PRESS", sets = listOf(FreeSet("BENCH_PRESS", 40, 10, 60.0)))
            .copy(sessionStart = 0L, setEnd = 50_000L)
            .beginning(80_000L)
        val asked = begun.stopping(100_000L, counted = true, unitFactor = 1.0)
        assertEquals("60", asked.entryLoad)

        // Kept, and opened again on a profile switched to pounds: the same bar, not a lighter one.
        val reopened = freestyleState(asked.json()).inUnit(pound)
        assertEquals("132.28", reopened.entryLoad)
        val done = reopened.copy(entryReps = "8").entered(pound)
        assertEquals(60.0, done.sets.last().loadKg ?: 0.0, 0.01)

        val dropped = asked.dropped()
        assertTrue(dropped.idle)
        assertEquals(1, dropped.sets.size)
        // Twenty seconds of it and the thirty before it are the rest since the set that was done.
        assertEquals(50_000L, dropped.setEnd)
        assertEquals(0, dropped.sets.last().rest)

        // The first set dropped leaves no session behind: nothing to finish, and no screen kept on for it.
        val first = FreestyleState(code = "BENCH_PRESS").beginning(80_000L).stopping(100_000L, true, 1.0).dropped()
        assertFalse(first.started)
    }

    /** A template in minutes alone, its set counted by the phone: the count is in the journal, and the bar with it. */
    @Test
    fun whatThePhoneCountedOfAPlanInMinutesReachesTheJournal() {
        val curl = RoutineExercise(
            routineId = 1,
            position = 0,
            activityCode = "BICEPS_CURL",
            durationMinutes = 2.0,
            loadKg = 12.0,
        )
        val outcome = plannedOutcome(curl).copy(done = listOf(SetDone(null, 120, 0, reps = 14)))

        val row = sessionRows(context.resources, profile, listOf(outcome), LocalDate.now(), 0L).single()

        assertEquals(14, row.reps)
        assertEquals(12.0, row.loadKg ?: 0.0, 1e-9)
        assertEquals(1, JSONObject(checkNotNull(row.measurementPayloadJson)).getJSONArray("sets").length())
    }

    @Test
    fun aSessionOfAnEarlierDayIsCostedAtTheWeightOfThatDay() = runBlocking {
        val day = LocalDate.now().minusDays(10)
        val weighed = day.minusDays(1)
        db.dao().saveProfile(profile)
        val _ = db.saveJournalEvent(
            JournalEntry(
                day = weighed.toString(),
                occurredAt = weighed.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                kind = KIND_MEASUREMENT,
                title = "",
                calories = 0.0,
                measurementWeightKg = 100.0,
            ),
        )

        val _ = logSession(context, db, profile, listOf(plannedOutcome(press)), day = day)

        val row = db.dao().journalOnNow(day.toString()).single()
        val heavier = netActivityCalories(
            checkNotNull(row.met),
            profile.restingKcalPerHour(weightKg = 100.0, year = day.year),
            checkNotNull(row.durationMinutes),
        )
        assertEquals(heavier, row.calories, 1e-6)
        assertNotNull(row.zoneOffsetSeconds)
    }
}

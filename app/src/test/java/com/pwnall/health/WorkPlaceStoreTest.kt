package com.pwnall.health

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.edit
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The workplace checks' memory where a check and a person meet: a check decides on the memory it
 * read, and in the half minute its fix takes a tap, an Undo or the switch can write their own. What
 * is decided is WorkPlaceTest's; this is [WorkPlaceStore] over the platform's SharedPreferences,
 * which Robolectric runs on the JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkPlaceStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val start = LocalDateTime.of(2026, 10, 5, 8, 0).atZone(zone).toInstant().toEpochMilli()
    private val office = WorkPlace(lat = 50.0870, lon = 14.4210, radiusM = 150, accuracyM = 12.0, savedAt = 0L)

    /** What the check that started the session at eight remembers of it. */
    private val own = WorkAutoMemory(ownStart = start, lastInside = start)

    @Before
    fun switchOn() {
        WorkPlaceStore.forget(context)
        WorkPlaceStore.savePlace(context, office)
        WorkPlaceStore.setEnabled(context, true)
        WorkPlaceStore.saveMemory(context, own)
    }

    @Test
    fun aCheckWritesWhatItDecidedWhileNothingElseWroteMeanwhile() {
        val next = own.copy(lastInside = start + WORK_CHECK_EVERY_MS)
        assertTrue(WorkPlaceStore.saveMemoryIf(context, own, next))
        assertEquals(next, WorkPlaceStore.memory(context))
    }

    /** A tap during the fix made the day the person's: the check's stop is not written, nor acted on. */
    @Test
    fun aTapDuringTheFixWinsOverTheCheck() {
        val tapAt = start + 2 * WORK_CHECK_EVERY_MS
        WorkPlaceStore.tapped(context, began = tapAt, now = tapAt)
        val stopped = own.copy(ownStart = 0L, stoppedStart = start, stoppedAt = tapAt)

        assertFalse(WorkPlaceStore.saveMemoryIf(context, own, stopped))
        assertEquals(quietMemory(tapAt, zone), WorkPlaceStore.memory(context))
    }

    /** A Stop past midnight leaves the new day watched, once they have left; one the same day takes the day over. */
    @Test
    fun aStopPastMidnightIsRememberedUntilTheyLeave() {
        WorkPlaceStore.tapped(context, began = start, now = start + 23 * 3_600_000L)
        assertEquals(quietMemory(start, zone).copy(leaveFirst = true), WorkPlaceStore.memory(context))
        WorkPlaceStore.tapped(context, began = start, now = start + 3_600_000L)
        assertEquals(quietMemory(start, zone), WorkPlaceStore.memory(context))
    }

    /**
     * Killed between the memory's write and the timer's, neither the start nor the stop has happened. The next
     * check finds the start still to be made, and the session it was about to stop still its own.
     */
    @Test
    fun aStartOrAStopCutShortIsLeftForTheNextCheck() = runBlocking {
        fun dies(memory: WorkAutoMemory): () -> Boolean = {
            WorkPlaceStore.saveMemory(context, memory)
            error("killed")
        }
        assertTrue(runCatching { WorkClock.autoStart(context, start, dies(own)) }.isFailure)
        assertEquals(own, WorkPlaceStore.memory(context))
        assertEquals(WorkSession() to WorkAutoMemory(), WorkClock.withChecks(context, zone))

        onTheClock(start)
        val end = start + 8 * WORK_CHECK_EVERY_MS
        val stopped = WorkAutoMemory(lastInside = end, stoppedStart = start, stoppedAt = end + 1)
        assertTrue(runCatching { WorkClock.autoStop(context, start, end, dies(stopped)) }.isFailure)
        val (session, memory) = WorkClock.withChecks(context, zone)
        assertEquals(WorkState.RUNNING, session.state)
        assertEquals(own.copy(lastInside = end, awayChecks = WORK_AWAY_CHECKS - 1), memory)
        assertEquals(memory, WorkPlaceStore.memory(context))
    }

    /** Refused by the memory, a check neither starts nor stops anything. */
    @Test
    fun aRefusedCheckLeavesTheTimerAlone() = runBlocking {
        assertNull(WorkClock.autoStart(context, start) { false })
        onTheClock(start)
        assertFalse(WorkClock.autoStop(context, start, start + WORK_CHECK_EVERY_MS) { false }.moved)
        assertEquals(WorkState.RUNNING, WorkClock.read(context).state)
        // Switched off a moment ago, with nothing remembered before or since: the memory looks the same.
        WorkPlaceStore.setEnabled(context, false)
        assertFalse(WorkPlaceStore.saveMemoryIf(context, WorkAutoMemory(), own))
    }

    /** What follows a start, the forgotten-stop check, the widget and the notice, can fail: whose it is, is written. */
    @Test
    fun aStartIsTheChecksOwnBeforeAnythingElseIsDone() = runBlocking {
        allowChecks()
        WorkPlaceStore.saveMemory(context, WorkAutoMemory())
        val manager = shadowOf(context.getSystemService(LocationManager::class.java))
        manager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        manager.simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = office.lat
                longitude = office.lon
                accuracy = 10f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        // WorkManager is not there in a test to take the forgotten-stop check, and throws.
        val _ = runCatching { WorkPlaceChecks.check(context) }
        val session = WorkClock.read(context)
        assertEquals(WorkState.RUNNING, session.state)
        assertEquals(session.sessionStart, WorkPlaceStore.memory(context).ownStart)
    }

    /** The usual hours are read from the sessions, so whatever writes or deletes one moves the alarm too. */
    @Test
    fun aSessionWrittenDeletedOrRestoredBooksTheChecksAgain() = runBlocking {
        allowChecks()
        WorkPlaceStore.saveMemory(context, WorkAutoMemory())
        val db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        db.reminderApp = RuntimeEnvironment.getApplication()
        suspend fun booked(write: suspend () -> Unit): Boolean {
            WorkPlaceStore.setNextCheckAt(context, 0L)
            write()
            return WorkPlaceStore.snapshot(context).nextCheckAt != 0L
        }
        val session = checkNotNull(workEntry(listOf(WorkSegment(start, start + 3_600_000L)), "Work", zone))
        var id = 0L
        assertTrue(booked { id = db.saveJournalEvent(session) })
        val file = File(context.cacheDir, "copy.json")
        file.outputStream().use { LocalBackup.export(db, it, null, null, null, "another-phone") }
        assertTrue(booked { db.deleteJournalEvent(id) })
        assertTrue(booked { assertTrue(importStaged(context, db, file, null, false) is ImportOutcome.Merged) })

        // Not by a row that says no hours, nor inside a transaction, nor with the feature off.
        assertFalse(
            booked {
                id = db.saveJournalEvent(moodEntry({ "Mood" }, Mood.FUN, null, LocalDate.of(2026, 10, 5)))
            },
        )
        assertFalse(booked { db.deleteJournalEvent(id) })
        assertFalse(booked { db.withTransaction { id = db.saveJournalEvent(session) } })
        WorkPlaceStore.setEnabled(context, false)
        assertFalse(booked { db.deleteJournalEvent(id) })
        db.close()
    }

    private fun allowChecks() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    /** A session running since [from], as its start left it. */
    private fun onTheClock(from: Long) =
        context.getSharedPreferences("work_clock", Context.MODE_PRIVATE).edit(commit = true) {
            putString("state", WorkState.RUNNING.name)
            listOf("sessionStart", "openSince", "changedAt").forEach { putLong(it, from) }
        }

    /** A check finishing after the switch went off, or after Remove, writes nothing back. */
    @Test
    fun noMemoryIsWrittenOnceTheFeatureIsOffOrThePointGone() {
        WorkPlaceStore.setEnabled(context, false)
        WorkPlaceStore.saveMemory(context, own)
        assertEquals(WorkAutoMemory(), WorkPlaceStore.memory(context))

        WorkPlaceStore.forget(context)
        WorkPlaceStore.setEnabled(context, true)
        WorkPlaceStore.saveMemory(context, own)
        assertEquals(WorkAutoMemory(), WorkPlaceStore.memory(context))
    }

    /**
     * A session of the person's left on the clock since yesterday, running or paused, is no reason to skip
     * today: it ends at its cap or as a pause that lasted too long, and the arrival after that is looked for.
     * The app's own package is instrumented so that it reads the clock set here.
     */
    @Config(instrumentedPackages = ["com.pwnall.health"])
    @Test
    fun aSessionLeftOverFromYesterdayDoesNotTakeTodaysChecksAway() = runBlocking {
        allowChecks()
        WorkPlaceStore.saveMemory(context, quietMemory(start, zone))
        val today = LocalDate.of(2026, 10, 6)
        fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val window = { day: LocalDate -> WorkCheckWindow(at(day, 7), at(day, 7), at(day, 21)) }
        SystemClock.setCurrentTimeMillis(at(today, 6))
        listOf(WorkState.RUNNING, WorkState.PAUSED).forEach { state ->
            context.getSharedPreferences("work_clock", Context.MODE_PRIVATE).edit(commit = true) {
                putString("state", state.name)
                putLong("sessionStart", start)
                putLong("openSince", if (state == WorkState.RUNNING) start else 0L)
                putString("segments", "")
            }
            WorkPlaceChecks.reschedule(context, window)
            assertEquals(at(today, 7), WorkPlaceStore.snapshot(context).nextCheckAt)
        }
    }

    /** A session the app follows has its next round without the day's rows being read for a window. */
    @Test
    fun aFollowedSessionsNextRoundNeedsNoWindow() = runBlocking {
        allowChecks()
        onTheClock(start)
        val before = System.currentTimeMillis()
        WorkPlaceStore.setLastLookAt(context, before)
        WorkPlaceChecks.reschedule(context)
        assertEquals(before + WORK_CHECK_EVERY_MS, WorkPlaceStore.snapshot(context).nextCheckAt)
        assertFalse(context.getDatabasePath(DATABASE_FILE).exists())
    }

    /** The fix that saves the workplace is a fresh one or none; a check makes do with a minute-old one. */
    @Test
    fun aPositionFromTheRoadIsNotSavedAsTheWorkplace() = runBlocking {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = context.getSystemService(LocationManager::class.java)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        val road = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = office.lat
            longitude = office.lon
            accuracy = 10f
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - Duration.ofSeconds(90).toNanos()
        }
        shadowOf(manager).simulateLocation(road)

        assertNull(workplaceFix(context, timeoutMs = 50, orLastKnown = false))
        assertEquals(
            PlaceFix(office.lat, office.lon, 10.0),
            workplaceFix(context, timeoutMs = 50, orLastKnown = true),
        )
    }
}

package com.pwnall.health

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.edit
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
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
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

private const val MINUTE = 60_000L

/**
 * The work timer's stopped session after its process was killed: the payload the Stop left in the
 * preferences is all there is, and opening the Work screen has to turn it into exactly one row.
 * What is decided is WorkClockStateTest's, over a list; this is [WorkClock.settle] itself over the
 * platform's SharedPreferences and Room on SQLite, which Robolectric runs on the JVM, so it is run
 * by every `check` and not by whoever remembers to attach a phone. The rows go to a database in
 * memory, which `settle` is handed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkClockSettleTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()

    private val start = LocalDateTime.of(2001, 3, 5, 9, 0).atZone(zone).toInstant().toEpochMilli()
    private val entry = checkNotNull(workEntry(listOf(WorkSegment(start, start + 8 * 3_600_000L)), "Work", zone))

    private fun prefs() = context.getSharedPreferences("work_clock", Context.MODE_PRIVATE)

    private suspend fun workRows() = db.dao().journalOnNow(entry.day).filter { it.kind == KIND_WORK }

    /** What the Stop's one write leaves when the process dies right after it. */
    private fun leavePending() = prefs().edit(commit = true) { putString("pending", entry.measurementPayloadJson) }

    @After
    fun close() = db.close()

    @Test
    fun aStopKilledBeforeRoomIsWrittenOnceHoweverOftenTheScreenOpens() = runBlocking {
        leavePending()
        WorkClock.settle(context, db)
        WorkClock.settle(context, db)
        assertEquals(listOf(start), workRows().map { it.occurredAt })
        assertNull(prefs().getString("pending", null))
    }

    /**
     * The same through Room: the row an Undo cut short left behind is rewritten in place by the
     * session's next Stop, which starts where it did, and the journal holds the longer day once.
     */
    @Test
    fun aRowAnUndoLeftBehindGivesWayToTheSessionsNextStop() = runBlocking {
        val longer = checkNotNull(workEntry(listOf(WorkSegment(start, start + 10 * 3_600_000L)), "Work", zone))
        db.saveJournalEvent(entry)
        prefs().edit(commit = true) { putString("pending", longer.measurementPayloadJson) }
        WorkClock.settle(context, db)
        assertEquals(listOf(longer.measurementPayloadJson), workRows().map { it.measurementPayloadJson })
        assertNull(prefs().getString("pending", null))
    }

    @Test
    fun aRowWrittenBeforeTheKillIsNotWrittenAgain() = runBlocking {
        db.saveJournalEvent(entry)
        leavePending()
        WorkClock.settle(context, db)
        assertEquals(listOf(start), workRows().map { it.occurredAt })
        assertNull(prefs().getString("pending", null))
    }

    /** The same with the row filed on another day than the phone's zone now gives it. */
    @Test
    fun aRowFiledOnAnotherDayIsNotWrittenAgain() = runBlocking {
        db.saveJournalEvent(entry.copy(day = "2001-03-04"))
        leavePending()
        WorkClock.settle(context, db)
        assertEquals(listOf("2001-03-04"), db.dao().allJournal().map { it.day })
        assertNull(prefs().getString("pending", null))
    }

    /** A Stop waiting to be written is in the backup made meanwhile. */
    @Test
    fun aBackupWritesTheStopStillWaiting() = runBlocking {
        leavePending()
        WorkClock.writeWaiting(context, db)
        assertEquals(listOf(start), workRows().map { it.occurredAt })
        assertNull(prefs().getString("pending", null))
    }

    /** Undo puts a session back on the clock, up to now: not over one typed in since it was stopped. */
    @Test
    fun aStoppedSessionIsNotPutBackOverOneTypedInSince() = runBlocking {
        val typed = WorkSegment(start + 9 * 3_600_000L, start + 10 * 3_600_000L)
        db.saveJournalEvent(entry)
        db.saveJournalEvent(checkNotNull(workEntry(listOf(typed), "Work", zone, typed = true)))
        val back = WorkClock.reopen(context, start, now = start + 11 * 3_600_000L, into = db)
        assertEquals(WorkReopened.OVERLAP, back)
        assertEquals(setOf(start, typed.from), workRows().map { it.occurredAt }.toSet())
    }

    /**
     * Undo pressed on the stop's notice, refused for a session typed in since: it says so, and takes nothing
     * over. The day kept quiet for a session that did not come back would start nothing more.
     */
    @Test
    fun anUndoThatCannotPutTheSessionBackSaysSoAndLeavesTheDayWatched() = runBlocking {
        val stoppedAt = start + 8 * 3_600_000L
        val memory = WorkAutoMemory(stoppedStart = start, stoppedAt = stoppedAt)
        WorkPlaceStore.savePlace(context, WorkPlace(50.0870, 14.4210, 150, 12.0, savedAt = 0L))
        WorkPlaceStore.setEnabled(context, true)
        WorkPlaceStore.saveMemory(context, memory)
        db.saveJournalEvent(entry)
        val typed = WorkSegment(stoppedAt + 5 * MINUTE, stoppedAt + 20 * MINUTE)
        db.saveJournalEvent(checkNotNull(workEntry(listOf(typed), "Work", zone, typed = true)))

        WorkPlaceChecks.undoStop(context, start, now = stoppedAt + 30 * MINUTE, into = db)

        assertEquals(memory, WorkPlaceStore.memory(context))
        assertEquals(WorkState.IDLE, WorkClock.read(context).state)
        assertEquals(context.getString(R.string.work_save_overlap), notice(NotificationIds.WORK_PLACE_NOTICE))
    }

    /** What is said when the check at the cap ends a forgotten session is said when the screen does it first. */
    @Test
    fun aSessionStoppedAtTheCapAsTheScreenOpensIsTold() = runBlocking {
        db.dao().saveProfile(UserProfile(sex = "MALE", weightKg = 70.0, heightCm = 175, birthDate = "1990-01-01"))
        onTheClock(WorkState.RUNNING, "openSince" to start)
        WorkClock.settle(context, db)
        assertEquals(WorkState.IDLE, WorkClock.read(context).state)
        assertTrue(workFlag(workRows().single(), WORK_CAPPED))
        assertEquals(context.getString(R.string.work_capped_body), notice(NotificationIds.WORK_OVERRUN))
    }

    /**
     * Paused from the widget seventeen hours in, the check at the cap held back by the battery saver: there is
     * nothing left to pause. The session ends at the cap, the face says so, and so does the notice.
     */
    @Test
    fun aPausePastTheCapEndsTheSessionAndIsTold() = onTheAppsOwnDatabase { app ->
        onTheClock(WorkState.RUNNING, "openSince" to start)
        val step = WorkClock.act(context, WorkState.RUNNING, WorkState.PAUSED, start + 17 * 60 * MINUTE)
        assertEquals(WorkState.IDLE, WorkClock.read(context).state)
        assertTrue(workFlag(app.dao().allJournal().single { it.kind == KIND_WORK }, WORK_CAPPED))
        assertEquals(context.getString(R.string.work_capped_body), notice(NotificationIds.WORK_OVERRUN))
        val hours = workDurationText(context.resources, (WORK_CAP_MS / MINUTE).toInt())
        assertEquals(
            context.getString(R.string.work_flash_stopped, hours),
            workFlashWord(context.resources, WorkState.RUNNING, step),
        )
    }

    /** Stopped at half past midnight, still at work: the new day waits for them to leave, the one before is theirs. */
    @Test
    fun aStopPastMidnightWaitsForThemToLeave() = onTheAppsOwnDatabase {
        WorkPlaceStore.savePlace(context, WorkPlace(50.0870, 14.4210, 150, 12.0, savedAt = 0L))
        WorkPlaceStore.setEnabled(context, true)
        onTheClock(WorkState.RUNNING, "openSince" to start)
        val step = WorkClock.act(context, WorkState.RUNNING, WorkState.IDLE, start + 15 * 60 * MINUTE + 30 * MINUTE)
        assertTrue(step.moved)
        assertEquals(quietMemory(start, zone).copy(leaveFirst = true), WorkPlaceStore.memory(context))
    }

    /** [test] on the database a tap writes to, with the reminders on and a WorkManager for the tap to tell. */
    private fun onTheAppsOwnDatabase(test: suspend (StepsDb) -> Unit) = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
        val app = StepsDb.get(context)
        try {
            app.dao().saveProfile(UserProfile(sex = "MALE", weightKg = 70.0, heightCm = 175, birthDate = "1990-01-01"))
            test(app)
        } finally {
            // Off the test thread, which Robolectric makes the main one and Room refuses a blocking call on.
            withContext(Dispatchers.IO) { app.clearAllTables() }
        }
    }

    /** What the screen and the widget count the session on the clock by is the clock it began on. */
    @Test
    fun theSessionOnTheClockCarriesTheClockItBeganOn() {
        assertEquals(zone, WorkClock.snapshot(context).zone)
        onTheClock(WorkState.RUNNING, "openSince" to start)
        prefs().edit(commit = true) { putString("zone", "America/Los_Angeles") }
        assertEquals(ZoneId.of("America/Los_Angeles"), WorkClock.snapshot(context).zone)
    }

    /** Paused in Los Angeles and written down in Berlin: the evening shift is still that evening's. */
    @Test
    fun aSessionIsFiledByTheClockItBeganOn() = runBlocking {
        val losAngeles = ZoneId.of("America/Los_Angeles")
        val from = LocalDateTime.of(2001, 3, 5, 18, 0).atZone(losAngeles).toInstant().toEpochMilli()
        val to = from + 120 * MINUTE
        onTheClock(WorkState.PAUSED, "sessionStart" to from)
        prefs().edit(commit = true) {
            putString("zone", losAngeles.id)
            putString("segments", encodeWorkSegments(listOf(WorkSegment(from, to))))
            putLong("changedAt", to)
        }
        WorkClock.settle(context, db)
        val row = db.dao().journalOnNow("2001-03-05").single { it.kind == KIND_WORK }
        assertEquals(from, row.occurredAt)
        assertEquals(-8 * 3_600, row.zoneOffsetSeconds)
    }

    /**
     * A file holding an older version of a session stopped a moment ago, whose row is still to be written: the
     * restore writes that row first and finds it there, or the hours would come in twice.
     */
    @Test
    fun aRestoreFindsTheStopStillWaiting() = runBlocking {
        val phone = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        val file = File(context.cacheDir, "copy.json")
        val older = WorkSegment(start + 5 * MINUTE, start + 65 * MINUTE)
        phone.saveJournalEvent(checkNotNull(workEntry(listOf(older), "Work", zone)))
        file.outputStream().use { LocalBackup.export(phone, it, null, null, null, "another-phone") }
        phone.close()
        leavePending()
        val outcome = importStaged(context, db, file, password = null, profileOnly = false)
        assertTrue(outcome is ImportOutcome.Merged)
        assertEquals(listOf(entry.measurementPayloadJson), workRows().map { it.measurementPayloadJson })
        assertNull(prefs().getString("pending", null))
    }

    /** The timer as the preferences hold it, in [state] since [start], with [more] over it. */
    private fun onTheClock(state: WorkState, vararg more: Pair<String, Long>) = prefs().edit(commit = true) {
        putString("state", state.name)
        (listOf("sessionStart" to start, "changedAt" to start) + more).forEach { (key, at) -> putLong(key, at) }
    }

    private fun notice(id: Int): String? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)
            ?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    @Before
    fun noticesAreAllowed() = shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /** The Stop on a notification an hour old names its own session, and leaves the one started since. */
    @Test
    fun aStopForAnotherSessionLeavesThisOne() = runBlocking {
        prefs().edit(commit = true) {
            putString("state", WorkState.RUNNING.name)
            putLong("sessionStart", start)
            putLong("openSince", start)
        }
        val now = start + 3_600_000L
        val step = WorkClock.act(context, WorkState.RUNNING, WorkState.IDLE, now, only = start - 1)
        assertFalse(step.moved)
        assertEquals(start, step.session.sessionStart)
    }
}

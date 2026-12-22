package com.pwnall.health

import androidx.room.Room
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config

/** The end a route is given when nobody finished it while it was walked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class OpenTrackTest {
    private lateinit var db: StepsDb
    private val minute = 60_000L
    private val evening = 1_780_000_000_000L
    private val morning = evening + 12 * 60 * minute

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    private suspend fun walkWithFixes(vararg fixes: Pair<Long, Boolean>): Long {
        val id = db.dao().insertTrack(TrackEntity(startedAt = evening))
        fixes.forEach { (at, accepted) ->
            db.dao().insertPoint(
                TrackPointEntity(
                    trackId = id,
                    timestamp = at,
                    lat = 0.0,
                    lon = 0.0,
                    altitudeM = null,
                    accuracyM = null,
                    speedMps = null,
                    provider = "gps",
                    accepted = accepted,
                ),
            )
        }
        return id
    }

    @Test
    fun aWalkLeftOpenOverARestartEndsAtItsLastFix() = runBlocking {
        val id = walkWithFixes(evening + 30 * minute to true, evening + 31 * minute to false)

        // Looked at by the widget or a backup it reads as paused, and is not written.
        val seen = checkNotNull(db.dao().openTrackSeen(now = morning, bootedAt = morning - minute))
        assertEquals(evening + 30 * minute, seen.pausedAt)
        assertNull(db.dao().activeTrackNow()?.pausedAt)

        val open = checkNotNull(db.dao().openTrackNow(now = morning, bootedAt = morning - minute))
        db.dao().endTrack(open.id, morning)

        val walk = db.dao().allTracks().single { it.id == id }
        assertEquals(evening + 30 * minute, walk.endedAt)
        assertNull(walk.pausedAt)
        assertEquals(30 * minute, walk.movingMillis(morning))
    }

    @Test
    fun aWalkWhosePhoneStayedOnIsStillGoing() = runBlocking {
        val id = walkWithFixes(evening + 30 * minute to true)

        val open = checkNotNull(db.dao().openTrackNow(now = morning, bootedAt = evening - minute))

        assertNull(open.pausedAt)
        db.dao().endTrack(id, morning)
        assertEquals(morning, db.dao().allTracks().single().endedAt)
    }

    /** Its last fix is the evening's, and the morning's half a kilometre is ahead of it. */
    @Test
    fun aWalkTakenUpAgainInTheMorningGoesOn() = runBlocking {
        val id = walkWithFixes(evening + 30 * minute to true)
        db.dao().pauseTrack(id, evening + 31 * minute)
        db.dao().resumeTrack(id, morning)

        assertNull(db.dao().openTrackNow(now = morning + 5 * minute, bootedAt = morning + 4 * minute)?.pausedAt)

        // Left again until noon, it stopped when it was last taken up and not the evening before.
        val noon = morning + 4 * 60 * minute
        assertEquals(morning, db.dao().openTrackNow(now = noon, bootedAt = noon - minute)?.pausedAt)
        db.dao().endTrack(id, noon)
        assertEquals(31 * minute, db.dao().allTracks().single().movingMillis(noon))
    }

    /** Hours paused before the last fix are not hours since it. */
    @Test
    fun aLongPauseIsNotTakenForSomebodyAtTheRoute() = runBlocking {
        val id = walkWithFixes(evening + 6 * 60 * minute to true)
        db.dao().pauseTrack(id, evening + minute)
        db.dao().resumeTrack(id, evening + 5 * 60 * minute)

        val now = evening + 8 * 60 * minute
        val open = checkNotNull(db.dao().openTrackNow(now, bootedAt = now - minute))

        assertEquals(evening + 6 * 60 * minute, open.pausedAt)
    }

    @Test
    fun aRouteIsOpenUntilItEnds() = runBlocking {
        val id = walkWithFixes()
        assertTrue(db.dao().isTrackOpen(id))
        db.dao().endTrack(id, morning)
        assertFalse(db.dao().isTrackOpen(id))
    }

    /** Pauses taken up again are counted; the one it was finished from is after the walk. */
    @Test
    fun aWalkFinishedFromItsPauseEndedWhenItWasPaused() = runBlocking {
        val id = walkWithFixes(evening + 5 * minute to true)
        db.dao().pauseTrack(id, evening + 10 * minute)
        db.dao().resumeTrack(id, evening + 15 * minute)
        db.dao().pauseTrack(id, evening + 30 * minute)
        db.dao().endTrack(id, morning)

        val walk = db.dao().allTracks().single()
        assertEquals(evening + 30 * minute to 5 * minute, walk.endedAt to walk.pausedMillis)
        assertEquals(25 * minute, walk.movingMillis(morning))
    }
}

package com.pwnall.health

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The one-tap loggers' bounce guard over a real table, where the clock can stand behind a row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class DuplicateTapDataTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()

    @After
    fun close() = db.close()

    private fun glass(at: Long) = JournalEntry(
        day = "2026-11-18",
        occurredAt = at,
        kind = KIND_WATER,
        title = "Water",
        calories = 0.0,
        servingG = 250.0,
    )

    /**
     * A glass logged at three, then the clock set back to two and the same glass tapped twice: the
     * first tap is a glass, the second its bounce. The glass at three, ahead of the clock now, is not
     * the tap that just landed.
     */
    @Test
    fun aGlassAheadOfTheClockDoesNotHideTheBounceBehindIt() = runBlocking {
        val three = 1_763_478_000_000L
        val two = three - 3_600_000L
        assertTrue(db.logWater(glass(three)))

        assertTrue(db.logWater(glass(two)))
        assertFalse(db.logWater(glass(two + 500L)))

        assertEquals(2, db.dao().allJournal().count { it.kind == KIND_WATER })
    }

    /** The same for a bathroom visit: the day's visit ahead of the clock does not hide the bounce. */
    @Test
    fun aVisitAheadOfTheClockDoesNotHideTheBounceBehindIt() = runBlocking {
        val three = 1_763_478_000_000L
        val two = three - 3_600_000L
        val visit = { at: Long ->
            JournalEntry(day = "2026-11-18", occurredAt = at, kind = KIND_URINATION, title = "", calories = 0.0)
        }
        assertTrue(db.logUrination(visit(three)))

        assertTrue(db.logUrination(visit(two)))
        assertFalse(db.logUrination(visit(two + 500L)))
    }
}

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
import java.time.Instant
import java.time.LocalDate

/** One night, one record: what the phone's estimate does beside a night from anywhere else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class SleepNightDatabaseTest {
    private lateinit var db: StepsDb

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    private fun night(source: String, from: String, to: String) = JournalEntry(
        day = "2026-04-12",
        occurredAt = Instant.parse(to).toEpochMilli(),
        kind = KIND_MEASUREMENT,
        title = "Sleep",
        calories = 0.0,
        sleepStartAt = Instant.parse(from).toEpochMilli(),
        sleepEndAt = Instant.parse(to).toEpochMilli(),
        measurementSource = source,
    )

    private val guess = night(PHONE_ESTIMATE, "2026-04-11T22:00:00Z", "2026-04-12T05:00:00Z")
    private val typed = night("MANUAL", "2026-04-11T21:00:00Z", "2026-04-12T05:30:00Z")

    private suspend fun sources() = db.dao().sleepOn("2026-04-12").map { it.measurementSource }

    @Test
    fun aNightTypedInTakesThePlaceOfTheEstimate() = runBlocking {
        val id = db.saveJournalEvent(guess)
        db.saveJournalEvent(typed)
        assertEquals(listOf("MANUAL"), sources())
        // Its published copy is still in Health Connect, and must not be read back.
        assertTrue(journalTombstoneKeys(id, null).all { key -> db.dao().allTombstones().any { it.recordKey == key } })
    }

    /** The first half of a night, over before midnight, is filed under the day before the rest of it. */
    @Test
    fun theSameHoursAreFoundUnderTheDaysEitherSide() = runBlocking {
        db.saveJournalEvent(typed.copy(day = "2026-04-11"))
        db.saveJournalEvent(typed.copy(day = "2026-04-13"))
        db.saveJournalEvent(typed.copy(day = "2026-04-14"))
        val found = db.dao().sleepAround(LocalDate.parse("2026-04-12")).map { it.day }
        assertEquals(listOf("2026-04-11", "2026-04-13"), found.sorted())
    }

    @Test
    fun aNapLeavesTheEstimateOfTheNight() = runBlocking {
        db.saveJournalEvent(guess)
        db.saveJournalEvent(night("MANUAL", "2026-04-12T12:00:00Z", "2026-04-12T13:00:00Z"))
        assertEquals(listOf(PHONE_ESTIMATE, "MANUAL"), sources())
    }

    @Test
    fun anEstimateIsNotFiledOverANightThatArrivedMeanwhile() = runBlocking {
        db.saveJournalEvent(typed)
        assertFalse(db.saveEstimatedNight(guess))
        assertEquals(listOf("MANUAL"), sources())
    }

    @Test
    fun aNapOnTheDayDoesNotKeepTheNightOut() = runBlocking {
        db.saveJournalEvent(night("HEALTH_CONNECT", "2026-04-12T12:00:00Z", "2026-04-12T13:00:00Z"))
        assertTrue(db.saveEstimatedNight(guess))
        assertEquals(listOf(PHONE_ESTIMATE, "HEALTH_CONNECT"), sources())
    }

    /** Measured before a flight west, the night ends on the day before by the clock here. */
    @Test
    fun aNightMeasuredUnderAnotherDateIsNotEstimatedAgain() = runBlocking {
        db.saveJournalEvent(typed.copy(day = "2026-04-13"))
        assertFalse(db.saveEstimatedNight(guess))
        assertEquals(emptyList<String>(), sources())
    }

    @Test
    fun anEstimateCorrectedByHandMeanwhileStandsAsCorrected() = runBlocking {
        val id = db.saveJournalEvent(guess)
        db.saveJournalEvent(typed.copy(id = id))
        assertFalse(db.saveEstimatedNight(guess.copy(id = id)))
        assertEquals(typed.sleepStartAt, db.dao().sleepOn("2026-04-12").single().sleepStartAt)
    }

    @Test
    fun anEstimateDeletedMeanwhileStaysDeleted() = runBlocking {
        val id = db.saveJournalEvent(guess)
        db.deleteJournalEvent(id)
        assertFalse(db.saveEstimatedNight(guess.copy(id = id, sleepEndAt = guess.sleepEndAt!! + 60_000)))
        assertEquals(emptyList<String>(), sources())
    }

    @Test
    fun anEstimateIsFiledAndThenCorrected() = runBlocking {
        assertTrue(db.saveEstimatedNight(guess))
        val filed = db.dao().estimatedSleepOn("2026-04-12")!!
        assertTrue(db.saveEstimatedNight(filed.copy(sleepEndAt = filed.sleepEndAt!! + 60_000)))
        assertEquals(guess.sleepEndAt!! + 60_000, db.dao().sleepOn("2026-04-12").single().sleepEndAt)
    }
}

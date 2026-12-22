package com.pwnall.health

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the calendar, the measurement form and the profile ask of the journal, over a real table. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RecordShellDataTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    private val at = 1_795_000_000_000L

    @After
    fun close() = db.close()

    private fun row(id: Long, kind: String, minute: Int) = JournalEntry(
        id = id,
        day = "2026-11-18",
        occurredAt = at + minute * 60_000L,
        kind = kind,
        title = "Row $id",
        calories = 0.0,
    )

    /** A workout deleted from the calendar goes with every row of it, each leaving its own tombstone. */
    @Test
    fun aSessionIsDeletedWhole() = runBlocking {
        db.dao().insertJournalEntries((1L..4L).map { row(it, KIND_ACTIVITY, it.toInt()) })

        db.deleteJournalEvents(listOf(1L, 2L, 3L))

        assertEquals(listOf(4L), db.dao().allJournal().map { it.id })
        val left = db.dao().allTombstones().map { it.recordKey }
        listOf(1L, 2L, 3L).forEach { id -> assertTrue("$id", left.containsAll(journalTombstoneKeys(id, null))) }
    }

    /** A row already gone is no reason to keep the others: its tombstone is still left. */
    @Test
    fun aRowAlreadyGoneDoesNotKeepTheRest() = runBlocking {
        db.dao().insertJournalEntries(listOf(row(1L, KIND_WATER, 1)))

        db.deleteJournalEvents(listOf(9L, 1L))

        assertTrue(db.dao().allJournal().isEmpty())
    }

    /** A form for weight and height at once shows the weights; before, it showed no history at all. */
    @Test
    fun theFormForBothHasTheWeightsHistory() = runBlocking {
        db.dao().insertJournalEntries(
            listOf(
                row(1L, KIND_MEASUREMENT, 1).copy(measurementWeightKg = 71.0),
                row(2L, KIND_MEASUREMENT, 2).copy(measurementHeightCm = 178),
                row(3L, KIND_MEASUREMENT, 3).copy(measurementWeightKg = 70.5, measurementHeightCm = 178),
            ),
        )

        assertEquals(listOf(3L, 1L), db.dao().recentMeasurements("BOTH", 10).first().map { it.id })
        assertEquals(listOf(3L), db.dao().recentMeasurements("BOTH", 1).first().map { it.id })
    }

    /** The scale's last word on body fat, at the weight it was read at, past a later weighing silent on it. */
    @Test
    fun bodyFatIsTheLastOneReadWithTheWeightOfItsDay() = runBlocking {
        assertNull(db.dao().latestBodyFat().first())
        db.dao().insertJournalEntries(
            listOf(
                row(1L, KIND_MEASUREMENT, 1).copy(bodyFatPercent = 24.0, measurementWeightKg = 72.0),
                row(2L, KIND_MEASUREMENT, 2).copy(measurementWeightKg = 71.0),
                row(3L, KIND_MEASUREMENT, 3).copy(bodyFatPercent = 22.5),
                row(4L, KIND_MEASUREMENT, 5).copy(measurementWeightKg = 70.5),
            ),
        )

        assertEquals(BodyFatReading(22.5, 71.0), db.dao().latestBodyFat().first())
        db.dao().insertJournalEntries(
            listOf(row(5L, KIND_MEASUREMENT, 4).copy(day = "2020-01-01", bodyFatPercent = 21.0)),
        )
        assertEquals(
            "another day's weight is not its own",
            BodyFatReading(21.0, null),
            db.dao().latestBodyFat().first(),
        )
    }

    /** Only a day's first opening is news to the level's widget. */
    @Test
    fun aDayIsOpenedForTheFirstTimeOnce() = runBlocking {
        val day = AppOpenDay("2026-11-18")
        assertTrue(db.dao().recordAppOpen(day) != -1L)
        assertEquals(-1L, db.dao().recordAppOpen(day))
    }
}

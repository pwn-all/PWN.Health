package com.pwnall.health

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** What an exchange with Health Connect does to the days other sources counted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ExternalStepDaysTest {
    private lateinit var db: StepsDb
    private val today = LocalDate.parse("2026-08-10")
    private val firstDay = today.minusDays(29)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    private suspend fun held() = db.dao().allExternalDays().associate { it.day to it.steps }

    private suspend fun holds(vararg days: Pair<LocalDate, Long>) {
        db.dao().putExternalDays(days.map { (day, steps) -> ExternalDaySteps(day.toString(), steps) })
        db.dao().putExternalOriginDays(
            days.map { (day, steps) ->
                ExternalOriginDaySteps("watch", day.toString(), steps)
            },
        )
    }

    /** A watch's month brought to a new phone by a backup is not lost to a store that never held it. */
    @Test
    fun theDaysOfAnotherPhoneOutliveTheFirstExchange() = runBlocking {
        holds(today.minusDays(2) to 9_000, today.minusDays(1) to 8_000, today to 700)

        db.replaceExternalSteps(reported = emptySet(), mapOf(today.minusDays(1) to 8_500L), emptyList())

        val expected = mapOf("2026-08-08" to 9_000L, "2026-08-09" to 8_500L, "2026-08-10" to 700L)
        assertEquals(expected, held())
        // The share an app had of a total since replaced goes with it.
        assertEquals(listOf("2026-08-08", "2026-08-10"), db.dao().allExternalOriginDays().map { it.day })
    }

    /** A record deleted at its source is gone here as well, once this install has been asking. */
    @Test
    fun aDayNoLongerReportedIsCleared() = runBlocking {
        holds(firstDay.minusDays(1) to 7_000, today.minusDays(2) to 9_000, today.minusDays(1) to 8_000)

        val origins = listOf("2026-08-08", "2026-08-09").map { ExternalOriginDaySteps("watch", it, 8_000) }
        val reported = setOf(today.minusDays(2), today.minusDays(1))
        db.replaceExternalSteps(reported, mapOf(today.minusDays(1) to 8_000L), origins)

        assertEquals(mapOf("2026-07-11" to 7_000L, "2026-08-09" to 8_000L), held())
        assertEquals(listOf("2026-07-11", "2026-08-09"), db.dao().allExternalOriginDays().map { it.day })
    }

    /** Weight allowed on the first evening and steps the next noon: noon is when the steps are first read. */
    @Test
    fun theFirstReadOfStepsIsNotTheFirstExchange() {
        val asked = today.minusDays(1)..today
        assertNull(stepDaysReportedBefore(null, readBefore = false, asked))
        assertEquals(setOf(today.minusDays(1), today), stepDaysReportedBefore(null, readBefore = true, asked))
        assertEquals(setOf(today), stepDaysReportedBefore(setOf("2026-08-01", "2026-08-10"), readBefore = true, asked))
        assertEquals(emptySet<LocalDate>(), stepDaysReportedBefore(emptySet(), readBefore = true, asked))
    }
}

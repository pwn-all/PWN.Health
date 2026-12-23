package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/** The month drawn as dots, and the readings a line on the field is thinned to. */
class CalendarFieldTest {
    @Test
    fun largestDotLeavesItsNeighboursAndItsNumberAlone() {
        val pages = listOf(320f, 360f, 411f, 600f).flatMap { width -> listOf(200f, 290f, 420f).map { width to it } }
        val months = (4..6).flatMap { weeks -> listOf(17f, 27f).map { weeks to it } }
        for ((width, height) in pages) for ((weeks, line) in months) roomy(width, height, weeks, line)
    }

    private fun roomy(width: Float, height: Float, weeks: Int, line: Float) {
        val room = MonthRoom(width, height, weeks, line)
        val seen = "$width x $height, $weeks weeks, $line"
        assertTrue(seen, room.x(1) - room.x(0) >= 2 * room.most)
        if (room.most > 3.5f) assertTrue(seen, room.y(0) + room.most <= room.head + room.down - line)
        assertTrue(seen, room.head + room.down * weeks <= height)
    }

    @Test
    fun moreStepsIsALargerDotUpToTheLargest() {
        val sizes = listOf(0L, 1_000L, 6_000L, 10_000L, 14_000L).map(::stepDot)
        assertEquals(sizes.sorted().distinct(), sizes)
        assertEquals(0f, sizes.first())
        assertEquals(1f, stepDot(40_000))
    }

    @Test
    fun monthTakesAsManyRowsAsItsWeeks() {
        assertEquals(4, monthWeeks(YearMonth.of(2027, 2), 0))
        assertEquals(6, monthWeeks(YearMonth.of(2026, 8), 5))
    }

    @Test
    fun thinnedLineKeepsTheLatestReading() {
        val readings = (0L until 365L).map(::reading)
        val thinned = readings.thinned(40)
        assertTrue(thinned.size <= 40)
        assertEquals(readings.last(), thinned.last())
        assertEquals(readings.take(12), readings.take(12).thinned(40))
    }

    @Test
    fun nearestReadingIsTheLatestUntilAMomentIsPicked() {
        val readings = listOf(reading(10), reading(20), reading(40))
        assertEquals(2, readings.nearestTo(null))
        assertEquals(1, readings.nearestTo(23))
        assertEquals(0, readings.nearestTo(-5))
    }

    private fun reading(at: Long) = VitalReading(
        vital = Vital.HEART_RATE,
        value = 70.0,
        secondary = null,
        occurredAt = at,
        day = "2026-12-01",
        site = null,
        siteName = null,
        status = null,
        source = null,
    )
}

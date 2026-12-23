package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a reading stands on the strip of its row and on the field of its own page. */
class LabPagesTest {
    private fun reading(value: Double, status: LabStatus?) = LabReading(
        marker = LabMarker.GLUCOSE,
        value = value,
        occurredAt = 0L,
        day = "2026-11-01",
        fasting = true,
        ageYears = 35,
        status = status,
    )

    /** The point is inside the tinted part exactly when the words beside it say "in range". */
    @Test
    fun thePointStandsWhereTheWordsSay() {
        val band = LabBand(low = 3.9, high = 5.6)
        val (low, high, inside) = labStrip(band, reading(5.2, LabStatus.NORMAL))!!
        assertTrue(inside in low..high)
        assertTrue(low > 0f && high < 1f)

        // The band's own edge can be the first value outside of it.
        val (_, top, above) = labStrip(band, reading(5.6, LabStatus.ABOVE))!!
        assertTrue(above > top)
        val (bottom, _, below) = labStrip(band, reading(1.2, LabStatus.BELOW))!!
        assertTrue(below < bottom)
    }

    /** A range with one edge runs to the strip's end on its open side, and one with none has no strip. */
    @Test
    fun aRangeWithOneEdgeIsOpenOnTheOtherSide() {
        assertEquals(0f, labStrip(LabBand(high = 5.0), reading(4.0, LabStatus.NORMAL))!!.first)
        assertEquals(1f, labStrip(LabBand(low = 1.0), reading(1.4, LabStatus.NORMAL))!!.second)
        assertNull(labStrip(LabBand(), reading(4.0, null)))
    }

    /** Readings stand by their dates, and one alone in the middle. */
    @Test
    fun readingsStandByTheirDates() {
        assertEquals(listOf(0f, 0.25f, 1f), labFieldPlaces(listOf(100L, 200L, 500L)))
        assertEquals(listOf(0.5f), labFieldPlaces(listOf(100L)))
    }
}

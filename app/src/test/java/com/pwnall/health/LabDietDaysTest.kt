package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Which days of the diary a result is read beside, and what a day with a gap in it can say. */
class LabDietDaysTest {
    private val today = LocalDate.parse("2026-08-08")

    private fun at(day: LocalDate): Long = day.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun reading(marker: LabMarker, value: Double) = LabReading(
        marker = marker,
        value = value,
        occurredAt = at(today),
        day = today.toString(),
        fasting = true,
        ageYears = 50,
        status = marker.status(value, "MALE", 50, true),
    )

    /** A meal of 2 000 kcal with 1 g of saturated fat and 3 g of fibre, [back] days ago. */
    private fun meal(back: Long): JournalEntry = today.minusDays(back).let { day ->
        JournalEntry(
            day = day.toString(),
            occurredAt = at(day),
            kind = "EAT",
            title = "Meal",
            calories = 2_000.0,
            saturatedFatG = 1.0,
            fiberG = 3.0,
        )
    }

    /** Dinner on the evening of a morning draw is no part of the days before it. */
    @Test
    fun whatWasEatenOnTheDrawDayIsNotBeforeIt() {
        val dinner = listOf(meal(0).copy(proteinG = 400.0))
        val draw = listOf(reading(LabMarker.CREATININE, 130.0))
        val person = UserProfile(sex = "MALE", weightKg = 75.0, heightCm = 180, birthDate = "1976-06-15")
        assertNull(sampleContextAdvice(draw, dinner, person, today))
    }

    /** A day with one meal's fibre unknown says nothing about the day's fibre. */
    @Test
    fun aDayWithAnUnknownMealIsNoLowFibreDay() {
        val ldl = listOf(reading(LabMarker.LDL, 3.6))
        val known = (0L until 7L).map(::meal)
        assertEquals("labs-fiber", lipidDietAdvice(ldl, known, today)?.id)
        val dinners = known.map { it.copy(fiberG = null) }
        assertNull(lipidDietAdvice(ldl, known + dinners, today))
    }

    /** The guideline's line is 1000 mg/dL, which the form stores as 11.2905 mmol/L. */
    @Test
    fun aThousandMilligramsOfTriglyceridesIsUrgent() {
        fun urgent(mgDl: Double) = triglyceridesUrgentAdvice(
            listOf(reading(LabMarker.TRIGLYCERIDES, LabMarker.TRIGLYCERIDES.stored(mgDl, imperialUnits = true))),
            imperial = true,
            today = today,
        )
        assertNotNull(urgent(1000.0))
        assertNull(urgent(999.0))
    }
}

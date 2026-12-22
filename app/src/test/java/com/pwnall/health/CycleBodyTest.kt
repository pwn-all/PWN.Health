package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** What the medical history says of a cycle, held against what its dates alone would. */
class CycleBodyTest {
    private val today = LocalDate.of(2026, 8, 20)

    /** Five starts twenty-eight days apart, the last of them eight days ago. */
    private val regular = (0L..4L).map { start(today.minusDays(8 + 28 * it)) }

    private fun start(day: LocalDate) = JournalEntry(
        day = day.toString(),
        occurredAt = 0L,
        kind = KIND_CYCLE,
        title = KIND_CYCLE,
        calories = 0.0,
    )

    private fun answer(kind: HistoryKind, code: String, from: LocalDate, until: LocalDate? = null) = MedicalHistoryRow(
        key = "$kind$code$from",
        kind = kind.name,
        title = code,
        startDay = from.toString(),
        endDay = until?.toString().orEmpty(),
        detail = "",
        updatedAt = 1L,
    )

    @Test
    fun withNoAnswerTheRecordIsReadAsItWas() {
        val summary = cycleSummary(regular, today, cycleBody(emptyList(), today))

        assertEquals(cycleSummary(regular, today), summary)
        assertNotNull(fertileWindow(summary))
    }

    /** No next period, no day of a cycle, no fertile days and no question about where the period is. */
    @Test
    fun aPregnancyPredictsNothing() {
        val body = cycleBody(listOf(answer(HistoryKind.PREGNANCY, "PREGNANT", today.minusDays(3))), today)
        val summary = cycleSummary(regular, today, body)
        val later = today.plusDays(40)

        assertNull(summary.nextExpected)
        assertNull(summary.dayOfCycle)
        assertNull(fertileWindow(summary))
        assertNull(cycleNudge(regular, later, body))
        assertNull(cycleAdvice(regular, 30, today.plusDays(100), body))
        assertNotNull(cycleAdvice(regular, 30, today.plusDays(100)))
        val surge = start(
            today,
        ).copy(kind = KIND_CYCLE_LOG, measurementPayloadJson = """{"cycle":"OVULATION_POSITIVE"}""")
        assertNotNull(CycleFacts(regular + surge, cycleSummary(regular, today), today).fertility())
        assertNull(CycleFacts(regular + surge, summary, today).fertility())
    }

    /** A pill's next bleed is foretold and its fertile days are not, nor those of the cycles under it. */
    @Test
    fun aHormonalMethodKeepsTheNextBleedAndDropsTheFertileDays() {
        val body = cycleBody(
            listOf(answer(HistoryKind.CONTRACEPTION, "COMBINED_PILL", today.minusDays(70))),
            today,
        )
        val summary = cycleSummary(regular, today, body)

        assertEquals(today.plusDays(20), summary.nextExpected)
        assertNull(fertileWindow(summary))
        assertNull(estimatedOvulation(summary))
        // The two cycles from before the pill keep the day their own next start put ovulation on.
        assertEquals(
            listOf(true, false, false, false, false),
            cycleViews(regular, summary, today).map {
                it.fertile !=
                    null
            },
        )
        val late = cycleFlags(summary, today.plusDays(28), CyclePhase.Ordinary(37), 30)
        assertTrue(late.none { it is CycleFlag.Late })
    }

    /** The bleeds of a pill say nothing of the cycles after it. */
    @Test
    fun afterAPillOnlyTheCyclesSinceAreCounted() {
        val stopped = today.minusDays(40)
        val pill = answer(HistoryKind.CONTRACEPTION, "COMBINED_PILL", today.minusDays(400), stopped)
        val body = cycleBody(listOf(pill), today)

        assertEquals(1, cycleSummary(regular, today, body).recordedCycles)
        assertNull(fertileWindow(cycleSummary(regular, today, body)))
        // An answer that took its place ends it as well as a day written into it.
        val replaced = listOf(pill.copy(endDay = ""), answer(HistoryKind.CONTRACEPTION, "CONDOM", stopped.plusDays(1)))
        assertEquals(stopped.plusDays(1), cycleBody(replaced, today).ownFrom)
        // Copper and barriers leave the cycle hers.
        val copper = cycleBody(listOf(answer(HistoryKind.CONTRACEPTION, "IUD_COPPER", today.minusDays(400))), today)
        assertNotNull(fertileWindow(cycleSummary(regular, today, copper)))
    }

    /** An implant, a coil, an injection, the pill without a break and breastfeeding keep no month to foretell. */
    @Test
    fun whatKeepsNoMonthForetellsNothing() {
        val held = listOf("PROGESTOGEN_PILL", "IUD_HORMONAL", "IMPLANT", "INJECTION")
            .map { answer(HistoryKind.CONTRACEPTION, it, today.minusDays(3)) } +
            answer(HistoryKind.PREGNANCY, "BREASTFEEDING", today.minusDays(3))

        held.forEach {
            val body = cycleBody(listOf(it), today)
            val summary = cycleSummary(regular, today, body)

            assertNull(it.title, summary.nextExpected)
            assertNull(it.title, summary.dayOfCycle)
            assertEquals(it.title, false, body.pregnant)
            // A bleed left open is still asked about: under an implant one can run for weeks.
            assertEquals(CycleNudgeKind.CLOSE_PERIOD, cycleNudge(regular, today, body)?.kind)
        }
    }

    /** From a pill to a ring the breaks go on as they were; from a pregnancy to a pill nothing before it counts. */
    @Test
    fun aPillAfterAPillGoesOnAndAfterAPregnancyStartsAnew() {
        val change = today.minusDays(5)
        val ring = answer(HistoryKind.CONTRACEPTION, "RING", change)
        val pill = answer(HistoryKind.CONTRACEPTION, "COMBINED_PILL", today.minusDays(400))
        val pregnancy = answer(HistoryKind.PREGNANCY, "PREGNANT", today.minusDays(60), change.minusDays(1))

        assertEquals(
            today.plusDays(20),
            cycleSummary(regular, today, cycleBody(listOf(ring, pill), today)).nextExpected,
        )
        assertNull(cycleSummary(regular, today, cycleBody(listOf(ring, pregnancy), today)).nextExpected)
    }

    /** Long periods from before a pregnancy are not said over it, nor over a coil a year after the last of them. */
    @Test
    fun longPeriodsOfAnotherTimeAreNotAdvisedOn() {
        fun period(start: LocalDate) = listOf(start(start), start(start.plusDays(9)).copy(kind = KIND_CYCLE_END))
        val long = period(today.minusDays(60)) + period(today.minusDays(32))
        val coil = cycleBody(listOf(answer(HistoryKind.CONTRACEPTION, "IUD_HORMONAL", today.minusDays(15))), today)
        val pregnant = cycleBody(listOf(answer(HistoryKind.PREGNANCY, "PREGNANT", today.minusDays(15))), today)

        assertEquals("period-long", cycleAdvice(long, 30, today, coil)?.id)
        assertNull(cycleAdvice(long, 30, today, pregnant))
        assertNull(cycleAdvice(long, 30, today.plusDays(400), coil))
    }

    /** A cycle that ran 23 and 24 days in turn is short, and is not said to be the 24 the band begins at. */
    @Test
    fun aShortCycleIsPrintedBelowTheBand() {
        val starts = listOf(0L, 24, 48, 71, 94).map { start(today.minusDays(100).plusDays(it)) }

        val advice = cycleAdvice(starts, 30, today)
        assertEquals("cycle-short", advice?.id)
        assertEquals(listOf(4, 23), advice?.args?.filterIsInstance<Counted>()?.map { it.quantity })
    }
}

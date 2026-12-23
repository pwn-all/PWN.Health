package com.pwnall.health

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * What one square of the calendar has to say.
 *
 * Every field is a different kind of claim and they are kept apart on purpose: [bleeding] is a day
 * she wrote down, [predicted] is the same thing worked out from her average, and the two are drawn
 * so that nobody has to be told which is which.
 */
data class CycleCalendarDay(
    val date: LocalDate,
    val bleeding: Boolean,
    val predicted: Boolean,
    val fertile: Boolean,
    val ovulation: Boolean,
    /** 1, 2 or 3 — light, medium, heavy — for the drops under the number. Null on a day with none. */
    val flow: Int?,
    /**
     * Spotting between periods and nothing else ([isSpottingDay]). Such a day is [bleeding] too,
     * but it is not a day of a period: it wears its own mark instead of the ring and is called by
     * its own name.
     */
    val spotting: Boolean,
    val intimacy: Boolean,
)

/** What a square's bleeding is called: spotting where it is only that, "Period" for the rest. */
internal fun bleedingWord(bleeding: Boolean, spotting: Boolean): Int? = when {
    spotting -> R.string.cycle_spotting
    bleeding -> R.string.cycle_legend_period
    else -> null
}

/**
 * One month of it.
 *
 * The whole grid is built in one pass rather than a query per square: a month is forty-two cells and
 * each of them would otherwise walk the journal for itself.
 *
 * [acts] is the age gate's answer ([sexLogOffered]). Where it is false no square carries an act,
 * even if the journal holds one — a restored backup can put such rows in front of anyone — so the
 * heart is neither drawn nor read out to a profile the log is not offered to.
 */
fun CycleFacts.calendarMonth(
    month: YearMonth,
    firstDayOfWeek: DayOfWeek,
    acts: Boolean,
): List<CycleCalendarDay> {
    val first = month.atDay(1)
    val lead = ((first.dayOfWeek.value - firstDayOfWeek.value) + CALENDAR_WEEK) % CALENDAR_WEEK
    val start = first.minusDays(lead.toLong())
    return calendarDays((0 until CALENDAR_CELLS).map { start.plusDays(it.toLong()) }, acts)
}

/** The same for any run of [days]. */
private fun CycleFacts.calendarDays(days: List<LocalDate>, acts: Boolean): List<CycleCalendarDay> {
    val bleeding = recordedBleedingDays(entries)
    val predicted = predictedPeriodDays(summary, today, days.last())
    val windows = fertileWindows()
    val ovulations = ovulations(days.last()).toSet()
    val intimate = entries
        .filter { it.isSexualAct() }
        .mapNotNull { it.day.toLocalDateOrNull() }
        .toSet()

    return days.map { day ->
        CycleCalendarDay(
            date = day,
            bleeding = day in bleeding,
            predicted = day in predicted,
            fertile = windows.any { day in it },
            ovulation = day in ovulations,
            flow = rungOn(day, CycleScale.FLOW),
            spotting = isSpottingDay(day),
            intimacy = acts && day in intimate,
        )
    }
}

/** What a day is called, all that it is, the bleeding first. */
internal fun CycleCalendarDay.words(): List<Int> = listOfNotNull(
    bleedingWord(bleeding, spotting),
    R.string.cycle_legend_predicted.takeIf { predicted },
    R.string.cycle_legend_ovulation.takeIf { ovulation },
    R.string.cycle_legend_fertile.takeIf { fertile && !ovulation },
    flow?.let { CycleScale.FLOW.logs[it - 1].titleRes },
    R.string.cycle_intimate_title.takeIf { intimacy },
)

/** And the dot it is on the ring. Spotting is not a day of a period, and is told in words. */
internal fun CycleCalendarDay.ringDay(): RingDay = when {
    bleeding && !spotting -> RingDay.PERIOD
    predicted -> RingDay.EXPECTED
    ovulation -> RingDay.OVULATION
    fertile -> RingDay.FERTILE
    else -> RingDay.PLAIN
}

/** The days of the ring over the cycle page, and whether the record [placed] them in one cycle. */
internal class CycleRing(val cells: List<CycleCalendarDay>, val placed: Boolean) {
    val days: List<LocalDate> = cells.map { it.date }
    val marks: List<RingDay> = cells.map { it.ringDay() }

    fun dayOfCycle(day: LocalDate): Int? = days.indexOf(day).plus(1).takeIf { placed && it > 0 }
}

/**
 * The cycle [day] stands in, from its first day to the last before the next one: the running one as
 * long as cycles usually are, and longer once it has gone past that, a finished one as long as it
 * was. Where the record places [day] in no cycle, or in one no cycle can be, the four weeks to today.
 */
internal fun CycleFacts.ringOf(day: LocalDate): CycleRing {
    val reached = summary.dayOfCycle
    val cycle = views.lastOrNull { !day.isBefore(it.start) }
    val length = when {
        cycle == null -> null
        cycle.nextStart != null -> ChronoUnit.DAYS.between(cycle.start, cycle.nextStart).toInt()
        else -> reached?.let { maxOf(it, summary.averageLengthDays) }
    }
    val placed = length != null && length in PLAUSIBLE_CYCLE_DAYS
    val from = if (cycle != null && placed) cycle.start else today.minusDays(DEFAULT_CYCLE_DAYS - 1L)
    val days = (0L until (length?.takeIf { placed } ?: DEFAULT_CYCLE_DAYS)).map(from::plusDays)
    return CycleRing(calendarDays(days, acts = false), placed)
}

internal val INTIMATE_LOGS = setOf(CycleLog.SEX_PROTECTED, CycleLog.SEX_UNPROTECTED)

/** Six rows of seven, so a month never reflows its own height as it is paged through. */
internal const val CALENDAR_CELLS = 42
internal const val CALENDAR_WEEK = 7

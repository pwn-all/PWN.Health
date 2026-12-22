package com.pwnall.health

import java.time.LocalDate
import java.time.ZoneId

// Turning the journal into one number a day, which is the shape [Insights] works in.
//
// Every reader here follows the rule [moodSummary] set: a day is one observation, whatever the row
// count. Five taps on a bad Tuesday must not outvote the four ordinary days around it.
//
// What is *not* here matters as much. The optional nutrient columns — fibre, sugar, sodium,
// cholesterol — are null unless somebody opened the extras sheet on that meal, so they are sparse
// in a way that a correlation would silently misread; the same goes for every measurement that
// arrives from an instrument a few times a year. Those are annotated beside a result, not
// correlated against one.

/** One mean a day, over the rows that carry a mood score at all. */
fun moodSeries(entries: List<JournalEntry>): DailySeries = DailySeries(
    entries.filter { (it.moodScore ?: 0) in 1..5 }
        .mapNotNull { entry -> entry.localDay()?.let { it to entry.moodScore!!.toDouble() } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, ofDay) -> ofDay.average() },
)

/** Steps come from the day table rather than the journal, and are already one figure a day. */
fun stepSeries(days: List<DaySteps>): DailySeries = DailySeries(
    days.mapNotNull { row ->
        row.day.toLocalDateOrNull()?.let { it to row.steps.toDouble() }
    }.toMap(),
)

/**
 * A day's total of some nutrient, over the days every meal of which carries the column.
 *
 * A day with a meal that never mentions it is absent: the rest of it is no total, and ranked as one it sets days out,
 * whose dinner was typed in, against days at home picked from the catalogue. A day with a single meal row is absent
 * too: that is somebody who logged breakfast and got on with their morning, and counting it as a light day drags
 * every mean down.
 */
fun nutrientSeries(entries: List<JournalEntry>, of: (JournalEntry) -> Double?): DailySeries {
    val byDay = entries.filter { it.kind == KIND_EAT }
        .mapNotNull { entry -> entry.localDay()?.let { it to entry } }
        .groupBy({ it.first }, { it.second })
        .filterValues { meals -> meals.count(JournalEntry::countsAsMeal) >= MIN_MEALS_FOR_A_DAY }
    return DailySeries(
        byDay.mapNotNull { (day, meals) ->
            val known = meals.filter(JournalEntry::countsAsMeal).all { of(it) != null }
            if (known) day to meals.mapNotNull(of).sum() else null
        }.toMap(),
    )
}

private const val MIN_MEALS_FOR_A_DAY = 2

/** Grams of pure ethanol a day, which is the only part of a drink row that survives a locale. */
fun ethanolSeries(entries: List<JournalEntry>): DailySeries = DailySeries(
    entries.filter { it.kind == KIND_ALCOHOL && it.servingG > 0.0 }
        .mapNotNull { entry -> entry.localDay()?.let { it to entry.servingG } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, ofDay) -> ofDay.sum() },
)

/** Minutes of the night that ended on each day: an afternoon's nap comes after the mood of its morning. */
fun sleepMinuteSeries(entries: List<JournalEntry>): DailySeries =
    DailySeries(nightEndingOn(entries.withoutLoneNaps(ZoneId.systemDefault())).mapValues { it.value.toDouble() })

/**
 * A yes-or-no exposure as a series of ones and zeroes, over a stated stretch of days.
 *
 * The stretch has to be handed in: unlike a nutrient, the absence of a row here *is* the answer —
 * a day with no drink logged is a day without one — but only across days the person was using the
 * app at all, which [activeDays] decides.
 */
fun exposureSeries(
    entries: List<JournalEntry>,
    activeDays: Set<LocalDate>,
    predicate: (JournalEntry) -> Boolean,
): DailySeries {
    val marked = entries.filter(predicate).mapNotNull(JournalEntry::localDay).toSet()
    return DailySeries((activeDays + marked).associateWith { if (it in marked) 1.0 else 0.0 })
}

/**
 * The days the record shows somebody was actually keeping it.
 *
 * Any row written by hand counts, and none a watch or another app brings by itself ([keptDays]). Without this,
 * every gap in a diary would read as a day of no drinking, no intimacy and no exercise, and a fortnight's holiday
 * from the app, its pulse still coming in from a wrist, would become a fortnight of abstinence in every series.
 */
fun activeDays(entries: List<JournalEntry>, from: LocalDate, until: LocalDate): Set<LocalDate> =
    keptDays(entries).filterTo(HashSet()) { it in from..until }

/** The row's day as a date, or null for one that does not parse — which is then no day at all. */
internal fun JournalEntry.localDay(): LocalDate? = day.toLocalDateOrNull()

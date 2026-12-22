package com.pwnall.health

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class SleepSummary(
    val nights: Int,
    val averageMinutes: Int,
    /** Standard deviation of bedtime in minutes: how regular the schedule is. */
    val bedtimeSpreadMinutes: Int,
    /** Minutes short of the target across the window; never negative. */
    val debtMinutes: Int,
    val score: Int,
    /**
     * The source written on every session counted above, one per row — a watch, Health Connect,
     * the editor or the app's own estimate from an untouched phone — so a reader of these figures
     * can say who wrote them. Rows the gate below dropped are not in it.
     */
    val sources: List<String?> = emptyList(),
    /**
     * Standard deviation of waking time in minutes: how regular the mornings are, which a bedtime
     * held to the minute does not say. It is not in the score.
     */
    val wakeSpreadMinutes: Int = 0,
)

/**
 * The app's own target, not a published one.
 *
 * Eight hours is the middle of the seven to nine the National Sleep Foundation recommends for
 * adults of 18 to 64 (seven to eight from 65; Hirshkowitz et al., Sleep Health 2015), and an hour
 * above the "seven or more" the American Academy of Sleep Medicine and the Sleep Research Society
 * recommend for adults of 18 to 60 (Watson et al., Sleep 2015). A night of 7:20 is therefore short
 * of this target and inside both guidelines, which is why the doctor's sheet names it as the app's.
 */
const val SLEEP_TARGET_MINUTES = 480

/** The clock a row was written on: [zone] where it agrees with it, which also knows when the clocks change. */
internal fun JournalEntry.clockZone(zone: ZoneId): ZoneId {
    val here = zone.rules.getOffset(Instant.ofEpochMilli(occurredAt)).totalSeconds
    return zoneOffsetSeconds?.takeIf { it != here }?.let(ZoneOffset::ofTotalSeconds) ?: zone
}

/**
 * Summarises the sleep the app can actually see.
 *
 * This app records intervals, not stages, and there will not be stages: a phone on a bedside table
 * cannot see them, and a score built on invented stages is worse than no score. What it can honestly
 * report is how long, how regular, and how far short — which is most of what sleep advice is about
 * anyway. A row is a session and a day is a night: one day may hold several rows.
 *
 * The score is duration against target and bedtime regularity, weighted 70/30, because consistency
 * is the part people can act on tonight.
 */
fun sleepSummary(entries: List<JournalEntry>, zone: ZoneId = ZoneId.systemDefault()): SleepSummary {
    // A day is a night, not a row. The app writes a row per session — the editor files a nap the
    // same way as a night, and the home screen sums a day's rows — so grouping by day is what keeps
    // an hour on the sofa from halving the average and charging a second night's worth of debt. The
    // day's bedtime and waking are its night's ([nightSpan]), so the nap cannot become the bedtime of
    // the night it was taken after nor its waking.
    val nights = entries.sleepSpansByDay().values.map { nightSpan(it) to minutesAsleep(it) }
    if (nights.isEmpty()) return SleepSummary(0, 0, 0, 0, 0)

    val averageMinutes = nights.sumOf { it.second } / nights.size
    val debt = nights.sumOf { (SLEEP_TARGET_MINUTES - it.second).coerceAtLeast(0) }

    // Bedtimes are circular: 23:50 and 00:10 are twenty minutes apart, not twenty-three hours, and so
    // are 11:50 and 12:10 for somebody who works nights. So each is read as the minutes before or
    // after their middle on the clock, which puts the seam across from where the bedtimes are.
    //
    // A waking is not placed on its own but read off its night's bedtime, by the wall-clock minutes
    // from one to the other, so it needs no seam. The recorded end on the wall clock rather
    // than the start plus the whole minutes slept, so on the night the clocks change a waking at
    // seven still reads as seven, and 23:14:37 to 07:02:11 wakes at 07:02, as wakeMinuteOf reads it,
    // not at 07:01.
    //
    // And on the clock the night was slept by: a flight since does not move the bedtimes before it.
    val zones = entries.mapNotNull { row -> row.sleepSpan()?.let { it.first to row.clockZone(zone) } }.toMap()
    val clocks = nights.map { (night, _) ->
        val clock = zones[night.first] ?: zone
        val bed = Instant.ofEpochMilli(night.first).atZone(clock)
        val wake = Instant.ofEpochMilli(night.second).atZone(clock)
        val bedClock = bed.hour * 60 + bed.minute
        val wakeClock = wake.hour * 60 + wake.minute
        val dayOffset = ChronoUnit.DAYS.between(bed.toLocalDate(), wake.toLocalDate()).toInt()
        bedClock to wakeClock - bedClock + dayOffset * 24 * 60
    }
    val middle = middleOfClock(clocks.map { it.first })
    val times = clocks.map { (bedClock, untilWaking) ->
        val fromMiddle = Math.floorMod(bedClock - middle + 12 * 60, 24 * 60) - 12 * 60
        fromMiddle to fromMiddle + untilWaking
    }
    val spread = standardDeviation(times.map { it.first })

    val durationScore = (averageMinutes.toDouble() / SLEEP_TARGET_MINUTES).coerceAtMost(1.0)
    val regularityScore = (1.0 - spread / 120.0).coerceIn(0.0, 1.0)
    val score = ((durationScore * 0.7 + regularityScore * 0.3) * 100).toInt()

    return SleepSummary(
        nights = nights.size,
        averageMinutes = averageMinutes,
        bedtimeSpreadMinutes = spread.toInt(),
        debtMinutes = debt,
        score = score,
        sources = entries.filter { it.sleepSpan() != null }.map { it.measurementSource },
        wakeSpreadMinutes = standardDeviation(times.map { it.second }).toInt(),
    )
}

/**
 * The night among the sleep [spans] of one day, from going to bed to getting up. Sleeps that overlap
 * or go on within [NIGHT_BREAK_MS] are one, and the night is the first of a day, since a nap is filed
 * under the same day as the night before it: the first past any nap ([NAP_LONGEST_MS]) where there is
 * one, or an hour dozed on the sofa before bed would be the night. Not one begun more than
 * [UP_FOR_THE_DAY_MS] after the first ended: a long sleep in the afternoon follows a short night, it
 * does not replace it. Never of an empty day.
 */
internal fun nightSpan(spans: List<Pair<Long, Long>>): Pair<Long, Long> {
    val sleeps = mutableListOf<Pair<Long, Long>>()
    for ((start, end) in spans.sortedBy { it.first }) {
        val last = sleeps.lastOrNull()
        if (last != null && start <= last.second + NIGHT_BREAK_MS) {
            sleeps[sleeps.lastIndex] = last.first to maxOf(last.second, end)
        } else {
            sleeps += start to end
        }
    }
    val first = sleeps.first()
    return sleeps.firstOrNull { (start, end) ->
        end - start >= NAP_LONGEST_MS && start - first.second <= UP_FOR_THE_DAY_MS
    } ?: first
}

/** Awake this long after a sleep, a person was up for the day, and what comes next is no part of the night. */
private const val UP_FOR_THE_DAY_MS = 6 * 60 * 60_000L

/** The minutes covered by a day's sleep [spans]: a night recorded twice is slept once. At most 23:59, as one row is. */
internal fun minutesAsleep(spans: List<Pair<Long, Long>>): Int {
    var covered = Long.MIN_VALUE
    var asleep = 0L
    for ((start, end) in spans.sortedBy { it.first }) {
        asleep += (end - maxOf(start, covered)).coerceAtLeast(0L)
        covered = maxOf(covered, end)
    }
    return (asleep / 60_000L).toInt().coerceAtMost(24 * 60 - 1)
}

/** The middle of [minutes] on a clock face, where 23:50 and 00:10 meet at midnight. */
private fun middleOfClock(minutes: List<Int>): Int {
    val angles = minutes.map { it * 2 * PI / (24 * 60) }
    return (atan2(angles.sumOf(::sin), angles.sumOf(::cos)) * (24 * 60) / (2 * PI)).roundToInt()
}

/** Divided by the count, not one less: the figure describes the nights logged, not a wider run of them. */
internal fun standardDeviation(values: List<Int>): Double {
    val mean = values.average()
    return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
}

/** How far a night sits from the average bedtime, in minutes, for a "later than usual" hint. */
fun bedtimeDriftMinutes(bedtimeMinuteOfDay: Int, averageMinuteOfDay: Int): Int {
    val raw = abs(bedtimeMinuteOfDay - averageMinuteOfDay)
    return minOf(raw, 24 * 60 - raw)
}

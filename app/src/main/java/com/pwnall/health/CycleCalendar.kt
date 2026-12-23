package com.pwnall.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.min

/**
 * The calendar: a month at a time as a field of dots, with what was recorded on it and what is
 * expected, and under it what the day chosen is asked.
 *
 * Its own page rather than a card on the screen, because a month is the one view the ring cannot be:
 * the ring answers "where am I", and this answers "what happened, and when is it due". A day of a
 * period is a full dot and a forecast one a dashed ring round a small one, a fertile day a smaller dot
 * and the ovulation one with a ring; under the number stand drops for how heavy it was, an open dot
 * for spotting between periods and a heart for an act — and nothing is drawn that the record does
 * not carry.
 *
 * The heart is there only where [acts] says the profile is offered the sexual-activity log at all
 * ([sexLogOffered]): under the age gate it is off the days, out of what they speak and out of the
 * key, which would otherwise name the thing the gate removed.
 *
 * [onAddPast] is the way to a period that was never logged: this is the page a missing one is
 * noticed on, and the record button on the page behind it only ever writes today.
 */
@Composable
internal fun CycleCalendarPage(
    facts: CycleFacts,
    today: LocalDate,
    acts: Boolean,
    onBack: () -> Unit,
    onAddPast: () -> Unit,
    dayBlock: @Composable (LocalDate) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val firstDay = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    var monthText by rememberSaveable(today) { mutableStateOf(YearMonth.from(today).toString()) }
    var pickedText by rememberSaveable(today) { mutableStateOf(today.toString()) }
    val month = YearMonth.parse(monthText)
    val picked = LocalDate.parse(pickedText)
    // The weeks the month touches, and of them its own days alone: the ones round it are a turn away.
    val weeks = remember(facts, month, firstDay, acts) {
        facts.calendarMonth(month, firstDay, acts).chunked(CALENDAR_WEEK)
            .filter { week -> week.any { YearMonth.from(it.date) == month } }
    }
    val title = remember(locale) { localizedDatePattern(locale, "yMMMM", "LLLL yyyy") }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // A window too short for a drawing under the title has the month among the rows instead.
    val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= SHORTEST_WINDOW
    val grid: @Composable (Modifier, Boolean) -> Unit = { modifier, dots ->
        CycleMonth(weeks, month, firstDay, today, picked, dots, modifier) { pickedText = it.toString() }
    }

    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            title = month.atDay(1).format(title).replaceFirstChar { it.uppercase(locale) },
            onBack = onBack,
            sub = stringResource(R.string.cycle_calendar_title),
            scene = remember(weeks, picked, rtl) {
                // The field has no reading direction of its own, and the days over it follow the page's.
                val days = weeks.flatMap { if (rtl) it.asReversed() else it }
                CellsScene("cycle", CALENDAR_WEEK, days.map { it.dot(month, picked) }, MONTH_MARGINS)
            },
            share = MONTH_SHARE,
            over = {
                grid(Modifier.fillMaxSize(), false)
            },
        ) {
            IconButton(onClick = { monthText = month.minusMonths(1).toString() }) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    stringResource(R.string.m3_cal_previous_month),
                )
            }
            IconButton(onClick = { monthText = month.plusMonths(1).toString() }) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    stringResource(R.string.m3_cal_next_month),
                )
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 6.dp, bottom = 24.dp + LocalBottomBarInset.current),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (!tall) {
                val ground = groundColor(LocalPwnGround.current)
                val block = RoundedCornerShape(PwnCorners.large)
                OnGround {
                    grid(Modifier.fillMaxWidth().height(SHORT_WEEK * weeks.size).background(ground, block), true)
                }
            }
            Text(
                picked.format(rememberWeekdayDate()).replaceFirstChar { it.uppercase(locale) },
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            dayBlock(picked)
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                CycleCalendarKey(acts)
                // Under the key that names them, and not only behind the "?" on the page before: the
                // fertile days and the ovulation ring are counted from dates, and this is the sentence
                // that says what that is worth.
                Text(
                    stringResource(R.string.cycle_fertile_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = PwnMuted,
                )
            }
            PwnRow(
                title = stringResource(R.string.cycle_past_title),
                icon = Icons.Outlined.Add,
                rule = false,
                onClick = onAddPast,
            )
        }
    }
}

/** The month's days in their weeks, under the names of the columns; [dots] when no field draws them behind it. */
@Composable
private fun CycleMonth(
    weeks: List<List<CycleCalendarDay>>,
    month: YearMonth,
    firstDay: DayOfWeek,
    today: LocalDate,
    picked: LocalDate,
    dots: Boolean,
    modifier: Modifier,
    onPick: (LocalDate) -> Unit,
) {
    Column(modifier) {
        CycleWeekdayNames(firstDay, LocalLocale.current.platformLocale)
        weeks.forEach { week ->
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = MONTH_SIDE)) {
                week.forEach { day ->
                    if (YearMonth.from(day.date) == month) {
                        CycleCalendarCell(
                            day = day,
                            today = day.date == today,
                            picked = day.date == picked,
                            dot = day.dot(month, picked).takeIf { dots },
                            modifier = Modifier.weight(1f),
                            onClick = { onPick(day.date) }.takeIf { !day.date.isAfter(today) },
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(MONTH_FOOT))
    }
}

/** The names of the columns over the month. */
@Composable
private fun CycleWeekdayNames(firstDay: DayOfWeek, locale: Locale) {
    Row(
        Modifier.fillMaxWidth().height(MONTH_NAMES).padding(horizontal = MONTH_SIDE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(CALENDAR_WEEK) { offset ->
            Text(
                firstDay.plus(offset.toLong()).getDisplayName(TextStyle.SHORT, locale),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(MONTH_TEXT_MIN, MONTH_TEXT),
            )
        }
    }
}

/** How much of the window the month takes, and the room its field and the cells over it share. */
private const val MONTH_SHARE = 0.58f
private val MONTH_SIDE = 16.dp
private val MONTH_NAMES = 28.dp
private val MONTH_FOOT = 12.dp

/** A week of the month in a window too short for the field, its share of the names and the foot in it. */
private val SHORT_WEEK = 72.dp

/** How far a day's dot stands over the middle of its cell, for the number and the marks under it. */
private val DOT_LIFT = 12.dp

private val MONTH_MARGINS = CellMargins(
    left = MONTH_SIDE.value,
    top = (MONTH_NAMES - DOT_LIFT).value,
    right = MONTH_SIDE.value,
    bottom = (MONTH_FOOT + DOT_LIFT).value,
    largest = Float.MAX_VALUE,
)

private val MONTH_TEXT_MIN = 9.sp
private val MONTH_TEXT = 13.sp

/**
 * The dot of a day: its size is the kind of day it is, and the day chosen is yellow. A day outside
 * the [month] has none.
 */
private fun CycleCalendarDay.dot(month: YearMonth, picked: LocalDate): DotCell {
    if (YearMonth.from(date) != month) return DotCell(0f, 0f)
    val day = ringDay()
    val size = when (day) {
        RingDay.PERIOD -> 0.42f
        RingDay.OVULATION -> 0.32f
        RingDay.FERTILE -> 0.26f
        RingDay.EXPECTED -> 0.16f
        RingDay.PLAIN -> 0.12f
    }
    val on = date == picked
    return DotCell(if (on) maxOf(size, 0.26f) else size, if (on) 1f else day.a, if (on) DotTone.SUN else day.tone)
}

/**
 * One day over its dot: the ring of a day that was worked out, the number, and the small figures
 * under it.
 *
 * A recorded day of a period is a full dot, one the average expects a dashed ring round a small one —
 * the app's standing rule that what was written down and what was worked out must differ in shape and
 * not only in strength. Today's number stands in a white pill whatever else the day is.
 *
 * Spotting between periods keeps an ordinary day's dot: a full one is what the key calls "Period",
 * and a spotting day is not a day of a period. Its mark is an open dot where a period day's drops
 * stand.
 */
@Composable
private fun CycleCalendarCell(
    day: CycleCalendarDay,
    today: Boolean,
    picked: Boolean,
    dot: DotCell?,
    modifier: Modifier,
    onClick: (() -> Unit)?,
) {
    // The row of the number is as high as the dots leave it, so a large font stops growing at its edge.
    val number = with(LocalDensity.current) { minOf(MONTH_TEXT.toPx(), 14.dp.toPx()).toSp() }
    val spoken = cycleCalendarSpoken(day, today)
    val ground = groundColor(LocalPwnGround.current)
    Column(
        modifier.fillMaxHeight()
            .clip(RoundedCornerShape(PwnCorners.large))
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .semantics {
                contentDescription = spoken
                selected = picked
            }
            .drawBehind {
                val centre = Offset(size.width / 2f, size.height / 2f - DOT_LIFT.toPx())
                val radius = min(size.width, size.height) / 2f
                dot?.let { drawCircle(Color(it.tone.argb), it.r * radius, centre, it.a) }
                when {
                    day.predicted && !day.bleeding -> drawExpectedRing(centre, radius * 0.38f)
                    day.ovulation -> drawOvulationRing(centre, radius * 0.46f)
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            day.date.dayOfMonth.toString(),
            Modifier.height(17.dp)
                .then(if (today) Modifier.background(Color.White, CircleShape).padding(horizontal = 7.dp) else Modifier)
                .wrapContentHeight(),
            color = if (today) ground else Color.White,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = number, lineHeight = number * 1.2f),
            maxLines = 1,
        )
        Canvas(Modifier.height(MARK_ROW).fillMaxWidth()) {
            val unit = MARK_SIZE.toPx()
            val marks = (day.flow ?: 0) + (if (day.spotting) 1 else 0) + if (day.intimacy) 1 else 0
            if (marks == 0) return@Canvas
            var x = size.width / 2f - (marks - 1) * unit * 0.7f
            repeat(day.flow ?: 0) {
                drawDroplet(Offset(x, size.height / 2f), unit, Color.White)
                x += unit * 1.4f
            }
            if (day.spotting) {
                drawSpot(Offset(x, size.height / 2f), unit, Color.White)
                x += unit * 1.4f
            }
            if (day.intimacy) drawHeart(Offset(x, size.height / 2f), unit, Color.White)
        }
    }
}

private val MARK_ROW = 12.dp
private val MARK_SIZE = 7.dp

/** Round a day a period is expected on: the ring dashed, since nobody has written it down. */
private fun DrawScope.drawExpectedRing(centre: Offset, radius: Float) = drawCircle(
    color = Color(DotTone.PINK.argb),
    radius = radius,
    center = centre,
    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
)

/** Round the ovulation, which is worked out as well, but is one day and not a run of them. */
private fun DrawScope.drawOvulationRing(centre: Offset, radius: Float) =
    drawCircle(Color(DotTone.SKY.argb), radius, centre, style = Stroke(2.dp.toPx()))

/** A drop: a circle with a point pulled out of the top, the same shape the week on the page before draws. */
internal fun DrawScope.drawDroplet(centre: Offset, unit: Float, colour: Color) {
    val r = unit / 2f
    val tip = centre.y - r * 1.9f
    val path = Path().apply {
        moveTo(centre.x, tip)
        cubicTo(centre.x + r * 0.5f, tip + r * 0.8f, centre.x + r, centre.y - r * 0.6f, centre.x + r, centre.y)
        arcTo(Rect(centre.x - r, centre.y - r, centre.x + r, centre.y + r), 0f, 180f, false)
        cubicTo(centre.x - r, centre.y - r * 0.6f, centre.x - r * 0.5f, tip + r * 0.8f, centre.x, tip)
        close()
    }
    drawPath(path, colour)
}

/**
 * Spotting: an open dot the width of a drop. Open, so it is told from a drop by its shape — a drop
 * is an amount of flow, and spotting is the bleeding that has none.
 */
internal fun DrawScope.drawSpot(centre: Offset, unit: Float, colour: Color) {
    val line = 1.5.dp.toPx()
    drawCircle(colour, (unit - line) / 2f, centre, style = Stroke(line))
}

/** And a heart, for an act. Two arcs off a point, which is the whole of the shape. */
private fun DrawScope.drawHeart(centre: Offset, unit: Float, colour: Color) {
    val r = unit / 2f
    val path = Path().apply {
        moveTo(centre.x, centre.y + r)
        cubicTo(
            centre.x - r * 2f,
            centre.y - r * 0.4f,
            centre.x - r * 0.6f,
            centre.y - r * 1.8f,
            centre.x,
            centre.y - r * 0.5f,
        )
        cubicTo(
            centre.x + r * 0.6f,
            centre.y - r * 1.8f,
            centre.x + r * 2f,
            centre.y - r * 0.4f,
            centre.x,
            centre.y + r,
        )
        close()
    }
    drawPath(path, colour)
}

/** What the marks mean, said once under the month rather than guessed at — the heart only where [acts]. */
@Composable
private fun CycleCalendarKey(acts: Boolean) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CycleCalendarKeyEntry(stringResource(R.string.cycle_legend_period)) { drawKeyDot(DotTone.PINK, 0.62f) }
        CycleCalendarKeyEntry(stringResource(R.string.cycle_legend_predicted)) {
            drawKeyDot(DotTone.PINK, 0.24f)
            drawExpectedRing(center, size.minDimension * 0.31f)
        }
        CycleCalendarKeyEntry(stringResource(R.string.cycle_legend_fertile)) { drawKeyDot(DotTone.SKY, 0.4f) }
        CycleCalendarKeyEntry(stringResource(R.string.cycle_legend_ovulation)) {
            drawKeyDot(DotTone.SKY, 0.46f)
            drawOvulationRing(center, size.minDimension * 0.36f)
        }
        CycleCalendarKeyEntry(stringResource(R.string.cycle_section_flow)) {
            val step = MARK_SIZE.toPx() * 1.2f
            repeat(3) { drawDroplet(center + Offset((it - 1) * step, 0f), MARK_SIZE.toPx(), Color.White) }
        }
        CycleCalendarKeyEntry(stringResource(R.string.cycle_spotting)) {
            drawSpot(center, MARK_SIZE.toPx() * 1.2f, Color.White)
        }
        if (acts) {
            CycleCalendarKeyEntry(stringResource(R.string.cycle_intimate_title)) {
                drawHeart(center, MARK_SIZE.toPx() * 1.4f, Color.White)
            }
        }
    }
}

/** A dot of the key, [share] of its disc across. */
private fun DrawScope.drawKeyDot(tone: DotTone, share: Float) =
    drawCircle(Color(tone.argb), size.minDimension * share / 2f)

/** The mark on a piece of the field, as it is on the month, and its name. */
@Composable
private fun CycleCalendarKeyEntry(label: String, draw: DrawScope.() -> Unit) {
    val ground = groundColor(LocalPwnGround.current)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(KEY_DISC).background(ground, CircleShape), onDraw = draw)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
    }
}

private val KEY_DISC = 30.dp

/**
 * One day in words. A month of clickable cells is thirty things a screen reader has to announce, and
 * "18" on its own is not one of them. So the full date first, then today if it is, then what the
 * record holds.
 */
@Composable
private fun cycleCalendarSpoken(day: CycleCalendarDay, today: Boolean): String {
    val locale = LocalLocale.current.platformLocale
    val fullDate = remember(locale) { localizedDatePattern(locale, "yMMMMEEEEd", "EEEE d MMMM yyyy") }
    val parts = listOfNotNull(day.date.format(fullDate), stringResource(R.string.home_today).takeIf { today }) +
        day.words().map { stringResource(it) }
    return parts.joinToString(stringResource(R.string.list_comma))
}

package com.pwnall.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.min
import kotlin.math.sqrt

/** The places of a month's days in the free room: shared by the dots and by the numbers under them. */
internal class MonthRoom(width: Float, height: Float, private val weeks: Int, private val line: Float) {
    private val across = (width - 2 * MONTH_SIDE) / DAYS_IN_WEEK

    /** The names of the weekdays. */
    val head = line + 8
    val down = ((height - head - MONTH_FOOT) / weeks).coerceIn(0f, MONTH_ROW)

    /** The largest a day's dot gets: it neither meets the one beside it nor its own number. */
    val most = (min(across, down - line) / 2 - 1.5f).coerceIn(MONTH_LEAST, MONTH_MOST)

    fun x(column: Int) = MONTH_SIDE + across * (column + 0.5f)

    fun y(week: Int) = head + down * week + (down - line) / 2
}

/** A day of the [MonthScene]: how large between nothing and the largest, how strong, and whether it is in yellow. */
internal data class MonthDot(val size: Float, val strength: Float, val sun: Boolean = false)

/**
 * A month as its own calendar: a dot a day, and the more of what is counted the larger the dot.
 * [blanks] are the empty places before the 1st, [line] the height of a day's number in dp.
 */
internal class MonthScene(
    private val month: YearMonth,
    private val blanks: Int,
    private val days: List<MonthDot>,
    private val line: Float,
    private val rtl: Boolean,
) : DotScene("month/$month") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        // The numbers lie on the page, and a page grows no wider than its pane.
        val wide = min(field.width, PwnDimensions.maxPaneWidth.value)
        val left = (field.width - wide) / 2
        val room = MonthRoom(wide, field.floor - field.roof, monthWeeks(month, blanks), line)
        days.forEachIndexed { i, day ->
            val column = (blanks + i) % DAYS_IN_WEEK
            pins.add(
                left + room.x(if (rtl) DAYS_IN_WEEK - 1 - column else column),
                field.roof + room.y((blanks + i) / DAYS_IN_WEEK),
                mix(MONTH_LEAST, room.most, field.value(key + i, day.size, DotSpringKind.CONTROL)),
                day.strength,
                if (day.sun) DotTone.SUN else DotTone.WHITE,
            )
        }
        field.placePins(key, MONTH_REST)
        return false
    }
}

internal fun monthWeeks(month: YearMonth, blanks: Int): Int =
    (blanks + month.lengthOfMonth() + DAYS_IN_WEEK - 1) / DAYS_IN_WEEK

/** How large the dot of a day with [steps] is, 0 to 1: twice the steps are not twice the dot. */
internal fun stepDot(steps: Long): Float = sqrt((steps / FULL_DOT_STEPS).coerceIn(0f, 1f))

/** Empty places before the 1st, by the first day of the week where the person lives. */
internal fun monthBlanks(month: YearMonth, locale: Locale): Int =
    firstDayOfWeekBlanks(month.atDay(1).dayOfWeek, WeekFields.of(locale).firstDayOfWeek)

/** The height of a day's number in dp, as large as the person reads text and never half of a cell. */
@Composable
internal fun monthLine(): Float = MONTH_NUMBER * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

/**
 * The finger over a [MonthScene] and the words on it: the weekdays over the columns and a number under every
 * dot. A day opens as [onDay] says; one still ahead opens only where something is booked for it ([ahead]).
 */
@Composable
internal fun BoxScope.MonthDays(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    ahead: Set<LocalDate>,
    spoken: (LocalDate) -> String,
    onDay: (LocalDate) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val blanks = monthBlanks(month, locale)
    val weeks = monthWeeks(month, blanks)
    val line = monthLine()
    BoxWithConstraints(Modifier.matchParentSize()) {
        val room = MonthRoom(maxWidth.value, maxHeight.value, weeks, line)
        // The box is as large as the text the person reads allows, and the text no larger than the box.
        val number = with(LocalDensity.current) { (line * NUMBER_SHARE).dp.toSp() }
        val words = MaterialTheme.typography.labelMedium.copy(fontSize = number, lineHeight = number)
        Column(Modifier.padding(horizontal = MONTH_SIDE.dp)) {
            Row(Modifier.fillMaxWidth().height(room.head.dp)) {
                repeat(DAYS_IN_WEEK) { column ->
                    val day = WeekFields.of(locale).firstDayOfWeek.plus(column.toLong())
                    Box(
                        Modifier.weight(1f).clearAndSetSemantics { },
                        contentAlignment = Alignment.TopCenter,
                    ) { Text(day.getDisplayName(TextStyle.SHORT, locale), style = words, maxLines = 1) }
                }
            }
            repeat(weeks) { week ->
                Row(Modifier.fillMaxWidth().height(room.down.dp)) {
                    repeat(DAYS_IN_WEEK) { column ->
                        val date = week * DAYS_IN_WEEK + column - blanks + 1
                        if (date in 1..month.lengthOfMonth()) {
                            val day = month.atDay(date)
                            val open = !day.isAfter(today) || day in ahead
                            Box(
                                Modifier.weight(1f).height(room.down.dp)
                                    .clip(RoundedCornerShape(PwnCorners.large))
                                    .clickable(enabled = open, role = Role.Button) { onDay(day) }
                                    .semantics {
                                        this.selected = day == selected
                                        contentDescription = spoken(day)
                                    },
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                val on = day == selected
                                Box(
                                    Modifier.height(line.dp).widthIn(min = (line * 1.6f).dp)
                                        .then(if (on) Modifier.background(PwnSun, CircleShape) else Modifier)
                                        .clearAndSetSemantics { },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        date.toLong().formatted(),
                                        color = if (on) PwnOnSun else Color.Unspecified,
                                        style = words,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private const val DAYS_IN_WEEK = 7

/** The steps of the largest dot. */
private const val FULL_DOT_STEPS = 14_000f
private const val MONTH_SIDE = 14f
private const val MONTH_FOOT = 6f
private const val MONTH_ROW = 74f
private const val MONTH_MOST = 19f
private const val MONTH_LEAST = 3.5f
private const val MONTH_NUMBER = 17f

/** How much of its line a day's number is. */
private const val NUMBER_SHARE = 0.72f

/** How much of the even pattern stays between the days. */
private const val MONTH_REST = 0.5f

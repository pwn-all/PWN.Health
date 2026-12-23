package com.pwnall.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What stands under a page's scroll and stays there: the one thing the page is for. */
@Composable
internal fun PageFoot(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), content = content)
}

/**
 * The name of a part of the sheet, a heading to a screen reader. What the part rests on goes behind the
 * dot after the words ([help]); a figure or a small action of its own stands at the line's end ([trailing]).
 */
@Composable
internal fun SheetHeading(
    title: String,
    modifier: Modifier = Modifier,
    help: (@Composable ColumnScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            // Alone with its dot it leaves the dot beside the words, and not at the page's far edge.
            Modifier.weight(1f, fill = help == null || trailing != null).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        help?.let { HelpDot(title, it) }
        trailing?.invoke(this)
    }
}

/** A part of the sheet: its [SheetHeading] and what is under it, straight on the page. */
@Composable
internal fun SheetPart(
    title: String,
    help: (@Composable ColumnScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        SheetHeading(title, help = help, trailing = trailing)
        content()
    }
}

/**
 * Whether the window has room for a drawing under a page's title ([PwnHero]). In one that has none,
 * what would stand on the drawing has to be said somewhere else.
 */
@Composable
internal fun heroStands(): Boolean =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= SHORTEST_WINDOW

/** One of a row of evenly spaced [values] on the app's slider; [label] is how one is read out. */
@Composable
internal fun StepSlider(name: String, values: List<Int>, value: Int, label: (Int) -> String, onValue: (Int) -> Unit) {
    val last = values.lastIndex
    PwnSlider(
        state = rememberSyncedSliderState(values.indexOf(value).toFloat(), 0f..last.toFloat(), steps = last - 1),
        onValueChange = { to -> values[to.roundToInt().coerceIn(0, last)].let { if (it != value) onValue(it) } },
        modifier = Modifier.semantics {
            contentDescription = name
            stateDescription = label(value)
        },
    )
}

/**
 * A few days as bars from the floor, the one under the finger in the full accent and the rest paler,
 * with a dashed rule at [goal] where the page has one. [content] are the days' names, laid under the bars
 * by the page. Scaled to the most of the days or the goal, whichever is more, so a short day is drawn as
 * short. [spoken] says all of it, so the picking is for the eye only.
 */
@Composable
@Suppress("LongParameterList")
internal fun DayBars(
    values: List<Double>,
    picked: Int,
    onPick: (Int) -> Unit,
    spoken: String,
    goal: Double? = null,
    content: @Composable () -> Unit,
) {
    val peak = maxOf(values.max(), goal ?: 0.0, 1.0)
    val accent = MaterialTheme.colorScheme.primary
    val rule = MaterialTheme.colorScheme.outline
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp).clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(6.dp),
    ) {
        PickableBarRow(
            count = values.size,
            picked = picked,
            // A second tap on the same day keeps it: there is always one chosen.
            onPick = { it?.let(onPick) },
            gap = DAY_GAP,
            modifier = Modifier.fillMaxWidth().height(DAY_BARS_HEIGHT).drawBehind {
                if (goal == null) return@drawBehind
                val y = size.height * (1 - (goal / peak).toFloat())
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                drawLine(rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dash)
            },
        ) {
            values.forEachIndexed { index, value ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    ChartBar(
                        fraction = (value / peak).toFloat(),
                        // A day with nothing in it keeps a stub, so a week still reads as seven days: in
                        // the outline colour, which clears 3:1 on the page, as a wash of the bars' does not.
                        stub = 0.04f,
                        color = when {
                            value <= 0.0 -> rule
                            index == picked -> accent
                            else -> accent.copy(alpha = DAY_REST)
                        },
                        picked = false,
                    )
                }
            }
        }
        content()
    }
}

/** The space between two days, the same under the bars and under their names. */
internal val DAY_GAP = 8.dp

/** How strong the colour of a day not under the finger is. */
private const val DAY_REST = 0.5f

private val DAY_BARS_HEIGHT = 96.dp

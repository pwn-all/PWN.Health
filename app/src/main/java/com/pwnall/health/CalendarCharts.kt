package com.pwnall.health

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// The charts of the calendar. Each stands on the sheet under its name and the figure of the slot picked
// on it, and charts over the same slots are given the same pick, so that they answer one question
// together. Everything is set on whole pixels: a bar's side between two of them comes out grey.

/**
 * A tap or a sideways drag picks one of [count] slots across the width, and a screen reader steps
 * through them: [spoken] is the whole chart in words, [reading] the slot picked.
 */
@Composable
internal fun Modifier.picksSlot(
    count: Int,
    chosen: Int,
    spoken: String,
    reading: String,
    onChoose: (Int) -> Unit,
): Modifier {
    val pick by rememberUpdatedState(onChoose)
    val words = semantics {
        contentDescription = spoken
        stateDescription = reading
        if (count > 1) {
            progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), 0f..(count - 1f), count - 2)
            setProgress { to ->
                pick(to.roundToInt().coerceIn(0, count - 1))
                true
            }
        }
    }
    fun at(x: Float, width: Int) = floor(x / width * count).toInt().coerceIn(0, count - 1)
    return words
        .pointerInput(count) { detectTapGestures { pick(at(it.x, size.width)) } }
        .pointerInput(count) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                pick(at(change.position.x, size.width))
            }
        }
}

/** What a chart is called, the slot picked on it, and at the end what stands in that slot. */
@Composable
internal fun ChartHead(title: String, reading: String, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(reading, color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
        }
        content()
    }
}

/**
 * A bar a slot, the one picked in the full accent. A slot with nothing counted keeps a faint stub: a
 * chart with holes in it reads as one that broke. [goal] is a dashed line across.
 */
@Composable
internal fun BarsChart(
    title: String,
    reading: String,
    values: List<Long>,
    chosen: Int,
    labels: List<String?>,
    spoken: String,
    onChoose: (Int) -> Unit,
    goal: Long? = null,
) {
    val top = maxOf(values.maxOrNull() ?: 0L, goal ?: 0L, 1L).toFloat()
    val accent = MaterialTheme.colorScheme.primary
    val quiet = lerp(MaterialTheme.colorScheme.background, accent, QUIET_BAR)
    val stub = MaterialTheme.colorScheme.surfaceContainerHighest
    val rule = PwnMuted
    val names = axisText(labels)
    val figure = values.getOrElse(chosen) { 0L }.formatted()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ChartHead(title, reading) {
            Text(figure, style = MaterialTheme.typography.headlineMedium, maxLines = 1, softWrap = false)
        }
        Canvas(
            Modifier.fillMaxWidth().height(BARS_HEIGHT)
                .picksSlot(values.size, chosen, spoken, "$reading: $figure", onChoose),
        ) {
            val plot = drawSlotNames(names)
            val slot = plot.width / values.size
            val width = round((slot * BAR_SHARE).coerceIn(2f, BAR_MOST.toPx()))
            val corner = CornerRadius(minOf(width / 2, 6.dp.toPx()))
            values.forEachIndexed { index, value ->
                val high = round((value / top * plot.height).coerceAtLeast(3.dp.toPx()))
                val left = round(slot * index + (slot - width) / 2)
                val color = if (value <= 0L) {
                    stub
                } else if (index == chosen) {
                    accent
                } else {
                    quiet
                }
                drawRoundRect(color, Offset(left, plot.bottom - high), Size(width, high), corner)
            }
            goal?.let {
                val y = round(plot.bottom - it / top * plot.height) + 0.5f
                drawLine(rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dashes(3f, 3f))
            }
        }
    }
}

/**
 * Energy burned and eaten over the same slots. The two lines are told apart by their stroke and not by
 * their colour: food is dashed, and so is its key beside the figure of the slot picked. They end with
 * [last], the latest slot that has begun: beyond it a line along the foot would be a day of fasting.
 */
@Composable
internal fun EnergyChart(
    title: String,
    reading: String,
    burned: List<Double>,
    food: List<Double>,
    chosen: Int,
    labels: List<String?>,
    spoken: String,
    onChoose: (Int) -> Unit,
    last: Int = burned.lastIndex,
) {
    val top = maxOf(burned.maxOrNull() ?: 0.0, food.maxOrNull() ?: 0.0, 1.0)
    val spent = MaterialTheme.colorScheme.primary
    val eaten = PwnOrange
    val sheet = MaterialTheme.colorScheme.background
    val rule = PwnBorder
    val names = axisText(labels)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ChartHead(title, reading) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SeriesFigure(stringResource(R.string.calendar_burned), burned.getOrElse(chosen) { 0.0 }, spent, false)
                SeriesFigure(stringResource(R.string.calendar_food), food.getOrElse(chosen) { 0.0 }, eaten, true)
            }
        }
        Canvas(
            Modifier.fillMaxWidth().height(BARS_HEIGHT)
                .picksSlot(burned.size, chosen, spoken, reading, onChoose),
        ) {
            val plot = drawSlotNames(names)
            val slot = plot.width / burned.size
            fun x(index: Int) = slot * (index + 0.5f)
            fun y(value: Double) = plot.bottom - (value / top * (plot.height - 8.dp.toPx())).toFloat()
            val line = round(x(chosen)) + 0.5f
            drawLine(rule, Offset(line, 0f), Offset(line, plot.bottom), 1.dp.toPx())
            drawCurve(food.take(last + 1), ::x, ::y, eaten, dashes(6f, 5f))
            drawCurve(burned.take(last + 1), ::x, ::y, spent, null)
            listOf(food to eaten, burned to spent).forEach { (values, color) ->
                val at = Offset(x(chosen), y(values.getOrElse(chosen) { 0.0 }))
                drawCircle(sheet, 7.dp.toPx(), at)
                drawCircle(color, 5.dp.toPx(), at)
            }
        }
    }
}

/**
 * The curve through a value a slot: a cubic through the midpoints between neighbours. Straight lines
 * through a point a day come out as a saw, and nothing is claimed about the hours in between.
 */
private fun DrawScope.drawCurve(
    values: List<Double>,
    x: (Int) -> Float,
    y: (Double) -> Float,
    color: Color,
    effect: PathEffect?,
) {
    val line = Path()
    values.forEachIndexed { index, value ->
        if (index == 0) {
            line.moveTo(x(0), y(value))
        } else {
            val middle = (x(index - 1) + x(index)) / 2f
            line.cubicTo(middle, y(values[index - 1]), middle, y(value), x(index), y(value))
        }
    }
    drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = effect))
}

private fun DrawScope.dashes(on: Float, off: Float): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(on.dp.toPx(), off.dp.toPx()))

/** One line's key: a stroke as it is drawn, what it is, and its figure in the slot picked. */
@Composable
private fun SeriesFigure(name: String, value: Double, color: Color, dashed: Boolean) {
    Column(horizontalAlignment = Alignment.End) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(width = 16.dp, height = 7.dp)) {
                drawLine(
                    color,
                    Offset(0f, size.height / 2),
                    Offset(size.width, size.height / 2),
                    2.dp.toPx(),
                    pathEffect = if (dashed) dashes(6f, 5f) else null,
                )
            }
            Text(name, color = PwnMuted, style = MaterialTheme.typography.labelMedium)
        }
        Text(
            value.roundToLong().formatted(),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** The names under the slots, laid out before the canvas opens; a null slot is left without one. */
@Composable
private fun axisText(names: List<String?>): List<TextLayoutResult?> {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = PwnMuted)
    return names.map { name -> name?.let { measurer.measure(it, style) } }
}

/** Writes the names and returns the room over them. One that would touch the name before it is left out. */
private fun DrawScope.drawSlotNames(names: List<TextLayoutResult?>): Rect {
    val gap = 6.dp.toPx()
    val foot = names.maxOfOrNull { it?.size?.height ?: 0 } ?: 0
    val plot = Rect(0f, 0f, size.width, round(size.height - foot - gap))
    var taken = -gap
    names.forEachIndexed { index, name ->
        name?.let {
            val left = (plot.width / names.size * (index + 0.5f) - it.size.width / 2f)
                .coerceIn(0f, (size.width - it.size.width).coerceAtLeast(0f))
            if (left >= taken + gap) {
                drawText(it, topLeft = Offset(left, plot.bottom + gap))
                taken = left + it.size.width
            }
        }
    }
    return plot
}

/**
 * Bars in words, for whoever cannot see them: every slot that holds something is named, and the empty
 * ones are left out — twenty spoken zeroes would bury the days that were walked.
 */
internal fun spokenSteps(resources: Resources, slots: List<String>, values: List<Long>): String =
    slots.zip(values)
        .filter { (_, steps) -> steps > 0L }
        .joinToString { (slot, steps) ->
            resources.getString(R.string.calendar_chart_reading, slot, steps.formatted())
        }
        .ifEmpty { resources.getString(R.string.calendar_chart_nothing) }

/** The two lines of energy in words, a slot at a time: which of the two was above is what the chart is asked. */
internal fun spokenEnergy(
    resources: Resources,
    slots: List<String>,
    burned: List<Double>,
    food: List<Double>,
): String = slots.indices
    .filter { burned.getOrElse(it) { 0.0 } > 0.0 || food.getOrElse(it) { 0.0 } > 0.0 }
    .joinToString { index ->
        resources.getString(
            R.string.calendar_chart_reading_energy,
            slots[index],
            burned.getOrElse(index) { 0.0 }.roundToLong().formatted(),
            food.getOrElse(index) { 0.0 }.roundToLong().formatted(),
        )
    }
    .ifEmpty { resources.getString(R.string.calendar_chart_nothing) }

private val BARS_HEIGHT = 128.dp

/** As wide as a bar gets, so that seven days do not come out as seven slabs. */
private val BAR_MOST = 34.dp
private const val BAR_SHARE = 0.76f

/**
 * How much of the accent a bar that is not picked has. No less: these bars are the only place the shape
 * of a day or a month is drawn, so on every ground they owe 3:1 to the sheet (HomeChartContrastTest).
 */
internal const val QUIET_BAR = 0.75f

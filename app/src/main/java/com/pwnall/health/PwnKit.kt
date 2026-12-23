package com.pwnall.health

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What is now, chosen or running on the ground: the one warm colour on every field. */
internal val PwnSun = Color(DotTone.SUN.argb)

/** What is written over [PwnSun]. */
internal val PwnOnSun = Color(0xFF172337)

/**
 * A line of the sheet: what it is, a word about it, and what stands at its end — a figure in
 * [trailing], or the arrow of a row that opens something. Rows are told apart by a hairline, so a
 * list of them is one list and not a stack of cards. [lead] is drawn instead of the [icon];
 * [iconName] is what the icon says where the words do not say it. [chosen] is the row whose picture
 * is on the ground.
 */
@Composable
internal fun PwnRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    icon: ImageVector? = null,
    lead: (@Composable () -> Unit)? = null,
    rule: Boolean = true,
    chosen: Boolean = false,
    onClick: (() -> Unit)? = null,
    iconName: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = RULE_ALPHA)
    Row(
        modifier.fillMaxWidth()
            .drawBehind {
                if (rule) drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lead?.invoke() ?: icon?.let { PwnDisc(it, description = iconName, chosen = chosen) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            sub?.takeIf(String::isNotEmpty)?.let {
                Text(it, color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = PwnMuted)
        }
    }
}

/** A thing's line icon in the section's accent, on a disc of its tint, or on the sun's while it is [chosen]. */
@Composable
internal fun PwnDisc(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    description: String? = null,
    chosen: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.size(44.dp).background(if (chosen) PwnSun else scheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = if (chosen) PwnOnSun else scheme.primary)
    }
}

/**
 * The figures of a page side by side, one of them the one drawn above: a tap puts another on the
 * field. A figure and its name each, on one pale track.
 */
@Composable
internal fun PwnLens(
    options: List<Pair<String, String>>,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(PwnCorners.largeIncreased)
    Row(
        modifier.fillMaxWidth()
            .background(PwnSurfaceElevated, RoundedCornerShape(PwnCorners.extraLarge))
            .padding(4.dp)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, (figure, name) ->
            val on = index == selected
            val fill by animateColorAsState(
                if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                PwnMotion.effects(),
                label = "lens",
            )
            Column(
                Modifier.weight(1f)
                    .clip(shape)
                    .background(fill)
                    .selectable(selected = on, role = Role.Tab) { onSelected(index) }
                    .heightIn(min = 60.dp)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    figure,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else PwnInk,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 20.sp, stepSize = 1.sp),
                )
                Text(
                    name,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else PwnMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The choice of what the field shows, under a page's title: pills on the ground, one of them white. */
@Composable
internal fun HeroTabs(options: List<String>, selected: Int, onSelected: (Int) -> Unit, modifier: Modifier = Modifier) {
    // A row longer than the page would otherwise open with its white pill past the edge.
    val chosen = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { chosen.bringIntoView() }
    Row(
        modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { index, name ->
            val on = index == selected
            Box(
                Modifier.onField()
                    .then(if (on) Modifier.bringIntoViewRequester(chosen) else Modifier)
                    .clip(CircleShape)
                    .background(if (on) Color.White else Color.White.copy(alpha = 0.17f))
                    .selectable(selected = on, role = Role.Tab) { onSelected(index) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) PwnOnSun else Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

/** How far a knob's cap reaches, of the knob's own radius. */
private const val KNOB_CAP = 0.62f

/** How strong the hairline between two rows is, of the colour an edge is drawn in. */
private const val RULE_ALPHA = 0.6f

/** A tap picks what is under it, and so does a finger going sideways; the page keeps its own scroll. */
internal suspend fun PointerInputScope.pickAcross(pick: (Float) -> Unit) = awaitEachGesture {
    val start = awaitFirstDown().position
    var sideways = false
    var held = true
    while (held) {
        val change = awaitPointerEvent().changes.first()
        val gone = change.position - start
        sideways = sideways || abs(gone.x) > max(viewConfiguration.touchSlop, abs(gone.y))
        if (sideways) {
            change.consume()
            pick(change.position.x)
        }
        if (!change.pressed && gone.getDistance() <= viewConfiguration.touchSlop) pick(change.position.x)
        held = change.pressed && (sideways || !change.isConsumed)
    }
}

/**
 * The finger over a [StackScene]'s bars and the names under them. [labels] are the bars that are
 * named; a tap or a drag picks the bar under it, and a screen reader steps through them as through a
 * slider's stops, hearing [spoken].
 */
@Composable
internal fun BoxScope.HeroBars(
    count: Int,
    selected: Int,
    labels: List<Pair<Int, String>>,
    spoken: String,
    onSelected: (Int) -> Unit,
    side: Float = 24f,
) {
    val pick by rememberUpdatedState(onSelected)
    Layout(
        content = {
            labels.forEach { (_, name) -> Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1) }
        },
        modifier = Modifier.matchParentSize()
            .semantics {
                contentDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(selected.toFloat(), 0f..(count - 1f), count - 2)
                setProgress { to ->
                    pick(to.roundToInt().coerceIn(0, count - 1))
                    true
                }
            }
            .pointerInput(count, side) {
                val each = (size.width / density - 2 * side) / count
                fun at(x: Float) = ((x / density - side) / each).toInt().coerceIn(0, count - 1)
                pickAcross { pick(at(it)) }
            },
    ) { measurables, constraints ->
        val words = measurables.map { it.measure(Constraints()) }
        val each = (constraints.maxWidth / density - 2 * side) / count
        layout(constraints.maxWidth, constraints.maxHeight) {
            words.forEachIndexed { k, word ->
                val x = (side + each * (labels[k].first + 0.5f)) * density - word.width / 2f
                word.place(
                    x.coerceIn(0f, (constraints.maxWidth - word.width).coerceAtLeast(0).toFloat()).roundToInt(),
                    constraints.maxHeight - word.height - (2 * density).roundToInt(),
                )
            }
        }
    }
}

/**
 * A knob to turn: the finger goes round it, the ticks turn under the mark at its top, and it stops on one
 * of [count] steps, which are one whole turn of it, more to the right. It has no end: past the last step
 * comes the first, unless [ends] — for a length, where a hair too far would turn minutes into days.
 * [figure] and [unit] stand in its middle; [figure] left out, the word alone does, under a [content] where
 * the steps have a shape.
 */
@Composable
internal fun PwnKnob(
    count: Int,
    at: Int,
    onAt: (Int) -> Unit,
    label: String,
    unit: String,
    modifier: Modifier = Modifier,
    figure: String? = null,
    ends: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val step = 360f / count
    val fine = max(1, (step / 7).roundToInt())
    // Where the knob stands, in steps and with every turn counted; [at] set from outside is gone to straight.
    var stand by remember { mutableFloatStateOf(at.toFloat()) }
    var held by remember { mutableStateOf(false) }
    if (!held && stand.roundToInt().mod(count) != at) stand = at.toFloat()
    val angle by animateFloatAsState(stand * step, PwnMotion.fastSpatial(), label = "knob")
    val now by rememberUpdatedState(at)
    val pick by rememberUpdatedState(onAt)
    val haptic = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val spoken = listOfNotNull(figure, unit).joinToString(" ")
    Box(
        modifier.widthIn(max = 178.dp).aspectRatio(1f)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..(count - 1f), count - 2)
                setProgress { to ->
                    pick(to.roundToInt().coerceIn(0, count - 1))
                    true
                }
            }
            .pointerInput(count) {
                fun turn(p: Offset) = atan2(p.x - size.width / 2f, size.height / 2f - p.y) * 180 / PI.toFloat()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // The knob is all finger: a page under it must not take the turn for a scroll.
                    down.consume()
                    held = true
                    var before = turn(down.position)
                    while (true) {
                        val change = awaitPointerEvent().changes.first()
                        if (!change.pressed) break
                        change.consume()
                        val a = turn(change.position)
                        stand += ((a - before + 540) % 360 - 180) / step
                        before = a
                        if (ends) stand = stand.coerceIn(0f, count - 1f)
                        val next = stand.roundToInt().mod(count)
                        if (next != now) {
                            pick(next)
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    }
                    held = false
                    stand = stand.roundToInt().toFloat()
                }
            }
            .drawBehind {
                val r = size.minDimension / 2
                val u = r / 80
                drawCircle(scheme.surfaceContainerHigh)
                if (held) drawCircle(scheme.primary.copy(alpha = 0.25f), radius = r - u, style = Stroke(2 * u))
                val ticks = (360 / step * fine).roundToInt()
                repeat(ticks) { i ->
                    val q = i / fine.toFloat()
                    val whole = i % fine == 0
                    val color = if (q <= at + 0.01f) scheme.primary else scheme.outline.copy(alpha = 0.6f)
                    rotate(angle - q * step) {
                        drawLine(
                            color,
                            Offset(center.x, center.y - r + (if (whole) 10 else 14) * u),
                            Offset(center.x, center.y - r + (if (whole) 23 else 20) * u),
                            (if (whole) 2.6f else 1.6f) * u,
                            StrokeCap.Round,
                        )
                    }
                }
                // The cap the figure stands on, raised over the ring by its rim.
                drawCircle(scheme.surface, KNOB_CAP * r)
                drawCircle(scheme.outlineVariant, KNOB_CAP * r, style = Stroke(1.dp.toPx()))
                drawCircle(PwnSun, 4.5f * u, Offset(center.x, center.y - r + 4.5f * u))
            },
        contentAlignment = Alignment.Center,
    ) {
        val alone = figure == null && content == null
        Column(Modifier.padding(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            content?.invoke()
            figure?.let {
                Text(it, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Text(
                unit,
                style = if (alone) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                color = if (alone) PwnInk else PwnMuted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = if (alone) 17.sp else 13.sp),
            )
        }
    }
}

/**
 * The app's slider: a thick quiet track and a sun knob on it, so what is being chosen has the one
 * colour of the chosen thing. The value and the keys are Material's own; [state] as from
 * [rememberSyncedSliderState].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PwnSlider(
    state: SliderState,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val ownSource = remember { MutableInteractionSource() }
    val rim = MaterialTheme.colorScheme.surface
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Slider(
        state = state,
        onValueChange = onValueChange,
        // Out of the system's edge-swipe back: the knob at either end stands in that strip.
        modifier = modifier.fillMaxWidth().systemGestureExclusion(),
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        interactionSource = interactionSource ?: ownSource,
        thumb = {
            Box(
                Modifier.size(40.dp).pwnShadow(CircleShape).background(rim, CircleShape).padding(4.dp)
                    .background(if (enabled) PwnSun else MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        },
        track = { Box(Modifier.fillMaxWidth().height(16.dp).background(track, CircleShape)) },
    )
}

/** How much of a thing is there, [share] of the whole, in the section's accent unless it has a [color] of its own. */
@Composable
internal fun PwnMeter(share: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val shown by animateFloatAsState(share.coerceIn(0f, 1f), PwnMotion.slowSpatial(), label = "meter")
    Box(
        modifier.fillMaxWidth().height(8.dp).clip(CircleShape).drawBehind {
            drawRect(track)
            val long = size.width * shown.coerceIn(0f, 1f)
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - long else 0f
            drawRoundRect(color, Offset(left, 0f), Size(long, size.height), CornerRadius(size.height / 2))
        },
    )
}

/**
 * Where a value stands against its usual range: the strip is the whole scale, the tinted part is
 * [low]..[high] of it and the point is [at], every one of them a share of the strip. A point
 * outside of the range has the colour of a warning; what it means is said in words beside it.
 */
@Composable
internal fun PwnRangeStrip(low: Float, high: Float, at: Float, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val rim = MaterialTheme.colorScheme.background
    val usual = MaterialTheme.colorScheme.primary
    val mark = if (at in low..high) usual else MaterialTheme.colorScheme.error
    Box(
        modifier.fillMaxWidth().height(20.dp).drawBehind {
            val rtl = layoutDirection == LayoutDirection.Rtl
            fun x(share: Float) = size.width * share.coerceIn(0f, 1f).let { if (rtl) 1 - it else it }
            val thick = 8.dp.toPx()
            val top = (size.height - thick) / 2
            drawRoundRect(track, Offset(0f, top), Size(size.width, thick), CornerRadius(thick / 2))
            val from = min(x(low), x(high))
            val long = abs(x(high) - x(low))
            drawRoundRect(usual.copy(alpha = 0.4f), Offset(from, top), Size(long, thick), CornerRadius(thick / 2))
            val r = 9.dp.toPx()
            val centre = Offset(x(at).coerceIn(r, size.width - r), size.height / 2)
            drawCircle(rim, r, centre)
            drawCircle(mark, r - 3.dp.toPx(), centre)
        },
    )
}

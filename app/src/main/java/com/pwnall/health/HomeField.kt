package com.pwnall.health

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Something of the day that stands on its hill: a meal, a dose, a workout — or one still [due]. */
internal data class DayPin(val hour: Float, val icon: ImageVector, val label: String, val due: Boolean = false)

/** The day under the finger: which hour the page is reading, and the hour it is. */
@Stable
internal class DayCursor(now: Float) {
    var now by mutableFloatStateOf(now)
        private set
    var at by mutableFloatStateOf(now)
        private set
    var held by mutableStateOf(false)
        private set
    private var going: Job? = null

    /** The clock went on: the reading goes with it, unless a finger has it. */
    fun tick(hour: Float) {
        if (at == now) at = hour
        now = hour
    }

    fun hold(hour: Float) {
        going?.cancel()
        held = true
        at = hour.coerceIn(0f, now)
    }

    /** Let go: back to the hour it is, after a look at [hour] where one was asked for. */
    fun release(scope: kotlinx.coroutines.CoroutineScope, hour: Float? = null) {
        going?.cancel()
        held = false
        going = scope.launch {
            if (hour != null) {
                animate(at, hour.coerceIn(0f, now), animationSpec = PwnMotion.slowSpatial()) { v, _ -> at = v }
                delay(PEEK_MS)
            }
            animate(at, now, animationSpec = PwnMotion.slowSpatial()) { v, _ -> at = v }
            at = now
        }
    }

    /** How much of the day's figure had been reached at the hour being read, 0 to 1. */
    fun reached(hours: List<Float>): Float {
        val whole = hours.sum()
        if (whole <= 0f || at == now) return 1f
        var sum = 0f
        hours.forEachIndexed { hour, value ->
            // The hour it is now holds only the minutes that have gone by.
            val length = if (hour == now.toInt()) (now - hour).coerceAtLeast(0.01f) else 1f
            sum += value * ((at - hour) / length).coerceIn(0f, 1f)
        }
        return (sum / whole).coerceIn(0f, 1f)
    }
}

/** The figure over the hills: what had been done by the hour under the finger. */
@Composable
internal fun DayFigure(face: MetricFace, cursor: DayCursor) {
    val figure = if (cursor.at == cursor.now) face.value else (face.count * cursor.reached(face.hours)).wholeKcal()
    Text(
        figure,
        Modifier.onField(),
        style = MaterialTheme.typography.displayLarge.copy(letterSpacing = (-0.03).sp * 64),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 34.sp, maxFontSize = 64.sp, stepSize = 2.sp),
    )
    val goal = "${face.unit} / ${face.goal}"
    val hour = cursor.at.toInt().coerceIn(0, 23)
    Text(
        if (cursor.at == cursor.now) {
            goal
        } else {
            "\u2066${clockText((cursor.at * 60).roundToInt())}\u2069 \u00b7 ${face.unit}"
        },
        Modifier.onField().semantics { if (cursor.held) contentDescription = "$figure ${hourText(hour)}" },
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
    )
}

/**
 * What lies on the hills themselves: the hours along their foot, the day's events on their own
 * hours, and the finger that reads the day back.
 */
@Composable
internal fun DayHills(hours: List<Float>, pins: List<DayPin>, cursor: DayCursor, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val hero = LocalHero.current
    val window = LocalWindowInfo.current.containerSize
    val ground = groundColor(LocalPwnGround.current)
    var room by remember { mutableStateOf<ReliefRoom?>(null) }
    // In a low window the third of a stack would stand on the words over the hills.
    val most = if (with(LocalDensity.current) { window.height.toDp() } < PIN_WINDOW) 2 else 3
    val stacked = remember(pins, most) { pins.sortedBy(DayPin::hour).stacked(most) }
    Layout(
        content = {
            AXIS.forEach { Text("$it:00", Modifier.onField(), style = MaterialTheme.typography.labelMedium) }
            stacked.forEach { (pin, up) ->
                HillPin(pin, up, ground) { cursor.release(scope, pin.hour) }
            }
        },
        modifier = modifier.fillMaxSize().pointerInput(cursor) {
            detectHorizontalDragGestures(
                onDragStart = { at -> room?.let { cursor.hold(it.hour(at.x / density)) } },
                onDragEnd = { cursor.release(scope) },
                onDragCancel = { cursor.release(scope) },
            ) { change, _ -> room?.let { cursor.hold(it.hour(change.position.x / density)) } }
        },
    ) { measurables, constraints ->
        val placed = measurables.map { it.measure(Constraints()) }
        val roof = (hero?.roof ?: 0f) / density
        val here = ReliefRoom(
            constraints.maxWidth / density,
            window.height / density,
            roof + constraints.maxHeight / density,
        )
        room = here
        layout(constraints.maxWidth, constraints.maxHeight) {
            AXIS.forEachIndexed { index, hour ->
                val word = placed[index]
                val x = (here.x(hour.toFloat()) * density - word.width / 2f)
                    .coerceIn(8 * density, constraints.maxWidth - word.width - 8 * density)
                word.place(x.roundToInt(), ((here.y(ReliefScene.RIDGE, 0f) - roof + 8) * density).roundToInt())
            }
            stacked.forEachIndexed { index, (pin, up) ->
                val mark = placed[AXIS.size + index]
                val hill = here.y(ReliefScene.RIDGE, ReliefScene.standing(hours, pin.hour)) - roof
                mark.place(
                    (here.x(pin.hour) * density - mark.width / 2f).roundToInt(),
                    ((hill - PIN_LIFT - up * PIN_STEP) * density - mark.height / 2f).roundToInt(),
                )
            }
        }
    }
}

/** Pins closer than an hour and a half stand one over another; no more than [most] so. */
private fun List<DayPin>.stacked(most: Int): List<Pair<DayPin, Int>> {
    val out = mutableListOf<Pair<DayPin, Int>>()
    forEach { pin ->
        val taken = out.filter { abs(it.first.hour - pin.hour) < PIN_CROWD }.map { it.second }
        val free = (0 until most).firstOrNull { it !in taken } ?: return@forEach
        out += pin to free
    }
    return out
}

@Composable
private fun HillPin(pin: DayPin, up: Int, ground: Color, onPeek: () -> Unit) {
    Box(
        Modifier.size(44.dp)
            .drawBehind {
                // The pin's own line down to its hour, for the lowest of a stack.
                if (up == 0) {
                    val foot = Offset(size.width / 2, size.height / 2 + PIN_LIFT.dp.toPx())
                    drawLine(
                        Color.White.copy(alpha = 0.75f),
                        center.copy(y = size.height / 2 + 13.dp.toPx()),
                        foot,
                        1.25f * density,
                    )
                }
            }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onPeek)
            .semantics { contentDescription = pin.label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(26.dp)
                .background(if (pin.due) ground else Color.White, CircleShape)
                .then(if (pin.due) Modifier.border(1.75.dp, Color.White, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(pin.icon, null, Modifier.size(16.dp), tint = if (pin.due) Color.White else PwnOnSun)
        }
    }
}

private val AXIS = listOf(0, 6, 12, 18, 24)
private const val PIN_LIFT = 26f
private const val PIN_STEP = 28f
private const val PIN_CROWD = 1.4f
private val PIN_WINDOW = 700.dp
private const val PEEK_MS = 1_500L

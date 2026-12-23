@file:Suppress("MatchingDeclarationName")

package com.pwnall.health

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * A span of the day on a face of 24 hours with midnight at the top, a ray of dots a quarter of an
 * hour: the ones from [from] to [to], both minutes of the day, are lit.
 */
internal class SpanScene(key: String, private val from: Int, private val to: Int) : DotScene("span/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val r = radius(field.width, field.floor - field.roof)
        val x = field.width / 2
        val y = field.middle()
        for (ray in 0 until RAYS) {
            val on = lit(from, to, (ray + 0.5f) / RAYS * MINUTES_IN_A_DAY)
            val a = (ray + 0.5f) / RAYS * 2 * PI.toFloat()
            for (k in 0 until RINGS) {
                val ring = r - 6 - k * RING_GAP
                pins.add(
                    x + ring * sin(a),
                    y - ring * cos(a),
                    mix(1.5f, 3.5f, on) * ring / r,
                    mix(0.42f, 1f, on),
                    if (on > 0.5f) DotTone.SUN else DotTone.WHITE,
                )
            }
        }
        ticks(pins, x, y, r - 6 - RINGS * RING_GAP - 10, 24, 6)
        field.placePins(key)
        return false
    }

    companion object {
        const val RAYS = 96
        const val RINGS = 5
        private const val RING_GAP = 7.6f

        /** Where the handles stand: the middle of the band. */
        const val BAND = 6 + (RINGS - 1) / 2f * RING_GAP

        /** The face in a free room of [width] by [height] dp: shared with the handles and the finger over it. */
        fun radius(width: Float, height: Float) = min(width * 0.42f, height / 2 - 14).coerceAtLeast(60f)

        /** How far a ray at [minute] is lit, its neighbours at both ends of the span a part of the way. */
        fun lit(from: Int, to: Int, minute: Float): Float {
            val long = ((to - from + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY).toFloat()
            val gone = (minute - from + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY
            val inside = if (gone <= long) min(gone, long - gone) else -min(gone - long, MINUTES_IN_A_DAY - gone)
            return smooth(-8f, 8f, inside)
        }
    }
}

/** What a finger on the band has taken hold of. */
private enum class NightHold { START, END, WHOLE }

/**
 * The two handles over a [SpanScene], what lies between them, and the finger: the moon is when the
 * night began, the sun when it ended, and the lit band between them moves both. [figure] and
 * [caption] stand in the middle.
 *
 * The dial is the gesture and not the only door: whoever draws it puts the two times under it as
 * well, for anyone who knows them to the minute. A drag stops at every five minutes, a screen
 * reader's step is fifteen.
 */
@Composable
internal fun BoxScope.NightDial(
    startMinute: Int,
    endMinute: Int,
    figure: String,
    caption: String,
    onStart: (Int) -> Unit,
    onEnd: (Int) -> Unit,
) {
    val start by rememberUpdatedState(startMinute)
    val end by rememberUpdatedState(endMinute)
    val setStart by rememberUpdatedState(onStart)
    val setEnd by rememberUpdatedState(onEnd)
    var hold by remember { mutableStateOf<NightHold?>(null) }
    // Where on the band a drag of the whole of it was begun, as minutes since its start.
    var grip by remember { mutableIntStateOf(0) }
    val startLater = stringResource(R.string.sleep_dial_start_later)
    val startEarlier = stringResource(R.string.sleep_dial_start_earlier)
    val endLater = stringResource(R.string.sleep_dial_end_later)
    val endEarlier = stringResource(R.string.sleep_dial_end_earlier)
    BoxWithConstraints(
        Modifier.matchParentSize().semantics {
            contentDescription = caption
            customActions = listOf(
                CustomAccessibilityAction(startLater) { nudgeHandle(startMinute, 1, onStart) },
                CustomAccessibilityAction(startEarlier) { nudgeHandle(startMinute, -1, onStart) },
                CustomAccessibilityAction(endLater) { nudgeHandle(endMinute, 1, onEnd) },
                CustomAccessibilityAction(endEarlier) { nudgeHandle(endMinute, -1, onEnd) },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        val radius = SpanScene.radius(maxWidth.value, maxHeight.value)
        val ring = (radius - SpanScene.BAND).dp
        // The finger only where the face is: beside it the page is scrolled.
        Box(
            Modifier.size((radius * 2 + 16).dp).pointerInput(radius) {
                fun minuteAt(p: Offset) = minuteOfAngle(p.x - size.width / 2f, p.y - size.height / 2f)
                detectDragGestures(
                    onDragStart = { at ->
                        val minute = minuteAt(at)
                        val near = min(circularGap(minute, start), circularGap(minute, end)) <= HANDLE_REACH_MINUTES
                        val onBand = hypot(at.x - size.width / 2f, at.y - size.height / 2f) > (ring - BAND_REACH).toPx()
                        hold = when {
                            !onBand -> null
                            !near && SpanScene.lit(start, end, minute.toFloat()) > 0.5f -> NightHold.WHOLE
                            circularGap(minute, start) <= circularGap(minute, end) -> NightHold.START
                            else -> NightHold.END
                        }
                        grip = (minute - start + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY
                    },
                    onDragEnd = { hold = null },
                    onDragCancel = { hold = null },
                ) { change, _ ->
                    val held = hold ?: return@detectDragGestures
                    change.consume()
                    val minute = minuteAt(change.position)
                    when (held) {
                        NightHold.START -> setStart(minute)

                        NightHold.END -> setEnd(minute)

                        NightHold.WHOLE -> {
                            val long = (end - start + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY
                            val from = (minute - grip + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY
                            setStart(from)
                            setEnd((from + long) % MINUTES_IN_A_DAY)
                        }
                    }
                }
            },
        )
        // Between the handles, wherever on the band they stand; the two times are in the rows below as well.
        val large = LocalDensity.current.fontScale > LARGE_WORDS
        HeroFigure(figure, caption.takeUnless { large }, Modifier.widthIn(max = (ring - HANDLE / 2) * 2 - 8.dp))
        NightHandle(SleepIcon, startMinute, ring)
        NightHandle(Icons.Outlined.WbSunny, endMinute, ring)
    }
}

private val HANDLE = 44.dp

/** How far down from the band a finger still means the band. */
private val BAND_REACH = 34.dp

/** How near a handle a finger means the handle and not the band beside it. */
private const val HANDLE_REACH_MINUTES = 55

@Composable
private fun NightHandle(icon: ImageVector, minute: Int, ring: Dp) {
    val a = minute / MINUTES_IN_A_DAY.toFloat() * 2 * PI.toFloat()
    Box(
        // Absolute: the face is the same in a right-to-left layout.
        Modifier.absoluteOffset(x = ring * sin(a), y = -ring * cos(a))
            .size(HANDLE)
            .background(Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = PwnOnSun)
    }
}

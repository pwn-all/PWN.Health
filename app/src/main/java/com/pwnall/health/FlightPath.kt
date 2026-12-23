package com.pwnall.health

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * A walk as a camera flies over it: places at even steps of the ground covered, in map units, with the
 * jitter of the line taken out, which way the camera looks at each — [heading], degrees from north, not
 * wrapped at a whole turn — and when the walker was there. [metres] is how far the whole of it is.
 */
internal class FlightPath(
    val x: List<Double>,
    val y: List<Double>,
    val heading: List<Double>,
    val time: List<Long>,
    val metres: Double,
)

/**
 * The flight over [points], or null for a walk too short to fly over. The camera looks a little way
 * ahead of where it is, and its turns are smoothed over more ground than its path: a corner of a street
 * is a bend, not a jerk of the whole map.
 */
internal fun flightPath(points: List<TrackPointEntity>): FlightPath? {
    val route = projectRoute(points)
    if (points.size < 2 || route.any { !it.isFinite() }) return null
    val along = DoubleArray(points.size)
    for (index in 1 until points.size) {
        val east = route[index * 2] - route[index * 2 - 2]
        val step = hypot(east, route[index * 2 + 1] - route[index * 2 - 1])
        along[index] = along[index - 1] + step / mapUnitsFor(1.0, route[index * 2 + 1])
    }
    val metres = along.last()
    if (metres < FLIGHT_LEAST_M) return null
    val x = ArrayList<Double>(FLIGHT_STEPS)
    val y = ArrayList<Double>(FLIGHT_STEPS)
    val time = ArrayList<Long>(FLIGHT_STEPS)
    var next = 1
    for (step in 0 until FLIGHT_STEPS) {
        val at = metres * step / (FLIGHT_STEPS - 1)
        while (next < points.lastIndex && along[next] < at) next++
        val leg = along[next] - along[next - 1]
        val share = if (leg > 0.0) ((at - along[next - 1]) / leg).coerceIn(0.0, 1.0) else 0.0
        x += route[next * 2 - 2] + (route[next * 2] - route[next * 2 - 2]) * share
        y += route[next * 2 - 1] + (route[next * 2 + 1] - route[next * 2 - 1]) * share
        time += points[if (share < 0.5) next - 1 else next].timestamp
    }
    val smoothX = movingAverage(x, FLIGHT_SMOOTHING)
    val smoothY = movingAverage(y, FLIGHT_SMOOTHING)
    var last = 0.0
    val heading = smoothX.indices.map { step ->
        // The last places look on the way the camera already does: there is nothing ahead of them.
        val from = step.coerceAtMost(FLIGHT_STEPS - 1 - FLIGHT_AHEAD)
        val to = from + FLIGHT_AHEAD
        val east = smoothX[to] - smoothX[from]
        val south = smoothY[to] - smoothY[from]
        if (east != 0.0 || south != 0.0) last += nearestTurn(atan2(east, -south) * HALF_TURN_DEG / PI - last)
        last
    }
    return FlightPath(smoothX, smoothY, movingAverage(heading, FLIGHT_TURNING), time, metres)
}

/** [degrees] the short way round, from -180 to 180. */
private fun nearestTurn(degrees: Double): Double =
    degrees - 2 * HALF_TURN_DEG * Math.rint(degrees / (2 * HALF_TURN_DEG))

/**
 * Flies [camera] along [path]: down to its start first, then the length of it at one pace, looking the
 * way the walk went. [frame] is the part of the map in sight, asked at every step because the sheet over
 * its foot can move meanwhile, and [onAt] hears when the walker was where the camera is. With the
 * system's animations off it is over at once.
 */
internal suspend fun flyOver(
    path: FlightPath,
    camera: MapCamera,
    tilt: MapTilt,
    frame: () -> Size,
    onAt: (Long) -> Unit,
) {
    val across = (path.metres * FLIGHT_VIEW_SHARE).coerceIn(FLIGHT_NEAREST_M, FLIGHT_FARTHEST_M)
    // Never farther off than the whole walk is framed at: a flight comes down to the ground.
    val scale = maxOf(frame().minDimension / mapUnitsFor(across, path.y.first()), camera.pixelsPerUnit)
    val fromX = camera.centerX
    val fromY = camera.centerY
    val fromScale = ln(camera.pixelsPerUnit)
    val fromHeading = tilt.heading.toDouble()
    val turn = nearestTurn(path.heading.first() - fromHeading)
    val fromPitch = tilt.pitch
    animate(0f, 1f, animationSpec = tween(FLIGHT_DESCENT_MS, easing = FastOutSlowInEasing)) { t, _ ->
        camera.stand(
            fromX + (path.x.first() - fromX) * t,
            fromY + (path.y.first() - fromY) * t,
            exp(fromScale + (ln(scale) - fromScale) * t),
            frame(),
        )
        tilt.heading = (fromHeading + turn * t).mod(2 * HALF_TURN_DEG).toFloat()
        tilt.pitch = fromPitch + (DEFAULT_PITCH - fromPitch) * t
    }
    val millis = (path.metres / FLIGHT_METRES_PER_MS).roundToInt().coerceIn(FLIGHT_LEAST_MS, FLIGHT_MOST_MS)
    animate(0f, path.x.lastIndex.toFloat(), animationSpec = tween(millis, easing = LinearEasing)) { at, _ ->
        val step = at.toInt().coerceAtMost(path.x.lastIndex - 1)
        val share = at - step
        fun List<Double>.here() = this[step] + (this[step + 1] - this[step]) * share
        camera.stand(path.x.here(), path.y.here(), scale, frame())
        tilt.heading = path.heading.here().mod(2 * HALF_TURN_DEG).toFloat()
        onAt(path.time[if (share < 0.5f) step else step + 1])
    }
}

private const val HALF_TURN_DEG = 180.0

/** How many places a flight is laid through, and how many of them each one is smoothed over. */
internal const val FLIGHT_STEPS = 200
private const val FLIGHT_SMOOTHING = 7
private const val FLIGHT_AHEAD = 6
private const val FLIGHT_TURNING = 21

/** A walk shorter than this is seen whole where it stands. */
internal const val FLIGHT_LEAST_M = 100.0

/** How much of the walk is in sight from the camera, and the nearest and the farthest it flies. */
private const val FLIGHT_VIEW_SHARE = 0.3
private const val FLIGHT_NEAREST_M = 300.0
private const val FLIGHT_FARTHEST_M = 3_000.0

private const val FLIGHT_DESCENT_MS = 1_200
private const val FLIGHT_METRES_PER_MS = 0.2
private const val FLIGHT_LEAST_MS = 10_000
private const val FLIGHT_MOST_MS = 36_000

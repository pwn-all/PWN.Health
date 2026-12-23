package com.pwnall.health

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The map is always seen tilted, from above and behind, turned the way the phone faces — a compass
 * card under the walk. The ground is [GroundShading]'s, drawn on the GPU; what is here is the camera
 * that both it and the CPU draw with, and the few things the CPU still draws through it: the walk on
 * the ground it climbed ([TiltGround]), the rivers as rows of dots, the phone and the photos.
 */
@Stable
internal class MapTilt {
    /** Which way the camera looks, in degrees clockwise from true north. */
    var heading by mutableFloatStateOf(0f)

    /**
     * How far above the horizon the camera looks down at the middle, in degrees: from [MIN_PITCH],
     * just above the ground, to [MAX_PITCH], nearly overhead but never straight down on the walk.
     */
    var pitch by mutableFloatStateOf(DEFAULT_PITCH)

    /**
     * The pitch the last frame was drawn at: [pitch], or steeper where the ground behind would not let
     * the eye clear ([tiltView]). Not state — a frame writes it — and read by a drag, which moves the
     * ground the finger sees.
     */
    var shownPitch: Float? = null

    /** Whether the phone's compass turns the map; without one, two fingers do. */
    var compass by mutableStateOf(false)

    /** Whether the person has taken the turning over: the compass leaves the map as it is turned until let go. */
    var held by mutableStateOf(false)

    /**
     * Where the phone faces, in degrees clockwise from true north, once the compass has read it. The
     * arrow on the position points there; while the camera follows, the map turns to it as well.
     */
    var facing by mutableStateOf<Float?>(null)

    companion object {
        /** Kept across a rotation of the phone, as the camera is. */
        val Saver: Saver<MapTilt, Any> = listSaver(
            save = { listOf<Any>(it.heading, it.pitch, it.held) },
            restore = { saved ->
                MapTilt().apply {
                    heading = saved[0] as Float
                    pitch = (saved.getOrNull(1) as? Float ?: DEFAULT_PITCH).coerceIn(MIN_PITCH, MAX_PITCH)
                    held = saved.getOrNull(2) as? Boolean ?: false
                }
            },
        )
    }
}

/**
 * The tilted camera for one frame. It looks at the map point [centerX], [centerY] — the middle of the
 * view, on screen at [middleX], [middleY] — toward the heading, from [distance] pixels away along a
 * line of sight [pitch] degrees below the horizon; a map unit there is [zoom] pixels, as on the flat
 * map. Heights are drawn [metrePx] pixels a metre, counted from [baseM], the ground under the middle.
 * [closestZoom] is as near as the camera may come, in the same pixels a unit as [zoom].
 *
 * In [project] and in the ground shader, positions are pixels at the middle, east and south of it.
 */
internal class TiltCamera(
    val centerX: Double,
    val centerY: Double,
    val zoom: Double,
    val heading: Float,
    val pitch: Float,
    val size: Size,
    val metrePx: Float,
    val baseM: Float,
    val closestZoom: Double = zoom,
    /** The visible view's shorter side, in pixels: what the ground's and the walk's raising are measured against. */
    val viewPx: Float = size.width,
) {
    val sinHeading = sin(heading * PI / HALF_TURN).toFloat()
    val cosHeading = cos(heading * PI / HALF_TURN).toFloat()

    // The line of sight's angle from straight down, as the shader takes it: its sine and cosine.
    val sinTilt = cos(pitch * PI / HALF_TURN).toFloat()
    val cosTilt = sin(pitch * PI / HALF_TURN).toFloat()
    val distance = DISTANCE_SIDES * maxOf(size.height, size.width)
    val middleX = size.width / 2
    val middleY = size.height * MIDDLE_SHARE

    /** The map point under the eye, and how high over [baseM] the eye stands, in metres. */
    val eyeX: Double get() = centerX - distance * sinTilt * sinHeading / zoom
    val eyeY: Double get() = centerY + distance * sinTilt * cosHeading / zoom
    val eyeM: Float get() = distance * cosTilt / metrePx

    /**
     * This camera with its middle on [ground] — the relief and the walk laid into it, so a phone on the
     * walk's raised ground is not drawn off the top of the screen — or higher, where the slope behind the
     * middle climbs to the eye, until the eye stands [EYE_CLEAR_SHARE] of its height clear of the ground
     * under it: from inside a hill the ground would be all one dot.
     */
    fun standingOn(ground: TiltGround): TiltCamera {
        val middle = ground.heightAt(centerX, centerY)
        val lowest = ground.heightAt(eyeX, eyeY) - (1 - EYE_CLEAR_SHARE) * eyeM
        return TiltCamera(
            centerX, centerY, zoom, heading, pitch, size, metrePx,
            maxOf(
                middle,
                lowest,
            ),
            closestZoom, viewPx,
        )
    }

    /**
     * Writes where map point [x], [y] standing [heightM] metres high lands on screen, and its nearness
     * — the middle's depth over its own — into [out]; false where it is behind the camera or too near it.
     */
    fun project(x: Double, y: Double, heightM: Float, out: FloatArray): Boolean {
        val east = ((x - centerX) * zoom).toFloat() + distance * sinTilt * sinHeading
        val south = ((y - centerY) * zoom).toFloat() - distance * sinTilt * cosHeading
        val up = (heightM - baseM) * metrePx - distance * cosTilt
        val ahead = east * sinHeading - south * cosHeading
        val across = east * cosHeading + south * sinHeading
        val depth = sinTilt * ahead - cosTilt * up
        // Written so a non-finite depth — a point no place on Earth — is not in front either.
        if (!(depth >= distance * NEAREST_SHARE)) return false
        val rise = cosTilt * ahead + sinTilt * up
        out[0] = middleX + distance * across / depth
        out[1] = middleY - distance * rise / depth
        out[2] = distance / depth
        return true
    }

    /** The map point on level ground at the middle's height under pixel [px], [py]; null above the horizon. */
    fun groundUnder(px: Float, py: Float): Offset2? {
        val u = (px - middleX) / distance
        val v = (py - middleY) / distance
        val wz = -cosTilt - v * sinTilt
        if (wz > -HORIZON_GRAZE) return null
        val forward = sinTilt - v * cosTilt
        val wEast = forward * sinHeading + u * cosHeading
        val wSouth = -forward * cosHeading + u * sinHeading
        val t = distance * cosTilt / -wz
        val east = -distance * sinTilt * sinHeading + t * wEast
        val south = distance * sinTilt * cosHeading + t * wSouth
        return Offset2(centerX + east / zoom, centerY + south / zoom)
    }
}

/**
 * The camera for [camera]'s view of a canvas [size], turned and tipped as [tilt] says: the ground under the middle
 * from [relief], and its heights raised until the view's relief stands about [RELIEF_SHARE] of the
 * view's width, at most [MAX_EXAGGERATION] times — a plain needs it to show at all, a mountain range
 * none. The walk's own [climbM] counts with the relief in view: laid into the ground, it is raised
 * with it, and a hundred metres climbed on a plain raised eightfold would leave the walk's ends off
 * the screen. Its heights are counted from the sea until it stands on the ground ([tiltView]).
 */
internal fun tiltCamera(
    camera: MapCamera,
    tilt: MapTilt,
    size: Size,
    relief: ReliefFrame?,
    climbM: Float = 0f,
    viewPx: Float = size.width,
    sight: Size = size,
    fog: Float = Float.POSITIVE_INFINITY,
): TiltCamera {
    val unitsPerMetre = mapUnitsFor(1.0, camera.centerY)
    val viewMetres = viewPx / camera.pixelsPerUnit / unitsPerMetre
    val truePx = (unitsPerMetre * camera.pixelsPerUnit).toFloat()
    val level = TiltCamera(
        camera.centerX,
        camera.centerY,
        camera.pixelsPerUnit,
        tilt.heading,
        tilt.pitch,
        size,
        truePx,
        0f,
        camera.closest,
        viewPx,
    )
    val span = maxOf(relief?.let { level.spanInSight(it, sight, fog) } ?: 1f, climbM, 1f)
    val exaggeration = (RELIEF_SHARE * viewMetres / span).toFloat().coerceIn(1f, MAX_EXAGGERATION)
    return TiltCamera(
        camera.centerX,
        camera.centerY,
        camera.pixelsPerUnit,
        tilt.heading,
        tilt.pitch,
        size,
        truePx * exaggeration,
        0f,
        camera.closest,
        viewPx,
    )
}

/**
 * The span of [relief], highest less lowest, over the ground this camera sees in the [sight] round its
 * middle — the part of the canvas left showing: a grid of its pixels each traced to the level ground,
 * as far as the ground the view reaches and the [fog] in pixels lets it be seen. The relief in view,
 * not the whole picture, which reaches four views out: a hill entering its far edge would flatten the
 * ground on screen to a fifth in one frame; and looking low across the ground, a ridge kilometres
 * ahead is in view and counts.
 */
private fun TiltCamera.spanInSight(relief: ReliefFrame, sight: Size, fog: Float): Float {
    // No farther than the fog, past which the ground has faded and a ridge is not seen.
    val far = minOf(TILT_REACH_WIDTHS * size.maxDimension, fog) / zoom
    var low = Float.MAX_VALUE
    var high = -Float.MAX_VALUE
    for (i in 0..SIGHT_SAMPLES) {
        for (j in 0..SIGHT_SAMPLES) {
            val px = middleX + sight.width * (i.toFloat() / SIGHT_SAMPLES - HALF_SIGHT)
            val py = middleY + sight.height * (j.toFloat() / SIGHT_SAMPLES - HALF_SIGHT)
            // Above the horizon, sky: nothing to read.
            val point = groundUnder(px, py) ?: continue
            val dx = point.x - centerX
            val dy = point.y - centerY
            val share = minOf(1.0, far / maxOf(hypot(dx, dy), Double.MIN_VALUE))
            val height = relief.heightAt(centerX + dx * share, centerY + dy * share)
            low = minOf(low, height)
            high = maxOf(high, height)
        }
    }
    return if (high >= low) high - low else 0f
}

/**
 * This camera with the ground raised no more than lets the middle stay on screen: ground rising from
 * the middle to under the eye — read by [heightAt], the relief and the walk laid into it — stands the
 * camera up off the middle ([TiltCamera.standingOn]), and past the eye's own height the middle would
 * leave the foot of the screen. The hill behind is outside the view the exaggeration was taken from.
 * Never below the ground's own scale.
 */
internal fun TiltCamera.clearOfEye(heightAt: (Double, Double) -> Float): TiltCamera {
    val rise = heightAt(eyeX, eyeY) - heightAt(centerX, centerY)
    val most = (1 - EYE_CLEAR_SHARE) * distance * cosTilt / rise
    if (rise <= 0f || metrePx <= most) return this
    val truePx = (mapUnitsFor(1.0, centerY) * zoom).toFloat()
    return TiltCamera(centerX, centerY, zoom, heading, pitch, size, maxOf(most, truePx), baseM, closestZoom, viewPx)
}

/**
 * One frame's tilted camera and the ground it looks at: the [relief], and [walk] laid into it as
 * [fitted] says, its climb raised as [routeBoost] raises it at this zoom — the camera standing on
 * that ground ([TiltCamera.standingOn]).
 */
internal fun tiltView(
    camera: MapCamera,
    tilt: MapTilt,
    size: Size,
    relief: ReliefImage?,
    fitted: WalkGround?,
    visible: Size = size,
    drawnOn: Rect? = null,
): Pair<TiltCamera, TiltGround> {
    // A walk whose ground lies wholly beyond the ground drawn — [drawnOn], the picture of it in hand,
    // where it holds the middle, or else what the view can reach — changes nothing on screen, and
    // neither holds the exaggeration down nor is marched through.
    val middle = Offset(camera.centerX.toFloat(), camera.centerY.toFloat())
    val picture = drawnOn?.takeIf { it.contains(middle) }
    val reach = picture ?: camera.viewport(size).tiltReach()
    val laid = fitted?.takeIf { it.onRelief == (relief != null) && it.offset.detail.box.overlaps(reach) }
    // Raised against the part of the canvas left showing, its shorter side: a landscape screen with the
    // walk's sheet over its foot shows a strip, and a rise raised for its width would leave it.
    val climb = laid?.climbM ?: 0f
    val fog = picture?.let { fogReach(it, relief, camera.centerX, camera.centerY, camera.pixelsPerUnit) }
        ?: Float.POSITIVE_INFINITY
    val level = tiltCamera(camera, tilt, size, relief?.ground, climb, visible.minDimension, visible, fog)
    // Laid against the relief or against flat ground, the walk's layers stand on that and no other:
    // for the moment one is read before the other, the walk waits rather than stand on the wrong one.
    val ground = TiltGround(relief?.ground, laid, routeBoost(laid, level))
    val cleared = level.clearOfEye(ground::heightAt)
    // The ground raised less, the walk's own raising is worked out again for it, then held as far as
    // keeps the middle on screen.
    val boosted = if (cleared === level) ground else TiltGround(relief?.ground, laid, routeBoost(laid, cleared))
    val held = boosted.heldUnder(cleared)
    // Ground behind steeper than any lowering lets the eye clear — a mountainside at the closest zoom
    // — and the camera looks down more steeply, just as far as it must, so the pitch runs on smoothly
    // as the view pans. A ridge between the middle and the eye may clear at one pitch and not at a
    // steeper one: the first pitch that clears is found going down in steps, then halved toward.
    if (cleared.clears(held)) return cleared.standingOn(held) to held
    // Each pitch tried with the walk's raising held for that pitch, as it would be drawn.
    fun clearsAt(pitch: Float): Boolean = cleared.tipped(pitch).let { it.clears(boosted.heldUnder(it)) }
    var shallow = cleared.pitch
    var steep = shallow
    while (steep < MAX_PITCH && !clearsAt(steep)) {
        shallow = steep
        steep = minOf(steep + PITCH_SCAN_DEG, MAX_PITCH)
    }
    if (clearsAt(steep)) {
        repeat(PITCH_HALVINGS) {
            val middle = (shallow + steep) / 2
            if (clearsAt(middle)) steep = middle else shallow = middle
        }
    }
    val view = cleared.tipped(steep)
    // The walk's raising held again from what was asked: tipped down, the eye may clear more of it.
    val stood = boosted.heldUnder(view)
    return view.standingOn(stood) to stood
}

/**
 * Whether, stood on [ground], this camera keeps its middle on screen: the rise to under the eye is
 * within its height.
 */
internal fun TiltCamera.clears(ground: TiltGround): Boolean =
    // A pixel's grace, or a rise equal to what is allowed but for rounding would tip the camera.
    ground.heightAt(eyeX, eyeY) - ground.heightAt(centerX, centerY) <=
        ((1 - EYE_CLEAR_SHARE) * distance * cosTilt + 1) / metrePx

/** Whether map point [x], [y] lies within [fog] pixels of the middle, measured on the ground as the shader does. */
internal fun TiltCamera.within(x: Double, y: Double, fog: Float): Boolean =
    fog == Float.POSITIVE_INFINITY || hypot((x - centerX) * zoom, (y - centerY) * zoom) <= fog

/**
 * Whether all of [box] lies further than [fog] pixels from the middle, measured as [within] measures:
 * with the grace of two of the Float's steps at the box's corners, which at the closest zoom are pixels.
 */
internal fun TiltCamera.beyondFog(box: Rect, fog: Float): Boolean {
    if (fog == Float.POSITIVE_INFINITY) return false
    val dx = maxOf(box.left - centerX, centerX - box.right, 0.0)
    val dy = maxOf(box.top - centerY, centerY - box.bottom, 0.0)
    val step = Math.ulp(maxOf(abs(box.left), abs(box.right), abs(box.top), abs(box.bottom))).toDouble()
    return hypot(dx * zoom, dy * zoom) > fog + 2 * step * zoom + 1
}

/**
 * Which sides of the square round the fog — [fog] pixels each way from the middle — map point [x], [y]
 * lies past: 1 west, 2 east, 4 north, 8 south; 0 within it, or with no fog.
 */
internal fun TiltCamera.fogSide(x: Double, y: Double, fog: Float): Int {
    if (fog == Float.POSITIVE_INFINITY) return 0
    val dx = (x - centerX) * zoom
    val dy = (y - centerY) * zoom
    return (if (dx < -fog) FOG_WEST else 0) or (if (dx > fog) FOG_EAST else 0) or
        (if (dy < -fog) FOG_NORTH else 0) or (if (dy > fog) FOG_SOUTH else 0)
}

/** This camera looking down at [pitch] instead. */
internal fun TiltCamera.tipped(pitch: Float): TiltCamera =
    TiltCamera(centerX, centerY, zoom, heading, pitch, size, metrePx, baseM, closestZoom, viewPx)

/** The part of the world the tilted camera can see from the middle of [this] view, a margin included. */
internal fun Rect.tiltReach(): Rect = inflate(width * TILT_REACH_WIDTHS)

/**
 * How far past [this] limit, where the camera may go, a tilted [view] still has ground to show: a
 * view's length. Looking low across the ground the camera sees almost a screen's height behind its
 * middle, and from the edge of the limit that would be paper under the bottom of the screen.
 */
internal fun Rect.tiltLimit(view: Rect): Rect =
    inflate(maxOf(view.width, view.height)).let { Rect(it.left, maxOf(it.top, 0f), it.right, minOf(it.bottom, 1f)) }

/**
 * Where the ground fades out, in pixels from the middle: at the nearer edge of the ground picture
 * [covers] and the [relief]'s — a relief narrowed round a world too wide would otherwise stand its
 * edge's heights out to the ground's.
 */
internal fun fogReach(covers: Rect, relief: ReliefImage?, camera: TiltCamera): Float =
    fogReach(covers, relief, camera.centerX, camera.centerY, camera.zoom)

/** [fogReach] from map point [x], [y] at [zoom] pixels a map unit. */
internal fun fogReach(covers: Rect, relief: ReliefImage?, x: Double, y: Double, zoom: Double): Float {
    val reach = covers.reachFrom(x, y, zoom)
    return relief.at(x, y)?.let { minOf(reach, it.covers.reachFrom(x, y, zoom)) } ?: reach
}

/**
 * [this] relief picture where it holds map point [x], [y], the view's middle; null where it does not.
 * One the middle has left is stale — the next could not be read — and the frame stands on none rather
 * than on a picture whose edge would close the fog round the middle and blank the map.
 */
internal fun ReliefImage?.at(x: Double, y: Double): ReliefImage? =
    this?.takeIf { it.covers.contains(Offset(x.toFloat(), y.toFloat())) }

/**
 * How far [this] picture reaches from [camera]'s middle every way, in pixels there: where the fog has
 * closed. Measured to the nearest edge — the picture is not centred on a view panned across it, and
 * past its edge the shader would smear the edge's texels and the rivers run on over nothing.
 */
internal fun Rect.reachFrom(camera: TiltCamera): Float = reachFrom(camera.centerX, camera.centerY, camera.zoom)

/** [reachFrom] map point [x], [y] at [zoom] pixels a map unit. */
internal fun Rect.reachFrom(x: Double, y: Double, zoom: Double): Float {
    val near = minOf(x - left, right - x, y - top, bottom - y)
    return (near.coerceAtLeast(0.0) * zoom).toFloat().coerceAtLeast(1f)
}

/**
 * The ground's height under each fix of [route], from [heights]: what [drawRouteTilted] stands the walk
 * on. Worked out once for a route and a relief, not on every frame the compass turns the map.
 */
internal fun routeFloors(route: DoubleArray, heights: ReliefFrame?): FloatArray? =
    heights?.let { FloatArray(route.size / 2) { index -> it.heightAt(route[index * 2], route[index * 2 + 1]) } }

/**
 * The ground the tilted map stands everything on, in one frame: the relief's [cells], read as the GPU
 * reads its picture — the sea's level where there are none — and round a walk what [walk] lays into
 * it: the relief's error under the walk, and the walk's own climb raised [gain] times as [routeBoost]
 * says. The shader reads the same pictures the same way, so the walk, the rivers and the marks stand on
 * the dots and not over or under them.
 */
internal class TiltGround(private val cells: ReliefFrame?, val walk: WalkGround?, val gain: Float) {
    fun heightAt(x: Double, y: Double): Float {
        val relief = cells?.heightAt(x, y) ?: 0f
        val laid = walk ?: return relief
        return relief + laid.offset.detail.at(x, y) + (gain - 1) * laid.climb.detail.at(x, y)
    }

    /**
     * This ground with the walk's climb raised no more than lets [camera]'s middle stay on screen,
     * where the camera itself is at the ground's own scale already ([TiltCamera.clearOfEye]) and
     * the walk's raising alone still stands it up off the middle.
     */
    fun heldUnder(camera: TiltCamera): TiltGround {
        val laid = walk ?: return this
        val climbRise =
            laid.climb.detail.at(camera.eyeX, camera.eyeY) - laid.climb.detail.at(camera.centerX, camera.centerY)
        val rise = heightAt(camera.eyeX, camera.eyeY) - heightAt(camera.centerX, camera.centerY)
        val allowed = (1 - EYE_CLEAR_SHARE) * camera.distance * camera.cosTilt / camera.metrePx
        if (gain <= 1f || climbRise <= 0f || rise <= allowed) return this
        return TiltGround(cells, laid, (gain - (rise - allowed) / climbRise).coerceAtLeast(1f))
    }
}

/**
 * How many times higher than the ground the walk's own climb is drawn. The ground is raised for the
 * relief round the whole view, and beside a hill ten kilometres off a walk's forty-metre climb would
 * stand a pair of pixels high. So the walk's [climbM] is raised on its own until it stands a fifth of the
 * walk's [walkM] across, at most [MAX_EXAGGERATION] times, while the [viewM]-wide view is up to twice
 * the walk; by six times the walk it is raised no more than the ground's [groundExaggeration], and a
 * far view shows the hills and mountains alone. A climb under [MIN_CLIMB_M] is taken as that much: the
 * rest is the barometer's noise as much as the ground.
 */
internal fun routeBoost(climbM: Float, walkM: Double, viewM: Double, groundExaggeration: Float): Float {
    if (walkM <= 0.0 || viewM <= 0.0 || groundExaggeration <= 0f) return 1f
    val full = (ROUTE_RISE_SHARE * walkM / maxOf(climbM, MIN_CLIMB_M)).toFloat().coerceIn(1f, MAX_EXAGGERATION)
    val fade = (ln(ROUTE_RISE_GONE * walkM / viewM) / ln(ROUTE_RISE_GONE / ROUTE_RISE_FULL)).toFloat()
    val wanted = 1f + (full - 1f) * fade.coerceIn(0f, 1f)
    return maxOf(wanted / groundExaggeration, 1f)
}

/**
 * The size a walk's climb is measured against: the walk's own [walkM] or half the [closestViewM] the
 * map can come down to, the larger. A walk of a hundred metres seen as close as the map goes still
 * fills a seventh of the view, so against its own size its climb would never be raised.
 */
internal fun riseSize(walkM: Double, closestViewM: Double): Double = maxOf(walkM, closestViewM / ROUTE_RISE_FULL)

/**
 * [this] box with room on every side for a walk's [climbM] raised over the ground — [routeBoost] stands it
 * up to a fifth of the walk's size, raised at most [MAX_EXAGGERATION] times — or for the [reliefM] the
 * ground under it rises, at least as high as it is, whichever is more: looking along the ground the
 * camera sees that much of it rise on screen past where the box ends. No climb and no rise, no room.
 */
internal fun Rect.withRoomToRise(climbM: Float, reliefM: Float = 0f): Rect {
    val unitsPerMetre = mapUnitsFor(1.0, center.y.toDouble())
    // Never less than the climb itself: a climb steeper than a fifth of the walk is drawn as it is.
    val raised = minOf(ROUTE_RISE_SHARE * maxDimension, climbM * MAX_EXAGGERATION * unitsPerMetre)
    val walk = maxOf(climbM * unitsPerMetre, raised)
    return inflate(maxOf(walk, reliefM * unitsPerMetre).toFloat())
}

/** [routeBoost] for the walk [laid] as [camera] shows it; 1 with none laid. */
internal fun routeBoost(laid: WalkGround?, camera: TiltCamera): Float {
    if (laid == null) return 1f
    val unitsPerMetre = mapUnitsFor(1.0, camera.centerY)
    val ground = camera.metrePx / (unitsPerMetre * camera.zoom).toFloat()
    val viewM = camera.viewPx / camera.zoom / unitsPerMetre
    val closestViewM = camera.viewPx / camera.closestZoom / unitsPerMetre
    return routeBoost(laid.climbM, riseSize(laid.extent / unitsPerMetre, closestViewM), viewM, ground)
}

/** [route]'s width or height, the larger, in map units; 0 with no fix. */
internal fun routeExtent(route: DoubleArray): Double {
    if (route.isEmpty()) return 0.0
    var west = Double.MAX_VALUE
    var east = -Double.MAX_VALUE
    var north = Double.MAX_VALUE
    var south = -Double.MAX_VALUE
    for (index in 0 until route.size / 2) {
        west = minOf(west, route[index * 2])
        east = maxOf(east, route[index * 2])
        north = minOf(north, route[index * 2 + 1])
        south = maxOf(south, route[index * 2 + 1])
    }
    return maxOf(east - west, south - north)
}

/**
 * The walk tilted: on the [ground] it climbed — the relief under each fix, [floors] from [routeFloors],
 * and what the walk lays into it under each fix ([WalkLayer.along]) — so the line lies on the dots;
 * in its own colours, a casing of the land's colour under it, and its stops and two ends.
 */
internal fun DrawScope.drawRouteTilted(
    walk: DrawnRoute,
    floors: FloatArray?,
    ground: TiltGround,
    camera: TiltCamera,
    style: MapStyle,
    fog: Float = Float.POSITIVE_INFINITY,
) {
    val points = walk.points
    val route = walk.route
    val count = route.size / 2
    if (count == 0 || points.size != count) return
    // A walk wholly past the fog has nothing to draw, and not one of its fixes is worth projecting.
    if (walk.bounds?.let { camera.beyondFog(it, fog) } == true) return
    val under = floors?.takeIf { it.size == count }
    // A walk still recording runs on past the ground laid for it: its newer fixes read the ground itself.
    val laid = ground.walk?.takeIf { it.laysFirstOf(points) }
    val laidFor = when {
        laid != null -> laid.offset.along.size
        ground.walk != null -> 0
        else -> count
    }
    val lift = ROUTE_LIFT_PX / camera.metrePx
    val point = FloatArray(3)
    for (index in 0 until count) {
        walk.place(index, camera, fog, point) { x, y ->
            lift + when {
                under == null || index >= laidFor -> ground.heightAt(x, y)
                laid == null -> under[index]
                else -> under[index] + laid.offset.along[index] + (ground.gain - 1) * laid.climb.along[index]
            }
        }
    }
    val line = TiltedLine(walk, camera, ground, lift, fog)
    val path = Path()
    // The ground's own colour under the whole line, a little wider than it, as on the flat map: the
    // line owes its 3:1 to whatever it is drawn on, and over forest and rock that is the casing.
    line.addTo(path, 0, count)
    drawPath(path, style.land, style = Stroke(CASING_WIDTH.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    inkedLine(line, path, walk.ink)
    marks(walk.air, walk.shown, points, style)
}

/** The line in runs of one ink. */
private fun DrawScope.inkedLine(line: TiltedLine, path: Path, ink: RouteInk) {
    val runs = ink.runEnds
    // One ink the whole way: the casing's path is the line's, and is stroked again rather than laid again.
    if (runs.size == 1) {
        if (!path.isEmpty) {
            val stroke = Stroke(ink.widths[0] * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, Color(ink.colors[0]), style = stroke)
        }
        return
    }
    var from = 0
    for (to in runs) {
        path.rewind()
        // The segment into each fix of the run, the one into its first as well: each segment once.
        line.addTo(path, maxOf(from - 1, 0), to)
        // A run wholly past the fog or behind the eye has nothing to stroke.
        if (!path.isEmpty) {
            val stroke = Stroke(ink.widths[from] * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, Color(ink.colors[from]), style = stroke)
        }
        from = to
    }
}

/**
 * Stands fix [index] of this walk at [height] and projects it into the walk's scratch arrays, for
 * [drawRouteTilted]. Past the fog the ground has faded to paper, and a line there would float over
 * nothing: a fix past the square round the fog is past the fog, and is neither stood nor projected.
 */
private inline fun DrawnRoute.place(
    index: Int,
    camera: TiltCamera,
    fog: Float,
    point: FloatArray,
    height: (Double, Double) -> Float,
) {
    val x = route[index * 2]
    val y = route[index * 2 + 1]
    sides[index] = camera.fogSide(x, y, fog).toByte()
    if (sides[index].toInt() != 0) {
        shown[index] = false
        return
    }
    heights[index] = height(x, y)
    shown[index] = camera.project(x, y, heights[index], point) && camera.within(x, y, fog)
    air[index * 2] = point[0]
    air[index * 2 + 1] = point[1]
}

/**
 * A walk's line on the tilted map, as [drawRouteTilted] projected it into the walk's scratch arrays:
 * broken where the walk was paused, and cut where a segment passes behind the eye rather than dropped,
 * or the line would stop short of the foot of the screen.
 */
private class TiltedLine(
    private val walk: DrawnRoute,
    private val camera: TiltCamera,
    private val ground: TiltGround,
    private val lift: Float,
    private val fog: Float,
) {
    private val point = FloatArray(3)
    private val edge = FloatArray(3)
    private val span = DoubleArray(2)
    private var lastX = 0f
    private var lastY = 0f

    /**
     * Fixes [from] until [to] into [path], the first a start: the segment into it is the caller's to add.
     * A fix within [MIN_STEP_PX] of the last one drawn is passed over where the line runs on past it:
     * a stop held for a hundred fixes, or a day's walk seen whole, is not thousands of joins a frame.
     */
    fun addTo(path: Path, from: Int, to: Int) {
        penAt = -1
        for (index in from until to) {
            if (index > from && drawsInto(walk.points, walk.route, index)) {
                val runsOn = index + 1 < to && walk.shown[index + 1] && drawsInto(walk.points, walk.route, index + 1)
                segment(path, index - 1, index, runsOn)
            } else if (walk.shown[index]) {
                penTo(path, index)
            }
        }
    }

    // The fix the pen stands at, or -1: a segment that ended short of its fix — at the fog's edge, or
    // behind the eye — leaves it elsewhere, and the next one, its start in sight, starts afresh there.
    private var penAt = -1

    private fun penTo(path: Path, index: Int) {
        path.moveTo(walk.air[index * 2], walk.air[index * 2 + 1])
        lastX = walk.air[index * 2]
        lastY = walk.air[index * 2 + 1]
        penAt = index
    }

    /**
     * The segment from fix [a] to fix [b], in pieces [ROUTE_DRAPE_PX] long on screen laid on the ground
     * between them — a car's stride, a chord over a stretch the receiver lost, would otherwise run
     * through the hill between its ends — each piece cut where it passes behind the eye.
     */
    private fun segment(path: Path, a: Int, b: Int, runsOn: Boolean) {
        // Within the fog only: a segment crossing the ground in sight from far past it either way is laid
        // from where it enters to where it leaves, not sampled so sparsely that no piece falls in sight.
        // Both ends past one side of the fog's square: none of it is in the fog, and no more is asked.
        if ((walk.sides[a].toInt() and walk.sides[b].toInt()) != 0 || !inFog(a, b)) {
            penAt = -1
            return
        }
        val from = span[0]
        val to = span[1]
        val pieces = pieces(a, b, to - from)
        px = walk.route[a * 2]
        py = walk.route[a * 2 + 1]
        ph = walk.heights[a]
        var seen = walk.shown[a]
        // An end past the fog's square was not stood on the ground this frame: it is reached on the
        // ground, as a point within the segment is, however near the fog's edge the rounding puts it.
        if (from > 0.0 || walk.sides[a].toInt() != 0) {
            seen = reach(a, b, from, end = false)
            if (seen) {
                path.moveTo(point[0], point[1])
                lastX = point[0]
                lastY = point[1]
            }
            px = qx
            py = qy
            ph = qh
        } else if (seen && penAt != a) {
            penTo(path, a)
        }
        for (piece in 1..pieces) {
            val end = piece == pieces && to >= 1.0 && walk.sides[b].toInt() == 0
            val inFront = reach(a, b, from + (to - from) * piece / pieces, end)
            join(path, seen, inFront, passable = end && runsOn)
            px = qx
            py = qy
            ph = qh
            seen = inFront
        }
        penAt = if (seen && to >= 1.0) b else -1
    }

    // The piece in hand: from p to q, in map units and metres; q's place on screen in [point].
    private var px = 0.0
    private var py = 0.0
    private var ph = 0f
    private var qx = 0.0
    private var qy = 0.0
    private var qh = 0f

    /**
     * Sets q [share] of the way from fix [a] to fix [b] — on the ground, or at [b] itself at the [end] —
     * and says whether it is in front of the eye.
     */
    private fun reach(a: Int, b: Int, share: Double, end: Boolean): Boolean {
        val route = walk.route
        if (end) {
            qx = route[b * 2]
            qy = route[b * 2 + 1]
            qh = walk.heights[b]
            point[0] = walk.air[b * 2]
            point[1] = walk.air[b * 2 + 1]
            return walk.shown[b]
        }
        qx = route[a * 2] + (route[b * 2] - route[a * 2]) * share
        qy = route[a * 2 + 1] + (route[b * 2 + 1] - route[a * 2 + 1]) * share
        qh = ground.heightAt(qx, qy) + lift
        // Within the stretch [withinFog] clipped to the fog: tested against the circle again, a point on
        // its edge could round outward, and a chord one piece long would vanish.
        return camera.project(qx, qy, qh, point)
    }

    /**
     * The piece from p to q into [path], as much of it as is in front of the eye; q passed over where
     * it is [passable] and near the last point drawn.
     */
    private fun join(path: Path, seen: Boolean, inFront: Boolean, passable: Boolean) {
        when {
            // A piece a screen past one edge is not drawn: the pen goes on to its end unseen.
            seen && inFront && offScreen(lastX, lastY, point[0], point[1]) -> {
                path.moveTo(point[0], point[1])
                lastX = point[0]
                lastY = point[1]
            }

            seen && inFront -> if (!(passable && near(point[0], point[1]))) lineTo(path, point[0], point[1])

            // Into the space behind the eye: as far as the piece stays in front of it.
            seen -> if (camera.lastInFront(px, py, ph, qx, qy, qh, edge, fog)) path.lineTo(edge[0], edge[1])

            // Out of it: from where the piece comes in front.
            inFront -> {
                val from = if (camera.lastInFront(qx, qy, qh, px, py, ph, edge, fog)) edge else point
                path.moveTo(from[0], from[1])
                lineTo(path, point[0], point[1])
            }
        }
    }

    /** How many pieces the segment from fix [a] to fix [b] is laid in: one where it is short, or off the screen. */
    private fun pieces(a: Int, b: Int, share: Double): Int {
        val air = walk.air
        val route = walk.route
        val whole = hypot(route[b * 2] - route[a * 2], route[b * 2 + 1] - route[a * 2 + 1]) * camera.zoom
        // A segment shorter than the eye is far: where both its ends are behind the eye, or a screen past
        // one edge, so is the ground between. A longer one may cross a valley in sight between two
        // ridges, and is laid on the ground before anything of it is given up.
        val short = whole < camera.distance
        if (short && behind(a, b)) return 1
        // On the ground at the middle's scale too, for the [share] of it within the fog: seen end-on, a
        // long segment's ends can stand a few pixels apart with a valley between them across the screen.
        val ground = (whole * share).toFloat()
        val length = if (walk.shown[a] && walk.shown[b]) {
            if (short && offScreen(air[a * 2], air[a * 2 + 1], air[b * 2], air[b * 2 + 1])) return 1
            maxOf(hypot(air[b * 2] - air[a * 2], air[b * 2 + 1] - air[a * 2 + 1]), ground)
        } else {
            ground
        }
        return (length / ROUTE_DRAPE_PX).toInt().coerceIn(1, MAX_DRAPE_STEPS)
    }

    // Only for ends stood on the ground this frame: one past the fog's square was not.
    private fun behind(a: Int, b: Int) = walk.sides[a].toInt() == 0 && walk.sides[b].toInt() == 0 &&
        !walk.shown[a] && !walk.shown[b] && !inFront(a) && !inFront(b)

    /**
     * Whether any of the segment from fix [a] to fix [b] is within the fog, and the share of it that is,
     * from and to, into [span]: all of it with no fog or both ends in sight.
     */
    private fun inFog(a: Int, b: Int): Boolean {
        if (fog == Float.POSITIVE_INFINITY || (walk.shown[a] && walk.shown[b])) {
            span[0] = 0.0
            span[1] = 1.0
            return true
        }
        val route = walk.route
        return camera.withinFog(route[a * 2], route[a * 2 + 1], route[b * 2], route[b * 2 + 1], fog, span)
    }

    private fun inFront(index: Int) =
        camera.project(walk.route[index * 2], walk.route[index * 2 + 1], walk.heights[index], edge)

    /** Whether both ends lie a screen or more past the same edge: whatever the ground between does, unseen. */
    private fun offScreen(ax: Float, ay: Float, bx: Float, by: Float): Boolean {
        val margin = camera.size.maxDimension
        return (ax < -margin && bx < -margin) || (ay < -margin && by < -margin) ||
            (ax > camera.size.width + margin && bx > camera.size.width + margin) ||
            (ay > camera.size.height + margin && by > camera.size.height + margin)
    }

    private fun near(x: Float, y: Float) = abs(x - lastX) + abs(y - lastY) < MIN_STEP_PX

    private fun lineTo(path: Path, x: Float, y: Float) {
        path.lineTo(x, y)
        lastX = x
        lastY = y
    }
}

/**
 * Where the segment from map point [ax], [ay] at [ah] metres, in sight, toward [bx], [by] at [bh], out
 * of it — behind the eye, or past [fog] pixels from the middle — is last in sight: projected into
 * [out] as [TiltCamera.project] writes it, the segment halved [NEAR_CUT_STEPS] times. False where no
 * step past the first point is in sight.
 */
@Suppress("LongParameterList")
internal fun TiltCamera.lastInFront(
    ax: Double,
    ay: Double,
    ah: Float,
    bx: Double,
    by: Double,
    bh: Float,
    out: FloatArray,
    fog: Float = Float.POSITIVE_INFINITY,
): Boolean {
    fun at(share: Double): Boolean {
        val x = ax + (bx - ax) * share
        val y = ay + (by - ay) * share
        return project(x, y, ah + (bh - ah) * share.toFloat(), out) && within(x, y, fog)
    }
    var front = 0.0
    var behind = 1.0
    repeat(NEAR_CUT_STEPS) {
        val middle = (front + behind) / 2
        if (at(middle)) front = middle else behind = middle
    }
    return front > 0.0 && at(front)
}

/**
 * The stops and the environment spikes, a dot each, and the walk's two ends, as the flat map marks
 * them; an end behind the eye is not drawn on whatever fix is nearest it in sight.
 */
private fun DrawScope.marks(air: FloatArray, shown: BooleanArray, points: List<TrackPointEntity>, style: MapStyle) {
    var lastSpike = Offset.Infinite
    // Off the canvas, a mark is nothing drawn.
    val canvas = Rect(Offset.Zero, size).inflate(MAP_END_RADIUS.toPx())
    for (index in shown.indices) {
        val at = Offset(air[index * 2], air[index * 2 + 1])
        if (!shown[index] || !canvas.contains(at)) continue
        if (points.stopsAt(index)) drawStopMark(at, style)
        if (points[index].environmentSpike && apartPx(lastSpike, at)) {
            drawCircle(style.spike, radius = SPIKE_RADIUS.toPx(), center = at)
            lastSpike = at
        }
    }
    val last = shown.lastIndex
    if (last > 0 && shown[last]) drawEndMark(Offset(air[last * 2], air[last * 2 + 1]), style, start = false)
    if (shown[0]) drawEndMark(Offset(air[0], air[1]), style, start = true)
}

/** Whether two marks of a kind fall on different pixels: a stop held for a hundred fixes is one dot. */
private fun apartPx(from: Offset, to: Offset): Boolean = abs(to.x - from.x) >= 1f || abs(to.y - from.y) >= 1f

/**
 * The rivers and streams across the tilted ground, rows of dots as on the flat map, at the ground's
 * height, as far out as [ground] reaches: past its edge the ground fades into the paper, and a river
 * drawn on beyond it would run across the sky.
 */
internal fun DrawScope.drawRiversTilted(
    level: MapLevel,
    camera: TiltCamera,
    heights: TiltGround,
    pens: List<MapPen>,
    ground: GroundImage,
    solid: Boolean = false,
    relief: ReliefImage? = null,
) {
    val zoom = DEGREES_PER_TURN / camera.zoom
    // No farther than the view's own reach: a ground picture left from a view zoomed out covers a
    // continent, and every river on it would be cut and laid on the ground each frame.
    val view = (HALF_VIEW + TILT_REACH_WIDTHS) * camera.size.maxDimension
    val fog = (minOf(fogReach(ground.covers, relief, camera), view) * RIVER_FOG_SHARE).toFloat()
    val around = fog / camera.zoom
    val point = FloatArray(3)
    val span = DoubleArray(2)
    pens.forEach { pen ->
        if (zoom > pen.upTo || zoom <= pen.from) return@forEach
        val path = Path()
        level.layers.getOrNull(pen.layer)?.forEach { line ->
            val inReachX = line.maxX >= camera.centerX - around && line.minX <= camera.centerX + around
            val inReachY = line.maxY >= camera.centerY - around && line.minY <= camera.centerY + around
            if (inReachX && inReachY) path.addTilted(line, camera, heights, fog, point, span)
        }
        // On the solid map a river is one line, as thin as its dots would look from afar.
        val stroke = if (solid) {
            Stroke(pen.width.toPx() * SOLID_RIVER_SHARE, cap = StrokeCap.Round, join = StrokeJoin.Round)
        } else {
            Stroke(
                pen.width.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DOT_DASH_PX, pen.dots.toPx())),
            )
        }
        drawPath(path, pen.color, style = stroke)
    }
}

/**
 * [line] on the tilted ground, cut where it runs out past [fog] pixels from the middle or behind the
 * eye. Each segment is cut at the fog itself, not dropped with a vertex past it — a river's long
 * straight reach would vanish from the middle of the view — and laid on the ground every
 * [RIVER_STEP_PX] along it, or it would cut through the hills it runs between. [point] and [span] are
 * scratch.
 */
private fun Path.addTilted(
    line: MapLine,
    camera: TiltCamera,
    heights: TiltGround,
    fog: Float,
    point: FloatArray,
    span: DoubleArray,
) {
    var open = false
    val points = line.points
    for (index in 1 until points.size / 2) {
        val ax = points[index * 2 - 2].toDouble()
        val ay = points[index * 2 - 1].toDouble()
        val bx = points[index * 2].toDouble()
        val by = points[index * 2 + 1].toDouble()
        if (!camera.withinFog(ax, ay, bx, by, fog, span)) {
            open = false
            continue
        }
        val (from, to) = span
        val steps = ceil(hypot(bx - ax, by - ay) * camera.zoom * (to - from) / RIVER_STEP_PX).toInt().coerceAtLeast(1)
        // Carried on from the last segment, its first point is the one that segment ended on.
        for (step in (if (open && from == 0.0) 1 else 0)..steps) {
            val t = from + (to - from) * step / steps
            val x = ax + (bx - ax) * t
            val y = ay + (by - ay) * t
            when {
                !camera.project(x, y, heights.heightAt(x, y), point) -> open = false

                open -> lineTo(point[0], point[1])

                else -> {
                    moveTo(point[0], point[1])
                    open = true
                }
            }
        }
        if (to < 1.0) open = false
    }
}

/**
 * Which part of the segment from [ax], [ay] to [bx], [by] lies within [fog] pixels of the middle: its
 * share from and to, written into [span]; false where none does.
 */
internal fun TiltCamera.withinFog(
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
    fog: Float,
    span: DoubleArray,
): Boolean {
    val ux = (ax - centerX) * zoom
    val uy = (ay - centerY) * zoom
    val dx = (bx - ax) * zoom
    val dy = (by - ay) * zoom
    val a = dx * dx + dy * dy
    val b = ux * dx + uy * dy
    val c = ux * ux + uy * uy - fog.toDouble() * fog
    if (a <= 0.0) {
        span[0] = 0.0
        span[1] = 1.0
        return c < 0.0
    }
    val disc = b * b - a * c
    if (disc <= 0.0) return false
    val root = sqrt(disc)
    span[0] = ((-b - root) / a).coerceAtLeast(0.0)
    span[1] = ((-b + root) / a).coerceAtMost(1.0)
    return span[0] < span[1]
}

/**
 * Where the phone is, on the tilted map: a disc on the ground ringed in the ground's colour, and, once
 * the compass has read where the phone faces, an arrow out of it pointing that way — [facing], degrees
 * from true north.
 */
internal fun DrawScope.drawPositionTilted(
    fix: PhoneFix,
    origin: Double,
    camera: TiltCamera,
    heights: TiltGround,
    fill: Color,
    ring: Color,
    facing: Float?,
    fog: Float = Float.POSITIVE_INFINITY,
) {
    val x = mercatorX(unwrapLongitude(fix.lon, origin))
    val y = mercatorY(fix.lat)
    val height = heights.heightAt(x, y)
    val point = FloatArray(3)
    if (!camera.within(x, y, fog) || !camera.project(x, y, height, point)) return
    val center = Offset(point[0], point[1])
    val disc = HERE_DISC.toPx()
    val rim = HERE_RIM.toPx()
    val arrow = facing?.let { camera.screenBearing(x, y, height, it) }?.let { pointer(center, it, disc) }
    arrow?.let { drawPath(it, ring, style = Stroke(rim * 2, join = StrokeJoin.Round)) }
    drawCircle(ring, radius = disc + rim, center = center)
    arrow?.let { drawPath(it, fill) }
    drawCircle(fill, radius = disc, center = center)
}

/**
 * Which way on screen the ground runs from [x], [y] toward [bearing], degrees from true north: a unit
 * vector, or null where the ground there is behind the eye.
 */
internal fun TiltCamera.screenBearing(x: Double, y: Double, heightM: Float, bearing: Float): Offset? {
    val step = BEARING_PROBE_PX / zoom
    val turn = Math.toRadians(bearing.toDouble())
    val from = FloatArray(3)
    val to = FloatArray(3)
    val ahead = project(x + sin(turn) * step, y - cos(turn) * step, heightM, to)
    if (!project(x, y, heightM, from) || !ahead) return null
    val across = to[0] - from[0]
    val down = to[1] - from[1]
    val length = hypot(across, down)
    return if (length < MIN_BEARING_PX) null else Offset(across / length, down / length)
}

/** The arrow out of a disc of radius [disc] at [center], pointing along the unit vector [toward]. */
private fun pointer(center: Offset, toward: Offset, disc: Float): Path {
    val tip = center + toward * (disc * POINTER_REACH)
    val base = center + toward * (disc * POINTER_BASE)
    val side = Offset(-toward.y, toward.x) * (disc * POINTER_HALF_WIDTH)
    return Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + side.x, base.y + side.y)
        lineTo(base.x - side.x, base.y - side.y)
        close()
    }
}

/**
 * Each photograph where it was taken, on the tilted ground: a pale fan laid on it for the way the
 * camera faced, then the numbered disc, as on the flat map. The fan lies level at the photograph's own
 * height: bent over every hill it crosses, it would read as a scrap of the ground.
 */
internal fun DrawScope.drawPhotoMarksTilted(
    marks: List<PhotoMark>,
    labels: List<TextLayoutResult>,
    camera: TiltCamera,
    heights: TiltGround,
    fill: Color,
    ink: Color,
    fog: Float = Float.POSITIVE_INFINITY,
) {
    val point = FloatArray(3)
    // Past the fog the ground has faded to paper: a mark there would stand on nothing.
    val seen = marks.filter { camera.within(it.x, it.y, fog) }
    seen.forEach { mark ->
        mark.bearingDeg?.let { bearing ->
            viewFan(mark, bearing, heights.heightAt(mark.x, mark.y), camera)
                ?.let { drawPath(it, fill, alpha = PHOTO_VIEW_ALPHA) }
        }
    }
    seen.forEach { mark ->
        val label = labels.getOrNull(mark.number - 1) ?: return@forEach
        if (!camera.project(mark.x, mark.y, heights.heightAt(mark.x, mark.y), point)) return@forEach
        drawPhotoDisc(label, Offset(point[0], point[1]), fill, ink)
    }
}

/** What [mark]'s camera looked over, toward [bearing], as a fan on the level at [heightM]; null behind the eye. */
private fun DrawScope.viewFan(mark: PhotoMark, bearing: Float, heightM: Float, camera: TiltCamera): Path? {
    val point = FloatArray(3)
    if (!camera.project(mark.x, mark.y, heightM, point)) return null
    val reach = PHOTO_VIEW_LENGTH.toPx() / camera.zoom
    return Path().apply {
        moveTo(point[0], point[1])
        for (step in 0..FAN_STEPS) {
            val turn = Math.toRadians(bearing + PHOTO_VIEW_SPREAD * (step.toDouble() / FAN_STEPS - 0.5))
            if (!camera.project(mark.x + sin(turn) * reach, mark.y - cos(turn) * reach, heightM, point)) return null
            lineTo(point[0], point[1])
        }
        close()
    }
}

private const val FAN_STEPS = 6

/**
 * The walk's height above its first fix, in metres, fix by fix: the barometer's where the phone has
 * one, else the receiver's; a barometer's spikes and the receiver's wander taken out with a running
 * median and then a running mean, so a climb is a climb and not the needle of a gust of wind. A stop
 * does not climb: what the barometer drifts while the walker stands — the weather, a heated room — is
 * left out of every height after it. Raised with the climb by [routeBoost], that drift would stand a
 * stop up as a pillar. Nor does the weather: what the heights drifted between two passes of one spot
 * is taken out as well ([routeDrift]), or a loop would be drawn at two heights where it meets itself.
 */
internal fun routeLift(points: List<TrackPointEntity>, route: DoubleArray = projectRoute(points)): FloatArray {
    if (points.isEmpty()) return FloatArray(0)
    val raw = liftReadings(points)
    // Smoothed a part at a time: across a pause the walker may have gone anywhere, and the heights
    // either side are two places, not one climb. The median is of the readings there are: copies
    // held through a gap would let one bad reading before it outvote the good ones round it.
    val starts = points.indices.filter { it == 0 || points[it].segmentStart }
    val parts = starts.zip(starts.drop(1) + points.size) { from, to -> from until to }
    // Each reading's median over those within a time of it, as many as a walk asking for fixes as often
    // as it does would read there and no more: a stretch read seldom keeps its few, and a stretch read
    // often later in the part does not widen the window over the seldom one.
    val askedMs = routeFixIntervalMs(paused = false)
    val medians = parts.map { part ->
        val read = part.filter { raw[it] != null }
        val times = read.map { points[it].timestamp }
        medianWithin(read.map { raw[it] ?: 0.0 }, times, LIFT_MEDIAN / 2 * askedMs, LIFT_MEDIAN)
    }
    // A gap takes the height before it; a gap at a part's start, the part's own first height, the
    // median's — not the one before the pause, nor a first reading the median threw out.
    var held: Double = medians.firstNotNullOfOrNull { it.firstOrNull() } ?: return FloatArray(points.size)
    val smooth = parts.flatMapIndexed { at, part ->
        held = medians[at].firstOrNull() ?: held
        val next = medians[at].iterator()
        val filled = raw.subList(part.first, part.last + 1).map { value ->
            (
                if (value !=
                    null
                ) {
                    next.next()
                } else {
                    held
                }
                ).also { held = it }
        }
        meanWithin(filled, part.map { points[it].timestamp }, LIFT_MEAN / 2 * askedMs, LIFT_MEAN)
    }
    val lift = FloatArray(points.size)
    var drift = 0.0
    for (index in 1 until points.size) {
        // Stood still, a change is the weather's; across a pause the walker may have climbed anywhere.
        val stopped = joinsPrevious(points, index) && points[index].movementType == RouteMovement.STOPPED.name
        if (stopped) drift += smooth[index] - smooth[index - 1]
        lift[index] = (smooth[index] - smooth[0] - drift).toFloat()
    }
    val weather = routeDrift(points, route, lift)
    for (index in lift.indices) lift[index] -= weather[index].toFloat()
    return lift
}

/**
 * Each fix's height as [routeLift] reads it: the barometer's where the walk has one, and where the
 * barometer fell silent the receiver's climb since, laid on from where the barometer left off — a walk
 * whose barometer stopped halfway still climbs the second half. Without a barometer the receiver's.
 */
internal fun liftReadings(points: List<TrackPointEntity>): List<Double?> {
    if (points.none { it.liftReading(barometer = true) != null }) {
        return oneAMoment(points, receiverReadings(points))
    }
    val (barometers, receiver) = oneAMoment(points, barometerReadings(points), receiverReadings(points))
    val join = InstrumentJoin(points, barometers, receiver)
    return points.indices.map { index ->
        val barometer = barometers[index]
        val gps = receiver[index]
        when {
            barometer != null -> barometer.also { join.read(index, it, gps) }
            gps != null -> gps + join.overAt(index)
            else -> null
        }
    }
}

/**
 * The barometer over the receiver, fix by fix, as [liftReadings] lays the receiver's heights on the
 * barometer's datum. Where both read, the median of the last few pairs — as one fix's receiver can be
 * metres out, or hundreds, a pair or two is no measure, and fewer than [MIN_PAIRS] are not taken; nor,
 * when the barometer reads again, are pairs from long before, the barometer having drifted since.
 * Without them the receiver's opening is joined to the barometer where it starts, and each stretch
 * after to the barometer where it stopped ([joined]): the two are never taken to share a datum. While
 * the receiver alone reads, the last measure stands, across a pause too: it carries the receiver's own
 * climb, which a join at the two ends would erase — a ride up a mountain — for the metres an hour the
 * weather moves a barometer.
 */
private class InstrumentJoin(
    points: List<TrackPointEntity>,
    private val barometers: List<Double?>,
    private val receiver: List<Double?>,
) {
    private val times = LongArray(points.size) { points[it].timestamp }

    // Each fix's part of the walk between pauses: its first fix, and one past its last.
    private val starts = IntArray(points.size)
    private val ends = IntArray(points.size)

    // Each fix's first barometer reading from it on within its part, or -1: found once, not per question.
    private val nextBarometer = IntArray(points.size)

    init {
        for (index in points.indices) starts[index] = if (joinsPrevious(points, index)) starts[index - 1] else index
        for (index in points.indices.reversed()) {
            ends[index] =
                if (index + 1 < points.size && joinsPrevious(points, index + 1)) ends[index + 1] else index + 1
            nextBarometer[index] = when {
                barometers[index] != null -> index
                index + 1 < ends[index] -> nextBarometer[index + 1]
                else -> -1
            }
        }
    }

    // The last pairs, each with its time: (when, barometer over receiver).
    private val recent = ArrayDeque<Pair<Long, Double>>()
    private var lastBarometerAt = -1

    // How many barometer readings in a row came without the receiver's.
    private var aloneRun = 0

    // The last fix the receiver read, beside the barometer or alone, and whether the join stands on too
    // few of its readings; and whether the barometer has read since the receiver last read alone.
    private var lastReceiverAt = -1
    private var provisional = false
    private var barometerSince = false

    // Where a provisional opening was made, its barometer's first reading, or -1, and the first reading of
    // the receiver's stretch it was made on; and the joins of the parts before it, each on its own.
    private var openingAt = -1
    private var openingStretchAt = -1
    private val earlierParts = HashMap<Int, Double>()
    private var over: Double? = opening()

    private fun opening(): Double? {
        val start = barometers.indexOfFirst { it != null }
        if (start < 0) return null
        // The barometer's first stretch of five, not a spike of it alone before a gap; and the pairs of
        // its opening minutes, in its own part: later ones it has drifted from.
        val first = stretchStartFrom(barometers, start, ends[start])
        openingPairs(first)?.let { return it }
        // In the barometer's own part where the receiver read there; else across a pause, as a part after
        // the barometer is joined to where it stopped: the two datums are no step of the walk.
        val lastReceiver = stretchEndBefore(receiver, first, starts[first])
            ?: stretchEndBefore(receiver, first, 0) ?: return null
        provisional = stretchBack(receiver, lastReceiver) < MIN_PAIRS
        if (provisional) {
            openingAt = first
            openingStretchAt = stretchStartOf(lastReceiver)
        }
        return joined(first until ends[first], lastReceiver downTo starts[lastReceiver])
    }

    /**
     * The first of [readings] from fix [index] on, before fix [until], of the first stretch of them within
     * one part without a gap that holds [MIN_PAIRS]; where none does, of the longest, the first of equals
     * — four readings in a row outweigh a spike alone — and [index] itself where there is no reading.
     */
    private fun stretchStartFrom(readings: List<Double?>, index: Int, until: Int): Int {
        var begin = -1
        var previous = -1
        var count = 0
        var best = index
        var bestCount = 0
        for (at in index until until) {
            if (readings[at] == null) continue
            if (previous >= 0 && (starts[previous] != starts[at] || times[at] - times[previous] > READING_GAP_MS)) {
                begin = -1
                count = 0
            }
            if (begin < 0) begin = at
            previous = at
            if (++count >= MIN_PAIRS) return begin
            if (count > bestCount) {
                best = begin
                bestCount = count
            }
        }
        return best
    }

    /** How many of [readings], up to [MIN_PAIRS], run back from fix [end] within its part without a gap. */
    private fun stretchBack(readings: List<Double?>, end: Int): Int {
        var count = 0
        var last = times[end]
        for (at in end downTo starts[end]) {
            if (last - times[at] > READING_GAP_MS) return count
            if (readings[at] == null) continue
            last = times[at]
            if (++count >= MIN_PAIRS) return count
        }
        return count
    }

    /**
     * The last of [readings] before fix [index], down to fix [floor], of the latest stretch of them —
     * readings within one part of the walk without a gap among them — that holds [MIN_PAIRS]; where none
     * does, of the longest, the nearest of equals. A spike alone past a gap or a pause is no stretch to
     * join a walk on, and four readings in a row before it outweigh it.
     */
    private fun stretchEndBefore(readings: List<Double?>, index: Int, floor: Int): Int? {
        var best: Int? = null
        var bestCount = 0
        // The stretch being counted: its last reading, the reading met just before, and how many.
        var end = -1
        var previous = -1
        var count = 0
        for (at in index - 1 downTo floor) {
            if (readings[at] == null) continue
            if (previous >= 0 && (starts[previous] != starts[at] || times[previous] - times[at] > READING_GAP_MS)) {
                end = -1
                count = 0
            }
            if (end < 0) end = at
            previous = at
            if (++count >= MIN_PAIRS) return end
            if (count > bestCount) {
                best = end
                bestCount = count
            }
        }
        return best
    }

    /** Fix [index], which the barometer read at [barometer] and the receiver at [gps] or not at all. */
    fun read(index: Int, barometer: Double, gps: Double?) {
        // A run of the barometer alone is broken by a pause or a gap, as by the receiver reading.
        val last = lastBarometerAt
        if (last < 0 || starts[last] != starts[index] || times[index] - times[last] > READING_GAP_MS) aloneRun = 0
        lastBarometerAt = index
        if (gps != null) lastReceiverAt = index
        barometerSince = true
        // Pairs from long before, the barometer having drifted since, are dropped one by one, read
        // beside the receiver again or not.
        while (recent.isNotEmpty() && times[index] - recent.first().first > STALE_PAIR_MS) recent.removeFirst()
        if (gps != null) {
            recent.addLast(times[index] to barometer - gps)
            if (recent.size > LIFT_MEDIAN) recent.removeFirst()
        }
        // The median of the pairs still fresh, the barometer alone reading or not: a pair dropped as
        // stale takes its say with it. Without enough, a stretch the barometer reads alone has its datum
        // joined afresh where it stops, whatever join stood before; read beside the receiver, or alone
        // for fewer than [MIN_PAIRS] fixes, the join that stood holds until enough fresh pairs say
        // otherwise — one stray reading does not move it.
        aloneRun = if (gps == null) aloneRun + 1 else 0
        val fresh = momentMedian(recent)
        over = fresh ?: over.takeIf { gps != null || aloneRun < MIN_PAIRS }
        // A join the pairs made, or none at all, is no longer the one made on a reading or few.
        if (fresh != null || over == null) provisional = false
    }

    // A join made on a receiver stretch of a reading or few, cut short by a gap, a pause or the barometer
    // reading — alone, or beside the receiver too few times for a join of its own — holds only till the
    // receiver reads alone again past it: then it is made afresh on what follows.
    private fun dropProvisionalPast(previous: Int, index: Int) {
        val cut = previous >= 0 &&
            (starts[index] != starts[previous] || times[index] - times[previous] > READING_GAP_MS)
        if (provisional && (barometerSince || cut)) {
            over = null
            provisional = false
        }
        barometerSince = false
    }

    // Before the barometer has read in its part, a provisional opening — the walk's or a part's, made
    // on a receiver reading or few — is not carried back across a pause or a gap: an earlier part, or
    // the readings before the gap in the opening's own part, is joined on its own last stretch to where
    // the barometer opens.
    private fun earlierPartJoin(index: Int): Double? {
        val opened = openingAt
        // Until its barometer's own stretch reads: a paired spike of the barometer's before it lets nothing go.
        if (!provisional || opened < 0 || lastBarometerAt >= opened) return null
        val stretchAt = openingStretchAt
        val samePart = starts[index] == starts[stretchAt]
        // The opening's own stretch keeps the join made on it, across the pause it may lie behind; a part
        // between it and the barometer is joined on its own.
        if (samePart && index >= stretchAt) return over
        // Within the stretch's own part keyed by the stretch, apart from every part's first fix: none of
        // either is negative.
        return earlierParts.getOrPut(if (samePart) -1 - stretchAt else starts[index]) {
            val until = if (samePart) stretchAt else ends[index]
            val end = stretchEndBefore(receiver, until, starts[index]) ?: index
            joined(opened until ends[opened], end downTo starts[end]) ?: over ?: 0.0
        }
    }

    /** The first receiver reading of the stretch — readings without a gap among them — that ends at [end]. */
    private fun stretchStartOf(end: Int): Int {
        var begin = end
        for (at in end - 1 downTo starts[end]) {
            if (times[begin] - times[at] > READING_GAP_MS) break
            if (receiver[at] != null) begin = at
        }
        return begin
    }

    /** The barometer over the receiver at fix [index], which the receiver alone read. */
    fun overAt(index: Int): Double {
        aloneRun = 0
        val previous = lastReceiverAt
        lastReceiverAt = index
        // Each part before the opening's on its own, before the opening is let go of on the way to it.
        earlierPartJoin(index)?.let { return it }
        dropProvisionalPast(previous, index)
        // A part of the walk that begins on the receiver takes its datum from its own pairs where it has
        // enough; across a pause the barometer's last reading is another place.
        if (over == null && lastBarometerAt < starts[index]) over = pairsFrom(index) ?: partOpening(index)
        if (over == null && lastBarometerAt >= 0) over = joinAfterBarometer(index)
        // A provisional opening just made, on a stretch after this reading's gap.
        earlierPartJoin(index)?.let { return it }
        return over ?: 0.0
    }

    /**
     * The receiver from fix [index] on joined to the barometer where it last read, each side from its
     * own part of the walk: across a pause the other is another place. Where the barometer read there
     * only a reading or few — a spike, maybe — and has more readings in a row to come in this part,
     * joined where they open instead, as a part's opening is.
     */
    private fun joinAfterBarometer(index: Int): Double? {
        val barometerEnd = barometerStretchEnd()
        val behind = stretchBack(barometers, barometerEnd)
        val next = nextBarometer[index]
        val ahead = if (behind < MIN_PAIRS && next >= 0) {
            stretchFrom(barometers, stretchStartFrom(barometers, next, ends[index]))
        } else {
            0
        }
        if (ahead > behind) (pairsFrom(index) ?: partOpening(index))?.let { return it }
        provisional = stretchFrom(receiver, index) < MIN_PAIRS
        return joined(barometerEnd downTo starts[barometerEnd], index until ends[index])
    }

    // The barometer's last reading that [barometerStretchEnd] was found for, and what it found.
    private var stretchEndFor = -1
    private var stretchEnd = -1

    /**
     * The barometer's side of a join after it stopped: the end of its latest stretch of five readings in
     * its part, not a spike past a gap. Found once for each last reading, however many joins stand on it.
     */
    private fun barometerStretchEnd(): Int {
        if (stretchEndFor != lastBarometerAt) {
            stretchEndFor = lastBarometerAt
            stretchEnd = stretchEndBefore(barometers, lastBarometerAt + 1, starts[lastBarometerAt]) ?: lastBarometerAt
        }
        return stretchEnd
    }

    /** How many of [readings], up to [MIN_PAIRS], run on from fix [index] without a gap among them. */
    private fun stretchFrom(readings: List<Double?>, index: Int): Int {
        var count = 0
        var last = times[index]
        for (at in index until ends[index]) {
            // The fixes come in time order: one past the gap, read or not, has every later one past it.
            if (times[at] - last > READING_GAP_MS) return count
            if (readings[at] == null) continue
            last = times[at]
            if (++count >= MIN_PAIRS) return count
        }
        return count
    }

    /**
     * The receiver at fix [index] joined to the barometer where its next stretch in the part starts —
     * a part's opening, or one past a barometer reading or few; null where the part has none to come.
     */
    private fun partOpening(index: Int): Double? {
        val next = nextBarometer[index].takeIf { it >= 0 } ?: return null
        // Worked out once for each barometer reading to come: a provisional join remade at every gap asks again.
        val opening = partOpenings.getOrPut(next) {
            val first = stretchStartFrom(barometers, next, ends[index])
            val lastReceiver = stretchEndBefore(receiver, first, starts[index])
            if (lastReceiver == null) {
                PartOpening(null, first, -1)
            } else {
                val short = stretchBack(receiver, lastReceiver) < MIN_PAIRS
                PartOpening(
                    joined(first until ends[index], lastReceiver downTo starts[index]),
                    first,
                    if (short) stretchStartOf(lastReceiver) else -1,
                )
            }
        }
        provisional = opening.stretchAt >= 0
        if (provisional) {
            openingAt = opening.first
            openingStretchAt = opening.stretchAt
        }
        return opening.join
    }

    /**
     * A part's opening join; its barometer's first reading; and where the join stood on too few receiver
     * readings, the first of the stretch it stood on, else -1.
     */
    private class PartOpening(val join: Double?, val first: Int, val stretchAt: Int)

    // The opening on each barometer reading to come, once worked out.
    private val partOpenings = HashMap<Int, PartOpening>()

    /** The median of the first pairs in fix [index]'s part from it on, where there are [MIN_PAIRS]. */
    private fun pairsFrom(index: Int): Double? {
        // From the barometer's first minutes in the part, as at the walk's opening: later it has drifted.
        val next = nextBarometer[index].takeIf { it >= 0 } ?: return null
        return openingPairs(stretchStartFrom(barometers, next, ends[index]))
    }

    /** The median of the pairs within [STALE_PAIR_MS] from fix [first] on in its part, where there are [MIN_PAIRS]. */
    private fun openingPairs(first: Int): Double? {
        val pairs = (first until ends[first]).asSequence()
            .takeWhile { times[it] - times[first] <= STALE_PAIR_MS }
            .mapNotNull { at -> pairAt(at) }
            .take(LIFT_MEDIAN)
            .toList()
        return momentMedian(pairs)
    }

    /** The barometer over the receiver at fix [index], with its time; null where either did not read. */
    private fun pairAt(index: Int): Pair<Long, Double>? =
        barometers[index]?.let { b -> receiver[index]?.let { times[index] to b - it } }

    /**
     * The barometer over the receiver at a join between them, each side's height read off its robust
     * line ([heightAt]) from the readings met going through [barometerOrder] and [receiverOrder].
     * Where the two sides' nearest readings are within [JOIN_GAP_MS], both lines are read halfway
     * between them; farther apart — a pause, a long gap — each at its own end, as nothing says how the
     * walk climbed between. Null where either side has no reading.
     */
    private fun joined(barometerOrder: IntProgression, receiverOrder: IntProgression): Double? {
        val bAt = barometerOrder.firstOrNull { barometers[it] != null } ?: return null
        val rAt = receiverOrder.firstOrNull { receiver[it] != null } ?: return null
        val b = times[bAt]
        val r = times[rAt]
        // Close in time and in one part of the walk: a pause between, however short, is a gap.
        val close = abs(r - b) <= JOIN_GAP_MS && starts[bAt] == starts[rAt]
        // Halfway without the sum: a restored walk's times may lie anywhere a Long holds.
        val middle = b + (r - b) / 2
        return heightAt(barometers, times, barometerOrder, if (close) middle else b) -
            heightAt(receiver, times, receiverOrder, if (close) middle else r)
    }
}

/**
 * The median of [pairs] — each its time and the barometer over the receiver then — where there are at
 * least [MIN_PAIRS]; null where fewer. A moment is one pair: [oneAMoment] has kept one reading a moment.
 */
private fun momentMedian(pairs: Collection<Pair<Long, Double>>): Double? {
    if (pairs.size < MIN_PAIRS) return null
    val values = DoubleArray(pairs.size)
    pairs.forEachIndexed { at, pair -> values[at] = pair.second }
    values.sort()
    return values[values.size / 2]
}

/**
 * Where [values] stand at [atMs], from the first [LIFT_MEDIAN] readings met going through [order]: a
 * line through them by the median of their pairwise slopes, and the median of where each reading puts
 * [atMs] along it. One side of a join between the instruments: a walk climbing on through the join is
 * followed up its climb, and one reading far out does not shift every height after it. With fewer than
 * [MIN_PAIRS] readings the line is level: so few slopes cannot outvote one reading far out.
 */
private fun heightAt(values: List<Double?>, times: LongArray, order: IntProgression, atMs: Long): Double {
    val met = stretchMet(values, times, order)
    // Too few readings for the median slope to outvote one far out: the plain median of them instead.
    if (met.size < MIN_PAIRS) return met.map { it.second }.sorted()[met.size / 2]
    val slopes = ArrayList<Double>()
    for (i in met.indices) {
        for (j in i + 1 until met.size) {
            val ms = (times[met[j].first] - times[met[i].first]).toDouble()
            if (ms != 0.0) slopes += (met[j].second - met[i].second) / ms
        }
    }
    val slope = slopes.sorted().getOrNull(slopes.size / 2) ?: 0.0
    // Followed no farther past the readings than they themselves span: a line through five readings a
    // millisecond apart says nothing of where the walk was a second later.
    // In Doubles: a restored walk's times may lie where a Long would overflow past them.
    val earliest = met.minOf { times[it.first] }.toDouble()
    val latest = met.maxOf { times[it.first] }.toDouble()
    val at = atMs.toDouble().coerceIn(earliest - (latest - earliest), latest + (latest - earliest))
    val heights = met.map { (index, value) -> value + slope * (at - times[index]) }.sorted()
    val read = met.map { it.second }.sorted()
    // The readings' range less the one farthest out each way — there are five at least — so one spike
    // does not widen it.
    val low = read[1]
    val high = read[read.size - 2]
    val spread = high - low
    // A line pulled by a burst of readings a moment apart and carried on by one far off, out past the
    // readings by more than they themselves range, is no line: the plain median of them stands.
    val height = heights[heights.size / 2]
    return if (height in low - spread..high + spread) height else read[read.size / 2]
}

/**
 * The first [LIFT_MEDIAN] of [values] met going through [order], each with its fix, within one stretch of
 * them: past a gap in them the instrument's climb is another. The fixes come in time order, so one past
 * the gap, read or not, ends the stretch.
 */
private fun stretchMet(values: List<Double?>, times: LongArray, order: IntProgression): List<Pair<Int, Double>> {
    val met = ArrayList<Pair<Int, Double>>(LIFT_MEDIAN)
    for (index in order) {
        val past = met.isNotEmpty() && abs(times[index] - times[met.last().first]) > READING_GAP_MS
        if (past || met.size >= LIFT_MEDIAN) break
        values[index]?.let { met += index to it }
    }
    return met
}

/**
 * The heights the walk's own instrument read, fix by fix: the barometer's where it has one, else the
 * receiver's ([receiverReadings]); nothing filled in. What a revisit compares.
 */
internal fun sourceReadings(points: List<TrackPointEntity>): List<Double?> {
    // The barometer's where it read most of the walk; a reading or two of it is no walk's measure, and
    // would leave the receiver's revisits uncompared.
    // Counted in moments, as [oneAMoment] keeps them: copies of one reading are one.
    val (barometers, receiver) = oneAMoment(points, barometerReadings(points), receiverReadings(points))
    val barometer = barometers.count { it != null }
    val read = barometers.indices.count { barometers[it] != null || receiver[it] != null }
    val byBarometer = barometer > 0 && barometer >= BAROMETER_SOURCE_SHARE * read
    return if (byBarometer) barometers else receiver
}

/**
 * The barometer's heights. The recorder pins the barometer to the receiver's altitude once a walk, at
 * the first fix that has one: a fix stored before that holds the standard atmosphere's altitude, and
 * the step between the two would be a climb. Where a fix carries its pressure its height is worked
 * from that, pinned as the walk's last such fix was.
 */
private fun barometerReadings(points: List<TrackPointEntity>): List<Double?> {
    val pin = points.lastOrNull { it.liftReading(barometer = true) != null && it.pressureHpa.isPressure() }
        ?.let { fix ->
            fix.barometricAltitudeM?.let { stored -> fix.pressureHpa?.let { stored - standardAltitude(it) } }
        }
    return points.map { fix ->
        val reading = fix.liftReading(barometer = true)
        val pinned = pin?.let { offset ->
            fix.pressureHpa?.takeIf { it.isPressure() }?.let {
                standardAltitude(it) +
                    offset
            }
        }
        if (reading == null || pinned == null) reading else pinned.takeIf { abs(it) <= MAX_READING_M }
    }
}

/**
 * [readings], one to each moment: fixes stored at one time — a restored walk may hold dozens — are one
 * reading, their median, kept on the first of them that read; the rest read nothing. Copies of one bad
 * reading would otherwise outvote the readings round them in every median, pair and join. The fixes
 * come in time order, so a moment's fixes stand together.
 */
private fun oneAMoment(points: List<TrackPointEntity>, readings: List<Double?>): List<Double?> =
    oneAMoment(points, readings, List(readings.size) { null }).first

/**
 * The two instruments' readings, [first] and [second], one to each moment as [oneAMoment] has it, and
 * both kept on one fix of the moment — the first that read [first], else the first that read [second] —
 * so a pair read at one time stays a pair.
 */
private fun oneAMoment(
    points: List<TrackPointEntity>,
    first: List<Double?>,
    second: List<Double?>,
): Pair<List<Double?>, List<Double?>> {
    if ((1 until points.size).none { points[it].timestamp == points[it - 1].timestamp }) return first to second
    val one = first.toMutableList()
    val two = second.toMutableList()
    var from = 0
    while (from < points.size) {
        var to = from + 1
        // Within one part: a pause between two fixes of one time keeps each side's reading its own.
        while (to < points.size && points[to].timestamp == points[from].timestamp && joinsPrevious(points, to)) to++
        if (to - from > 1) {
            val moment = from until to
            val kept = moment.firstOrNull { first[it] != null } ?: moment.firstOrNull { second[it] != null }
            for (index in moment) {
                one[index] = null
                two[index] = null
            }
            if (kept != null) {
                one[kept] = medianOf(moment.mapNotNull { first[it] })
                two[kept] = medianOf(moment.mapNotNull { second[it] })
            }
        }
        from = to
    }
    return one to two
}

/** The median of [values], null for none. */
private fun medianOf(values: List<Double>): Double? = values.sorted().getOrNull(values.size / 2)

/** A pressure a barometer on Earth reads: its standard altitude within [MAX_READING_M]. */
internal fun Float?.isPressure(): Boolean =
    this != null && isFinite() && this > 0f && abs(standardAltitude(this)) <= MAX_READING_M

/** Whether [this] could be a height on Earth: finite, and within [MAX_READING_M] of the sea. */
internal fun Double.isHeight(): Boolean = isFinite() && abs(this) <= MAX_READING_M

/** The standard atmosphere's altitude at [hpa], as `SensorManager.getAltitude` works it out for the recorder. */
internal fun standardAltitude(hpa: Float): Double =
    STANDARD_ALTITUDE_M * (1 - (hpa / STANDARD_PRESSURE_HPA).toDouble().pow(1 / STANDARD_EXPONENT))

/**
 * The receiver's heights on one datum. Android 14 gives a height over the sea where it can and over
 * the ellipsoid where it cannot, up to a hundred metres apart: mixed, the two would be a climb, so
 * the walk keeps the datum most of its fixes have and the others are gaps.
 */
private fun receiverReadings(points: List<TrackPointEntity>): List<Double?> {
    // Counted in moments, not fixes: copies of one moment are one reading — within one part of the
    // walk, as [oneAMoment] has them: a pause between two fixes of one time keeps them two.
    var parts = 0
    val partOf = IntArray(points.size) { if (it > 0 && !joinsPrevious(points, it)) ++parts else parts }
    fun moments(overSea: Boolean) = points.indices
        .filter { points[it].liftReading(barometer = false) != null && points[it].altitudeMsl == overSea }
        .distinctBy { partOf[it] to points[it].timestamp }
        .size
    val sea = moments(true) >= moments(false)
    return points.map { fix -> fix.liftReading(barometer = false)?.takeIf { fix.altitudeMsl == sea } }
}

/**
 * The fix's height as [routeLift] reads it: the barometer's, or with [barometer] false the receiver's;
 * null where there is none, or none that is a height on Earth — a restored backup may hold anything.
 */
internal fun TrackPointEntity.liftReading(barometer: Boolean): Double? =
    (if (barometer) barometricAltitudeM?.toDouble() else altitudeM)?.takeIf { abs(it) <= MAX_READING_M }

/**
 * Each of [values], read at [times], replaced by the median of those within [halfMs] of it either side,
 * at most [most] of them round it; at the ends with what there is, three at least.
 */
private fun medianWithin(values: List<Double>, times: List<Long>, halfMs: Long, most: Int): List<Double> {
    val least = minOf(MIN_MEDIAN_SPAN, most, values.size)
    var low = 0
    var high = 0
    // One scratch window, sorted in place: the same order as a sorted list, without a boxed copy a fix.
    val read = values.toDoubleArray()
    val window = DoubleArray(maxOf(most + 1, MIN_MEDIAN_SPAN))
    return values.indices.map { index ->
        while (times[index] - times[low] > halfMs) low++
        high = maxOf(high, index + 1)
        while (high < values.size && times[high] - times[index] <= halfMs) high++
        var from = maxOf(low, index - most / 2)
        var until = minOf(high, index + most / 2 + 1)
        // Never fewer than three: of two values the median is the higher, and a last reading far out
        // would stand. Taken round the value itself, the ends with what there is: a window grown on one
        // side only would move a rise along the walk.
        if (until - from < least) {
            from = (index - least / 2).coerceIn(0, values.size - least)
            until = from + least
        }
        read.copyInto(window, 0, from, until)
        window.sort(0, until - from)
        window[(until - from) / 2]
    }
}

/**
 * Each of [values], at [times], replaced by the mean of those within [halfMs] of it, as many each side,
 * at most [most] in all: the ends with what there is.
 */
private fun meanWithin(values: List<Double>, times: List<Long>, halfMs: Long, most: Int): List<Double> {
    var low = 0
    var high = 0
    return values.indices.map { index ->
        while (times[index] - times[low] > halfMs) low++
        high = maxOf(high, index)
        while (high + 1 < values.size && times[high + 1] - times[index] <= halfMs) high++
        val reach = minOf(index - low, high - index, most / 2)
        values.subList(index - reach, index + reach + 1).average()
    }
}

/** Each value replaced by the median of the [window] values round it, the ends with what there is, three at least. */
internal fun runningMedian(values: List<Double>, window: Int): List<Double> {
    val half = window / 2
    val least = minOf(MIN_MEDIAN_SPAN, window, values.size)
    return values.indices.map { index ->
        var from = maxOf(0, index - half)
        var until = minOf(values.size, index + half + 1)
        // Never fewer than three at the ends: of two values the median is the higher, and a last reading
        // far out would stand.
        if (until - from < least) {
            if (from == 0) until = least else from = until - least
        }
        val around = values.subList(from, until).sorted()
        around[around.size / 2]
    }
}

/**
 * Keeps [MapTilt.facing] on where the phone faces, and turns the map with it, as a compass card turns,
 * while [turnsMap] says so — while the camera follows; zoomed or dragged by hand the map holds still
 * and only the arrow on the position turns. Read while the map is on screen and the app is in front:
 * the rotation sensor where there is one, else the one built from the compass and the accelerometer
 * alone, true north by [declinationDeg]. With neither the map stays turned by hand, and
 * [MapTilt.compass] says so.
 */
@Composable
internal fun FollowCompass(tilt: MapTilt, declinationDeg: Float, turnsMap: () -> Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val turns by rememberUpdatedState(turnsMap)
    DisposableEffect(context, lifecycle, tilt, declinationDeg) {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        tilt.compass = manager != null && sensor != null
        if (manager == null || sensor == null) return@DisposableEffect onDispose { }
        val listener = CompassListener(tilt, declinationDeg, { turns() }) { view.display?.rotation ?: 0 }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                Lifecycle.Event.ON_PAUSE -> manager.unregisterListener(listener)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            manager.unregisterListener(listener)
        }
    }
}

/**
 * Where the phone faces, from a rotation matrix: the top of the screen, laid level, and the back
 * camera's line of sight, laid level, added together. Flat on a palm the camera looks at the floor and
 * the screen's top points ahead; held up the screen's top points at the sky and the camera ahead; in
 * between both lean the same way. [screenTurns] is how many quarter turns the display is rotated from
 * the phone's own upright. Degrees clockwise from magnetic north, or null where neither points anywhere.
 */
internal fun facingDeg(rotation: FloatArray, screenTurns: Int): Float? {
    // The phone's own axes in the world — east, north, up — are the matrix's columns.
    val (topEast, topNorth) = when (screenTurns and QUARTER_MASK) {
        1 -> rotation[0] to rotation[3]
        2 -> -rotation[1] to -rotation[4]
        3 -> -rotation[0] to -rotation[3]
        else -> rotation[1] to rotation[4]
    }
    val east = topEast - rotation[2]
    val north = topNorth - rotation[5]
    if (hypot(east, north) < FACING_LEVEL) return null
    return normalisedBearing(Math.toDegrees(atan2(east.toDouble(), north.toDouble())))
}

/** The rotation sensor's readings as a heading, smoothed, written to the map only once it has moved. */
private class CompassListener(
    private val tilt: MapTilt,
    private val declinationDeg: Float,
    private val turnsMap: () -> Boolean,
    private val screenTurns: () -> Int,
) : SensorEventListener {
    private val rotation = FloatArray(ROTATION_MATRIX_SIZE)
    private var east = Float.NaN
    private var north = Float.NaN

    override fun onSensorChanged(event: SensorEvent) {
        // Copied out at once, since the framework hands the same event back with the next reading.
        val vector = event.values.copyOf(minOf(event.values.size, QUATERNION_SIZE))
        SensorManager.getRotationMatrixFromVector(rotation, vector)
        val facing = facingDeg(rotation, screenTurns()) ?: return
        val turn = trueBearing(facing, declinationDeg) * PI / HALF_TURN
        if (east.isNaN()) {
            east = sin(turn).toFloat()
            north = cos(turn).toFloat()
        } else {
            east += (sin(turn).toFloat() - east) * COMPASS_SMOOTHING
            north += (cos(turn).toFloat() - north) * COMPASS_SMOOTHING
        }
        val heading = normalisedBearing(Math.toDegrees(atan2(east.toDouble(), north.toDouble())))
        val faced = tilt.facing
        if (faced == null || bearingGap(heading, faced) >= COMPASS_STEP_DEG) tilt.facing = heading
        if (turnsMap() && bearingGap(heading, tilt.heading) >= COMPASS_STEP_DEG) tilt.heading = heading
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}

/** How many degrees apart two bearings are, the short way round. */
internal fun bearingGap(a: Float, b: Float): Float {
    val gap = abs(a - b) % FULL_TURN_DEGREES
    return if (gap > HALF_TURN_DEGREES) FULL_TURN_DEGREES - gap else gap
}

/** How far magnetic north lies east of true north at [lat], [lon] today; 0 with nowhere to ask about. */
internal fun mapDeclination(lat: Double?, lon: Double?): Float =
    if (lat == null || lon == null) 0f else declinationAt(lat, lon, null, System.currentTimeMillis())

/** Rivers stop where the ground starts to fade into the paper: this share of the ground's half-width out. */
private const val RIVER_FOG_SHARE = 0.85
private const val HALF_VIEW = 0.5f
private const val SOLID_RIVER_SHARE = 0.55f

/**
 * The line of sight's angle below the horizon, in degrees: by default steep enough to read the ground
 * and low enough for hills to stand, and two fingers drawn up or down move it between the bounds.
 */
internal const val DEFAULT_PITCH = 38f
internal const val MIN_PITCH = 20f
internal const val MAX_PITCH = 80f

// The steps the pitch a frame must look down at is looked for in, then halved toward: to a twentieth
// of a degree.
private const val PITCH_SCAN_DEG = 2.5f
private const val PITCH_HALVINGS = 6

/** The fewest values a running median is taken over at the ends of its list. */
private const val MIN_MEDIAN_SPAN = 3

/** Two instruments' readings this close in time are joined where they meet, their climbs followed to it. */
private const val JOIN_GAP_MS = 30_000L

/** A gap in one instrument's readings longer than this ends the stretch a join's line is drawn through. */
private const val READING_GAP_MS = 60_000L

/** The fewest pairs of the two instruments' readings their median is taken from; fewer, they are joined. */
private const val MIN_PAIRS = 5

/** The share of a walk's readings the barometer must have made for its revisits to be the walk's. */
private const val BAROMETER_SOURCE_SHARE = 0.5

/** Pairs older than this the barometer has drifted from: past them, the instruments are joined afresh. */
private const val STALE_PAIR_MS = 5 * 60_000L

/** The camera stands this many of the canvas's longer side from the middle: far enough to keep a walk on screen. */
private const val DISTANCE_SIDES = 2f

/** The middle of the view lands this far down the canvas. */
private const val MIDDLE_SHARE = 0.5f

/** How many steps a side [spanInSight] traces the view at: 169 pixels. */
private const val SIGHT_SAMPLES = 12

private const val FOG_WEST = 1
private const val FOG_EAST = 2
private const val FOG_NORTH = 4
private const val FOG_SOUTH = 8
private const val HALF_SIGHT = 0.5f

/** Nothing nearer the camera than this share of the middle's depth is drawn. */
private const val NEAREST_SHARE = 0.15f
private const val NEAR_CUT_STEPS = 12
private const val ROUTE_DRAPE_PX = 24f
private const val MIN_STEP_PX = 1.5f

// A chord of kilometres at the closest zoom, a piece every ROUTE_DRAPE_PX across a few screens.
private const val MAX_DRAPE_STEPS = 512

/** A ray this close to level is taken as missing the ground. */
private const val HORIZON_GRAZE = 0.01f

/** The tilted ground is read this many view widths out from the middle. */
internal const val TILT_REACH_WIDTHS = 4f

/** The view's relief is raised until it stands about this share of the view's width, within reason. */
private const val RELIEF_SHARE = 0.12
private const val MAX_EXAGGERATION = 8f

private const val HALF_TURN = 180.0
private const val HALF_TURN_DEGREES = 180f
private const val FULL_TURN_DEGREES = 360f
private const val DEGREES_PER_TURN = 360.0
private const val QUARTER_MASK = 3
private const val FACING_LEVEL = 0.2f
private const val COMPASS_SMOOTHING = 0.18f
private const val COMPASS_STEP_DEG = 0.5f
private const val ROTATION_MATRIX_SIZE = 9
private const val QUATERNION_SIZE = 4

/** How high the walk is drawn over its own fixes, in pixels: clear of the dots under it. */
private const val ROUTE_LIFT_PX = 6f
private val CASING_WIDTH = 6.dp

// A walk's climb stands ROUTE_RISE_SHARE of the walk's size while the view is up to ROUTE_RISE_FULL
// walks across, and is raised no more than the ground once the view is ROUTE_RISE_GONE walks across.
private const val ROUTE_RISE_SHARE = 0.2
private const val ROUTE_RISE_FULL = 2.0
private const val ROUTE_RISE_GONE = 6.0
private const val MIN_CLIMB_M = 10f
private val SPIKE_RADIUS = 2.5.dp
private const val DOT_DASH_PX = 0.01f

/** How far apart, in pixels at the middle, a river is laid on the ground along a segment. */
private const val RIVER_STEP_PX = 24.0

/** Past this far above or below the sea a reading is not a height: the Dead Sea to an airliner, and more. */
private const val MAX_READING_M = 12_000.0

/** How much of its height the eye keeps clear of the ground under it, at the least. */
private const val EYE_CLEAR_SHARE = 0.2f
private val HERE_DISC = 7.dp
private val HERE_RIM = 2.dp

/** The arrow's tip, and the middle of its base, in radii of the disc from its centre; half its base. */
private const val POINTER_REACH = 2.3f
private const val POINTER_BASE = 0.3f
private const val POINTER_HALF_WIDTH = 0.95f

/** How far along the ground, in pixels at the middle, the arrow's direction is taken over. */
private const val BEARING_PROBE_PX = 24.0
private const val MIN_BEARING_PX = 0.01f

/** The running median and the running mean a walk's heights are smoothed with, in fixes. */
private const val LIFT_MEDIAN = 31
private const val LIFT_MEAN = 15
private const val STANDARD_ALTITUDE_M = 44_330.0
private const val STANDARD_PRESSURE_HPA = 1_013.25f
private const val STANDARD_EXPONENT = 5.255

package com.pwnall.health

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The slow error in a walk's heights, fix by fix, in metres, 0 at the first fix: what [routeLift]
 * takes out before the walk is drawn. A barometer reads the weather as well as the climb, and a
 * receiver's altitude wanders; over an hour either can move several metres. Where the walk passes
 * the same spot twice, minutes apart, the ground there has not moved, so the difference between the
 * two heights is error. The error is taken as a line through a knot every [DRIFT_KNOT_MS], each knot
 * near the one before it ([DRIFT_STEP_M]), fitted to every such pair by least squares. A walk that
 * never comes back has no pair and keeps its heights as they were; a loop closes at one height. The
 * minutes are the walk's moving ones ([movingClock]): through a stop [routeLift] already holds the
 * height still, and the error is not let move there either.
 *
 * [route] is the fixes' map points, [lift] their heights; the two have one fix each.
 */
internal fun routeDrift(points: List<TrackPointEntity>, route: DoubleArray, lift: FloatArray): DoubleArray {
    val clock = movingClock(points)
    val knots = driftKnots(points, route, lift, clock)
    return DoubleArray(points.size) { index -> knots?.at(clock[index]) ?: 0.0 }
}

/**
 * Milliseconds from the walk's start to each fix, the time stood still at a stop left out. A pause in
 * the recording is not a stop, whatever the fix after it says: the weather went on moving through it.
 */
private fun movingClock(points: List<TrackPointEntity>): LongArray {
    val clock = LongArray(points.size)
    for (index in 1 until points.size) {
        val step = (points[index].timestamp - points[index - 1].timestamp).coerceAtLeast(0L)
        val stopped = joinsPrevious(points, index) && points[index].movementType == RouteMovement.STOPPED.name
        clock[index] = clock[index - 1] + if (stopped) 0L else step
    }
    return clock
}

/** The error at a knot every [knotMs] from the walk's start, the first 0, drawn straight between them. */
private class DriftKnots(private val knotMs: Long, private val values: DoubleArray) {
    fun at(ms: Long): Double {
        val at = ms.toDouble() / knotMs
        val below = floor(at).toInt().coerceIn(0, values.lastIndex)
        val above = (below + 1).coerceAtMost(values.lastIndex)
        val share = (at - below).coerceIn(0.0, 1.0)
        return values[below] * (1 - share) + values[above] * share
    }
}

/** [routeDrift]'s knots, or null where the walk never passes a spot twice. */
private fun driftKnots(
    points: List<TrackPointEntity>,
    route: DoubleArray,
    lift: FloatArray,
    clock: LongArray,
): DriftKnots? {
    val count = points.size
    if (count < 2 || route.size != count * 2 || lift.size != count) return null
    if (points.last().timestamp - points.first().timestamp < DRIFT_PAIR_GAP_MS) return null
    val metresPerUnit = routeMetresPerUnit(route)
    val stations = driftStations(points, route, metresPerUnit)
    if (revisits(stations, route, points, metresPerUnit) == 0) return null
    val duration = clock.last()
    val knotMs = maxOf(DRIFT_KNOT_MS, duration / MAX_DRIFT_KNOTS + 1)
    val fit = DriftFit((duration / knotMs + 1).toInt())
    // A knot to the next one: the error moves about DRIFT_STEP_M a minute, and the first is 0.
    val stepM = DRIFT_STEP_M * sqrt(knotMs.toDouble() / DRIFT_KNOT_MS)
    fit.chain(1 / (stepM * stepM))
    stations.pairs.forEach { (a, b, metres) ->
        val rise = lift[b] - lift[a].toDouble()
        // More than the weather moves in the time between is two heights, not one spot: a footbridge
        // passed under and then over, a stair, the legs of a hairpin a few metres apart.
        val minutes = (clock[b] - clock[a]).toDouble() / DRIFT_KNOT_MS
        if (abs(rise) > DRIFT_GATE_M + DRIFT_MAX_RATE_M * minutes) return@forEach
        val weight = 1 / square(DRIFT_PAIR_SIGMA_M + DRIFT_PAIR_SLOPE * metres)
        fit.addPair(clock[a], clock[b], knotMs, rise, weight)
    }
    return fit.solve()?.let { DriftKnots(knotMs, it) }
}

/**
 * Metres to a map unit at [route]'s middle latitude, by the median of its fixes: one thrown to the pole,
 * or the first fix misplaced, is no measure of the metres walked.
 */
internal fun routeMetresPerUnit(route: DoubleArray): Double =
    1 / mapUnitsFor(1.0, DoubleArray(route.size / 2) { route[it * 2 + 1] }.apply { sort() }[route.size / 4])

/**
 * The fixes a pair may be made of: one every [DRIFT_STATION_M] of the way, of those that read a height
 * — a gap holds the last height, which says nothing of the spot — and the pairs found among them.
 */
private class Stations(val fixes: IntArray) {
    val pairs = ArrayList<Triple<Int, Int, Double>>()
}

private fun driftStations(points: List<TrackPointEntity>, route: DoubleArray, metresPerUnit: Double): Stations {
    val readings = sourceReadings(points)
    val kept = ArrayList<Int>()
    var lastX = Double.NaN
    var lastY = Double.NaN
    for (index in points.indices.filter { readings[it] != null }) {
        val x = route[index * 2] * metresPerUnit
        val y = route[index * 2 + 1] * metresPerUnit
        if (!lastX.isNaN() && hypot(x - lastX, y - lastY) < DRIFT_STATION_M) continue
        kept += index
        lastX = x
        lastY = y
    }
    return Stations(kept.toIntArray())
}

/**
 * Finds, for each station, the stations within [DRIFT_PAIR_M] of it passed at least [DRIFT_PAIR_GAP_MS]
 * later — the nearest [DRIFT_PAIRS_PER_STATION] of them — into [Stations.pairs]; their count. Of each
 * cell round a station only the first [DRIFT_CANDIDATES_PER_CELL] passed late enough are weighed: an
 * hour of a receiver wandering on one spot would otherwise pair every fix with every other.
 */
private fun revisits(
    stations: Stations,
    route: DoubleArray,
    points: List<TrackPointEntity>,
    metresPerUnit: Double,
): Int {
    val grid = StationGrid(
        DoubleArray(stations.fixes.size) { route[stations.fixes[it] * 2] * metresPerUnit },
        DoubleArray(stations.fixes.size) { route[stations.fixes[it] * 2 + 1] * metresPerUnit },
        LongArray(stations.fixes.size) { points[stations.fixes[it]].timestamp },
    )
    for (a in stations.fixes.indices) {
        grid.laterNear(a)
            .sortedBy { it.second }
            .take(DRIFT_PAIRS_PER_STATION)
            .forEach { (b, metres) -> stations.pairs += Triple(stations.fixes[a], stations.fixes[b], metres) }
    }
    return stations.pairs.size
}

/** The stations at [xs], [ys] metres, passed at [times], in cells [DRIFT_PAIR_M] a side. */
private class StationGrid(private val xs: DoubleArray, private val ys: DoubleArray, private val times: LongArray) {
    // Each cell's stations in the order walked, so the ones late enough start at one place in it.
    private val cells = HashMap<Long, MutableList<Int>>().also { cells ->
        xs.indices.forEach { cells.getOrPut(cellOf(xs[it], ys[it])) { ArrayList() } += it }
    }

    /** The stations within [DRIFT_PAIR_M] of station [a] passed [DRIFT_PAIR_GAP_MS] or more after it, and how far. */
    fun laterNear(a: Int): List<Pair<Int, Double>> {
        val near = ArrayList<Pair<Int, Double>>()
        // The station's own cell and the eight round it.
        for (cell in 0 until NEIGHBOUR_CELLS) {
            val dx = cell % NEIGHBOUR_SIDE - 1
            val dy = cell / NEIGHBOUR_SIDE - 1
            val inCell = cells[cellOf(xs[a] + dx * DRIFT_PAIR_M, ys[a] + dy * DRIFT_PAIR_M)] ?: continue
            val first = firstAtOrAfter(inCell, times, times[a] + DRIFT_PAIR_GAP_MS)
            inCell.subList(first, minOf(inCell.size, first + DRIFT_CANDIDATES_PER_CELL)).forEach { b ->
                val metres = hypot(xs[a] - xs[b], ys[a] - ys[b])
                if (metres <= DRIFT_PAIR_M) near += b to metres
            }
        }
        return near
    }

    private fun cellOf(x: Double, y: Double): Long =
        (floor(x / DRIFT_PAIR_M).toLong() shl CELL_KEY_SHIFT) + floor(y / DRIFT_PAIR_M).toLong()
}

/** The first place in [stations], in the order walked, whose time in [times] is [time] or later. */
private fun firstAtOrAfter(stations: List<Int>, times: LongArray, time: Long): Int {
    var low = 0
    var high = stations.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (times[stations[middle]] < time) low = middle + 1 else high = middle
    }
    return low
}

/** Least squares over the knots 1..[knots], knot 0 held at nothing: the normal equations, solved whole. */
private class DriftFit(private val knots: Int) {
    private val normal = Array(knots) { DoubleArray(knots) }
    private val right = DoubleArray(knots)

    /** Each knot near the one before it, by [weight]: knot k less knot k − 1 ≈ 0, knot 0 being 0. */
    fun chain(weight: Double) {
        for (knot in 1..knots) {
            normal[knot - 1][knot - 1] += weight
            if (knot > 1) {
                normal[knot - 2][knot - 2] += weight
                normal[knot - 1][knot - 2] -= weight
                normal[knot - 2][knot - 1] -= weight
            }
        }
    }

    /** Height at [bMs] less height at [aMs], both from the start, is [rise] of error between them. */
    fun addPair(aMs: Long, bMs: Long, knotMs: Long, rise: Double, weight: Double) {
        val terms = HashMap<Int, Double>()
        fun spread(ms: Long, sign: Double) {
            val at = ms.toDouble() / knotMs
            val below = floor(at).toInt().coerceIn(0, knots)
            val above = (below + 1).coerceAtMost(knots)
            val share = at - below
            terms.merge(below, sign * (1 - share), Double::plus)
            terms.merge(above, sign * share, Double::plus)
        }
        spread(bMs, 1.0)
        spread(aMs, -1.0)
        val used = terms.filter { it.key > 0 }
        used.forEach { (i, wi) ->
            right[i - 1] += weight * wi * rise
            used.forEach { (j, wj) -> normal[i - 1][j - 1] += weight * wi * wj }
        }
    }

    /** Knot 0 to knot [knots], or null when the system cannot be solved. */
    fun solve(): DoubleArray? {
        val solution = choleskySolve(normal, right) ?: return null
        return DoubleArray(knots + 1) { if (it == 0) 0.0 else solution[it - 1] }
    }
}

/** Solves [matrix] × x = [right] for a symmetric positive-definite [matrix]; null when it is not. */
internal fun choleskySolve(matrix: Array<DoubleArray>, right: DoubleArray): DoubleArray? {
    val lower = choleskyFactor(matrix) ?: return null
    val size = right.size
    val forward = DoubleArray(size)
    for (i in 0 until size) {
        var sum = right[i]
        for (k in 0 until i) sum -= lower[i][k] * forward[k]
        forward[i] = sum / lower[i][i]
    }
    val solution = DoubleArray(size)
    for (i in size - 1 downTo 0) {
        var sum = forward[i]
        for (k in i + 1 until size) sum -= lower[k][i] * solution[k]
        solution[i] = sum / lower[i][i]
    }
    return solution
}

/** The lower triangle L with L Lᵀ = [matrix], or null where [matrix] is not positive definite. */
private fun choleskyFactor(matrix: Array<DoubleArray>): Array<DoubleArray>? {
    val size = matrix.size
    val lower = Array(size) { DoubleArray(size) }
    for (i in 0 until size) {
        for (j in 0..i) {
            var sum = matrix[i][j]
            for (k in 0 until j) sum -= lower[i][k] * lower[j][k]
            val diagonal = i == j
            if (diagonal && sum <= 0.0) return null
            lower[i][j] = if (diagonal) sqrt(sum) else sum / lower[j][j]
        }
    }
    return lower
}

/**
 * A walk's own climb laid into the ground round it, for the tilted map. The relief knows the ground
 * a cell of 1.8 km at a time; the barometer knows every few metres of a walk. Here is what the walk
 * climbed that the relief did not show: metres to add to the relief, on a square grid [texel] map
 * units a side with its corner at [left], [top], texel centres half a texel in. Outside it there is
 * nothing to add, and its outermost texels are 0, as a texture clamped to its edge reads beyond it.
 */
internal class RouteDetail(
    val left: Double,
    val top: Double,
    val texel: Double,
    val columns: Int,
    val rows: Int,
    val metres: FloatArray,
    /** The size of the walk laid, in map units: its fixes that weigh, a fix thrown far off not among them. */
    val extent: Double = 0.0,
) {
    val low: Float = minOf(metres.minOrNull() ?: 0f, 0f)
    val high: Float = maxOf(metres.maxOrNull() ?: 0f, 0f)

    /** The map it covers, in map units: past it nothing is added. */
    val box: Rect
        get() = Rect(left.toFloat(), top.toFloat(), (left + columns * texel).toFloat(), (top + rows * texel).toFloat())

    /** How far [low] is from the highest texel, never quite nothing: the range [packHeight] spreads over. */
    val span: Float = (high - low).coerceAtLeast(MIN_PACKED_SPAN)

    /** The metres added at map point [x], [y], blended between the four texels round it as the GPU blends them. */
    fun at(x: Double, y: Double): Float {
        val u = (x - left) / texel - HALF_TEXEL
        val v = (y - top) / texel - HALF_TEXEL
        return if (outside(u, v, columns, rows)) 0f else bilinear(metres, columns, rows, u, v)
    }

    /** Its texels as heights for the GPU, [packHeight] each: see [ReliefImage.heights]. */
    fun bitmap(): Bitmap {
        val bitmap = createBitmap(columns, rows)
        bitmap.setPixels(IntArray(metres.size) { packHeight(metres[it], low, span) }, 0, columns, 0, 0, columns, rows)
        return bitmap
    }
}

/** A [RouteDetail] made ready off the main thread: its texture, and the metres it adds under each fix of [route]. */
internal class WalkLayer(val detail: RouteDetail, route: DoubleArray) {
    val bitmap: Bitmap = detail.bitmap()
    val along = FloatArray(route.size / 2) { detail.at(route[it * 2], route[it * 2 + 1]) }
}

/**
 * A walk laid into the ground, for the tilted map: what the relief got wrong under it, [offset], and
 * the walk's own climb, [climb], both spread round it alike on one grid. The ground the walk is drawn on
 * is the relief + [offset] + ([TiltGround.gain] − 1) × [climb]: on the path that is the walk's climb,
 * raised [TiltGround.gain] times, and the relief's own rise there is not raised with it — raised
 * as the offset, a walk the relief shows climbing more than it did would be drawn going downhill.
 */
internal class WalkGround(
    val trackId: Long,
    val offset: WalkLayer,
    val climb: WalkLayer,
    private val lastFixAt: Long,
    /** Whether [offset] was measured against a relief, or against flat ground for want of one. */
    val onRelief: Boolean,
    /**
     * The walk's climb and its size, in map units, as these layers were laid: what the ground is raised
     * and framed for while they stand, not a newer fix's, whose layers are still to come.
     */
    val climbM: Float,
    val extent: Double,
) {
    /** Whether these layers were laid for the first fixes of [points], as a walk still recording grows past them. */
    fun laysFirstOf(points: List<TrackPointEntity>): Boolean {
        val laid = offset.along.size
        return laid in 1..points.size && points[laid - 1].timestamp == lastFixAt && points[0].trackId == trackId
    }
}

/**
 * The climb [walk] made, laid into [relief] — flat ground where there is no relief to read — ready to
 * draw; null where the walk has no heights to lay down. Blocking: the relief under the walk is read here.
 */
internal fun walkGround(walk: DrawnRoute, relief: WorldRelief?): WalkGround? {
    val route = walk.route
    if (routeBounds(route) == null) return null
    val count = route.size / 2
    // Laid at the barometer's fine scale only where the barometer read nearly all of it: a stretch the
    // receiver carried would be laid as humps of its noise.
    val readings = liftReadings(walk.points)
    val read = readings.count { it != null }
    val byBarometer = walk.points.indices.count {
        readings[it] != null &&
            walk.points[it].liftReading(barometer = true) != null
    }
    val barometric = read > 0 && byBarometer >= BAROMETRIC_SHARE * read
    // The climb alone first: too little walk to lay is told before a relief tile is read.
    val climb = routeDetail(walk.points, route, walk.lift, FloatArray(count), barometric, readings) ?: return null
    val floors = relief?.floorsUnder(route) ?: FloatArray(count)
    val offset = routeDetail(walk.points, route, walk.lift, floors, barometric, readings) ?: return null
    val points = walk.points
    val climbLayer = WalkLayer(climb, route)
    // The climb as laid, from the readings that weigh: one reading alone after a pause weighs nothing,
    // and is no climb to raise the ground or widen the frame for.
    val laid = climbLayer.along
    return WalkGround(
        points.first().trackId,
        WalkLayer(offset, route),
        climbLayer,
        points.last().timestamp,
        relief != null,
        (laid.maxOrNull() ?: 0f) - (laid.minOrNull() ?: 0f),
        climb.extent,
    )
}

/**
 * The climb [lift] — metres above the walk's first fix, fix by fix along [route] — that the relief's
 * [floors] under the same fixes do not show, laid round the walk as a [RouteDetail]; null with too
 * little walk to tell. [points] say where the walk paused and which fixes had a height at all — the
 * rest weigh nothing, as their [readings] tell — and [barometric] whether the heights are a barometer's,
 * good to a metre over a few dozen, or a receiver's, good to several over hundreds.
 *
 * The walk's heights and the relief's are not on one datum — a barometer is set by the weather — so
 * the difference is taken about its median along the way. What is left is laid down coarse to fine
 * ([detailLevels]): each level takes what the coarser ones left, as the median of the way within twice
 * its own scale on either side of each fix ([alongMedian]), and spreads it over the ground round the
 * walk as far as that scale reaches, and no further. The median is what tells a hillside from a hump:
 * a rise the length of the walk is the median of every stretch of it and goes on for a kilometre
 * either side; a hump of eighty metres is never the median of a stretch four times its length, so no
 * coarse level carries it, and it stays within a hundred metres or so of the path. Far from the walk
 * nothing is added, and the relief is what it was.
 */
internal fun routeDetail(
    points: List<TrackPointEntity>,
    route: DoubleArray,
    lift: FloatArray,
    floors: FloatArray,
    barometric: Boolean,
    readings: List<Double?> = liftReadings(points),
): RouteDetail? {
    val count = route.size / 2
    if (count < 2 || listOf(points.size, lift.size, floors.size).any { it != count }) return null
    val metresPerUnit = routeMetresPerUnit(route)
    val finest = if (barometric) FINEST_BAROMETER_M else FINEST_RECEIVER_M
    val read = readWay(points, route, readings, metresPerUnit, finest)
    val along = read.weights
    if (along.sum() < MIN_WALK_SIGMAS * finest) return null
    // The grid over the fixes that weigh: one thrown kilometres off weighs nothing, and a grid widened
    // for it would lay every scale of the walk coarser.
    val weighed = (0 until count).filter { along[it] > 0.0 }.flatMap { listOf(route[it * 2], route[it * 2 + 1]) }
        .toDoubleArray()
    val bounds = routeBounds(weighed) ?: return null
    // From the Double points: rounded to the Float box, one walk moved a metre would get other scales.
    val weighedExtent = routeExtent(weighed)
    val extent = weighedExtent * metresPerUnit
    val levels = detailLevels(extent, finest)
    val residual = DoubleArray(count) { lift[it].toDouble() - floors[it] }
    val middle = weightedMedian(residual, along)
    for (index in residual.indices) residual[index] -= middle
    val margin = DETAIL_REACH_SIGMAS * levels.first()
    // The way itself, each reading's step summed, not its share of the steps either side of it.
    val way = read.at
    // The median runs along each part between pauses on its own: across a pause the two ends may be
    // a valley apart, and one part's heights are no measure of the other's ground.
    val starts = (0 until count).filter { !joinsPrevious(points, it) }
    val parts = starts.zip(starts.drop(1) + count) { from, to -> from until to }
    val grids = levels.map { sigma ->
        // The finest level takes whatever is left, hump and all.
        val finestLevel = sigma == levels.last()
        val taken = if (finestLevel) {
            residual.copyOf()
        } else {
            partMedians(residual, way, along, parts, MEDIAN_REACH_SIGMAS * sigma)
        }
        DetailLevel.fit(route, taken, along, bounds, sigma, metresPerUnit).also { level ->
            for (index in 0 until count) residual[index] -= level.at(route[index * 2], route[index * 2 + 1])
        }
    }
    return summed(grids, bounds, margin / metresPerUnit, levels.last() / 2 / metresPerUnit, weighedExtent)
}

/**
 * [grids] added up on one grid [texel] map units a side, [margin] map units round [bounds], its rim left
 * 0; the walk laid [extent] map units across.
 */
private fun summed(grids: List<DetailLevel>, bounds: Rect, margin: Double, texel: Double, extent: Double): RouteDetail {
    val left = bounds.left - margin
    val top = bounds.top - margin
    val columns = ceil((bounds.width + 2 * margin) / texel).toInt() + 1
    val rows = ceil((bounds.height + 2 * margin) / texel).toInt() + 1
    val metres = FloatArray(columns * rows)
    for (row in 1 until rows - 1) {
        val y = top + (row + HALF_TEXEL) * texel
        for (column in 1 until columns - 1) {
            val x = left + (column + HALF_TEXEL) * texel
            metres[row * columns + column] = grids.sumOf { it.at(x, y) }.toFloat()
        }
    }
    return RouteDetail(left, top, texel, columns, rows, metres, extent)
}

/**
 * The scales the walk's climb is laid down at, in metres, coarsest first, each half the one before:
 * from half the walk's [extent], at most [COARSEST_DETAIL_M], to [finest] — or coarser, so no grid
 * goes past about [MAX_DETAIL_TEXELS] on a side however long the walk.
 */
internal fun detailLevels(extent: Double, finest: Double): List<Double> {
    val wanted = (extent / 2).coerceIn(finest, COARSEST_DETAIL_M)
    val sharpest = maxOf(finest, 2 * (extent + 2 * DETAIL_REACH_SIGMAS * wanted) / MAX_DETAIL_TEXELS)
    // A walk across a country gets one coarse scale rather than grids past the bound.
    val levels = mutableListOf(maxOf(wanted, sharpest))
    while (levels.last() / 2 >= sharpest) levels += levels.last() / 2
    return levels
}

/**
 * The way walked to each fix from the one before, in metres: nothing across a pause, and never more
 * than [cap], so a fix after a gap does not stand for the whole gap. A step longer than [GAP_CAPS]
 * caps, and as many of the steps round it, is not walked way at all but a gap — the signal lost, or a
 * fix thrown far off — and counts nothing: a lone fix a kilometre off, both its steps such gaps, says
 * nothing of the ground there. A car's steady fifty-metre strides are its way. A fix the walker stood
 * still at adds nothing. Each fix stands for half the step before it and half the one after.
 */
internal fun alongSteps(
    points: List<TrackPointEntity>,
    route: DoubleArray,
    metresPerUnit: Double,
    cap: Double,
): DoubleArray {
    val count = route.size / 2
    val joined = BooleanArray(count) { joinsPrevious(points, it) }
    val lengths = DoubleArray(count) { index ->
        if (!joined[index]) {
            0.0
        } else {
            hypot(route[index * 2] - route[index * 2 - 2], route[index * 2 + 1] - route[index * 2 - 1]) * metresPerUnit
        }
    }
    val thrown = thrownFixes(route, joined, lengths, metresPerUnit, GAP_CAPS * cap)
    val step = DoubleArray(count) { index ->
        when {
            // Stood still, the receiver's wander is no ground walked.
            points[index].movementType == RouteMovement.STOPPED.name -> 0.0

            // Each leg of a fix thrown far off and back: in a short part the two would vouch for each other.
            thrown[index] || (index > 0 && thrown[index - 1]) -> 0.0

            lengths[index] > GAP_CAPS * maxOf(cap, usualStep(lengths, joined, thrown, index)) -> 0.0

            else -> lengths[index].coerceAtMost(cap)
        }
    }
    return step
}

/**
 * Whether each fix was thrown off and back: a run of up to [MAX_THROWN_RUN] fixes, close together, whose
 * legs out and back, within their part, are longer than [GAP_CAPS] times the stride round them and than
 * [least] metres, and whose fixes either side lie nearer each other than half the shorter leg. A fix the
 * signal threw a kilometre off — once, or twice on one spot — comes straight back; a car turning back at
 * its own stride is no throw.
 */
private fun thrownFixes(
    route: DoubleArray,
    joined: BooleanArray,
    lengths: DoubleArray,
    metresPerUnit: Double,
    least: Double,
): BooleanArray {
    // Every run gone out and straight back, first: two throws in a row would vouch for each other's
    // stride. A car's turn keeps the strides round it that are not such legs.
    val runs = (1 until lengths.size).mapNotNull { first ->
        thrownRunEnd(route, joined, lengths, metresPerUnit, least, first)?.let { first..it }
    }
    val outAndBack = BooleanArray(lengths.size)
    runs.forEach { run -> run.forEach { outAndBack[it] = true } }
    val thrown = BooleanArray(lengths.size)
    for (run in runs) {
        val legs = minOf(lengths[run.first], lengths[run.last + 1])
        val stride = strideAround(lengths, joined, run.first, run.last + 1) { outAndBack[it] || outAndBack[it - 1] }
        if (legs > GAP_CAPS * stride) run.forEach { thrown[it] = true }
    }
    return thrown
}

/**
 * The last fix of a run from fix [first] that went more than [least] metres out and came straight back
 * within [MAX_THROWN_RUN] fixes, its own steps short; null where it did not.
 */
private fun thrownRunEnd(
    route: DoubleArray,
    joined: BooleanArray,
    lengths: DoubleArray,
    metresPerUnit: Double,
    least: Double,
    first: Int,
): Int? {
    if (!joined[first] || lengths[first] <= least) return null
    for (last in first until minOf(first + MAX_THROWN_RUN, lengths.size - 1)) {
        val within = last == first || lengths[last] <= least
        if (!joined[last + 1] || !within) return null
        val back = lengths[last + 1]
        if (back > least) {
            val across = hypot(
                route[last * 2 + 2] - route[first * 2 - 2],
                route[last * 2 + 3] - route[first * 2 - 1],
            ) * metresPerUnit
            return last.takeIf { across < minOf(lengths[first], back) / 2 }
        }
    }
    return null
}

/** How much of the way each fix stands for, from its [steps]: half the step before it and half the one after. */
private fun weightsOf(steps: DoubleArray): DoubleArray =
    DoubleArray(steps.size) { (steps[it] + (if (it + 1 < steps.size) steps[it + 1] else 0.0)) / 2 }

/** The way along the walk the fixes that read a height stand at, and how much of it each stands for. */
private class ReadWay(val at: DoubleArray, val weights: DoubleArray)

/**
 * [alongSteps] over the fixes that read a height, the ones between that read none passed over: a
 * height read every fifth fix stands for the way of all five, and a pause among the five is still a
 * pause. A fix without a height weighs nothing, and stands where the reading before it did.
 */
private fun readWay(
    points: List<TrackPointEntity>,
    route: DoubleArray,
    readings: List<Double?>,
    metresPerUnit: Double,
    cap: Double,
): ReadWay {
    val read = points.indices.filter { readings[it] != null }
    val readPoints = read.mapIndexed { at, index ->
        points[index].copy(segmentStart = at > 0 && (read[at - 1] + 1..index).any { !joinsPrevious(points, it) })
    }
    val readRoute = DoubleArray(read.size * 2) { route[read[it / 2] * 2 + it % 2] }
    val steps = alongSteps(readPoints, readRoute, metresPerUnit, cap)
    val weights = weightsOf(steps)
    val out = DoubleArray(points.size)
    val way = DoubleArray(points.size)
    var next = 0
    for (index in points.indices) {
        way[index] = if (index > 0) way[index - 1] else 0.0
        if (next < read.size && read[next] == index) {
            way[index] += steps[next]
            out[index] = weights[next]
            next++
        }
    }
    return ReadWay(way, out)
}

/**
 * [alongMedian] of [values] over each of [parts] on its own, of the fixes that weigh anything: one
 * with no height read, or a gap's, would be sampled as if it were a measurement. The rest weigh
 * nothing in the fit and are left at 0.
 */
private fun partMedians(
    values: DoubleArray,
    way: DoubleArray,
    along: DoubleArray,
    parts: List<IntRange>,
    reach: Double,
): DoubleArray = DoubleArray(values.size).also { out ->
    parts.forEach { part ->
        val kept = part.filter { along[it] > 0.0 }.toIntArray()
        val medians =
            alongMedian(DoubleArray(kept.size) { values[kept[it]] }, DoubleArray(kept.size) { way[kept[it]] }, reach)
        kept.forEachIndexed { at, index -> out[index] = medians[at] }
    }
}

/**
 * The median of the [STEP_NEIGHBOURS] steps either side of step [index], itself left out, within its
 * part of the walk ([joined]): the walk's stride there. Across a pause is another stride — a ride
 * before a walk — and the pause's own step none; nor is either leg of a fix [thrown] off and back.
 */
private fun usualStep(lengths: DoubleArray, joined: BooleanArray, thrown: BooleanArray, index: Int): Double =
    strideAround(lengths, joined, index, index) { thrown[it] || thrown[it - 1] }

/**
 * The median of the [STEP_NEIGHBOURS] steps before step [first] and after step [last], within their
 * part of the walk ([joined]), those [leftOut] left out too; 0 with none.
 */
private fun strideAround(
    lengths: DoubleArray,
    joined: BooleanArray,
    first: Int,
    last: Int,
    leftOut: (Int) -> Boolean = { false },
): Double {
    val around = ArrayList<Double>(2 * STEP_NEIGHBOURS)
    fun stride(at: Int) {
        if (!leftOut(at)) around += lengths[at]
    }
    var back = first - 1
    while (back >= first - STEP_NEIGHBOURS && back >= 1 && joined[back]) stride(back--)
    var on = last + 1
    while (on <= last + STEP_NEIGHBOURS && on < lengths.size && joined[on]) stride(on++)
    around.sort()
    return around.getOrNull(around.size / 2) ?: 0.0
}

/**
 * Each of [values] replaced by the median of the way within [reach] of it along the [way] — metres
 * walked to each, never falling. The median of the way, not of the fixes: the window is read at
 * [MEDIAN_SAMPLES] points spread evenly along it, so an hour stood on a summit, all of it at one point
 * of the way, is one reading and does not turn a hump into a hillside. Worked out exactly at no more
 * than [MEDIAN_STATIONS] fixes and drawn straight between them, so a day's walk costs what an hour's does.
 */
internal fun alongMedian(values: DoubleArray, way: DoubleArray, reach: Double): DoubleArray {
    val count = values.size
    if (count == 0) return values
    val stations = (0 until count step maxOf(1, count / MEDIAN_STATIONS)).toMutableList()
    if (stations.last() != count - 1) stations += count - 1
    val medians = DoubleArray(stations.size)
    val window = DoubleArray(MEDIAN_SAMPLES)
    var from = 0
    stations.forEachIndexed { at, station ->
        val low = maxOf(way[station] - reach, way[0])
        val high = minOf(way[station] + reach, way[count - 1])
        // The first reading nearest some point of the window: one just before it may own the way up to
        // halfway to the next, so the sampling below starts from it and not from the first inside.
        while (from + 1 < count && (way[from] + way[from + 1]) / 2 < low) from++
        var index = from
        for (sample in 0 until MEDIAN_SAMPLES) {
            val target = low + (high - low) * (sample + HALF_TEXEL) / MEDIAN_SAMPLES
            // The reading nearest the target along the way, each standing for the way halfway to its
            // neighbours, not the first past it: that would give every interval to its later end.
            while (index + 1 < count && (way[index] + way[index + 1]) / 2 < target) index++
            window[sample] = values[index]
        }
        window.sort()
        medians[at] = window[MEDIAN_SAMPLES / 2]
    }
    val out = DoubleArray(count)
    var at = 0
    for (index in 0 until count) {
        while (at + 1 < stations.size && stations[at + 1] <= index) at++
        val next = (at + 1).coerceAtMost(stations.lastIndex)
        val span = way[stations[next]] - way[stations[at]]
        val share = if (span > 0.0) ((way[index] - way[stations[at]]) / span).coerceIn(0.0, 1.0) else 0.0
        out[index] = medians[at] + (medians[next] - medians[at]) * share
    }
    return out
}

/** The value half the [weights] lie below: the median of the way, not of the fixes. */
internal fun weightedMedian(values: DoubleArray, weights: DoubleArray): Double {
    val order = values.indices.sortedBy { values[it] }
    val half = weights.sum() / 2
    var seen = 0.0
    for (index in order) {
        seen += weights[index]
        if (seen >= half) return values[index]
    }
    return order.lastOrNull()?.let { values[it] } ?: 0.0
}

/**
 * One scale of a [RouteDetail]: the left-over climb spread [sigma] metres round the walk, on a grid
 * of [sigma] / 2. Each texel is the mean of the climb near it weighed by a Gaussian of the distance,
 * against a prior of nothing worth a tenth of what a stretch of walk through the texel brings — so on
 * the walk the climb is kept, and a few [sigma] off it the weight has gone and so has the climb.
 */
private class DetailLevel(
    private val left: Double,
    private val top: Double,
    private val texel: Double,
    private val columns: Int,
    private val rows: Int,
    private val metres: FloatArray,
) {
    fun at(x: Double, y: Double): Double {
        val u = (x - left) / texel - HALF_TEXEL
        val v = (y - top) / texel - HALF_TEXEL
        return if (outside(u, v, columns, rows)) 0.0 else bilinear(metres, columns, rows, u, v).toDouble()
    }

    companion object {
        fun fit(
            route: DoubleArray,
            residual: DoubleArray,
            along: DoubleArray,
            bounds: Rect,
            sigma: Double,
            metresPerUnit: Double,
        ): DetailLevel {
            val texel = sigma / 2 / metresPerUnit
            val reach = DETAIL_REACH_SIGMAS * sigma / metresPerUnit
            val left = bounds.left - reach
            val top = bounds.top - reach
            val columns = ceil((bounds.width + 2 * reach) / texel).toInt() + 1
            val rows = ceil((bounds.height + 2 * reach) / texel).toInt() + 1
            val weight = FloatArray(columns * rows)
            val value = FloatArray(columns * rows)
            for (index in residual.indices) {
                val u = (route[index * 2] - left) / texel - HALF_TEXEL
                val v = (route[index * 2 + 1] - top) / texel - HALF_TEXEL
                splat(weight, columns, rows, u, v, along[index].toFloat())
                splat(value, columns, rows, u, v, (along[index] * residual[index]).toFloat())
            }
            gaussianBlur(weight, columns, rows)
            gaussianBlur(value, columns, rows)
            // A straight stretch of walk through a texel weighs (σ/2)² / (√(2π) σ) there, after the blur.
            val prior = (PRIOR_SHARE * sigma / 4 / sqrt(2 * Math.PI)).toFloat()
            val metres = FloatArray(columns * rows) { value[it] / (weight[it] + prior) }
            return DetailLevel(left, top, texel, columns, rows, metres)
        }
    }
}

/** Adds [amount] to the four texels round [u], [v], each its share. */
private fun splat(grid: FloatArray, columns: Int, rows: Int, u: Double, v: Double, amount: Float) {
    val column = floor(u).toInt()
    val row = floor(v).toInt()
    val across = (u - column).toFloat()
    val down = (v - row).toFloat()
    fun add(c: Int, r: Int, share: Float) {
        if (c in 0 until columns && r in 0 until rows) grid[r * columns + c] += amount * share
    }
    add(column, row, (1 - across) * (1 - down))
    add(column + 1, row, across * (1 - down))
    add(column, row + 1, (1 - across) * down)
    add(column + 1, row + 1, across * down)
}

/** Blurs [grid] in place by a Gaussian two texels wide, rows then columns, as if nothing lay past its edge. */
private fun gaussianBlur(grid: FloatArray, columns: Int, rows: Int) {
    val kernel = FloatArray(2 * BLUR_REACH + 1) {
        exp(-square((it - BLUR_REACH).toDouble()) / (2 * BLUR_SIGMA * BLUR_SIGMA)).toFloat()
    }
    val total = kernel.sum()
    for (index in kernel.indices) kernel[index] /= total
    val line = FloatArray(maxOf(columns, rows))
    blurLines(grid, rows, columns, columns, 1, kernel, line)
    blurLines(grid, columns, rows, 1, columns, kernel, line)
}

/** Blurs [lines] lines of [length] texels each, a line every [lineStride] texels and a texel every [step]. */
private fun blurLines(
    grid: FloatArray,
    lines: Int,
    length: Int,
    lineStride: Int,
    step: Int,
    kernel: FloatArray,
    line: FloatArray,
) {
    for (each in 0 until lines) {
        val base = each * lineStride
        for (at in 0 until length) line[at] = grid[base + at * step]
        for (at in 0 until length) grid[base + at * step] = convolved(line, length, at, kernel)
    }
}

private fun convolved(line: FloatArray, length: Int, at: Int, kernel: FloatArray): Float {
    var sum = 0f
    for (k in kernel.indices) {
        val from = at + k - BLUR_REACH
        if (from in 0 until length) sum += kernel[k] * line[from]
    }
    return sum
}

/** Whether [u], [v] — texels from the first's centre — lie a texel or more past a grid's edge. */
private fun outside(u: Double, v: Double, columns: Int, rows: Int): Boolean {
    val acrossOff = u <= -1.0 || u >= columns
    val downOff = v <= -1.0 || v >= rows
    return acrossOff || downOff
}

/**
 * [grid] at [u], [v] — texels counted from the first's centre — blended between the four round it;
 * past the edge, the edge's value, as a texture clamped to its edge.
 */
internal fun bilinear(grid: FloatArray, columns: Int, rows: Int, u: Double, v: Double): Float {
    val x = u.coerceIn(0.0, columns - 1.0)
    val y = v.coerceIn(0.0, rows - 1.0)
    val column = x.toInt()
    val row = y.toInt()
    val east = (column + 1).coerceAtMost(columns - 1)
    val south = (row + 1).coerceAtMost(rows - 1)
    val across = (x - column).toFloat()
    val down = (y - row).toFloat()
    val upper = grid[row * columns + column] * (1 - across) + grid[row * columns + east] * across
    val lower = grid[south * columns + column] * (1 - across) + grid[south * columns + east] * across
    return upper * (1 - down) + lower * down
}

/**
 * A height as the GPU reads it: [metres] from [low] at 0 to [low] + [span] at 65 535, its high byte in
 * red and its low in green of an opaque colour. The shader's `unpack` reads it back; a linear filter
 * blends the two bytes apart and the sum still blends right, as the sum is linear in both.
 */
internal fun packHeight(metres: Float, low: Float, span: Float): Int {
    // A height that is not a number is packed as the lowest, not thrown on.
    val share = ((metres - low) / span).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val steps = (share * PACKED_STEPS).roundToInt()
    return OPAQUE_ARGB or ((steps shr BYTE_BITS) shl RED_SHIFT_BITS) or ((steps and BYTE_MASK) shl GREEN_SHIFT_BITS)
}

/** The metres [packHeight] wrote into [argb], from [low] over [span]. */
internal fun unpackHeight(argb: Int, low: Float, span: Float): Float {
    val steps =
        ((argb shr RED_SHIFT_BITS) and BYTE_MASK) * (BYTE_MASK + 1) + ((argb shr GREEN_SHIFT_BITS) and BYTE_MASK)
    return low + steps.toFloat() / PACKED_STEPS * span
}

private fun square(value: Double): Double = value * value

/** A knot of the error every minute; a walk of hours gets fewer, at most this many. */
private const val DRIFT_KNOT_MS = 60_000L
private const val MAX_DRIFT_KNOTS = 240L

/**
 * How far the error may move in a minute, about: a front's worth of weather over an hour, a pocket
 * warming, a gust a minute or two long. Knots further apart may move as much as the minutes add up to.
 */
private const val DRIFT_STEP_M = 0.7

/** Two passes this close, at least this far apart in time, are one spot: their heights' difference is error. */
private const val DRIFT_PAIR_M = 12.0
private const val DRIFT_PAIR_GAP_MS = 3 * 60_000L
private const val DRIFT_STATION_M = 5.0
private const val DRIFT_PAIRS_PER_STATION = 4
private const val DRIFT_CANDIDATES_PER_CELL = 16

/**
 * How far apart two heights of one spot may be anyway: the sensor's noise, and the slope between two
 * fixes some metres apart.
 */
private const val DRIFT_PAIR_SIGMA_M = 0.5
private const val DRIFT_PAIR_SLOPE = 0.05

/**
 * The most two passes of one spot may differ and still be one spot: the noise, and what the weather
 * moves a barometer at most in the minutes between — a quarter of a metre a minute, a storm's pace.
 */
private const val DRIFT_GATE_M = 2.0
private const val DRIFT_MAX_RATE_M = 0.25
private const val CELL_KEY_SHIFT = 32
private const val NEIGHBOUR_SIDE = 3
private const val NEIGHBOUR_CELLS = NEIGHBOUR_SIDE * NEIGHBOUR_SIDE

/** The finest scale a climb is laid down at: a barometer tells a hump of a few dozen metres, a receiver only hills. */
private const val FINEST_BAROMETER_M = 20.0

/** The share of a walk's heights the barometer must have read for the walk to be laid at its scale. */
private const val BAROMETRIC_SHARE = 0.9
private const val FINEST_RECEIVER_M = 150.0
private const val COARSEST_DETAIL_M = 1_600.0

/** A step longer than this many of [alongSteps]' caps is a gap in the walk, not a stretch of it. */
private const val GAP_CAPS = 2.0
private const val STEP_NEIGHBOURS = 4

// The most fixes a throw off and back is taken to hold: the signal stuck a moment on a spot far off.
private const val MAX_THROWN_RUN = 3

/** Under this many of its finest scales a walk is too short to lay any climb down. */
private const val MIN_WALK_SIGMAS = 3.0

/** How far round the walk each scale reaches, in that scale: past it the climb has faded to nothing. */
private const val DETAIL_REACH_SIGMAS = 4.0

/** Each level's median reaches this many of its scale along the way on either side of a fix. */
private const val MEDIAN_REACH_SIGMAS = 2.0

/** [alongMedian] works the median out exactly at this many fixes at most, from this many values each. */
private const val MEDIAN_STATIONS = 256
private const val MEDIAN_SAMPLES = 129

/** The prior of nothing weighs this share of a stretch of walk. */
private const val PRIOR_SHARE = 0.1
private const val MAX_DETAIL_TEXELS = 512.0
private const val BLUR_SIGMA = 2.0
private const val BLUR_REACH = 6
private const val HALF_TEXEL = 0.5

/** A packed height's steps, from 0 to all of them: two bytes' worth. */
private const val PACKED_STEPS = 65_535
private const val MIN_PACKED_SPAN = 0.01f
private const val OPAQUE_ARGB = 0xFF shl 24
private const val RED_SHIFT_BITS = 16
private const val GREEN_SHIFT_BITS = 8
private const val BYTE_BITS = 8
private const val BYTE_MASK = 0xFF

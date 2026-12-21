package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** The way a walk is measured by: each part's own stride, and fixes the signal threw off left out. */
class RouteStrideTest {
    private val lat0 = 45.0
    private val lon0 = 10.0
    private val metresPerDegree = 111_320.0

    /** A fix [east], [north] metres from the origin, [seconds] in, the barometer reading [height]. */
    private fun fix(east: Double, north: Double, seconds: Double, height: Double?) = TrackPointEntity(
        trackId = 1,
        timestamp = (seconds * 1_000).toLong(),
        lat = lat0 + north / metresPerDegree,
        lon = lon0 + east / (metresPerDegree * cos(lat0 * PI / 180)),
        altitudeM = null,
        accuracyM = 4f,
        speedMps = 1.25f,
        barometricAltitudeM = height?.toFloat(),
        provider = "gps",
        accepted = true,
        movementType = RouteMovement.WALKING.name,
    )

    /** A ride's fifty-metre strides, a pause, then a walk's two-metre ones: each part has its own stride. */
    @Test
    fun aWalkAfterAPauseDoesNotMakeARidesStridesGaps() {
        val ride = List(4) { index -> fix(index * 50.0, 0.0, index * 2.0, 100.0 + index) }
        val walk = List(5) { index ->
            fix(200.0 + index * 2.0, 0.0, 60.0 + index * 2.0, 103.0).copy(segmentStart = index == 0)
        }
        val points = ride + walk
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { minOf(it, 3).toFloat() }
        assertTrue(routeDetail(points, route, lift, FloatArray(points.size), barometric = true) != null)
    }

    /**
     * Thirty metres walked, a pause, then three fixes, the middle one thrown two kilometres off: its two
     * legs do not vouch for each other, and thirty metres are too little to lay.
     */
    @Test
    fun aFixThrownOffAndBackIsNoWay() {
        val walk = List(16) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val after = listOf(0.0, 2_000.0, 2.0).mapIndexed { index, east ->
            fix(40.0 + east, 0.0, 100.0 + index * 2.0, 102.0).copy(segmentStart = index == 0)
        }
        val points = walk + after
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { it * 0.1f }
        assertNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true))
    }

    /**
     * Forty-two metres walked, a pause, then a fix thrown two kilometres off and back and a jump of five
     * hundred metres: the thrown fix's legs set no stride for the jump, which stays a gap.
     */
    @Test
    fun aThrownFixSetsNoStride() {
        val walk = List(22) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val after = listOf(0.0, 2_000.0, 2.0, 502.0).mapIndexed { index, east ->
            fix(60.0 + east, 0.0, 100.0 + index * 2.0, 102.0).copy(segmentStart = index == 0)
        }
        val points = walk + after
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { it * 0.1f }
        assertNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true))
    }

    /**
     * Two hundred metres walked up a ten-metre rise, then in a part of their own fixes thrown four
     * kilometres off: weighing nothing, they do not widen the grid the climb is laid on.
     */
    @Test
    fun fixesThatWeighNothingDoNotWidenTheGrid() {
        val walk = List(101) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val thrown = listOf(0.0, 4_000.0, 2.0).mapIndexed { index, east ->
            fix(east, 10.0, 300.0 + index * 2.0, 100.0).copy(segmentStart = index == 0)
        }
        fun texel(points: List<TrackPointEntity>): Double {
            val route = projectRoute(points)
            val lift = FloatArray(points.size) { index -> (points[index].barometricAltitudeM ?: 100f) - 100f }
            return checkNotNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true)).texel
        }
        assertEquals(texel(walk), texel(walk + thrown), 1e-12)
    }

    /**
     * A car up a dead end at fifty-metre strides, turning back at the top: the turn is its own stride,
     * no fix thrown off, and both its steps are way driven.
     */
    @Test
    fun aCarTurningBackAtItsStrideIsNoThrow() {
        val out = List(9) { index -> index * 50.0 }
        val east = out + out.dropLast(1).reversed()
        val points = east.mapIndexed { index, x ->
            fix(x, 0.0, index * 2.0, 100.0 + (400.0 - abs(x - 400.0)) / 10)
        }
        val route = projectRoute(points)
        val steps = alongSteps(points, route, 1 / mapUnitsFor(1.0, route[1]), 20.0)
        assertTrue("to the top ${steps[8]} m, from it ${steps[9]} m", steps[8] > 0.0 && steps[9] > 0.0)
    }

    /**
     * Thirty metres walked, a pause, then two fixes thrown off and back, four kilometres and one: the
     * larger throw's legs set no stride for the smaller, both are thrown, and too little is left to lay.
     */
    @Test
    fun twoThrowsDoNotVouchForEachOther() {
        val walk = List(16) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val after = listOf(0.0, 4_000.0, 2.0, 1_002.0, 4.0).mapIndexed { index, east ->
            fix(40.0 + east, 0.0, 100.0 + index * 2.0, 102.0).copy(segmentStart = index == 0)
        }
        val points = walk + after
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { it * 0.1f }
        assertNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true))
    }

    /**
     * A hundred metres walked on the equator, and one fix thrown to 85° N and back: the metres walked
     * are measured at the walk's own latitude, not at the middle of a box half the world high.
     */
    @Test
    fun aFixThrownToThePoleDoesNotRescaleTheWalk() {
        fun walk(throwAt: Int?) = List(51) { index ->
            TrackPointEntity(
                trackId = 1,
                timestamp = index * 2_000L,
                lat = if (index == throwAt) 85.0 else 0.0,
                lon = 10.0 + index * 2.0 / metresPerDegree,
                altitudeM = null,
                accuracyM = 4f,
                speedMps = 1.25f,
                barometricAltitudeM = 100f + index * 0.2f,
                provider = "gps",
                accepted = true,
                movementType = RouteMovement.WALKING.name,
            )
        }
        fun texel(points: List<TrackPointEntity>): Double? {
            val route = projectRoute(points)
            val lift = FloatArray(points.size) { index -> (points[index].barometricAltitudeM ?: 100f) - 100f }
            return routeDetail(points, route, lift, FloatArray(points.size), barometric = true)?.texel
        }
        val level = checkNotNull(texel(walk(null)))
        assertEquals(level, checkNotNull(texel(walk(25))), level * 1e-6)
    }

    /**
     * Two hundred metres walked, then in a part of their own two fixes thrown four kilometres off and
     * back, one after the other: neither vouches for the other's stride, and the grid stays the walk's.
     */
    @Test
    fun twoEqualThrowsInARowDoNotWidenTheGrid() {
        val walk = List(101) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val thrown = listOf(0.0, 4_000.0, 2.0, 4_002.0, 4.0).mapIndexed { index, east ->
            fix(east, 10.0, 300.0 + index * 2.0, 100.0).copy(segmentStart = index == 0)
        }
        fun texel(points: List<TrackPointEntity>): Double {
            val route = projectRoute(points)
            val lift = FloatArray(points.size) { index -> (points[index].barometricAltitudeM ?: 100f) - 100f }
            return checkNotNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true)).texel
        }
        assertEquals(texel(walk), texel(walk + thrown), 1e-12)
    }

    /**
     * Thirty metres walked, a pause, then a fix thrown four kilometres off twice on one spot and back:
     * the run of two is one throw, its legs vouch for nothing, and too little is left to lay.
     */
    @Test
    fun aThrowStuckOnOneSpotIsStillAThrow() {
        val walk = List(16) { index -> fix(index * 2.0, 0.0, index * 2.0, 100.0 + index * 0.1) }
        val after = listOf(0.0, 4_000.0, 4_000.0, 2.0).mapIndexed { index, east ->
            fix(40.0 + east, 0.0, 100.0 + index * 2.0, 102.0).copy(segmentStart = index == 0)
        }
        val points = walk + after
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { it * 0.1f }
        assertNull(routeDetail(points, route, lift, FloatArray(points.size), barometric = true))
    }

    /**
     * A walk on the equator whose first, heightless fix was stored at 85° N: two stretches eighty metres
     * apart, ten minutes between them, four metres apart in height, are measured at the walk's own
     * latitude — no revisit — and the four metres stand.
     */
    @Test
    fun aFirstFixAtThePoleMakesNoRevisit() {
        fun at(east: Double, seconds: Double, height: Float?, lat: Double = 0.0) = TrackPointEntity(
            trackId = 1,
            timestamp = (seconds * 1_000).toLong(),
            lat = lat,
            lon = 10.0 + east / metresPerDegree,
            altitudeM = null,
            accuracyM = 4f,
            speedMps = 1.25f,
            barometricAltitudeM = height,
            provider = "gps",
            accepted = true,
            movementType = RouteMovement.WALKING.name,
        )
        val misplaced = at(0.0, 0.0, null, lat = 85.0)
        val first = List(26) { at(it * 2.0, 2.0 + it * 2.0, 100f) }
        val second = List(26) { at(80.0 + it * 2.0, 600.0 + it * 2.0, 104f) }
        val lift = routeLift(listOf(misplaced) + first + second)
        assertEquals(4f, lift.last() - lift[1], 0.5f)
    }
}

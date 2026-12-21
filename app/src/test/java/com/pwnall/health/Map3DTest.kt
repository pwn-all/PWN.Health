package com.pwnall.health

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class Map3DTest {
    private val camera = TiltCamera(0.5, 0.5, 1e6, 0f, 45f, Size(1000f, 2000f), 1f, 0f)

    /**
     * A walk's segment running from the middle back past the eye is cut where it is last in front of
     * it, at the near plane, below the foot of the screen — not dropped, which would leave the line
     * stopping short of the screen's edge.
     */
    @Test
    fun aSegmentRunningBehindTheEyeIsCutAtTheNearPlane() {
        val middle = FloatArray(3)
        assertTrue(camera.project(0.5, 0.5, 0f, middle))
        val behind = FloatArray(3)
        assertTrue(!camera.project(0.5, 0.51, 0f, behind))
        val cut = FloatArray(3)
        assertTrue(camera.lastInFront(0.5, 0.5, 0f, 0.5, 0.51, 0f, cut))
        assertTrue("nearness ${cut[2]}", cut[2] > 6.5f && cut[2] <= 1 / 0.15f)
        assertTrue("below the foot of the screen at ${cut[1]}", cut[1] > 2000f)
        assertEquals(middle[0], cut[0], 1e-3f)
        // Wholly behind: nothing.
        assertTrue(!camera.lastInFront(0.5, 0.51, 0f, 0.5, 0.52, 0f, cut))
    }

    /**
     * Over ground that climbs toward the eye the camera is stood higher than its middle, until the eye
     * is a fifth of its height clear of the ground under it; over flat ground it stands on the middle.
     */
    @Test
    fun theEyeStandsClearOfAHillBehindTheMiddle() {
        val cell = 1.0 / 60
        val heights = FloatArray(200 * 200) { (it / 200 * 30).toFloat() }
        val ground = TiltGround(ReliefFrame(ReliefCells(heights, 200, 200, 2_650, 11_300, cell)), null, 1f)
        val x = mercatorX(10.0)
        val y = mercatorY(45.0)
        val size = Size(1000f, 2000f)
        val probe = TiltCamera(x, y, 1e6, 0f, 30f, size, 1f, 0f)
        // The eye some 20 km south of the middle and 300 m above it.
        val zoom = probe.distance * probe.sinTilt / (20.0 / 28_337.0)
        val metrePx = probe.distance * probe.cosTilt / 300f
        val stood = TiltCamera(x, y, zoom, 0f, 30f, size, metrePx, 0f).standingOn(ground)
        val middle = ground.heightAt(x, y)
        assertTrue("stood at ${stood.baseM} over a middle at $middle", stood.baseM > middle + 1f)
        val clear = stood.baseM + stood.eyeM - ground.heightAt(stood.eyeX, stood.eyeY)
        assertEquals(0.2f * stood.eyeM, clear, 0.01f * stood.eyeM)

        val flat =
            TiltGround(
                ReliefFrame(
                    ReliefCells(
                        FloatArray(200 * 200) {
                            500f
                        },
                        200,
                        200,
                        2_650,
                        11_300,
                        cell,
                    ),
                ),
                null,
                1f,
            )
        assertEquals(500f, TiltCamera(x, y, zoom, 0f, 30f, size, metrePx, 0f).standingOn(flat).baseM, 1e-3f)
    }

    /**
     * Flat ground in view raised eightfold, a hill under the eye behind it: raised that much, the hill
     * would stand the camera up and the middle off the foot of the screen. The relief is raised only
     * as far as keeps the middle where it is.
     */
    @Test
    fun aHillBehindTheEyeKeepsTheMiddleOnScreen() {
        val cell = 1.0 / 60
        val firstRow = 2_650
        val heights = FloatArray(200 * 200) { if (it / 200 > 60) 400f else 0f }
        val frame = ReliefFrame(ReliefCells(heights, 200, 200, firstRow, 11_300, cell))
        val ground = TiltGround(frame, null, 1f)
        val x = mercatorX(10.0)
        val y = mercatorY(90 - (firstRow + 30) * cell)
        val size = Size(1000f, 2000f)
        val zoom = 1e6
        val truePx = (mapUnitsFor(1.0, y) * zoom).toFloat()
        val raised = TiltCamera(x, y, zoom, 0f, 38f, size, truePx * 8, 0f)
        assertTrue("the eye stands over the hill", ground.heightAt(raised.eyeX, raised.eyeY) > 300f)
        val kept = raised.clearOfEye(ground::heightAt).standingOn(ground)
        assertEquals(ground.heightAt(x, y), kept.baseM, 1e-3f)
        val middle = FloatArray(3)
        assertTrue(kept.project(x, y, ground.heightAt(x, y), middle))
        assertTrue("the middle at ${middle[1]}", middle[1] in 0f..2000f)
    }

    /** A plain round 45° N, 10° E, cells of 1′, with a ridge of [ridge] metres [rowsNorth] cells north. */
    private fun plainWithRidge(rowsNorth: Int, ridge: Float): ReliefFrame {
        val cell = 1.0 / 60
        val heights = FloatArray(41 * 41) { if (it / 41 == 20 - rowsNorth) 100f + ridge else 100f }
        return ReliefFrame(ReliefCells(heights, 41, 41, (45 * 60) - 20, (190 * 60) - 20, cell))
    }

    /** A view some 2 km across round 45° N, 10° E, on a tall screen. */
    private fun plainView(size: Size): MapCamera {
        val x = mercatorX(10.0)
        val y = mercatorY(45.0)
        val half = (1_000 * mapUnitsFor(1.0, y)).toFloat()
        val box = Rect(x.toFloat() - half, y.toFloat() - half, x.toFloat() + half, y.toFloat() + half)
        return MapCamera().apply { fitTo(box, size) }
    }

    /**
     * Looking low across a plain at a ridge 192 m high some 5.6 km ahead, in sight near the top of the
     * screen: the ridge counts in the relief in view, and the plain is not raised eightfold under it.
     */
    @Test
    fun aRidgeAheadInSightHoldsTheRaisingDown() {
        val size = Size(1080f, 2400f)
        val camera = plainView(size)
        val truePx = (mapUnitsFor(1.0, camera.centerY) * camera.pixelsPerUnit).toFloat()
        val low = MapTilt().apply { pitch = 20f }
        val view = tiltCamera(camera, low, size, plainWithRidge(3, 192f))
        assertTrue("raised ${view.metrePx / truePx}×", view.metrePx / truePx < 3f)
        val flat = tiltCamera(camera, low, size, plainWithRidge(3, 0f))
        assertTrue("a plain raised ${flat.metrePx / truePx}×", flat.metrePx / truePx > 4f)
    }

    /** Looking straight down, a ridge 5.6 km off is out of sight: the plain in view is raised as a plain. */
    @Test
    fun aRidgeOutOfSightLeavesThePlainRaised() {
        val size = Size(1080f, 2400f)
        val camera = plainView(size)
        val truePx = (mapUnitsFor(1.0, camera.centerY) * camera.pixelsPerUnit).toFloat()
        val down = MapTilt().apply { pitch = MAX_PITCH }
        val view = tiltCamera(camera, down, size, plainWithRidge(3, 192f))
        assertTrue("raised ${view.metrePx / truePx}×", view.metrePx / truePx > 4f)
    }

    /**
     * A walk climbing 120 m over a kilometre on a plain: raised eightfold with the plain, its ends would
     * stand off the screen. Its climb counts with the relief in view, so the ground is raised but little.
     */
    @Test
    fun aWalksOwnClimbHoldsTheRaisingDown() {
        val size = Size(1000f, 2000f)
        val camera = MapCamera().apply { fitTo(Rect(0.53f, 0.36f, 0.53003f, 0.36003f), size) }
        val truePx = (mapUnitsFor(1.0, camera.centerY) * camera.pixelsPerUnit).toFloat()
        val flat = tiltCamera(camera, MapTilt(), size, null)
        val climbed = tiltCamera(camera, MapTilt(), size, null, climbM = 120f)
        assertTrue("a plain raised ${flat.metrePx / truePx}×", flat.metrePx / truePx > 4f)
        assertTrue("the climb raised ${climbed.metrePx / truePx}×", climbed.metrePx / truePx < 1.5f)
    }

    /** A walk two views off is past a fog of one view: not one of its fixes need be projected. */
    @Test
    fun aWalkPastTheFogIsSeenAsWhole() {
        val size = Size(1000f, 2000f)
        val camera = MapCamera().apply { fitTo(Rect(0.53f, 0.36f, 0.53003f, 0.36003f), size) }
        val view = tiltCamera(camera, MapTilt(), size, null)
        val viewUnits = (size.height / camera.pixelsPerUnit).toFloat()
        val far = Rect(0.53f + 2 * viewUnits, 0.36f, 0.53f + 2.1f * viewUnits, 0.36003f)
        assertTrue(view.beyondFog(far, size.height))
        assertTrue(!view.beyondFog(Rect(0.53f, 0.36f, 0.53003f, 0.36003f), size.height))
        assertTrue(!view.beyondFog(far, Float.POSITIVE_INFINITY))
    }

    /**
     * A mountainside behind: hundreds of metres higher under the eye than at the middle, more than the
     * eye stands at the ground's own scale. The frame's camera looks down more steeply, as far as it must.
     */
    @Test
    fun aMountainsideBehindTipsTheCameraDown() {
        val cell = 1.0 / 60
        val firstRow = 2_650
        // A slope of 28° rising south of the middle, toward the eye.
        val heights = FloatArray(200 * 200) { (it / 200 - 29).coerceAtLeast(0) * 1_000f }
        val ground = TiltGround(ReliefFrame(ReliefCells(heights, 200, 200, firstRow, 11_300, cell)), null, 1f)
        val x = mercatorX(10.0)
        val y = mercatorY(90 - (firstRow + 30) * cell)
        val zoom = 1e8
        val truePx = (mapUnitsFor(1.0, y) * zoom).toFloat()
        val camera = TiltCamera(x, y, zoom, 0f, 20f, Size(1080f, 2400f), truePx, 0f)
        assertTrue("the rise behind is too much at 20°", !camera.clears(ground))
        var view = camera
        while (view.pitch < MAX_PITCH && !view.clears(ground)) view = view.tipped(view.pitch + 5f)
        assertTrue("clear at ${view.pitch}°", view.clears(ground))
    }

    /** A river's segment crossing the view is cut where it meets the fog, not dropped with its ends. */
    @Test
    fun aSegmentIsCutAtTheFog() {
        val span = DoubleArray(2)
        // 4000 px long through the middle, fog at 1000 px: the middle half of it.
        assertTrue(camera.withinFog(0.498, 0.5, 0.502, 0.5, 1000f, span))
        assertEquals(0.25, span[0], 1e-9)
        assertEquals(0.75, span[1], 1e-9)
        assertTrue(camera.withinFog(0.4999, 0.5, 0.5001, 0.5, 1000f, span))
        assertEquals(0.0, span[0], 0.0)
        assertEquals(1.0, span[1], 0.0)
        // Passing 1500 px north of the middle: nowhere within the fog.
        assertTrue(!camera.withinFog(0.498, 0.4985, 0.502, 0.4985, 1000f, span))
        assertTrue(!camera.withinFog(0.503, 0.5, 0.504, 0.5, 1000f, span))
    }

    /** The fog closes at the picture's nearest edge to the middle, not half its width from its own middle. */
    @Test
    fun theFogClosesAtTheNearestEdge() {
        val picture = androidx.compose.ui.geometry.Rect(0.497f, 0.495f, 0.501f, 0.505f)
        assertEquals(1000f, picture.reachFrom(camera), 1f)
    }

    /** The walk's size is its width or height, the larger, however it runs. */
    @Test
    fun aRoutesExtentIsItsLargerSide() {
        assertEquals(0.0, routeExtent(DoubleArray(0)), 0.0)
        assertEquals(0.3, routeExtent(doubleArrayOf(0.1, 0.2, 0.4, 0.25, 0.2, 0.1)), 1e-12)
    }

    /**
     * 45 m of climb over a 1.85 km walk, drawn only at the ×1.68 the hills in the relief round the
     * view call for, would be a pair of pixels high. In a 3 km view the walk's climb is raised ×8 in all, and
     * the ground's own ×1.68 is part of that.
     */
    @Test
    fun aWalksClimbStandsAFifthOfTheWalkInItsOwnView() {
        assertEquals(8f / 1.68f, routeBoost(45f, 1_850.0, 3_000.0, 1.68f), 1e-4f)
        // Six walks across, the walk is raised as the ground is and no more.
        assertEquals(1f, routeBoost(45f, 1_850.0, 6 * 1_850.0, 1.68f), 0f)
        assertEquals(1f, routeBoost(45f, 1_850.0, 40_000.0, 1f), 0f)
        // Halfway between two and six walks across, on a log scale, halfway raised.
        assertEquals(4.5f, routeBoost(45f, 1_850.0, 2 * sqrt(3.0) * 1_850.0, 1f), 1e-3f)
    }

    /**
     * A 100 m walk is a seventh of the closest view the walk page allows, about 720 m: against its
     * own size it would always be six walks away and never raised. Half the closest view
     * is the size its climb is measured against, so at that zoom 13 m stands as a fifth of 360 m.
     */
    @Test
    fun aShortWalkSeenAsCloseAsTheMapGoesIsRaisedInFull() {
        assertEquals(360.0, riseSize(94.0, 720.0), 1e-9)
        assertEquals(1_850.0, riseSize(1_850.0, 720.0), 1e-9)
        assertEquals(0.2f * 360 / 13, routeBoost(13f, riseSize(94.0, 720.0), 720.0, 1f), 1e-4f)
    }

    @Test
    fun aClimbTheBarometerCannotTellFromNoiseIsBarelyRaised() {
        // Two metres over a 100 m walk counts as ten: 0.2 × 100 / 10 = ×2, not ×8.
        assertEquals(2f, routeBoost(2f, 100.0, 150.0, 1f), 1e-4f)
        // A ground already raised past what the walk wants is never lowered.
        assertEquals(1f, routeBoost(45f, 1_850.0, 3_000.0, 8f), 0f)
        assertEquals(1f, routeBoost(45f, 0.0, 3_000.0, 1f), 0f)
    }
    private val size = Size(1_080f, 2_424f)

    private fun camera(heading: Float, zoom: Double = 2.0e6, pitch: Float = DEFAULT_PITCH) =
        TiltCamera(mercatorX(16.49), mercatorY(48.83), zoom, heading, pitch, size, metrePx = 0.5f, baseM = 180f)

    @Test
    fun theViewsMiddleLandsInTheMiddleOfTheScreen() {
        for (heading in listOf(0f, 37f, 90f, 200f, 359f)) {
            val view = camera(heading)
            val out = FloatArray(3)
            assertTrue(view.project(view.centerX, view.centerY, view.baseM, out))
            assertEquals(view.middleX, out[0], 1e-2f)
            assertEquals(view.middleY, out[1], 1e-2f)
            assertEquals(1f, out[2], 1e-4f)
        }
    }

    /** The ground under a pixel, projected back, lands on that pixel: the shader's ray and the CPU's line agree. */
    @Test
    fun theGroundUnderAPixelProjectsBackOntoIt() {
        for ((heading, pitch) in listOf(0f to DEFAULT_PITCH, 45f to MIN_PITCH, 135f to MAX_PITCH, 270f to 55f)) {
            val view = camera(heading, pitch = pitch)
            val out = FloatArray(3)
            for ((px, py) in listOf(540f to 1_212f, 100f to 300f, 1_000f to 2_300f, 300f to 900f)) {
                val ground = view.groundUnder(px, py)!!
                assertTrue(view.project(ground.x, ground.y, view.baseM, out))
                assertEquals("x at $heading", px, out[0], 0.5f)
                assertEquals("y at $heading", py, out[1], 0.5f)
            }
        }
    }

    @Test
    fun aMapTurnedToTheEastHasTheEastAhead() {
        val view = camera(90f)
        val out = FloatArray(3)
        // A point east of the middle is up the screen, one west of it down.
        val east = view.centerX + 1e-4
        assertTrue(view.project(east, view.centerY, view.baseM, out))
        assertTrue(out[1] < view.middleY)
        assertEquals(view.middleX, out[0], 1f)
    }

    @Test
    fun higherGroundStandsHigherOnScreen() {
        val view = camera(0f)
        val low = FloatArray(3)
        val high = FloatArray(3)
        assertTrue(view.project(view.centerX, view.centerY, view.baseM, low))
        assertTrue(view.project(view.centerX, view.centerY, view.baseM + 100f, high))
        assertTrue(high[1] < low[1])
    }

    /** The arrow on the position points where the phone faces, however the map is turned. */
    @Test
    fun theArrowPointsWhereThePhoneFaces() {
        val north = camera(0f)
        val up = north.screenBearing(north.centerX, north.centerY, north.baseM, 0f)!!
        assertEquals(0f, up.x, 1e-3f)
        assertTrue(up.y < -0.99f)
        val east = north.screenBearing(north.centerX, north.centerY, north.baseM, 90f)!!
        assertEquals(1f, east.x, 1e-3f)
        // Turned to the east, the map has the east up the screen, and the north to the left.
        val turned = camera(90f)
        assertTrue(turned.screenBearing(turned.centerX, turned.centerY, turned.baseM, 90f)!!.y < -0.99f)
        assertTrue(turned.screenBearing(turned.centerX, turned.centerY, turned.baseM, 0f)!!.x < -0.99f)
    }

    @Test
    fun theSkyHasNoGround() {
        // Far above the horizon a ray never comes down.
        assertNull(camera(0f).groundUnder(540f, -50_000f))
    }

    /**
     * The rotation matrix as [android.hardware.SensorManager.getRotationMatrixFromVector] fills it: the
     * phone's axes in the world (east, north, up) are its columns.
     */
    private fun matrix(x: FloatArray, y: FloatArray, z: FloatArray) = floatArrayOf(
        x[0], y[0], z[0],
        x[1], y[1], z[1],
        x[2], y[2], z[2],
    )

    @Test
    fun aPhoneFlatOnAPalmFacesWhereItsTopPoints() {
        val up = floatArrayOf(0f, 0f, 1f)
        val north = matrix(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), up)
        val east = matrix(floatArrayOf(0f, -1f, 0f), floatArrayOf(1f, 0f, 0f), up)
        assertEquals(0f, facingDeg(north, 0)!!, 0.01f)
        assertEquals(90f, facingDeg(east, 0)!!, 0.01f)
        // Held on its side, with the display turned a quarter, the screen's top is the phone's right edge.
        assertEquals(90f, facingDeg(north, 1)!!, 0.01f)
    }

    @Test
    fun aPhoneHeldUpFacesWhereItsCameraLooks() {
        // Upright, facing west: the top points at the sky, the back camera west.
        val upright = matrix(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f))
        assertEquals(270f, facingDeg(upright, 0)!!, 0.01f)
    }

    @Test
    fun bearingsAreApartTheShortWayRound() {
        assertEquals(2f, bearingGap(359f, 1f), 1e-4f)
        assertEquals(180f, bearingGap(0f, 180f), 1e-4f)
        assertEquals(30f, bearingGap(100f, 70f), 1e-4f)
    }

    // Each fix two seconds after the last, as a walk records them: fixes of one moment are one reading.
    private var clock = 0L

    private fun fix(barometer: Float?, gps: Double? = 180.0) = TrackPointEntity(
        trackId = 1,
        timestamp = 2_000 * clock++,
        lat = 48.83,
        lon = 16.49,
        altitudeM = gps,
        accuracyM = 5f,
        speedMps = 1.4f,
        barometricAltitudeM = barometer,
        provider = "gps",
        accepted = true,
    )

    @Test
    fun aWalksLiftStartsAtNothingAndIgnoresABarometersSpike() {
        val heights = List(100) { 180f + it * 0.1f }.toMutableList()
        heights[50] = 210f // a gust of wind
        val lift = routeLift(heights.map { fix(it) })
        assertEquals(0f, lift.first(), 1e-4f)
        assertTrue(lift.last() in 8f..10f)
        assertTrue("the spike leaks ${lift[50] - lift[49]}", abs(lift[50] - lift[49]) < 0.5f)
    }

    /**
     * With the climb raised ×5.5, the barometer's drift through a stop at the start would stand the
     * stop's dots up into an orange pillar. Four metres climbed, then four metres of drift
     * standing still, then level walking: the drift is not a climb, before the stop's end or after it.
     */
    @Test
    fun aStopDoesNotClimbWhateverTheBarometerDrifts() {
        val heights = List(40) { 180f + it * 0.1f } + List(40) { 184f + (it + 1) * 0.1f } + List(40) { 188f }
        val points = heights.mapIndexed { index, height ->
            fix(height).let { if (index in 40 until 80) it.copy(movementType = RouteMovement.STOPPED.name) else it }
        }
        val lift = routeLift(points)
        assertTrue("the stop rose ${lift[70] - lift[50]}", abs(lift[70] - lift[50]) < 0.2f)
        // About the 4 m climbed, 3.3 once the smoothing lends the stop part of the climb's last metre;
        // with the drift counted it would read 7.2.
        assertTrue("the walk ended ${lift.last()} up", lift.last() in 2.5f..5f)
    }

    /** Across a pause the heights are two places: the smoothing does not ramp the one into the other. */
    @Test
    fun aPauseIsNotSmoothedIntoAClimb() {
        val points = List(40) { fix(180f) } + List(40) { index -> fix(200f).copy(segmentStart = index == 0) }
        val lift = routeLift(points)
        assertEquals(0f, lift[39], 1e-4f)
        assertEquals(20f, lift[40], 1e-4f)
    }

    /** The eye stands behind the middle, the way the camera looks from, and over it by the line of sight. */
    @Test
    fun theEyeStandsBehindTheMiddle() {
        val north = TiltCamera(0.5, 0.5, 1e6, 0f, 30f, Size(1000f, 2000f), 2f, 0f)
        assertEquals(0.5, north.eyeX, 1e-12)
        assertEquals(0.5 + north.distance * north.sinTilt / 1e6, north.eyeY, 1e-12)
        assertEquals(north.distance * 0.5f / 2f, north.eyeM, 1e-2f)
        val east = TiltCamera(0.5, 0.5, 1e6, 90f, 30f, Size(1000f, 2000f), 2f, 0f)
        assertTrue(east.eyeX < 0.5)
        assertEquals(0.5, east.eyeY, 1e-9)
    }

    @Test
    fun aWalkWithABarometerIgnoresTheReceiversHeights() {
        val points = List(40) { fix(barometer = 300f, gps = 150.0 + it * 5) }
        assertTrue(routeLift(points).all { abs(it) < 1e-4f })
    }

    @Test
    fun aWalkWithNoHeightsAtAllLiesFlat() {
        val points = List(10) { fix(barometer = null, gps = null) }
        assertTrue(routeLift(points).all { it == 0f })
    }

    @Test
    fun aRunningMedianDropsALoneOutlier() {
        val values = listOf(1.0, 1.0, 9.0, 1.0, 1.0)
        assertEquals(listOf(1.0, 1.0, 1.0, 1.0, 1.0), runningMedian(values, 3))
    }
}

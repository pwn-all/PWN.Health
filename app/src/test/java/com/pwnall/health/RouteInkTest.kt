package com.pwnall.health

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The line's colour and width along a walk: each movement's own away from a change, faded between
 * the two over the ground around it, never stepping back, and legible on the ground at every step.
 */
class RouteInkTest {
    /** [count] fixes of [movement] eastward along the equator, about 2.2 m apart, from [start]. */
    private fun stretch(count: Int, movement: RouteMovement, start: Int = 0) = List(count) {
        TrackPointEntity(
            trackId = 1,
            timestamp = 0,
            lat = 0.0,
            lon = (start + it) * 0.00002,
            altitudeM = null,
            accuracyM = 5f,
            speedMps = 1.4f,
            movementType = movement.name,
            provider = "gps",
            accepted = true,
        )
    }

    private fun ink(points: List<TrackPointEntity>, style: MapStyle = DAY_MAP) =
        routeInk(points, projectRoute(points), style)

    /** Every channel within one of [expected]'s: Oklab there and back rounds a channel at most by one. */
    private fun assertInk(expected: Color, argb: Int) {
        val want = expected.toArgb()
        for (shift in 0 until 32 step 8) {
            val channel = abs((want ushr shift and 0xFF) - (argb ushr shift and 0xFF))
            assertTrue("${Integer.toHexString(argb)} against ${Integer.toHexString(want)}", channel <= 1)
        }
    }

    /**
     * Each part of a walk between pauses is inked by what was told in it alone: a part told nothing
     * is the unknown grey, not the movement of the part before or after the pause.
     */
    @Test
    fun aPartToldNothingIsGreyWhicheverSideOfAPauseTheMovementIs() {
        fun resumed(part: List<TrackPointEntity>) =
            part.mapIndexed { index, fix -> if (index == 0) fix.copy(segmentStart = true) else fix }
        val ridden = stretch(50, RouteMovement.UNKNOWN) + resumed(stretch(50, RouteMovement.VEHICLE, start = 50))
        val first = ink(ridden)
        assertInk(DAY_MAP.unknown, first.colors.first())
        assertInk(DAY_MAP.vehicle, first.colors.last())
        val walked = stretch(50, RouteMovement.WALKING) + resumed(stretch(50, RouteMovement.UNKNOWN, start = 50))
        val second = ink(walked)
        assertInk(DAY_MAP.walk, second.colors.first())
        assertInk(DAY_MAP.unknown, second.colors.last())
    }

    /** A restored backup's fix at no place on Earth is left off the line, and the line drawn without it. */
    @Test
    fun aFixAtNoPlaceOnEarthIsLeftOffTheLine() {
        val points = stretch(40, RouteMovement.WALKING).toMutableList()
        points[10] = points[10].copy(lon = 1e308)
        points[20] = points[20].copy(lat = Double.NaN)
        val drawn = drawnRoute(points, DAY_MAP)
        assertEquals(38, drawn.points.size)
        assertTrue(drawn.route.all { it.isFinite() })
        assertInk(DAY_MAP.walk, drawn.ink.colors.last())
    }

    @Test
    fun aWalkBreakingIntoARunFadesFromOneToTheOtherAndNeverBack() {
        val points = stretch(100, RouteMovement.WALKING) + stretch(100, RouteMovement.RUNNING, start = 100)
        val ink = ink(points)
        assertInk(DAY_MAP.walk, ink.colors.first())
        assertInk(DAY_MAP.run, ink.colors.last())
        assertEquals(3f, ink.widths.first())
        assertEquals(5f, ink.widths.last())
        assertEquals("never narrows on the way", ink.widths.sorted(), ink.widths.toList())
        // Centred on the change rather than dragged after it, and spread over tens of metres.
        assertEquals(4f, ink.widths[100], 0.25f)
        val fading = ink.widths.count { it > 3f && it < 5f }
        assertTrue("$fading fixes of fade", fading in 30..120)
        // The green falls all the way, so the colour too moves only one way.
        val green = ink.colors.map { it shr 8 and 0xFF }
        assertEquals(green.sortedDescending(), green)
    }

    @Test
    fun aStopOrAStretchNotYetToldLeavesTheLineTheColourAroundIt() {
        val still = stretch(40, RouteMovement.STOPPED, start = 30).map { it.copy(lon = 30 * 0.00002) }
        val points = stretch(30, RouteMovement.WALKING) + still + stretch(30, RouteMovement.WALKING, start = 31) +
            stretch(10, RouteMovement.UNKNOWN, start = 61) + stretch(30, RouteMovement.WALKING, start = 71)
        val ink = ink(points)
        ink.colors.forEach { assertInk(DAY_MAP.walk, it) }
        ink.widths.forEach { assertEquals(3f, it) }
    }

    @Test
    fun everyStepOfEveryFadeClearsThreeToOneOnTheGround() {
        val points = stretch(60, RouteMovement.WALKING) +
            stretch(60, RouteMovement.RUNNING, start = 60) +
            stretch(60, RouteMovement.VEHICLE, start = 120) +
            stretch(60, RouteMovement.WALKING, start = 180) +
            stretch(60, RouteMovement.UNKNOWN, start = 240)
        for (style in listOf(DAY_MAP, NIGHT_MAP)) {
            // The casing laid under the line, the paper between the dots, and a town where the map is
            // drawn in fills: what the line is ever drawn straight on.
            ink(points, style).colors.forEach { argb ->
                for (ground in listOf(style.land, style.dots.paper, style.town)) {
                    val ratio = contrastRatio(Color(argb), ground)
                    assertTrue("${Integer.toHexString(argb)} on $ground: $ratio < 3", ratio >= 3f)
                }
            }
        }
    }

    /**
     * After a pause the line starts afresh in the movement after it, even where the fix that starts
     * it is one the classifier has not told yet: the walk before the pause does not bleed into it.
     */
    @Test
    fun aPauseStartingOnAnUntoldFixStartsInTheMovementAfterIt() {
        val after = stretch(3, RouteMovement.UNKNOWN, start = 100) + stretch(50, RouteMovement.RUNNING, start = 103)
        val points = stretch(100, RouteMovement.WALKING) + after.mapIndexed { index, fix ->
            if (index == 0) fix.copy(segmentStart = true) else fix
        }
        val ink = ink(points)
        assertInk(DAY_MAP.run, ink.colors[100])
        assertEquals(5f, ink.widths[100])
        assertInk(DAY_MAP.walk, ink.colors[99])
    }

    @Test
    fun aLineWithNoMovementToldIsTheUndecidedGrey() {
        ink(stretch(20, RouteMovement.UNKNOWN)).colors.forEach { assertInk(DAY_MAP.unknown, it) }
    }

    @Test
    fun noFixesNoInk() {
        assertEquals(0, ink(emptyList()).colors.size)
    }
}

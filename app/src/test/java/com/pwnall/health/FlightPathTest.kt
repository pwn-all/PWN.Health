package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The flight over a walk: from its first fix to its last, looking the way it went, with no jerk on the way. */
class FlightPathTest {
    private val degree = 111_195.0

    private fun fix(secondsIn: Long, metresNorth: Double, metresEast: Double) = TrackPointEntity(
        trackId = 1,
        timestamp = secondsIn * 1_000,
        lat = metresNorth / degree,
        lon = metresEast / degree,
        altitudeM = null,
        accuracyM = 5f,
        speedMps = null,
        movementType = RouteMovement.WALKING.name,
        provider = "gps",
        accepted = true,
    )

    /** A kilometre north, then one west. */
    private val corner = (0L..100L).map { fix(it, it * 10.0, 0.0) } +
        (101L..200L).map { fix(it, 1_000.0, (100 - it) * 10.0) }

    @Test
    fun itRunsFromTheStartToTheEndAtOnePace() {
        val path = checkNotNull(flightPath(corner))
        assertEquals(2_000.0, path.metres, 5.0)
        assertEquals(FLIGHT_STEPS, path.x.size)
        assertEquals(0L, path.time.first())
        assertEquals(200_000L, path.time.last())
        assertEquals(100_000.0, path.time[FLIGHT_STEPS / 2].toDouble(), 2_000.0)
        assertEquals(projectRoute(corner).first(), path.x.first(), 1e-12)
        assertEquals(projectRoute(corner).last(), path.y.last(), 1e-12)
    }

    @Test
    fun theCameraLooksTheWayTheWalkWentAndTurnsWithoutAJerk() {
        val heading = checkNotNull(flightPath(corner)).heading
        assertEquals(0.0, heading.first(), 1.0)
        // West, reached the short way over north rather than most of the way round over the south.
        assertEquals(-90.0, heading.last(), 1.0)
        assertTrue(heading.zipWithNext { from, to -> kotlin.math.abs(to - from) }.max() < 10.0)
    }

    @Test
    fun aWalkThatWentNowhereIsNotFlown() {
        assertNull(flightPath(emptyList()))
        assertNull(flightPath(List(50) { fix(it.toLong(), 0.0, 0.0) }))
        assertNull(flightPath(listOf(fix(0, 0.0, 0.0), fix(60, FLIGHT_LEAST_M / 2, 0.0))))
        // Two fixes far apart are still a line to fly along.
        assertNotNull(flightPath(listOf(fix(0, 0.0, 0.0), fix(600, 900.0, 0.0))))
    }
}

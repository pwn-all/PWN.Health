package com.pwnall.health

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

class RouteGroundTest {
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

    /** Where a walk round a 200 m square is after [along] metres, east and north. */
    private fun aroundSquare(along: Double): Pair<Double, Double> {
        val s = along.mod(800.0)
        return when {
            s < 200 -> s to 0.0
            s < 400 -> 200.0 to s - 200
            s < 600 -> 600 - s to 200.0
            else -> 0.0 to 800 - s
        }
    }

    /**
     * Twice round a loop with a hill on it, while the weather lowers the pressure six metres' worth:
     * without the drift taken out, the second lap stands three metres over the first.
     */
    @Test
    fun aLoopWalkedTwiceIsDrawnAtOneHeight() {
        val step = 2.0
        val speed = 1.25
        val lap = (800 / speed / step).toInt()
        val total = lap * 2
        val points = List(total) { index ->
            val along = index * step * speed
            val (east, north) = aroundSquare(along)
            val ground = 10 * sin(2 * PI * along / 800)
            val weather = 6.0 * index / total
            fix(east, north, index * step, 200 + ground + weather)
        }
        val lift = routeLift(points)
        // Away from the ends, where the smoothing reaches past the walk.
        val gaps = (40 until lap - 40).map { abs(lift[it] - lift[it + lap]) }
        assertTrue("the laps stand ${gaps.max()} m apart", gaps.max() < 0.7f)
        val firstLap = lift.copyOfRange(40, lap - 40)
        assertTrue("the hill keeps its height", (firstLap.max() - firstLap.min()) in 17f..21f)
    }

    /**
     * A pause in the recording, a ride two kilometres up the valley and a hundred metres up the hill,
     * and the walk taken up again standing still: the climb in the pause is the walk's, not the
     * barometer's drift while it stood.
     */
    @Test
    fun aClimbInAPauseStaysWhenTheWalkResumesStandingStill() {
        val before = List(60) { fix(it * 1.25, 0.0, it.toDouble(), 180.0) }
        val after = List(60) { index ->
            fix(2_000.0 + index * 1.25, 0.0, 660.0 + index, 280.0).let {
                when {
                    index == 0 -> it.copy(segmentStart = true, movementType = RouteMovement.STOPPED.name)
                    index < 10 -> it.copy(movementType = RouteMovement.STOPPED.name)
                    else -> it
                }
            }
        }
        val lift = routeLift(before + after)
        assertEquals(100f, lift.last(), 1f)
    }

    /** Fixes ten seconds apart, and a rise of a minute and a half: the smoothing leaves the rise standing. */
    @Test
    fun aShortRiseOnSparseFixesOutlastsTheSmoothing() {
        val points = List(60) { index ->
            fix(index * 12.5, 0.0, index * 10.0, if (index in 25..33) 115.0 else 100.0)
        }
        val lift = routeLift(points)
        assertTrue("the rise is ${lift.max()} m", lift.max() > 12f)
    }

    /**
     * The second lap of a loop without a barometer reading — a gap holds the last height — is not a
     * second reading of the same spots: no drift is made of it, but for the lap's own ends meeting.
     */
    @Test
    fun aLapWithoutReadingsMakesNoDrift() {
        val lap = 320
        val points = List(lap * 2) { index ->
            val (east, north) = aroundSquare(index * 2.5)
            val height = if (index < lap) 200 + 10 * sin(2 * PI * index / lap) else null
            fix(east, north, index * 2.0, height)
        }
        val route = projectRoute(points)
        val drift = routeDrift(points, route, routeLift(points))
        assertTrue("drift ${drift.maxOf { abs(it) }} m", drift.all { abs(it) < 0.3 })
    }

    /**
     * No barometer, and the receiver gives a height over the sea for most fixes but over the ellipsoid,
     * 47 m higher here, for a stretch: the stretch is a gap in the readings, not a 47 m climb.
     */
    @Test
    fun aStretchOnTheOtherDatumIsNoClimb() {
        val points = List(300) { index ->
            val other = index in 120..160
            fix(index * 1.25, 0.0, index.toDouble(), null).copy(
                altitudeM = if (other) 247.0 else 200.0,
                altitudeMsl = !other,
            )
        }
        val lift = routeLift(points)
        assertTrue("climbs ${lift.max()} m", lift.all { abs(it) < 0.5f })
    }

    /** Five minutes stood still, the receiver wandering a few metres: no ground walked, none laid. */
    @Test
    fun aWalkerStandingStillLaysNoGround() {
        val points = List(150) { index ->
            val east = ((index * 7_919) % 11 - 5).toDouble()
            val north = ((index * 6_007) % 11 - 5).toDouble()
            fix(east, north, index * 2.0, 400.0 + (index % 3) * 0.2).let {
                if (index < 8) it else it.copy(movementType = RouteMovement.STOPPED.name)
            }
        }
        val route = projectRoute(points)
        assertNull(routeDetail(points, route, routeLift(points), FloatArray(points.size), barometric = true))
    }

    /**
     * The barometer is pinned to the receiver at the first fix that has an altitude: the fixes before
     * hold the standard atmosphere's height, 60 m off. Worked from each fix's pressure, a level walk
     * stays level across the pin.
     */
    @Test
    fun aLatePinOfTheBarometerIsNoClimb() {
        val points = List(200) { index ->
            val pressure = 1_000f
            val pin = if (index < 50) 0.0 else 60.0
            fix(index * 1.25, 0.0, index * 2.0, standardAltitude(pressure) + pin).copy(pressureHpa = pressure)
        }
        val lift = routeLift(points)
        assertTrue("climbs ${lift.max()} m", lift.all { abs(it) < 0.5f })
    }

    /** A car's steady fifty-metre strides, climbing: its way, laid into the ground, not gaps. */
    @Test
    fun aDriveUphillIsLaidDown() {
        val points = List(200) { index -> fix(index * 50.0, 0.0, index * 2.0, 100.0 + index * 0.5) }
        val route = projectRoute(points)
        val lift = FloatArray(points.size) { it * 0.5f }
        assertTrue(routeDetail(points, route, lift, FloatArray(points.size), barometric = true) != null)
    }

    /**
     * No barometer; one receiver reading 500 m out, then twenty fixes with none: held through the gap,
     * the bad reading would fill the median's window. It is one reading among the good ones.
     */
    @Test
    fun aBadReadingBeforeAGapIsOneReading() {
        val points = List(120) { index ->
            val gps = when (index) {
                50 -> 680.0
                in 51..70 -> null
                else -> 180.0
            }
            fix(index * 1.25, 0.0, index * 2.0, null).copy(altitudeM = gps)
        }
        val lift = routeLift(points)
        assertTrue("climbs ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /**
     * Two level walks a pause apart, the second five kilometres on and a hundred metres up: each is laid
     * level, the median of one never reaching into the other.
     */
    @Test
    fun twoPartsAPauseApartAreEachLaidLevel() {
        val first = List(120) { fix(it * 3.0, 0.0, it * 2.0, 200.0) }
        val second = List(100) { index ->
            fix(5_000.0 + index * 3.0, 0.0, 900.0 + index * 2.0, 300.0).let {
                if (index == 0) it.copy(segmentStart = true) else it
            }
        }
        val points = first + second
        val route = projectRoute(points)
        val detail =
            checkNotNull(routeDetail(points, route, routeLift(points), FloatArray(points.size), barometric = true))
        fun spread(range: IntRange) = range.map { detail.at(route[it * 2], route[it * 2 + 1]) }.let {
            it.max() -
                it.min()
        }
        assertTrue("the first part spreads ${spread(10..110)} m", spread(10..110) < 3f)
        assertTrue("the second part spreads ${spread(130..210)} m", spread(130..210) < 3f)
    }

    /** The barometer's first reading comes a minute in: the climb before it, by the receiver, is kept. */
    @Test
    fun theClimbBeforeTheBarometersFirstReadingIsKept() {
        val points = List(120) { index ->
            val ground = 100.0 + index * 0.25
            fix(index * 1.25, 0.0, index * 2.0, if (index < 30) null else ground).copy(altitudeM = ground)
        }
        val lift = routeLift(points)
        // Smoothing bends both ends of a ramp; between them it climbs as the ground does.
        assertEquals(20f, lift[100] - lift[20], 1f)
    }

    /**
     * After a pause the walk goes on 120 m higher, its first fixes without a height: they take the new
     * part's first reading, and the part starts level, not ramping up from the height before the pause.
     */
    @Test
    fun aPartStartingWithoutHeightsTakesItsOwnFirstReading() {
        val before = List(60) { fix(it * 1.25, 0.0, it * 2.0, 180.0) }
        val after = List(60) { index ->
            fix(3_000.0 + index * 1.25, 0.0, 600.0 + index * 2.0, if (index < 8) null else 300.0).let {
                if (index == 0) it.copy(segmentStart = true) else it
            }
        }
        val lift = routeLift(before + after)
        (60 until 120).forEach { assertEquals("fix $it", 120f, lift[it], 0.5f) }
    }

    /**
     * Out along a path, up a ramp and back over a footbridge five metres beside it and eight metres
     * higher: two heights over one spot, more than the weather moves in the minutes between. The way
     * back stays eight metres up, not pulled down as if the barometer had drifted.
     */
    @Test
    fun aFootbridgeOverTheWayOutIsNoDrift() {
        val out = List(120) { fix(it * 2.5, 0.0, it * 2.0, 200.0) }
        val ramp = List(120) { fix(300.0 + it * 2.5, 0.0, 240.0 + it * 2.0, 200.0 + it * 8.0 / 120) }
        val back = List(240) { fix(600.0 - it * 2.5, 5.0, 480.0 + it * 2.0, 208.0) }
        val lift = routeLift(out + ramp + back)
        assertEquals(8f, lift[360], 1f)
        assertEquals(8f, lift[460], 1f)
    }

    /** Eight fixes without a height, then one receiver reading 500 m out, then good ones: level throughout. */
    @Test
    fun aBadFirstReadingAfterAGapIsThrownOut() {
        val points = List(101) { index ->
            val gps = when {
                index < 8 -> null
                index == 8 -> 680.0
                else -> 180.0
            }
            fix(index * 1.25, 0.0, index * 2.0, null).copy(altitudeM = gps)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /** The receiver's last reading beside the barometer is 500 m out: the barometer's pin to it holds. */
    @Test
    fun oneBadReceiverReadingDoesNotMoveTheHandover() {
        val points = List(200) { index ->
            val gps = if (index == 99) 680.0 else 180.0
            fix(index * 1.25, 0.0, index * 2.0, if (index < 100) 180.0 else null).copy(altitudeM = gps)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /** Fixes every two seconds, a receiver height every fifth: a rise of a minute and a half still stands. */
    @Test
    fun aRiseReadSeldomOutlastsTheMedian() {
        val points = List(300) { index ->
            val height = if (index in 130..174) 195.0 else 180.0
            fix(index * 2.5, 0.0, index * 2.0, null).copy(altitudeM = if (index % 5 == 0) height else null)
        }
        val lift = routeLift(points)
        assertTrue("the rise is ${lift.max()} m", lift.max() > 12f)
    }

    /** The last fix's pressure is garbage: the walk's other heights keep their climb. */
    @Test
    fun aCorruptPressureDoesNotPinTheWalk() {
        val points = List(200) { index ->
            val pressure = if (index == 199) 1f else 1_000f - index * 0.03f
            fix(index * 1.25, 0.0, index * 2.0, standardAltitude(1_000f - index * 0.03f)).copy(pressureHpa = pressure)
        }
        val lift = routeLift(points)
        assertTrue("climbs ${lift[180]} m", lift[180] > 40f)
    }

    /**
     * Seven fixes 200 m apart, every other one without a height, each height on the relief: the fixes
     * that read nothing are no measurement, and the ground laid on the path stays the relief's.
     */
    @Test
    fun fixesWithoutHeightsAreNotSampledByTheMedian() {
        val heights = listOf(100.0, null, 140.0, null, 180.0, null, 220.0)
        val points = heights.mapIndexed { index, height ->
            fix(index * 201.0, 0.0, index * 20.0, null).copy(altitudeM = height)
        }
        val route = projectRoute(points)
        val floors = FloatArray(points.size) { it * 20f }
        // A fix without a height holds the height before it, 20 m under the relief there.
        val lift = FloatArray(points.size) { (it - it % 2) * 20f }
        val detail = checkNotNull(routeDetail(points, route, lift, floors, barometric = false))
        (0 until points.size step 2).forEach { index ->
            val at = detail.at(route[index * 2], route[index * 2 + 1])
            assertTrue("fix $index lifted $at m", abs(at) < 1f)
        }
    }

    /**
     * The receiver alone for a minute, then the barometer, pinned to a receiver reading on the other
     * datum 45 m off: the minute before stands on the barometer's datum, with no cliff where it starts.
     */
    @Test
    fun theMinuteBeforeTheBarometerStandsOnItsDatum() {
        val points = List(200) { index ->
            fix(
                index * 1.25,
                0.0,
                index * 2.0,
                if (index <
                    30
                ) {
                    null
                } else {
                    225.0
                },
            ).copy(altitudeM = 180.0)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /** A first part without heights, then after a pause one bad reading and good ones: level throughout. */
    @Test
    fun aPartWithoutHeightsTakesTheFirstGoodHeight() {
        val first = List(50) { fix(it * 1.25, 0.0, it * 2.0, null) }
        val second = List(100) { index ->
            fix(2_000.0 + index * 1.25, 0.0, 300.0 + index * 2.0, null)
                .copy(altitudeM = if (index == 0) 680.0 else 180.0, segmentStart = index == 0)
        }
        val lift = routeLift(first + second)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /**
     * The barometer and an ellipsoid receiver for the first hundred fixes, then the receiver alone on
     * the sea's datum, 45 m lower for the same ground: never read side by side, the two are joined
     * where the barometer stops, not taken for one datum.
     */
    @Test
    fun aReceiverNeverBesideTheBarometerIsJoinedWhereItStops() {
        val points = List(260) { index ->
            val sea = index >= 100
            fix(index * 1.25, 0.0, index * 2.0, if (sea) null else 225.0)
                .copy(altitudeM = if (sea) 180.0 else 225.0, altitudeMsl = sea)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /** A height read every fifth fix of a kilometre and a half: the walk is laid, its way the whole way. */
    @Test
    fun heightsReadSeldomStillLayTheWalk() {
        val points = List(600) { index ->
            fix(index * 2.5, 0.0, index * 2.0, null).copy(
                altitudeM = if (index % 5 ==
                    0
                ) {
                    180.0 + index * 0.05
                } else {
                    null
                },
            )
        }
        val route = projectRoute(points)
        assertTrue(routeDetail(points, route, routeLift(points), FloatArray(points.size), barometric = false) != null)
    }

    /** As before, the receiver's first reading after the barometer stops 500 m out: still level. */
    @Test
    fun oneBadReadingAtAJoinDoesNotShiftTheRest() {
        val points = List(260) { index ->
            val sea = index >= 100
            val gps = when {
                index == 100 -> 680.0
                sea -> 180.0
                else -> 225.0
            }
            fix(index * 1.25, 0.0, index * 2.0, if (sea) null else 225.0).copy(altitudeM = gps, altitudeMsl = sea)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /**
     * Climbing steadily through the join: the barometer reads the first hundred fixes, the receiver the
     * rest on a datum 30 m lower, never side by side. The climb goes on through the join, not flattened.
     */
    @Test
    fun aClimbGoesOnThroughAJoinBetweenTheInstruments() {
        val points = List(260) { index ->
            val ground = 200.0 + 0.5 * index
            fix(index * 1.25, 0.0, index * 2.0, if (index < 100) ground else null)
                .copy(altitudeM = if (index < 100) null else ground - 30)
        }
        val lift = routeLift(points)
        assertEquals(75f, lift[180] - lift[30], 2f)
    }

    /**
     * The barometer climbs to 249.5 m, the walk pauses an hour where it is, and goes on with the receiver
     * alone on a datum 30 m lower: joined across the pause at the two ends, not by an hour of the climb.
     */
    @Test
    fun aJoinAcrossAPauseIsMadeAtTheEnds() {
        val before = List(100) { fix(it * 1.25, 0.0, it * 2.0, 200.0 + 0.5 * it) }
        val after = List(100) { index ->
            fix(125.0 + index * 1.25, 0.0, 3_800.0 + index * 2.0, null).copy(
                altitudeM = 219.5,
                segmentStart =
                index == 0,
            )
        }
        val lift = routeLift(before + after)
        assertEquals(lift[90], lift[150], 10f)
    }

    /**
     * The receiver, then the barometer drifting 10 m over a level stretch, then the receiver again, never
     * read side by side: the second join is made where the barometer stops, with no 10 m step there.
     */
    @Test
    fun eachJoinIsMadeWhereTheInstrumentsMeet() {
        val points = List(200) { index ->
            val barometer = if (index in 30 until 130) 225.0 + (index - 30) * 0.1 else null
            fix(index * 1.25, 0.0, index * 2.0, barometer).copy(altitudeM = if (barometer == null) 180.0 else null)
        }
        val lift = routeLift(points)
        assertEquals(lift[125], lift[135], 1.5f)
    }

    /**
     * The barometer alone, a pause, a first fix after it with no height at all, then the receiver
     * alone: worked out, not thrown — the join looks for the barometer in the part it last read.
     */
    @Test
    fun aJoinAfterAPauseAndAFixWithoutAHeightDoesNotThrow() {
        val before = List(50) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val after = List(50) { index ->
            fix(1_000.0 + index * 1.25, 0.0, 600.0 + index * 2.0, null)
                .copy(altitudeM = if (index == 0) null else 180.0, segmentStart = index == 0)
        }
        val lift = routeLift(before + after)
        assertTrue(lift.all { it.isFinite() })
    }

    /** One pair of the two instruments, its receiver reading 500 m out: no pair to trust, the walk stays level. */
    @Test
    fun oneOutlyingPairIsNoMeasure() {
        val points = List(200) { index ->
            val barometer = if (index < 100) 225.0 else null
            val gps = when {
                index == 99 -> 680.0
                index < 99 -> null
                else -> 180.0
            }
            fix(index * 1.25, 0.0, index * 2.0, barometer).copy(altitudeM = gps)
        }
        val lift = routeLift(points)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 2f })
    }

    /**
     * Forty receiver fixes at 100 m, a pause, then seven at 180 m and the barometer at 225 m, never side
     * by side: the part after the pause is joined from its own receiver fixes and stays level.
     */
    @Test
    fun anOpeningJoinStaysInItsPart() {
        val before = List(40) { fix(it * 12.5, 0.0, it * 10.0, null).copy(altitudeM = 100.0) }
        val after = List(60) { index ->
            fix(5_000.0 + index * 12.5, 0.0, 2_000.0 + index * 10.0, if (index < 7) null else 225.0)
                .copy(altitudeM = if (index < 7) 180.0 else null, segmentStart = index == 0)
        }
        val lift = routeLift(before + after)
        val part = (40 until 100).map { lift[it] }
        assertTrue("the part spans ${part.max() - part.min()} m", part.max() - part.min() < 2f)
    }

    /**
     * The barometer alone at 225 m; a pause and a climb of 100 m; then forty receiver fixes at 280 m and
     * three hundred pairs of both, the barometer at 325 m: the part after the pause takes its datum from
     * its own pairs, and is level.
     */
    @Test
    fun aPartBeginningOnTheReceiverTakesItsOwnDatum() {
        val before = List(100) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val after = List(340) { index ->
            fix(2_000.0 + index * 1.25, 0.0, 1_000.0 + index * 2.0, if (index < 40) null else 325.0)
                .copy(altitudeM = 280.0, segmentStart = index == 0)
        }
        val lift = routeLift(before + after)
        val part = (100 until 440).map { lift[it] }
        assertTrue("the part spans ${part.max() - part.min()} m", part.max() - part.min() < 2f)
    }

    /** Twenty receiver heights twenty seconds apart, the last 500 m out: thrown out at the end as anywhere. */
    @Test
    fun aLastReadingFarOutIsThrownOut() {
        val points = List(21) { index ->
            fix(index * 25.0, 0.0, index * 20.0, null).copy(altitudeM = if (index == 20) 680.0 else 180.0)
        }
        val lift = routeLift(points)
        assertTrue("climbs ${lift.max()} m", lift.all { abs(it) < 1f })
    }

    /**
     * A minute of both instruments 45 m apart, a pause of ten minutes, ten pairs 55 m apart as the
     * barometer has drifted, then the receiver alone: joined by the fresh pairs, not the old ones — no 10 m step.
     */
    @Test
    fun oldPairsGiveWayToFreshOnes() {
        val first = List(31) { fix(it * 1.25, 0.0, it * 2.0, 225.0).copy(altitudeM = 180.0) }
        val later = List(70) { index ->
            fix(40.0 + index * 1.25, 0.0, 660.0 + index * 2.0, if (index < 10) 235.0 else null)
                .copy(altitudeM = 180.0, segmentStart = index == 0)
        }
        val lift = routeLift(first + later)
        val after = (31 until 101).map { lift[it] }
        assertTrue("the second stretch spans ${after.max() - after.min()} m", after.max() - after.min() < 2f)
    }

    /**
     * The along-the-way median gives each reading the way halfway to its neighbours: a walk and the same
     * walk backwards agree.
     */
    @Test
    fun theWayIsSharedHalfwayBetweenReadings() {
        val forward =
            alongMedian(
                doubleArrayOf(0.0, 0.0, 0.0, 3.0, 3.0, 3.0),
                doubleArrayOf(0.0, 20.0, 40.0, 60.0, 80.0, 88.0),
                1_000.0,
            )
        val backward =
            alongMedian(
                doubleArrayOf(3.0, 3.0, 3.0, 0.0, 0.0, 0.0),
                doubleArrayOf(0.0, 8.0, 28.0, 48.0, 68.0, 88.0),
                1_000.0,
            )
        assertEquals(forward[0], backward[0], 0.0)
        assertEquals(0.0, forward[0], 0.0)
    }

    /**
     * The barometer climbs for five minutes, falls silent, reads four level heights ten minutes later,
     * then the receiver alone on level ground: the join's line is drawn through the four, not the old
     * climb ten minutes before them.
     */
    @Test
    fun aJoinsLineStopsAtAGapInItsReadings() {
        val climb = List(31) { fix(it * 12.5, 0.0, it * 10.0, 195.0 + it).copy(altitudeM = null) }
        val silent =
            List(59) { index -> fix(390.0 + index * 12.5, 0.0, 310.0 + index * 10.0, null).copy(altitudeM = null) }
        val level =
            List(4) { index -> fix(1_130.0 + index * 12.5, 0.0, 900.0 + index * 10.0, 225.0).copy(altitudeM = null) }
        val receiver =
            List(60) { index -> fix(1_180.0 + index * 12.5, 0.0, 940.0 + index * 10.0, null).copy(altitudeM = 180.0) }
        val lift = routeLift(climb + silent + level + receiver)
        assertEquals(lift[92], lift[140], 3f)
    }

    /**
     * The barometer alone at 225 m; a pause and a climb of 100 m; then the receiver at 280 m and, later in
     * the same part, the barometer alone at 325 m: the part is joined to its own barometer, and is level.
     */
    @Test
    fun aPartIsJoinedToItsOwnBarometer() {
        val before = List(50) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val after = List(100) { index ->
            fix(2_000.0 + index * 1.25, 0.0, 1_000.0 + index * 2.0, if (index < 40) null else 325.0)
                .copy(altitudeM = if (index < 40) 280.0 else null, segmentStart = index == 0)
        }
        val lift = routeLift(before + after)
        val part = (50 until 150).map { lift[it] }
        assertTrue("the part spans ${part.max() - part.min()} m", part.max() - part.min() < 2f)
    }

    @Test
    fun aWalkThatNeverComesBackKeepsItsHeights() {
        val points = List(600) { index -> fix(index * 2.5, 0.0, index * 2.0, 200.0 + index * 0.01) }
        val route = projectRoute(points)
        val drift = routeDrift(points, route, FloatArray(points.size) { it * 0.01f })
        assertTrue(drift.all { it == 0.0 })
    }

    @Test
    fun aHumpStaysNearThePathAndAHillsideReachesFarFromIt() {
        val count = 500
        val points = List(count) { index -> fix(index * 2.0, 0.0, index * 1.6, 0.0) }
        val route = projectRoute(points)
        val flat = FloatArray(count)
        val metresPerUnit = 1 / mapUnitsFor(1.0, route[1])
        fun north(index: Int, metres: Double) = route[index * 2 + 1] - metres / metresPerUnit

        // A hump five metres high and some eighty metres long: about as short as the barometer's
        // smoothed heights still show one.
        val hump = FloatArray(count) { (5 * exp(-((it * 2.0 - 500) / 57).let { d -> d * d })).toFloat() }
        val humpDetail = checkNotNull(routeDetail(points, route, hump, flat, barometric = true))
        val top = humpDetail.at(route[250 * 2], route[250 * 2 + 1])
        assertTrue("the hump on the path is $top m", top in 3.5f..5.5f)
        val aside = humpDetail.at(route[250 * 2], north(250, 200.0))
        assertTrue("200 m off the path the hump is $aside m", abs(aside) < 0.3f)

        // Ten metres up over the kilometre: a hillside, which goes on beside the path.
        val ramp = FloatArray(count) { (it * 0.02).toFloat() }
        val rampDetail = checkNotNull(routeDetail(points, route, ramp, flat, barometric = true))
        val onPath = rampDetail.at(route[450 * 2], route[450 * 2 + 1])
        val beside = rampDetail.at(route[450 * 2], north(450, 200.0))
        assertTrue("the hillside is $onPath m on the path", onPath in 3f..5.5f)
        assertTrue("and $beside m 200 m beside it", beside > onPath * 0.6f)
        assertEquals(0f, rampDetail.at(route[0] - 1.0, route[1]), 0f)
    }

    /**
     * Raised, the walk's climb is raised and the relief's error is not: a walk that climbed 10 m where
     * the relief rises 40 m, its climb raised eight times, is drawn climbing about 80 m — not the
     * relief's 40 less seven times the 30 it overstates, a descent of 170.
     */
    @Test
    fun aRaisedClimbIsTheWalksOwnNotTheReliefsError() {
        val count = 500
        val points = List(count) { index -> fix(index * 2.0, 0.0, index * 1.6, 0.0) }
        val route = projectRoute(points)
        val lift = FloatArray(count) { it * 10f / count }
        val floors = FloatArray(count) { 300 + it * 40f / count }
        val offset = checkNotNull(routeDetail(points, route, lift, floors, barometric = true))
        val climb = checkNotNull(routeDetail(points, route, lift, FloatArray(count), barometric = true))
        fun drawn(index: Int): Float {
            val x = route[index * 2]
            val y = route[index * 2 + 1]
            return floors[index] + offset.at(x, y) + 7 * climb.at(x, y)
        }
        val rise = drawn(450) - drawn(50)
        assertTrue("drawn rising $rise m over 800 m", rise in 52f..76f)
    }

    /**
     * An hour stood on the top of a hump is one point of the way, not most of it: the hump stays a
     * hump beside the path instead of spreading into a hillside.
     */
    @Test
    fun aLongStopOnAHumpDoesNotSpreadIt() {
        val walk = List(500) { index -> fix(index * 2.0, 0.0, index * 1.6, 0.0) }
        val stop = List(600) { index ->
            fix(500.0, 0.0, 400.0 + index, 0.0).copy(movementType = RouteMovement.STOPPED.name)
        }
        val points = walk.take(250) + stop + walk.drop(250).map { it.copy(timestamp = it.timestamp + 600_000) }
        val route = projectRoute(points)
        val hump = FloatArray(points.size) { index ->
            val east = (route[index * 2] - route[0]) / mapUnitsFor(1.0, route[1])
            (5 * exp(-((east - 500) / 57).let { d -> d * d })).toFloat()
        }
        val detail = checkNotNull(routeDetail(points, route, hump, FloatArray(points.size), barometric = true))
        val metresPerUnit = 1 / mapUnitsFor(1.0, route[1])
        val aside = detail.at(route[250 * 2], route[250 * 2 + 1] - 200 / metresPerUnit)
        assertTrue("200 m off the path the hump is $aside m", abs(aside) < 0.5f)
    }

    /** A walk with no heights says nothing of the ground, and a height no ground has is no height. */
    @Test
    fun aWalkWithNoHeightsLaysNothingDown() {
        val none = List(500) { index -> fix(index * 2.0, 0.0, index * 1.6, null) }
        assertNull(walkGround(drawnRoute(none, DAY_MAP), relief = null))
        val absurd = List(500) { index -> fix(index * 2.0, 0.0, index * 1.6, if (index < 350) 0.0 else 1e38) }
        val drawn = drawnRoute(absurd, DAY_MAP)
        assertTrue(drawn.lift.all { it.isFinite() && abs(it) < 1f })
    }

    /** What the weather does while the walker stands still, routeLift has already held still: so does the drift. */
    @Test
    fun theDriftHoldsStillThroughAStop() {
        val step = 2.0
        val lap = (800 / 1.25 / step).toInt()
        val points = List(lap * 2) { index ->
            val (east, north) = aroundSquare(index * step * 1.25)
            val stopped = index in lap - 60 until lap
            fix(east, north, index * step, 200.0 + 4.0 * index / (lap * 2))
                .let { if (stopped) it.copy(movementType = RouteMovement.STOPPED.name) else it }
        }
        val drift = routeDrift(points, projectRoute(points), FloatArray(points.size) { 4f * it / (lap * 2) })
        assertTrue("the loop has drift to take out", drift.last() > 1.0)
        val held = (lap - 59 until lap).map { drift[it] - drift[lap - 60] }
        assertTrue("the drift moves ${held.maxOf { abs(it) }} m through the stop", held.all { abs(it) < 1e-9 })
    }

    /** What the relief already shows is not laid down a second time. */
    @Test
    fun aClimbTheReliefShowsAddsNothing() {
        val count = 300
        val points = List(count) { index -> fix(index * 3.0, 0.0, index * 2.4, 0.0) }
        val route = projectRoute(points)
        val climb = FloatArray(count) { it * 0.1f }
        val detail =
            checkNotNull(routeDetail(points, route, climb, FloatArray(count) { 400 + it * 0.1f }, barometric = true))
        assertTrue(detail.metres.all { abs(it) < 0.05f })
    }

    @Test
    fun aWalkTooShortToTellHasNoDetail() {
        val points = List(5) { index -> fix(index * 2.0, 0.0, index * 2.0, 0.0) }
        val route = projectRoute(points)
        assertNull(routeDetail(points, route, FloatArray(5) { it.toFloat() }, FloatArray(5), barometric = true))
    }

    @Test
    fun theScalesHalveDownToTheFinestAndStayBoundedOnAContinentalWalk() {
        val levels = detailLevels(870.0, 20.0)
        assertEquals(435.0, levels.first(), 1e-9)
        assertTrue(levels.zipWithNext().all { (a, b) -> b == a / 2 })
        assertTrue(levels.last() >= 20.0 && levels.last() / 2 < 20.0)
        val huge = detailLevels(4_000_000.0, 20.0)
        assertEquals(1, huge.size)
        val side = (4_000_000.0 + 8 * huge.first()) / (huge.first() / 2)
        assertTrue("$side texels a side", side <= 530)
    }

    @Test
    fun aPackedHeightReadsBackToWithinAStep() {
        val low = -12.5f
        val span = 80f
        listOf(-12.5f, 0f, 0.003f, 33.3f, 67.5f).forEach { metres ->
            assertEquals(metres, unpackHeight(packHeight(metres, low, span), low, span), span / 65_535f)
        }
        assertEquals(0xFF000000.toInt(), packHeight(-99f, low, span))
        assertEquals(0xFFFFFF00.toInt(), packHeight(999f, low, span))
    }

    @Test
    fun choleskySolvesASmallSystemAndRefusesASingularOne() {
        val solution = choleskySolve(arrayOf(doubleArrayOf(4.0, 2.0), doubleArrayOf(2.0, 3.0)), doubleArrayOf(2.0, 1.0))
        assertArrayEquals(doubleArrayOf(0.5, 0.0), solution, 1e-12)
        assertNull(choleskySolve(arrayOf(doubleArrayOf(1.0, 1.0), doubleArrayOf(1.0, 1.0)), doubleArrayOf(1.0, 1.0)))
    }

    @Test
    fun theMedianOfTheWayWeighsEachFixByItsStretch() {
        assertEquals(5.0, weightedMedian(doubleArrayOf(1.0, 5.0, 9.0), doubleArrayOf(1.0, 3.0, 1.0)), 0.0)
        assertEquals(9.0, weightedMedian(doubleArrayOf(1.0, 5.0, 9.0), doubleArrayOf(1.0, 1.0, 5.0)), 0.0)
    }
}

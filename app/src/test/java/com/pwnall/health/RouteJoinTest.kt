package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** Joins between the barometer and the receiver, and the along-the-way median, at their edges. */
class RouteJoinTest {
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

    /** A fix [east] metres from the origin, [seconds] in, the receiver alone reading [height] over the sea. */
    private fun receiver(east: Double, seconds: Double, height: Double) =
        fix(east, 0.0, seconds, null).copy(altitudeM = height, altitudeMsl = true)

    /** A fix [east] metres from the origin, [seconds] in, the barometer at 225 m and the receiver at 180 m. */
    private fun paired(east: Double, seconds: Double) =
        fix(east, 0.0, seconds, 225.0).copy(altitudeM = 180.0, altitudeMsl = true)

    /**
     * The window of the second reading starts a metre past the first, which is nearer to the first 19 m
     * of it than any other: the window is shared as the sampling shares it, and the median is 0 m.
     */
    @Test
    fun aReadingJustBeforeTheWindowKeepsItsShareOfIt() {
        val medians = alongMedian(doubleArrayOf(0.0, 10.0, 0.0, 10.0), doubleArrayOf(0.0, 40.0, 60.0, 100.0), 39.0)
        assertEquals(0.0, medians[1], 0.0)
    }

    /**
     * The barometer reads 225 m; the receiver then 150, 180, 180 and 180 m two seconds apart, falls silent
     * for a minute and reads 180 m on, all on level ground. Four readings are too few for a line, and the
     * bad first one does not tip the join: the walk stays level.
     */
    @Test
    fun fourReadingsAtAJoinAreTooFewForALine() {
        val barometer = List(100) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val first = listOf(150.0, 180.0, 180.0, 180.0).mapIndexed { index, height ->
            receiver(125.0 + index * 1.25, 200.0 + index * 2.0, height)
        }
        val silent = List(31) { fix(130.0 + it * 1.25, 0.0, 208.0 + it * 2.0, null) }
        val rest = List(100) {
            receiver(170.0 + it * 1.25, 272.0 + it * 2.0, 180.0)
        }
        val lift = routeLift(barometer + first + silent + rest)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(60).all { abs(it) < 3f })
    }

    /**
     * On level ground the barometer reads 200 m throughout; the receiver beside it reads 220 m for 40 s,
     * then 200 m for 20 s, then nothing for almost five minutes, then alone at 200 m. By then the pairs
     * 20 m apart have gone stale, and the receiver is joined by the ten pairs left: the walk stays level.
     */
    @Test
    fun aJoinForgetsPairsThatWentStaleUnderTheBarometerAlone() {
        val beside = List(31) { index ->
            val seconds = index * 2.0
            val gps = if (seconds <= 40.0) 220.0 else 200.0
            fix(index * 1.25, 0.0, seconds, 200.0).copy(altitudeM = gps, altitudeMsl = true)
        }
        val alone = List(141) { fix(40.0 + it * 1.25, 0.0, 62.0 + it * 2.0, 200.0) }
        val receiver = List(100) {
            receiver(220.0 + it * 1.25, 344.0 + it * 2.0, 200.0)
        }
        val lift = routeLift(beside + alone + receiver)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(50).all { abs(it) < 3f })
    }

    /** Five receiver fixes of one moment, a restored walk's, then the barometer: no slope, and no throw. */
    @Test
    fun readingsOfOneMomentGiveALevelJoin() {
        val moment = List(5) { receiver(it * 1.25, 0.0, 180.0) }
        val barometer = List(60) { fix(10.0 + it * 1.25, 0.0, 2.0 + it * 2.0, 225.0) }
        val lift = routeLift(moment + barometer)
        assertEquals(65, lift.size)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /**
     * A restored walk: thirty receiver readings of 180 m all of one moment, two more of 180 m, one of
     * 680 m, then the barometer at 225 m. The thirty are one reading, four moments give no slope, and
     * the receiver is joined at their median, 180 m: the walk stays level.
     */
    @Test
    fun readingsOfOneMomentDoNotHandTheirSlopeToAnother() {
        val moment = List(30) { receiver(it * 1.25, 0.0, 180.0) }
        val later = List(2) { receiver(40.0 + it * 1.25, 2.0 + it * 2.0, 180.0) }
        val outlier = receiver(44.0, 6.0, 680.0)
        val barometer = List(60) { fix(46.0 + it * 1.25, 0.0, 8.0 + it * 2.0, 225.0) }
        val lift = routeLift(moment + later + outlier + barometer)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(40).all { abs(it) < 3f })
    }

    /**
     * Three copies of 680 m at one moment, then 180 m at two more, then the barometer at 225 m: three
     * moments, the copies one of them, and the receiver is joined at 180 m, not at the copies' 680 m.
     */
    @Test
    fun copiesOfOneMomentDoNotOutvoteTheOthers() {
        val copies = List(3) { receiver(it * 1.25, 0.0, 680.0) }
        val later = List(2) { receiver(4.0 + it * 1.25, 2.0 + it * 2.0, 180.0) }
        val barometer = List(60) { fix(8.0 + it * 1.25, 0.0, 6.0 + it * 2.0, 225.0) }
        val lift = routeLift(copies + later + barometer)
        assertTrue("from ${lift[3]} to ${lift.last()} m", abs(lift.last() - lift[3]) < 3f)
    }

    /**
     * Five copies of one moment beside the barometer, the receiver 455 m off it, then the receiver alone
     * at 180 m: one moment is not five pairs, the opening is not set by it, and the walk does not fall.
     */
    @Test
    fun copiesOfOnePairAreOnePair() {
        val copies = List(5) { fix(it * 1.25, 0.0, 0.0, 225.0).copy(altitudeM = 680.0, altitudeMsl = true) }
        val barometer = List(60) { fix(8.0 + it * 1.25, 0.0, 2.0 + it * 2.0, 225.0) }
        val receiver = List(60) { receiver(90.0 + it * 1.25, 124.0 + it * 2.0, 180.0) }
        val lift = routeLift(copies + barometer + receiver)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(40).all { abs(it) < 3f })
    }

    /** Sixteen copies of one wrong reading of 680 m at one moment on a level walk at 180 m: one reading, no climb. */
    @Test
    fun copiesOfOneReadingDoNotOutvoteTheWalk() {
        val before = List(60) { receiver(it * 1.25, it * 2.0, 180.0) }
        val copies = List(16) { receiver(75.0 + it * 0.1, 120.0, 680.0) }
        val after = List(60) { receiver(80.0 + it * 1.25, 122.0 + it * 2.0, 180.0) }
        val lift = routeLift(before + copies + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /**
     * Both instruments read side by side, then the receiver alone for six minutes, then one stray barometer
     * reading 30 m off beside it, then the receiver alone again, all on level ground: the join that stood
     * is kept, and the walk does not step up.
     */
    @Test
    fun aStrayBarometerReadingDoesNotMoveTheJoin() {
        val beside = List(60) { paired(it * 1.25, it * 2.0) }
        val alone = List(180) { receiver(75.0 + it * 1.25, 120.0 + it * 2.0, 180.0) }
        val stray = fix(300.0, 0.0, 480.0, 255.0).copy(altitudeM = 180.0, altitudeMsl = true)
        val after = List(60) { receiver(301.0 + it * 1.25, 482.0 + it * 2.0, 180.0) }
        val lift = routeLift(beside + alone + stray + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(40).all { abs(it) < 3f })
    }

    /**
     * The barometer at 225 m, then five receiver readings a millisecond apart climbing a metre each, then
     * a minute and more later the receiver at 180 m: the five readings' line is not followed fifteen
     * seconds back to the barometer, and the walk does not leap kilometres.
     */
    @Test
    fun aLineOfMillisecondsIsNotFollowedForSeconds() {
        val barometer = List(30) { fix(it * 1.25, 0.0, 42.0 + it * 2.0, 225.0) }
        val burst = List(5) { receiver(40.0 + it * 0.1, 130.0 + it * 0.0015, 180.0 + it) }
        val later = List(30) { receiver(45.0 + it * 1.25, 200.0 + it * 2.0, 180.0) }
        val lift = routeLift(barometer + burst + later)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 10f })
    }

    /**
     * The barometer level at 225 m; then the receiver reads 180, 181, 182 and 183 m a millisecond apart,
     * once more 180 m twenty seconds later, and after a gap of over a minute 180 m on. The burst's slope
     * carried back to the join would put the receiver kilometres off; the plain median stands instead.
     */
    @Test
    fun aBurstsSlopeIsNotCarriedPastItsReadings() {
        val barometer = List(30) { fix(it * 1.25, 0.0, -58.0 + it * 2.0, 225.0) }
        val burst = listOf(10.0, 10.0015, 10.003, 10.0045).mapIndexed { at, seconds ->
            receiver(40.0 + at * 0.1, seconds, 180.0 + at)
        }
        val late = receiver(45.0, 30.0, 180.0)
        val later = List(30) { receiver(50.0 + it * 1.25, 100.0 + it * 2.0, 180.0) }
        val lift = routeLift(barometer + burst + late + later)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 10f })
    }

    /**
     * A restored walk with no barometer: a hundred readings over the sea climbing from 180 m to 205 m, and
     * a hundred and one copies of one reading over the ellipsoid at one moment. The datum is the one most
     * moments read, the sea's, and the climb is kept.
     */
    @Test
    fun theReceiversDatumIsCountedInMoments() {
        val climb = List(100) { receiver(it * 1.25, it * 2.0, 180.0 + it * 0.25) }
        val copies = List(101) { fix(130.0 + it * 0.01, 0.0, 202.0, null).copy(altitudeM = 230.0, altitudeMsl = false) }
        val lift = routeLift(climb + copies)
        assertTrue("climbed ${lift[99] - lift[0]} m", lift[99] - lift[0] > 15f)
    }

    /**
     * Both instruments read 225 and 180 m side by side; in the middle each moment holds a receiver-only
     * reading of 210 m and a pair read at the same time. A moment's readings stay together on one fix, and
     * the barometer, reading 225 m throughout, keeps the walk level.
     */
    @Test
    fun aMomentsReadingsStayAPair() {
        val before = List(60) { paired(it * 1.25, it * 2.0) }
        val middle = (0 until 20).flatMap {
            val seconds = 120.0 + it * 2.0
            listOf(
                receiver(75.0 + it * 1.25, seconds, 210.0),
                fix(75.0 + it * 1.25, 0.0, seconds, 225.0).copy(altitudeM = 210.0, altitudeMsl = true),
            )
        }
        val after = List(60) { paired(100.0 + it * 1.25, 160.0 + it * 2.0) }
        val lift = routeLift(before + middle + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /**
     * As before, but the stray barometer reading of 255 m comes alone, without the receiver's beside it:
     * one reading is no stretch of the barometer's, the join that stood holds, and the walk stays level.
     */
    @Test
    fun aStrayBarometerReadingAloneDoesNotMoveTheJoin() {
        val beside = List(60) { paired(it * 1.25, it * 2.0) }
        val alone = List(180) { receiver(75.0 + it * 1.25, 120.0 + it * 2.0, 180.0) }
        val stray = fix(300.0, 0.0, 480.0, 255.0)
        val after = List(60) { receiver(301.0 + it * 1.25, 482.0 + it * 2.0, 180.0) }
        val lift = routeLift(beside + alone + stray + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(40).all { abs(it) < 3f })
    }

    /**
     * As the burst before, with one spike of 680 m two seconds after it: the spike does not widen the
     * range the burst's line must stay within, and the walk does not drop hundreds of metres.
     */
    @Test
    fun aSpikeDoesNotLetABurstsSlopeThrough() {
        val barometer = List(30) { fix(it * 1.25, 0.0, -49.0 + it * 2.0, 225.0) }
        val burst = listOf(10.0, 10.0015, 10.003, 10.0045).mapIndexed { at, seconds ->
            receiver(40.0 + at * 0.1, seconds, 180.0 + at)
        }
        val spike = receiver(41.0, 12.0, 680.0)
        val later = List(30) { receiver(50.0 + it * 1.25, 100.0 + it * 2.0, 180.0) }
        val lift = routeLift(barometer + burst + spike + later)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(20).all { abs(it) < 10f })
    }

    /**
     * Pairs side by side, four barometer readings alone, six minutes of the receiver alone, one stray
     * barometer reading of 255 m alone, the receiver again: the receiver between ends the barometer's run,
     * the stray reading is one and not the fifth, and the walk stays level.
     */
    @Test
    fun theReceiverEndsTheBarometersRunAlone() {
        val beside = List(31) { paired(it * 1.25, it * 2.0) }
        val barometer = List(4) { fix(40.0 + it * 1.25, 0.0, 62.0 + it * 2.0, 225.0) }
        val alone = List(180) { receiver(45.0 + it * 1.25, 70.0 + it * 2.0, 180.0) }
        val stray = fix(300.0, 0.0, 430.0, 255.0)
        val after = List(60) { receiver(301.0 + it * 1.25, 432.0 + it * 2.0, 180.0) }
        val lift = routeLift(beside + barometer + alone + stray + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(40).all { abs(it) < 3f })
    }

    /**
     * Two fixes either side of the meridian opposite the walk's first fix: the line is not drawn round the
     * world between them, but the walk runs on — its totals and heights do not pause there.
     */
    @Test
    fun onlyTheDrawingBreaksAtTheMeridianOppositeTheStart() {
        val start = fix(0.0, 0.0, 0.0, 225.0)
        val west = start.copy(lon = -169.999, timestamp = 2_000)
        val east = start.copy(lon = -170.001, timestamp = 4_000)
        val further = start.copy(lon = -169.998, timestamp = 4_000)
        val across = listOf(start, west, east)
        assertTrue(joinsPrevious(across, 2))
        assertTrue(!drawsInto(across, projectRoute(across), 2))
        val along = listOf(start, west, further)
        assertTrue(drawsInto(along, projectRoute(along), 2))
    }

    /**
     * The barometer level at 225 m; one receiver reading of 680 m, a gap of over a minute, then the
     * receiver at 180 m on: the join made on the one reading gives way, past the gap, to a join on the
     * stretch that follows, and the walk stays level.
     */
    @Test
    fun aJoinOnOneReceiverReadingIsRemadeAfterTheGap() {
        val barometer = List(200) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val one = receiver(260.0, 400.0, 680.0)
        val later = List(200) { receiver(262.0 + it * 1.25, 464.0 + it * 2.0, 180.0) }
        val lift = routeLift(barometer + one + later)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(150).all { abs(it) < 3f })
    }

    /**
     * The barometer alone at 225 m, one receiver reading, a gap, then 31 pairs 45 m apart; a pause, a climb
     * of 100 m, and the receiver alone at 280 m. The pairs' join replaced the one made on one reading, and
     * it carries across the pause: the walk ends 100 m up.
     */
    @Test
    fun pairsSettleAJoinMadeOnOneReading() {
        val barometer = List(60) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val one = receiver(76.0, 120.0, 180.0)
        val pairs = List(31) { paired(80.0 + it * 1.25, 190.0 + it * 2.0) }
        val climbed = List(60) {
            receiver(2_000.0 + it * 1.25, 1_000.0 + it * 2.0, 280.0).copy(segmentStart = it == 0)
        }
        val lift = routeLift(barometer + one + pairs + climbed)
        assertEquals(100f, lift.last(), 5f)
    }

    /**
     * A hundred receiver readings at 180 m, a gap of a minute, one spike of 680 m, then the barometer alone
     * at 225 m: the opening is joined on the hundred, not on the spike alone, and the walk stays level.
     */
    @Test
    fun anOpeningIsNotJoinedOnASpike() {
        val receiver = List(100) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = receiver(130.0, 264.0, 680.0)
        val barometer = List(100) { fix(132.0 + it * 1.25, 0.0, 266.0 + it * 2.0, 225.0) }
        val lift = routeLift(receiver + spike + barometer)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /** A walk the receiver read but for one barometer reading: its revisits are the receiver's. */
    @Test
    fun oneBarometerReadingDoesNotMakeTheWalkTheBarometers() {
        val walk = List(100) { receiver(it * 1.25, it * 2.0, 180.0 + it * 0.1) } + fix(130.0, 0.0, 200.0, 225.0)
        val readings = sourceReadings(walk)
        assertTrue("${readings.count { it != null }} readings", readings.count { it != null } >= 100)
    }

    /**
     * The barometer alone at 225 m, one receiver reading of 680 m, a pause, then the receiver at 180 m on
     * level ground: the join made on the one reading does not carry across the pause, and the part after
     * it is joined afresh and stays level.
     */
    @Test
    fun aJoinOnOneReadingDoesNotCarryAcrossAPause() {
        val barometer = List(100) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val one = receiver(126.0, 200.0, 680.0)
        val after = List(100) {
            receiver(130.0 + it * 1.25, 220.0 + it * 2.0, 180.0).copy(segmentStart = it == 0)
        }
        val lift = routeLift(barometer + one + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(50).all { abs(it) < 3f })
    }

    /**
     * A hundred receiver readings at 180 m, a pause of ten seconds, one receiver spike of 680 m, then the
     * barometer alone at 225 m: the spike is a stretch of one in its part, and the walk stays level.
     */
    @Test
    fun aPauseEndsAReceiverStretch() {
        val before = List(100) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = receiver(126.0, 210.0, 680.0).copy(segmentStart = true)
        val barometer = List(100) { fix(127.0 + it * 1.25, 0.0, 212.0 + it * 2.0, 225.0) }
        val lift = routeLift(before + spike + barometer)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(90).all { abs(it - lift.last()) < 3f })
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.take(90).all { abs(it) < 3f })
        assertTrue("ends at ${lift.last()} m", abs(lift.last()) < 3f)
    }

    /**
     * The barometer at 225 m, a gap of a minute, one barometer spike of 255 m, then the receiver alone at
     * 180 m: the receiver is joined on the barometer's stretch, not on the spike, and the walk stays level.
     */
    @Test
    fun aBarometerSpikeDoesNotSetTheFirstJoin() {
        val barometer = List(100) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val spike = fix(126.0, 0.0, 264.0, 255.0)
        val after = List(100) { receiver(127.0 + it * 1.25, 266.0 + it * 2.0, 180.0) }
        val lift = routeLift(barometer + spike + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(90).all { abs(it) < 3f })
    }

    /** A hundred receiver readings and a hundred and one copies of one barometer reading: the receiver's walk. */
    @Test
    fun copiesOfOneBarometerReadingDoNotMakeTheWalkTheBarometers() {
        val walk = List(100) { receiver(it * 1.25, it * 2.0, 180.0 + it * 0.1) } +
            List(101) { fix(130.0, 0.0, 200.0, 225.0) }
        val readings = sourceReadings(walk)
        assertTrue("${readings.count { it != null }} readings", readings.count { it != null } >= 100)
    }

    /**
     * One receiver spike of 680 m, three barometer readings at 225 m, a gap of over a minute, then the
     * receiver at 180 m: the opening made on the spike holds only till the receiver reads past the gap.
     */
    @Test
    fun anOpeningOnASpikeIsRemadePastTheGap() {
        val spike = receiver(0.0, 0.0, 680.0)
        val barometer = List(3) { fix(1.25 + it * 1.25, 0.0, 2.0 + it * 2.0, 225.0) }
        val after = List(97) { receiver(10.0 + it * 1.25, 76.0 + it * 2.0, 180.0) }
        val lift = routeLift(listOf(spike) + barometer + after)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.takeLast(80).all { abs(it - lift[2]) < 3f })
    }

    /**
     * Fixes every two seconds, a receiver height every fifth, a rise of a minute and a half; then minutes
     * later a hundred fixes each with a height. The dense stretch does not widen the window over the
     * sparse one: the rise still stands.
     */
    @Test
    fun aDenseStretchLaterDoesNotOutvoteASparseRise() {
        val sparse = List(300) { index ->
            val height = if (index in 130..174) 195.0 else 180.0
            val reading = if (index % 5 == 0) height else null
            fix(index * 2.5, 0.0, index * 2.0, null).copy(altitudeM = reading, altitudeMsl = true)
        }
        val dense = List(100) { receiver(750.0 + it * 2.5, 600.0 + it * 2.0, 180.0) }
        val lift = routeLift(sparse + dense)
        assertTrue("the rise is ${lift.max()} m", lift.max() > 12f)
    }

    /**
     * A hundred receiver readings at 180 m, one barometer spike of 255 m, forty more receiver readings,
     * then the barometer at 225 m on: the opening is joined on the barometer's stretch, not its spike.
     */
    @Test
    fun anOpeningTakesTheBarometersStretchNotItsSpike() {
        val first = List(100) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = fix(126.0, 0.0, 200.0, 255.0)
        val more = List(40) { receiver(127.0 + it * 1.25, 202.0 + it * 2.0, 180.0) }
        val barometer = List(100) { fix(180.0 + it * 1.25, 0.0, 282.0 + it * 2.0, 225.0) }
        val lift = routeLift(first + spike + more + barometer)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /**
     * A hundred receiver readings at 180 m, a pause, then the barometer alone at 225 m: the receiver's part
     * is joined across the pause to where the barometer opens, as a part after the barometer is to where
     * it stopped, and the walk stays level rather than stepping by the two datums.
     */
    @Test
    fun aReceiverPartBeforeTheBarometerIsJoinedAcrossAPause() {
        val before = List(100) { receiver(it * 1.25, it * 2.0, 180.0) }
        val barometer = List(100) {
            fix(130.0 + it * 1.25, 0.0, 220.0 + it * 2.0, 225.0).copy(segmentStart = it == 0)
        }
        val lift = routeLift(before + barometer)
        assertTrue("from ${lift.min()} to ${lift.max()} m", lift.all { abs(it) < 3f })
    }

    /**
     * One receiver spike of 680 m, three barometer readings at 225 m, then without a gap the receiver at
     * 180 m: the opening made on the spike holds only till the receiver reads past the barometer.
     */
    @Test
    fun anOpeningOnASpikeIsRemadeWhereTheBarometerStops() {
        val spike = receiver(0.0, 0.0, 680.0)
        val barometer = List(3) { fix(1.25 + it * 1.25, 0.0, 2.0 + it * 2.0, 225.0) }
        val after = List(97) { receiver(5.0 + it * 1.25, 8.0 + it * 2.0, 180.0) }
        val heights = liftReadings(listOf(spike) + barometer + after).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * The barometer at 225 m for six seconds, its last fix beside a receiver spike of 680 m; a gap; the
     * barometer again, then the receiver alone at 180 m on level ground: the opening made on the paired
     * spike holds only till the receiver reads alone past the barometer.
     */
    @Test
    fun anOpeningOnAPairedSpikeIsRemadePastTheBarometer() {
        val opening = List(4) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }.let {
            it.dropLast(1) + it.last().copy(altitudeM = 680.0, altitudeMsl = true)
        }
        val again = fix(10.0, 0.0, 100.0, 225.0)
        val alone = List(29) { receiver(11.25 + it * 1.25, 102.0 + it * 2.0, 180.0) }
        val barometer = List(100) { fix(50.0 + it * 1.25, 0.0, 160.0 + it * 2.0, 225.0) }
        val heights = liftReadings(opening + again + alone + barometer)
        val receiverAlone = heights.subList(5, 34).filterNotNull()
        assertEquals(29, receiverAlone.size)
        val range = "from ${receiverAlone.min()} to ${receiverAlone.max()} m"
        assertTrue(range, receiverAlone.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Two parts of the receiver alone at 180 m, each after a pause, then one receiver reading and the
     * barometer at 225 m: each earlier part is joined on its own, and the walk stays level throughout.
     */
    @Test
    fun everyPartBeforeAProvisionalOpeningIsJoined() {
        val first = List(100) { receiver(it * 1.25, it * 2.0, 180.0) }
        val second = List(100) { receiver(130.0 + it * 1.25, 220.0 + it * 2.0, 180.0).copy(segmentStart = it == 0) }
        val one = receiver(260.0, 440.0, 180.0).copy(segmentStart = true)
        val barometer = List(100) { fix(261.25 + it * 1.25, 0.0, 442.0 + it * 2.0, 225.0) }
        val heights = liftReadings(first + second + listOf(one) + barometer).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Readings forty seconds apart, a rise of 20 m over three of them: the median round each reading
     * keeps the rise where it was read, not one reading on.
     */
    @Test
    fun aSparseRiseStaysWhereItWasRead() {
        val heights = listOf(180.0, 180.0, 180.0, 200.0, 200.0, 200.0, 180.0, 180.0, 180.0, 180.0)
        val walk = heights.mapIndexed { index, height -> receiver(index * 50.0, index * 40.0, height) }
        val lift = routeLift(walk)
        assertTrue("rises at ${lift.toList()}", lift[3] > 15f && lift[2] < 5f)
        assertTrue("falls at ${lift.toList()}", lift[6] < 5f && lift[5] > 15f)
    }

    /** A walk restored with times at the far end of what a Long holds is still read, not thrown out. */
    @Test
    fun timesAtTheEndOfALongAreRead() {
        val end = Long.MAX_VALUE
        val barometer = fix(0.0, 0.0, 0.0, 225.0).copy(timestamp = end - 10_000)
        val receivers = List(5) { receiver(1.25 + it * 1.25, 0.0, 180.0).copy(timestamp = end - 8_000 + it * 2_000L) }
        val heights = liftReadings(listOf(barometer) + receivers).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * The walk's first fix pairs the barometer at 225 m with a receiver spike of 680 m; a gap; one good
     * pair, four barometer readings alone, then the receiver alone at 180 m: the opening made on the
     * spike is let go of once the receiver reads alone past the barometer.
     */
    @Test
    fun anOpeningOnTheFirstPairsSpikeIsRemade() {
        val spike = fix(0.0, 0.0, 0.0, 225.0).copy(altitudeM = 680.0, altitudeMsl = true)
        val pair = paired(1.25, 90.0)
        val barometer = List(4) { fix(2.5 + it * 1.25, 0.0, 92.0 + it * 2.0, 225.0) }
        val alone = List(100) { receiver(7.5 + it * 1.25, 100.0 + it * 2.0, 180.0) }
        val heights = liftReadings(listOf(spike, pair) + barometer + alone).takeLast(100).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Three receiver readings at 180 m, a gap of over a minute, one receiver spike of 680 m, then the
     * barometer at 225 m, all in one part: the readings before the gap are joined on their own, not on
     * the spike — which stays a spike, for the median along the way — and the walk stays level.
     */
    @Test
    fun readingsBeforeAGapAreNotJoinedOnTheSpikeAfterIt() {
        val early = List(3) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = receiver(5.0, 74.0, 680.0)
        val barometer = List(100) { fix(6.25 + it * 1.25, 0.0, 76.0 + it * 2.0, 225.0) }
        val heights = liftReadings(early + spike + barometer).filterIndexed { index, _ -> index != 3 }.filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * One receiver reading of 205 m, the barometer alone at 225 m, one pair, then the receiver alone at
     * 180 m on level ground: the pair makes no join of its own, and does not keep the opening's.
     */
    @Test
    fun aPairAtTheHandoverDoesNotKeepAProvisionalOpening() {
        val opening = receiver(0.0, 0.0, 205.0)
        val barometer = List(4) { fix(7.5 + it * 7.5, 0.0, 6.0 + it * 6.0, 225.0) }
        val pair = paired(37.5, 30.0)
        val alone = List(50) { receiver(45.0 + it * 7.5, 36.0 + it * 6.0, 180.0) }
        val heights = liftReadings(listOf(opening) + barometer + pair + alone).takeLast(50).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * One receiver spike of 680 m, four pairs, then the receiver alone at 180 m: four pairs are too few
     * for a join of their own, and the spike's opening is let go of where the receiver reads alone.
     */
    @Test
    fun fourPairsDoNotKeepAnOpeningOnASpike() {
        val spike = receiver(0.0, 0.0, 680.0)
        val pairs = List(4) { paired(1.25 + it * 1.25, 2.0 + it * 2.0) }
        val alone = List(100) { receiver(6.25 + it * 1.25, 10.0 + it * 2.0, 180.0) }
        val heights = liftReadings(listOf(spike) + pairs + alone).takeLast(100).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * The barometer alone at 225 m; after a pause three receiver readings at 180 m, a gap, a spike of
     * 680 m and the barometer again: the readings before the gap are joined on their own in a later part
     * as in the walk's first, and the walk stays level.
     */
    @Test
    fun aLaterPartsReadingsBeforeAGapAreNotJoinedOnTheSpike() {
        val first = List(100) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val early = List(3) { receiver(130.0 + it * 1.25, 300.0 + it * 2.0, 180.0).copy(segmentStart = it == 0) }
        val spike = receiver(135.0, 374.0, 680.0)
        val barometer = List(100) { fix(136.25 + it * 1.25, 0.0, 376.0 + it * 2.0, 225.0) }
        val heights = liftReadings(first + early + spike + barometer).filterIndexed { index, _ -> index != 103 }
            .filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Three receiver readings at 180 m, a gap, a spike of 680 m, a pause, then the barometer alone at
     * 225 m: the opening is made across the pause on the spike, and the readings before its gap are
     * joined on their own.
     */
    @Test
    fun readingsBeforeAGapInAnEarlierPartAreNotJoinedOnTheSpike() {
        val early = List(3) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = receiver(5.0, 74.0, 680.0)
        val barometer = List(100) { fix(10.0 + it * 1.25, 0.0, 80.0 + it * 2.0, 225.0).copy(segmentStart = it == 0) }
        val heights = liftReadings(early + spike + barometer).filterIndexed { index, _ -> index != 3 }.filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * The receiver at 180 m for six seconds, the barometer beside it once at 255 m, then from a minute
     * on the barometer alone at 225 m: the opening is made on the barometer's stretch, and its one
     * paired spike before that stretch does not undo it.
     */
    @Test
    fun aPairedBarometerSpikeBeforeItsStretchKeepsTheOpening() {
        val receiver = List(4) { index ->
            val fix = receiver(index * 1.25, index * 2.0, 180.0)
            if (index == 1) fix.copy(barometricAltitudeM = 255f) else fix
        }
        val barometer = List(100) { fix(10.0 + it * 1.25, 0.0, 70.0 + it * 2.0, 225.0) }
        val heights = liftReadings(receiver + barometer)
        val receiverAlone = listOf(heights[0], heights[2], heights[3]).filterNotNull()
        assertEquals(3, receiverAlone.size)
        assertTrue("$receiverAlone m", receiverAlone.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * One barometer spike of 255 m, the receiver alone at 180 m for fifty seconds, then the barometer at
     * 225 m on level ground: the receiver is joined where the barometer's stretch opens, not on the spike.
     */
    @Test
    fun aReceiverAfterABarometerSpikeIsJoinedOnTheStretchAhead() {
        val spike = fix(0.0, 0.0, 0.0, 255.0)
        val alone = List(25) { receiver(1.25 + it * 1.25, 2.0 + it * 2.0, 180.0) }
        val barometer = List(100) { fix(32.5 + it * 1.25, 0.0, 52.0 + it * 2.0, 225.0) }
        val heights = liftReadings(listOf(spike) + alone + barometer).drop(1).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * One barometer spike of 255 m, the receiver alone at 180 m, four barometer readings at 225 m, then
     * the receiver alone again: four readings ahead outvote the spike behind, and the walk stays level.
     */
    @Test
    fun fourBarometerReadingsAheadOutvoteASpikeBehind() {
        val spike = fix(0.0, 0.0, 0.0, 255.0)
        val alone = List(25) { receiver(1.25 + it * 1.25, 2.0 + it * 2.0, 180.0) }
        val barometer = List(4) { fix(32.5 + it * 1.25, 0.0, 52.0 + it * 2.0, 225.0) }
        val after = List(100) { receiver(37.5 + it * 1.25, 60.0 + it * 2.0, 180.0) }
        val heights = liftReadings(listOf(spike) + alone + barometer + after).drop(1).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Four barometer readings at 225 m, the receiver alone at 180 m from then on, and among it one lone
     * barometer reading of 255 m: four readings behind outvote a spike ahead, and the walk stays level.
     */
    @Test
    fun fourBarometerReadingsBehindOutvoteASpikeAhead() {
        val barometer = List(4) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val alone = List(80) { index ->
            val seconds = 38.0 + index * 2.0
            val east = 10.0 + index * 1.25
            if (seconds == 80.0) fix(east, 0.0, seconds, 255.0) else receiver(east, seconds, 180.0)
        }
        val walk = barometer + alone
        val heights = liftReadings(walk).filterIndexed { index, _ -> walk[index].barometricAltitudeM == null }
            .filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * A barometer spike of 255 m, three receiver readings at 180 m, a gap, a receiver spike of 80 m, four
     * barometer readings at 225 m, then the receiver at 180 m: every receiver reading before the gap is
     * joined on its own, the first as the rest.
     */
    @Test
    fun theFirstReadingBeforeAGapIsJoinedAsTheRest() {
        val spike = fix(0.0, 0.0, 0.0, 255.0)
        val early = List(3) { receiver(1.25 + it * 1.25, 2.0 + it * 2.0, 180.0) }
        val low = receiver(6.25, 74.0, 80.0)
        val barometer = List(4) { fix(7.5 + it * 1.25, 0.0, 76.0 + it * 2.0, 225.0) }
        val after = List(50) { receiver(12.5 + it * 1.25, 84.0 + it * 2.0, 180.0) }
        val heights = liftReadings(listOf(spike) + early + low + barometer + after)
            .filterIndexed { index, _ -> index != 0 && index != 4 }.filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * After a pause, one barometer spike of 255 m, the receiver at 180 m and a receiver spike of 680 m,
     * then fifty pairs: the receiver is joined by the pairs to come, not on its spike.
     */
    @Test
    fun pairsAheadJoinTheReceiverAfterABarometerSpike() {
        val first = List(50) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val spike = fix(65.0, 0.0, 200.0, 255.0).copy(segmentStart = true)
        val receiver = listOf(receiver(66.25, 202.0, 180.0), receiver(67.5, 204.0, 680.0))
        val pairs = List(50) { paired(68.75 + it * 1.25, 206.0 + it * 2.0) }
        val heights = liftReadings(first + spike + receiver + pairs)
        assertEquals(225.0, heights[51]!!, 3.0)
    }

    /**
     * One barometer spike, more than five minutes later the receiver at 180 m and a spike of 680 m, then
     * thirty pairs: the opening's pairs are counted from the barometer's stretch, not from its spike.
     */
    @Test
    fun anOpeningsPairsAreCountedFromTheBarometersStretch() {
        val spike = fix(0.0, 0.0, 0.0, 255.0)
        val receiver = listOf(receiver(1.25, 310.0, 180.0), receiver(2.5, 312.0, 680.0))
        val pairs = List(30) { paired(3.75 + it * 1.25, 314.0 + it * 2.0) }
        val heights = liftReadings(listOf(spike) + receiver + pairs)
        assertEquals(225.0, heights[1]!!, 3.0)
    }

    /**
     * Four barometer readings at 225 m, a gap, one barometer spike of 255 m, then the receiver alone at
     * 180 m: four readings in a row outweigh the spike, and the walk stays level.
     */
    @Test
    fun fourBarometerReadingsOutweighASpikeAfterTheirGap() {
        val barometer = List(4) { fix(it * 1.25, 0.0, it * 2.0, 225.0) }
        val spike = fix(10.0, 0.0, 80.0, 255.0)
        val alone = List(50) { receiver(11.25 + it * 1.25, 82.0 + it * 2.0, 180.0) }
        val heights = liftReadings(barometer + spike + alone).takeLast(50).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /**
     * Four receiver readings at 180 m, a pause, one receiver spike of 680 m, a pause, then the barometer
     * alone at 225 m: the opening is made on the four, and the part between is joined on its own.
     */
    @Test
    fun aPartBetweenTheOpeningsStretchAndTheBarometerIsJoinedOnItsOwn() {
        val four = List(4) { receiver(it * 1.25, it * 2.0, 180.0) }
        val spike = receiver(10.0, 20.0, 680.0).copy(segmentStart = true)
        val barometer = List(100) { fix(20.0 + it * 1.25, 0.0, 40.0 + it * 2.0, 225.0).copy(segmentStart = it == 0) }
        val heights = liftReadings(four + spike + barometer).filterNotNull()
        assertTrue("from ${heights.min()} to ${heights.max()} m", heights.all { abs(it - 225.0) < 3.0 })
    }

    /** Two fixes of one time either side of a pause keep their own heights: a moment ends at a pause. */
    @Test
    fun aMomentEndsAtAPause() {
        val walk = List(10) { receiver(it * 1.25, it * 2.0, 100.0) }
        val resumed = receiver(20.0, 18.0, 200.0).copy(segmentStart = true)
        val after = List(10) { receiver(21.25 + it * 1.25, 20.0 + it * 2.0, 200.0) }
        val heights = liftReadings(walk + resumed + after)
        assertEquals(100.0, heights[9]!!, 1e-9)
        assertEquals(200.0, heights[10]!!, 1e-9)
    }

    /**
     * No barometer: the receiver over the ellipsoid at 0 s and twice at 10 s either side of a pause,
     * then over the sea twice: three ellipsoid moments outnumber two at sea, as the moments are counted
     * within each part, and the ellipsoid's readings are the ones kept.
     */
    @Test
    fun theReceiversDatumCountsAMomentOnEachSideOfAPause() {
        fun at(seconds: Double, height: Double, sea: Boolean, pause: Boolean = false) =
            fix(seconds, 0.0, seconds, null).copy(altitudeM = height, altitudeMsl = sea, segmentStart = pause)
        val walk = listOf(at(0.0, 225.0, false), at(10.0, 225.0, false), at(10.0, 225.0, false, pause = true)) +
            listOf(at(20.0, 180.0, true), at(30.0, 180.0, true))
        val heights = liftReadings(walk)
        assertTrue("$heights", heights.take(3).all { it != null } && heights.drop(3).all { it == null })
    }
}

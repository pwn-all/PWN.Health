package com.pwnall.health

import android.app.Application
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * What a phone records in the field and the map must still draw sensibly: the signal lost and found
 * again, a receiver wandering round a walker standing still, a fix thrown a kilometre off, a
 * barometer that stops or steps, a receiver's height leaping, a walk across the date line or far
 * north, a day's walk, a car ride between two walks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapFieldCasesTest {
    private val metresPerDegree = 111_320.0

    /**
     * A fix [east], [north] metres from [lat0], [lon0], [seconds] in, the barometer at [baro], the
     * receiver at [gps].
     */
    private fun fix(
        east: Double,
        north: Double,
        seconds: Double,
        baro: Double? = 200.0,
        gps: Double? = null,
        lat0: Double = 47.0,
        lon0: Double = 8.0,
        movement: RouteMovement = RouteMovement.WALKING,
    ) = TrackPointEntity(
        trackId = 3,
        timestamp = (seconds * 1_000).toLong(),
        lat = lat0 + north / metresPerDegree,
        lon = lon0 + east / (metresPerDegree * cos(lat0 * PI / 180)),
        altitudeM = gps,
        accuracyM = 6f,
        speedMps = 1.3f,
        barometricAltitudeM = baro?.toFloat(),
        provider = "gps",
        accepted = true,
        movementType = movement.name,
    )

    private fun relief(): WorldRelief {
        val file = sequenceOf("src/main/assets", "app/src/main/assets")
            .map { File(it, WORLD_RELIEF_ASSET) }
            .first(File::isFile)
        val bytes = file.readBytes()
        return parseWorldRelief { ByteArrayInputStream(bytes) }
    }

    /**
     * The Dnieper upland south of Kyiv: read to whole steps, neighbouring cells come out equal, flat
     * terraces with a riser between. Smoothed within each cell's own step it is a slope again, and two
     * windows over the same ground read it alike.
     */
    @Test
    fun aPlainReadsAsASlopeNotTerraces() {
        val relief = relief()
        fun region(lat: Double, lon: Double, km: Double): Rect {
            val half = mapUnitsFor(km * 500, mercatorY(lat)).toFloat()
            return Rect(
                mercatorX(lon).toFloat() - half,
                mercatorY(lat).toFloat() - half,
                mercatorX(lon).toFloat() + half,
                mercatorY(lat).toFloat() + half,
            )
        }
        val cells = relief.finestCells(region(49.75, 30.02, 25.0))
        val index = relief.levels.indexOfFirst { it.cellDegrees == cells.cellDegrees }
        val read = relief.read(index, cells.firstRow, cells.rows, cells.firstColumn, cells.columns)
        val raw = read.heights
        fun equalShare(heights: FloatArray): Double {
            var equal = 0
            var pairs = 0
            for (row in 0 until cells.rows) {
                for (col in 1 until cells.columns) {
                    pairs++
                    if (heights[row * cells.columns + col] == heights[row * cells.columns + col - 1]) equal++
                }
            }
            return equal.toDouble() / pairs
        }
        assertTrue("read in steps: ${equalShare(raw)}", equalShare(raw) > 0.1)
        assertTrue("smoothed: ${equalShare(cells.heights)}", equalShare(cells.heights) < 0.2)
        // Within its own half step where the town's detail holds; near the detail's edge, where the
        // detail fades into the 1′ surface, within the 1′ step's half more.
        raw.indices.forEach { assertEquals(raw[it], cells.heights[it], read.steps[it] / 2f + 12f + 1e-3f) }
        val own = raw.indices.count { abs(raw[it] - cells.heights[it]) <= read.steps[it] / 2f + 1e-3f }
        assertTrue("$own of ${raw.size} within their own half step", own >= 0.9 * raw.size)

        val other = relief.finestCells(region(49.78, 30.05, 30.0))
        for (row in 0 until cells.rows) {
            for (col in 0 until cells.columns) {
                val r = cells.firstRow + row - other.firstRow
                val c = cells.firstColumn + col - other.firstColumn
                if (r in 0 until other.rows && c in 0 until other.columns) {
                    assertEquals(cells.heights[row * cells.columns + col], other.heights[r * other.columns + c], 1e-3f)
                }
            }
        }
    }

    /**
     * In Montana, a stretch of 400 m lies a few cells east of a tile of town detail. Measured on its own
     * and painted in a screen's wide window that reaches the tile, it stands on one level and one ground,
     * so the climb laid on the one is drawn on the other.
     */
    @Test
    fun aWalkNearTheDetailStandsOnTheScreensGround() {
        val relief = relief()
        fun region(west: Double, south: Double, east: Double, north: Double) = Rect(
            mercatorX(west).toFloat(),
            mercatorY(north).toFloat(),
            mercatorX(east).toFloat(),
            mercatorY(south).toFloat(),
        )
        val screen = relief.finestCells(region(-110.75, 45.10, -110.60, 45.15))
        val walk = relief.finestCells(region(-110.632, 45.12, -110.623, 45.13))
        assertEquals(screen.cellDegrees, walk.cellDegrees, 0.0)
        for (step in 0..10) {
            val x = mercatorX(-110.630 + step * 0.0005)
            val y = mercatorY(45.125)
            assertEquals(walk.heightAt(x, y), screen.heightAt(x, y), 0.01f)
        }
    }

    /**
     * Round San Francisco, next to a block of town detail: a cell with no detail of its own is the minute's
     * ground, not raised by the detail beside it; a cell the detail coded as sea stays at the sea's level.
     */
    @Test
    fun theTownsDetailStaysInItsCells() {
        val relief = relief()
        val index = relief.levels.lastIndex
        fun cell(row: Int, column: Int): Float {
            val lat = 90 - (row + 0.5) / 240.0
            val lon = (column + 0.5) / 240.0 - 180
            val half = mapUnitsFor(3_000.0, mercatorY(lat)).toFloat()
            val region = Rect(
                mercatorX(lon).toFloat() - half,
                mercatorY(lat).toFloat() - half,
                mercatorX(lon).toFloat() + half,
                mercatorY(lat).toFloat() + half,
            )
            val cells = relief.finestCells(region)
            assertEquals(relief.levels[index].cellDegrees, cells.cellDegrees, 0.0)
            return cells.heights[(row - cells.firstRow) * cells.columns + column - cells.firstColumn]
        }
        val read = relief.read(index, 12508, 1, 13815, 1)
        assertEquals(0f, read.steps[0], 0f)
        assertEquals(0f, cell(12508, 13815), 1e-3f)
        val outside = relief.read(index, 12512, 1, 13787, 1)
        assertTrue("no detail of its own", !outside.detail[0])
        assertTrue("the minute's ground, ${cell(12512, 13787)} m", cell(12512, 13787) < 150f)
    }

    /**
     * A ride of some 600 km east along 46° N, past the Alps' towns: its fixes stand on the finest level,
     * as a screen zoomed in on any town along it paints, not on the minute its whole box would need.
     */
    @Test
    fun aLongRideStandsOnTheFinestGround() {
        val relief = relief()
        val route = DoubleArray(2 * 400) { at ->
            val fix = at / 2
            if (at % 2 == 0) mercatorX(6.0 + fix * 0.02) else mercatorY(46.0 + 0.1 * kotlin.math.sin(fix / 20.0))
        }
        val floors = relief.floorsUnder(route)
        for (fix in 0 until 400 step 37) {
            val x = route[fix * 2]
            val y = route[fix * 2 + 1]
            val half = mapUnitsFor(1_000.0, y).toFloat()
            val around = Rect(x.toFloat() - half, y.toFloat() - half, x.toFloat() + half, y.toFloat() + half)
            val near = relief.finestCells(around)
            assertEquals(relief.levels.last().cellDegrees, near.cellDegrees, 0.0)
            assertEquals(ReliefFrame(near).heightAt(x, y), floors[fix], 0.01f)
        }
    }

    /**
     * Amsterdam's relief is 0 m all round, as is the sea: still a picture, the ground a walk there was
     * measured against. The whole world, three turns wide, fits the texture at the coarsest level.
     */
    @Test
    fun reliefAtSeaLevelIsAPicture() {
        val relief = relief()
        val half = mapUnitsFor(8_000.0, mercatorY(52.37)).toFloat()
        val x = mercatorX(4.90).toFloat()
        val y = mercatorY(52.37).toFloat()
        val image = relief.render(Rect(x - half, y - half, x + half, y + half), relief.levels.lastIndex, DAY_MAP.relief)
        assertTrue(image != null && image.heightSpan >= 1f)
        val world = checkNotNull(relief.render(Rect(-0.1f, 0f, 1.5f, 1f), 0, DAY_MAP.relief))
        assertTrue("${world.bitmap.width} columns", world.bitmap.width <= 2_048)
    }

    /** A continent is painted at a coarser level than it asked for, a walk's view at the level it asked for. */
    @Test
    fun theReliefLevelIsTheOnePainted() {
        val relief = relief()
        val finest = relief.levels.lastIndex
        assertTrue(relief.levelWithin(Rect(0.3f, 0.2f, 0.75f, 0.6f), finest) < finest)
        val x = mercatorX(10.0).toFloat()
        val y = mercatorY(47.0).toFloat()
        assertEquals(finest, relief.levelWithin(Rect(x - 1e-3f, y - 1e-3f, x + 1e-3f, y + 1e-3f), finest))
    }

    /** A restored fix at a time no phone could have read it is left out, as one at no place on Earth. */
    @Test
    fun aFixAtNoTimeIsLeftOut() {
        val points = List(20) { index ->
            TrackPointEntity(
                trackId = 1,
                timestamp = if (index == 10) Long.MAX_VALUE else index * 2_000L,
                lat = 47.0 + index * 1e-5,
                lon = 10.0,
                altitudeM = 500.0 + index,
                accuracyM = 4f,
                speedMps = 1.25f,
                provider = "gps",
                accepted = true,
                movementType = RouteMovement.WALKING.name,
            )
        }
        val drawn = drawnRoute(points, DAY_MAP)
        assertEquals(19, drawn.points.size)
        assertTrue(drawn.points.none { it.timestamp == Long.MAX_VALUE })
    }

    /** Everything the map works out for [points], checked finite: the walk drawn, and laid into [relief]. */
    private fun laid(points: List<TrackPointEntity>, relief: WorldRelief? = null): WalkGround? {
        val drawn = drawnRoute(points, DAY_MAP)
        assertEquals(points.size, drawn.lift.size)
        assertTrue("lift finite", drawn.lift.all { it.isFinite() })
        assertTrue("route finite", drawn.route.all { it.isFinite() })
        assertTrue(drawn.extent.isFinite() && drawn.climb.isFinite())
        val ground = walkGround(drawn, relief) ?: return null
        listOf(ground.offset, ground.climb).forEach { layer ->
            assertTrue("layer finite", layer.detail.metres.all { it.isFinite() })
            assertTrue("along finite", layer.along.all { it.isFinite() })
            assertTrue("grid bounded", layer.detail.columns <= 600 && layer.detail.rows <= 600)
        }
        return ground
    }

    private fun WalkLayer.at(point: TrackPointEntity, origin: Double): Float =
        detail.at(mercatorX(unwrapLongitude(point.lon, origin)), mercatorY(point.lat))

    /** Ten minutes without a fix, then the walk resumes 300 m on: the gap is neither a climb nor a crash. */
    @Test
    fun theSignalLostForTenMinutes() {
        val before = List(300) { fix(it * 1.4, 0.0, it * 1.0, 200.0 + it * 0.01) }
        val after = List(300) { fix(720.0 + it * 1.4, 0.0, 900.0 + it, 203.0 + it * 0.01) }
        assertTrue(laid(before + after) != null)
    }

    /**
     * Half an hour standing still while the receiver wanders twenty metres round the spot and the
     * barometer reads the same height: the ground there stays flat, and the pairs of the wander are
     * found quickly.
     */
    @Test
    fun aWalkerStandingStillWhileTheFixesWander() {
        val random = Random(11)
        val points = List(1_800) {
            fix(
                random.nextDouble(-20.0, 20.0),
                random.nextDouble(-20.0, 20.0),
                it * 1.0,
                200.0 + random.nextDouble(-0.3, 0.3),
            )
        }
        val started = System.nanoTime()
        val ground = laid(points)
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue("took $seconds s", seconds < 5)
        ground?.let { laidDown ->
            assertTrue(laidDown.climb.detail.metres.all { abs(it) < 1f })
            assertTrue(laidDown.offset.detail.metres.all { abs(it) < 1f })
        }
    }

    /** One fix thrown two kilometres off and straight back says nothing of the ground out there. */
    @Test
    fun aFixThrownFarOffAndBack() {
        val points = List(600) { index ->
            if (index == 300) fix(2_000.0, 1_500.0, index * 1.5, 200.0) else fix(index * 1.5, 0.0, index * 1.5, 200.0)
        }
        val relief = relief()
        val ground = checkNotNull(laid(points, relief))
        val origin = points.first().lon
        // Laid where the lone fix landed, the relief's difference there would stand up as a needle.
        assertTrue(abs(ground.offset.at(points[300], origin)) < 0.5f)
        assertTrue(abs(ground.climb.at(points[300], origin)) < 0.5f)
    }

    /**
     * The barometer stops halfway and the receiver, on its own datum 30 m off, reads on: the second
     * half climbs as the receiver says, from where the barometer left off — not held flat at its last
     * reading, nor jumped by the receiver's datum.
     */
    @Test
    fun aBarometerThatStopsHalfwayHandsOverToTheReceiver() {
        val points = List(240) { index ->
            val ground = if (index < 80) 100.0 + index * 0.25 else 120.0 + (index - 80) * 0.25
            val noise = ((index * 7_919) % 13 - 6) * 0.8
            fix(index * 2.0, 0.0, index * 1.6, if (index < 80) ground else null, gps = ground + 30 + noise)
        }
        val lift = drawnRoute(points, DAY_MAP).lift
        assertEquals(60f, lift.last(), 4f)
        val handover = abs(lift[84] - lift[76])
        assertTrue("a step of $handover m where the barometer stops", handover < 4f)
    }

    /**
     * The barometer reads the first half, the receiver alone the second, wandering metres either way:
     * the walk is laid at the receiver's coarse scale, not as humps of its noise at the barometer's.
     */
    @Test
    fun aWalkHalfOnTheReceiverIsLaidAtItsScale() {
        val points = List(800) { index ->
            val wander = ((index * 7_919) % 17 - 8).toDouble()
            fix(
                index * 2.0,
                0.0,
                index * 1.6,
                if (index <
                    400
                ) {
                    200.0
                } else {
                    null
                },
                gps = 200.0 + if (index < 400) 0.0 else wander,
            )
        }
        val ground = checkNotNull(laid(points))
        val texelMetres = ground.climb.detail.texel / mapUnitsFor(1.0, mercatorY(47.0))
        assertTrue("laid on a grid of $texelMetres m", texelMetres > 50.0)
    }

    /** The barometer stops halfway: the second half's ground is the relief's, not flattened to the last reading. */
    @Test
    fun aBarometerThatStopsHalfway() {
        val points = List(800) { index ->
            fix(
                index * 2.0,
                0.0,
                index * 1.6,
                if (index <
                    400
                ) {
                    200.0 + index * 0.02
                } else {
                    null
                },
            )
        }
        val count = points.size
        val drawn = drawnRoute(points, DAY_MAP)
        val floors = FloatArray(count) { 300f + it * 0.05f }
        val offset = checkNotNull(routeDetail(points, drawn.route, drawn.lift, floors, barometric = true))
        val late = (650 until 790 step 10).map { abs(WalkLayer(offset, drawn.route).along[it]) }
        assertTrue("the unmeasured half moved ${late.max()} m", late.max() < 1.5f)
    }

    /** A receiver's height leaping 500 m for a few fixes is a fault, not a mountain. */
    @Test
    fun aReceiversHeightLeaping() {
        val points = List(600) { index ->
            val leap = if (index in 300..303) 500.0 else 0.0
            fix(index * 2.0, 0.0, index * 2.0, baro = null, gps = 180.0 + leap)
        }
        val lift = drawnRoute(points, DAY_MAP).lift
        assertTrue("the leap reads ${lift.max()} m", lift.max() < 1f)
        laid(points)
    }

    /**
     * A barometer that steps three metres and stays — a pocket, a car's fan — leaves every height
     * finite and bounded.
     */
    @Test
    fun aBarometerThatSteps() {
        val points = List(1_200) { index ->
            val (east, north) = loop(index * 2.0)
            fix(east, north, index * 1.6, 200.0 + if (index > 500) 3.0 else 0.0)
        }
        val lift = drawnRoute(points, DAY_MAP).lift
        assertTrue(lift.all { abs(it) < 5f })
        laid(points)
    }

    /** Fixes with the same time, and a fix out of order: drawn and laid all the same. */
    @Test
    fun timesRepeatedAndOutOfOrder() {
        val points = List(600) { index ->
            val seconds = when (index) {
                200, 201, 202 -> 200.0
                400 -> 390.0
                else -> index.toDouble()
            }
            val (east, north) = loop(index * 1.5)
            fix(east, north, seconds * 1.5, 200.0 + sin(index / 50.0))
        }
        laid(points)
    }

    /** One fix, two fixes, and fixes all on one spot: nothing to lay down, nothing thrown. */
    @Test
    fun almostNoWalk() {
        assertNull(laid(listOf(fix(0.0, 0.0, 0.0))))
        assertNull(laid(listOf(fix(0.0, 0.0, 0.0), fix(3.0, 0.0, 2.0))))
        assertNull(laid(List(50) { fix(0.0, 0.0, it * 1.0) }))
    }

    /** A walk over the date line reads the relief on both sides of it as one ground. */
    @Test
    fun aWalkOverTheDateLine() {
        val points =
            List(600) { index ->
                fix(index * 2.0 - 600, 0.0, index * 1.6, 100.0 + index * 0.01, lat0 = -16.8, lon0 = 180.0)
            }
        val ground = checkNotNull(laid(points, relief()))
        assertTrue(ground.laysFirstOf(points))
    }

    /** Far north, where a degree of longitude is a sixth of one at the equator. */
    @Test
    fun aWalkFarNorth() {
        val points =
            List(600) { index -> fix(index * 2.0, 0.0, index * 1.6, 50.0 + index * 0.02, lat0 = 78.2, lon0 = 15.6) }
        laid(points, relief())
    }

    /** A day's walk: 30 000 fixes are drawn and laid in seconds, on grids no larger than their bound. */
    @Test
    fun aDaysWalk() {
        val points = List(30_000) { index ->
            val (east, north) = loop(index * 1.4, side = 3_000.0)
            fix(east, north, index * 1.0, 200.0 + 30 * sin(index / 2_000.0))
        }
        val started = System.nanoTime()
        laid(points)
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue("took $seconds s", seconds < 20)
    }

    /** Two walks fifty kilometres apart, a car ride paused out between them: each laid where it was walked. */
    @Test
    fun twoWalksACarRideApart() {
        val first = List(400) { fix(it * 2.0, 0.0, it * 1.6, 200.0 + 8 * sin(it / 40.0)) }
        val second = List(400) { index ->
            fix(50_000.0 + index * 2.0, 0.0, 7_200.0 + index * 1.6, 260.0 + 8 * sin(index / 40.0))
                .let { if (index == 0) it.copy(segmentStart = true) else it }
        }
        val points = first + second
        val ground = checkNotNull(laid(points))
        val origin = points.first().lon
        val midway = fix(25_000.0, 0.0, 0.0)
        assertEquals(0f, ground.climb.at(midway, origin), 0.05f)
    }

    /** Where a square loop [side] metres a side is after [along] metres. */
    private fun loop(along: Double, side: Double = 200.0): Pair<Double, Double> {
        val s = along.mod(4 * side)
        return when {
            s < side -> s to 0.0
            s < 2 * side -> side to s - side
            s < 3 * side -> 3 * side - s to side
            else -> 0.0 to 4 * side - s
        }
    }
}

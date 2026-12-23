package com.pwnall.health

import android.app.Application
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

/** A walk laid into the ground as the map draws it: its pictures, and the fixes they serve. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalkGroundTest {
    /** A walk east along 45° N, a fix every 2 m and 1.6 s, over a hump twelve metres high. */
    private fun walk(count: Int) = List(count) { index ->
        TrackPointEntity(
            trackId = 7,
            timestamp = (index * 1_600).toLong(),
            lat = 45.0,
            lon = 10.0 + index * 2.0 / (111_320.0 * cos(PI / 4)),
            altitudeM = null,
            accuracyM = 4f,
            speedMps = 1.25f,
            barometricAltitudeM = (200 + 12 * exp(-((index - 250) / 40.0).let { it * it })).toFloat(),
            provider = "gps",
            accepted = true,
            movementType = RouteMovement.WALKING.name,
        )
    }

    /**
     * Two fixes, one in the middle of the tilted view and one two kilometres back, behind the eye: the
     * line is drawn from the first down to the foot of the screen, cut at the near plane, not dropped.
     */
    @Test
    fun aLineRunningBehindTheEyeReachesTheFootOfTheScreen() {
        fun fix(lat: Double) = TrackPointEntity(
            trackId = 9,
            timestamp = 0,
            lat = lat,
            lon = 10.0,
            altitudeM = null,
            accuracyM = 4f,
            speedMps = 1.25f,
            provider = "gps",
            accepted = true,
            movementType = RouteMovement.WALKING.name,
        )
        val walk = drawnRoute(listOf(fix(45.0), fix(45.0 - 2_000 / 111_320.0)), DAY_MAP)
        val size = Size(1000f, 2000f)
        val camera = TiltCamera(mercatorX(10.0), mercatorY(45.0), 1e8, 0f, 45f, size, 1f, 0f)
        val bitmap = createBitmap(1000, 2000)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
            drawRouteTilted(walk, null, TiltGround(null, null, 1f), camera, DAY_MAP)
        }
        val foot = (400 until 600).count { x -> (bitmap[x, 1995] ushr 24) > 0 }
        assertTrue("$foot pixels of line at the foot", foot > 0)
    }

    /**
     * Three fixes walking in from past the fog: the second stands exactly on its edge, so the segment to
     * it has nothing in the fog. The line from the second to the third starts at the second, not at the
     * screen's corner where a path with no start of its own would begin.
     */
    @Test
    fun aLineStartingOnTheFogsEdgeStartsAtItsFix() {
        fun fix(lon: Double) = TrackPointEntity(
            trackId = 9,
            timestamp = 0,
            lat = 0.0,
            lon = lon,
            altitudeM = null,
            accuracyM = 4f,
            speedMps = 1.25f,
            provider = "gps",
            accepted = true,
            movementType = RouteMovement.WALKING.name,
        )
        val walk = drawnRoute(listOf(fix(90.0), fix(45.0), fix(0.0)), DAY_MAP)
        val size = Size(1000f, 2000f)
        val camera = TiltCamera(0.5, 0.5, 1024.0, 0f, 45f, size, 1f, 0f)
        val bitmap = createBitmap(1000, 2000)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
            drawRouteTilted(walk, null, TiltGround(null, null, 1f), camera, DAY_MAP, fog = 128f)
        }
        val inked = (0 until 2000 step 4).flatMap { y ->
            (0 until 1000 step 4).filter { x -> (bitmap[x, y] ushr 24) > 0 }.map { it to y }
        }
        val middle = FloatArray(3)
        assertTrue(camera.project(0.5, 0.5, 0f, middle))
        assertTrue("ink at ${inked.take(5)}", inked.isNotEmpty() && inked.all { (_, y) -> abs(y - middle[1]) < 14f })
    }

    /**
     * Two fixes two kilometres apart either side of a ridge, as a chord over a stretch the receiver lost
     * would be: the line goes over the ridge on the ground, not through it in a straight line.
     */
    @Test
    fun aLongSegmentGoesOverTheRidgeBetweenItsEnds() {
        fun fix(lon: Double) = TrackPointEntity(
            trackId = 9,
            timestamp = 0,
            lat = 45.0,
            lon = lon,
            altitudeM = null,
            accuracyM = 4f,
            speedMps = 1.25f,
            provider = "gps",
            accepted = true,
            movementType = RouteMovement.WALKING.name,
        )
        val metresPerDegree = 111_320.0 * cos(PI / 4)
        val walk = drawnRoute(listOf(fix(10.0 - 1_000 / metresPerDegree), fix(10.0 + 1_000 / metresPerDegree)), DAY_MAP)
        // One cell of 300 m at the column under the middle, a tent some 2.6 km wide.
        val cell = 1.0 / 60
        val middleColumn = ((10.0 + 180) / cell).toInt()
        val heights = FloatArray(9 * 9) { if (it % 9 == 4) 300f else 0f }
        val cells = ReliefCells(heights, 9, 9, ((90 - 45.0) / cell).toInt() - 4, middleColumn - 4, cell)
        val ground = TiltGround(ReliefFrame(cells), null, 1f)
        val size = Size(1000f, 2000f)
        val camera = TiltCamera(mercatorX(10.0), mercatorY(45.0), 1e7, 0f, 38f, size, 1f, 0f)
        val bitmap = createBitmap(1000, 2000)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
            drawRouteTilted(walk, null, ground, camera, DAY_MAP)
        }
        val ridge = FloatArray(3)
        val top = ground.heightAt(mercatorX(10.0), mercatorY(45.0))
        assertTrue(camera.project(mercatorX(10.0), mercatorY(45.0), top + 6f, ridge))
        val column = ridge[0].toInt()
        val inked = (0 until 2000).filter { y -> (bitmap[column, y] ushr 24) > 0 }
        assertTrue(
            "line at ${inked.minOrNull()}..${inked.maxOrNull()}, ridge at ${ridge[1]}",
            inked.any {
                abs(it - ridge[1]) <
                    8
            },
        )
    }

    /**
     * The camera at the ground's own scale already, and the walk's climb, raised eightfold on its own,
     * standing some 90 m higher under the eye than at the middle: the walk's raising gives way until the
     * middle stays on screen.
     */
    @Test
    fun aWalksRaisingGivesWayToKeepTheMiddleOnScreen() {
        val camera = TiltCamera(0.5, 0.5, 1e8, 0f, 20f, Size(1080f, 2400f), 3.5f, 0f)
        // 30 px a texel, the grid reaching past the eye some 1,300 m behind the middle.
        val texel = 3e-7
        val rows = 400
        val columns = 400
        val left = 0.5 - columns / 2 * texel
        val top = 0.5 - rows / 2 * texel
        // The climb rises toward the camera's eye, south of the middle.
        val metres = FloatArray(rows * columns) { (it / columns - rows / 2).coerceAtLeast(0) * 0.6f }
        val climb = RouteDetail(left, top, texel, columns, rows, metres)
        val flat = RouteDetail(left, top, texel, columns, rows, FloatArray(rows * columns))
        val walk =
            WalkGround(1, WalkLayer(flat, DoubleArray(0)), WalkLayer(climb, DoubleArray(0)), 0L, false, 30f, 0.0)
        val ground = TiltGround(null, walk, 8f)
        assertTrue("the climb under the eye", climb.at(camera.eyeX, camera.eyeY) > 20f)
        val held = ground.heldUnder(camera)
        val stood = camera.standingOn(held)
        assertEquals(held.heightAt(camera.centerX, camera.centerY), stood.baseM, 1e-3f)
        assertTrue("raised ${held.gain}×", held.gain < 8f)
    }

    /** Laid for a walk still recording, the ground serves the fixes it was laid for as more arrive, and only those. */
    @Test
    fun aRecordingWalkKeepsTheGroundLaidForItsFirstFixes() {
        val points = walk(700)
        val laid = checkNotNull(walkGround(drawnRoute(points.take(500), DAY_MAP), relief = null))
        assertTrue(laid.laysFirstOf(points.take(500)))
        assertTrue(laid.laysFirstOf(points))
        assertTrue(!laid.laysFirstOf(points.drop(1)))
        assertTrue(!laid.laysFirstOf(points.take(400)))
    }

    /** What the GPU reads from each layer's picture is what the CPU stands the walk on, to a step of the packing. */
    @Test
    fun theLayersPicturesHoldWhatTheCpuReads() {
        val laid = checkNotNull(walkGround(drawnRoute(walk(500), DAY_MAP), relief = null))
        listOf(laid.offset, laid.climb).forEach { layer ->
            val detail = layer.detail
            assertEquals(detail.columns, layer.bitmap.width)
            assertEquals(detail.rows, layer.bitmap.height)
            for (row in 0 until detail.rows step 7) {
                for (column in 0 until detail.columns step 7) {
                    val read = unpackHeight(layer.bitmap[column, row], detail.low, detail.span)
                    val x = detail.left + (column + 0.5) * detail.texel
                    val y = detail.top + (row + 0.5) * detail.texel
                    assertEquals(detail.at(x, y), read, detail.span / 65_535f * 1.01f)
                }
            }
        }
        // The hump stands on the walk in the climb, raised as the walk's own.
        assertTrue(laid.climb.along.max() - laid.climb.along.min() in 8f..13f)
    }

    /**
     * A level walk on the barometer, then after a pause one receiver reading of 680 m where it ended: that
     * reading weighs nothing in the layers, and is no climb to raise the ground or widen the frame for.
     */
    @Test
    fun aReadingThatWeighsNothingIsNoClimbLaid() {
        val level = walk(500).map { it.copy(barometricAltitudeM = 225f, altitudeM = 180.0, altitudeMsl = true) }
        val alone = level.last().copy(
            timestamp = level.last().timestamp + 600_000,
            barometricAltitudeM = null,
            altitudeM = 680.0,
            segmentStart = true,
        )
        val laid = checkNotNull(walkGround(drawnRoute(level + alone, DAY_MAP), null))
        assertTrue("climb laid ${laid.climbM} m", laid.climbM < 5f)
    }

    /** A fix thrown four kilometres off and back weighs nothing, and the walk is raised for its own size. */
    @Test
    fun aThrownFixIsNoPartOfTheWalksSize() {
        val clean = walk(500)
        val thrown = clean.mapIndexed { index, fix ->
            if (index == 250) fix.copy(lon = fix.lon + 4_000.0 / (111_320.0 * cos(PI / 4))) else fix
        }
        val plain = checkNotNull(walkGround(drawnRoute(clean, DAY_MAP), null))
        val withThrow = checkNotNull(walkGround(drawnRoute(thrown, DAY_MAP), null))
        assertEquals(plain.extent, withThrow.extent, plain.extent * 0.01)
    }
}

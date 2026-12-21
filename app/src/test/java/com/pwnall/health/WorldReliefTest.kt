package com.pwnall.health

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * The relief under the map: the tile format tools/world-relief.py writes, the asset that ships, and
 * the light the phone shades it with.
 */
class WorldReliefTest {
    /**
     * A tile tools/range_coder.py coded, 16 cells a side in blocks of 8 read to 6, 12 and 24 m and one
     * left as sea: a slope, a ridge, a pit below the sea and a corner of sea. Every cell comes back
     * within half its block's step of the heights coded, and the sea exactly at sea level.
     */
    @Test
    fun aTileReadsBackWithinHalfItsSteps() {
        val bytes = byteArrayOf(
            0, 5, 124, -86, -79, -26, 85, -26, -61, -22, -1, 14, 8, 121, -115, -47, -110,
            -37, 102, 27, -59, -24, -69, 26, -18, 56, -84, -86, 73, 22, -3, 96, 95, -94,
            -106, 44, -17, 105, 98, 25, -29, -64, -71, -23, 48, -128, -36, 78, -74, -96,
        )
        val level = ReliefLevel(60, 16, 8, false, 1, 1, LongArray(1), IntArray(1))

        val tile = decodeReliefTile(bytes, level, RELIEF_STEPS)

        assertEquals(listOf(0, 1, 2, 4), tile.kinds.toList())
        for (cell in 0 until 16 * 16) checkCell(tile, cell % 16, cell / 16)
    }

    private fun checkCell(tile: ReliefTile, col: Int, row: Int) {
        val cell = row * 16 + col
        val coded = when {
            row < 3 && col < 4 -> 0.0
            row == 3 && col == 3 -> -55.0
            else -> 100.0 + col * 7 - row * 3 + if (col == 8) 800 else 0
        }
        val kind = tile.kinds[row / 8 * 2 + col / 8]
        if (kind == RELIEF_STEPS.size || coded == 0.0) {
            assertTrue("cell $col, $row is sea", tile.sea[cell])
        } else {
            assertTrue("cell $col, $row is land", !tile.sea[cell])
            assertEquals("cell $col, $row", coded, tile.values[cell].toDouble(), RELIEF_STEPS[kind] / 2.0)
        }
    }

    /**
     * A file of two levels from tools/world-relief.py: 90° cells, four by two, and a level of 22.5°
     * cells refining them, detail coded over its western tile only. The finer level is the coarser one
     * blended between its cells' middles in whole metres, as the builder blended it, plus the detail
     * where there is some — the same heights to the metre — and the eastern tile is the blend alone.
     */
    @Test
    fun aRefiningLevelIsTheCoarserBlendedPlusItsDetail() {
        val bytes = byteArrayOf(
            80, 87, 78, 82, 69, 76, 50, 4, 6, 12, 24, 48, 2, -96, -29, 19, 4, 2, 0, 1, 1, 14, -24, -8, 4, 8, 4, 1, 2, 1,
            25, 0, 0, 15, -76, 21, 108, 78, -78, -55, 98, -62, 106, -55, -8, 0, 0, 6, -66, -122, -74, 16, -75, 63, -124,
            -78, 43, 80, 58, 48, 12, -5, 67, 94, -42, -78, -123, -63, -6, 9, 0,
        )
        val coarse = floatArrayOf(0f, 102f, 150f, 918f, 42f, 222f, 606f, 1494f)
        val fine = intArrayOf(
            0, 163, 61, 62, 64, 77, 120, 156, 132, 144, 246, 438, 630, 822, 803, 574,
            356, 151, 49, 56, 52, 77, 108, 156, 132, 144, 246, 438, 630, 822, 803, 574,
            369, 146, 37, 41, 39, 67, 116, 163, 173, 196, 305, 501, 696, 892, 867, 621,
            417, 162, 38, 47, 50, 83, 145, 212, 256, 299, 423, 626, 829, 1032, 994, 715,
            496, 183, 45, 83, 90, 128, 185, 274, 338, 403, 540, 751, 962, 1173, 1122, 809,
            556, 210, 58, 101, 137, 156, 250, 359, 421, 506, 658, 876, 1095, 1313, 1249, 903,
            587, 224, 65, 110, 149, 194, 270, 414, 462, 558, 717, 939, 1161, 1383, 1313, 950,
            587, 224, 65, 110, 149, 194, 270, 390, 462, 558, 717, 939, 1161, 1383, 1313, 950,
        ).map(Int::toFloat).toFloatArray()
        val relief = parseWorldRelief { ByteArrayInputStream(bytes) }

        assertEquals(listOf(false, true), relief.levels.map { it.refines })
        assertArrayEquals(coarse, relief.heights(0, 0, 2, 0, 4), 0f)
        assertArrayEquals(fine, relief.heights(1, 0, 8, 0, 16), 0f)
        // Round the antimeridian the columns run on, and a window's cells are the whole level's.
        val across = relief.heights(1, 2, 3, -2, 4)
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                assertEquals(fine[(row + 2) * 16 + (col + 14) % 16], across[row * 4 + col], 0f)
            }
        }
        // The finer level is painted wherever the texture allows, detail or none: away from its detail it
        // is the coarser ground at finer cells, so a walk and a screen read one level and one ground.
        val east = Rect(0.78f, 0.3f, 0.8f, 0.4f)
        val west = Rect(0.2f, 0.3f, 0.3f, 0.4f)
        assertEquals(1, relief.levelWithin(east, 1))
        assertEquals(1, relief.levelWithin(west, 1))
    }

    @Test
    fun theMedianEdgeDetectorTakesTheEdgeOrThePlane() {
        // A corner above both neighbours: an edge falling away, so the lower of the two.
        assertEquals(3, medPrediction(west = 3, north = 5, corner = 9))
        // Below both: an edge rising, so the higher.
        assertEquals(5, medPrediction(west = 3, north = 5, corner = 1))
        // Between them: the plane through all three.
        assertEquals(4, medPrediction(west = 3, north = 5, corner = 4))
    }

    @Test
    fun aFileThatIsNotOneIsRefused() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            parseWorldRelief { ByteArrayInputStream("PWNMAP3".toByteArray()) }
        }
        assertEquals("not a world relief", error.message)
    }

    /**
     * The asset that ships, read by the code that reads it on a phone: four levels, coarse to fine,
     * and the heights of places whose heights are known. This is the check that fails when
     * tools/world-relief.py and the reader stop agreeing.
     */
    @Test
    fun theShippedReliefReadsTheGroundItShouldRead() {
        val file = sequenceOf("src/main/assets", "app/src/main/assets")
            .map { File(it, WORLD_RELIEF_ASSET) }
            .first(File::isFile)
        val bytes = file.readBytes()
        val relief = parseWorldRelief { ByteArrayInputStream(bytes) }

        // Sixteen, eight and four minutes, then the one minute itself: the two-minute level is left out.
        // Then the towns' fifteen seconds, which refine the minute where people are.
        assertEquals(listOf(960, 480, 240, 60, 15), relief.levels.map { it.cellSeconds })
        assertEquals(listOf(false, false, false, false, true), relief.levels.map { it.refines })
        val finest = relief.levels.indexOfLast { !it.refines }

        fun height(latitude: Double, longitude: Double): Float {
            val level = relief.levels[finest]
            val row = ((90.0 - latitude) / level.cellDegrees).toInt()
            val column = ((longitude + 180.0) / level.cellDegrees).toInt()
            return relief.heights(finest, row, 1, column, 1).single()
        }

        // The Everest massif, averaged over a two-minute cell, is still far above anything else.
        assertTrue(height(27.99, 86.93) > 6_000f)
        // Bratislava stands on the Danube at about 140 m.
        assertTrue(height(48.15, 17.11) in 100f..260f)
        // The Atlantic is sea, and the sea is drawn flat at sea level.
        assertEquals(0f, height(0.0, -30.0), 0f)
        // ETOPO holds Baikal's bed, far below the sea; filled to its shores the lake is a surface
        // near its true 456 m, so its banks are not drawn as the rim of a pit.
        assertTrue(height(53.5, 108.2) in 400f..560f)
        // The Dead Sea's shore is the lowest dry ground there is, and stays below the sea.
        assertTrue(height(31.5, 35.5) < -100f)
        // Left out with the map: Greenland's ice cap and Antarctica's read as sea.
        assertEquals(0f, height(72.0, -40.0), 0f)
        assertEquals(0f, height(-80.0, 30.0), 0f)
    }

    @Test
    fun columnsRunOnRoundTheAntimeridian() {
        val file = sequenceOf("src/main/assets", "app/src/main/assets")
            .map { File(it, WORLD_RELIEF_ASSET) }
            .first(File::isFile)
        val bytes = file.readBytes()
        val relief = parseWorldRelief { ByteArrayInputStream(bytes) }
        val level = relief.levels.first()
        // 67° N, where Chukotka runs across the seam: ground on both sides of it, not sea.
        val row = 86

        // Two columns either side of the seam, read in one window from west of it, are the last two
        // and the first two columns of the level.
        val across = relief.heights(0, row, 1, -2, 4)
        val west = relief.heights(0, row, 1, level.columns - 2, 2)
        val east = relief.heights(0, row, 1, 0, 2)
        assertTrue(across.all { it > 100f })
        assertArrayEquals(west + east, across, 0f)
    }

    /**
     * The map, its relief, its forests and its towns ship inside the APK, in the 40 MB [WORLD_MAP_ASSET]
     * says the lot may weigh. A rebuild of any one of them that grows past it fails here rather than
     * quietly in the size of every download.
     */
    @Test
    fun theFourMapFilesStayInsideTheirFortyMegabytes() {
        val assets = sequenceOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .first { File(it, WORLD_MAP_ASSET).isFile }
        val files = listOf(WORLD_MAP_ASSET, WORLD_RELIEF_ASSET, WORLD_FOREST_ASSET, WORLD_TOWNS_ASSET)
            .map { File(assets, it) }

        assertTrue(files.filterNot(File::isFile).toString(), files.all(File::isFile))
        val bytes = files.sumOf { it.length() }
        assertTrue("the map weighs $bytes bytes", bytes <= 40_000_000L)
    }

    @Test
    fun theLevelChosenIsTheCoarsestWhoseCellsStayAFewPixelsAcross() {
        val levels = listOf(960, 480, 240, 120).map {
            ReliefLevel(it, 256, 16, false, 1, 1, LongArray(1), IntArray(1))
        }
        val relief = WorldRelief({ ByteArrayInputStream(ByteArray(0)) }, levels)

        // A view of the whole world, before the first layout too, takes the coarsest.
        assertEquals(0, relief.levelFor(Double.MAX_VALUE))
        assertEquals(0, relief.levelFor(0.1))
        // A street zoom past every level falls back to the finest.
        assertEquals(3, relief.levelFor(1e-6))
        // In between, the cell may span up to four pixels: four minutes of arc at a fiftieth of a
        // degree a pixel, two at a hundredth.
        assertEquals(2, relief.levelFor(0.02))
        assertEquals(3, relief.levelFor(0.01))
    }

    @Test
    fun flatGroundKeepsItsTintAtAnyHeight() {
        val palette = DAY_MAP.relief
        palette.heights.forEachIndexed { index, height ->
            assertEquals(palette.colors[index].toArgb(), shade(height, 0.0, 0.0, palette))
        }
    }

    @Test
    fun aSlopeFacingTheLightIsLighterThanOneFacingAway() {
        val palette = DAY_MAP.relief
        // Rising to the south-east faces north-west, toward the light; rising to the north-west
        // faces away from it.
        val lit = Color(shade(500f, 0.3, -0.3, palette))
        val dark = Color(shade(500f, -0.3, 0.3, palette))
        val flat = Color(shade(500f, 0.0, 0.0, palette))
        assertTrue(lit.luminance() > flat.luminance())
        assertTrue(dark.luminance() < flat.luminance())
    }

    /**
     * Turned with the map, the light stays at the screen's upper left: sent from the south-east, it
     * lifts the slope the north-west light shadows, so a ridge keeps its shape whichever way one faces.
     */
    @Test
    fun theLightCanComeFromAnySide() {
        val palette = DAY_MAP.relief
        // Rising to the north-west faces south-east.
        val fromNorthWest = Color(shade(500f, -0.3, 0.3, palette))
        val fromSouthEast = Color(shade(500f, -0.3, 0.3, palette, lightEast = 0.5, lightNorth = -0.5))
        assertTrue(fromSouthEast.luminance() > Color(shade(500f, 0.0, 0.0, palette)).luminance())
        assertTrue(fromNorthWest.luminance() < fromSouthEast.luminance())
    }

    @Test
    fun theCoarserTheCellTheSteeperTheSlopesAreDrawn() {
        val cells = listOf(120, 240, 480, 960).map { exaggeration(it / 3_600.0 * 111_320.0) }
        assertEquals(cells.sorted(), cells)
        assertTrue(cells.first() > 1.0)
    }

    @Test
    fun aMixLandsBetweenItsEnds() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(black, mixArgb(black, white, 0.0))
        assertEquals(white, mixArgb(black, white, 1.0))
        assertEquals(0xFF808080.toInt(), mixArgb(black, white, 0.5))
    }

    @Test
    fun latitudeIsMercatorRunBackwards() {
        listOf(-80.0, -45.0, 0.0, 12.5, 48.15, 85.0).forEach {
            assertEquals(it, latitudeAt(mercatorY(it)), 1e-9)
        }
    }

    /**
     * The picture is shaded a cell row at a time, as its texel rows pass, instead of whole before it
     * is laid onto the map's rows. It has to come out as it did: every texel row the blend of the two
     * shaded cell rows round its latitude, and its heights in grey. Far north, where Mercator lays
     * several texel rows on one cell row and the rows held in hand are passed by and swapped.
     */
    @Test
    fun aPictureShadedRowByRowIsThePictureShadedWhole() {
        val rows = 12
        val columns = 5
        val firstRow = 5
        val cell = 2.0
        val heights = FloatArray(rows * columns) { (it / columns * 90 - it % columns * 35).toFloat() }
        val cells = ReliefCells(heights, rows, columns, firstRow, firstColumn = 40, cellDegrees = cell)
        val palette = DAY_MAP.relief
        val shader = RowShader(cells, palette, RELIEF_LIGHT_FROM)
        val whole = Array(rows) { row -> IntArray(columns).also { shader.paint(row, it) } }
        val low = heights.min()
        val span = heights.max() - low
        val frame = ReliefFrame(cells)

        var seen = 0
        frame.rows(palette, RELIEF_LIGHT_FROM) { y, tints, greys ->
            val latitude = latitudeAt(frame.top + (y + 0.5) * frame.texelY)
            val exact = ((90.0 - latitude) / cell - 0.5 - firstRow).coerceIn(0.0, rows - 1.0)
            val above = exact.toInt()
            val below = (above + 1).coerceAtMost(rows - 1)
            val share = exact - above
            assertArrayEquals("row $y", IntArray(columns) { mixArgb(whole[above][it], whole[below][it], share) }, tints)
            val grey = IntArray(columns) {
                val metres = heights[above * columns + it] * (1 - share) + heights[below * columns + it] * share
                packHeight(metres.toFloat(), low, span)
            }
            assertArrayEquals("grey $y", grey, greys)
            greys.forEachIndexed { x, argb ->
                val metres = heights[above * columns + x] * (1 - share) + heights[below * columns + x] * share
                assertEquals(
                    "two bytes of height at $x",
                    metres,
                    unpackHeight(argb, low, span).toDouble(),
                    span / 65_535.0,
                )
            }
            seen++
        }
        assertEquals(frame.height, seen)
        assertTrue("several texel rows to a cell row up here", frame.height > rows + 2)
    }

    /**
     * A walk's climb is measured against the cells round the walk, and the screen draws the cells
     * round the view: two pictures cut from one level at different places. Where both reach, they
     * have to be one ground, or the walk stands on a surface the screen does not show.
     */
    @Test
    fun picturesCutFromOneLevelAtDifferentPlacesAreOneGround() {
        val cell = 1.0 / 60
        fun window(firstRow: Int, rows: Int, firstColumn: Int, columns: Int): ReliefFrame {
            val heights = FloatArray(rows * columns) {
                val row = firstRow + it / columns
                val column = firstColumn + it % columns
                (sin(row * 0.7) * 400 + cos(column * 1.3) * 250 + (row * 31 + column * 17) % 90).toFloat()
            }
            return ReliefFrame(ReliefCells(heights, rows, columns, firstRow, firstColumn, cell))
        }
        val walk = window(firstRow = 2_700, rows = 40, firstColumn = 11_400, columns = 30)
        val view = window(firstRow = 2_713, rows = 90, firstColumn = 11_391, columns = 75)
        val north = mercatorY(90.0 - 2_716 * cell)
        val south = mercatorY(90.0 - 2_736 * cell)
        val west = 11_404 * cell / 360
        val east = 11_426 * cell / 360
        for (i in 0..40) {
            for (j in 0..40) {
                val x = west + (east - west) * i / 40
                val y = north + (south - north) * j / 40
                assertEquals("at $i, $j", walk.heightAt(x, y), view.heightAt(x, y), 1e-3f)
            }
        }
    }

    /** At each texel's middle the CPU's ground is the height the GPU's picture holds there. */
    @Test
    fun theFramesGroundIsThePictureItWrites() {
        val rows = 12
        val columns = 5
        val heights = FloatArray(rows * columns) { (it / columns * 90 - it % columns * 35).toFloat() }
        val frame = ReliefFrame(ReliefCells(heights, rows, columns, 5, 40, 2.0))
        frame.rows(DAY_MAP.relief, RELIEF_LIGHT_FROM) { y, _, greys ->
            greys.forEachIndexed { x, argb ->
                val at = frame.heightAt(frame.left + (x + 0.5) * frame.texelX, frame.top + (y + 0.5) * frame.texelY)
                assertEquals("texel $x, $y", unpackHeight(argb, frame.low, frame.span), at, frame.span / 65_535f)
            }
        }
    }

    /**
     * A terrace's riser is spread into a ramp within half a step of what was read; flat ground and
     * the sea stay put.
     */
    @Test
    fun terracesAreSmoothedWithinHalfAStep() {
        val columns = 30
        val rows = 3
        val read = FloatArray(rows * columns) { index ->
            val col = index % columns
            when {
                col < 5 -> 0f
                col < 17 -> 120f
                else -> 144f
            }
        }
        // The sea is read to no step at all; the land to 24 m.
        val smooth = unterraced(read, rows, columns, FloatArray(read.size) { if (read[it] == 0f) 0f else 24f })
        read.indices.forEach { assertEquals(read[it], smooth[it], 12f + 1e-4f) }
        (0 until 5).forEach { assertEquals(0f, smooth[columns + it], 0f) }
        val middle = (5 until columns).map { smooth[columns + it] }
        assertTrue(
            "the riser, ${middle.zipWithNext { a, b -> b - a }.max()} m",
            middle.zipWithNext { a, b -> b - a }.max() < 12f,
        )
        assertEquals(144f, smooth[columns + columns - 1], 1e-4f)
    }

    /** Land read as 0 m is land: among neighbours read as 6 m it rises within half its step, as land does. */
    @Test
    fun landReadAtNothingIsSmoothedAsLand() {
        val read = FloatArray(9) { if (it == 4) 0f else 6f }
        val smooth = unterraced(read, 3, 3, FloatArray(9) { 6f })
        assertTrue("the cell at ${smooth[4]} m", smooth[4] > 2f && smooth[4] <= 3f + 1e-4f)
    }

    private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}

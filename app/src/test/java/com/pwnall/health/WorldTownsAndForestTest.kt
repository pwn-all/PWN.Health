package com.pwnall.health

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.floor

class WorldTownsAndForestTest {
    private fun asset(name: String): File =
        sequenceOf("src/main/assets", "app/src/main/assets").map { File(it, name) }.first(File::isFile)

    private fun varint(out: ByteArrayOutputStream, value: Int) {
        var left = value
        while (left >= 0x80) {
            out.write((left and 0x7F) or 0x80)
            left = left ushr 7
        }
        out.write(left)
    }

    /**
     * A mask of one level under [magic], 90° cells in one tile of 4 by 4, set only in its second row's
     * fourth cell: the tile as tools/range_coder.py codes it.
     */
    private fun mask(magic: String): ByteArray {
        val tile = byteArrayOf(0, -123, 81, -33, -75, 96)
        val file = ByteArrayOutputStream()
        file.write(magic.toByteArray())
        varint(file, 1) // levels
        varint(file, 90 * 3_600) // cell seconds
        varint(file, 4) // tile cells
        varint(file, 1) // tiles across
        varint(file, 1) // tiles down
        varint(file, tile.size)
        file.write(tile)
        return file.toByteArray()
    }

    @Test
    fun aTownMaskReadsAsTheForestsDo() {
        // The cell from 90° E to 180° E and from the equator to 90° S.
        val bytes = mask("PWNTOWN4")
        val towns = parseWorldTowns { ByteArrayInputStream(bytes) }

        assertEquals(1, towns.levels.size)
        assertEquals(listOf(false, false, false, false, false, false, false, true), towns.cells(0, 0, 2, 0, 4).toList())
        // Round the antimeridian, as an unwrapped route reads it: the column east of the last is the first.
        assertEquals(listOf(true, false), towns.cells(0, 1, 1, 3, 2).toList())
        // A forest's file is not a map of towns.
        val forest = mask("PWNFOR2")
        assertThrows(IllegalArgumentException::class.java) { parseWorldTowns { ByteArrayInputStream(forest) } }
    }

    private fun town(towns: WorldTowns, latitude: Double, longitude: Double): Boolean {
        val finest = towns.levels.lastIndex
        val cell = towns.levels[finest].cellDegrees
        val row = floor((90.0 - latitude) / cell).toInt()
        val column = floor((longitude + 180.0) / cell).toInt()
        return towns.cells(finest, row, 1, column, 1)[0]
    }

    /**
     * A village of about a thousand must not show as a blot three kilometres north of it, in fields:
     * Natural Earth does not have the village at all, and such a blot is one of its 1 km satellite
     * pixels' guesses.
     */
    @Test
    fun aVillageSitsWhereTheVillageIs() {
        val towns = parseWorldTowns { ByteArrayInputStream(asset(WORLD_TOWNS_ASSET).readBytes()) }
        assertTrue("the village's centre", town(towns, 48.836, 16.5))
        assertTrue("the fields to the north", !town(towns, 48.867, 16.506))
    }

    /**
     * A patch for the flat map: Brno's old town in it at the finest level, a level picked by how many
     * pixels a cell spans, an empty region refused, and one past a few views of cells refused rather
     * than allocated.
     */
    @Test
    fun aTownPatchIsReadForItsRegionOnly() {
        val towns = parseWorldTowns { ByteArrayInputStream(asset(WORLD_TOWNS_ASSET).readBytes()) }
        val x = mercatorX(16.608).toFloat()
        val y = mercatorY(49.195).toFloat()
        val half = 1e-5f
        val patch = towns.patch(towns.levels.lastIndex, Rect(x - half, y - half, x + half, y + half))
        assertTrue("Brno's cells", patch.cells.any { it })
        assertEquals(towns.levels.lastIndex, towns.levelForPixels(1e-4))
        assertEquals(0, towns.levelForPixels(1.0))
        assertTrue(runCatching { towns.patch(0, Rect(0.6f, 0.5f, 0.4f, 0.5f)) }.isFailure)
        assertTrue(runCatching { towns.patch(towns.levels.lastIndex, Rect(-0.5f, -0.5f, 1.5f, 1.5f)) }.isFailure)
    }

    @Test
    fun theShippedTownsHoldTheWorldsTownsButNotAntarcticas() {
        val towns = parseWorldTowns { ByteArrayInputStream(asset(WORLD_TOWNS_ASSET).readBytes()) }
        assertEquals(listOf(240, 60, 15), towns.levels.map { it.cellSeconds })
        // Brno's old town, and Cairo's on both banks of the Nile; the desert beyond Cairo is not.
        assertTrue("Brno", town(towns, 49.195, 16.608))
        assertTrue("Cairo", town(towns, 30.044, 31.236))
        assertTrue("Giza", town(towns, 30.013, 31.208))
        assertTrue("the Western Desert", !town(towns, 29.9, 30.8))
        // Nothing past 60° S.
        val finest = towns.levels.last()
        val south = floor((90.0 + 60.0) / finest.cellDegrees).toInt()
        assertTrue(towns.cells(towns.levels.lastIndex, south + 1, 200, 0, finest.columns).none { it })
    }

    /**
     * A tile tools/range_coder.py wrote: 16 by 16, the north-west cell, the ninth of the fourth row and
     * a block of nine by four from the tenth row. The phone must read it back exactly as it was coded.
     */
    @Test
    fun aCellTileReadsBackAsTheBuilderCodedIt() {
        val bytes = byteArrayOf(0, 64, 0, 5, 66, 116, 97, 53, 31, -107, -81, 78, 44, -40)

        val cells = decodeCellTile(bytes, 16)

        val expected = BooleanArray(16 * 16)
        expected[0] = true
        expected[3 * 16 + 8] = true
        for (row in 9..12) for (column in 4..12) expected[row * 16 + column] = true
        assertEquals(expected.toList(), cells.toList())
    }

    /** The asset that ships, read by the code that reads it on a phone. */
    @Test
    fun theShippedForestsAreWhereTheForestsAre() {
        val file = asset(WORLD_FOREST_ASSET)
        val forest = parseWorldForest { ByteArrayInputStream(file.readBytes()) }
        assertEquals(listOf(960, 480, 240, 120, 30), forest.levels.map { it.cellSeconds })
        val finest = forest.levels.lastIndex

        fun forested(latitude: Double, longitude: Double): Boolean {
            val cell = forest.levels[finest].cellDegrees
            val row = floor((90.0 - latitude) / cell).toInt()
            val column = floor((longitude + 180.0) / cell).toInt()
            return forest.cells(finest, row, 1, column, 1)[0]
        }

        // The Black Forest, the taiga by Lake Baikal and the Amazon are forest.
        assertTrue(forested(48.30, 8.25))
        assertTrue(forested(52.00, 105.00))
        assertTrue(forested(-5.00, -62.00))
        // The Sahara, the North Sea and Greenland's ice are not.
        assertTrue(!forested(23.00, 10.00))
        assertTrue(!forested(56.00, 3.00))
        assertTrue(!forested(72.00, -40.00))
    }

    /** An empty window of cells is read without opening the asset at all. */
    @Test
    fun anEmptyWindowOpensNothing() {
        val bytes = asset(WORLD_TOWNS_ASSET).readBytes()
        var opened = 0
        val towns = parseWorldTowns {
            opened++
            ByteArrayInputStream(bytes)
        }
        val before = opened
        assertEquals(0, towns.cells(towns.levels.lastIndex, 10_000, 0, 47_100, 1).size)
        assertEquals(before, opened)
    }
}

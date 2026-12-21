package com.pwnall.health

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.core.graphics.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream

/** The finished bitmap must keep every class when its temporary CPU codes are released. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroundClassificationTest {
    private val region = Rect(0.25f, 0.25f, 0.75f, 0.75f)
    private val expected = listOf(
        "IILLLLLW",
        "IILLLWWW",
        "LLWWLWWW",
        "LLWWLLLW",
        "LLLLLLLW",
        "LLLLLLLW",
        "LLLLLSSW",
        "LLLLLSSW",
    )

    @Test
    fun holesAndLaterLayersKeepTheirClassesInTheFinishedBitmap() {
        val image = checkNotNull(classifyGround(map(), null, null, region, 1.0 / 16, 2))

        assertEquals(region, image.covers)
        assertEquals(2, image.level)
        assertPixels(image, expected)
    }

    @Test
    fun forestAndTownsOnlyReplaceLandAndForest() {
        val forest = allForest()
        val wooded = checkNotNull(classifyGround(map(), null, forest, region, 1.0 / 16, 2))
        assertPixels(wooded, expected.map { it.replace('L', 'F') })

        // Cover the whole fixture: water, ice and salt must survive both overlays.
        val built = checkNotNull(classifyGround(map(), allForest(), forest, region, 1.0 / 16, 2))
        assertPixels(built, expected.map { it.replace('L', 'T') })
    }

    @Test
    fun aTownWestOfTheAntimeridianAppearsInAnUnwrappedEasternView() {
        val view = Rect(0.875f, 0.25f, 1.125f, 0.5f)
        val land = MapLevel(0, view, listOf(listOf(outline(view))))
        val image = checkNotNull(classifyGround(land, westernmostTown(), null, view, 1.0 / 32, 3))

        // The town lies east of the antimeridian on this view, and only there.
        val town = Ground.TOWN.argb
        val marked = (0 until 8).flatMap { y -> (0 until 8).filter { image.bitmap[it, y] == town } }
        assertTrue(marked.isNotEmpty())
        assertTrue(marked.all { it >= 4 })
    }

    /** A world of 45° cells, eight across and four down, town only from 180° W to 135° W, 45° N to 0°. */
    private fun westernmostTown(): WorldTowns {
        // The tile as tools/range_coder.py codes it: 8 by 8, only the second row's first cell set.
        val packed = byteArrayOf(0, -98, 0, -109, -71, 36, 34)
        val level = ForestLevel(
            cellSeconds = 45 * 3_600,
            tileCells = 8,
            tilesX = 1,
            tilesY = 1,
            offsets = longArrayOf(0L),
            lengths = intArrayOf(packed.size),
        )
        return WorldForest({ ByteArrayInputStream(packed) }, listOf(level))
    }

    private fun map(): MapLevel = MapLevel(
        0,
        region,
        listOf(
            listOf(
                outline(Rect(0.25f, 0.25f, 0.6875f, 0.75f)),
                outline(Rect(0.375f, 0.375f, 0.5f, 0.5f)), // a hole in the land
            ),
            listOf(outline(Rect(0.5625f, 0.3125f, 0.6875f, 0.4375f))), // lake
            emptyList(), // rivers do not classify the ground
            listOf(outline(Rect(0.25f, 0.25f, 0.375f, 0.375f))), // glacier
            listOf(outline(Rect(0.5625f, 0.625f, 0.6875f, 0.75f))), // salt
        ),
    )

    private fun outline(box: Rect): MapLine = MapLine(
        floatArrayOf(box.left, box.top, box.right, box.top, box.right, box.bottom, box.left, box.bottom),
        box.left,
        box.top,
        box.right,
        box.bottom,
    )

    /** Two 2-by-2 forest tiles, every cell set, cover a four-column, two-row world grid. */
    private fun allForest(): WorldForest {
        // The tile as tools/range_coder.py codes it.
        val packed = byteArrayOf(0, 112, -1, -4, 0)
        val bytes = packed + packed
        val level = ForestLevel(
            cellSeconds = 90 * 3_600,
            tileCells = 2,
            tilesX = 2,
            tilesY = 1,
            offsets = longArrayOf(0L, packed.size.toLong()),
            lengths = intArrayOf(packed.size, packed.size),
        )
        return WorldForest({ ByteArrayInputStream(bytes) }, listOf(level))
    }

    private fun assertPixels(image: GroundImage, rows: List<String>) {
        assertEquals(rows.first().length, image.width)
        assertEquals(rows.size, image.height)
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, code ->
                val ground = when (code) {
                    'L' -> Ground.LAND
                    'W' -> Ground.WATER
                    'F' -> Ground.FOREST
                    'T' -> Ground.TOWN
                    'I' -> Ground.ICE
                    'S' -> Ground.SALT
                    else -> error("unknown fixture class: $code")
                }
                assertEquals("class at ($x, $y)", ground.argb, image.bitmap[x, y])
            }
        }
    }
}

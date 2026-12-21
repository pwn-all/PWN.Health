package com.pwnall.health

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.floor

/**
 * Where the ground is built up: a cell of fifteen seconds of arc, about 460 m north to south, is town
 * where a quarter of it is built up on ESA WorldCover 2021's ten-metre map (CC BY 4.0), and a place
 * GeoNames counts (CC BY 4.0) with nothing built near it is given a disc of the area its people
 * suggest. Written by `tools/world-towns.py` into `assets/world.towns` in the forests' format, with
 * two coarser levels for the wider views, and read as the forests are: a level and a region at a time.
 */
const val WORLD_TOWNS_ASSET = "world.towns"

/** The towns are a mask of cells as the forests are, and read by the same code. */
typealias WorldTowns = WorldForest

/** Reads the table of contents `tools/world-towns.py` writes. */
fun parseWorldTowns(open: () -> InputStream): WorldTowns = parseCellMask(open, TOWNS_MAGIC)

private const val TOWNS_MAGIC = "PWNTOWN4"

/**
 * The town cells of one level over a window of rows and columns, for the flat map to draw. Columns
 * run on round the antimeridian in either direction, as an unwrapped route does; [covers] is the part
 * of the map, in map units, the window was read for.
 */
class TownPatch(
    val level: Int,
    val cellDegrees: Double,
    val firstRow: Int,
    val rows: Int,
    val firstColumn: Int,
    val columns: Int,
    val cells: BooleanArray,
    val covers: Rect,
)

/** The level whose cells are at least two pixels of [degreesPerPixel] across, or the coarsest. */
fun WorldTowns.levelForPixels(degreesPerPixel: Double): Int =
    levels.indices.lastOrNull { levels[it].cellDegrees >= 2 * degreesPerPixel } ?: 0

/** The town cells of level [index] under [region], in map units. Blocking — never on the main thread. */
fun WorldTowns.patch(index: Int, region: Rect): TownPatch {
    require(!region.isEmpty) { "an empty region has no town cells" }
    val cell = levels[index].cellDegrees
    val north = latitudeAt(region.top.toDouble())
    val south = latitudeAt(region.bottom.toDouble())
    val firstRow = floor((NORTH_POLE - north) / cell).toInt().coerceIn(0, levels[index].rows - 1)
    val lastRow = floor((NORTH_POLE - south) / cell).toInt().coerceIn(0, levels[index].rows - 1)
    val firstColumn = floor((region.left * FULL_TURN) / cell).toInt()
    val lastColumn = floor((region.right * FULL_TURN) / cell).toInt()
    val rows = lastRow - firstRow + 1
    val columns = lastColumn - firstColumn + 1
    require(rows.toLong() * columns <= MAX_PATCH_CELLS) { "a town patch of $rows × $columns cells" }
    val cells = cells(index, firstRow, rows, firstColumn, columns)
    return TownPatch(index, cell, firstRow, rows, firstColumn, columns, cells, region)
}

private const val NORTH_POLE = 90.0

/** The most cells a patch is read in: a few views' worth at any level; more is a view not yet laid out. */
private const val MAX_PATCH_CELLS = 16_000_000L
private const val FULL_TURN = 360.0

/** One table of contents for the process, as the map's own — see [rememberWorldMap]. */
private var parsedWorldTowns: WorldTowns? = null

/** Null until the asset is read, or for good if it cannot be: the map then simply has no towns. */
@Composable
fun rememberWorldTowns(): WorldTowns? {
    val assets = LocalContext.current.applicationContext.assets
    return produceState(parsedWorldTowns) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { parseWorldTowns { assets.open(WORLD_TOWNS_ASSET) } }.getOrNull()
            }?.also { parsedWorldTowns = it }
        }
    }.value
}

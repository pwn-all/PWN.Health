package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * The lie of the land under the map: how high the ground stands, for the relief painted between the
 * land and the lines on it — slopes shaded as if lit from the north-west, the way every atlas lights
 * them, and the ground tinted by its height, so a range of mountains, a valley a river runs down and
 * a plain all read as what they are.
 *
 * Built from ETOPO 2022 (NOAA, public domain) by `tools/world-relief.py` into `assets/world.relief`:
 * heights only, four levels from sixteen minutes of arc a cell down to one, about 1.8 km north to
 * south — a mountain range, a valley, the slope a walk climbed — each block read to the step its
 * ground asks for, a plain to 6 m and a mountainside to 48; and over the towns a fifth, ETOPO's own
 * fifteen seconds, about 460 m, refining the minute where people walk: the hill a street climbs, the
 * ravine, the river's terrace. The colours and the light are worked out here, so the same heights
 * serve the day map and the night one. Like the lines, it is read a level and a region at a time —
 * see [heights].
 */
const val WORLD_RELIEF_ASSET = "world.relief"

/** What reading a window of a level's tiles needs: its grid, and where each tile lies in the file. */
interface TileLevel {
    val tileCells: Int
    val tilesX: Int
    val columns: Int
    val offsets: LongArray
    val lengths: IntArray
}

/**
 * One level's table of contents: its grid, its tiles and where each lies in the file. A level that
 * [refines] the one before it holds only the detail its finer cells add to that level's, and only
 * where it was written: elsewhere its cells are the coarser level's, blended between their middles.
 */
class ReliefLevel(
    val cellSeconds: Int,
    override val tileCells: Int,
    /** The cells a side of the blocks each tile's steps are chosen for. */
    val blockCells: Int,
    val refines: Boolean,
    override val tilesX: Int,
    val tilesY: Int,
    /** Where each tile starts in the file, row by row from the north-west; unused for a tile not stored. */
    override val offsets: LongArray,
    /** Each tile's length in bytes, 0 for a tile not stored: all sea, or for a refining level no detail. */
    override val lengths: IntArray,
) : TileLevel {
    override val columns: Int get() = FULL_TURN_SECONDS / cellSeconds
    val rows: Int get() = HALF_TURN_SECONDS / cellSeconds
    val cellDegrees: Double get() = cellSeconds / SECONDS_PER_DEGREE
}

/**
 * The relief's table of contents, read once; a level's tiles are read only when a view asks. [steps]
 * are the heights' quanta in metres a block may be read to, the finest first.
 */
class WorldRelief(
    private val open: () -> InputStream,
    val levels: List<ReliefLevel>,
    private val steps: IntArray = RELIEF_STEPS,
) {

    /**
     * The coarsest level whose cells span no more than [RELIEF_PIXELS_PER_CELL] pixels. The smoothing
     * that draws it spreads every cell over its neighbours, so finer than that is detail nobody sees
     * and a texture four times the size.
     */
    fun levelFor(degreesPerPixel: Double): Int =
        levels.indices.firstOrNull { levels[it].cellDegrees <= degreesPerPixel * RELIEF_PIXELS_PER_CELL }
            ?: levels.lastIndex

    /**
     * Heights in metres of the [rowCount] × [columnCount] cells of level [index] from [firstRow] and
     * [firstColumn], row by row. Columns run on round the antimeridian in either direction, as an
     * unwrapped route does; rows must lie inside the level. Blocking — never on the main thread.
     */
    fun heights(index: Int, firstRow: Int, rowCount: Int, firstColumn: Int, columnCount: Int): FloatArray =
        read(index, firstRow, rowCount, firstColumn, columnCount).heights

    /** As [heights], with each cell's step: the quantum its height was read to, 0 for the sea. */
    internal fun read(
        index: Int,
        firstRow: Int,
        rowCount: Int,
        firstColumn: Int,
        columnCount: Int,
        cache: ReliefTiles? = null,
    ): ReliefRead {
        // A window of no cells reads nothing.
        if (rowCount <= 0 || columnCount <= 0) return ReliefRead(FloatArray(0), FloatArray(0))
        val out = if (levels[index].refines) {
            coarseUnder(index, firstRow, rowCount, firstColumn, columnCount, cache)
        } else {
            ReliefRead(FloatArray(rowCount * columnCount), FloatArray(rowCount * columnCount))
        }
        return readOnto(index, firstRow, rowCount, firstColumn, out, cache)
    }

    /**
     * Level [index]'s tiles under a window from [firstRow] and [firstColumn], [rowCount] rows and as many
     * columns as [out] holds, read onto [out]: a heights level's cells over it, a refining level's added
     * to the coarser cells it already holds ([coarseUnder]).
     */
    internal fun readOnto(
        index: Int,
        firstRow: Int,
        rowCount: Int,
        firstColumn: Int,
        out: ReliefRead,
        cache: ReliefTiles? = null,
    ): ReliefRead {
        val level = levels[index]
        val columnCount = out.heights.size / rowCount
        // Each window column's column in the level; the tiles those fall in are the ones read.
        val column = IntArray(columnCount) { (firstColumn + it).mod(level.columns) }
        val window = Window(firstRow, rowCount, column, out)
        cache?.held(index, level, firstRow, rowCount, column)?.forEach { (ty, tx, tile) ->
            window.copy(tile, ty, tx, level, steps)
        }
        val held = { tile: Int -> cache?.tiles?.containsKey(cache.key(index, tile)) == true }
        readTiles(open, level, firstRow, rowCount, column, held) { bytes, ty, tx ->
            val tile = decodeReliefTile(bytes, level, steps)
            cache?.tiles?.set(cache.key(index, ty * level.tilesX + tx), tile)
            window.copy(tile, ty, tx, level, steps)
        }
        return out
    }

    /**
     * The cells of refining level [index] under a window as the level before it has them: each the
     * four coarser cells round its middle blended by how near each is, in whole metres, as the encoder
     * blended them, and read to the step of the coarser cell it lies in.
     */
    internal fun coarseUnder(
        index: Int,
        firstRow: Int,
        rowCount: Int,
        firstColumn: Int,
        columnCount: Int,
        cache: ReliefTiles? = null,
    ): ReliefRead {
        val coarse = levels[index - 1]
        val blend = Blend(coarse.cellSeconds / levels[index].cellSeconds)
        val top = blend.cellAbove(firstRow).coerceIn(0, coarse.rows - 1)
        val bottom = (blend.cellAbove(firstRow + rowCount - 1) + 1).coerceIn(0, coarse.rows - 1)
        val west = blend.cellAbove(firstColumn)
        val east = blend.cellAbove(firstColumn + columnCount - 1) + 1
        val under = read(index - 1, top, bottom - top + 1, west, east - west + 1, cache)
        val width = east - west + 1
        fun at(
            row: Int,
            column: Int,
        ) = under.heights[(row.coerceIn(0, coarse.rows - 1) - top) * width + column - west].toInt()
        val out = ReliefRead(FloatArray(rowCount * columnCount), FloatArray(rowCount * columnCount))
        for (row in 0 until rowCount) {
            val fine = firstRow + row
            val above = blend.cellAbove(fine)
            val down = blend.share(fine)
            val own = (Math.floorDiv(fine, blend.factor).coerceIn(0, coarse.rows - 1) - top) * width
            for (col in 0 until columnCount) {
                val fineColumn = firstColumn + col
                val left = blend.cellAbove(fineColumn)
                val across = blend.share(fineColumn)
                val sum =
                    (blend.span - down) * ((blend.span - across) * at(above, left) + across * at(above, left + 1)) +
                        down * ((blend.span - across) * at(above + 1, left) + across * at(above + 1, left + 1))
                out.heights[row * columnCount + col] = blend.of(sum).toFloat()
                out.steps[row * columnCount + col] = under.steps[own + Math.floorDiv(fineColumn, blend.factor) - west]
            }
        }
        return out
    }
}

/**
 * Tiles decoded while one picture is worked out, kept by level and tile so a strip after a strip, or a
 * coarser level read again under a finer one, decodes each tile once.
 */
internal class ReliefTiles {
    val tiles = HashMap<Long, ReliefTile>()

    fun key(level: Int, tile: Int): Long = (level.toLong() shl Int.SIZE_BITS) or tile.toLong()

    /** The tiles of [level], level [index], held under a window of [rowCount] rows from [firstRow] over [column]. */
    fun held(
        index: Int,
        level: ReliefLevel,
        firstRow: Int,
        rowCount: Int,
        column: IntArray,
    ): List<Triple<Int, Int, ReliefTile>> {
        val size = level.tileCells
        val tileColumns = column.map { it / size }.distinct()
        return (firstRow / size..(firstRow + rowCount - 1) / size).flatMap { ty ->
            tileColumns.mapNotNull { tx -> tiles[key(index, ty * level.tilesX + tx)]?.let { Triple(ty, tx, it) } }
        }
    }

    /** Lets go of level [level]'s tiles in tile rows before [row]: no strip still to come reads them. */
    fun dropRowsBefore(level: Int, row: Int, tilesX: Int) {
        tiles.keys.removeAll { (it ushr Int.SIZE_BITS).toInt() == level && (it and TILE_BITS).toInt() / tilesX < row }
    }
}

/**
 * A window's heights in metres and each cell's step, row by row; for a refining level, which cells its
 * own detail was coded for.
 */
internal class ReliefRead(
    val heights: FloatArray,
    val steps: FloatArray,
    val detail: BooleanArray = BooleanArray(heights.size),
)

/**
 * Where a finer cell's middle lies among the middles of cells [factor] times coarser, in [span]ths of
 * a coarse cell: the coarse cell north or west of it, and how far on toward the next. Integers only,
 * so the phone blends exactly as tools/world-relief.py did.
 */
private class Blend(val factor: Int) {
    val span = 2 * factor

    fun cellAbove(fine: Int): Int = Math.floorDiv(2 * fine + 1 - factor, span)

    fun share(fine: Int): Int = 2 * fine + 1 - factor - cellAbove(fine) * span

    /** A sum of four heights weighed in [span]ths each way, back to whole metres, rounded half up. */
    fun of(sum: Int): Int = Math.floorDiv(sum + span * span / 2, span * span)
}

/**
 * Reads, in file order, each tile of [level] under a window of [rowCount] rows from [firstRow] over
 * the level columns in [column], and hands its bytes with its tile row and column to [onTile]. A
 * tile of length 0 — all sea, no forest — is never read.
 */
internal inline fun readTiles(
    open: () -> InputStream,
    level: TileLevel,
    firstRow: Int,
    rowCount: Int,
    column: IntArray,
    skip: (tile: Int) -> Boolean = { false },
    onTile: (bytes: ByteArray, ty: Int, tx: Int) -> Unit,
) {
    // An empty window holds no tile: the row it would start on is not read for it.
    if (rowCount <= 0 || column.isEmpty()) return
    val size = level.tileCells
    val tileColumns = column.map { it / size }.distinct()
    val tileRows = (firstRow / size)..((firstRow + rowCount - 1) / size)
    val wanted = tileRows.flatMap { ty -> tileColumns.map { tx -> ty * level.tilesX + tx } }
        .filter { level.lengths[it] > 0 && !skip(it) }
        .sortedBy { level.offsets[it] }
    if (wanted.isEmpty()) return
    open().use { stream ->
        val data = DataInputStream(stream)
        var position = 0L
        wanted.forEach { tile ->
            skipFully(stream, level.offsets[tile] - position)
            val bytes = ByteArray(level.lengths[tile])
            data.readFully(bytes)
            position = level.offsets[tile] + bytes.size
            onTile(bytes, tile / level.tilesX, tile % level.tilesX)
        }
    }
}

/** The rows and columns a [WorldRelief.read] call asked for, and the arrays it fills. */
private class Window(val firstRow: Int, val rowCount: Int, val column: IntArray, val out: ReliefRead) {
    // The window's columns in each tile column, found once: a tile is copied over its own columns only.
    private var byTile: Map<Int, IntArray>? = null

    /**
     * One decoded tile's cells wherever the window holds them: a heights level's as they are, a
     * refining level's added to the coarser heights already there, in the blocks that hold detail.
     */
    fun copy(tile: ReliefTile, ty: Int, tx: Int, level: ReliefLevel, steps: IntArray) {
        val size = level.tileCells
        val rowFrom = maxOf(firstRow, ty * size)
        val rowTo = minOf(firstRow + rowCount, (ty + 1) * size)
        val blocks = size / level.blockCells
        val mine = (byTile ?: windowColumnsByTile(column, size).also { byTile = it })[tx] ?: return
        for (row in rowFrom until rowTo) {
            val inTile = row - ty * size
            val target = (row - firstRow) * column.size
            mine.forEach { w ->
                val inColumn = column[w] - tx * size
                val kind = tile.kinds[inTile / level.blockCells * blocks + inColumn / level.blockCells]
                copyCell(tile, inTile * size + inColumn, kind, level, steps, target + w)
            }
        }
    }

    private fun copyCell(tile: ReliefTile, cell: Int, kind: Int, level: ReliefLevel, steps: IntArray, here: Int) {
        if (kind == steps.size) {
            // Not coded: the sea on a heights level, the coarser ground on a refining one.
            if (!level.refines) out.steps[here] = 0f
            return
        }
        out.heights[here] = when {
            tile.sea[cell] -> 0f
            level.refines -> out.heights[here] + tile.values[cell]
            else -> tile.values[cell].toFloat()
        }
        out.steps[here] = if (tile.sea[cell]) 0f else steps[kind].toFloat()
        out.detail[here] = level.refines
    }
}

/** Which of a window's [column]s — each a column of a level of [size]-cell tiles — fall in each tile column. */
internal fun windowColumnsByTile(column: IntArray, size: Int): Map<Int, IntArray> =
    column.indices.groupBy { column[it] / size }.mapValues { (_, indices) -> indices.toIntArray() }

/**
 * Moves [stream] on by [count] bytes, or throws where it ends first. `skip` may stop short of what it
 * was asked, even at nothing, with the stream still running; a byte read then tells which it was.
 */
internal fun skipFully(stream: InputStream, count: Long) {
    var left = count
    while (left > 0) {
        val step = stream.skip(left)
        left -= when {
            step > 0L -> step
            stream.read() >= 0 -> 1L
            else -> throw EOFException("a map asset ended early")
        }
    }
}

/**
 * One tile as `tools/range_coder.py` codes it: each block's step, then, cell by cell in the blocks
 * that are coded, whether the cell is sea and, if not, its value — heights, or a refining level's
 * detail — as the MED guess from the cells before it plus its residual in steps.
 */
internal class ReliefTile(val values: IntArray, val sea: BooleanArray, val kinds: IntArray)

internal fun decodeReliefTile(bytes: ByteArray, level: ReliefLevel, steps: IntArray): ReliefTile {
    val reader = ReliefTileReader(RangeDecoder(bytes), level, steps)
    val size = level.tileCells
    val blocks = size / level.blockCells
    for (row in 0 until size) {
        for (column in 0 until size) {
            val kind = reader.tile.kinds[row / level.blockCells * blocks + column / level.blockCells]
            if (kind ==
                steps.size
            ) {
                reader.tile.sea[row * size + column] = !level.refines
            } else {
                reader.cell(row, column, kind)
            }
        }
    }
    return reader.tile
}

/** The decoder of one relief tile, its probabilities and what it has read so far. */
private class ReliefTileReader(private val decoder: RangeDecoder, level: ReliefLevel, private val steps: IntArray) {
    private val size = level.tileCells
    private val probabilities = IntArray(RELIEF_CONTEXTS) { RangeDecoder.HALF }
    private val residuals = IntArray(size * size)
    val tile = ReliefTile(IntArray(size * size), BooleanArray(size * size), kinds(level))

    /** Each block's kind, under the kind of the block before it: a step's index, or not coded. */
    private fun kinds(level: ReliefLevel): IntArray {
        val blocks = level.tileCells / level.blockCells
        val none = steps.size
        val kinds = IntArray(blocks * blocks)
        var previous = none
        for (block in kinds.indices) {
            val context = KIND_CONTEXTS + previous * KIND_NODES
            kinds[block] = if (decoder.bit(probabilities, context) == 1) {
                none
            } else {
                decoder.bit(probabilities, context + 1) * 2 + decoder.bit(probabilities, context + 2)
            }
            previous = kinds[block]
        }
        return kinds
    }

    /** A coded cell: whether it is sea, and if not its residual in steps of [kind]'s. */
    fun cell(row: Int, column: Int, kind: Int) {
        val cell = row * size + column
        tile.sea[cell] = decoder.bit(probabilities, SEA_CONTEXTS + seaContext(tile.sea, size, row, column)) == 1
        if (tile.sea[cell]) return
        val busy = busy(residuals, size, row, column)
        var residual = 0
        if (decoder.bit(probabilities, ZERO_CONTEXTS + kind * BUSY_CLASSES + busy) == 1) {
            val negative = decoder.bit(probabilities, SIGN_CONTEXTS + westSign(residuals, size, row, column)) == 1
            var length = 0
            while (decoder.bit(probabilities, LENGTH_CONTEXTS + busy * LENGTHS + minOf(length, LENGTHS - 1)) == 1) {
                length++
            }
            residual = (1 shl length) + decoder.direct(length)
            if (negative) residual = -residual
        }
        residuals[cell] = residual
        tile.values[cell] = guess(tile.values, size, row, column) + residual * steps[kind]
    }
}

/** The MED guess from the cells already read; along the tile's edge, the neighbour there is. */
private fun guess(values: IntArray, size: Int, row: Int, column: Int): Int {
    val cell = row * size + column
    return when {
        row == 0 && column == 0 -> 0
        row == 0 -> values[cell - 1]
        column == 0 -> values[cell - size]
        else -> medPrediction(values[cell - 1], values[cell - size], values[cell - size - 1])
    }
}

/** The sea or not of the cells north-west, north, north-east and west: 0 off the tile. */
private fun seaContext(sea: BooleanArray, size: Int, row: Int, column: Int): Int {
    var context = 0
    for (index in SEA_ROWS.indices) {
        val r = row + SEA_ROWS[index]
        val c = column + SEA_COLUMNS[index]
        val set = r >= 0 && c >= 0 && c < size && sea[r * size + c]
        context = (context shl 1) or (if (set) 1 else 0)
    }
    return context
}

/** How large the residuals west and north were: none, one or two steps between them, or more. */
private fun busy(residuals: IntArray, size: Int, row: Int, column: Int): Int {
    var total = 0
    if (column > 0) total += abs(residuals[row * size + column - 1])
    if (row > 0) total += abs(residuals[(row - 1) * size + column])
    return when {
        total == 0 -> 0
        total <= 2 -> 1
        else -> 2
    }
}

private fun westSign(residuals: IntArray, size: Int, row: Int, column: Int): Int {
    if (column == 0) return 1
    val west = residuals[row * size + column - 1]
    return if (west < 0) {
        0
    } else if (west == 0) {
        1
    } else {
        2
    }
}

private const val KIND_NODES = 3
private const val BUSY_CLASSES = 3
private const val LENGTHS = 16
private const val KIND_CONTEXTS = 0
private const val SEA_CONTEXTS = KIND_CONTEXTS + 5 * KIND_NODES
private const val ZERO_CONTEXTS = SEA_CONTEXTS + 16
private const val SIGN_CONTEXTS = ZERO_CONTEXTS + 4 * BUSY_CLASSES
private const val LENGTH_CONTEXTS = SIGN_CONTEXTS + 3
private const val RELIEF_CONTEXTS = LENGTH_CONTEXTS + BUSY_CLASSES * LENGTHS
private val SEA_ROWS = intArrayOf(-1, -1, -1, 0)
private val SEA_COLUMNS = intArrayOf(-1, 0, 1, -1)

/** JPEG-LS's median edge detector: the guess the encoder subtracted, made again from the same cells. */
internal fun medPrediction(west: Int, north: Int, corner: Int): Int {
    val low = minOf(west, north)
    val high = maxOf(west, north)
    return when {
        corner >= high -> low
        corner <= low -> high
        else -> west + north - corner
    }
}

/** Reads the table of contents `tools/world-relief.py` writes; that file documents the format. */
fun parseWorldRelief(open: () -> InputStream): WorldRelief {
    var steps = RELIEF_STEPS
    val levels = open().use { stream ->
        val reader = VarintReader(stream)
        require(RELIEF_MAGIC.all { reader.byte() == it.code }) { "not a world relief" }
        steps = IntArray(reader.next()) { reader.next() }
        require(steps.size == RELIEF_STEPS.size) { "a relief of ${steps.size} steps" }
        val headers = List(reader.next()) {
            val cellSeconds = reader.next()
            val tileCells = reader.next()
            val blockCells = reader.next()
            val refines = reader.next() == 1
            val tilesX = reader.next()
            val tilesY = reader.next()
            val lengths = IntArray(tilesX * tilesY) { reader.next() }
            ReliefLevel(cellSeconds, tileCells, blockCells, refines, tilesX, tilesY, LongArray(lengths.size), lengths)
        }
        var offset = reader.position
        headers.forEach { level ->
            level.lengths.forEachIndexed { tile, length ->
                level.offsets[tile] = offset
                offset += length
            }
        }
        headers
    }
    return WorldRelief(open, levels, steps)
}

private const val RELIEF_MAGIC = "PWNREL2"

/** The quanta a block's heights are read to, finest first: the file names its own, four of them. */
internal val RELIEF_STEPS = intArrayOf(6, 12, 24, 48)
private const val SECONDS_PER_DEGREE = 3_600.0
private const val FULL_TURN_SECONDS = 360 * 3_600
private const val HALF_TURN_SECONDS = 180 * 3_600

/**
 * How many pixels a cell may span before the next finer level is read. Four keeps a whole screen and
 * the margin round it near a million texels at most — a few megabytes, shaded in tens of
 * milliseconds — and the relief is soft ground, not lines a pixel wide.
 */
private const val RELIEF_PIXELS_PER_CELL = 4.0

/** One table of contents for the process, as the map's own — see [rememberWorldMap]. */
private var parsedWorldRelief: WorldRelief? = null

/** Null until the asset is read, or for good if it cannot be: the map simply goes without relief. */
@Composable
fun rememberWorldRelief(): WorldRelief? {
    val assets = LocalContext.current.applicationContext.assets
    return produceState(parsedWorldRelief) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { parseWorldRelief { assets.open(WORLD_RELIEF_ASSET) } }.getOrNull()
            }?.also { parsedWorldRelief = it }
        }
    }.value
}

/**
 * The colours the relief is painted in. [heights] in metres, rising, each with its tint in [colors];
 * between two the tint is blended. A slope turned from the light is drawn toward [shadow] and one
 * turned to it toward [light], by [shadowStrength] and [lightStrength]; [slopeStrength] darkens steep
 * ground whichever way it faces, so a ridge lit end-on does not vanish.
 */
class ReliefPalette(
    val heights: FloatArray,
    val colors: List<Color>,
    val shadow: Color,
    val light: Color,
    val shadowStrength: Float,
    val lightStrength: Float,
    val slopeStrength: Float,
) {
    init {
        require(heights.size == colors.size && heights.isNotEmpty()) { "a height for every colour" }
    }

    internal val argb: IntArray = IntArray(colors.size) { colors[it].toArgb() }
    internal val shadowArgb: Int = shadow.toArgb()
    internal val lightArgb: Int = light.toArgb()
}

/**
 * A part of the world's relief, shaded and coloured, as one picture: a texel a cell across, rows
 * spaced evenly down the Mercator map so the picture lies on the map by a scale and a shift alone.
 * [left] and [top] are where its corner lies in map units, [texelX] and [texelY] how much map one
 * texel covers. It reaches a cell or more past the region it was shaded for on every side, which is
 * the room the smoothing needs to leave that region's edge clean.
 */
class ReliefImage internal constructor(
    val bitmap: Bitmap,
    val left: Double,
    val top: Double,
    val texelX: Double,
    val texelY: Double,
    /** The heights as the GPU reads [heights]: what the tilted map stands the walk and the marks on. */
    internal val ground: ReliefFrame,
    /**
     * The same texels' heights, for the tilted map to stand the ground on: from [heightLow] to
     * [heightLow] + [heightSpan] metres, as [packHeight] writes them.
     */
    val heights: Bitmap,
    val heightLow: Float,
    val heightSpan: Float,
) {
    /** The map it covers, in map units: less than was asked where a world too wide was narrowed. */
    val covers: Rect
        get() = Rect(
            left.toFloat(),
            top.toFloat(),
            (left + bitmap.width * texelX).toFloat(),
            (top + bitmap.height * texelY).toFloat(),
        )
}

/**
 * The heights a [ReliefImage] was shaded from, in metres: [rows] × [columns] cells of [cellDegrees]
 * from [firstRow] and [firstColumn] of their level, row by row from the north-west.
 */
class ReliefCells(
    val heights: FloatArray,
    val rows: Int,
    val columns: Int,
    val firstRow: Int,
    val firstColumn: Int,
    val cellDegrees: Double,
) {
    /** The ground's height at map point [x], [y], blended between the four cells round it. */
    fun heightAt(x: Double, y: Double): Float {
        val latitude = latitudeAt(y)
        val longitude = x * DEGREES_PER_TURN - HALF_TURN
        val row = ((NORTH_POLE - latitude) / cellDegrees - 0.5 - firstRow).coerceIn(0.0, rows - 1.0)
        val column = ((longitude + HALF_TURN) / cellDegrees - 0.5 - firstColumn).coerceIn(0.0, columns - 1.0)
        val top = row.toInt()
        val west = column.toInt()
        val bottom = (top + 1).coerceAtMost(rows - 1)
        val east = (west + 1).coerceAtMost(columns - 1)
        val down = (row - top).toFloat()
        val across = (column - west).toFloat()
        val upper = heights[top * columns + west] * (1 - across) + heights[top * columns + east] * across
        val lower = heights[bottom * columns + west] * (1 - across) + heights[bottom * columns + east] * across
        return upper * (1 - down) + lower * down
    }
}

/**
 * The level [render] paints [region] at: [start], or a coarser one where that would be a texture past
 * [MAX_RELIEF_TEXELS] on a side. A reader asks it before it asks for a picture, so what it holds is
 * filed under the level it holds and not the one it asked for.
 */
fun WorldRelief.levelWithin(region: Rect, start: Int): Int {
    var index = start
    fun tooBig(): Boolean {
        val window = CellWindow.under(region, levels[index])
        return window.columns > MAX_RELIEF_TEXELS ||
            texelRows(window.firstRow, window.rows, levels[index].cellDegrees).count() > MAX_RELIEF_TEXELS
    }
    while (index > 0 && tooBig()) index--
    return index
}

/**
 * Paints the relief of [region] — map units, as [MapCamera.viewport] gives them — at level [start],
 * or a coarser one if that would be a texture past [MAX_RELIEF_TEXELS] on a side; null for an empty
 * region. Blocking: the heights are read and every cell shaded here.
 */
fun WorldRelief.render(
    region: Rect,
    start: Int,
    palette: ReliefPalette,
    lightFromDeg: Float = RELIEF_LIGHT_FROM,
): ReliefImage? {
    if (region.isEmpty) return null
    val index = levelWithin(region, start)
    var window = CellWindow.under(region, levels[index])
    if (window.columns > MAX_RELIEF_TEXELS) {
        // Even the coarsest cells too many: a view of the whole world asks for three of it. Only as
        // much round its middle as the texture holds is shaded; the rest is far off in the fog.
        // Two cells short of half, for the window's outward rounding and its margin either side.
        val half = (MAX_RELIEF_TEXELS / 2 - SPLINE_REACH - 2) * levels[index].cellDegrees / DEGREES_PER_TURN
        val middle = region.center.x
        val narrowed = Rect((middle - half).toFloat(), region.top, (middle + half).toFloat(), region.bottom)
        window = CellWindow.under(narrowed, levels[index])
    }
    // All at 0 is a picture too: the sea, or land at its level — Amsterdam, Miami — that a walk's
    // ground was measured against.
    return mercatorImage(cells(index, window), palette, lightFromDeg)
}

/**
 * The finest level's cells under [region] — two to spare on every side — for the climb a walk made
 * to be measured against the relief it is drawn on: the finest whose window is at most
 * [MAX_WALK_CELLS] on a side. Blocking: the heights are read here.
 */
fun WorldRelief.finestCells(region: Rect): ReliefCells {
    var index = levels.lastIndex
    var window = CellWindow.under(region, levels[index])
    // A walk across a continent is measured against coarser cells rather than a window of millions.
    while ((window.columns > MAX_WALK_CELLS || window.rows > MAX_WALK_CELLS) && index > 0) {
        index--
        window = CellWindow.under(region, levels[index])
    }
    return cells(index, window)
}

/**
 * The ground's height under each fix of [route], on the finest level: read a run of fixes at a time,
 * each run's box no more than [FLOOR_RUN_CELLS] of its cells across, so a ride of hundreds of
 * kilometres stands on the same fine ground the screen paints round any town along it, not on the
 * coarser level its whole box would be read at. A run's cells are those a wider window reads there.
 * Blocking: the heights are read here.
 */
internal fun WorldRelief.floorsUnder(route: DoubleArray): FloatArray {
    val count = route.size / 2
    val out = FloatArray(count)
    val limit = FLOOR_RUN_CELLS * levels.last().cellDegrees / DEGREES_PER_TURN

    // A fix's place on the copy of the world nearest the run's first: either side of the meridian
    // opposite the walk's start the unwrapped places are a turn apart, a few metres on the ground.
    fun near(x: Double, first: Double) = x - Math.rint(x - first)

    var start = 0
    while (start < count) {
        val first = route[start * 2]
        var west = first
        var east = west
        var north = route[start * 2 + 1]
        var south = north
        var end = start + 1
        while (end < count) {
            val x = near(route[end * 2], first)
            val y = route[end * 2 + 1]
            if (maxOf(east, x) - minOf(west, x) > limit || maxOf(south, y) - minOf(north, y) > limit) break
            west = minOf(west, x)
            east = maxOf(east, x)
            north = minOf(north, y)
            south = maxOf(south, y)
            end++
        }
        val frame = ReliefFrame(finestCells(Rect(west.toFloat(), north.toFloat(), east.toFloat(), south.toFloat())))
        for (index in start until end) out[index] = frame.heightAt(near(route[index * 2], first), route[index * 2 + 1])
        start = end
    }
    return out
}

/**
 * The cells of [window], their steps smoothed ([unterraced]). Read [SMOOTH_PASSES] cells wider on every
 * side and cut back: each pass reaches a cell further, so what is kept is the same whatever the window,
 * and the walk's ground and the screen's are one.
 */
private fun WorldRelief.cells(index: Int, window: CellWindow, cache: ReliefTiles? = null): ReliefCells {
    val level = levels[index]
    val reach = SMOOTH_PASSES
    val firstRow = (window.firstRow - reach).coerceAtLeast(0)
    val rows = (window.firstRow + window.rows + reach).coerceAtMost(level.rows) - firstRow
    val columns = window.columns + 2 * reach
    val firstColumn = window.firstColumn - reach
    val smooth = if (level.refines) {
        refined(index, CellWindow(firstRow, rows, firstColumn, columns))
    } else {
        val read = read(index, firstRow, rows, firstColumn, columns, cache)
        unterraced(read.heights, rows, columns, read.steps)
    }
    val top = window.firstRow - firstRow
    val kept = FloatArray(window.rows * window.columns) {
        smooth[(top + it / window.columns) * columns + reach + it % window.columns]
    }
    return ReliefCells(kept, window.rows, window.columns, window.firstRow, window.firstColumn, level.cellDegrees)
}

/**
 * Refining level [index]'s cells over [window], smoothed: the coarser level's own smoothed surface,
 * sampled at these cells — the ground a coarser picture shows, so the level is the same ground at a
 * finer grid wherever it holds no detail of its own — and within its detail its own cells, smoothed
 * true to their finer steps and never further than half a step from what they were read as. Over the
 * [DETAIL_FADE] cells inside the detail's edge the one gives way to the other, so the edge is no
 * cliff. Worked in strips of [DETAIL_STRIP_ROWS] rows, each read with the smoothing's reach to spare,
 * so a wide window's scratch stays a strip's.
 */
private fun WorldRelief.refined(index: Int, window: CellWindow): FloatArray {
    val rows = window.rows
    val columns = window.columns
    val coarseLevel = levels[index - 1]
    val factor = coarseLevel.cellSeconds / levels[index].cellSeconds
    val top = (Math.floorDiv(window.firstRow, factor) - 1).coerceIn(0, coarseLevel.rows - 1)
    val bottom = (Math.floorDiv(window.firstRow + rows - 1, factor) + 1).coerceIn(0, coarseLevel.rows - 1)
    val west = Math.floorDiv(window.firstColumn, factor) - 1
    val east = Math.floorDiv(window.firstColumn + columns - 1, factor) + 1
    val cache = ReliefTiles()
    val coarse = cells(index - 1, CellWindow(top, bottom - top + 1, west, east - west + 1), cache)
    val out = FloatArray(rows * columns) { at ->
        val row = (window.firstRow + at / columns + HALF_TEXEL) / factor - HALF_TEXEL - coarse.firstRow
        val column = (window.firstColumn + at % columns + HALF_TEXEL) / factor - HALF_TEXEL - coarse.firstColumn
        bilinear(coarse.heights, coarse.columns, coarse.rows, column, row)
    }
    var stripTop = 0
    while (stripTop < rows) {
        val stripRows = minOf(DETAIL_STRIP_ROWS, rows - stripTop)
        val from = maxOf(0, stripTop - SMOOTH_PASSES)
        val to = minOf(rows, stripTop + stripRows + SMOOTH_PASSES)
        val strip = CellWindow(window.firstRow + from, to - from, window.firstColumn, columns)
        if (holdsDetail(index, strip)) detailInto(out, index, strip, stripTop - from, stripRows, from * columns, cache)
        stripTop += stripRows
        // A tile row above the next strip's reach is read by no strip to come.
        val level = levels[index]
        val nextFirstRow = window.firstRow + maxOf(0, stripTop - SMOOTH_PASSES)
        cache.dropRowsBefore(index, nextFirstRow / level.tileCells, level.tilesX)
    }
    return out
}

/**
 * Refining level [index]'s detail over [strip], its [kept] rows from row [skip] on, laid into [out] —
 * the coarser surface there already, the strip's first cell at [offset] — wherever the detail lies.
 */
private fun WorldRelief.detailInto(
    out: FloatArray,
    index: Int,
    strip: CellWindow,
    skip: Int,
    kept: Int,
    offset: Int,
    cache: ReliefTiles,
) {
    val rows = strip.rows
    val columns = strip.columns
    // The coarser cells under the strip read once: smoothed as they are, and with the detail added.
    val base = coarseUnder(index, strip.firstRow, rows, strip.firstColumn, columns, cache)
    val baseSmooth = unterraced(base.heights, rows, columns, base.steps)
    val read = readOnto(index, strip.firstRow, rows, strip.firstColumn, base, cache)
    val smooth = unterraced(read.heights, rows, columns, read.steps)
    val inward = detailDepth(read.detail, rows, columns)
    for (at in skip * columns until (skip + kept) * columns) {
        if (!read.detail[at]) continue
        // The coarser surface carries what the cell adds beyond its own coarser cells, smoothed alike.
        val surface = out[offset + at]
        val joined = surface + smooth[at] - baseSmooth[at]
        val blended = joined + (smooth[at] - joined) * inward[at].toFloat() / DETAIL_FADE
        val half = read.steps[at] / 2
        out[offset + at] = blended.coerceIn(read.heights[at] - half, read.heights[at] + half)
    }
}

/** Whether refining level [index] holds a tile of its own detail under [window]: one tile column at a time. */
private fun WorldRelief.holdsDetail(index: Int, window: CellWindow): Boolean {
    val level = levels[index]
    val size = level.tileCells
    val tileRows = window.firstRow / size..(window.firstRow + window.rows - 1) / size
    var column = window.firstColumn
    val end = window.firstColumn + window.columns
    while (column < end) {
        val inLevel = column.mod(level.columns)
        val tx = inLevel / size
        if (tileRows.any { ty -> level.lengths[ty * level.tilesX + tx] > 0 }) return true
        // To the next tile's edge, or to the antimeridian where the last tile is cut short.
        column += minOf(size - inLevel % size, level.columns - inLevel)
    }
    return false
}

/**
 * How many cells in from the edge of the [detail] each cell lies, counted to [DETAIL_FADE]: 0 outside
 * the detail, 1 on its edge, and so on inward, a cell at a time across a side.
 */
private fun detailDepth(detail: BooleanArray, rows: Int, columns: Int): IntArray {
    val depth = IntArray(detail.size) { if (detail[it]) 1 else 0 }
    for (step in 2..DETAIL_FADE) {
        val next = depth.copyOf()
        for (at in detail.indices) {
            if (depth[at] == step - 1 && aroundAtLeast(depth, at, rows, columns, step - 1)) next[at] = step
        }
        next.copyInto(depth)
    }
    return depth
}

/** Whether each of cell [at]'s four neighbours — the window's edge stands for more of the same — is [least] deep. */
private fun aroundAtLeast(depth: IntArray, at: Int, rows: Int, columns: Int, least: Int): Boolean {
    val row = at / columns
    val col = at % columns
    return (row == 0 || depth[at - columns] >= least) &&
        (row == rows - 1 || depth[at + columns] >= least) &&
        (col == 0 || depth[at - 1] >= least) &&
        (col == columns - 1 || depth[at + 1] >= least)
}

/**
 * [heights], [rows] × [columns] cells each read to the nearest of its own step in [steps] metres, with
 * the steps between them smoothed away: each cell drawn to its four neighbours' mean, [SMOOTH_PASSES]
 * times, but never more than half its step from what was read — the ground was somewhere in that
 * step. A plain read as flat terraces with a riser between becomes the slope it was; a mountainside,
 * its cells steps apart, keeps its shape. The sea, its step 0, is held, so the coast stays where it is;
 * land that was read as 0 m is land, and smoothed as land is.
 */
internal fun unterraced(heights: FloatArray, rows: Int, columns: Int, steps: FloatArray): FloatArray {
    var now = heights.copyOf()
    var next = FloatArray(heights.size)
    repeat(SMOOTH_PASSES) {
        for (row in 0 until rows) {
            val up = if (row > 0) -columns else 0
            val down = if (row < rows - 1) columns else 0
            for (col in 0 until columns) {
                val index = row * columns + col
                val read = heights[index]
                val west = if (col > 0) -1 else 0
                val east = if (col < columns - 1) 1 else 0
                val mean = (now[index + up] + now[index + down] + now[index + west] + now[index + east]) / 4
                val half = steps[index] / 2
                next[index] = mean.coerceIn(read - half, read + half)
            }
        }
        now = next.also { next = now }
    }
    return now
}

/** The rows and columns of a level a region needs. */
private class CellWindow(val firstRow: Int, val rows: Int, val firstColumn: Int, val columns: Int) {
    companion object {
        /**
         * Two cells past [region] on every side: the spline reaches two texels out, and the slopes at
         * the region's edge want their neighbours on both sides.
         */
        fun under(region: Rect, level: ReliefLevel): CellWindow {
            val cell = level.cellDegrees
            val firstColumn = floor(region.left * DEGREES_PER_TURN / cell).toInt() - SPLINE_REACH
            val lastColumn = ceil(region.right * DEGREES_PER_TURN / cell).toInt() + SPLINE_REACH
            val north = latitudeAt(region.top.toDouble())
            val south = latitudeAt(region.bottom.toDouble())
            val firstRow = (floor((NORTH_POLE - north) / cell).toInt() - SPLINE_REACH).coerceIn(0, level.rows - 1)
            val lastRow = (ceil((NORTH_POLE - south) / cell).toInt() + SPLINE_REACH).coerceIn(0, level.rows - 1)
            return CellWindow(firstRow, lastRow - firstRow + 1, firstColumn, lastColumn - firstColumn + 1)
        }
    }
}

/**
 * A row of cells' colours: each cell's height's tint, then the light. The slope is taken across the
 * cell's neighbours in metres of ground — a degree of longitude narrows toward the poles, a degree of
 * latitude does not — and steepened by [exaggeration], which grows with the cell: averaged over
 * thirty kilometres the Alps are a gentle swell, and unexaggerated they would vanish from a view of
 * Europe.
 */
internal class RowShader(private val cells: ReliefCells, private val palette: ReliefPalette, lightFromDeg: Float) {
    private val northSouth = cells.cellDegrees * METRES_PER_DEGREE
    private val lift = exaggeration(northSouth)
    private val lightEast = sin(lightFromDeg * PI / HALF_TURN) * LIGHT_LEVEL
    private val lightNorth = cos(lightFromDeg * PI / HALF_TURN) * LIGHT_LEVEL

    /** Cell row [row]'s colours, into [out]. */
    fun paint(row: Int, out: IntArray) {
        val heights = cells.heights
        val columns = cells.columns
        val latitude = NORTH_POLE - (cells.firstRow + row + 0.5) * cells.cellDegrees
        val eastWest = northSouth * cos(latitude * PI / HALF_TURN).coerceAtLeast(MIN_COS_LATITUDE)
        val up = (row - 1).coerceAtLeast(0) * columns
        val here = row * columns
        val down = (row + 1).coerceAtMost(cells.rows - 1) * columns
        for (col in 0 until columns) {
            val west = (col - 1).coerceAtLeast(0)
            val east = (col + 1).coerceAtMost(columns - 1)
            val gx = (heights[here + east] - heights[here + west]) / ((east - west) * eastWest)
            val gy = (heights[up + col] - heights[down + col]) / (((down - up) / columns).coerceAtLeast(1) * northSouth)
            out[col] = shade(heights[here + col], gx * lift, gy * lift, palette, lightEast, lightNorth)
        }
    }
}

/**
 * One cell's colour from its height and its slope, east and north, already exaggerated. The light
 * comes from 45° up, from the side [lightEast] and [lightNorth] point to — by default the north-west;
 * ground facing it is lifted, ground facing away is shadowed, and flat ground at any height keeps its
 * tint exactly.
 */
internal fun shade(
    height: Float,
    slopeEast: Double,
    slopeNorth: Double,
    palette: ReliefPalette,
    lightEast: Double = -LIGHT_HALF,
    lightNorth: Double = LIGHT_HALF,
): Int {
    val length = sqrt(slopeEast * slopeEast + slopeNorth * slopeNorth + 1.0)
    // The normal is (−slopeEast, −slopeNorth, 1) / length; the light (lightEast, lightNorth, √½).
    val facing = (-slopeEast * lightEast - slopeNorth * lightNorth + LIGHT_UP) / length
    val turn = facing - LIGHT_UP
    val steep = 1.0 - 1.0 / length
    val tint = tintAt(height, palette)
    val dark = (-turn * palette.shadowStrength + steep * palette.slopeStrength).coerceIn(0.0, MAX_SHADOW)
    val bright = (turn * palette.lightStrength).coerceIn(0.0, MAX_LIGHT)
    return mixArgb(mixArgb(tint, palette.shadowArgb, dark), palette.lightArgb, bright)
}

private fun tintAt(height: Float, palette: ReliefPalette): Int {
    val stops = palette.heights
    val above = stops.indexOfFirst { height <= it }
    return when {
        above == 0 -> palette.argb.first()

        above < 0 -> palette.argb.last()

        else -> {
            val share = (height - stops[above - 1]) / (stops[above] - stops[above - 1])
            mixArgb(palette.argb[above - 1], palette.argb[above], share.toDouble())
        }
    }
}

/** [from] blended toward [to] by [share], channel by channel; opaque, as the relief always is. */
internal fun mixArgb(from: Int, to: Int, share: Double): Int {
    if (share <= 0.0) return from
    fun channel(shift: Int): Int {
        val a = (from shr shift) and 0xFF
        val b = (to shr shift) and 0xFF
        return (a + (b - a) * share + 0.5).toInt().coerceIn(0, 0xFF)
    }
    return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/**
 * How much steeper than true the slopes are drawn on cells [cellMetres] across: three times on the
 * one-minute cells of the finest level, about six and a half on four-minute cells, rising as the
 * cells grow, because averaging flattens the ground the coarser it is sampled.
 */
internal fun exaggeration(cellMetres: Double): Double =
    (BASE_EXAGGERATION * (cellMetres / FINEST_CELL_METRES).pow(EXAGGERATION_GROWTH)).coerceAtMost(MAX_EXAGGERATION)

/**
 * Where the cells' picture lies on the map, and how many texel rows it takes: rows spaced evenly in
 * Mercator, so that the picture's rows are the map's rows, a cell row's height at the equator apart —
 * nowhere is a cell row stretched less, so none falls between two texel rows and is lost. The rows
 * are the level's own, the same wherever a picture starts ([texelRows]): the ground a walk is
 * measured against and the ground the screen shows are then one surface, whatever each was cut to.
 */
internal class ReliefFrame(private val cells: ReliefCells) {
    val texelY = cells.cellDegrees / DEGREES_PER_TURN
    private val texelRange = texelRows(cells.firstRow, cells.rows, cells.cellDegrees)
    val top = texelRange.first * texelY
    val height = texelRange.count()
    val left = cells.firstColumn * cells.cellDegrees / DEGREES_PER_TURN
    val texelX = cells.cellDegrees / DEGREES_PER_TURN
    val low = cells.heights.min()
    private val highest = cells.heights.max()
    val span = (highest - low).coerceAtLeast(1f)

    /** Whether every cell stands at one height — the sea, or a polder — and the ground is a plane. */
    val flat: Boolean = highest == low

    // Each texel row's place among the cell rows: the one above it, and how far on toward the next.
    private val rowAbove = IntArray(height)
    private val rowShare = DoubleArray(height)

    init {
        for (y in 0 until height) {
            val latitude = latitudeAt(top + (y + HALF_TEXEL) * texelY)
            val exact = ((NORTH_POLE - latitude) / cells.cellDegrees - HALF_TEXEL - cells.firstRow)
                .coerceIn(0.0, cells.rows - 1.0)
            rowAbove[y] = exact.toInt()
            rowShare[y] = exact - rowAbove[y]
        }
    }

    /**
     * The ground's height at map point [x], [y] as the GPU reads the heights picture: blended between
     * the four texels round it, texel centres half a texel in and the edge held past the edge, each
     * texel row the cells' height at its own latitude, as [rows] writes it.
     */
    fun heightAt(x: Double, y: Double): Float {
        val u = ((x - left) / texelX - HALF_TEXEL).coerceIn(0.0, cells.columns - 1.0)
        val v = ((y - top) / texelY - HALF_TEXEL).coerceIn(0.0, height - 1.0)
        val column = u.toInt()
        val east = (column + 1).coerceAtMost(cells.columns - 1)
        val row = v.toInt()
        val across = u - column
        fun at(texelRow: Int, c: Int): Double {
            val heights = cells.heights
            val above = rowAbove[texelRow]
            val share = rowShare[texelRow]
            val below = (above + 1).coerceAtMost(cells.rows - 1)
            return heights[above * cells.columns + c] * (1 - share) + heights[below * cells.columns + c] * share
        }
        val south = (row + 1).coerceAtMost(height - 1)
        val northward = at(row, column) * (1 - across) + at(row, east) * across
        val southward = at(south, column) * (1 - across) + at(south, east) * across
        return (northward + (southward - northward) * (v - row)).toFloat()
    }

    /**
     * Every texel row, top to bottom, to [onRow]: its colours, each texel row taking its latitude's
     * place between the two shaded cell rows around it, and its heights from [low] to [low] + [span],
     * two bytes each ([packHeight]): one byte would step a mountain view's ground in ten-metre
     * terraces. The two arrays are filled again for the next row, and each cell row is shaded once,
     * as the texel rows pass it: nothing the size of the picture is held but the picture itself.
     */
    fun rows(palette: ReliefPalette, lightFromDeg: Float, onRow: (y: Int, tints: IntArray, greys: IntArray) -> Unit) {
        val rows = cells.rows
        val columns = cells.columns
        val heights = cells.heights
        val shader = RowShader(cells, palette, lightFromDeg)
        var upper = IntArray(columns)
        var lower = IntArray(columns)
        var upperRow = -1
        var lowerRow = -1
        val tints = IntArray(columns)
        val greys = IntArray(columns)
        for (y in 0 until height) {
            val above = rowAbove[y]
            val share = rowShare[y]
            val below = (above + 1).coerceAtMost(rows - 1)
            // The rows only ever move south, so the lower row of one texel row is the upper of a later one.
            if (above != upperRow) {
                if (above == lowerRow) {
                    upper = lower.also { lower = upper }
                    lowerRow = -1
                } else {
                    shader.paint(above, upper)
                }
                upperRow = above
            }
            if (below != lowerRow) {
                shader.paint(below, lower)
                lowerRow = below
            }
            for (x in 0 until columns) {
                tints[x] = mixArgb(upper[x], lower[x], share)
                val metres = heights[above * columns + x] * (1 - share) + heights[below * columns + x] * share
                greys[x] = packHeight(metres.toFloat(), low, span)
            }
            onRow(y, tints, greys)
        }
    }
}

/** The cells shaded and laid onto the map's rows: the colours in one picture, the heights in another. */
private fun mercatorImage(cells: ReliefCells, palette: ReliefPalette, lightFromDeg: Float): ReliefImage {
    val frame = ReliefFrame(cells)
    val columns = cells.columns
    val bitmap = createBitmap(columns, frame.height)
    val heights = createBitmap(columns, frame.height)
    frame.rows(palette, lightFromDeg) { y, tints, greys ->
        bitmap.setPixels(tints, 0, columns, 0, y, columns, 1)
        heights.setPixels(greys, 0, columns, 0, y, columns, 1)
    }
    return ReliefImage(bitmap, frame.left, frame.top, frame.texelX, frame.texelY, frame, heights, frame.low, frame.span)
}

/**
 * The texel rows, counted from the top of the map, that a picture of cell rows [firstRow] to
 * [firstRow] + [rows] of [cellDegrees] takes: a cell row's height at the equator apart, at least one.
 */
internal fun texelRows(firstRow: Int, rows: Int, cellDegrees: Double): IntRange {
    val texelY = cellDegrees / DEGREES_PER_TURN
    val first = floor(mercatorY(NORTH_POLE - firstRow * cellDegrees) / texelY).toInt()
    val last = ceil(mercatorY(NORTH_POLE - (firstRow + rows) * cellDegrees) / texelY).toInt()
    return first until maxOf(last, first + 1)
}

/** The latitude at Mercator [y], south from the top, 0 to 1 — [mercatorY] the other way. */
internal fun latitudeAt(y: Double): Double = atan(sinh(PI * (1 - 2 * y.coerceIn(0.0, 1.0)))) * HALF_TURN / PI

/**
 * Draws a [ReliefImage] on the map, smoothed by a cubic B-spline on the GPU. The picture is a texel
 * a cell, and at a walk's zoom a cell is a thousand pixels across: the filtering a bitmap gets for
 * free would draw it as a quilt of creased diamonds, where the spline bends smoothly through every
 * texel and its slope with it, so a hillside stays a hillside however close the view comes. Four
 * filtered reads a pixel do it — the weights folded into where each read lands, as GPU Gems 2
 * describes — and a pan or a pinch only moves two numbers.
 */
class ReliefShading private constructor(private val shader: RuntimeShader) {
    private var bound: Bitmap? = null
    private val brush = ShaderBrush(shader)

    /** Paints [image] where it lies under [camera], clipped by the caller to the land. */
    fun DrawScope.drawRelief(image: ReliefImage, camera: MapCamera) {
        val scale = camera.pixelsPerUnit
        if (scale <= 0.0) return
        if (bound !== image.bitmap) {
            val texture = BitmapShader(image.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            texture.filterMode = BitmapShader.FILTER_MODE_LINEAR
            shader.setInputShader("relief", texture)
            bound = image.bitmap
        }
        val corner = camera.screenPosition(image.left, image.top, size)
        val texelX = (image.texelX * scale).toFloat()
        val texelY = (image.texelY * scale).toFloat()
        shader.setFloatUniform("origin", corner.x, corner.y)
        shader.setFloatUniform("texel", texelX, texelY)
        val left = corner.x.coerceAtLeast(0f)
        val top = corner.y.coerceAtLeast(0f)
        val right = (corner.x + image.bitmap.width * texelX).coerceAtMost(size.width)
        val bottom = (corner.y + image.bitmap.height * texelY).coerceAtMost(size.height)
        if (right <= left || bottom <= top) return
        drawRect(brush, Offset(left, top), Size(right - left, bottom - top))
    }

    companion object {
        /** Null where the renderer refuses to build the shader; the map then goes without relief. */
        fun createOrNull(): ReliefShading? = try {
            ReliefShading(RuntimeShader(RELIEF_SHADER))
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * The B-spline as four bilinear reads. `origin` is where the picture's corner lands on the canvas
 * and `texel` how many pixels one texel spans; texel centres sit at whole numbers plus a half.
 */
private const val RELIEF_SHADER = """
uniform shader relief;
uniform float2 origin;
uniform float2 texel;

half4 main(float2 p) {
    float2 t = (p - origin) / texel - 0.5;
    float2 i = floor(t);
    float2 f = t - i;
    float2 f2 = f * f;
    float2 f3 = f2 * f;
    float2 w0 = (1.0 - 3.0 * f + 3.0 * f2 - f3) / 6.0;
    float2 w1 = (4.0 - 6.0 * f2 + 3.0 * f3) / 6.0;
    float2 w2 = (1.0 + 3.0 * f + 3.0 * f2 - 3.0 * f3) / 6.0;
    float2 w3 = f3 / 6.0;
    float2 g0 = w0 + w1;
    float2 g1 = w2 + w3;
    float2 a = i - 0.5 + w1 / g0;
    float2 b = i + 1.5 + w3 / g1;
    float4 upper = g0.x * float4(relief.eval(float2(a.x, a.y))) + g1.x * float4(relief.eval(float2(b.x, a.y)));
    float4 lower = g0.x * float4(relief.eval(float2(a.x, b.y))) + g1.x * float4(relief.eval(float2(b.x, b.y)));
    return half4(g0.y * upper + g1.y * lower);
}
"""

private const val DEGREES_PER_TURN = 360.0

/** The texels a cubic B-spline reads on either side of the point it draws. */
private const val SPLINE_REACH = 2
private const val HALF_TEXEL = 0.5
private const val HALF_TURN = 180.0
private const val NORTH_POLE = 90.0
private const val METRES_PER_DEGREE = 111_320.0

/** Past this a degree of longitude is too short to divide by: the slope is taken as at 89.4°. */
private const val MIN_COS_LATITUDE = 0.01

/** The light's direction, from the north-west and 45° up: its east and north parts, and its height. */
private const val LIGHT_HALF = 0.5
private const val LIGHT_UP = 0.7071067811865476

/** How far across the light's direction lies, 45° up: the length of its east and north parts together. */
private const val LIGHT_LEVEL = 0.7071067811865476

/**
 * The side the relief is lit from, in degrees clockwise from north: the north-west, the upper left of
 * a map with the north up, as every shaded map is lit. Turned with the map, it stays the upper left.
 */
internal const val RELIEF_LIGHT_FROM = 315f

/** How far the map turns before the light is moved round with it, in degrees. */
internal const val RELIEF_LIGHT_STEP = 30f

/** No slope is ever shadowed or lit all the way to the shadow or the light colour. */
private const val MAX_SHADOW = 0.75
private const val MAX_LIGHT = 0.6

/** A minute of arc of latitude: the cell the exaggeration is reckoned from. */
private const val FINEST_CELL_METRES = 1_852.0
private const val BASE_EXAGGERATION = 3.0
private const val EXAGGERATION_GROWTH = 0.55
private const val MAX_EXAGGERATION = 16.0

/** No texture past this on a side: a whole phone screen at four pixels a cell fits well inside it. */
private const val MAX_RELIEF_TEXELS = 2_048

/** Over how many cells inside its edge a refining level's detail takes over from the coarser surface. */
private const val DETAIL_FADE = 4

/** The tile's own bits of a [ReliefTiles] key. */
private const val TILE_BITS = 0xFFFF_FFFFL

/** How many rows of a refining level's window [refined] works at once. */
private const val DETAIL_STRIP_ROWS = 128

/** How many times [unterraced] draws each cell toward its neighbours: a riser spreads over some three cells. */
private const val SMOOTH_PASSES = 8

/** The cells a walk's climb is measured against, at most, on a side: four megabytes of heights. */
private const val MAX_WALK_CELLS = 1_024

/** How many of the finest level's cells across a run of a route's fixes [floorsUnder] reads at once. */
private const val FLOOR_RUN_CELLS = 256

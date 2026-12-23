package com.pwnall.health

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

// The body in dots. A dot stands for one cell of the grid a painting is read on ([GRID_COLUMNS] by
// [GRID_ROWS]), so what is lit is exactly what was counted; on the field behind a page four cells
// share a dot.

/**
 * How large the dot of each cell is on both views, as a share of the cell and nought off the body:
 * the lighter the plate there, the larger. [coarse] is the same with four cells to a dot.
 */
internal class BodyDots(val fine: Map<PainView, FloatArray>) {
    val coarse: Map<PainView, FloatArray> = fine.mapValues { (_, dots) ->
        FloatArray(FIELD_COLUMNS * FIELD_ROWS) { cell ->
            val solid = finerCells(cell).map(dots::get).filter { it > 0f }
            if (solid.size < 2) 0f else solid.average().toFloat()
        }
    }
}

/** How many times each cell hurt, on both views: 1 is the faintest of [GLOW_TONES], and nought is not lit. */
internal class PainGlow(val fine: Map<PainView, IntArray>) {
    val coarse: Map<PainView, IntArray> by lazy {
        fine.mapValues { (_, times) ->
            IntArray(FIELD_COLUMNS * FIELD_ROWS) { cell -> finerCells(cell).maxOf(times::get) }
        }
    }

    companion object {
        val NONE = PainGlow(PainView.entries.associateWith { IntArray(GRID_COLUMNS * GRID_ROWS) })
    }
}

/** The four cells of the painting's grid under one dot of the field. */
private fun finerCells(cell: Int): List<Int> {
    val first = cell / FIELD_COLUMNS * 2 * GRID_COLUMNS + cell % FIELD_COLUMNS * 2
    return listOf(first, first + 1, first + GRID_COLUMNS, first + GRID_COLUMNS + 1)
}

/**
 * The glow of [marks], one list of strokes per entry, exactly where they were painted — a place
 * painted on more entries glows warmer — and of the areas in [listed], whole, by how many days each
 * was chosen on [map].
 */
internal fun painGlow(
    marks: List<List<PainStroke>>,
    listed: Map<RegionSide, Int>,
    map: PainMapVersion = PainMapVersion.CURRENT,
): PainGlow {
    val days = litStrengths(listed.mapValues { it.value.toFloat() }, map)
    return PainGlow(
        PainView.entries.associateWith { view ->
            val times = IntArray(GRID_COLUMNS * GRID_ROWS)
            marks.forEach { entry ->
                entry.filter { it.view == view }.flatMapTo(HashSet(), ::litCells).forEach { times[it]++ }
            }
            if (days.isNotEmpty()) {
                times.indices.forEach { cell ->
                    val at = cellCentre(cell % GRID_COLUMNS, cell / GRID_COLUMNS)
                    areaAt(view, at, map)?.let { days[it] }?.let { times[cell] += it.roundToInt() }
                }
            }
            times
        },
    )
}

/** The cells of [stroke], or for a dab finer than the grid the one it was put in: nothing painted goes unshown. */
private fun litCells(stroke: PainStroke): Collection<Int> = coveredCells(stroke).ifEmpty {
    stroke.points.filter(::onPlate).map { rowOf(it.y) * GRID_COLUMNS + columnOf(it.x) }
}

private fun onPlate(point: Offset) = point.x in 0f..1f && point.y in FIGURE_TOP..FIGURE_BOTTOM

/** Both plates of [sex] read into dots, null until the first page to ask for them has read them. */
@Composable
internal fun rememberBodyDots(sex: String): BodyDots? {
    val resources = LocalResources.current
    val front = bodyPlateRes(sex, isFront = true)
    var dots by remember(front) { mutableStateOf(READ_BODIES[front]) }
    LaunchedEffect(front) {
        if (dots == null) {
            dots = withContext(Dispatchers.Default) {
                BodyDots(
                    PainView.entries.associateWith { readPlate(resources, bodyPlateRes(sex, it == PainView.FRONT)) },
                )
            }.also { READ_BODIES[front] = it }
        }
    }
    return dots
}

/** Kept for as long as the app runs: two bodies at most, a hundred kilobytes each. */
private val READ_BODIES = ConcurrentHashMap<Int, BodyDots>()

private fun readPlate(resources: Resources, id: Int): FloatArray {
    val plate = BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply { inScaled = false })
    val pixels = IntArray(plate.width * plate.height)
    plate.getPixels(pixels, 0, plate.width, 0, 0, plate.width, plate.height)
    val light = FloatArray(GRID_COLUMNS * GRID_ROWS)
    val solid = IntArray(light.size)
    val all = IntArray(light.size)
    pixels.forEachIndexed { i, argb ->
        val row = i / plate.width * GRID_ROWS / plate.height
        val cell = row * GRID_COLUMNS + i % plate.width * GRID_COLUMNS / plate.width
        all[cell]++
        if (argb ushr 24 > 127) {
            solid[cell]++
            light[cell] += 0.3f * (argb shr 16 and 0xFF) + 0.59f * (argb shr 8 and 0xFF) + 0.11f * (argb and 0xFF)
        }
    }
    val body = light.indices.filter { solid[it] * 2 > all[it] }
    if (body.isEmpty()) return light
    body.forEach { light[it] /= solid[it] }
    // The plates' own darkest and lightest, less the few cells past them, are the smallest dot and the largest.
    val order = body.map(light::get).sorted()
    val dark = order[order.size / 20]
    val pale = order[order.size * 19 / 20]
    return FloatArray(light.size).also { size ->
        body.forEach {
            size[it] = mix(SMALLEST_DOT, LARGEST_DOT, ((light[it] - dark) / (pale - dark)).coerceIn(0f, 1f))
        }
    }
}

/** The two views of the body on the field, side by side, with room for their names under them. */
internal class BodyFrame(width: Float, height: Float, foot: Float) {
    val cell = min((height - foot) / FIELD_ROWS, (width - 2 * SIDE) / (2 * FIELD_COLUMNS)).coerceAtLeast(0f)
    val wide = cell * FIELD_COLUMNS
    val tall = cell * FIELD_ROWS

    /** Where the front begins; the back stands [wide] and a [GAP] after it. */
    val left = (width - GAP) / 2 - wide
    val top = ((height - foot - tall) / 2).coerceAtLeast(0f)

    companion object {
        const val GAP = 12f
        private const val SIDE = 16f
    }
}

/** The body from the front and from the back, with what hurt lit in it. [foot] is the room for the names of the two. */
internal class BodyScene(
    private val body: BodyDots?,
    private val glow: PainGlow,
    private val foot: Float,
) : DotScene("body") {
    override fun place(field: DotField, t: Float): Boolean {
        field.blank()
        val dots = body ?: return false
        val frame = BodyFrame(field.width, field.floor - field.roof, foot)
        val fine = field.width / DotField.FINE_COLUMNS
        for (i in 0 until DOTS) {
            // The finest of the field's own patterns has just as many columns and a few more rows, so
            // each dot has one cell of its own and never far to go to it.
            val row = ((field.fineY(i) - field.fineY(0)) / fine).roundToInt()
            val across = floor(field.fineX(i) / fine).toInt()
            val view = PainView.entries[across / FIELD_COLUMNS]
            val cell = row * FIELD_COLUMNS + across % FIELD_COLUMNS
            val size = if (row < FIELD_ROWS) dots.coarse.getValue(view)[cell] else 0f
            if (size == 0f) continue
            val times = glow.coarse.getValue(view)[cell]
            field.now.put(
                i,
                frame.left + view.ordinal * (frame.wide + BodyFrame.GAP) +
                    (across % FIELD_COLUMNS + 0.5f + stagger(row)) * frame.cell,
                field.roof + frame.top + (row + 0.5f) * frame.cell,
                frame.cell * if (times > 0) LARGEST_DOT else size,
                if (times > 0) 1f else BODY_ALPHA,
                glowTone(times).ordinal,
            )
        }
        return false
    }
}

private fun stagger(row: Int) = if (row % 2 == 1) 0.25f else -0.25f

/**
 * One view of the body with what hurt lit in it, for a map that is painted on or a small picture of
 * one: [glow] as it was counted, a dot a cell. White on the ground of its page, which whoever shows it
 * puts behind it.
 */
@Composable
internal fun PainFigure(
    view: PainView,
    sex: String,
    glow: PainGlow,
    modifier: Modifier = Modifier,
    camera: () -> PainCamera = { PainCamera() },
) {
    val body = rememberBodyDots(sex)
    Spacer(
        modifier.drawWithCache {
            val rows = body?.let {
                figureRows(it.fine.getValue(view), glow.fine.getValue(view), figureFit(PLATE_ASPECT, 1f, size))
            }
            onDrawBehind {
                val at = camera()
                withTransform({
                    translate(at.pan.x, at.pan.y)
                    scale(at.zoom, at.zoom, Offset.Zero)
                }) { rows?.forEach { it.draw(drawContext.canvas) } }
            }
        },
    )
}

/** Dots of one size and colour, drawn in one call: a figure is some four thousand of them. */
private class DotGroup(width: Float, color: Color, private val points: FloatArray) {
    private val paint = Paint().apply {
        strokeCap = StrokeCap.Round
        strokeWidth = width
        this.color = color
    }

    fun draw(canvas: Canvas) = canvas.drawRawPoints(PointMode.Points, points, paint)
}

private fun figureRows(size: FloatArray, times: IntArray, fit: PlateFit): List<DotGroup> {
    val cell = fit.drawn.height / GRID_ROWS
    return size.indices.filter { size[it] > 0f }
        .groupBy { at ->
            val tone = glowTone(times[at])
            tone to if (tone == DotTone.WHITE) (size[at] / LARGEST_DOT * DOT_SIZES).roundToInt() else DOT_SIZES
        }
        .map { (look, cells) ->
            val (tone, step) = look
            val points = FloatArray(cells.size * 2)
            cells.forEachIndexed { i, at ->
                val row = at / GRID_COLUMNS
                val centre = fit.place(cellCentre(at % GRID_COLUMNS, row))
                points[i * 2] = centre.x + stagger(row) * cell
                points[i * 2 + 1] = centre.y
            }
            val color = Color(tone.argb)
            DotGroup(
                2 * cell * LARGEST_DOT * step / DOT_SIZES,
                if (tone == DotTone.WHITE) color.copy(alpha = BODY_ALPHA) else color,
                points,
            )
        }
}

/** From one entry to four and more: the more often a place hurt, the warmer. */
private val GLOW_TONES = listOf(DotTone.WHITE, DotTone.SUN, DotTone.ORANGE, DotTone.SALMON, DotTone.RED)

private fun glowTone(times: Int) = GLOW_TONES[times.coerceAtMost(GLOW_TONES.lastIndex)]

/** The body on the field: half the painting's grid each way. */
private const val FIELD_COLUMNS = GRID_COLUMNS / 2
private const val FIELD_ROWS = GRID_ROWS / 2
private const val SMALLEST_DOT = 0.2f
private const val LARGEST_DOT = 0.5f
private const val BODY_ALPHA = 0.72f
private const val DOT_SIZES = 10

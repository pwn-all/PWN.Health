package com.pwnall.health

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/** The body plates read into cells of light, front and then back: 0 where there is no body, up to 1. */
private object BodyCells {
    @Volatile
    private var held: Pair<String, List<FloatArray>>? = null

    fun known(sex: String) = held?.takeIf { it.first == sex }?.second

    fun of(resources: Resources, sex: String): List<FloatArray> = known(sex)
        ?: listOf(true, false).map { front -> cells(resources, bodyPlateRes(sex, front)) }.also { held = sex to it }

    private fun cells(resources: Resources, plate: Int): FloatArray {
        // Four samples across a cell are what is left of the plate's own shading at this size.
        val options = BitmapFactory.Options().apply { inScaled = false }
        val whole = BitmapFactory.decodeResource(resources, plate, options) ?: return FloatArray(COLUMNS * ROWS)
        val small = whole.scale(COLUMNS * FINE, ROWS * FINE)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return FloatArray(COLUMNS * ROWS) { cell ->
            var solid = 0f
            var light = 0f
            for (y in 0 until FINE) {
                for (x in 0 until FINE) {
                    val c = pixels[(cell / COLUMNS * FINE + y) * small.width + cell % COLUMNS * FINE + x]
                    val alpha = (c ushr 24) / 255f
                    solid += alpha
                    val grey = 0.3f * (c shr 16 and 0xFF) + 0.59f * (c shr 8 and 0xFF) + 0.11f * (c and 0xFF)
                    light += alpha * grey / 255f
                }
            }
            if (solid < FINE * FINE / 2f) 0f else (light / solid).coerceIn(0.05f, 1f)
        }
    }

    private const val FINE = 4
    const val COLUMNS = 36
    const val ROWS = 76
}

/**
 * The body from the front and from the back, the groups [lit] in yellow. Which groups they are is
 * written on the page: this only shows where.
 */
private class MuscleScene(
    private val sex: String,
    private val cells: List<FloatArray>,
    private val lit: Set<Muscle>,
    private val density: Float,
) : DotScene("muscles/$sex") {
    override fun place(field: DotField, t: Float): Boolean {
        field.blank()
        val tall = field.floor - field.roof - 14
        if (tall < 60) return false
        val pitch = (min(tall / (BodyCells.ROWS + 0.5f), (field.width - 44) / FIELD) * density).toInt().coerceAtLeast(1)
        val apart = 12 * density
        val left = ((field.width * density - pitch * FIELD - apart) / 2).roundToInt()
        val top = (field.roof * density + (tall * density - pitch * BodyCells.ROWS) / 2).roundToInt()
        val order = order(field)
        for (at in 0 until FIELD * BodyCells.ROWS) {
            val row = at / FIELD
            val side = at % FIELD / BodyCells.COLUMNS
            val column = at % FIELD % BodyCells.COLUMNS
            val light = cells[side][row * BodyCells.COLUMNS + column]
            val i = order[at]
            if (light == 0f) {
                // Waits unseen: the even pattern behind the body is the other dots' work.
                field.now.put(i, field.restX[i], field.restY[i], 0f, 0f)
                continue
            }
            val on = lit.isNotEmpty() &&
                muscleAt(front = side == 0, (column + 0.5f) / BodyCells.COLUMNS, (row + 0.5f) / BodyCells.ROWS, lit)
            val x = left + (side * BodyCells.COLUMNS + column + 0.5f + if (row % 2 == 1) 0.25f else -0.25f) * pitch
            field.now.put(
                i,
                ((x + if (side == 1) apart else 0f).roundToInt()) / density,
                (top + (row + 0.5f) * pitch).roundToInt() / density,
                (if (on) 0.5f else 0.2f + 0.3f * light) * pitch / density,
                if (on) 1f else 0.62f,
                (if (on) DotTone.SUN else DotTone.WHITE).ordinal,
            )
        }
        return false
    }

    private companion object {
        const val FIELD = 2 * BodyCells.COLUMNS
        private var order = IntArray(0)
        private var orderFor = 0f

        /** The field's dots row by row, each row from the left. */
        fun order(field: DotField): IntArray {
            if (orderFor != field.width) {
                orderFor = field.width
                order = (0 until DOTS).sortedWith(compareBy({ field.fineY(it) }, { field.fineX(it) })).toIntArray()
            }
            return order
        }
    }
}

/** The person's own body on the field with [muscles] lit, or null while the plates are being read. */
@Composable
internal fun muscleScene(muscles: Set<Muscle>, sex: String): DotScene? {
    val resources = LocalContext.current.applicationContext.resources
    val density = LocalDensity.current.density
    val cells by produceState(BodyCells.known(sex), sex) {
        if (value == null) value = withContext(Dispatchers.Default) { BodyCells.of(resources, sex) }
    }
    return remember(cells, muscles, density) { cells?.let { MuscleScene(sex, it, muscles, density) } }
}

/** Whether the ray to the left of the point crosses the edge of [shape] an odd number of times. */
internal fun inside(shape: List<Offset>, x: Float, y: Float): Boolean {
    var odd = false
    var before = shape.last()
    for (point in shape) {
        if ((point.y > y) != (before.y > y) &&
            x < (before.x - point.x) * (y - point.y) / (before.y - point.y) + point.x
        ) {
            odd = !odd
        }
        before = point
    }
    return odd
}

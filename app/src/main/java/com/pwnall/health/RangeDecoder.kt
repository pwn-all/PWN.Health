package com.pwnall.health

/**
 * Reads what `tools/range_coder.py` writes, bit for bit: an adaptive binary range coder as LZMA has
 * it, each bit coded against a probability of [PROBABILITY_BITS] bits that learns from the bits coded
 * before it under the same context. The forests, the towns and the relief are written with it; that
 * file documents it.
 */
internal class RangeDecoder(private val data: ByteArray) {
    private var position = 0
    private var range = -1
    private var code = 0

    init {
        repeat(START_BYTES) { code = (code shl Byte.SIZE_BITS) or next() }
    }

    /** One bit under [context], which then learns it. Probabilities start at [HALF]. */
    fun bit(probabilities: IntArray, context: Int): Int {
        val p = probabilities[context]
        val bound = (range ushr PROBABILITY_BITS) * p
        val bit: Int
        if (Integer.compareUnsigned(code, bound) < 0) {
            range = bound
            probabilities[context] = p + ((ONE - p) ushr ADAPT)
            bit = 0
        } else {
            code -= bound
            range -= bound
            probabilities[context] = p - (p ushr ADAPT)
            bit = 1
        }
        normalise()
        return bit
    }

    /** [count] bits at even odds, the highest first: what no context could guess, as a sign. */
    fun direct(count: Int): Int {
        var value = 0
        repeat(count) {
            range = range ushr 1
            val bit = if (Integer.compareUnsigned(code, range) >= 0) 1 else 0
            if (bit == 1) code -= range
            value = (value shl 1) or bit
            normalise()
        }
        return value
    }

    private fun normalise() {
        while (Integer.compareUnsigned(range, TOP) < 0) {
            range = range shl Byte.SIZE_BITS
            code = (code shl Byte.SIZE_BITS) or next()
        }
    }

    /** Past the end the encoder's flush left nothing to read, and it reads as zeros. */
    private fun next(): Int = if (position < data.size) data[position++].toInt() and BYTE else 0.also { position++ }

    companion object {
        const val PROBABILITY_BITS = 11
        const val HALF = 1 shl (PROBABILITY_BITS - 1)
        private const val ONE = 1 shl PROBABILITY_BITS
        private const val ADAPT = 4
        private const val TOP = 1 shl 24
        private const val START_BYTES = 5
        private const val BYTE = 0xFF
    }
}

/**
 * One tile of a mask of cells, [size] rows of [size], row by row from the north-west: as JBIG reads a
 * page, a bit saying whether the row repeats the one above, then, if not, each cell under the context
 * of the ten cells round it already read.
 */
internal fun decodeCellTile(bytes: ByteArray, size: Int): BooleanArray {
    val cells = BooleanArray(size * size)
    val probabilities = IntArray(CELL_CONTEXTS + 1) { RangeDecoder.HALF }
    val decoder = RangeDecoder(bytes)
    for (row in 0 until size) {
        if (decoder.bit(probabilities, REPEAT_CONTEXT) == 1) {
            if (row > 0) System.arraycopy(cells, (row - 1) * size, cells, row * size, size)
            continue
        }
        for (column in 0 until size) {
            cells[row * size + column] = decoder.bit(probabilities, cellContext(cells, size, row, column)) == 1
        }
    }
    return cells
}

/** The ten cells round [row], [column] already read, two rows up, one row up and to the west: 0 off the tile. */
private fun cellContext(cells: BooleanArray, size: Int, row: Int, column: Int): Int {
    var context = 0
    for (index in TEMPLATE_ROWS.indices) {
        val r = row + TEMPLATE_ROWS[index]
        val c = column + TEMPLATE_COLUMNS[index]
        val set = r >= 0 && c >= 0 && c < size && cells[r * size + c]
        context = (context shl 1) or (if (set) 1 else 0)
    }
    return context
}

private const val CELL_CONTEXTS = 1 shl 10
private const val REPEAT_CONTEXT = CELL_CONTEXTS
private val TEMPLATE_ROWS = intArrayOf(-2, -2, -2, -1, -1, -1, -1, -1, 0, 0)
private val TEMPLATE_COLUMNS = intArrayOf(-1, 0, 1, -2, -1, 0, 1, 2, -2, -1)

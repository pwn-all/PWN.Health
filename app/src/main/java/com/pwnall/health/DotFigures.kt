package com.pwnall.health

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// Figures made of numbers: every dot of them has its own place, and says something.

/** A band of dots round ([x], [y]) in even rays from the top, clockwise; the part [share] is lit. */
@Suppress("LongParameterList")
internal fun DotPins.hoop(
    x: Float,
    y: Float,
    r: Float,
    share: Float = 1f,
    rows: Int = 3,
    gap: Float = 6.4f,
    rays: Int = (TURN * r / 7f).roundToInt(),
    tone: DotTone = DotTone.WHITE,
    lit: Float = 2.75f,
    unlit: Float = 1.5f,
    dim: Float = 0.4f,
    strength: Float = 1f,
) {
    for (j in 0 until rays) {
        val q = (j + 0.5f) / rays
        val on = smooth(-0.5f / rays, 0.5f / rays, share - q)
        for (k in 0 until rows) {
            val at = r - k * gap
            add(
                x + at * sin(q * TURN),
                y - at * cos(q * TURN),
                mix(unlit, lit, on) * at / r,
                mix(dim, strength, on),
                if (on > 0.5f) tone else DotTone.WHITE,
            )
        }
    }
}

/** A round mark of 1, 7 or 19 dots. */
internal fun DotPins.bead(x: Float, y: Float, rows: Int, gap: Float, r: Float, tone: DotTone, a: Float = 1f) {
    add(x, y, r, a, tone)
    for (k in 1 until rows) {
        for (j in 0 until k * 6) {
            val q = j / (k * 6f) * TURN
            add(x + k * gap * sin(q), y - k * gap * cos(q), r, a, tone)
        }
    }
}

/** Where bars stand in the free room: shared with the names under them and the finger over them. */
internal class StackRoom(field: DotField, count: Int, val side: Float) {
    val each = (field.width - 2 * side) / count
    val foot = field.floor - 24
    private val across = max(1, (each * 0.78f / 7.4f).roundToInt()).coerceAtMost(9)
    val columns = across
    val pitch = min(if (across == 1) each * 0.8f else each * 0.82f / across, 11f)
    val rows = max(1, ((foot - field.roof - 14) / pitch).toInt())

    fun middle(i: Int) = side + each * (i + 0.5f)
}

/** Bars as stacks of whole dots. [chosen] is drawn in yellow, [goal] as a row of its own. */
@Suppress("LongParameterList")
internal class StackScene(
    key: String,
    private val values: List<Float>,
    private val chosen: Int = -1,
    private val most: Float = values.maxOrNull() ?: 0f,
    private val goal: Float? = null,
    private val side: Float = 24f,
    private val dim: (Float) -> Float = { 1f },
) : DotScene("stack/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        if (values.isEmpty()) {
            field.blank()
            return false
        }
        val room = StackRoom(field, values.size, side)
        val top = max(most, 1e-6f)
        val goalRow = goal?.let { (it / top * room.rows).roundToInt().coerceAtMost(room.rows - 1) } ?: -1
        values.forEachIndexed { i, value ->
            val stands = field.value("$key/$i", value / top) * room.rows
            val lit = if (value > 0) max(1f, stands) else stands
            val picked = i == chosen
            for (row in 0 until room.rows) {
                val on = (lit - row).coerceIn(0f, 1f)
                val mark = row == goalRow && on < 0.5f
                for (k in 0 until room.columns) {
                    pins.add(
                        room.middle(i) + (k - (room.columns - 1) / 2f) * room.pitch,
                        room.foot - room.pitch * (row + 0.5f),
                        mix(if (mark) room.pitch * 0.24f else 1.1f, room.pitch * 0.46f, on),
                        mix(if (mark) 1f else 0.16f, if (picked) 1f else dim(value), on),
                        if (if (on > 0.02f) picked else mark) DotTone.SUN else DotTone.WHITE,
                    )
                }
            }
        }
        field.placePins("$key/${room.rows}", 0f)
        return false
    }
}

/** Where a line of readings stands: shared with the finger over it. */
internal class TrailRoom(field: DotField, private val low: Float, private val high: Float) {
    val left = 30f
    val right = field.width - 30f
    private val foot = field.floor - 46
    private val top = field.roof + 24

    fun x(share: Float) = mix(left, right, share)

    fun y(value: Float) = foot - (value - low) / max(high - low, 1e-6f) * (foot - top)
}

/** A line of readings as a row of even dots, the band of its norm behind it. */
@Suppress("LongParameterList")
internal class TrailScene(
    key: String,
    private val values: List<Float>,
    private val low: Float,
    private val high: Float,
    private val chosen: Int = values.lastIndex,
    private val band: ClosedFloatingPointRange<Float>? = null,
    /** Where along the line each reading is, 0 to 1; evenly when null. */
    private val places: List<Float>? = null,
) : DotScene("trail/$key") {
    private val xs = FloatArray(PATH)
    private val ys = FloatArray(PATH)

    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val ink = field.picture.begin(field)
        if (values.isNotEmpty()) {
            val room = TrailRoom(field, low, high)
            band?.let {
                val top = room.y(it.endInclusive)
                ink.ink(DotTone.WHITE, 0.24f)
                    .box(room.left - 14, top, room.right - room.left + 28, max(6f, room.y(it.start) - top), 6f)
            }
            val at = values.indices.map { i -> room.x(places?.get(i) ?: (i / max(1f, values.lastIndex.toFloat()))) }
            val level = values.mapIndexed { i, v -> field.value("$key/$i", room.y(v)) }
            if (values.size > 1) walk(at, level, pins)
            values.indices.take(MOST_MARKS).forEach { pins.add(at[it], level[it], 4.4f) }
            chosen.takeIf { it in values.indices }?.let {
                pins.bead(at[it], level[it], 3, 5f, 2.7f, DotTone.SUN)
            }
        }
        field.placePicture("$key/${values.size}")
        return false
    }

    /** The line itself: [TRAIL] dots at even steps along a curve through every reading. */
    private fun walk(at: List<Float>, level: List<Float>, pins: DotPins) {
        for (p in 0 until PATH) {
            val along = p / (PATH - 1f) * (at.size - 1)
            val i = along.toInt().coerceAtMost(at.size - 2)
            val u = along - i
            xs[p] = mix(at[i], at[i + 1], u)
            ys[p] = mix(level[i], level[i + 1], u * u * (3 - 2 * u))
        }
        var length = 0f
        for (p in 1 until PATH) length += hypot(xs[p] - xs[p - 1], ys[p] - ys[p - 1])
        val step = length / (TRAIL - 1)
        var gone = 0f
        var next = 0f
        for (p in 1 until PATH) {
            val part = hypot(xs[p] - xs[p - 1], ys[p] - ys[p - 1])
            while (next <= gone + part + 1e-3f && part > 0f) {
                val u = ((next - gone) / part).coerceIn(0f, 1f)
                pins.add(mix(xs[p - 1], xs[p], u), mix(ys[p - 1], ys[p], u), 2.5f)
                next += step
            }
            gone += part
        }
    }

    private companion object {
        const val TRAIL = 96
        const val PATH = 720
        const val MOST_MARKS = 40
    }
}

/** A dial with [share] of its face lit; [running] keeps the last lit dots breathing. */
internal class DialScene(key: String, private val share: Float, private val running: Boolean = false) :
    DotScene("dial/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val r = radius(field)
        val x = field.width / 2
        val y = field.middle()
        ticks(pins, x, y, r, 60, 5)
        pins.hoop(x, y, r - 14, field.value(key, share), tone = DotTone.SUN, dim = 0.35f)
        if (running) {
            val a = share * TURN
            val beat = 0.6f + 0.4f * sin(t * 4)
            pins.bead(x + (r - 20.4f) * sin(a), y - (r - 20.4f) * cos(a), 2, 5f, 2.6f * beat, DotTone.SUN)
        }
        field.placePins(key)
        return running
    }

    companion object {
        fun radius(field: DotField) = min(field.width * 0.36f, (field.floor - field.roof) / 2 - 14).coerceAtLeast(20f)
    }
}

internal fun ticks(pins: DotPins, x: Float, y: Float, r: Float, count: Int, big: Int) {
    for (i in 0 until count) {
        val a = i / count.toFloat() * TURN
        val small = i % big != 0
        pins.add(x + r * sin(a), y - r * cos(a), if (small) 1.7f else 3.2f, if (small) 0.5f else 1f)
    }
}

/** Times of the day on a clock face of 24 hours. */
internal class ClockScene(key: String, private val hours: List<Float>) : DotScene("clock/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val r = DialScene.radius(field) - 6
        val x = field.width / 2
        val y = field.middle()
        pins.hoop(x, y, r, 0f, rays = 96, dim = 0.4f)
        ticks(pins, x, y, r - 24, 24, 6)
        hours.forEachIndexed { i, hour ->
            val a = field.value("$key/$i", hour) / 24 * TURN
            pins.bead(x + (r - 6) * sin(a), y - (r - 6) * cos(a), 4, 5.4f, 2.7f, DotTone.SUN)
        }
        field.placePins(key)
        return false
    }
}

/** Rings, one a set, and round them what is left of the rest: the two that are still to come are yellow. */
internal class SetRingsScene(
    private val sets: Int,
    private val done: Int,
    private val part: Float,
    private val rest: Float,
) : DotScene("rings") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val x = field.width / 2
        val y = field.middle()
        val most = field.room(0.44f)
        val inner = min(sets.coerceIn(1, MOST_RINGS), MOST_RINGS)
        // Each ring's own value: a new set starts from an empty ring, not by unwinding the one before.
        val share = field.value("set/$done", part)
        for (q in 0 until inner) {
            val r = most * (0.43f + 0.45f * q / max(1, inner - 1))
            val rays = (TURN * r / 10.5f).roundToInt()
            for (j in 0 until rays) {
                val f = (j + 0.5f) / rays
                val on = when {
                    q < done -> 1f
                    q == done && part > 0f -> smooth(-0.015f, 0.015f, share - f)
                    else -> 0f
                }
                // While the rest runs, the ring of the set it leads into stands out.
                val tone = if (q == done && rest > 0f) DotTone.SUN else DotTone.WHITE
                pins.add(x + r * sin(f * TURN), y - r * cos(f * TURN), mix(2.2f, 4.7f, on), mix(0.5f, 1f, on), tone)
            }
        }
        val rays = (TURN * most / 9f).roundToInt()
        for (j in 0 until rays) {
            val f = (j + 0.5f) / rays
            pins.add(
                x + most * sin(f * TURN),
                y - most * cos(f * TURN),
                2.7f,
                if (rest > f) 1f else 0f,
                DotTone.SUN,
            )
        }
        field.placePins("rings/$inner", 0.6f)
        return false
    }

    private companion object {
        const val MOST_RINGS = 6
    }
}

/** A half dial with its zones; the reading is a yellow dot on it. [cuts] are the zones' ends. */
internal class GaugeScene(
    key: String,
    private val value: Float,
    private val cuts: List<Float>,
    private val good: Int,
) : DotScene("gauge/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val low = cuts.first()
        val high = cuts.last()
        val top = field.roof + 12
        val foot = field.floor - 34
        val r = min(field.width * 0.42f, foot - top).coerceAtLeast(40f)
        val y = top + r + (foot - top - r) / 2
        val x = field.width / 2
        val rays = (PI.toFloat() * r / 7.2f).roundToInt()
        val share = field.value(key, ((value - low) / (high - low)).coerceIn(0f, 1f))
        val at = (share * (rays - 1)).roundToInt()
        for (j in 0 until rays) {
            val q = j / (rays - 1f)
            val zone = cuts.drop(1).indexOfFirst { mix(low, high, q) <= it }
            val edge = cuts.drop(1).dropLast(1).any { abs((it - low) / (high - low) - q) < 0.5f / (rays - 1) }
            val a = (q - 1) * PI.toFloat()
            for (k in 0 until GAUGE_ROWS) {
                val ring = r - k * GAUGE_GAP
                val on = j == at
                val size = if (on) {
                    3.2f
                } else if (zone == good) {
                    2.9f
                } else {
                    2f
                }
                val strength = if (on) {
                    1f
                } else if (edge) {
                    0f
                } else if (zone == good) {
                    1f
                } else {
                    0.5f
                }
                pins.add(
                    x + ring * cos(a),
                    y + ring * sin(a),
                    size * ring / r,
                    strength,
                    if (on) DotTone.SUN else DotTone.WHITE,
                )
            }
        }
        val a = (share - 1) * PI.toFloat()
        val ring = r - GAUGE_ROWS * GAUGE_GAP - 12
        pins.bead(x + ring * cos(a), y + ring * sin(a), 3, 5f, 2.7f, DotTone.SUN)
        field.placePins(key)
        return false
    }

    private companion object {
        const val GAUGE_ROWS = 5
        const val GAUGE_GAP = 6.8f
    }
}

/** Parts of a whole round a ring: what is taken in its own tones, and the rest left faint. */
internal class BudgetScene(key: String, private val parts: List<Pair<Float, DotTone>>, private val whole: Float) :
    DotScene("budget/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val r = field.room(0.4f)
        val x = field.width / 2
        val y = field.middle()
        val taken = parts.mapIndexed { i, (v, _) -> field.value("$key/$i", v) }
        val all = max(max(whole, taken.sum()), 1e-6f)
        val ends = taken.runningReduce(Float::plus).map { it / all }
        val rays = (TURN * r / 7.4f).roundToInt()
        for (j in 0 until rays) {
            val q = (j + 0.5f) / rays
            val zone = ends.indexOfFirst { q < it }
            val gap = ends.any { it > 0f && abs(it - q) < 0.6f / rays }
            val lit = zone >= 0 && !gap
            for (k in 0 until 5) {
                val ring = r - k * 6.6f
                if (ring <= 4f) continue
                pins.add(
                    x + ring * sin(q * TURN),
                    y - ring * cos(q * TURN),
                    (if (lit) 3f else 1.4f) * ring / r,
                    if (lit) 1f else 0.4f,
                    if (lit) parts[zone].second else DotTone.WHITE,
                )
            }
        }
        field.placePins(key)
        return false
    }
}

/** One dot of a [CellsScene]: how big, how strong and what tone. */
internal data class DotCell(val r: Float, val a: Float = 1f, val tone: DotTone = DotTone.WHITE)

/**
 * A grid of dots, a dot a thing: the days of a year, the hours of a week, a list of allergens.
 * [margins] are the room kept at its left, top, right and bottom for the names of its rows and columns.
 */
internal class CellsScene(
    key: String,
    private val columns: Int,
    private val cells: List<DotCell>,
    private val margins: CellMargins = CellMargins(),
    private val strength: Float = 0.5f,
) : DotScene("cells/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val room = CellRoom(field, columns, (cells.size + columns - 1) / columns, margins)
        cells.forEachIndexed { i, cell ->
            pins.add(room.x(i % columns), room.y(i / columns), cell.r * room.unit, cell.a, cell.tone)
        }
        field.placePins(key, strength)
        return false
    }
}

internal data class CellMargins(
    val left: Float = 22f,
    val top: Float = 8f,
    val right: Float = 22f,
    val bottom: Float = 14f,
    /** The most a cell takes, so that a few of them do not spread over the whole window. */
    val largest: Float = 60f,
)

/** Where the cells of a [CellsScene] stand; a cell's radius of 1 is half of [unit] twice over. */
internal class CellRoom(field: DotField, columns: Int, rows: Int, margins: CellMargins) {
    private val across = min((field.width - margins.left - margins.right) / columns, margins.largest)
    private val down = min((field.floor - field.roof - margins.top - margins.bottom) / rows, margins.largest)
    private val left = margins.left + (field.width - margins.left - margins.right - across * columns) / 2
    private val top = field.roof + margins.top +
        (field.floor - field.roof - margins.top - margins.bottom - down * rows) / 2

    /** Half of the smaller side of a cell: what a radius of 1 fills. */
    val unit = max(0f, min(across, down) / 2)
    val cellWidth = across
    val cellHeight = down

    fun x(column: Int) = left + across * (column + 0.5f)

    fun y(row: Int) = top + down * (row + 0.5f)
}

/** Seven columns of whole dots, a dot a time; [chosen] is the day in yellow. */
internal class TallyScene(key: String, private val counts: List<Int>, private val chosen: Int = counts.lastIndex) :
    DotScene("tally/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val each = (field.width - 72) / counts.size
        val foot = field.floor - 44
        val most = max(8, min(counts.maxOrNull() ?: 0, 16))
        val gap = min(22f, (foot - field.roof - 14) / (most - 1))
        counts.forEachIndexed { day, count ->
            for (k in 0 until most) {
                val on = k < count
                val picked = on && day == chosen
                pins.add(
                    36 + each * (day + 0.5f),
                    foot - k * gap,
                    if (on) gap * 0.39f else 2.2f,
                    if (picked) {
                        1f
                    } else if (on) {
                        0.8f
                    } else {
                        0.35f
                    },
                    if (picked) DotTone.SUN else DotTone.WHITE,
                )
            }
        }
        field.placePins("$key/$most", 0.5f)
        return false
    }
}

/** A day of the cycle ring. */
internal enum class RingDay(val r: Float, val a: Float, val tone: DotTone) {
    PLAIN(5f, 0.7f, DotTone.WHITE),
    PERIOD(8.5f, 1f, DotTone.PINK),
    EXPECTED(8f, 0.8f, DotTone.PINK),
    FERTILE(8f, 1f, DotTone.SKY),
    OVULATION(11f, 1f, DotTone.SKY),
}

/** The cycle as a ring of days from the top, clockwise; the [chosen] day is the large yellow one. */
internal class CycleRingScene(private val days: List<RingDay>, private val chosen: Int) : DotScene("cycle") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val r = radius(field)
        days.forEachIndexed { i, day ->
            val a = i / days.size.toFloat() * TURN
            val on = i == chosen
            pins.add(
                field.width / 2 + r * sin(a),
                field.middle() - r * cos(a),
                if (on) 13f else day.r,
                if (on) 1f else day.a,
                if (on) DotTone.SUN else day.tone,
            )
        }
        field.placePins("cycle", 0.7f)
        return false
    }

    companion object {
        fun radius(field: DotField) = min(field.width * 0.4f, (field.floor - field.roof) / 2 - 16).coerceAtLeast(30f)
    }
}

/** Something near the phone: how far, on which side, and whether it is connected. */
internal data class RadarMark(val key: String, val distance: Float, val turn: Float, val on: Boolean)

/** Waves of even dots go out from the phone, and what answers stands on them. */
internal class RadarScene(private val marks: List<RadarMark>, private val searching: Boolean) : DotScene("radar") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val x = field.width / 2
        val y = field.middle()
        val far = min(field.width * 0.47f, (field.floor - field.roof) / 2 + 6).coerceAtLeast(40f)
        pins.bead(x, y, 4, 6.2f, 3f, DotTone.WHITE)
        for (k in 0 until 4) {
            val q = ((if (searching) t * 0.28f else 0.12f) + k / 4f) % 1
            val r = 26 + q * (far - 26)
            for (j in 0 until 72) {
                val a = (j + k % 2 / 2f) / 72 * TURN
                pins.add(x + r * sin(a), y - r * cos(a), mix(2.8f, 1.5f, q), (1 - q) * 0.85f * smooth(0f, 0.12f, q))
            }
        }
        for (i in 0 until MOST) {
            val mark = marks.getOrNull(i)
            if (mark == null) {
                repeat(19) { pins.add(x, y, 0f, 0f) }
            } else {
                val r = field.value("radar/${mark.key}", if (mark.on) 0.42f else mark.distance) * far
                val tone = if (mark.on) DotTone.MINT else DotTone.SUN
                pins.bead(x + r * sin(mark.turn * TURN), y - r * cos(mark.turn * TURN), 3, 5.2f, 2.55f, tone)
            }
        }
        field.placePins("radar")
        return searching
    }

    companion object {
        const val MOST = 16
    }
}

/** Rings of dots that spread from the word in the middle and gather back; the outer row is the time gone. */
internal class BreathScene(
    private val size: () -> Float,
    private val done: () -> Float,
    private val running: Boolean,
) : DotScene("breath") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val x = field.width / 2
        val y = field.middle()
        val r = min(field.width * 0.42f, (field.floor - field.roof) / 2 - 14).coerceAtLeast(40f)
        val k = size().coerceIn(0f, 1f)
        pins.hoop(x, y, r, done(), rows = 1, rays = 120, tone = DotTone.SUN, dim = 0.55f, unlit = 1.6f)
        for (row in 0 until 8) {
            val rays = 26 + row * 5
            val z = r * mix(0.36f, 0.44f, k) + row * r * mix(0.035f, 0.068f, k)
            val lit = smooth(-0.2f, 1f, k * 1.25f - row / 8f)
            for (j in 0 until rays) {
                val drift = t * 0.004f * if (row % 2 == 1) 1 else -1
                val a = (j / rays.toFloat() + row * 0.013f + drift) * TURN
                val wave = 1 + 0.018f * k * sin(a * 3 + t * 0.9f + row * 0.5f)
                pins.add(
                    x + z * wave * sin(a),
                    y - z * wave * cos(a),
                    mix(1.7f, 3.9f, lit) * (1 - row * 0.035f),
                    mix(0.42f, 1f, lit),
                    if (row > 5) DotTone.SKY else DotTone.WHITE,
                )
            }
        }
        field.placePins("breath")
        return running
    }
}

/** A voice as a row of columns: it moves while the app [speaks], and rests low when it does not. */
internal class VoiceScene(private val speaks: Boolean) : DotScene("voice") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val k = field.value("voice", if (speaks) 1f else 0.35f)
        val tall = min(8, (((field.floor - field.roof) / 2 - 14) / 7.4f).toInt()).coerceAtLeast(1)
        for (i in 0 until 41) {
            val bell = exp(-((i - 20) / 12f) * ((i - 20) / 12f))
            val a = (0.12f + abs(sin(i * 0.28f + if (speaks) t * 6 else 0f))) * bell * k * tall * 1.15f
            for (j in -tall..tall) {
                val q = (a - abs(j) + 1).coerceIn(0f, 1f)
                pins.add(
                    field.width / 2 + (i - 20) * 8.6f,
                    field.middle() + j * 7.4f,
                    mix(1.1f, 3.2f, q),
                    mix(0.16f, 1f, q),
                    if (q > 0.1f && i % 10 == 5) DotTone.SUN else DotTone.WHITE,
                )
            }
        }
        field.placePins("voice/$tall")
        return speaks
    }
}

/** The phone's own movement as a wave: wide while it is carried along, almost flat when it lies. */
internal class TraceScene(private val moving: Boolean) : DotScene("trace") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val y = field.middle()
        val k = field.value("trace", if (moving) 1f else 0.12f) *
            min(1f, ((field.floor - field.roof) / 2 - 16) / 56).coerceAtLeast(0f)
        for (i in 0 until 60) pins.add(field.width * (i + 0.5f) / 60, y, 1.5f, 0.5f)
        for (i in 0 until 90) {
            val x = field.width * (i + 0.5f) / 90
            val q = (x / 70 + t * 1.4f) * TURN / 1.5f
            val e = smooth(0f, 50f, x) * smooth(field.width, field.width - 50, x)
            val wave = sin(q) * 34 + sin(q * 2.1f + 1) * 18 + sin(q * 3.3f) * 7
            pins.add(x, y - wave * k, 3.3f * mix(0.5f, 1f, e), mix(0.2f, 1f, e), DotTone.SUN)
        }
        field.placePins("trace")
        return true
    }
}

/** A place on the map as a circle of its own size round the phone. */
internal class ZoneScene(private val share: Float, private val known: Boolean, private val searching: Boolean) :
    DotScene("zone") {
    override fun place(field: DotField, t: Float): Boolean {
        val pins = field.pins
        pins.clear()
        val x = field.width / 2
        val y = field.middle()
        val most = field.room(0.46f)
        val r = mix(most * 0.3f, most * 0.92f, share)
        val k = field.value("zone", if (known) 1f else 0f)
        val ink = field.picture.begin(field)
        ink.ink(DotTone.WHITE, 0.3f * k).disc(x, y, r * k - 5)
        for (i in 1..3) pins.hoop(x, y, most * i / 3, 0f, rows = 1, rays = 72, dim = 0.35f)
        pins.hoop(x, y, max(4f, r * k), rows = 1, rays = 96, strength = k)
        val q = if (searching) t * 0.9f % 1 else 0f
        pins.hoop(x, y, 20 + q * (most - 20), rows = 1, rays = 60, strength = if (searching) 1 - q else 0f)
        pins.bead(x, y, 3, 5.4f, 2.8f, if (k > 0.5f) DotTone.SUN else DotTone.WHITE)
        field.placePicture("zone")
        return searching
    }
}

/**
 * The day as a range of hills seen from the side: an hour is as high as what was done in it. [hours]
 * are 24 numbers from 0 to 1, [at] is the hour under the finger or the one it is now.
 */
internal class ReliefScene(
    private val hours: List<Float>,
    private val at: () -> Float,
    /** The hour it is: past it there are no hills yet, only the plain. */
    private val until: Float,
) : DotScene("relief") {
    override val tilt get() = 0.6f

    private val horizon = FloatArray(HORIZON)
    private val level = FloatArray(24)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun place(field: DotField, t: Float): Boolean {
        for (h in 0 until 24) level[h] = field.value("hour/$h", hours.getOrElse(h) { 0f })
        val room = ReliefRoom(field.width, field.height, field.floor)
        val cursor = at()
        val sun = ((13 - cursor) / 6).coerceIn(-1f, 1f)
        horizon.fill(1e4f)
        // From the nearest row to the farthest: what a hill in front hides is not drawn.
        for (row in DotField.TILT_ROWS - 1 downTo 0) {
            var before = -1
            var beforeY = 0f
            for (i in field.rows[row]) {
                val z = field.depth[i]
                val h = 12 + field.hour[i] * 2 * room.halfHours
                val ridge = ridge(z)
                val loose = if (z > RIDGE) 0.8f else 0.5f
                val q = h + field.uneven[i] * loose * min(1f, abs(z - RIDGE) * 4)
                val v = height(q) * ridge
                val slope = (height(q + 0.4f) * ridge - v) * sun
                val past = smooth(until + 1.6f, until - 1, h)
                val x = room.x(h, z)
                val y = room.y(z, v)
                val seen = smooth(1.02f, 0.5f, z) * room.open(x, y)
                val bin = ((x / 4).toInt() + 20).coerceIn(0, HORIZON - 1)
                field.now.put(
                    i,
                    x,
                    y,
                    perspective(z) * (1.15f + 2.05f * v + slope * 3).coerceIn(0.8f, 3.2f),
                    (mix(0.34f, 0.5f + 0.85f * v + slope * 1.6f, past) * seen).coerceIn(0f, 1f) *
                        ((horizon[bin] - y) / 2 + 1).coerceIn(0f, 1f),
                )
                if (before >= 0) raise(before, beforeY, bin, y)
                before = bin
                beforeY = y
            }
        }
        return false
    }

    /** What the hill between two dots of a row hides from the rows behind it. */
    private fun raise(from: Int, fromY: Float, to: Int, toY: Float) {
        for (b in from..to) horizon[b] = min(horizon[b], mix(fromY, toY, (b - from) / max(1f, (to - from).toFloat())))
    }

    /** The day's own line along the ridge: solid as far as the day has gone, faint after it. */
    override fun over(field: DotField, canvas: Canvas, shown: Float) {
        val room = ReliefRoom(field.width, field.height, field.floor)
        val cursor = at()
        val wide = field.width
        fun way(from: Float, to: Float) = path {
            var h = from
            moveTo(room.x(h), room.y(RIDGE, height(h)))
            while (h < to) {
                h = min(h + 0.12f, to)
                lineTo(room.x(h), room.y(RIDGE, height(h)))
            }
        }
        line.shader = LinearGradient(wide, 0f, wide - 90, 0f, 0x00FFFFFF, 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP)
        line.alpha = (shown * 0.45f * 255).toInt()
        line.strokeWidth = 2f
        canvas.drawPath(way(cursor, 26.5f), line)
        val sun = DotTone.SUN.argb
        line.shader = LinearGradient(2f, 0f, 64f, 0f, sun and 0xFFFFFF, sun, Shader.TileMode.CLAMP)
        line.alpha = (shown * 255).toInt()
        line.strokeWidth = 3.2f
        canvas.drawPath(way(-2f, cursor), line)
        val x = room.x(cursor)
        val y = room.y(RIDGE, height(cursor))
        knob.color = Color.WHITE
        knob.alpha = (shown * 255).toInt()
        canvas.drawCircle(x, y, 12f, knob)
        knob.color = sun
        knob.alpha = (shown * 255).toInt()
        canvas.drawCircle(x, y, 8f, knob)
    }

    /** How high the day stands at [h], from the springs of its hours. */
    fun height(h: Float): Float = hill(h) { level[it] }

    private fun ridge(z: Float): Float {
        val d = (z - RIDGE) / if (z > RIDGE) 0.5f else 0.4f
        return exp(-d * d)
    }

    companion object {
        /** How far off the line the hours stand on is. */
        const val RIDGE = 0.42f
        private const val HORIZON = 520

        fun perspective(z: Float) = 1 / (1 + 0.7f * z)

        /** How high the hills of [hours] stand at [h] once they have come to rest. */
        fun standing(hours: List<Float>, h: Float): Float = hill(h) { hours.getOrElse(it) { 0f } }

        private inline fun hill(h: Float, level: (Int) -> Float): Float {
            var sum = 0f
            for (k in max(0, (h - 4).toInt())..min(23, (h + 4).toInt())) {
                val d = (h - k - 0.5f) / 1.35f
                sum += level(k) * exp(-d * d)
            }
            return sum * 0.62f
        }
    }
}

/** Where the hours of the [ReliefScene] are on the field: shared with what stands on it and with the finger. */
internal class ReliefRoom(private val width: Float, height: Float, floor: Float) {
    private val span = (width - 52) / ReliefScene.perspective(ReliefScene.RIDGE) / 24
    private val far = ReliefScene.perspective(1f)
    val foot = floor + 18
    val horizon = foot - height * 0.275f
    private val tall = height * if (height < 730) 0.07f else 0.096f

    /** Half of the hours the far edge of the field takes in. */
    val halfHours = width / 2 / (span * far)

    fun x(hour: Float, z: Float = ReliefScene.RIDGE) =
        width / 2 + (hour - 12) * span * ReliefScene.perspective(z)

    fun y(z: Float, v: Float): Float {
        val p = ReliefScene.perspective(z)
        return horizon + (foot - horizon) * (p - far) / (1 - far) - v * tall * p
    }

    fun hour(x: Float) = 12 + (x - width / 2) / (span * ReliefScene.perspective(ReliefScene.RIDGE))

    /** The relief has no edge: it thins out to the sides, to the horizon and under the sheet. */
    fun open(x: Float, y: Float) = smooth(-4f, 64f, x) * smooth(width + 4, width - 64, x) *
        (0.3f + 0.7f * smooth(foot + 16, foot - 70, y))
}

/** A medal's worth of dots thrown out from the middle, falling into a star. */
internal class StarScene(key: String) : DotScene("star/$key") {
    private var order: IntArray? = null
    private var laidFor = 0f

    override fun place(field: DotField, t: Float): Boolean {
        field.blank()
        val r = field.room(0.4f)
        // Its lowest points are nearer to the middle than its highest is.
        val y = field.middle() + r * 0.09f
        val x = field.width / 2
        val spots = spots(r)
        val taken = order?.takeIf { laidFor == field.width + field.floor } ?: claim(field, spots.size).also {
            order = it
            laidFor = field.width + field.floor
        }
        val time = if (field.calm) STAR_SECONDS else t
        spots.forEachIndexed { p, (sx, sy) ->
            val i = taken[p]
            val a = p * 2.39996f
            val away = r * (0.9f + 0.7f * ((p * 37) % 100) / 100f)
            // Out from the middle at once, then each to its place in the star.
            val out = smooth(0f, 0.45f, time)
            val home = smooth(0.35f + 0.35f * ((p * 53) % 100) / 100f, 1.5f, time)
            field.now.put(
                i,
                x + mix(cos(a) * away * out, sx, home),
                y + mix(sin(a) * away * out, sy, home),
                mix(2f, step(r) * 0.46f, home),
                smooth(0f, 0.2f, time),
                DotTone.SUN.ordinal,
            )
        }
        return time < STAR_SECONDS
    }

    private fun claim(field: DotField, count: Int): IntArray {
        val x = field.width / 2
        val y = field.middle()
        val near = (0 until DOTS).sortedBy { hypot(field.restX[it] - x, field.restY[it] - y) }
        return IntArray(count) { near[it] }
    }

    private fun step(r: Float) = max(6.4f, r / 17)

    /** Five-pointed stars one within another, the outermost of radius [r]: dots along the edges keep them straight. */
    private fun spots(r: Float): List<Pair<Float, Float>> = buildList {
        val step = step(r)
        var size = r
        while (size > step) {
            repeat(10) { side ->
                val (fromX, fromY) = corner(side, size)
                val (toX, toY) = corner(side + 1, size)
                val dots = max(1, (hypot(toX - fromX, toY - fromY) / step).roundToInt())
                repeat(dots) { add(mix(fromX, toX, it / dots.toFloat()) to mix(fromY, toY, it / dots.toFloat())) }
            }
            size -= step * 0.9f / STAR_FACE
        }
        add(0f to 0f)
    }

    /** The points and the notches of a star in turn, from its top. */
    private fun corner(at: Int, r: Float): Pair<Float, Float> {
        val away = if (at % 2 == 0) r else r * STAR_NOTCH
        return away * sin(at * TURN / 10) to -away * cos(at * TURN / 10)
    }

    private companion object {
        const val STAR_SECONDS = 1.6f

        /** How deep a notch goes, and how far that leaves an edge from the middle, both for a star of one. */
        const val STAR_NOTCH = 0.46f
        const val STAR_FACE = 0.396f
    }
}

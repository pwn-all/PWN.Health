package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withScale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How many dots the field is made of. The same ones draw every page of the app: between two pages
 * they travel from the places of one drawing to the places of the next, and none is ever added.
 */
internal const val DOTS = 5760

internal const val TURN = 6.2831855f

/** The colours a dot can take, by [DotTone]. */
internal enum class DotTone(val argb: Int) {
    WHITE(0xFFFFFFFF.toInt()),
    SUN(0xFFFFD65C.toInt()),
    CREAM(0xFFFFF1C9.toInt()),
    SALMON(0xFFFF9D7C.toInt()),
    LIME(0xFFC4E67A.toInt()),
    SKY(0xFF9ED2FF.toInt()),
    MINT(0xFF7FE0B4.toInt()),
    PINK(0xFFFF9FB4.toInt()),
    LILAC(0xFFC9B8FF.toInt()),
    WATER(0xFF5FB7FF.toInt()),
    WOOD(0xFF5FC98A.toInt()),
    RED(0xFFFF6F61.toInt()),
    ORANGE(0xFFFFB347.toInt()),
    YELLOW(0xFFE8F27A.toInt()),
    TEAL(0xFF6FE3D2.toInt()),
    BLUE(0xFF7F9CFF.toInt()),
    PURPLE(0xFFB98CFF.toInt()),
    ROSE(0xFFFF8AD1.toInt()),
    SAND(0xFFD9C3A3.toInt()),
}

/** Where every dot is: its middle and radius in dp, its strength, and its [DotTone] by number. */
internal class DotSet {
    val x = FloatArray(DOTS)
    val y = FloatArray(DOTS)
    val r = FloatArray(DOTS)
    val a = FloatArray(DOTS)
    val tone = IntArray(DOTS)

    fun put(i: Int, x: Float, y: Float, r: Float, a: Float, tone: Int = 0) {
        this.x[i] = x
        this.y[i] = y
        this.r[i] = r
        this.a[i] = a
        this.tone[i] = tone
    }

    fun copyFrom(other: DotSet) {
        other.x.copyInto(x)
        other.y.copyInto(y)
        other.r.copyInto(r)
        other.a.copyInto(a)
        other.tone.copyInto(tone)
    }
}

/** The dots of a figure, each in its exact place: filled by a scene, then handed to the field. */
internal class DotPins {
    var count = 0
        private set
    private var data = FloatArray(PIN_FIELDS * 512)

    fun clear() {
        count = 0
    }

    fun add(x: Float, y: Float, r: Float, a: Float = 1f, tone: DotTone = DotTone.WHITE) {
        if ((count + 1) * PIN_FIELDS > data.size) data = data.copyOf(data.size * 2)
        val at = count++ * PIN_FIELDS
        data[at] = x
        data[at + 1] = y
        data[at + 2] = r
        data[at + 3] = a
        data[at + 4] = tone.ordinal.toFloat()
    }

    fun x(i: Int) = data[i * PIN_FIELDS]

    fun y(i: Int) = data[i * PIN_FIELDS + 1]

    fun r(i: Int) = data[i * PIN_FIELDS + 2]

    fun a(i: Int) = data[i * PIN_FIELDS + 3]

    fun tone(i: Int) = data[i * PIN_FIELDS + 4].toInt()
}

private const val PIN_FIELDS = 5

/** A number on its way to where it was sent, in the same springs as the rest of the app. */
internal class DotSpring(var value: Float, private val damping: Float, private val stiffness: Float) {
    var target = value
    private var speed = 0f

    fun jump(to: Float) {
        value = to
        target = to
        speed = 0f
    }

    fun kick(by: Float) {
        speed += by
    }

    /** One frame of the way; true while there is any left. */
    fun step(seconds: Float): Boolean {
        if (value == target && speed == 0f) return false
        val drag = 2 * damping * sqrt(stiffness)
        val h = seconds / SPRING_STEPS
        repeat(SPRING_STEPS) {
            speed += (-stiffness * (value - target) - drag * speed) * h
            value += speed * h
        }
        if (abs(value - target) < SPRING_REST && abs(speed) < SPRING_REST * 8) jump(target)
        return value != target
    }
}

private const val SPRING_STEPS = 4
private const val SPRING_REST = 0.0008f

/** What is left to move after a frame. */
internal enum class DotMotion {
    /** Nothing: no frame is asked for until something changes. */
    REST,

    /** Something is on its way to its place and will get there. */
    SETTLING,

    /** Only what moves for as long as it is looked at: breathing, a search. */
    ENDLESS,
}

/**
 * One drawing of the field. [key] says what it is a drawing of: a scene with another key is another
 * drawing, and the dots travel to it; one with the same key is the same drawing with other numbers
 * in it, and only what those numbers move moves.
 */
internal abstract class DotScene(val key: String) {
    /** How flat the dots lie: 1 is round, less is seen from the side. */
    open val tilt: Float get() = 1f

    /** Puts every dot in [DotField.now], [t] seconds after the scene came on. True while it moves by itself. */
    abstract fun place(field: DotField, t: Float): Boolean

    /** Lines over the dots, in dp. [shown] is how far the dots have got to their places. */
    open fun over(field: DotField, canvas: Canvas, shown: Float) = Unit
}

/** The field left to itself: an even, faint pattern under the words. */
internal object RestScene : DotScene("rest") {
    override fun place(field: DotField, t: Float): Boolean {
        field.blank()
        return false
    }
}

/**
 * The field of dots behind the app: the places they rest at, the scene they are drawing, and the
 * way from the last scene to this one. Everything is in dp. It holds no clock and asks for no
 * frames: [frame] is told the time and says whether it wants another.
 */
@Suppress("TooManyFunctions")
internal class DotField {
    var width = 0f
        private set
    var height = 0f
        private set

    /** Where the words of the title end, and where the sheet begins: a drawing stands between them. */
    var roof = 108f
        private set
    var floor = 320f
        private set
    private var reach = 0f

    /** With this on nothing travels: every drawing is simply there. */
    var calm = false

    val now = DotSet()
    private val old = DotSet()
    private val out = DotSet()
    private val delay = FloatArray(DOTS)

    /** The even places: a coarse grid of 48 by 72, whose spare dots wait unseen under it. */
    val restX = FloatArray(DOTS)
    val restY = FloatArray(DOTS)
    val spare = BooleanArray(DOTS)

    /** The fine grid a picture is read into, 72 by 80. */
    private val fineX = FloatArray(DOTS)
    private val fineY = FloatArray(DOTS)

    /** The place in the tilted day: its hour, how far off it is, and its own unevenness. */
    val hour = FloatArray(DOTS)
    val depth = FloatArray(DOTS)
    val uneven = FloatArray(DOTS)
    val rows = Array(TILT_ROWS) { IntArray(TILT_COLUMNS) }

    val pins = DotPins()
    val picture = DotPicture()

    var scene: DotScene = RestScene
        private set
    private var since = 0f
    private var clock = 0f
    private var morphFrom = -1f
    private var oldTilt = 1f
    private var tilt = 1f
    private var again = false
    private val named = HashMap<String, DotSpring>()
    private val claims = HashMap<String, IntArray>()
    private var quiet = FloatArray(0)
    private var quietWidth = 0

    /** Seconds since the scene came on. */
    val age: Float get() = clock - since

    /** The middle of the free room, or [share] of the way down it. */
    fun middle(share: Float = 0.5f) = mix(roof, floor, share)

    /** The largest round thing that fits: [share] of the width, or what the free room allows. */
    fun room(share: Float) = min(width * share, (floor - roof) / 2 - ROOM_MARGIN).coerceAtLeast(0f)

    /** A named value that follows what it is given: read, it is where it has got to. */
    fun value(name: String, to: Float, spring: DotSpringKind = DotSpringKind.FIELD): Float {
        val held = named[name]
        if (held == null) {
            named[name] = spring.at(to)
            return to
        }
        if (held.target != to) {
            if (calm) held.jump(to) else held.target = to
            again = true
        }
        return held.value
    }

    /** Sets a [value] off from somewhere else than where it stands. */
    fun start(name: String, from: Float, kick: Float = 0f, spring: DotSpringKind = DotSpringKind.FIELD) {
        if (calm) return
        val held = named.getOrPut(name) { spring.at(from) }
        held.value = from
        held.kick(kick)
        again = true
    }

    /** Asks for another frame of a drawing that moves by itself and will come to an end. */
    fun goOn() {
        again = true
    }

    /** The window's size. True when it changed and everything has to be laid out again. */
    fun resize(width: Float, height: Float): Boolean {
        if (width == this.width && height == this.height) return false
        this.width = width
        this.height = height
        claims.clear()
        morphFrom = -1f
        quietWidth = ceil(width / QUIET_CELL).toInt() + 1
        quiet = FloatArray(quietWidth * QUIET_ROWS) { 1f }
        layOut()
        picture.resize(height)
        return true
    }

    private fun layOut() {
        val fine = width / FINE_COLUMNS
        reach = deep()
        // 96 tiles of 60 dots, 15 by 4 when tilted, 6 by 6 coarse and 9 across when fine, so that a
        // dot is near the same place in every one of the three and never crosses the window.
        for (i in 0 until DOTS) {
            val tile = i / TILE
            val k = i % TILE
            val f = k % COARSE_TILE
            val tc = tile % TILE_COLUMNS
            val tr = tile / TILE_COLUMNS
            val fc = tc * 6 + f % 6
            val fr = tr * 6 + f / 6
            val c = tc * 15 + k % 15
            val r = tr * 4 + k / 15
            spare[i] = k >= COARSE_TILE
            restX[i] = (fc + 0.5f + stagger(fr)) * width / COARSE_COLUMNS
            restY[i] = (fr + 0.5f) * reach / COARSE_ROWS
            hour[i] = (c + 0.5f + stagger(r)) / TILT_COLUMNS - 0.5f
            depth[i] = 1f - r / (TILT_ROWS - 1f)
            rows[r][c] = i
            uneven[i] = 0.75f * sin(depth[i] * 8 + hour[i] * 14) + 0.25f * sin(depth[i] * 21 - hour[i] * 28)
            val q = tr * TILE + k
            val gr = q / 9
            fineX[i] = (tc * 9 + q % 9 + 0.5f + stagger(gr)) * fine
            fineY[i] = FINE_TOP + (gr + 0.5f) * fine
        }
    }

    /** How far down the even pattern goes: to the foot of a page that is all field, when there is one. */
    private fun deep() = max(height * FIELD_SHARE, floor)

    private fun stagger(row: Int) = if (row % 2 == 1) 0.25f else -0.25f

    /** Where the drawing may stand. True when it moved. */
    fun frameTo(roof: Float, floor: Float): Boolean {
        if (abs(roof - this.roof) < 0.5f && abs(floor - this.floor) < 0.5f) return false
        this.roof = roof
        this.floor = floor
        claims.clear()
        if (width > 0f && deep() != reach) layOut()
        return true
    }

    /**
     * Another scene, or the same one with other numbers. The dots set off nearest to
     * ([fromX], [fromY]) first, which is where the finger was.
     */
    fun show(next: DotScene, fromX: Float = width / 2, fromY: Float = floor) {
        val another = next.key != scene.key
        if (another) {
            travel(fromX, fromY)
            since = clock
        }
        scene = next
    }

    /** Lets every dot go from where it is now to where the next frame puts it. */
    fun travel(fromX: Float = width / 2, fromY: Float = floor) {
        if (calm || width == 0f) return
        old.copyFrom(out)
        oldTilt = tilt
        for (i in 0 until DOTS) delay[i] = hypot(old.x[i] - fromX, old.y[i] - fromY) / DELAY_REACH * DELAY
        morphFrom = clock
    }

    /** Moves everything on to [seconds], and says what is left to move. */
    fun frame(seconds: Float): DotMotion {
        if (width == 0f) return DotMotion.REST
        val dt = (seconds - clock).coerceIn(0f, LONGEST_FRAME)
        if (clock == 0f) {
            since = seconds
            if (morphFrom >= 0f) morphFrom = seconds
        }
        clock = seconds
        var settling = false
        for (spring in named.values) if (spring.step(dt)) settling = true
        again = false
        val moves = scene.place(this, clock - since) && !calm
        tilt = scene.tilt
        if (morphFrom >= 0f) {
            val t = clock - morphFrom
            for (i in 0 until DOTS) between(i, t - delay[i])
            tilt = mix(oldTilt, tilt, settle(t - 0.15f).coerceIn(0f, 1f))
            if (t >= MORPH_SECONDS) morphFrom = -1f
            settling = true
        } else {
            out.copyFrom(now)
        }
        return when {
            settling || again -> DotMotion.SETTLING
            moves -> DotMotion.ENDLESS
            else -> DotMotion.REST
        }
    }

    private fun between(i: Int, t: Float) {
        val k = settle(t)
        val c = k.coerceIn(0f, 1f)
        out.x[i] = mix(old.x[i], now.x[i], k)
        out.y[i] = mix(old.y[i], now.y[i], k)
        out.r[i] = mix(old.r[i], now.r[i], c)
        out.a[i] = mix(old.a[i], now.a[i], c)
        out.tone[i] = if (c > 0.5f) now.tone[i] else old.tone[i]
    }

    /** The even pattern, [strength] of its usual self: what dots with nothing to draw go back to. */
    fun blank(strength: Float = 1f) {
        for (i in 0 until DOTS) {
            if (spare[i]) {
                now.put(i, restX[i], restY[i], 0f, 0f)
            } else {
                now.put(i, restX[i], restY[i], 1f, REST_ALPHA * strength * under(restY[i]))
            }
        }
    }

    /** The pattern thins out behind the title. */
    private fun under(y: Float) = 0.3f + 0.7f * smooth(60f, 100f, y)

    /**
     * [pins] stood exactly where they are, over the even pattern at [strength]. Each takes the dot
     * that rests nearest to it, and keeps it for as long as the figure has as many of them.
     */
    fun placePins(name: String, strength: Float = 1f) {
        blank(strength)
        val taken = claims.getOrPut("$name/${pins.count}") { claim(restX, restY, 0f) { !spare[it] } }
        stand(taken)
    }

    /** A picture read back as dots; [name] is what the pins over it are remembered by. */
    fun placePicture(name: String) {
        val slide = max(0f, floor + 16 - (FINE_TOP + FINE_ROWS * width / FINE_COLUMNS))
        val largest = width / FINE_COLUMNS * 0.49f
        picture.read(this, slide, largest)
        if (pins.count == 0) return
        val taken = claims.getOrPut("$name/${pins.count}") { claim(fineX, fineY, slide) { it % 2 == 1 } }
        stand(taken)
    }

    fun fineX(i: Int) = fineX[i]

    fun fineY(i: Int) = fineY[i]

    /** The faint pattern of a fine dot with nothing under it. */
    fun faint(y: Float) = PICTURE_REST_ALPHA * under(y)

    private inline fun claim(xs: FloatArray, ys: FloatArray, slide: Float, free: (Int) -> Boolean): IntArray {
        if (claims.size > MOST_CLAIMS) claims.clear()
        val used = BooleanArray(DOTS) { !free(it) }
        return IntArray(min(pins.count, DOTS / 2)) { p ->
            var best = -1
            var nearest = Float.MAX_VALUE
            for (i in 0 until DOTS) {
                if (used[i]) continue
                val dx = xs[i] - pins.x(p)
                val dy = ys[i] + slide - pins.y(p)
                val d = dx * dx + dy * dy
                if (d < nearest) {
                    nearest = d
                    best = i
                }
            }
            if (best >= 0) used[best] = true
            best
        }
    }

    private fun stand(taken: IntArray) {
        for (p in taken.indices) {
            val i = taken[p]
            if (i >= 0) now.put(i, pins.x(p), pins.y(p), pins.r(p), pins.a(p), pins.tone(p))
        }
    }

    /** Where words lie on the field the dots step back: [words] are left, top, right, bottom in dp. */
    fun hush(words: Collection<FloatArray>) {
        quiet.fill(1f)
        val pad = QUIET_PAD
        for (word in words) {
            val left = word[0]
            val top = word[1]
            val right = word[2]
            val bottom = word[3]
            val rowsOf = max(0, ((top - pad) / QUIET_CELL).toInt())..min(
                QUIET_ROWS - 1,
                ((bottom + pad) / QUIET_CELL).toInt(),
            )
            val columnsOf = max(0, ((left - pad) / QUIET_CELL).toInt())..min(
                quietWidth - 1,
                ((right + pad) / QUIET_CELL).toInt(),
            )
            for (row in rowsOf) {
                for (column in columnsOf) {
                    val x = column * QUIET_CELL + 3
                    val y = row * QUIET_CELL + 3
                    val away = hypot(max(max(left - x, 0f), x - right), max(max(top - y, 0f), y - bottom))
                    val at = row * quietWidth + column
                    quiet[at] = min(quiet[at], smooth(0f, pad + 3, away))
                }
            }
        }
    }

    private fun quietAt(x: Float, y: Float): Float {
        val row = (y / QUIET_CELL).toInt().coerceIn(0, QUIET_ROWS - 1)
        val column = (x / QUIET_CELL).toInt().coerceIn(0, quietWidth - 1)
        return quiet[row * quietWidth + column]
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bucketOf = IntArray(DOTS)
    private val counts = IntArray(BUCKETS + 1)
    private val points = FloatArray(DOTS * 2)

    /**
     * Draws the dots down to [until]. Dots of one tone, strength and size go in one call, so a
     * frame is a few hundred calls and not a few thousand.
     */
    fun draw(canvas: Canvas, density: Float, until: Float) {
        if (width == 0f) return
        counts.fill(0)
        for (i in 0 until DOTS) {
            val bucket = bucket(i, until)
            bucketOf[i] = bucket
            if (bucket >= 0) counts[bucket + 1]++
        }
        for (b in 1..BUCKETS) counts[b] += counts[b - 1]
        // From here a bucket's count is where its next point goes, and at the end where it stops.
        for (i in 0 until DOTS) {
            val bucket = bucketOf[i]
            if (bucket < 0) continue
            val at = counts[bucket]++ * 2
            points[at] = out.x[i] * density
            points[at + 1] = out.y[i] * density / tilt
        }
        canvas.withScale(1f, tilt) {
            var start = 0
            for (b in 0 until BUCKETS) {
                val end = counts[b]
                if (end > start) {
                    paint.color = DotTone.entries[b / (SIZES * STRENGTHS)].argb
                    paint.alpha = (b / SIZES % STRENGTHS + 1) * 255 / STRENGTHS
                    paint.strokeWidth = (b % SIZES + 1) * SIZE_STEP * 2 * density
                    drawPoints(points, start * 2, (end - start) * 2, paint)
                }
                start = end
            }
        }
        val shown = if (morphFrom < 0f) 1f else smooth(0.5f, 1f, (clock - morphFrom) / MORPH_SECONDS)
        canvas.withScale(density, density) { scene.over(this@DotField, this, shown) }
    }

    private fun bucket(i: Int, until: Float): Int {
        val x = out.x[i]
        val y = out.y[i]
        val r = out.r[i]
        if (out.a[i] < UNSEEN || r < 0.2f) return -1
        if (y !in -6f..until || x !in -6f..width + 6) return -1
        val a = out.a[i] * quietAt(x, y)
        if (a < UNSEEN) return -1
        val strength = (a * STRENGTHS).roundToInt().coerceIn(1, STRENGTHS) - 1
        val size = (r / SIZE_STEP).roundToInt().coerceIn(1, SIZES) - 1
        return (out.tone[i] * STRENGTHS + strength) * SIZES + size
    }

    companion object {
        const val TILT_COLUMNS = 120
        const val TILT_ROWS = 48
        const val FINE_COLUMNS = 72
        const val FINE_ROWS = 80
        private const val FINE_TOP = 52f
        private const val COARSE_COLUMNS = 48
        private const val COARSE_ROWS = 72
        private const val TILE = 60
        private const val COARSE_TILE = 36
        private const val TILE_COLUMNS = 8

        /** How far down the window the even pattern reaches under an ordinary page. */
        private const val FIELD_SHARE = 0.75f
        private const val ROOM_MARGIN = 16f
        private const val REST_ALPHA = 0.17f
        private const val PICTURE_REST_ALPHA = 0.15f
        private const val MORPH_SECONDS = 1.15f
        private const val DELAY = 0.42f
        private const val DELAY_REACH = 900f
        private const val LONGEST_FRAME = 0.034f
        private const val QUIET_CELL = 6f
        private const val QUIET_ROWS = 220
        private const val QUIET_PAD = 9f
        private const val MOST_CLAIMS = 24
        private const val UNSEEN = 0.03f
        private const val STRENGTHS = 14
        private const val SIZES = 96
        private const val SIZE_STEP = 0.25f
        private val BUCKETS = DotTone.entries.size * STRENGTHS * SIZES
    }
}

/** How a [DotField.value] moves: with the field, or as quickly as a control under a finger. */
internal enum class DotSpringKind(private val damping: Float, private val stiffness: Float) {
    FIELD(0.85f, 90f),
    CONTROL(0.8f, 380f),
    QUICK(0.6f, 800f),
    SLOW(1f, 60f),
    LIQUID(0.3f, 20f),
    ;

    fun at(value: Float) = DotSpring(value, damping, stiffness)
}

/** Where the field's own spring has got to [t] seconds after it was let go, from 0 to 1. */
private fun settle(t: Float): Float {
    if (t <= 0f) return 0f
    val w = sqrt(90f)
    val z = 0.85f
    val d = w * sqrt(1 - z * z)
    return 1 - exp(-z * w * t) * (cos(d * t) + z * w / d * sin(d * t))
}

internal fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

/** From 0 at [a] to 1 at [b], easing at both ends; [a] may be the larger. */
internal fun smooth(a: Float, b: Float, v: Float): Float {
    val k = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return k * k * (3 - 2 * k)
}

/**
 * A scene drawn as an ordinary picture and read back as dots: how solid it is becomes the size of a
 * dot, and its colour the nearest [DotTone].
 */
internal class DotPicture {
    private var bitmap: Bitmap? = null
    private var pixels = IntArray(0)
    var ink = DotInk(Canvas())
        private set

    fun resize(height: Float) {
        val tall = ceil(height * PICTURE_SHARE).toInt().coerceIn(1, TALLEST)
        if (bitmap?.height == tall) return
        val made = createBitmap(PICTURE_WIDTH, tall)
        bitmap = made
        pixels = IntArray(PICTURE_WIDTH * tall)
        ink = DotInk(Canvas(made))
    }

    /** An empty picture, its units the field's own dp. */
    fun begin(field: DotField): DotInk {
        bitmap?.eraseColor(0)
        ink.reset(PICTURE_WIDTH / field.width)
        return ink
    }

    fun read(field: DotField, slide: Float, largest: Float) {
        val map = bitmap ?: return
        val tall = map.height
        map.getPixels(pixels, 0, PICTURE_WIDTH, 0, 0, PICTURE_WIDTH, tall)
        val across = PICTURE_WIDTH / field.width
        val now = field.now
        for (i in 0 until DOTS) {
            val x = field.fineX(i)
            val y = field.fineY(i) + slide
            val left = (x * across - 1.3f).toInt()
            val top = (y - 1.3f).toInt()
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (q in 0 until SAMPLES) {
                val px = left + (q and 1) * 2
                val py = top + (q shr 1) * 2
                if (px !in 0 until PICTURE_WIDTH || py !in 0 until tall) continue
                val c = pixels[py * PICTURE_WIDTH + px]
                val alpha = c ushr 24
                a += alpha
                r += (c shr 16 and 0xFF) * alpha
                g += (c shr 8 and 0xFF) * alpha
                b += (c and 0xFF) * alpha
            }
            val solid = a / (255f * SAMPLES)
            if (solid < 0.06f) {
                now.put(i, x, y, 0.8f, if (i % 2 == 1) 0f else field.faint(y))
            } else {
                now.put(
                    i,
                    x,
                    y,
                    mix(1f, largest, sqrt(solid)),
                    (0.1f + 0.9f * solid).coerceAtMost(1f),
                    nearestTone(r / a, g / a, b / a),
                )
            }
        }
    }

    private fun nearestTone(r: Int, g: Int, b: Int): Int {
        var best = 0
        var nearest = Int.MAX_VALUE
        for (t in TONE_RED.indices) {
            val dr = TONE_RED[t] - r
            val dg = TONE_GREEN[t] - g
            val db = TONE_BLUE[t] - b
            val d = dr * dr + dg * dg + db * db
            if (d < nearest) {
                nearest = d
                best = t
            }
        }
        return best
    }

    private companion object {
        const val PICTURE_WIDTH = 390
        const val PICTURE_SHARE = 0.78f
        const val TALLEST = 1200
        const val SAMPLES = 4
        val TONE_RED = IntArray(DotTone.entries.size) { DotTone.entries[it].argb shr 16 and 0xFF }
        val TONE_GREEN = IntArray(DotTone.entries.size) { DotTone.entries[it].argb shr 8 and 0xFF }
        val TONE_BLUE = IntArray(DotTone.entries.size) { DotTone.entries[it].argb and 0xFF }
    }
}

package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Drawings of things. Each is drawn round 0, 0 in its own size, and set into the free room whole:
// it grows or shrinks with the room and is never cut by the sheet.

/**
 * A drawing that is [up] and [down] of its middle and [side] to each side of it, no larger than
 * [largest] times its own size.
 */
internal abstract class PictureScene(
    key: String,
    private val up: Float,
    private val down: Float,
    private val side: Float,
    private val largest: Float = 1.25f,
) : DotScene(key) {
    /** Draws the thing, its middle at 0, 0. True while it moves by itself. */
    abstract fun DotInk.paint(field: DotField, t: Float): Boolean

    /** Exact dots beside the picture, in the field's own dp. */
    open fun pin(field: DotField, t: Float) = Unit

    final override fun place(field: DotField, t: Float): Boolean {
        val ink = field.picture.begin(field)
        val top = field.roof + 6
        val foot = field.floor - 14
        val scale = min(min(largest, (foot - top) / (up + down)), (field.width - 40) / 2 / side)
        field.pins.clear()
        var moves = false
        if (scale > SMALLEST) {
            ink.save()
            ink.move(field.width / 2, top + (foot - top - (up + down) * scale) / 2 + up * scale)
            ink.scale(scale)
            moves = with(ink) { paint(field, t) }
            ink.restore()
            pin(field, t)
        }
        field.placePicture(key)
        return moves
    }

    private companion object {
        /** A drawing with less room than this would be a smudge. */
        const val SMALLEST = 0.25f
    }
}

/** A capsule, the part [share] of it full. */
internal class CapsuleScene(private val share: Float) : PictureScene("capsule", 86f, 86f, 112f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val full = field.value("capsule", share)
        turn(-30f)
        ink(DotTone.WHITE, 0.14f).box(-L, -R, 2 * L, 2 * R, R)
        ink(DotTone.WHITE, 0.75f).frame(-L + 4, -R + 4, 2 * L - 8, 2 * R - 8, R, 7f)
        held {
            clip(-L, -R, -L + 2 * L * full, R)
            ink(DotTone.WHITE).box(-L, -R, 2 * L, 2 * R, R)
        }
        erase { box(-4f, -R, 8f, 2 * R) }
        return false
    }

    private companion object {
        const val L = 120f
        const val R = 46f
    }
}

/** A heart filled up to [share]; [beats] a minute make it move, none leave it still. */
internal class HeartScene(private val share: Float, private val beats: Int = 0) :
    PictureScene("heart", 86f, 118f, 111f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val k = 6.4f * (1 + 0.08f * if (beats > 0) thump(t * beats / 60) else 0f)
        val heart = heartPath(k)
        ink(DotTone.WHITE, 0.42f).fill(heart)
        held {
            clip(heart)
            ink(DotTone.WHITE).box(-200f, 17 * k - 29 * k * field.value("heart", share), 400f, 400f)
        }
        return beats > 0
    }
}

/** The two knocks of a heartbeat at [beat] of the way through them. */
internal fun thump(beat: Float): Float {
    val q = beat % 1
    return smooth(0f, 0.1f, q) * smooth(0.24f, 0.12f, q) + 0.7f * smooth(0.26f, 0.36f, q) * smooth(0.52f, 0.4f, q)
}

/** One face, drawn from [mood]: -1 is bad and 1 is excellent. */
internal class FaceScene(private val mood: Float) : PictureScene("face", 130f, 130f, 130f, 1f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val n = field.value("mood", mood, DotSpringKind.CONTROL)
        ink(DotTone.SUN).disc(0f, 0f, 130f)
        val e = ((n - 0.25f) / 0.5f).coerceIn(0f, 1f)
        erase {
            for (s in intArrayOf(-1, 1)) {
                held {
                    move(s * 44f, -28f)
                    if (e < 0.5f) {
                        fill(path { addOval(-11f, -17 * (1 - e), 11f, 17 * (1 - e), Path.Direction.CW) })
                    } else {
                        stroke(
                            path {
                                moveTo(-20f, 8f)
                                quadTo(0f, -26 * e, 20f, 8f)
                            },
                            11f,
                        )
                    }
                }
            }
            val top = 36 + if (n < 0) -n * 8 else 0f
            val high = if (n > 0) 4 * n else 20 * n
            val low = 11 + n.coerceAtLeast(0f) * 39
            fill(
                path {
                    moveTo(-56f, top)
                    quadTo(0f, top + high * 2, 56f, top)
                    lineTo(54f, top + 11)
                    quadTo(0f, top + high * 2 + low * 2 - 11, -54f, top + 11)
                    close()
                },
            )
        }
        return false
    }
}

/** A round thing cut into its parts, with a hole for the figure in its middle. */
internal class SectorScene(key: String, private val parts: List<Pair<Float, DotTone>>, private val size: Float = 1f) :
    PictureScene("sectors/$key", 128f, 128f, 128f, 1.1f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val shares = parts.mapIndexed { i, (v, _) ->
            field.value("$key/$i", v, DotSpringKind.CONTROL).coerceAtLeast(0f)
        }
        val whole = shares.sum()
        val r = 116 * size.coerceIn(0.7f, 1f)
        if (whole <= 0f) {
            ink(DotTone.WHITE, 0.3f).disc(0f, 0f, r)
        } else {
            var from = 0f
            shares.forEachIndexed { i, v ->
                ink(parts[i].second).sector(0f, 0f, r, from, v / whole)
                from += v / whole
            }
        }
        erase {
            if (shares.count { it > 0f } > 1) {
                var from = 0f
                for (v in shares) {
                    val a = from * TURN - TURN / 4
                    line(0f, 0f, r * 1.1f * cos(a), r * 1.1f * sin(a), 9f)
                    from += v / whole
                }
            }
            disc(0f, 0f, 50f)
        }
        ink(DotTone.WHITE, 0.6f).ring(0f, 0f, r + 11, 5f)
        return false
    }
}

/** What a [VesselScene] is a vessel of. */
internal enum class Vessel(val up: Float, val down: Float, val side: Float, val full: Float, val empty: Float) {
    DROP(129f, 139f, 104f, -90f, 135f),
    CUP(134f, 78f, 116f, -46f, 72f),
    GLASS(110f, 114f, 80f, -96f, 34f),
    FLAME(126f, 116f, 88f, -110f, 112f),
    ;

    val outline: Path by lazy {
        path {
            when (this@Vessel) {
                DROP -> {
                    moveTo(0f, -125f)
                    cubicTo(35f, -65f, 100f, -10f, 100f, 35f)
                    arcTo(-100f, -65f, 100f, 135f, 0f, 180f, false)
                    cubicTo(-100f, -10f, -35f, -65f, 0f, -125f)
                }

                CUP -> {
                    moveTo(-88f, -52f)
                    lineTo(72f, -52f)
                    lineTo(64f, 52f)
                    quadTo(58f, 72f, 36f, 72f)
                    lineTo(-52f, 72f)
                    quadTo(-74f, 72f, -80f, 52f)
                }

                GLASS -> {
                    moveTo(-62f, -104f)
                    cubicTo(-76f, -10f, -50f, 30f, 0f, 32f)
                    cubicTo(50f, 30f, 76f, -10f, 62f, -104f)
                }

                FLAME -> {
                    moveTo(6f, -122f)
                    cubicTo(18f, -70f, 84f, -46f, 84f, 26f)
                    cubicTo(84f, 84f, 44f, 112f, 0f, 112f)
                    cubicTo(-46f, 112f, -84f, 82f, -84f, 28f)
                    cubicTo(-84f, -10f, -60f, -34f, -46f, -52f)
                    cubicTo(-38f, -34f, -28f, -28f, -18f, -28f)
                    cubicTo(-26f, -66f, -14f, -100f, 6f, -122f)
                }
            }
            close()
        }
    }
}

/** Something with a level in it. The level splashes when [share] changes, and then lies still. */
internal class VesselScene(private val vessel: Vessel, private val share: Float, key: String = "") :
    PictureScene("vessel/${vessel.name}$key", vessel.up, vessel.down, vessel.side) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val level = field.value(key, share.coerceIn(0f, 1.05f))
        val stir = abs(level - share) * 14
        when (vessel) {
            Vessel.CUP -> {
                ink(DotTone.WHITE, 0.85f).stroke(path { addArc(48f, -28f, 108f, 32f, -75f, 160f) }, 11f)
                ink(DotTone.WHITE, 0.6f)
                for (k in -1..1) stroke(steam(k, t), 8f)
            }

            Vessel.GLASS -> {
                ink(DotTone.WHITE, 0.85f).box(-5f, 30f, 10f, 74f)
                box(-46f, 100f, 92f, 11f, 5f)
            }

            else -> Unit
        }
        ink(DotTone.WHITE, 0.2f).fill(vessel.outline)
        held {
            clip(vessel.outline)
            ink(DotTone.WHITE).fill(liquid(mix(vessel.empty, vessel.full, level), t, stir.coerceAtMost(2.4f) + 0.25f))
        }
        ink(DotTone.WHITE, 0.85f).stroke(vessel.outline, 7f)
        return vessel == Vessel.CUP && t < STEAM_SECONDS
    }

    private fun liquid(top: Float, t: Float, stir: Float): Path = path {
        moveTo(-200f, 400f)
        for (x in -200..200 step 10) {
            lineTo(x.toFloat(), top + sin(x * 0.035f + t * 3) * 5 * stir + sin(x * 0.06f - t * 4) * 3 * stir)
        }
        lineTo(200f, 400f)
        close()
    }

    private fun steam(k: Int, t: Float): Path = path {
        for (i in 0..14) {
            val x = -10 + k * 34 + sin(i * 0.5f + t * 2 + k) * 7
            val y = -76f - i * 4
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }

    private companion object {
        /** The steam curls while the page is new, and then stands: nothing moves for ever on a page that is read. */
        const val STEAM_SECONDS = 3f
    }
}

/** A cigarette burnt down by the day's [count], out of [most]. */
internal class CigaretteScene(private val count: Int, private val most: Int) :
    PictureScene("cigarette", 172f, 30f, 136f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val left = field.value("cigarette", 1 - (count / most.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f))
        val long = 230f
        val x = -long / 2
        ink(DotTone.SALMON).box(x, 0f, 58f, 26f, 4f)
        ink(DotTone.WHITE).box(x + 64, 0f, (long - 64) * left, 26f)
        if (count == 0) return false
        val end = x + 64 + (long - 64) * left
        ink(DotTone.RED).box(end, 0f, 9f, 26f)
        val smoke = path {
            for (i in 0..34) {
                val at = end + 4 + sin(i * 0.27f - t * 1.6f) * (4 + i * 0.7f)
                val y = -12 - i * 4.6f
                if (i == 0) moveTo(at, y) else lineTo(at, y)
            }
        }
        ink(DotTone.WHITE, 0.5f).stroke(smoke, 9f)
        return t < SMOKE_SECONDS
    }

    private companion object {
        const val SMOKE_SECONDS = 4f
    }
}

/** An eye that blinks when it is opened. */
internal class EyeScene : PictureScene("eye", 72f, 72f, 136f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val lid = if (field.calm || t !in 0.6f..1.1f) 1f else abs(cos((t - 0.6f) / 0.5f * PI.toFloat()))
        val h = 78 * lid.coerceAtLeast(0.04f)
        val eye = path {
            moveTo(-132f, 0f)
            quadTo(0f, -h * 1.75f, 132f, 0f)
            quadTo(0f, h * 1.75f, -132f, 0f)
            close()
        }
        ink(DotTone.WHITE).fill(eye)
        held {
            clip(eye)
            erase { disc(0f, 0f, 48f) }
            ink(DotTone.SKY).ring(0f, 0f, 39f, 9f)
            ink(DotTone.SUN).disc(0f, 0f, 19f)
        }
        return t < 1.2f
    }
}

/** A padlock, shut or [open]. */
internal class LockScene(private val open: Boolean) : PictureScene("lock", 146f, 74f, 80f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val o = field.value("lock", if (open) 1f else 0f)
        ink(DotTone.WHITE).box(-68f, -34f, 136f, 104f, 20f)
        val shackle = path {
            moveTo(-42f, -34f - 30 * o)
            lineTo(-42f, -62f - 30 * o)
            arcTo(-42f, -104f - 30 * o, 42f, -20f - 30 * o, 180f, 180f, false)
            lineTo(42f, -34f - 50 * o)
        }
        stroke(shackle, 20f)
        erase {
            disc(0f, 8f, 15f)
            box(-6f, 8f, 12f, 34f)
        }
        return false
    }
}

/** A written page with [lines] of what is in it. */
internal class PaperScene(private val lines: Int) : PictureScene("paper", 104f, 116f, 96f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val w = 150f
        val h = 204f
        val x = -w / 2
        val y = -h / 2
        ink(DotTone.WHITE, 0.32f).box(x + 18, y + 10, w, h, 12f)
        ink(DotTone.WHITE).box(x, y, w, h, 12f)
        erase {
            box(x + 18, y + 20, 70f, 11f, 3f)
            val shown = field.value("paper", lines.coerceIn(1, WIDTHS.size).toFloat())
            for (i in WIDTHS.indices) {
                val k = (shown - i).coerceIn(0f, 1f)
                if (k == 0f) continue
                val at = y + 50 + i * (h - 66) / 7
                if (i % 3 == 1) {
                    BARS.forEachIndexed { q, tall -> box(x + 20 + q * 19, at + 12 - tall * k, 10f, tall * k) }
                } else {
                    box(x + 18, at, (w - 40) * WIDTHS[i] * k, 8f)
                }
            }
        }
        return false
    }

    private companion object {
        val WIDTHS = floatArrayOf(0.9f, 1f, 0.6f, 0.8f, 0.9f, 0.7f, 0.5f)
        val BARS = floatArrayOf(7f, 12f, 5f, 14f, 9f, 12f)
    }
}

/** Records on their way from one place to another. */
internal class FlowScene(private val done: Boolean, private val running: Boolean) :
    PictureScene("flow", 70f, 70f, 158f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val k = field.value("flow", if (done) 1f else 0f)
        ink(DotTone.WHITE, 0.6f).frame(-155f, -52f, 92f, 104f, 18f, 7f)
        ink(DotTone.WHITE, 0.35f + 0.6f * k).frame(63f, -52f, 92f, 104f, 18f, 7f)
        for (i in 0 until 9) {
            val q = (i / 9f + t * 0.4f) % 1
            val arch = sin(q * PI.toFloat())
            ink(if (i % 3 == 0) DotTone.SUN else DotTone.WHITE)
                .disc(mix(-109f, 109f, q), -arch * 58 + (i % 3 - 1) * 22 * arch, 7f)
        }
        held {
            move(109f, 4f)
            ink(DotTone.SUN, 0.35f + 0.65f * k).fill(heartPath(2.2f))
        }
        return running || t < 2.5f
    }
}

/** The colours of the theme round a ring, the chosen one larger. */
internal class WheelScene(private val tones: List<DotTone>, private val chosen: Int) :
    PictureScene("wheel", 138f, 138f, 138f, 1.1f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        tones.forEachIndexed { i, tone ->
            val a = i / tones.size.toFloat() * TURN
            val r = field.value("wheel/$i", if (i == chosen) 31f else 21f, DotSpringKind.QUICK)
            ink(tone).disc(104 * sin(a), -104 * cos(a), r)
        }
        ink(DotTone.WHITE).disc(0f, 0f, 48f)
        return false
    }
}

/** A word or a figure as large as the room lets it be, in [typeface] when one is given. */
internal class LettersScene(
    private val text: String,
    private val tone: DotTone = DotTone.WHITE,
    private val largest: Float = 150f,
    private val typeface: Typeface? = null,
) : DotScene("letters/$text") {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = Rect()

    override fun place(field: DotField, t: Float): Boolean {
        val ink = field.picture.begin(field)
        field.pins.clear()
        paint.typeface = Typeface.create(typeface ?: Typeface.DEFAULT, 600, false)
        paint.textSize = 100f
        val wide = paint.measureText(text).coerceAtLeast(1f)
        // A comma or a tail under the line keeps clear of the sheet too.
        paint.getTextBounds(text, 0, text.length, bounds)
        val under = 0.36f + bounds.bottom.coerceAtLeast(0) / 100f
        val room = field.floor - field.roof
        val size = min(
            min(largest, 100 * (field.width - 56) / wide),
            min(
                (room - 18) / 0.82f,
                (room * 0.46f - 4) / under,
            ),
        )
        // Any smaller and a letter is a few dots nobody can read.
        if (size > 44) {
            paint.textSize = size
            ink.ink(tone).text(text, field.width / 2, field.middle(0.54f) + size * 0.36f, paint)
        }
        field.placePicture("letters")
        return false
    }
}

/**
 * A greeting, and the way to it from the one before, [from]. A breath of wind goes over the field from side to
 * side: it takes the dots of the old word up and off with it and lays the new one down behind it, and lights
 * the dots it is passing.
 */
internal class GreetingScene(from: String?, word: String) : DotScene("greeting") {
    private val last = from?.let { LettersScene(it) }
    private val next = LettersScene(word)
    private val was = DotSet()
    private val will = DotSet()
    private var laid = Float.NaN
    private var begun = Float.NaN

    override fun place(field: DotField, t: Float): Boolean {
        val room = field.width + field.roof * 3 + field.floor * 7
        if (laid != room) {
            laid = room
            last?.place(field, 0f)
            was.copyFrom(field.now)
            next.place(field, 0f)
            will.copyFrom(field.now)
        }
        if (begun.isNaN()) begun = t
        val time = t - begun
        if (last == null || field.calm || time >= WIND_SECONDS) {
            field.now.copyFrom(will)
            return false
        }
        for (i in 0 until DOTS) blow(field, i, time)
        field.goOn()
        return false
    }

    private fun blow(field: DotField, i: Int, time: Float) {
        val x = will.x[i]
        val y = will.y[i]
        // The front leans, and no two dots beside each other go at quite the same moment.
        val lag = (x / field.width * 0.7f + y / field.floor * 0.15f + (i * 37 % 100) / 100f * 0.15f) * WIND_CROSSES
        val at = ((time - lag) / WIND_PASSES).coerceIn(0f, 1f)
        val leaving = at < 0.5f
        val set = if (leaving) was else will
        // How far the dot is from its place in the word it belongs to now: 0 in it, 1 gone with the wind.
        val off = if (leaving) (at * 2) * (at * 2) else (2 - at * 2) * (2 - at * 2)
        val drawn = set.r[i] > 1.2f
        val way = (if (leaving) 1f else -1f) * off * if (drawn) 46f else 8f
        val lit = drawn && at > 0f && at < 1f && off > 0.12f
        field.now.put(
            i,
            x + way,
            y - abs(way) * 0.55f + sin(x / 24 + time * 9) * 5 * off,
            set.r[i] * (1 - off * 0.8f),
            set.a[i] * (1 - off),
            if (lit) DotTone.SUN.ordinal else set.tone[i],
        )
    }

    private companion object {
        /** How long the wind takes to cross the field, how long it holds one dot, and the two together. */
        const val WIND_CROSSES = 0.75f
        const val WIND_PASSES = 0.75f
        const val WIND_SECONDS = WIND_CROSSES + WIND_PASSES
    }
}

/** A line icon, filled up to the free room. */
internal class IconScene(private val icon: ImageVector, private val tone: DotTone = DotTone.WHITE) :
    PictureScene("icon/${icon.name}", 104f, 104f, 104f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        scale(ICON_SCALE)
        move(-icon.viewportWidth / 2, -icon.viewportHeight / 2)
        ink(tone).fill(OUTLINES.getOrPut(icon.name) { icon.outline() })
        return false
    }

    private companion object {
        const val ICON_SCALE = 8.4f
        val OUTLINES = HashMap<String, Path>()
    }
}

/** Two things and what passes between them: the phone and a device. */
internal class PairScene(private val left: ImageVector, private val right: ImageVector, private val state: PairState) :
    PictureScene("pair/${right.name}", 58f, 58f, 150f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        for ((icon, x) in listOf(left to -96f, right to 96f)) {
            held {
                move(x, 0f)
                scale(4.4f)
                move(-icon.viewportWidth / 2, -icon.viewportHeight / 2)
                ink(if (icon === right) state.tone else DotTone.WHITE).fill(icon.outline())
            }
        }
        for (i in 0 until 5) {
            val q = if (state == PairState.WAITING) (i / 5f + t * 0.5f) % 1 else (i + 0.5f) / 5
            ink(state.tone, if (state == PairState.APART) 0.4f else 1f).disc(mix(-34f, 34f, q), 0f, 5f)
        }
        return state == PairState.WAITING
    }
}

internal enum class PairState(val tone: DotTone) {
    APART(DotTone.WHITE),
    WAITING(DotTone.SUN),
    TOGETHER(DotTone.SUN),
    FAILED(DotTone.SALMON),
}

/** Two circles and what they share. */
internal class TwoScene : PictureScene("two", 84f, 84f, 124f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val d = field.value("two", 40f)
        ink(DotTone.WHITE, 0.55f).disc(-d, 0f, 82f)
        disc(d, 0f, 82f)
        held {
            clip(path { addCircle(-d, 0f, 82f, Path.Direction.CW) })
            ink(DotTone.SUN).disc(d, 0f, 82f)
        }
        return false
    }
}

/** A printed label under a line that reads down it, then the four corners that say it has been read. */
internal class LabelScene : PictureScene("label", 126f, 126f, 114f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val w = 172f
        val h = 216f
        val q = if (field.calm) 1f else (t / 2.1f).coerceIn(0f, 1f)
        ink(DotTone.WHITE, 0.9f).box(-w / 2, -h / 2, w, h, 10f)
        erase {
            box(-w / 2 + 14, -h / 2 + 14, w - 28, 16f, 2f)
            ROWS.forEachIndexed { i, wide ->
                val y = -h / 2 + 46 + i * (h - 60) / ROWS.size
                box(-w / 2 + 14, y, wide, 9f)
                box(w / 2 - 44, y, 30f, 9f)
            }
        }
        ink(DotTone.SUN)
        if (q < 1) {
            box(-w / 2 - 18, -h / 2 + h * abs(sin(q * PI.toFloat() * 1.5f)) - 5, w + 36, 10f, 5f)
        } else {
            for (sx in intArrayOf(-1, 1)) {
                for (sy in intArrayOf(-1, 1)) {
                    val x = sx * (w / 2 + 14)
                    val y = sy * (h / 2 + 10)
                    line(x, y, x - sx * 26, y, 8f)
                    line(x, y, x, y - sy * 26, 8f)
                }
            }
        }
        return q < 1
    }

    private companion object {
        val ROWS = floatArrayOf(70f, 52f, 84f, 44f, 62f, 56f)
    }
}

/** A bell, swinging for a while when it [rings]. */
internal class BellScene(private val rings: Boolean) : PictureScene("bell", 140f, 78f, 80f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val on = rings && t < RING_SECONDS
        move(0f, -80f)
        if (on && sin(t * 2.2f) > -0.2f) turn(sin(t * 17) * 9)
        val bell = path {
            moveTo(-74f, 112f)
            cubicTo(-46f, 84f, -56f, 40f, -50f, 14f)
            cubicTo(-44f, -24f, -20f, -34f, 0f, -34f)
            cubicTo(20f, -34f, 44f, -24f, 50f, 14f)
            cubicTo(56f, 40f, 46f, 84f, 74f, 112f)
            close()
        }
        ink(DotTone.WHITE).fill(bell)
        disc(0f, -42f, 11f)
        ink(DotTone.SUN).disc(0f, 134f, 19f)
        return on
    }

    private companion object {
        const val RING_SECONDS = 9f
    }
}

/** A medal on its ribbon: earned it is gold, not yet it is an outline. */
internal class MedalScene(key: String, private val earned: Boolean, private val share: Float = 1f) :
    PictureScene("medal/$key", 92f, 154f, 92f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val tone = if (earned) DotTone.SUN else DotTone.WHITE
        ink(DotTone.WHITE, if (earned) 0.9f else 0.35f)
        for (s in intArrayOf(-1, 1)) {
            fill(
                path {
                    moveTo(s * 12f, 60f)
                    lineTo(s * 66f, 48f)
                    lineTo(s * 74f, 150f)
                    lineTo(s * 48f, 128f)
                    lineTo(s * 24f, 150f)
                    close()
                },
            )
        }
        erase { disc(0f, 0f, 92f) }
        ink(tone, if (earned) 1f else 0.25f).disc(0f, 0f, 86f)
        if (!earned) ink(DotTone.SUN).ring(0f, 0f, 78f, 14f, field.value("medal", share))
        erase {
            ring(0f, 0f, 70f, 7f)
            fill(
                path {
                    repeat(10) { k ->
                        val a = (k / 10f - 0.25f) * TURN
                        val r = if (k % 2 == 0) 50f else 23f
                        if (k == 0) moveTo(r * cos(a), r * sin(a)) else lineTo(r * cos(a), r * sin(a))
                    }
                    close()
                },
            )
        }
        return false
    }
}

/** The phone lying on a chest, and the heart it listens to, moving at [beats] a minute. */
internal class ChestScene : PictureScene("chest", 112f, 112f, 150f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val chest = path {
            moveTo(-150f, 112f)
            cubicTo(-120f, 30f, -70f, 52f, 0f, 52f)
            cubicTo(70f, 52f, 120f, 30f, 150f, 112f)
            close()
        }
        ink(DotTone.WHITE, 0.3f).fill(chest)
        erase { box(-61f, -109f, 122f, 184f, 24f) }
        ink(DotTone.WHITE).box(-54f, -102f, 108f, 170f, 18f)
        erase { box(-46f, -90f, 92f, 146f, 8f) }
        move(0f, -20f)
        ink(DotTone.SUN).fill(heartPath(2.3f * (1 + 0.05f * thump(t))))
        return t < 4f
    }
}

/**
 * The heart being listened to, inside the ring of the time that has passed: [done] from 0 to 1. The
 * line under it is what is [heard], 64 points from -1 to 1, and a drawn pulse where nobody says.
 */
internal class ListenScene(private val done: () -> Float, private val heard: (() -> FloatArray)? = null) :
    PictureScene("listen", 100f, 130f, 130f, 1f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        move(0f, 0f)
        ink(DotTone.WHITE).fill(heartPath(4.6f * (1 + 0.12f * thump(t * 1.1f))))
        return true
    }

    override fun pin(field: DotField, t: Float) {
        val top = field.roof + 6
        val foot = field.floor - 14
        val y = (top + foot) / 2
        val r = min(field.width * 0.4f, (foot - top) / 2 - 4)
        field.pins.hoop(
            field.width / 2,
            y,
            r,
            done(),
            rows = 2,
            gap = 7.4f,
            rays = 100,
            tone = DotTone.SUN,
            dim = 0.35f,
        )
        val trace = heard?.invoke()
        for (i in 0 until 64) {
            val u = (i + 0.5f) / 64
            val q = (((u * 2.4f - t * 1.15f) % 1) + 1) % 1
            field.pins.add(
                field.width / 2 + (u - 0.5f) * r * 1.5f,
                y + r * 0.56f - (trace?.get(i) ?: pulseWave(q)) * r * 0.2f,
                2.1f,
                smooth(0f, 0.12f, u) * smooth(1f, 0.88f, u),
                DotTone.SUN,
            )
        }
    }
}

/** One beat of a drawn pulse at [q] of the way along it. */
private fun pulseWave(q: Float): Float = when {
    q < 0.07f -> -q / 0.07f * 0.25f
    q < 0.13f -> mix(-0.25f, 1f, (q - 0.07f) / 0.06f)
    q < 0.2f -> mix(1f, -0.35f, (q - 0.13f) / 0.07f)
    q < 0.26f -> mix(-0.35f, 0f, (q - 0.2f) / 0.06f)
    else -> 0f
}

/** The person's own photograph in dots, whole and never cut by the sheet. */
internal class PhotoScene(key: String, private val photo: Bitmap) : DotScene("photo/$key") {
    override fun place(field: DotField, t: Float): Boolean {
        val ink = field.picture.begin(field)
        field.pins.clear()
        val top = field.roof + 6
        val tall = field.floor - 12 - top
        if (tall > 60) {
            val k = min(tall / photo.height, (field.width - 40) / photo.width)
            val w = photo.width * k
            val h = photo.height * k
            ink.photo(photo, (field.width - w) / 2, top + (tall - h) / 2, w, h, 14f)
        }
        field.placePicture(key)
        return false
    }
}

/** A row of [count] cards, the [chosen] one lit: the buttons of a widget as they stand on it. */
internal class CardsScene(private val count: Int, private val chosen: Int) : PictureScene("cards", 96f, 96f, 160f) {
    override fun DotInk.paint(field: DotField, t: Float): Boolean {
        val card = min(320f / count.coerceAtLeast(1), 150f)
        for (i in 0 until count) {
            val on = i == chosen
            ink(if (on) DotTone.SUN else DotTone.WHITE, if (on) 1f else 0.7f)
                .box((i - count / 2f) * card + 5, -card / 2 + 5, card - 10, card - 10, 14f)
        }
        return false
    }
}

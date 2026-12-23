package com.pwnall.health

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.InputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One exercise as dots: where each of its [dots] is in each of the [steps] of the movement, on a
 * grid of [columns] by [rows]. The dots are in the order of their places in the first step, so that
 * they take the field's own dots from near by.
 */
internal class Pose(
    val name: String,
    private val columns: Int,
    private val rows: Int,
    val steps: Int,
    val dots: Int,
    private val across: ByteArray,
    private val down: ByteArray,
    private val levels: ByteArray,
) {
    /** In grid steps from the left; every other row stands half a step in. */
    fun x(step: Int, dot: Int): Float {
        val at = step * dots + dot
        return (across[at].toInt() and 0xFF) + if (down[at].toInt() and 1 == 1) 1f else 0.5f
    }

    /** The row a dot is in. */
    fun row(step: Int, dot: Int): Int = down[step * dots + dot].toInt() and 0xFF

    /** How light the dot is: nothing at 0, the light of the body up to [LIT], and past [MARKED] a mark over it. */
    fun level(step: Int, dot: Int): Int = levels[step * dots + dot].toInt()

    /** The step that fits this drawing into [width] by [height], in whole pixels and even: halves are whole too. */
    fun pitch(width: Float, height: Float): Int =
        (min(width / columns, height / (rows * ROW)) / 2).toInt().coerceAtLeast(1) * 2

    fun wide(pitch: Float) = columns * pitch

    fun high(rowPitch: Float) = rows * rowPitch

    companion object {
        const val ROW = 0.866f
        const val LIT = 16
        const val MARKED = 28
    }
}

/** The drawn exercises by the names their codes have in lower case. Read once, and kept. */
internal object Poses {
    @Volatile
    var read: Map<String, Pose>? = null
        private set

    fun of(context: Context): Map<String, Pose> = read ?: synchronized(this) {
        read ?: context.resources.openRawResource(R.raw.poses).use(::unpack).also { read = it }
    }

    /**
     * A header of [name, columns, rows, steps, dots] lists, then for every step of every exercise its
     * dots' columns, rows and levels. A step holds how far each dot is from its place in the step before.
     */
    internal fun unpack(packed: InputStream): Map<String, Pose> {
        val b = InflaterInputStream(packed, Inflater(true)).readBytes()
        var at = 2 + (b[0].toInt() and 0xFF or (b[1].toInt() and 0xFF shl 8))
        val head = JSONArray(String(b, 2, at - 2, Charsets.UTF_8))
        return (0 until head.length()).associate { k ->
            val of = head.getJSONArray(k)
            val steps = of.getInt(3)
            val n = of.getInt(4)
            val x = ByteArray(steps * n)
            val y = ByteArray(steps * n)
            val level = ByteArray(steps * n)
            for (step in 0 until steps) {
                at = places(b, at, x, step, n)
                at = places(b, at, y, step, n)
                b.copyInto(level, step * n, at, at + n)
                at += n
            }
            val order = (0 until n).sortedWith(compareBy({ (y[it].toInt() and 0xFF) / 6 }, { x[it].toInt() and 0xFF }))
            fun sorted(of: ByteArray) = ByteArray(of.size) { of[it / n * n + order[it % n]] }
            of.getString(0).let {
                it to Pose(it, of.getInt(1), of.getInt(2), steps, n, sorted(x), sorted(y), sorted(level))
            }
        }
    }

    private fun places(b: ByteArray, from: Int, to: ByteArray, step: Int, n: Int): Int {
        for (i in 0 until n) {
            val before = when {
                step > 0 -> to[(step - 1) * n + i] - 128
                i > 0 -> to[i - 1].toInt()
                else -> 0
            }
            to[step * n + i] = (before + b[from + i]).toByte()
        }
        return from + n
    }
}

/** The drawings of the exercises, or null while they are being read. */
@Composable
internal fun rememberPoses(): Map<String, Pose>? {
    val context = LocalContext.current.applicationContext
    val poses: State<Map<String, Pose>?> = produceState(Poses.read, context) {
        if (value == null) value = withContext(Dispatchers.Default) { Poses.of(context) }
    }
    return poses.value
}

/** The drawing of the exercise [code], if there is one and it has been read. */
@Composable
internal fun rememberPose(code: String?): Pose? = rememberPoses()?.get(code?.lowercase())

/**
 * An exercise on the field. [step] only ever grows by one a time to go on with the movement; the
 * dots go to it from where they are and then stand still. At [density] every dot is set in the middle
 * of a pixel, the same way as its neighbours, so that a standing figure has no blurred rows in it.
 */
internal class PoseScene(private val pose: Pose, private val step: Int, private val density: Float) :
    DotScene("pose/${pose.name}") {
    override fun place(field: DotField, t: Float): Boolean {
        for (i in 0 until DOTS) field.now.put(i, field.fineX(i), field.fineY(i), 0f, 0f)
        val top = field.roof + MARGIN_TOP
        val foot = field.floor - MARGIN_FOOT
        if (foot - top < SMALLEST) return false
        val pitch = pose.pitch((field.width - 2 * MARGIN) * density, (foot - top) * density).toFloat()
        val rowPitch = (pitch * Pose.ROW).roundToInt().toFloat()
        val left = ((field.width * density - pose.wide(pitch)) / 2).roundToInt()
        val head = (((top + foot) * density - pose.high(rowPitch)) / 2).roundToInt()
        val half = (rowPitch / 2).toInt()
        val at = field.value(key, step.toFloat(), DotSpringKind.SLOW).coerceAtLeast(0f)
        val from = floor(at).toInt()
        val k = at - from
        val a = from % pose.steps
        val b = (from + 1) % pose.steps
        val taken = byPlace(field)
        for (n in 0 until pose.dots) {
            val was = pose.level(a, n)
            val next = pose.level(b, n)
            // A dot the other step has no place for is not dimmed on its way out: it gets smaller.
            val shown = if (k < 0.5f) was.or0(next) else next.or0(was)
            if (shown == 0) continue
            val size = mix(if (was == 0) 0f else 1f, if (next == 0) 0f else 1f, k) * radius(shown)
            field.now.put(
                taken[(n * DOTS.toLong() / pose.dots).toInt()],
                (left + mix(pose.x(a, n), pose.x(b, n), k) * pitch) / density,
                (head + half + mix(pose.row(a, n).toFloat(), pose.row(b, n).toFloat(), k) * rowPitch) / density,
                size * pitch / density,
                if (shown in Pose.LIT + 1 until Pose.MARKED) SHADE else 1f,
                (if (shown >= Pose.MARKED) DotTone.SUN else DotTone.WHITE).ordinal,
            )
        }
        return false
    }

    private fun Int.or0(other: Int) = if (this == 0) other else this

    private companion object {
        const val MARGIN = 10f
        const val MARGIN_TOP = 4f
        const val MARGIN_FOOT = 10f
        const val SMALLEST = 40f

        /** The parts in the shade, and the bench or the machine behind the body. */
        const val SHADE = 0.6f

        private var places = IntArray(0)
        private var placesFor = 0f

        /** The field's dots in the order a pose has its own in: by bands from the top, each from the left. */
        fun byPlace(field: DotField): IntArray {
            if (placesFor != field.width) {
                placesFor = field.width
                places = (0 until DOTS)
                    .sortedWith(compareBy({ (field.fineY(it) / BAND).toInt() }, { field.fineX(it) }))
                    .toIntArray()
            }
            return places
        }

        const val BAND = 22
    }
}

/** How large a dot of [level] is, of the way to the next one. */
private fun radius(level: Int): Float = when {
    level >= Pose.MARKED -> 0.5f
    level > Pose.LIT -> 0.24f + 0.02f * (level - 20)
    else -> 0.2f + 0.02f * level
}

/**
 * The step of [pose] to draw now, going on by itself while [on]: a still, a move, a still. It stops
 * after [rounds] movements, and with animations off it does not go at all.
 */
@Composable
internal fun rememberPoseStep(pose: Pose?, on: Boolean = true, rounds: Int = Int.MAX_VALUE): Int {
    var step by remember(pose) { mutableIntStateOf(0) }
    LaunchedEffect(pose, on, rounds) {
        val still = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        if (pose == null || !on || still) return@LaunchedEffect
        while (step < rounds.toLong() * pose.steps) {
            delay(POSE_STEP_MS)
            step++
        }
    }
    return step
}

/** The scene of the exercise [code] going through its movement, or null where there is no drawing of it. */
@Composable
internal fun poseScene(code: String?, on: Boolean = true, rounds: Int = Int.MAX_VALUE): DotScene? {
    val pose = rememberPose(code)
    val step = rememberPoseStep(pose, on, rounds)
    val density = LocalDensity.current.density
    return remember(pose, step, density) { pose?.let { PoseScene(it, step, density) } }
}

private const val POSE_STEP_MS = 1_750L

/**
 * A small still of an exercise on a tile: its first step in the section's accent. With [onOpen] it
 * is a button that shows how the exercise is done, and says so with a mark in its corner.
 */
@Composable
internal fun PoseTile(
    spec: ActivitySpec,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    onOpen: (() -> Unit)? = null,
) {
    val pose = rememberPose(spec.code)
    val accent = MaterialTheme.colorScheme.primary
    val label = stringResource(R.string.workout_how_to)
    val opens = onOpen?.let { Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = it) } ?: Modifier
    Box(modifier.size(size).then(opens)) {
        Box(
            Modifier.fillMaxSize()
                .clip(RoundedCornerShape(PwnCorners.large))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (pose != null) {
                Box(Modifier.fillMaxSize().padding(4.dp).drawWithCache { still(pose, 0, accent) })
            } else {
                Image(themePainterResource(spec.art()), null, Modifier.fillMaxSize().padding(6.dp))
            }
        }
        if (onOpen != null) {
            Box(
                Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(20.dp)
                    .background(accent, CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** One step of [pose] in [color], drawn once into a picture: a list of them scrolls as a list of pictures. */
private fun CacheDrawScope.still(pose: Pose, step: Int, color: Color): DrawResult {
    val picture = ImageBitmap(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
    val pitch = min(size.width / pose.wide(1f), size.height / pose.high(Pose.ROW))
    val left = (size.width - pose.wide(pitch)) / 2
    val head = (size.height - pose.high(pitch * Pose.ROW)) / 2
    CanvasDrawScope().draw(this, layoutDirection, Canvas(picture), size) {
        for ((level, dots) in (0 until pose.dots).groupBy { pose.level(step, it) }) {
            if (level == 0) continue
            drawPoints(
                dots.map {
                    Offset(left + pose.x(step, it) * pitch, head + (pose.row(step, it) + 0.5f) * Pose.ROW * pitch)
                },
                PointMode.Points,
                if (level in Pose.LIT + 1 until Pose.MARKED) color.copy(alpha = 0.6f) else color,
                strokeWidth = radius(level) * 2 * pitch,
                cap = StrokeCap.Round,
            )
        }
    }
    return onDrawBehind { drawImage(picture) }
}

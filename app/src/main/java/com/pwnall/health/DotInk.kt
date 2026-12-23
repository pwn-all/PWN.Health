package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What a picture scene draws with: one colour at a time, in the field's dp. */
internal class DotInk(private val canvas: Canvas) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rubber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()

    /** While this is on, what is drawn is taken away instead. */
    private var erasing = false

    fun reset(across: Float) {
        canvas.restoreToCount(1)
        canvas.setMatrix(Matrix().apply { setScale(across, 1f) })
        canvas.save()
        erasing = false
        ink(DotTone.WHITE)
    }

    fun ink(tone: DotTone, alpha: Float = 1f): DotInk {
        for (paint in arrayOf(fill, line)) {
            paint.color = tone.argb
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        }
        return this
    }

    inline fun erase(block: DotInk.() -> Unit) {
        rub(true)
        block()
        rub(false)
    }

    fun rub(on: Boolean) {
        erasing = on
    }

    inline fun held(block: DotInk.() -> Unit) {
        save()
        block()
        restore()
    }

    fun save() {
        canvas.save()
    }

    fun restore() {
        canvas.restore()
    }

    fun move(x: Float, y: Float) = canvas.translate(x, y)

    fun turn(degrees: Float) = canvas.rotate(degrees)

    fun scale(by: Float) = canvas.scale(by, by)

    fun clip(path: Path) {
        canvas.clipPath(path)
    }

    fun clip(left: Float, top: Float, right: Float, bottom: Float) {
        canvas.clipRect(left, top, right, bottom)
    }

    private fun filled() = if (erasing) rubber.apply { style = Paint.Style.FILL } else fill

    private fun stroked(width: Float): Paint {
        val paint = if (erasing) rubber.apply { style = Paint.Style.STROKE } else line
        paint.strokeWidth = width
        return paint
    }

    fun disc(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, max(0f, r), filled())

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float = 0f) {
        rect.set(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, r, r, filled())
    }

    fun frame(x: Float, y: Float, w: Float, h: Float, r: Float, width: Float) {
        rect.set(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, r, r, stroked(width))
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) =
        canvas.drawLine(x1, y1, x2, y2, stroked(width))

    /** A ring from the top, clockwise: [share] of it. */
    fun ring(x: Float, y: Float, r: Float, width: Float, share: Float = 1f) {
        if (share <= 0f) return
        rect.set(x - r, y - r, x + r, y + r)
        canvas.drawArc(rect, -90f, 360 * min(share, 1f), false, stroked(width))
    }

    fun sector(x: Float, y: Float, r: Float, from: Float, share: Float) {
        rect.set(x - r, y - r, x + r, y + r)
        canvas.drawArc(rect, from * 360 - 90, share * 360, true, filled())
    }

    fun fill(path: Path) = canvas.drawPath(path, filled())

    fun stroke(path: Path, width: Float) = canvas.drawPath(path, stroked(width))

    /** [text] with its middle at [x], its capitals standing on [base], in [paint] set to its size. */
    fun text(text: String, x: Float, base: Float, paint: Paint) {
        paint.color = fill.color
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, x, base, paint)
    }

    /** [picture] covering the box, cut to its corners. */
    fun photo(picture: Bitmap, x: Float, y: Float, w: Float, h: Float, r: Float = 0f) {
        val k = max(w / picture.width, h / picture.height)
        held {
            clip(Path().apply { addRoundRect(RectF(x, y, x + w, y + h), r, r, Path.Direction.CW) })
            rect.set(
                x + (w - picture.width * k) / 2,
                y + (h - picture.height * k) / 2,
                x + (w + picture.width * k) / 2,
                y + (h + picture.height * k) / 2,
            )
            canvas.drawBitmap(picture, null, rect, PHOTO)
        }
    }

    private companion object {
        val PHOTO = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}

/** A path of this shape, written the way the drawings of the field are. */
internal inline fun path(draw: Path.() -> Unit): Path = Path().apply(draw)

/** The heart every heart in the field is: 32 wide and 29 tall at a [scale] of one, its middle at 0. */
internal fun heartPath(scale: Float): Path = path {
    for (i in 0..60) {
        val a = i / 60f * TURN
        val s = sin(a)
        val x = 16 * s * s * s * scale
        val y = -(13 * cos(a) - 5 * cos(2 * a) - 2 * cos(3 * a) - cos(4 * a)) * scale
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** A line icon as one path in its own 24 by 24 units. */
internal fun ImageVector.outline(): Path = Path().also { collect(root, it) }

private fun collect(node: VectorNode, into: Path) {
    when (node) {
        is VectorPath -> into.addPath(node.pathData.toPath().asAndroidPath())
        is VectorGroup -> node.forEach { collect(it, into) }
    }
}

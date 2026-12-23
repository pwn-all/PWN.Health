package com.pwnall.health

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate

/**
 * The face of a mood from 1 to 5, and of anything between two of them: the one the Mood page builds
 * of dots ([FaceScene]), drawn whole for a place too small for dots — a day of the week, an answer
 * in the chat. Its eyes narrow and then smile, its mouth bends and opens, all along one line.
 */
@Composable
internal fun MorphingMoodFace(score: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val mood = ((score - 3f) / 2f).coerceIn(-1f, 1f)
        val unit = size.minDimension / (FACE_RADIUS * 2)
        translate(size.width / 2f, size.height / 2f) {
            scale(unit, unit, pivot = Offset.Zero) {
                drawCircle(PwnSun, FACE_RADIUS, Offset.Zero)
                val smile = ((mood - 0.25f) / 0.5f).coerceIn(0f, 1f)
                for (side in intArrayOf(-1, 1)) {
                    translate(side * 44f, -28f) {
                        if (smile < 0.5f) {
                            val tall = 17f * (1 - smile)
                            drawOval(PwnOnSun, Offset(-11f, -tall), Size(22f, tall * 2))
                        } else {
                            val lid = Path().apply {
                                moveTo(-20f, 8f)
                                quadraticTo(0f, -26 * smile, 20f, 8f)
                            }
                            drawPath(lid, PwnOnSun, style = Stroke(11f, cap = StrokeCap.Round))
                        }
                    }
                }
                val top = 36f - 8 * mood.coerceAtMost(0f)
                val bend = if (mood > 0) 4 * mood else 20 * mood
                val open = 11 + 39 * mood.coerceAtLeast(0f)
                val mouth = Path().apply {
                    moveTo(-56f, top)
                    quadraticTo(0f, top + bend * 2, 56f, top)
                    lineTo(54f, top + 11)
                    quadraticTo(0f, top + bend * 2 + open * 2 - 11, -54f, top + 11)
                    close()
                }
                drawPath(mouth, PwnOnSun)
            }
        }
    }
}

private const val FACE_RADIUS = 130f

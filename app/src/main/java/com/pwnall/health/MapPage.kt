package com.pwnall.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// What a page with a map for its ground lays round it: the recorder, the saved routes and a walk's own page.

/**
 * A map page's name and its actions, white on the map's own [ground]. The map runs on under them and
 * fades into its paper there, so no dot shows between the letters. [onHeight] gets how tall the bar
 * turned out, in pixels, the status bar in [modifier]'s padding aside: what the map's buttons and the
 * route keep clear of.
 */
@Composable
internal fun MapBar(
    title: String,
    sub: String?,
    ground: Color,
    onBack: () -> Unit,
    onHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .drawBehind {
                val fade = Brush.verticalGradient(
                    listOf(ground, ground.copy(alpha = 0f)),
                    startY = size.height - BAR_FADE.toPx(),
                    endY = size.height,
                )
                drawRect(fade)
            }
            .then(modifier)
            .padding(bottom = BAR_FADE),
    ) {
        OnGround { HeroBar(title, sub, onBack, Modifier, content) }
    }
}

/** A walk's figures side by side, each over its own name; one stop each for a screen reader. */
@Composable
internal fun MapFigures(figures: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        figures.forEach { (value, name) ->
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                Text(
                    value,
                    style = MaterialTheme.typography.headlineSmall,
                    // Smaller before cut: three figures share the width at any font scale.
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 12.sp,
                        maxFontSize = MaterialTheme.typography.headlineSmall.fontSize,
                        stepSize = 1.sp,
                    ),
                    maxLines = 1,
                )
                Text(
                    name,
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 10.sp,
                        maxFontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        stepSize = 1.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/** The strip under the bar's words the map comes back in. */
private val BAR_FADE = 20.dp

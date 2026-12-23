package com.pwnall.health

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection

/**
 * A figure whose digits roll rather than cut: each character that changes slides out the way the
 * value went and the new one slides in behind it, so turning a wheel up reads as counting up.
 *
 * Only a bare number rolls digit by digit, and always laid left to right — a number reads that way
 * in every script this app ships, and a Row in a right-to-left layout would put 24,2 down as ٢,٤٢. A
 * figure with a word in it ("25 yrs", "٢٥ سنة") rolls as one piece instead: cut into letters, Arabic
 * would lose the joins its letters are written with. Characters are keyed from the end, so "9"
 * becoming "10" rolls the units and grows a tens digit in front of them.
 */
@Composable
internal fun RollingFigure(text: String, value: Double, style: TextStyle, modifier: Modifier = Modifier) {
    val previous = remember { doubleArrayOf(value) }
    val rising = value >= previous[0]
    previous[0] = value
    val sign = if (rising) 1 else -1
    val roll: AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        (slideInVertically(PwnMotion.fastSpatial()) { sign * it / 2 } + fadeIn(PwnMotion.effects()))
            .togetherWith(slideOutVertically(PwnMotion.fastSpatial()) { -sign * it / 2 } + fadeOut(PwnMotion.effects()))
    }
    if (text.any(Char::isLetter)) {
        AnimatedContent(text, modifier, transitionSpec = { roll() }, label = "figure") { shown ->
            Text(shown, style = style)
        }
        return
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier.semantics { contentDescription = text }) {
            text.forEachIndexed { index, char ->
                androidx.compose.runtime.key(text.length - index) {
                    AnimatedContent(
                        targetState = char,
                        modifier = Modifier.clearAndSetSemantics {},
                        transitionSpec = { roll() },
                        label = "digit",
                    ) { shown -> Text(shown.toString(), style = style) }
                }
            }
        }
    }
}

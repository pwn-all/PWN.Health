package com.pwnall.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * How many questions the progress line counts: every page between the greeting and the finish.
 * The greeting is not a step and the finish is not a question, so neither has a segment.
 */
internal const val ONBOARDING_STEPS = 8

/**
 * What every page of the questions shows of the whole: which [step] it is, how much of the line is
 * filled ([reached], which runs on from the last page's step and is read as the line is drawn), the
 * answers so far, and the way back.
 */
@Immutable
internal class OnboardingStep(
    val step: Int,
    val reached: () -> Float,
    val facts: List<String>,
    val onBack: () -> Unit,
)

internal val LocalOnboardingStep =
    compositionLocalOf { OnboardingStep(step = 1, reached = { 1f }, facts = emptyList(), onBack = {}) }

/**
 * One question's page: the question over the drawing its answer makes, how far along it is, a line
 * saying what the answer is for, the control that gives it, and the one button that moves on, kept
 * within reach at the foot.
 */
@Composable
internal fun OnboardingPage(
    title: String,
    scene: DotScene?,
    action: @Composable () -> Unit,
    lead: String? = null,
    share: Float = 0.38f,
    /** The rows take the room between the drawing and the button and never scroll: see [standsStill]. */
    still: Boolean = false,
    over: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val at = LocalOnboardingStep.current
    val locale = LocalLocale.current.platformLocale
    Column(Modifier.fillMaxSize()) {
        PwnHero(
            title,
            onBack = at.onBack,
            scene = scene,
            share = share,
            below = {
                SegmentedProgress(at.step, ONBOARDING_STEPS, at.reached)
                if (at.facts.isNotEmpty()) OnboardingFacts(at.facts)
            },
            over = over,
            actions = {
                // The count in figures as well as in segments: eight short segments are easy to miscount,
                // and "3/8" is what the eye actually reads off a progress line.
                Text(
                    String.format(locale, "%d/%d", at.step, ONBOARDING_STEPS),
                    Modifier.padding(end = 16.dp).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
            },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (still) Modifier else Modifier.panelVerticalScroll(rememberScrollState()))
                .padding(horizontal = 20.dp).padding(bottom = 12.dp),
        ) {
            lead?.let {
                Text(
                    it,
                    Modifier.padding(bottom = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = PwnMuted,
                )
            }
            content()
        }
        action()
    }
}

/**
 * Whether a page of wheels or of a rod can do without scrolling, so that a finger turns them and nothing else:
 * everywhere but in a short window or at the largest letters, where the words would leave them no room.
 */
@Composable
internal fun standsStill(): Boolean = heroFits() && LocalDensity.current.fontScale <= 1.3f

/**
 * One segment per question, filled up to and including the one on screen.
 *
 * Next is seen to push the line one segment on and Back to take it one back. A Row lays the segments
 * out, so in a right-to-left language they fill from the right without a word of code about it.
 */
@Composable
private fun SegmentedProgress(step: Int, total: Int, reached: () -> Float) {
    val spoken = stringResource(R.string.m3_profile_onboarding_step, step, total)
    Row(
        Modifier.fillMaxWidth().height(6.dp).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(step.toFloat(), 0f..total.toFloat(), total - 1)
            stateDescription = spoken
        },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(total) { index ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).drawBehind {
                    drawRect(Color.White.copy(alpha = 0.3f))
                    val long = size.width * (reached() - index).coerceIn(0f, 1f)
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - long else 0f
                    drawRect(Color.White, Offset(left, 0f), Size(long, size.height))
                },
            )
        }
    }
}

/**
 * What the person has answered so far, one small tag per answer, under the progress line.
 *
 * The answers are the only thing on these pages that is about this person, so they are what the
 * flow shows of itself: a tag arrives the moment its question is behind, and Back takes it away
 * again. Nothing here is computed or guessed — it is the person's own figures, read back.
 */
@Composable
private fun OnboardingFacts(facts: List<String>) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        facts.forEach {
            Text(
                it,
                Modifier.onField().background(Color.White.copy(alpha = 0.18f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

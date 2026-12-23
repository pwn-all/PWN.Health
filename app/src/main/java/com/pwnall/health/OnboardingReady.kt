package com.pwnall.health

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The finish: a whole heart, and under it what the answers came to, counted up from nothing once. With
 * animations switched off in the system settings nothing counts.
 */
@Composable
internal fun OnboardingReadyScreen(summary: ReadySummary, onBack: () -> Unit, onStart: () -> Unit) {
    val context = LocalContext.current
    val still = remember { animationsOff(context) }
    val count = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        count.animateTo(1f, tween(COUNT_MS, delayMillis = COUNT_DELAY_MS, easing = EMPHASIZED_DECELERATE))
    }
    var leaving by remember { mutableStateOf(false) }
    // Once Start is pressed the answers are being saved: the arrow is gone, and the system's
    // Back is not taken either. Left to the questionnaire it would go a page back while the
    // save went on and finished onboarding regardless.
    BackHandler(enabled = leaving) { }
    Column(Modifier.fillMaxSize()) {
        PwnHero(
            stringResource(R.string.onboarding_ready_title),
            onBack = onBack.takeIf { !leaving },
            scene = HeartScene(1f),
            share = 0.46f,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        ) {
            ReadyFigures(summary) { count.value }
            Text(
                stringResource(R.string.onboarding_ready_local),
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = PwnMuted,
            )
        }
        FootButton(stringResource(R.string.common_start), enabled = !leaving) {
            leaving = true
            onStart()
        }
    }
}

/**
 * The three figures, one row each with a hairline between: a name on one side and the figure on the
 * other, so the eye runs down a short table rather than across three tiles. [count] runs 0 to 1 once
 * and the figures count up with it; it is asked for here, so a frame of the count composes these
 * three rows and not the page around them.
 */
@Composable
private fun ReadyFigures(summary: ReadySummary, count: () -> Float) {
    val locale = LocalLocale.current.platformLocale
    val counted = count()
    val steps = String.format(locale, "%,d", (summary.stepGoal * counted).roundToInt())
    val kcal = stringResource(
        R.string.onboarding_ready_kcal_day,
        String.format(locale, "%,d", (summary.restingKcal * counted).roundToInt()),
    )
    val index = String.format(locale, "%.1f", summary.bmi * counted)
    val rows = listOf(
        stringResource(R.string.onboarding_ready_steps) to steps,
        stringResource(R.string.onboarding_ready_resting) to kcal,
        stringResource(R.string.profile_bmi) to "$index · ${stringResource(summary.bmiLabel)}",
    )
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { at, (name, figure) ->
            if (at > 0) HorizontalDivider(color = PwnBorder)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics(mergeDescendants = true) {
                    contentDescription = "$name: $figure"
                },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = PwnMuted)
                Text(
                    figure,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** Material's emphasized curve for things arriving. */
private val EMPHASIZED_DECELERATE = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** The figures' count from nothing, after the page has had a moment to arrive. */
private const val COUNT_MS = 900
private const val COUNT_DELAY_MS = 250

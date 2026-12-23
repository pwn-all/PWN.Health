package com.pwnall.health

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.roundToInt

/** What to do in each step of the exercise's drawing, in their order; null where there is no drawing. */
@Suppress("CyclomaticComplexMethod")
internal fun ActivitySpec.technique(): Int? = when (code) {
    "ABS" -> R.array.technique_abs
    "BACK_EXTENSION" -> R.array.technique_back_extension
    "BAR_LEG_RAISE" -> R.array.technique_bar_leg_raise
    "BARBELL_ROW" -> R.array.technique_barbell_row
    "BASKETBALL" -> R.array.technique_basketball
    "BENCH_PRESS" -> R.array.technique_bench_press
    "BICEPS_CURL" -> R.array.technique_biceps_curl
    "BICYCLE_CRUNCH" -> R.array.technique_bicycle_crunch
    "BURPEES" -> R.array.technique_burpees
    "CABLE_CROSSOVER" -> R.array.technique_cable_crossover
    "CALF_RAISE" -> R.array.technique_calf_raise
    "CHEST_PRESS" -> R.array.technique_chest_press
    "DEADLIFT" -> R.array.technique_deadlift
    "DIPS" -> R.array.technique_dips
    "HIP_ABDUCTION" -> R.array.technique_hip_abduction
    "HIP_ADDUCTION" -> R.array.technique_hip_adduction
    "HIP_THRUST" -> R.array.technique_hip_thrust
    "JUMP_ROPE" -> R.array.technique_jump_rope
    "JUMPING_JACKS" -> R.array.technique_jumping_jacks
    "LAT_PULLDOWN" -> R.array.technique_lat_pulldown
    "LAT_PULLDOWN_CLOSE" -> R.array.technique_lat_pulldown_close
    "LATERAL_RAISE" -> R.array.technique_lateral_raise
    "LEG_CURL" -> R.array.technique_leg_curl
    "LEG_EXTENSION" -> R.array.technique_leg_extension
    "LEG_PRESS" -> R.array.technique_leg_press
    "LUNGES" -> R.array.technique_lunges
    "OVERHEAD_PRESS" -> R.array.technique_overhead_press
    "PEC_DECK" -> R.array.technique_pec_deck
    "PLANK" -> R.array.technique_plank
    "PULLUPS" -> R.array.technique_pullups
    "PUSHUPS" -> R.array.technique_pushups
    "REVERSE_FLY" -> R.array.technique_reverse_fly
    "ROWING_MACHINE" -> R.array.technique_rowing_machine
    "SEATED_ROW" -> R.array.technique_seated_row
    "SHOULDER_PRESS_MACHINE" -> R.array.technique_shoulder_press_machine
    "SQUATS" -> R.array.technique_squats
    "STAIRS" -> R.array.technique_stairs
    "SWIMMING" -> R.array.technique_swimming
    "TRICEPS_BODY" -> R.array.technique_triceps_body
    "TRICEPS_DUMBBELL" -> R.array.technique_triceps_dumbbell
    "TRICEPS_PUSHDOWN" -> R.array.technique_triceps_pushdown
    "YOGA" -> R.array.technique_yoga
    else -> null
}

/** The groups an exercise works, as one line under its name. */
@Composable
internal fun ActivitySpec.musclesLine(): String =
    Muscle.entries.filter { it in muscles }.map { stringResource(it.labelRes()) }.joinToString(" · ")

/**
 * How an exercise is done, over the whole window: the movement in dots, and under it each of its
 * steps in words. The steps go on by themselves, each as long as its bar takes to fill; a tap on a
 * number goes to that step, and the button beside them stops it.
 *
 * [content] is what the page it was opened from has to offer next: to take this exercise, for one.
 */
@Composable
internal fun TechniquePage(
    spec: ActivitySpec,
    sex: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val pose = rememberPose(spec.code)
    val words = spec.technique()?.let { stringArrayResource(it) }.orEmpty()
    var step by rememberSaveable(spec.code) { mutableIntStateOf(0) }
    var playing by rememberSaveable(spec.code) { mutableStateOf(true) }
    var bodies by rememberSaveable(spec.code) { mutableStateOf(false) }
    var filled by remember(spec.code) { mutableFloatStateOf(0f) }
    var chosen by remember(spec.code) { mutableIntStateOf(0) }
    LaunchedEffect(playing, chosen, words.size) {
        if (!playing || words.size < 2) return@LaunchedEffect
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) {
            playing = false
            return@LaunchedEffect
        }
        while (true) {
            val left = ((1f - filled) * TECHNIQUE_STEP_MS).roundToInt()
            animate(filled, 1f, animationSpec = tween(left, easing = LinearEasing)) { now, _ -> filled = now }
            step++
            filled = 0f
        }
    }

    val density = LocalDensity.current.density
    val movement = remember(pose, step, density) { pose?.let { PoseScene(it, step, density) } }
    val body = muscleScene(spec.muscles, sex)
    val at = if (words.isEmpty()) 0 else step % words.size
    Column(modifier.fillMaxSize()) {
        PwnHero(
            title = stringResource(spec.titleRes),
            onBack = onBack,
            sub = spec.musclesLine(),
            scene = if (bodies) body else movement,
            share = TECHNIQUE_SHARE,
            over = if (pose != null || bodies) null else ({ ExerciseArt(spec) }),
            actions = if (spec.muscles.isEmpty()) {
                null
            } else {
                {
                    IconButton(onClick = { bodies = !bodies }) {
                        val shows = if (bodies) R.string.routines_show_drawing else R.string.routines_show_muscles
                        Icon(
                            if (bodies) Icons.Outlined.FitnessCenter else Icons.Outlined.AccessibilityNew,
                            stringResource(shows),
                        )
                    }
                }
            },
        )
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GYM_SIDE, vertical = 8.dp),
        ) {
            if (words.isEmpty()) {
                Text(stringResource(R.string.workout_how_to_soon), style = MaterialTheme.typography.bodyLarge)
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TechniqueSteps(words.size, at, { filled }, Modifier.weight(1f)) { to ->
                        step += to - at
                        filled = 0f
                        chosen++
                    }
                    FilledTonalIconButton(onClick = { playing = !playing }, Modifier.size(48.dp)) {
                        Icon(
                            if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            stringResource(if (playing) R.string.work_pause else R.string.work_resume),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.lab_add_step, at + 1, words.size),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(words[at], style = MaterialTheme.typography.bodyLarge)
            }
        }
        content?.let {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = GYM_SIDE, vertical = 12.dp),
            ) { it() }
        }
    }
}

/** The app's own drawing of an exercise that has no dots, in the middle of the field. */
@Composable
internal fun ExerciseArt(spec: ActivitySpec) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Image(themePainterResource(spec.heroArt()), null, Modifier.heightIn(max = 220.dp).fillMaxSize())
    }
}

/** The steps by number, the one shown in yellow, and beside each how much of its time has gone. */
@Composable
private fun TechniqueSteps(
    count: Int,
    at: Int,
    filled: () -> Float,
    modifier: Modifier = Modifier,
    onStep: (Int) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val name = stringResource(R.string.lab_add_step, i + 1, count)
            Row(
                Modifier.weight(1f)
                    .clip(CircleShape)
                    .selectable(selected = i == at, role = Role.Tab) { onStep(i) }
                    .semantics { contentDescription = name }
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(30.dp).background(if (i == at) PwnSun else track, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${i + 1}",
                        Modifier.clearAndSetSemantics {},
                        color = if (i == at) PwnOnSun else PwnInk,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    Modifier.weight(1f).height(4.dp).clip(CircleShape).drawBehind {
                        drawRect(track)
                        val share = when {
                            i < at -> 1f
                            i == at -> filled()
                            else -> 0f
                        }
                        val long = size.width * share
                        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - long else 0f
                        drawRoundRect(accent, Offset(left, 0f), Size(long, size.height), CornerRadius(size.height / 2))
                    },
                )
            }
        }
    }
}

/** The room on both sides of what stands on a workout page's sheet. */
internal val GYM_SIDE = 20.dp

private const val TECHNIQUE_STEP_MS = 3_600
private const val TECHNIQUE_SHARE = 0.6f

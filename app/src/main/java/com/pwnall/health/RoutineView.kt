package com.pwnall.health

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One template's own page: on the field its photo, or the body with the muscles it works lit; then
 * what it takes — the minutes and the energy — and its days, and the plan, a row an exercise, whose
 * picture opens how the exercise is done; and fixed at the foot, Start, Log and Plan.
 *
 * There is no "Watch video": the app has no videos and no network.
 */
@Composable
internal fun RoutineViewPage(
    routine: Routine,
    rows: List<RoutineExercise>,
    imperial: Boolean,
    sex: String,
    restingKcalPerHour: Double,
    bodyKg: Double,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    onLog: () -> Unit,
    onPlan: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val blocks = remember(rows) { routineBlocks(rows) }
    val totals = remember(blocks, restingKcalPerHour, bodyKg) { routineTotals(blocks, restingKcalPerHour, bodyKg) }
    val muscles = remember(rows) { routineMuscles(rows, Muscle.entries.size) }
    // The exercise whose technique is open over the page, by its code.
    var technique by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val shown = ACTIVITY_CATALOG.firstOrNull { it.code == technique }
    if (shown != null) {
        TechniquePage(shown, sex, onBack = { technique = null })
        return
    }
    val photo = rememberRoutinePhoto(routinePhotoFile(context, routine.photo))
    val body = muscleScene(muscles.toSet(), sex)
    val scene = remember(photo, body) { photo?.let { PhotoScene("routine/${routine.id}", it) } ?: body }
    val names = muscles.take(TOP_MUSCLE_NAMES).map { stringResource(it.labelRes()) }.joinToString(" · ")
    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            routine.name,
            onBack,
            sub = routine.description.ifEmpty { names },
            scene = scene,
            share = SCENE_SHARE,
        ) {
            IconButton(onClick = onShare) {
                Icon(Icons.Outlined.Share, stringResource(R.string.achievement_share))
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Outlined.Edit, stringResource(R.string.common_edit))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.routines_delete))
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(scroll).padding(horizontal = GYM_SIDE),
        ) {
            Spacer(Modifier.height(4.dp))
            StatRow(
                listOfNotNull(
                    pluralStringResource(R.plurals.count_minutes, totals.minutes, totals.minutes) to
                        stringResource(R.string.routines_total_time),
                    "${totals.kcal} ${stringResource(R.string.unit_kcal)}" to stringResource(R.string.routines_burn),
                    routineDaysText(routine.days, locale).takeIf { routine.days != 0 }
                        ?.let { it to stringResource(R.string.routines_days_title) },
                ),
            )
            // Said in words where the title's own line is taken by the template's.
            if (routine.description.isNotEmpty() && names.isNotEmpty()) {
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AccessibilityNew, null, Modifier.size(18.dp), tint = PwnMuted)
                    Spacer(Modifier.width(8.dp))
                    Text(names, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
                }
            }
            Spacer(Modifier.height(18.dp))
            RoutineSection(
                stringResource(R.string.routines_plan_title),
                trailing = pluralStringResource(R.plurals.routines_exercises, rows.size, rows.size),
            )
            blocks.forEachIndexed { index, block ->
                PlanStep(block, imperial, last = index == blocks.lastIndex) { technique = it.code }
            }
            Spacer(Modifier.height(12.dp))
        }
        RoutineActions(rows.isNotEmpty(), onPlay, onLog, onPlan)
    }
}

/** The template's own photo at its size, or null while it is read and where there is none. */
@Composable
private fun rememberRoutinePhoto(file: File?): Bitmap? {
    val photo by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            // Held to PROGRESS_SIDE here as well as where it is picked: a backup puts its pictures back
            // as the file carries them, and a file edited by hand can carry one of any size.
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(checkNotNull(file))) { decoder, info, _ ->
                    val (width, height) = shrunkSize(info.size.width, info.size.height)
                    decoder.setTargetSize(width, height)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
        }
    }
    return photo
}

/** A part of a workout page: its name, a heading to a screen reader too, and how much is in it. */
@Composable
internal fun RoutineSection(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        trailing?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PwnMuted) }
    }
}

/** One step of the plan: an exercise, or a superset's exercises together under its name. */
@Composable
private fun PlanStep(block: RoutineBlock, imperial: Boolean, last: Boolean, onTechnique: (ActivitySpec) -> Unit) {
    if (block.superset) {
        Spacer(Modifier.height(10.dp))
        HelpTitle(stringResource(R.string.workout_superset), Modifier, MaterialTheme.typography.titleSmall) {
            Text(stringResource(R.string.workout_superset_explain))
        }
    }
    block.exercises.forEachIndexed { index, exercise ->
        // The rest is after the step, so a superset's stands with its last exercise alone.
        val rest = block.restSeconds.takeIf { it > 0 && !last && index == block.exercises.lastIndex }
        PlanExercise(exercise, imperial, rest, onTechnique)
    }
}

/** One exercise of the plan: its picture, which opens how it is done, its name and its figures. */
@Composable
private fun PlanExercise(
    exercise: RoutineExercise,
    imperial: Boolean,
    restSeconds: Int?,
    onTechnique: (ActivitySpec) -> Unit,
) {
    val resources = LocalResources.current
    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == exercise.activityCode }
    val rest = restSeconds?.let { "${stringResource(R.string.workout_rest)} ${durationText(resources, it)}" }
    ExerciseRow(
        spec = spec,
        title = routineExerciseName(resources, exercise),
        sub = listOfNotNull(planDetail(resources, exercise, spec, imperial), rest).joinToString(" · "),
        onTechnique = onTechnique,
    )
}

/**
 * An exercise as a row of a list: its picture in the accent, which opens how it is done, its name and
 * a line about it. [onClick] is what the rest of the row does, if anything.
 */
@Composable
internal fun ExerciseRow(
    spec: ActivitySpec?,
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    onTechnique: ((ActivitySpec) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    Row(
        modifier.fillMaxWidth()
            .drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 72.dp)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (spec != null) PoseTile(spec, onOpen = onTechnique?.let { { it(spec) } })
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
        }
        content?.invoke(this)
    }
}

/**
 * The line under an exercise's name: what the plan asks for, and for one that is only timed the first
 * muscles the catalogue names as well.
 */
private fun planDetail(
    resources: Resources,
    exercise: RoutineExercise,
    spec: ActivitySpec?,
    imperial: Boolean,
): String {
    val summary = routineExerciseSummary(resources, exercise, imperial)
    val sets = routineSets(exercise)
    if (sets.any { it.reps > 0 } || " · " in summary) return summary
    val muscles = spec?.muscles.orEmpty().take(PLAN_MUSCLES).map { resources.getString(it.labelRes()) }
    return (listOf(summary) + muscles).joinToString(" · ")
}

/**
 * Fixed at the foot, as a session's own buttons are: Start, filled, for doing the session now, and
 * under it Log, for one already done, and Plan, for a day ahead with a reminder on its morning.
 */
@Composable
private fun RoutineActions(enabled: Boolean, onPlay: () -> Unit, onLog: () -> Unit, onPlan: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = GYM_SIDE, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Button(
            onClick = onPlay,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = PwnDimensions.mediumButtonHeight),
        ) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(PwnDimensions.mediumButtonIcon))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.common_start), style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.fillMaxWidth()) {
            StageControl(Icons.Outlined.Check, stringResource(R.string.routines_start), enabled, onLog)
            StageControl(Icons.Outlined.CalendarMonth, stringResource(R.string.routines_plan), enabled, onPlan)
        }
    }
}

/** What stands apart on a workout page's sheet — a question, a tile of live figures — on the section's tint. */
@Composable
internal fun RoutineCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier,
        shape = RoundedCornerShape(PwnCorners.extraLarge),
        color = PwnSurfaceElevated,
        content = content,
    )
}

/** How many of its muscles a template names in one line; the drawing lights them all. */
private const val TOP_MUSCLE_NAMES = 4

/** How many muscles the line under a timed exercise names. */
private const val PLAN_MUSCLES = 2

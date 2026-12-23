package com.pwnall.health

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * One exercise of a finished session as its end page lists it: the sets as they went — figures,
 * seconds, and the rest after each — and the rest after its step, before the next exercise. No sets:
 * an exercise of the plan never begun.
 */
internal data class DoneExercise(val code: String, val sets: List<RoutineSet>, val restAfter: Int)

/** A finished session in three figures: the weight lifted, the seconds of the sets, the seconds rested. */
internal data class SessionTotals(val liftedKg: Double, val workSeconds: Int, val restSeconds: Int)

/** The session's [outcomes] as the end page lists them. */
internal fun sessionSummary(outcomes: List<RoutineOutcome>): List<DoneExercise> = outcomes.map { outcome ->
    DoneExercise(outcome.exercise.activityCode, outcome.done.map { it.asDone(outcome.exercise) }, outcome.restAfter)
}

/**
 * How many of [finished]'s exercises the journal took as done — [logSession]'s own answer, for a page
 * that never heard it. A page rebuilt by a turn of the phone while its session was being written comes
 * back with the summary and no count; that write lands without the page ([logSession]), so the page
 * counts for itself rather than run the session on and write it a second time. An exercise never
 * begun is a row that says so, and one the catalogue has lost is no row at all ([sessionRows]).
 */
internal fun loggedCount(finished: List<DoneExercise>): Int =
    finished.count { done -> done.sets.isNotEmpty() && ACTIVITY_CATALOG.any { it.code == done.code } }

internal fun sessionTotals(exercises: List<DoneExercise>): SessionTotals = SessionTotals(
    liftedKg = exercises.sumOf { exercise -> exercise.sets.sumOf { it.reps * (it.loadKg ?: 0.0) } },
    workSeconds = exercises.sumOf { exercise -> exercise.sets.sumOf { it.seconds } },
    restSeconds = exercises.sumOf { exercise -> exercise.restAfter + exercise.sets.sumOf { it.restSeconds } },
)

/** The energy [exercises] took [profile], by the figures the journal writes each with ([sessionRows]). */
internal fun sessionKcal(exercises: List<DoneExercise>, profile: UserProfile): Double = exercises.sumOf { exercise ->
    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == exercise.code } ?: return@sumOf 0.0
    val loads = exercise.sets.mapNotNull { it.loadKg?.takeIf { kg -> kg > 0.0 } }
    val met = loadedMet(spec.code, spec.met, profile.weightKg, loads.average().takeIf { loads.isNotEmpty() })
    val seconds = exercise.restAfter + exercise.sets.sumOf { it.seconds + it.restSeconds }
    if (exercise.sets.isEmpty()) 0.0 else netActivityCalories(met, profile.restingKcalPerHour(), seconds / 60.0)
}

/** A set of reps as the records measure it; the end page keeps no moment for it. */
private fun RoutineSet.strength() = StrengthSet(loadKg ?: 0.0, reps, 0L)

/**
 * The records the session broke against [before] — each exercise's as the journal held them before the
 * session was written, null while unknown — one line a record however often the exercise was come back
 * to. An exercise on two steps of a template, or returned to in Freestyle, is in [exercises] once a
 * run, and each run is a journal row of its own ([logSession]). So each is measured by itself — the
 * weight lifted is one row's, never the runs' sum — and of two runs past the same record the larger
 * figure is the one listed.
 */
internal fun sessionRecords(exercises: List<DoneExercise>, before: Map<String, ExerciseRecords>?): List<BrokenRecord> =
    exercises.groupBy { it.code }.flatMap { (code, runs) ->
        val records = before?.get(code)
        runs.flatMap { run -> brokenRecords(code, records, run.sets.filter { it.reps > 0 }.map { it.strength() }) }
            .groupBy { it.kind }
            .map { (_, same) -> same.maxBy { it.value } }
            .sortedBy { it.kind }
    }

/**
 * Which sets of each of [exercises] wear the record badge, by their place in the exercise's own list,
 * which a timed set also sits in. An exercise's sets of reps are measured together across its runs, in
 * the order they were done, as the journal's records are: the badge goes to the one set that holds the
 * record, in the run it was done in, and a run is never marked by another run's count.
 */
internal fun recordBadges(exercises: List<DoneExercise>, before: Map<String, ExerciseRecords>?): List<Set<Int>> {
    val badges = exercises.map { mutableSetOf<Int>() }
    exercises.withIndex().groupBy { it.value.code }.forEach { (code, runs) ->
        // Every set of reps of the exercise, as the run it was done in and its place there.
        val places = runs.flatMap { (run, exercise) ->
            exercise.sets.withIndex().filter { it.value.reps > 0 }.map { run to it }
        }
        recordSetIndices(before?.get(code), places.map { it.second.value.strength() }).forEach { index ->
            val (run, set) = places[index]
            badges[run].add(set.index)
        }
    }
    return badges
}

/**
 * The end page's list kept through a turn of the phone or a change of theme, as text — the page is
 * rebuilt then, and without it would say only how many were logged.
 */
internal val DoneExercisesSaver = Saver<List<DoneExercise>, String>(
    save = { exercises ->
        JSONArray(
            exercises.map { exercise ->
                JSONObject()
                    .put("code", exercise.code)
                    .put("rest", exercise.restAfter)
                    .put(
                        "sets",
                        JSONArray(
                            exercise.sets.map { set ->
                                JSONObject()
                                    .put("reps", set.reps)
                                    .put("seconds", set.seconds)
                                    .put("rest", set.restSeconds)
                                    .put("floors", set.floors)
                                    .also { json -> set.loadKg?.let { json.put("loadKg", it) } }
                            },
                        ),
                    )
            },
        ).toString()
    },
    restore = { text ->
        runCatching {
            val exercises = JSONArray(text)
            List(exercises.length()) { at ->
                val exercise = exercises.getJSONObject(at)
                val sets = exercise.getJSONArray("sets")
                DoneExercise(
                    exercise.getString("code"),
                    List(sets.length()) { index ->
                        val set = sets.getJSONObject(index)
                        RoutineSet(
                            reps = set.getInt("reps"),
                            loadKg = if (set.has("loadKg")) set.getDouble("loadKg") else null,
                            seconds = set.getInt("seconds"),
                            restSeconds = set.getInt("rest"),
                            floors = set.optInt("floors"),
                        )
                    },
                    exercise.getInt("rest"),
                )
            }
        }.getOrDefault(emptyList())
    },
)

/**
 * The end of a session, a template's or Freestyle's: every dot of the field flies up and comes down as
 * a star, with the words and how many exercises went into the journal over it. Under it the session in
 * figures ([sessionTotals]) — what was lifted, or the time trained where nothing was, counting up as the
 * page opens — how the time went between the sets and the rests, the records it broke, and each
 * exercise as it went; Done at the foot.
 *
 * The weight is said only where something was lifted, not as "0 kg" under a plank.
 */
@Composable
internal fun SessionDone(
    modifier: Modifier,
    logged: Int,
    exercises: List<DoneExercise>,
    /** What the exercises cost in kcal ([sessionKcal]). */
    kcalOf: (List<DoneExercise>) -> Double,
    imperial: Boolean,
    sex: String,
    onClose: () -> Unit,
    /**
     * Each exercise's records as the journal held them just before this session was written; null
     * while unknown, which marks nothing. Read before the write, so the session is never measured
     * against itself.
     */
    before: Map<String, ExerciseRecords>? = null,
) {
    val broken = remember(exercises, before) { sessionRecords(exercises, before) }
    val badges = remember(exercises, before) { recordBadges(exercises, before) }
    var technique by rememberSaveable { mutableStateOf("") }
    ACTIVITY_CATALOG.firstOrNull { it.code == technique }?.let { shown ->
        TechniquePage(shown, sex, onBack = { technique = "" }, modifier = modifier)
        return
    }
    Column(modifier.fillMaxSize()) {
        PwnHero(
            title = stringResource(R.string.routines_finished),
            onBack = onClose,
            sub = if (logged >= 0) pluralStringResource(R.plurals.routines_started, logged, logged) else null,
            scene = remember { StarScene("session") },
            share = DONE_SHARE,
        )
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .panelVerticalScroll(rememberScrollState())
                .padding(horizontal = GYM_SIDE),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (exercises.isNotEmpty()) SessionFigures(exercises, kcalOf, imperial)
            NewRecordsCard(broken, imperial)
            exercises.forEachIndexed { at, exercise ->
                ExerciseDone(exercise, imperial, badges[at]) { technique = it.code }
            }
            Spacer(Modifier.height(4.dp))
        }
        Button(
            onClick = onClose,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = GYM_SIDE, vertical = 12.dp)
                .heightIn(min = PwnDimensions.mediumButtonHeight),
        ) { Text(stringResource(R.string.common_done), style = MaterialTheme.typography.titleMedium) }
    }
}

/** The session in figures, under a yellow cup: the largest counts up as the page opens. */
@Composable
private fun SessionFigures(
    exercises: List<DoneExercise>,
    kcalOf: (List<DoneExercise>) -> Double,
    imperial: Boolean,
) {
    val resources = LocalResources.current
    val totals = remember(exercises) { sessionTotals(exercises) }
    val kcal = remember(exercises) { kcalOf(exercises).roundToInt() }
    val lifted = totals.liftedKg > 0
    val unit = stringResource(loadUnitRes(imperial))
    val sets = exercises.sumOf { it.sets.size }
    Box(contentAlignment = Alignment.TopCenter) {
        RoutineCard(Modifier.padding(top = CUP / 2).fillMaxWidth()) {
            Column(
                Modifier.padding(start = 12.dp, end = 12.dp, top = CUP / 2 + 6.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (lifted) {
                    CountedFigure(
                        stringResource(R.string.routines_total_lifted),
                        (totals.liftedKg * loadUnitFactor(imperial)).roundToInt(),
                    ) { "${it.toLong().formatted()} $unit" }
                } else {
                    CountedFigure(stringResource(R.string.routines_total_work), totals.workSeconds) {
                        durationText(resources, it)
                    }
                }
                val done = listOf(
                    "${kcal.toLong().formatted()} ${stringResource(R.string.unit_kcal)}" to
                        stringResource(R.string.track_burned),
                    "$sets" to stringResource(R.string.editor_sets),
                )
                val times = listOfNotNull(
                    durationText(resources, totals.workSeconds)
                        .takeIf { lifted }?.let { it to stringResource(R.string.routines_total_work) },
                    durationText(resources, totals.restSeconds)
                        .takeIf { totals.restSeconds > 0 }?.let { it to stringResource(R.string.workout_rest) },
                )
                // Four in a row would each be too narrow for its words.
                if (times.size > 1) {
                    StatRow(done)
                    StatRow(times)
                } else {
                    StatRow(done + times)
                }
                if (totals.workSeconds > 0 && totals.restSeconds > 0) {
                    PwnMeter(totals.workSeconds / (totals.workSeconds + totals.restSeconds).toFloat())
                }
            }
        }
        Box(Modifier.size(CUP).background(PwnSun, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.EmojiEvents, null, Modifier.size(28.dp), tint = PwnOnSun)
        }
    }
}

/** One exercise as it went: its drawing, name and time — or "Not done" — then its sets and the rests between. */
@Composable
private fun ExerciseDone(
    exercise: DoneExercise,
    imperial: Boolean,
    records: Set<Int>,
    onTechnique: (ActivitySpec) -> Unit,
) {
    val resources = LocalResources.current
    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == exercise.code }
    Column {
        ExerciseRow(
            spec,
            spec?.let { stringResource(it.titleRes) } ?: exercise.code,
            // The time of all its sets; one set's own line already says it.
            when (exercise.sets.size) {
                0 -> stringResource(R.string.routines_not_done)
                1 -> ""
                else -> durationText(resources, exercise.sets.sumOf { it.seconds })
            },
            Modifier.semantics { heading() },
            onTechnique = onTechnique,
        )
        exercise.sets.forEachIndexed { at, set ->
            val rest = set.restSeconds + if (at == exercise.sets.lastIndex) exercise.restAfter else 0
            SetLine(at + 1, set, rest, imperial, exercise.code, record = at in records)
        }
    }
}

/** A set's number in its disc, its figures, and the time it took with the [rest] after it; every other one tinted. */
@Composable
private fun SetLine(number: Int, set: RoutineSet, rest: Int, imperial: Boolean, code: String, record: Boolean) {
    val resources = LocalResources.current
    val name = stringResource(R.string.routines_set_number, number)
    val tint = if (number % 2 == 0) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent
    Row(
        Modifier.fillMaxWidth()
            .background(tint, RoundedCornerShape(PwnCorners.medium))
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "$number",
            Modifier.widthIn(min = 20.dp).semantics { contentDescription = name },
            style = MaterialTheme.typography.bodyMedium,
            color = PwnMuted,
        )
        Text(
            routineSetText(resources, set, imperial, code),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (record) RecordBadge()
        Text(
            listOfNotNull(
                durationText(resources, set.seconds).takeIf { (set.reps > 0 || set.floors > 0) && set.seconds > 0 },
                "${stringResource(R.string.workout_rest)} ${durationText(resources, rest)}".takeIf { rest > 0 },
            ).joinToString(" · "),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * The session's largest figure, its unit a size under its digits, counting up from nothing when the
 * page opens, and what it is a figure of. A screen reader reads it once, as it ends.
 */
@Composable
private fun CountedFigure(label: String, value: Int, words: (Int) -> String) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val figure by animateIntAsState(
        if (shown) value else 0,
        tween(COUNT_UP_MILLIS, easing = FastOutSlowInEasing),
        label = "total",
    )
    val final = words(value)
    Column(
        Modifier.clearAndSetSemantics { contentDescription = "$label, $final" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Steps down rather than wrapping, which would leave a bare figure with its unit on a line below.
        Text(
            smallUnits(words(figure), PwnMuted),
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 46.sp, stepSize = 1.sp),
        )
        Text(label, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
    }
}

/** [text] with its words — "kg", "min", "sec" — a size under its figures and in [color]. */
private fun smallUnits(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = SpanStyle(color = color, fontSize = UNIT_SIZE, fontWeight = FontWeight.SemiBold)
    UNIT_WORDS.findAll(text).forEach { addStyle(style, it.range.first, it.range.last + 1) }
}

/** Letters with their marks, so a Hindi unit is one word rather than its consonants alone. */
private val UNIT_WORDS = Regex("[\\p{L}\\p{M}]+")
private val UNIT_SIZE = 0.55.em
private const val COUNT_UP_MILLIS = 900

private const val DONE_SHARE = 0.4f
private val CUP = 56.dp

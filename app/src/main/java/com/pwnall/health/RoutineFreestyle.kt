package com.pwnall.health

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/**
 * One set of a freestyle session as it went: the exercise, the seconds it ran, the reps and load where
 * it is counted — the steps or jumps where the phone counted those — the floors of a climb, and the
 * rest taken after it before the next set began.
 */
internal data class FreeSet(
    val code: String,
    val seconds: Int,
    val reps: Int = 0,
    val loadKg: Double? = null,
    val rest: Int = 0,
    val floors: Int = 0,
)

/**
 * A freestyle session as it stands: the sets done, the exercise under way, and when the session, the
 * set under way and the last set's end were — wall-clock milliseconds, -1 for not yet — with a set of
 * reps stopped and waiting for its reps: the seconds it ran ([entering], -1 for none) and what has been
 * typed for it. Kept in the phone's preferences at every change ([saveFreestyle]), so leaving the page,
 * or the app, by mistake loses nothing: the session is where it was when Freestyle is opened again.
 */
internal data class FreestyleState(
    val sets: List<FreeSet> = emptyList(),
    val code: String = "",
    val sessionStart: Long = -1L,
    val setStart: Long = -1L,
    val setEnd: Long = -1L,
    val entering: Int = -1,
    val entryReps: String = "",
    val entryLoad: String = "",
    val entryFloors: String = "",
    /** What a kilogram is in the unit [entryLoad] is in ([loadUnitFactor]); 0 until a set has been stopped. */
    val entryFactor: Double = 0.0,
) {
    /** The first set has begun: that, not choosing an exercise, is what begins a session. */
    val started: Boolean get() = sessionStart >= 0

    /** No set running and none waiting for its reps. */
    val idle: Boolean get() = setStart < 0 && entering < 0

    /** The same session with a load waiting in another unit put into the one [factor] stands for. */
    fun inUnit(factor: Double): FreestyleState = if (entryFactor == 0.0 || entryFactor == factor) {
        this
    } else {
        val load = entryLoad.number().takeIf { it > 0.0 }?.let { (it / entryFactor * factor).asTypedInput() }
        copy(entryLoad = load.orEmpty(), entryFactor = factor)
    }

    /** The sets of the exercise under way done so far, in the whole session. */
    val doneOfCode: Int get() = sets.count { it.code == code }
}

private fun secondsBetween(from: Long, to: Long): Int = ((to - from) / 1_000).toInt().coerceAtLeast(0)

/**
 * The rest a set that ended at [from] has had by [to], and no more than [MAX_COUNTED_REST_SECONDS]. A
 * rest is minutes of its row, and a row's energy is its minutes at the exercise's own effort: a session
 * left open overnight and finished in the morning would otherwise write the night as twelve hours of
 * lifting.
 */
private fun restBetween(from: Long, to: Long): Int = secondsBetween(from, to).coerceAtMost(MAX_COUNTED_REST_SECONDS)

/** [code] chosen: only shown, so cards can be looked through without a clock running. */
internal fun FreestyleState.choosing(code: String): FreestyleState = copy(code = code)

/**
 * A set begun at [now]; the first begins the session, and its clock with it. The rest since the last
 * set is that set's own, as a session's plan keeps it, for as long as a rest counts ([restBetween]).
 */
internal fun FreestyleState.beginning(now: Long): FreestyleState = copy(
    sets = if (setEnd >= 0 &&
        sets.isNotEmpty()
    ) {
        sets.dropLast(1) + sets.last().copy(rest = restBetween(setEnd, now))
    } else {
        sets
    },
    sessionStart = if (started) sessionStart else now,
    setStart = now,
    setEnd = -1L,
)

/**
 * The set under way stopped at [now]: a timed one is done; one [counted] in reps waits for its reps,
 * offered this exercise's last set's figures — the usual next set — its load in the profile's unit.
 * One the phone [tracked] waits too, timed or not, offered what the phone counted to be confirmed.
 * A set of reps left running counts for no longer than a rest does ([MAX_COUNTED_REST_SECONDS]): nobody
 * lifts for longer in one set, and a Stop forgotten overnight would be twelve hours of lifting in the
 * journal.
 */
internal fun FreestyleState.stopping(
    now: Long,
    counted: Boolean,
    unitFactor: Double,
    tracked: TrackedCount? = null,
): FreestyleState {
    val ran = secondsBetween(setStart, now).let { if (counted) it.coerceAtMost(MAX_COUNTED_REST_SECONDS) else it }
    val stopped = copy(setStart = -1L, setEnd = now)
    if (!counted && tracked == null) return if (ran > 0) stopped.copy(sets = sets + FreeSet(code, ran)) else stopped
    val last = sets.lastOrNull { it.code == code }
    return stopped.copy(
        entering = ran,
        entryReps = tracked?.count?.toString() ?: last?.reps?.takeIf { it > 0 }?.toString().orEmpty(),
        entryLoad = last?.loadKg?.let { (it * unitFactor).asTypedInput() }.orEmpty(),
        entryFactor = unitFactor,
        entryFloors = tracked?.floors?.takeIf { it > 0 }?.toString().orEmpty(),
    )
}

/**
 * The set waiting for its reps let go of as never done: the rest it was taken for goes on from the end of the set
 * before it, and a session with no other set has not begun.
 */
internal fun FreestyleState.dropped(): FreestyleState {
    val rested = sets.lastOrNull()?.rest ?: 0
    return copy(
        sets = if (sets.isEmpty()) sets else sets.dropLast(1) + sets.last().copy(rest = 0),
        sessionStart = if (sets.isEmpty()) -1L else sessionStart,
        entering = -1,
        entryReps = "",
        entryLoad = "",
        entryFloors = "",
        setEnd = if (sets.isEmpty()) -1L else setEnd - (entering + rested) * 1_000L,
    )
}

/** The set waiting for its reps, done with the reps typed and its load turned back into kilograms. */
internal fun FreestyleState.entered(unitFactor: Double): FreestyleState {
    val kg = entryLoad.number().takeIf { it > 0.0 }?.let { (it / unitFactor).coerceAtMost(MAX_FREE_LOAD_KG) }
    val set = FreeSet(code, entering, entryReps.intNumber(), kg, floors = entryFloors.intNumber())
    return copy(sets = sets + set, entering = -1, entryReps = "", entryLoad = "", entryFloors = "")
}

/**
 * The sets the session leaves when it ends at [now]: a timed set under way counts for what it ran, and
 * reps already typed count; a set of reps nobody has counted does not. The rest after the last set
 * runs until Finish, as every other rest runs until the next set: the session lasts until it is ended.
 * Neither counts for longer than a rest may ([restBetween]): past that the phone was left lying, and
 * the hours it lay are not the workout's.
 *
 * Limitation: a timed set left running is not held to anything — a walk or a dance is a set here, and
 * may well last hours ([stopping] holds a set of reps) — so one forgotten overnight counts in full.
 */
internal fun FreestyleState.finalSets(now: Long, counted: Boolean, unitFactor: Double): List<FreeSet> {
    var state = this
    if (state.setStart >= 0 && !counted) state = state.stopping(now, counted = false, unitFactor)
    if (state.entering >= 0 && state.entryReps.intNumber() in 1..MAX_FREE_REPS) state = state.entered(unitFactor)
    return if (state.setStart < 0 && state.setEnd >= 0 && state.sets.isNotEmpty()) {
        state.sets.dropLast(1) + state.sets.last().copy(rest = restBetween(state.setEnd, now))
    } else {
        state.sets
    }
}

/**
 * When a session ended at [now] was over: the rest after its last set lasts for as long as a rest counts, and a set
 * of reps left running is no part of it. One finished the morning after is the evening's.
 */
internal fun FreestyleState.overAt(now: Long, counted: Boolean): Long = when {
    setStart >= 0 -> if (counted) setStart else now
    setEnd >= 0 -> minOf(now, setEnd + MAX_COUNTED_REST_SECONDS * 1_000L)
    else -> now
}

internal fun FreestyleState.json(): String = JSONObject()
    .put("sets", JSONArray(sets.map { it.json() }))
    .put("code", code)
    .put("sessionStart", sessionStart)
    .put("setStart", setStart)
    .put("setEnd", setEnd)
    .put("entering", entering)
    .put("entryReps", entryReps)
    .put("entryLoad", entryLoad)
    .put("entryFloors", entryFloors)
    .put("entryFactor", entryFactor)
    .toString()

/** The session [text] holds; none for nothing saved or anything unreadable. */
internal fun freestyleState(text: String?): FreestyleState = text?.let {
    runCatching {
        val json = JSONObject(it)
        val sets = json.getJSONArray("sets")
        FreestyleState(
            sets = List(sets.length()) { at -> freeSet(sets.getJSONObject(at)) },
            code = json.getString("code"),
            sessionStart = json.getLong("sessionStart"),
            setStart = json.getLong("setStart"),
            setEnd = json.getLong("setEnd"),
            entering = json.getInt("entering"),
            entryReps = json.getString("entryReps"),
            entryLoad = json.getString("entryLoad"),
            entryFloors = json.optString("entryFloors"),
            entryFactor = json.optDouble("entryFactor", 0.0),
        )
    }.getOrNull()
} ?: FreestyleState()

private fun FreeSet.json(): JSONObject = JSONObject()
    .put("code", code)
    .put("seconds", seconds)
    .put("reps", reps)
    .put("rest", rest)
    .also { json -> loadKg?.let { json.put("loadKg", it) } }
    .also { json -> if (floors > 0) json.put("floors", floors) }

private fun freeSet(json: JSONObject) = FreeSet(
    code = json.getString("code"),
    seconds = json.getInt("seconds"),
    reps = json.optInt("reps"),
    loadKg = if (json.has("loadKg")) json.getDouble("loadKg") else null,
    rest = json.optInt("rest"),
    floors = json.optInt("floors"),
)

/** The session in progress, as last saved; an empty one when there is none. */
internal fun Context.savedFreestyle(): FreestyleState =
    freestyleState(getSharedPreferences(FREESTYLE_PREFS, Context.MODE_PRIVATE).getString(FREESTYLE_KEY, null))

private fun Context.saveFreestyle(state: FreestyleState) =
    getSharedPreferences(FREESTYLE_PREFS, Context.MODE_PRIVATE).edit {
        if (state.started) putString(FREESTYLE_KEY, state.json()) else remove(FREESTYLE_KEY)
    }

/**
 * A freestyle session as the journal takes it ([logSession]): each run of sets of one exercise in the
 * order they were done — an exercise come back to after another is a row of its own, as a session's
 * groups are — and each written as done in full, since there was no plan for it to fall short of.
 */
internal fun freestyleOutcomes(sets: List<FreeSet>): List<RoutineOutcome> {
    val runs = mutableListOf<MutableList<FreeSet>>()
    sets.forEach { set ->
        if (runs.lastOrNull()?.last()?.code == set.code) runs.last() += set else runs += mutableListOf(set)
    }
    return runs.map { run ->
        val figures = run.map {
            RoutineSet(
                reps = it.reps,
                loadKg = it.loadKg,
                seconds = it.seconds,
                restSeconds = it.rest,
                floors = it.floors,
            )
        }
        val exercise = RoutineExercise(
            routineId = 0,
            position = 0,
            activityCode = run.first().code,
            durationMinutes = run.sumOf { it.seconds + it.rest } / 60.0,
            sets = run.size,
            reps = run.first().reps.takeIf { it > 0 },
            loadKg = run.first().loadKg,
            setsJson = routineSetsJson(figures),
        )
        val done = figures.map { SetDone(it, it.seconds, it.restSeconds) }
        RoutineOutcome(exercise, done, done.size, done.sumOf { it.seconds }, figures.sumOf { it.reps })
    }
}

/**
 * Freestyle: a workout with no plan, laid out as a template's session is. It opens on the catalogue's
 * cards; choosing one only shows it, so exercises can be looked through — back returns to the cards —
 * with no clock running and Finish greyed. The first Start begins the session; from then on it is kept
 * ([FreestyleState]) until Finish, so back — on purpose or not — leaves it running, and Freestyle opens
 * on it again.
 *
 * The exercise's page has its movement on the field, which gives way to the clock and the sets' rings once
 * a set runs, how it is done and the muscles it works behind an icon, and every set of the session with the
 * rests between them. Start, then "Set 2" and so on, runs the clock up rather than
 * down, since nothing was planned to run out; Stop ends the set, and a set of reps then asks how many
 * were done and with what weight. The rest runs from there until the next set, or until it has run
 * as long as a rest counts ([MAX_COUNTED_REST_SECONDS]). "+" picks the next exercise, and Finish writes
 * the sets as they went ([freestyleOutcomes]) and says how many exercises were logged — the page
 * standing as it was, its buttons off, while they are written — or, with no set done, simply ends the
 * session.
 *
 * Limitation: the clocks are wall time, read while the page is open — no foreground service, so nothing
 * sounds or counts on screen while the app is hidden, though the time is right when it comes back; and
 * a walk or a dance left running overnight is logged on the day it is finished ([overAt]).
 */
@Composable
internal fun FreestyleSession(
    modifier: Modifier,
    imperial: Boolean,
    sex: String,
    restingKcalPerHour: Double,
    kcalOf: (List<DoneExercise>) -> Double,
    onLog: suspend (outcomes: List<RoutineOutcome>, endedAt: Long) -> Int,
    onWalk: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val factor = loadUnitFactor(imperial)
    // Kept in preferences from the first Start only; what is chosen before it is kept through a turn of the phone here.
    var chosen by rememberSaveable { mutableStateOf("") }
    var state by remember {
        val kept = context.savedFreestyle().inUnit(factor)
        mutableStateOf(if (kept.started || chosen.isEmpty()) kept else kept.choosing(chosen))
    }
    var picking by rememberSaveable { mutableStateOf(!state.started) }
    // How many exercises the end logged; -1 until the session has ended.
    var logged by rememberSaveable { mutableIntStateOf(-1) }
    var finished by rememberSaveable(stateSaver = DoneExercisesSaver) { mutableStateOf(emptyList<DoneExercise>()) }
    // The records the session is measured against, read just before it is written. Kept through a rotation and not
    // through the process's death: the done page then marks no record rather than one it can no longer check.
    var recordsBefore by retain { mutableStateOf<Map<String, ExerciseRecords>?>(null) }
    // Set from the start on a page that comes up with the summary and no count: the page before it began the end.
    // The write lets the kept session go as its last act, so a session gone is one written; one that stays was cut
    // off with its process before it landed, and goes on from where it stood.
    var ending by remember { mutableStateOf(logged < 0 && finished.isNotEmpty()) }
    LaunchedEffect(Unit) {
        if (!ending) return@LaunchedEffect
        val written = withTimeoutOrNull(WRITE_WAIT_MILLIS) {
            while (context.savedFreestyle().started) delay(WRITE_LOOK_MILLIS)
        }
        if (written == null) {
            finished = emptyList()
            ending = false
        } else {
            logged = loggedCount(finished)
        }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun update(next: FreestyleState) {
        state = next
        now = System.currentTimeMillis()
        context.saveFreestyle(next)
    }

    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == state.code }
    val counted = spec != null && spec.input != ActivityInput.DURATION
    val tracker = rememberSetTrackers(state.code, running = state.setStart >= 0) {
        System.currentTimeMillis() - state.setStart
    }.of(0)
    // On while a session is under way only: the cards before its first set and the page it ends on
    // are read in hand, and the screen goes off by itself there as anywhere else. Nor for a rest, or a set of reps
    // never stopped, past what either counts for: a phone forgotten on the bench goes dark.
    val view = LocalView.current
    val waiting = if (state.setStart >= 0) state.setStart.takeIf { counted } else state.setEnd.takeIf { it >= 0 }
    val awake = state.started && logged < 0 &&
        (waiting == null || now - waiting <= MAX_COUNTED_REST_SECONDS * 1_000L)
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    // A set of reps needs one; a walk's or a dance's time stands without a count.
    val entryRange = if (counted) 1..MAX_FREE_REPS else 0..MAX_FREE_COUNT

    fun end() {
        if (ending || logged >= 0) return
        val at = System.currentTimeMillis()
        val endedAt = state.overAt(at, counted)
        val outcomes = freestyleOutcomes(state.finalSets(at, counted, factor))
        if (outcomes.isEmpty()) {
            update(FreestyleState())
            onClose()
            return
        }
        // The page goes on showing the session it ended, its buttons off, until the write is done.
        ending = true
        finished = sessionSummary(outcomes)
        val codes = finished.map { it.code }
        // Undispatched and non-cancellable, as a breathing session's save is: it is neither dropped before it
        // began nor left at the read before it because the page went away. The kept session is let go of only once
        // the journal has it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                recordsBefore = recordsByExercise(StepsDb.get(context).dao(), codes)
                val count = onLog(outcomes, endedAt)
                context.saveFreestyle(FreestyleState())
                logged = count
            }
        }
    }

    BackHandler {
        when {
            logged >= 0 -> onClose()

            ending -> Unit

            picking && state.started -> picking = false

            // Looking through exercises before the first set: back is the way to the cards.
            !picking && spec != null && !state.started -> picking = true

            // The session stays as it is, saved, for Freestyle to open on again.
            else -> onClose()
        }
    }

    val ticking = state.started && logged < 0 && !ending
    LaunchedEffect(ticking) {
        // Woken on the clock's own second boundaries, so the figure turns over as a second does.
        while (ticking) {
            now = System.currentTimeMillis()
            val from = listOf(state.setStart, state.setEnd, state.sessionStart).firstOrNull { it >= 0 } ?: break
            delay(1_000L - (now - from).mod(1_000L))
        }
    }

    if (logged >= 0) {
        SessionDone(modifier, logged, finished, kcalOf, imperial, sex, onClose, recordsBefore)
        return
    }
    if (picking || spec == null) {
        ExercisePickPage(
            selected = spec,
            sex = sex,
            sub = stringResource(R.string.routines_freestyle),
            onBack = { if (state.started) picking = false else onClose() },
            modifier = modifier,
            onOutdoors = onWalk,
        ) {
            chosen = it.code
            update(state.choosing(it.code))
            picking = false
        }
        return
    }

    val setLabel = stringResource(R.string.routines_set_number, state.doneOfCode + 1)
    // The other workouts' list changes the workout between sets, never during one.
    val switchOther = { other: ActivitySpec ->
        chosen = other.code
        update(state.choosing(other.code))
    }.takeIf { state.idle && !ending }
    var technique by rememberSaveable { mutableStateOf(false) }
    if (technique) {
        // Only the page gives way: the clock and the count above go on under it.
        TechniquePage(spec, sex, onBack = { technique = false }, modifier = modifier)
        return
    }
    val running = state.setStart >= 0
    val asked = state.entering >= 0
    val resting = state.idle && state.setEnd >= 0
    val ran = if (running) secondsBetween(state.setStart, now) else state.entering.coerceAtLeast(0)
    // Stops where the rest stops counting: what the clock shows is what is written.
    val rest = if (resting) restBetween(state.setEnd, now) else 0
    val movement = poseScene(spec.code, on = !running && !asked && !resting, rounds = POSE_ROUNDS)
    val drawn = !running && !asked && !resting
    val live = if (running) {
        tracker?.takeIf { !it.blind && !it.interrupted }
            ?.let { trackedText(LocalResources.current, spec.code, it.count, it.floors) }
    } else {
        null
    }
    GymStage(
        title = stringResource(spec.titleRes),
        onBack = {
            when {
                // Not while the session is being written, as the system's back is not: the
                // page stays for the summary the write ends on.
                ending -> Unit

                state.started -> onClose()

                else -> picking = true
            }
        },
        modifier = modifier,
        sub = listOfNotNull(
            stringResource(R.string.routines_freestyle),
            if (state.started) secondsBetween(state.sessionStart, now).elapsedClockText() else null,
        ).joinToString(" · "),
        scene = if (drawn) {
            movement
        } else {
            // Nothing is planned to fill: a ring goes round once a minute, the set's or the rest's.
            setRings(
                sets = FREE_RINGS,
                done = state.doneOfCode % FREE_RINGS,
                part = if (resting) 0f else (ran % 60 + 1) / 60f,
                rest = if (resting) (rest % 60 + 1) / 60f else 0f,
            )
        },
        falls = running && !ending,
        peek = listOfNotNull(setLabel, live).joinToString(" · "),
        over = {
            val caption = if (resting) stringResource(R.string.workout_rest) else setLabel
            when {
                !drawn -> StageFigure((if (resting) rest else ran).elapsedClockText(), caption, spoken = caption)
                movement == null -> ExerciseArt(spec)
            }
        },
        actions = {
            // Not over a question: the answer to it is on the page the drawing would cover.
            if (!asked) {
                IconButton(onClick = { technique = true }) {
                    Icon(Icons.Outlined.Visibility, stringResource(R.string.workout_how_to))
                }
            }
        },
        foot = {
            // The next set by its number once this exercise has one done: "Set 2", not Start again.
            val (icon, label) = when {
                asked -> Icons.Filled.Check to stringResource(R.string.common_done)
                running -> Icons.Filled.Stop to stringResource(R.string.workout_stop)
                state.doneOfCode > 0 -> Icons.Filled.PlayArrow to setLabel
                else -> Icons.Filled.PlayArrow to stringResource(R.string.common_start)
            }
            Button(
                onClick = {
                    val at = System.currentTimeMillis()
                    update(
                        when {
                            state.entering >= 0 -> state.entered(factor)

                            state.setStart >= 0 -> {
                                // A blind tracker's nought is no count: the set is offered its last
                                // figures instead. Asked after the count ends, which is when a signal lost
                                // since the last recount is seen.
                                val tracked = tracker?.let { t -> t.final().takeUnless { t.blind } }
                                state.stopping(at, counted, factor, tracked)
                            }

                            else -> state.beginning(at)
                        },
                    )
                },
                enabled = !ending && (state.entering < 0 || state.entryReps.intNumber() in entryRange),
                modifier = Modifier.fillMaxWidth().heightIn(min = PwnDimensions.mediumButtonHeight),
            ) {
                Icon(icon, null, Modifier.size(PwnDimensions.mediumButtonIcon))
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.fillMaxWidth()) {
                StageControl(
                    Icons.Outlined.Add,
                    stringResource(R.string.routines_add_exercise),
                    enabled = state.idle && !ending,
                ) { picking = true }
                StageControl(
                    Icons.Outlined.Flag,
                    stringResource(R.string.routines_finish),
                    enabled = state.started && state.idle && !ending,
                    onClick = ::end,
                )
            }
        },
    ) {
        when {
            !asked -> Unit

            // A phone that could not count the set asks for its reps as any other is asked.
            tracker != null && !tracker.blind -> CountQuestion(
                spec = spec,
                seconds = state.entering,
                count = state.entryReps,
                floors = state.entryFloors,
                load = state.entryLoad,
                loadUnit = stringResource(loadUnitRes(imperial)),
                onFigures = { count, floors, load ->
                    update(state.copy(entryReps = count, entryFloors = floors, entryLoad = load))
                },
                onRight = { if (state.entryReps.intNumber() in entryRange) update(state.entered(factor)) },
            )

            else -> RepsCard(setLabel, state.entering, spec, imperial, state.entryReps, state.entryLoad) { reps, load ->
                update(state.copy(entryReps = reps, entryLoad = load))
            }
        }
        // Start hit by mistake, or a set given up: neither is a set of one rep.
        if (asked) {
            TextButton(
                onClick = { update(state.dropped()) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enabled = !ending,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        }
        if (spec.code in OTHER_WORKOUT_CODES) OtherWorkoutField(spec, switchOther)
        if (running) tracker?.let { TrackedTile(spec.code, it) }
        if (spec.code in OTHER_WORKOUT_CODES) {
            val seconds = state.sets.filter { it.code == spec.code }.sumOf { it.seconds } + if (running) ran else 0
            BurnedTile(netActivityCalories(spec.met, restingKcalPerHour, seconds / 60.0))
        }
        if (tracker != null) PhonePlacementCard(spec.code)
        if (state.sets.isNotEmpty()) SessionSets(state.sets, imperial)
    }
}

/**
 * Freestyle for a workout already done — one told to the chat: the exercise it names chosen (the cards
 * first when it names none the catalogue knows), how long it took and its sets as it said them, its
 * words as the note — "1.5 km" has no other column to go to — and Log in place of the clock. Log writes
 * it on [day] ([logSession]) and ends on the summary a session ends on. The session Freestyle keeps is
 * not touched: a workout under way stays where it was.
 */
@Composable
internal fun FreestyleLog(
    modifier: Modifier,
    seed: ChatJournalEvent,
    day: LocalDate,
    imperial: Boolean,
    sex: String,
    kcalOf: (List<DoneExercise>) -> Double,
    onLog: suspend (List<RoutineOutcome>, String) -> Int,
    onClose: () -> Unit,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val factor = loadUnitFactor(imperial)
    var code by rememberSaveable {
        val names = PICKABLE_ACTIVITIES.associate { it.code to resources.getString(it.titleRes) }
        mutableStateOf(seed.prefillExercise(names).orEmpty())
    }
    var picking by rememberSaveable { mutableStateOf(code.isEmpty()) }
    var seconds by rememberSaveable {
        mutableIntStateOf(((seed.prefillQuantity("DURATION", "duration") ?: 0.0) * 60).roundToInt())
    }
    var count by rememberSaveable { mutableIntStateOf((seed.prefillCount("SETS") ?: 1).coerceIn(1, MAX_FORM_SETS)) }
    var reps by rememberSaveable { mutableStateOf(seed.prefillCount("REPS")?.toString().orEmpty()) }
    var load by rememberSaveable {
        mutableStateOf(seed.prefillQuantity("LOAD", "mass")?.let { (it / 1000 * factor).asTypedInput() }.orEmpty())
    }
    var note by rememberSaveable { mutableStateOf(seed.prefillNote()) }
    var logged by rememberSaveable { mutableIntStateOf(-1) }
    var finished by rememberSaveable(stateSaver = DoneExercisesSaver) { mutableStateOf(emptyList<DoneExercise>()) }
    // The records the session is measured against, read just before it is written. Kept through a rotation and not
    // through the process's death: the done page then marks no record rather than one it can no longer check.
    var recordsBefore by retain { mutableStateOf<Map<String, ExerciseRecords>?>(null) }
    val recordsContext = LocalContext.current
    // Set from the start on a page that comes up with the summary and no count: the page before it had
    // Log tapped, and a turn of the phone took it away while the workout was being written. That write
    // lands without it ([logSession]), so this page is done as well ([loggedCount]) rather than offer
    // Log again and write the workout twice.
    var ending by remember { mutableStateOf(logged < 0 && finished.isNotEmpty()) }
    LaunchedEffect(Unit) { if (ending) logged = loggedCount(finished) }

    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == code }
    val counted = spec != null && spec.input != ActivityInput.DURATION
    val ready = if (counted) reps.intNumber() in 1..MAX_FREE_REPS else seconds > 0

    fun log() {
        if (ending || !ready) return
        ending = true
        val kg = load.number().takeIf { counted && it > 0.0 }?.let { (it / factor).coerceAtMost(MAX_FREE_LOAD_KG) }
        val outcomes = freestyleOutcomes(loggedSets(code, seconds, if (counted) count else 0, reps.intNumber(), kg))
        finished = sessionSummary(outcomes)
        val codes = finished.map { it.code }
        // Undispatched and non-cancellable, as a breathing session's save is: Log was tapped, so the
        // workout is written whether or not the page outlasts the write.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                recordsBefore = recordsByExercise(StepsDb.get(recordsContext).dao(), codes)
                logged = onLog(outcomes, note.trim())
            }
        }
    }

    // Only what the page undoes itself, and the write under way. Leaving is the caller's back — which
    // [onClose] is too, so a handler that closed would hear its own close and call it again forever.
    BackHandler(enabled = (picking && spec != null) || (ending && logged < 0)) {
        if (picking) picking = false
    }

    if (logged >= 0) {
        SessionDone(modifier, logged, finished, kcalOf, imperial, sex, onClose, recordsBefore)
        return
    }
    if (picking || spec == null) {
        ExercisePickPage(
            selected = spec,
            sex = sex,
            sub = stringResource(R.string.routines_start),
            onBack = { if (spec != null) picking = false else onClose() },
            modifier = modifier,
        ) {
            code = it.code
            picking = false
        }
        return
    }

    val label = if (day == LocalDate.now()) {
        stringResource(R.string.routines_freestyle)
    } else {
        day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(LocalLocale.current.platformLocale))
    }
    val scroll = rememberScrollState()
    var technique by rememberSaveable { mutableStateOf(false) }
    if (technique) {
        TechniquePage(spec, sex, onBack = { technique = false }, modifier = modifier)
        return
    }
    val movement = poseScene(spec.code, rounds = POSE_ROUNDS)
    Column(modifier.fillMaxSize()) {
        PwnHero(
            title = stringResource(R.string.routines_start),
            onBack = onClose,
            sub = label,
            scene = movement,
            share = LOG_SHARE,
            over = if (movement == null) ({ ExerciseArt(spec) }) else null,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(scroll).padding(horizontal = GYM_SIDE),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ExerciseRow(
                spec,
                stringResource(spec.titleRes),
                spec.musclesLine(),
                onTechnique = { technique = true },
            ) {
                IconButton(onClick = { picking = true }, enabled = !ending) {
                    Icon(Icons.Outlined.SwapHoriz, stringResource(R.string.routines_pick_title), tint = PwnMuted)
                }
            }
            if (spec.code in OTHER_WORKOUT_CODES) OtherWorkoutField(spec) { code = it.code }
            Column {
                RoutineSection(stringResource(R.string.editor_time))
                ClockFields(seconds, editable = true) { seconds = it }
            }
            if (counted) {
                SetCount(count, max = MAX_FORM_SETS) { count = it }
                Box(Modifier.fillMaxWidth(), Alignment.Center) {
                    SetFigures(
                        PlannedSet(reps = reps, load = load),
                        spec,
                        loadUnitRes(imperial),
                        locked = false,
                        compact = true,
                    ) {
                        reps = it.reps
                        load = it.load
                    }
                }
            }
            NoteField(note, { note = it })
            Spacer(Modifier.height(4.dp))
        }
        Button(
            onClick = ::log,
            enabled = ready && !ending,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = GYM_SIDE, vertical = 12.dp)
                .heightIn(min = PwnDimensions.mediumButtonHeight),
        ) {
            Icon(Icons.Filled.Check, null, Modifier.size(PwnDimensions.mediumButtonIcon))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.routines_start), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * What a workout logged after the fact is as sets: [count] sets of [reps] at [kg], or, at a [count] of
 * nought, one stretch of [seconds]. A stated time is the sets' own, split evenly; with none, each set
 * takes a template's estimate and the usual rest between them, so the row's minutes are not nought.
 */
internal fun loggedSets(code: String, seconds: Int, count: Int, reps: Int, kg: Double?): List<FreeSet> {
    if (count == 0) return listOf(FreeSet(code, seconds))
    val each = if (seconds > 0) seconds / count else RoutineSet(reps = reps).duration()
    val remainder = if (seconds > 0) seconds % count else 0
    return List(count) { at ->
        FreeSet(
            code,
            each + if (at < remainder) 1 else 0,
            reps,
            kg,
            if (seconds > 0 || at == count - 1) 0 else DEFAULT_REST_SECONDS,
        )
    }
}

/**
 * A set of reps just stopped: how many were done, and with what weight for a loaded exercise, in boxes
 * as wide as their figures rather than across the card.
 */
@Composable
private fun RepsCard(
    setLabel: String,
    seconds: Int,
    spec: ActivitySpec,
    imperial: Boolean,
    reps: String,
    load: String,
    onFigures: (String, String) -> Unit,
) {
    RoutineCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.routines_reps_done_question),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                "$setLabel · ${durationText(LocalResources.current, seconds)}",
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
            SetFigures(
                PlannedSet(reps = reps, load = load),
                spec,
                loadUnitRes(imperial),
                locked = false,
                compact = true,
            ) {
                onFigures(it.reps, it.load)
            }
        }
    }
}

/**
 * Every set of the session in the order it was done — "Plank, Set 2", its figures beside it — with the
 * time it took and the rest taken after it under its name. The rest under way is the ring's, until the
 * next set begins.
 */
@Composable
private fun SessionSets(sets: List<FreeSet>, imperial: Boolean) {
    val resources = LocalResources.current
    Column {
        RoutineSection(stringResource(R.string.editor_sets), trailing = sets.size.toString())
        sets.forEachIndexed { at, set ->
            val name =
                ACTIVITY_CATALOG.firstOrNull { it.code == set.code }?.let { stringResource(it.titleRes) } ?: set.code
            val number = sets.take(at + 1).count { it.code == set.code }
            val figures = RoutineSet(set.reps, set.loadKg, set.seconds, floors = set.floors)
            PwnRow(
                "$name — ${stringResource(R.string.routines_set_number, number)}",
                Modifier.semantics(mergeDescendants = true) {},
                sub = listOfNotNull(
                    durationText(resources, set.seconds).takeIf { set.reps > 0 || set.floors > 0 },
                    set.rest.takeIf { it > 0 }
                        ?.let { "${stringResource(R.string.workout_rest)} ${durationText(resources, it)}" },
                ).joinToString(" · "),
            ) {
                Text(
                    routineSetText(resources, figures, imperial, set.code),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** Where the session in progress is kept between visits. */
internal const val FREESTYLE_PREFS = "freestyle"
private const val FREESTYLE_KEY = "session"

/** How long a page rebuilt during the write waits for the kept session to go, and how often it looks. */
private const val WRITE_WAIT_MILLIS = 5_000L
private const val WRITE_LOOK_MILLIS = 100L

/** The most reps and kilograms one set takes, as a template's set does. */
private const val MAX_FREE_REPS = 9_999
private const val MAX_FREE_LOAD_KG = 1_000.0

/** The most steps or jumps a counted set takes: a long walk's. */
private const val MAX_FREE_COUNT = 99_999

/**
 * The longest a rest counts for — here, and in a workout session ([countedRest]), which sets its planned
 * rests no longer either — a set of reps left running ([stopping]), and in a template's session a
 * stretch that waits for a tap ([RoutinePhase.countedSeconds]): a quarter of an hour, more than the
 * longest rest between heavy sets.
 * Past it nobody is resting beside the phone — and every minute counted is a minute of the row, costed
 * at the exercise's own effort.
 */
internal const val MAX_COUNTED_REST_SECONDS = 15 * 60

/** How many of an exercise's sets the rings show at a time: nothing says how many there will be. */
private const val FREE_RINGS = 4

/** How many times a page opened on an exercise goes through its movement before the drawing rests. */
private const val POSE_ROUNDS = 3
private const val LOG_SHARE = 0.36f

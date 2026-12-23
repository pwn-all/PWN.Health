package com.pwnall.health

import android.app.NotificationManager
import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** The window the practice statistics read. */
private const val BREATHING_SCREEN_DAYS = 6L

/** How large the rings of the breath stand at rest, and how small a full exhale leaves them. */
private const val BREATH_REST = 0.45f
private const val BREATH_EMPTY = 0.25f

private const val BREATH_PREFS = "breathing"

/**
 * The breathing practice: how long and at what pace, each on a knob of its own, and the way in. The
 * week behind the statistics icon and the practice itself are pages in this one's place.
 */
@Composable
fun BreathingScreen(modifier: Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val scope = rememberCoroutineScope()
    val doneText = stringResource(R.string.breathing_done)
    val savedText = stringResource(R.string.breathing_saved)
    val notSavedText = stringResource(R.string.quick_log_not_saved)
    val today = rememberToday()
    val entries by remember(today) {
        dao.journalOfKindBetween(KIND_BREATHING, today.minusDays(BREATHING_SCREEN_DAYS).toString(), today.toString())
    }.collectAsStateWithLifecycle(emptyList())
    val prefs = remember { context.getSharedPreferences(BREATH_PREFS, Context.MODE_PRIVATE) }
    var durationMin by remember {
        mutableIntStateOf(
            breathSetting(prefs.getInt("duration_min", 0), BREATH_DURATION_CHOICES, BREATH_DURATION_DEFAULT),
        )
    }
    var tempoSec by remember {
        mutableIntStateOf(breathSetting(prefs.getInt("tempo_sec", 0), BREATH_TEMPO_CHOICES, BREATH_TEMPO_DEFAULT))
    }
    var sound by remember { mutableStateOf(prefs.getBoolean("sound", true)) }
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    // Saveable: a rotation or a theme change mid-session must not drop back to the settings page and
    // throw the practice away without recording a second of it.
    var practising by rememberSaveable { mutableStateOf(false) }
    var status by rememberStatusLine()
    // A session that could not be written says so, on the card the quick-log tiles use.
    var failure by remember { mutableStateOf<String?>(null) }
    val start = {
        status = null
        failure = null
        statsOpen = false
        practising = true
    }
    BackHandler(enabled = statsOpen && !practising) { statsOpen = false }

    // The confirmation goes over the page rather than inside the scroll. A practice runs for up to
    // fifteen minutes with the eyes shut, and the word that says the session was recorded belongs
    // where the eyes open: the middle of the screen.
    Box(modifier.fillMaxSize()) {
        when {
            practising -> BreathingRunner(durationMin, tempoSec, sound) { cycles, seconds ->
                practising = false
                // Ended during the countdown or before one whole cycle, nothing was practised;
                // saving it would grow the statistics by a session that never began.
                val outcome = breathOutcome(cycles, seconds, durationMin * 60)
                if (outcome != BreathOutcome.DISCARDED) {
                    // Undispatched and non-cancellable: a session settled by leaving the screen
                    // arrives here while this composition — scope included — is being torn down,
                    // and a dispatched launch would be cancelled before it ever ran.
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        withContext(NonCancellable) {
                            // A write that throws is said on the failure card. Uncaught, it would end
                            // the process — and from here that is as the screen is being left.
                            runCatching {
                                // The day is read when the session ends, not when the screen opened:
                                // a practice that ran through midnight belongs to the day it
                                // finished on.
                                db.saveJournalEvent(breathingEntry(resources, cycles, seconds, LocalDate.now()))
                            }.onSuccess {
                                // "Complete" for the session that ran its length, and no more than
                                // "saved" for one ended part of the way through.
                                status = if (outcome == BreathOutcome.COMPLETE) doneText else savedText
                                // What was breathed is seen where it was added.
                                statsOpen = true
                            }.onFailure {
                                if (it is CancellationException) throw it
                                failure = notSavedText
                            }
                        }
                    }
                }
            }

            statsOpen -> BreathingStatsPage(entries, today, onBack = { statsOpen = false }, onStart = start)

            else -> BreathingSetup(
                durationMin = durationMin,
                tempoSec = tempoSec,
                sound = sound,
                onDuration = {
                    durationMin = it
                    prefs.edit { putInt("duration_min", it) }
                },
                onTempo = {
                    tempoSec = it
                    prefs.edit { putInt("tempo_sec", it) }
                },
                onSound = {
                    sound = it
                    prefs.edit { putBoolean("sound", it) }
                },
                onStats = { statsOpen = true },
                onStart = start,
                onBack = onBack,
            )
        }
        PwnActionFlash(status)
        PwnFailureFlash(failure) { failure = null }
    }
}

/** The page the practice starts from: the breath at rest on the field, the two knobs, the cues. */
@Composable
@Suppress("LongParameterList")
private fun BreathingSetup(
    durationMin: Int,
    tempoSec: Int,
    sound: Boolean,
    onDuration: (Int) -> Unit,
    onTempo: (Int) -> Unit,
    onSound: (Boolean) -> Unit,
    onStats: () -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    val minutes = stringResource(R.string.unit_minutes)
    val scene = remember { BreathScene({ BREATH_REST }, { 0f }, running = false) }
    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            title = stringResource(R.string.breathing_title),
            onBack = onBack,
            sub = stringResource(R.string.breathing_headline),
            scene = scene,
            share = SETUP_SHARE,
            over = { HeroFigure(durationMin.toString(), minutes) },
        ) {
            IconButton(onClick = onStats) {
                Icon(Icons.Outlined.BarChart, stringResource(R.string.breathing_tab_stats))
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobColumn(stringResource(R.string.breathing_duration), Modifier.weight(1f)) { label ->
                    PwnKnob(
                        count = BREATH_DURATION_CHOICES.size,
                        at = BREATH_DURATION_CHOICES.indexOf(durationMin),
                        onAt = { onDuration(BREATH_DURATION_CHOICES[it]) },
                        label = label,
                        unit = minutes,
                        figure = durationMin.toString(),
                    )
                }
                // Chosen by feel: a word and the shape of one breath rather than its seconds.
                KnobColumn(stringResource(R.string.breathing_tempo), Modifier.weight(1f)) { label ->
                    PwnKnob(
                        count = BREATH_TEMPO_CHOICES.size,
                        at = BREATH_TEMPO_CHOICES.indexOf(tempoSec),
                        onAt = { onTempo(BREATH_TEMPO_CHOICES[it]) },
                        label = label,
                        unit = stringResource(PACE_WORDS[BREATH_TEMPO_CHOICES.indexOf(tempoSec)]),
                        content = { BreathShape(tempoSec) },
                    )
                }
            }
            PwnSwitchRow(
                title = stringResource(R.string.breathing_sound),
                body = stringResource(R.string.breathing_sound_body),
                checked = sound,
                onCheckedChange = onSound,
            )
            Text(
                stringResource(R.string.breathing_info_body),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
        }
        PageFoot { PwnWideButton(Icons.Filled.PlayArrow, stringResource(R.string.breathing_start), onStart) }
    }
}

/** How much of the window the breath takes on the page the practice starts from. */
private const val SETUP_SHARE = 0.48f

/** A knob's name over the knob, both in the middle of their half of the page. */
@Composable
private fun KnobColumn(title: String, modifier: Modifier, knob: @Composable (String) -> Unit) {
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Text(
            title,
            // The knob itself says its name to a screen reader.
            Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        knob(title)
    }
}

/** What each pace of [BREATH_TEMPO_CHOICES] is called. */
private val PACE_WORDS = listOf(
    R.string.breathing_pace_light,
    R.string.breathing_pace_calm,
    R.string.breathing_pace_slow,
    R.string.breathing_pace_deep,
    R.string.breathing_pace_very_deep,
)

/** One breath at a pace of [tempoSec] as a line: up with the inhale, level while held, down with the exhale. */
@Composable
private fun BreathShape(tempoSec: Int) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(width = 76.dp, height = 28.dp)) {
        val each = size.width / breathCycleSeconds(BREATH_TEMPO_CHOICES.last())
        val low = size.height - 3.dp.toPx()
        val high = 3.dp.toPx()
        var x = (size.width - each * breathCycleSeconds(tempoSec)) / 2f
        val line = Path().apply { moveTo(x, low) }
        BreathPhase.entries.forEach { phase ->
            val to = x + each * breathPhaseSeconds(phase, tempoSec)
            val middle = (x + to) / 2f
            when (phase) {
                BreathPhase.INHALE -> line.cubicTo(middle, low, middle, high, to, high)
                BreathPhase.EXHALE -> line.cubicTo(middle, high, middle, low, to, low)
                BreathPhase.HOLD_IN -> line.lineTo(to, high)
                BreathPhase.HOLD_OUT -> line.lineTo(to, low)
            }
            x = to
        }
        drawPath(line, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Whether a signal from the screen's lifecycle ends the practice at what was breathed: the activity
 * stopping, or — [event] null — the runner leaving the composition, which is all that navigating
 * away inside the app gives. Neither while the activity is only being rebuilt for a rotation or a
 * theme change ([changingConfigurations]): the saveable start resumes that session in place, and
 * settling it there would save half a practice and throw the person back to the settings page.
 */
internal fun breathSettlesOn(event: Lifecycle.Event?, changingConfigurations: Boolean): Boolean =
    !changingConfigurations && (event == null || event == Lifecycle.Event.ON_STOP)

/**
 * Runs the practice on a field of its own, with no sheet and no title: a three-second countdown, then
 * the pattern — the rings of dots opening through the inhale, standing through the holds and closing
 * through the exhale, inside a circle that fills as the session goes. The phase and its seconds stand
 * in the middle, what is left of the session and the way out at the foot.
 */
@Composable
private fun BreathingRunner(
    durationMin: Int,
    tempoSec: Int,
    sound: Boolean,
    onFinished: (cycles: Int, seconds: Int) -> Unit,
) {
    // The session is measured against the clock rather than counted in ticks: a screen that goes
    // dark pauses recomposition while the loop below keeps running, and a counter would then bank
    // minutes nobody breathed. Saveable so a rotation resumes the same session in place.
    val startedAt = rememberSaveable { SystemClock.elapsedRealtime() }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val total = durationMin * 60
    val (countdown, elapsed) = breathProgressAt(now - startedAt, total)
    val tick = breathTickAt(elapsed, tempoSec)
    val preparing = countdown > 0
    val done = !preparing && elapsed >= total
    val cues = rememberBreathCues(sound)

    // Latched: the finish tone's grace delay and a second tap on the cancel button must not be
    // able to report the same session twice.
    var finished by remember { mutableStateOf(false) }
    fun finish() {
        if (!finished) {
            finished = true
            onFinished(tick.completedCycles, elapsed)
        }
    }

    // The phone is on a table with its owner's eyes closed for up to a quarter of an hour, which is
    // longer than any screen timeout, and a dark screen stops the phase cues with it.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // The practice is a foreground exercise: once the screen is gone the phase cues are gone with
    // it, so leaving settles the session at what was actually breathed instead of banking silent
    // minutes in the background or losing the lot if the process is dropped while stopped. A
    // configuration change is not leaving — the saveable start above resumes the session in place.
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settle by rememberUpdatedState(::finish)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (breathSettlesOn(event, activity?.isChangingConfigurations == true)) settle()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            // Navigating away inside the app never stops the activity, so disposal is the only
            // signal the screen gets; the finished latch keeps a double settle harmless.
            if (breathSettlesOn(null, activity?.isChangingConfigurations == true)) settle()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        // Woken on the session's own second boundaries, so the counter turns over with the tones
        // rather than drifting a fraction of a second past them. Stops with the session rather
        // than at the next recomposition, which a stopped activity does not get around to.
        while (!finished) {
            delay(1_000L - (SystemClock.elapsedRealtime() - startedAt) % 1_000L)
            now = SystemClock.elapsedRealtime()
        }
    }
    LaunchedEffect(done) {
        if (done) {
            // The chime gets its 400 ms before the runner unmounts and releases the generator —
            // for an eyes-closed user it is the only signal that the session is over. The motor
            // needs no such grace, and gives the end its longer tap.
            val given = cues.cue(ToneGenerator.TONE_PROP_ACK, 400, HapticFeedbackConstants.LONG_PRESS)
            if (given == BreathCue.TONE) delay(450)
            finish()
        }
    }
    LaunchedEffect(countdown) {
        // A tick per second of countdown and a longer tone on the first inhale, the same grammar
        // the pulse measurement uses: the eyes are meant to be closed for this. Bounded by the
        // countdown's own seconds so a recreated runner does not replay it mid-session.
        if (countdown < BREATH_PREPARE_SECONDS && elapsed == 0) {
            cues.cue(
                if (countdown == 0) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP,
                if (countdown == 0) 300 else 120,
            )
        }
    }
    // Kept through a turn of the phone, which is no new phase.
    var cued by rememberSaveable { mutableStateOf(tick.phase) }
    LaunchedEffect(tick.phase) {
        // Not on the final boundary: most durations end exactly on one, and the boundary beep
        // would clobber the finish chime on the shared generator.
        if (tick.phase != cued && elapsed > 0 && !done) cues.cue(ToneGenerator.TONE_PROP_BEEP, 150)
        cued = tick.phase
    }

    // Both are held as State and read where the field draws: read here they would recompose this whole
    // runner on every frame of a session up to fifteen minutes long, for a change only the dots show.
    val breath = animateFloatAsState(
        targetValue = when {
            preparing -> BREATH_REST
            tick.phase == BreathPhase.INHALE || tick.phase == BreathPhase.HOLD_IN -> 1f
            else -> BREATH_EMPTY
        },
        animationSpec = tween(
            if (preparing) 600 else tick.secondsLeft * 1_000,
            easing = FastOutSlowInEasing,
        ),
        label = "breath",
    )
    // It aims one second ahead — at the second being lived, not the one just finished.
    val clock = animateFloatAsState(
        targetValue = if (preparing) 0f else (elapsed + 1).coerceAtMost(total).toFloat(),
        animationSpec = tween(1_000, easing = LinearEasing),
        label = "clock",
    )
    // Handed to the field again with every second: with animations off nothing else asks it to draw.
    val scene = remember(elapsed, preparing) { BreathScene({ breath.value }, { clock.value / total }, running = true) }
    val word = stringResource(if (preparing) R.string.breathing_prepare else tick.phase.titleRes)
    val hint = stringResource(if (preparing) R.string.breathing_prepare_hint else tick.phase.hintRes())
    val seconds = if (preparing) countdown else tick.secondsLeft
    val left = (total - elapsed).coerceAtLeast(0)

    Box(Modifier.fillMaxSize()) {
        if (heroStands()) {
            PwnHero(
                title = "",
                // As tall as the window, which is more than the page has over the navigation bar.
                modifier = Modifier.wrapContentHeight(Alignment.Top, unbounded = true),
                scene = scene,
                share = 1f,
                over = { BreathingPhase(word, hint, seconds, Modifier.align(Alignment.Center)) },
            )
            OnGround { BreathingFoot(left, Modifier.align(Alignment.BottomCenter), ::finish) }
        } else {
            // A window too short for a drawing, a phone on its side: the words alone, on the sheet.
            Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
                BreathingPhase(word, hint, seconds)
                BreathingFoot(left, onStop = ::finish)
            }
        }
    }
}

/** The phase and what is left of it. */
@Composable
private fun BreathingPhase(word: String, hint: String, seconds: Int, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = PHASE_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        // Said as it changes, politely: the eyes are meant to be shut, and a screen reader would
        // otherwise leave the phase to be found by touch. It changes once a phase, never per second.
        Text(
            word,
            Modifier.onField().semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = hint
            },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(seconds.toString(), Modifier.onField(), style = MaterialTheme.typography.displayMedium)
    }
}

/** What is left of the session, and the way to end it before that. */
@Composable
private fun BreathingFoot(left: Int, modifier: Modifier = Modifier, onStop: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val spoken = stringResource(R.string.m3_pain_time_left, remember(left, locale) { spokenDuration(left, locale) })
    Column(
        modifier.padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Said in words: minutes and seconds with a colon can be read as a time of day.
        Text(
            "${left / 60}:${(left % 60).toString().padStart(2, '0')}",
            Modifier.onField().clearAndSetSemantics { contentDescription = spoken },
            style = MaterialTheme.typography.titleLarge,
        )
        FilledTonalButton(onClick = onStop, modifier = Modifier.heightIn(min = PwnDimensions.mediumButtonHeight)) {
            Text(stringResource(R.string.breathing_stop), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The room the rings leave the phase's word in their middle. */
private val PHASE_WIDTH = 180.dp

/** "4 minutes, 5 seconds" in the language showing, without a part that is nought. */
private fun spokenDuration(seconds: Int, locale: Locale): String {
    val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE)
    val minutes = Measure(seconds / 60, MeasureUnit.MINUTE)
    val rest = Measure(seconds % 60, MeasureUnit.SECOND)
    return when {
        seconds < 60 -> format.formatMeasures(rest)
        seconds % 60 == 0 -> format.formatMeasures(minutes)
        else -> format.formatMeasures(minutes, rest)
    }
}

private fun BreathPhase.hintRes(): Int = when (this) {
    BreathPhase.INHALE -> R.string.breathing_inhale_hint
    BreathPhase.HOLD_IN -> R.string.breathing_hold_hint
    BreathPhase.EXHALE -> R.string.breathing_exhale_hint
    BreathPhase.HOLD_OUT -> R.string.breathing_pause_hint
}

/**
 * The week of practice: its minutes by day on the field, one day picked there, and every session of
 * it under the week's own figures.
 */
@Composable
private fun BreathingStatsPage(entries: List<JournalEntry>, today: LocalDate, onBack: () -> Unit, onStart: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val zone = rememberZone()
    val stats = remember(entries) { breathingStats(entries) }
    val days = remember(today) { (BREATHING_SCREEN_DAYS downTo 0L).map(today::minusDays) }
    val minutes = remember(entries, days) {
        days.map { day -> entries.filter { it.day == day.toString() }.sumOf { it.durationMinutes ?: 0.0 } }
    }
    var picked by rememberSaveable { mutableIntStateOf(-1) }
    // The last day there was any practice, until another is picked.
    val chosen = picked.takeIf { it >= 0 } ?: minutes.indexOfLast { it > 0 }.takeIf { it >= 0 } ?: days.lastIndex
    val dayFormat = remember(locale) { localizedDatePattern(locale, "EEEEMMMd", "EEEE, d MMM") }
    val unit = stringResource(R.string.unit_minutes)
    val reading = "${days[chosen].format(dayFormat)} \u00b7 ${minutes[chosen].shown()} $unit"
    val scene = remember(minutes, chosen) {
        StackScene(
            key = "breathing",
            values = minutes.map(Double::toFloat),
            chosen = chosen,
            // A lone short practice is not a full column.
            most = maxOf(STATS_TOP, minutes.max().toFloat()),
            side = STATS_SIDE,
        )
    }
    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            title = stringResource(R.string.breathing_stats_title),
            onBack = onBack,
            sub = if (stats.sessions > 0) reading else null,
            scene = scene,
            over = {
                HeroBars(
                    count = days.size,
                    selected = chosen,
                    labels = days.mapIndexed { index, day ->
                        index to day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                    },
                    spoken = reading,
                    onSelected = { picked = it },
                    side = STATS_SIDE,
                )
            },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        ) {
            if (stats.sessions == 0) {
                Text(stringResource(R.string.breathing_never), color = PwnMuted)
            } else {
                StatRow(
                    listOf(
                        stats.sessions.toString() to stringResource(R.string.breathing_sessions),
                        (stats.cycles?.toString() ?: stringResource(R.string.insight_no_value)) to
                            stringResource(R.string.breathing_cycles),
                        stats.minutes.shown() to stringResource(R.string.breathing_minutes),
                    ),
                )
                Spacer(Modifier.height(12.dp))
                val rowFormat = remember(locale) { localizedDatePattern(locale, "EEEMMMd", "EEE d MMM") }
                val sessions = remember(entries) { entries.sortedByDescending { it.occurredAt } }
                sessions.forEachIndexed { index, row ->
                    PwnRow(
                        title = "${(row.durationMinutes ?: 0.0).shown()} $unit",
                        sub = listOfNotNull(
                            actWhen(row, rowFormat, zone),
                            row.breathCycles?.let { pluralStringResource(R.plurals.count_cycles, it, it) },
                        ).joinToString(" \u00b7 "),
                        icon = Icons.Outlined.Air,
                        rule = index != sessions.lastIndex,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        if (stats.sessions == 0) {
            PageFoot { PwnWideButton(Icons.Filled.PlayArrow, stringResource(R.string.breathing_start), onStart) }
        }
    }
}

/** The minutes a day's column stands for at its tallest, unless a day had more. */
private const val STATS_TOP = 10f

/** The margin either side of seven bars, so they stand near enough to read as one week. */
private const val STATS_SIDE = 46f

/**
 * The cues of a practice done with the eyes off the screen — a breathing session's, and the steps of
 * a workout template, whose tones alone would mark nothing on a phone on vibrate. Each cue is a
 * tone or, on a phone that would play the tone at nothing, a tap of the motor;
 * see [breathCue]. The ringer is asked at every cue and not once: it is switched mid-practice too.
 */
internal class BreathCues(
    private val sound: Boolean,
    private val tones: ToneGenerator?,
    private val audio: AudioManager,
    private val notifications: NotificationManager,
    private val view: View,
) {
    /** Gives one cue and says how it was given; [haptic] is the tap that stands in for the tone. */
    fun cue(tone: Int, toneMs: Int, haptic: Int = HapticFeedbackConstants.CONFIRM): BreathCue {
        // Do Not Disturb may leave the stream its volume and drop the sound itself.
        val audible = tones != null && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            notifications.currentInterruptionFilter <= NotificationManager.INTERRUPTION_FILTER_ALL &&
            audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) > 0
        val given = breathCue(sound, audible)
        when (given) {
            BreathCue.TONE -> tones?.startTone(tone, toneMs)
            BreathCue.HAPTIC -> view.performHapticFeedback(haptic)
            BreathCue.NONE -> Unit
        }
        return given
    }
}

/** The cues for as long as [sound] stands as it is; their tone generator goes with them. */
@Composable
internal fun rememberBreathCues(sound: Boolean): BreathCues {
    val tones = rememberBreathTones(sound)
    val context = LocalContext.current
    val view = LocalView.current
    return remember(sound, tones, context, view) {
        BreathCues(
            sound,
            tones,
            context.getSystemService(AudioManager::class.java),
            context.getSystemService(NotificationManager::class.java),
            view,
        )
    }
}

/** Kept for the card's lifetime and released with it; null while sound cues are switched off. */
@Composable
private fun rememberBreathTones(enabled: Boolean): ToneGenerator? {
    val tones = remember(enabled) {
        if (enabled) {
            runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85) }.getOrNull()
        } else {
            null
        }
    }
    DisposableEffect(tones) { onDispose { tones?.release() } }
    return tones
}

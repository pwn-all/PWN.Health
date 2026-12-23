package com.pwnall.health

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlin.math.abs

/**
 * The rate the chest recordings this was tuned against were captured at. The estimator reads the
 * real rate off the timestamps, so a phone that delivers faster loses nothing.
 */
private const val PULSE_SENSOR_RATE_US = 33_000

/** How often to ask whether there is enough recording yet, once past [HEARTBEAT_MEASURE_SECONDS]. */
private const val RECHECK_EVERY_SECONDS = 5

/**
 * Measures a pulse with the phone lying on the chest, so a heart rate can be logged without a strap:
 * a page of its own, since for the length of it the phone is an instrument and not a form.
 *
 * The eyes are on the chest, not the screen, for the whole measurement — which is why every
 * transition is a sound as well as a number: three short beeps count 3…2…1, one prompt starts the
 * listening, and a double acknowledgement means there is a result to look at.
 *
 * The number lands in the ruler under it, where it can be corrected. See [Ballistocardiogram] for
 * what is actually being measured, and why holding still matters more than holding a breath.
 */
@Composable
internal fun PulseMeasurePage(
    bpm: Int,
    onBpm: (Int) -> Unit,
    onMeasured: (Int) -> Unit,
    onBack: () -> Unit,
    /** Writes the figure down; null while it may not be, as before the row being corrected has loaded. */
    onSave: (() -> Unit)?,
) {
    val context = LocalContext.current
    val sensors = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember { sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }
    val samples = remember { mutableListOf<Accel>() }
    var run by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var seconds by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Ballistocardiogram.Result?>(null) }

    val tones = rememberToneGenerator()

    DisposableEffect(running) {
        val listener = if (running && sensor != null) {
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    samples += Accel(event.timestamp, event.values[0], event.values[1], event.values[2])
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }.also { sensors.registerListener(it, sensor, PULSE_SENSOR_RATE_US) }
        } else {
            null
        }
        onDispose { listener?.let(sensors::unregisterListener) }
    }

    // One pass: count down, listen, answer. Cancelling the effect — leaving the screen, pressing
    // Cancel — stops the sensor with it, because `running` goes back to false either way.
    var pass by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(run) {
        if (run == 0) return@LaunchedEffect
        pass = coroutineContext.job
        result = null
        seconds = 0
        for (i in HEARTBEAT_COUNTDOWN_SECONDS downTo 1) {
            countdown = i
            tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            delay(1_000)
        }
        // The prompt is deliberately outside the recording: a phone speaker is a vibration source,
        // and its own start cue must not become the loudest event in the first signal window.
        tones?.startTone(ToneGenerator.TONE_PROP_PROMPT, 200)
        delay(350)
        countdown = 0
        samples.clear()
        running = true
        val startedAt = SystemClock.elapsedRealtime()
        // Listen for the minimum, then keep listening while the answer is still "not yet" — a faint
        // signal needs more of it, and a strong one should not be made to wait for the worst case.
        var elapsed = 0
        var nextCheck = HEARTBEAT_MEASURE_SECONDS
        var attempt: Ballistocardiogram.Result? = null
        while (attempt !is Ballistocardiogram.Result.Ok && elapsed < HEARTBEAT_MAX_MEASURE_SECONDS) {
            delay(200)
            elapsed = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).toInt()
            seconds = elapsed
            if (elapsed >= nextCheck) {
                attempt = Ballistocardiogram.estimate(samples.toList())
                nextCheck = elapsed + RECHECK_EVERY_SECONDS
            }
        }

        running = false
        result = attempt as? Ballistocardiogram.Result.Ok ?: Ballistocardiogram.estimate(samples.toList())
        (result as? Ballistocardiogram.Result.Ok)?.let { onMeasured(it.estimate.bpm) }
        tones?.startTone(ToneGenerator.TONE_PROP_ACK, 500)
    }
    // The activity stopping — the screen locked, another app in front — ends a pass as Cancel does.
    // Behind the lock the sensor stops delivering and the tones the measurement is followed by may
    // not sound: the pass would go on to an answer from part of a recording, or from the hand that
    // pressed the power button, and put it in the picker unheard. Cancelled here and not left to
    // the key, because a stopped activity recomposes nothing until it comes back.
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            pass?.cancel()
            run = 0
            running = false
            countdown = 0
        }
    }

    val busy = countdown > 0 || running
    // The phone is face-up on a chest for half a minute with nobody touching it, which is longer
    // than most screen timeouts — and a phone that dozes off stops delivering sensor events.
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    val letters = rememberLetters(if (countdown > 0) countdown.toString() else bpm.toString(), largest = 190f)
    val chest = remember { ChestScene() }
    val listen = remember {
        ListenScene(
            done = { (seconds / HEARTBEAT_MEASURE_SECONDS.toFloat()).coerceAtMost(1f) },
            heard = { chestTrace(samples) },
        )
    }
    val measured = result as? Ballistocardiogram.Result.Ok
    PwnSection(PwnGround.BLOOD) {
        FormPage(
            title = stringResource(R.string.pulse_measure_title),
            onBack = onBack,
            scene = when {
                countdown > 0 || (!running && measured != null) -> letters
                running -> listen
                else -> chest
            },
            share = PULSE_SHARE,
            actions = {
                HelpDot(title = stringResource(R.string.pulse_measure_title)) {
                    Text(stringResource(R.string.pulse_measure_how, HEARTBEAT_MEASURE_SECONDS))
                }
            },
            foot = {
                when {
                    sensor == null -> Unit

                    busy -> FormButton(stringResource(R.string.common_cancel), tonal = true) {
                        pass?.cancel()
                        run = 0
                        running = false
                        countdown = 0
                    }

                    measured != null -> {
                        FormButton(stringResource(R.string.pulse_measure_again), tonal = true) { run++ }
                        FormButton(stringResource(R.string.common_save), enabled = onSave != null) { onSave?.invoke() }
                    }

                    else -> FormButton(
                        stringResource(
                            if (result == null) R.string.pulse_measure_start else R.string.pulse_measure_again,
                        ),
                    ) { run++ }
                }
            },
        ) {
            when {
                sensor == null -> Text(
                    stringResource(R.string.rep_counter_missing),
                    Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                )

                busy -> PulseProgress(countdown, seconds)

                else -> {
                    result?.let { PulseAdvice(it) }
                    if (measured == null) PulseHow() else PulsePicker(bpm, onBpm)
                }
            }
            // The one figure in the app the phone itself produces, from a movement sensor rather than
            // a pulse sensor. Saying so here is what keeps it a convenience rather than a measurement
            // somebody acts on.
            if (!busy) {
                Text(
                    stringResource(R.string.pulse_measure_disclaimer),
                    Modifier.padding(top = 16.dp),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private const val PULSE_SHARE = 0.5f

/** What is being waited for, and how long the phone has been listening. */
@Composable
private fun PulseProgress(countdown: Int, seconds: Int) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The countdown stands on the field, or here where a window has no room for one.
        if (countdown == 0 || !heroFits()) {
            Text(
                stringResource(R.string.breathing_seconds_value, if (countdown > 0) countdown else seconds),
                style = MaterialTheme.typography.displaySmall,
            )
        }
        Text(
            stringResource(if (countdown > 0) R.string.pulse_measure_place else R.string.pulse_measure_hold),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/** Three things to do before the button, in the order they are done. */
@Composable
private fun PulseHow() {
    PwnRow(
        stringResource(R.string.pulse_how_lie),
        sub = stringResource(R.string.pulse_how_lie_body),
        icon = Icons.Outlined.Bed,
    )
    PwnRow(
        stringResource(R.string.pulse_how_phone),
        sub = stringResource(R.string.pulse_how_phone_body),
        icon = Icons.Outlined.Smartphone,
    )
    PwnRow(
        stringResource(R.string.pulse_how_sounds),
        sub = stringResource(R.string.pulse_how_sounds_body),
        icon = Icons.AutoMirrored.Outlined.VolumeUp,
        rule = false,
    )
}

/** What the recording was worth: a figure to look over, or why there is none. */
@Composable
private fun PulseAdvice(result: Ballistocardiogram.Result) {
    Text(
        pulseAdviceText(result),
        Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = if (pulseResultNeedsAttention(result)) MaterialTheme.colorScheme.error else PwnMuted,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** How much of the recording the trace on the field holds, and how many dots it is drawn with. */
private const val TRACE_SECONDS = 4
private const val TRACE_POINTS = 64

/** The smallest movement drawn at full height, in m/s²: under it the sensor's own noise would fill the ring. */
private const val TRACE_FLOOR = 0.05f

/**
 * The last seconds of the recording as the field draws them, oldest first, from -1 to 1: what the
 * chest did to the phone, with the pull of gravity taken out. A line that lies flat has nothing in
 * it, and one that leaps is a hand and not a heart — both are seen while there is time to put it right.
 */
internal fun chestTrace(samples: List<Accel>): FloatArray {
    val out = FloatArray(TRACE_POINTS)
    if (samples.size < 2) return out
    val since = samples.last().t - TRACE_SECONDS * 1_000_000_000L
    var first = samples.size - 1
    while (first > 0 && samples[first - 1].t >= since) first--
    val part = samples.subList(first, samples.size).map(Accel::magnitude)
    val rest = part.average().toFloat()
    val most = part.maxOf { abs(it - rest) }.coerceAtLeast(TRACE_FLOOR)
    for (i in 0 until TRACE_POINTS) {
        val at = since + (samples.last().t - since) * i / (TRACE_POINTS - 1)
        // The recording began inside this window: what came before it is not a flat heart but nothing.
        val sample = samples.subList(first, samples.size).binarySearchBy(at) { it.t }
            .let { if (it < 0) -it - 1 else it }
        if (at >= samples[first].t && sample < part.size) out[i] = (part[sample] - rest) / most
    }
    return out
}

/** Kept for the lifetime of the page and released with it: a leaked one holds an audio track open. */
@Composable
private fun rememberToneGenerator(): ToneGenerator? {
    val tones = remember {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
    }
    DisposableEffect(tones) { onDispose { tones?.release() } }
    return tones
}

@Composable
private fun pulseAdviceText(result: Ballistocardiogram.Result): String = when (result) {
    is Ballistocardiogram.Result.Ok -> stringResource(
        when {
            result.estimate.hasExcessiveInterference -> R.string.pulse_measure_interference
            result.estimate.spreadBpm > STEADY_SPREAD_BPM -> R.string.pulse_measure_unsteady
            else -> R.string.pulse_measure_done
        },
    )

    is Ballistocardiogram.Result.Poor -> stringResource(
        if (result.reason == Ballistocardiogram.Failure.MOVING) {
            R.string.pulse_measure_moving
        } else {
            R.string.pulse_measure_no_rhythm
        },
    )
}

private fun pulseResultNeedsAttention(result: Ballistocardiogram.Result): Boolean = when (result) {
    is Ballistocardiogram.Result.Ok ->
        result.estimate.hasExcessiveInterference || result.estimate.spreadBpm > STEADY_SPREAD_BPM

    is Ballistocardiogram.Result.Poor -> true
}

/** Windows disagreeing by more than this are not reading one steady rhythm; say so rather than hide it. */
private const val STEADY_SPREAD_BPM = 20

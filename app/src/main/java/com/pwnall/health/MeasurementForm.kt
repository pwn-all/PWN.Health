@file:Suppress("MatchingDeclarationName")

package com.pwnall.health

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** What a measurement form holds, in the units it is stored in whatever the profile reads in. */
@Immutable
internal data class MeasuredFigures(
    val weightKg: Double,
    val heightCm: Int,
    val heartRateBpm: Int,
    /** The circumferences somebody measured; one left out was not. */
    val girthCm: Map<Vital, Int>,
    val sleepStartMinute: Int,
    val sleepEndMinute: Int,
    /** How long the night between the two was, the clocks going back in it counted. */
    val sleepMinutes: Int,
)

/** The five things this form records, in the order their pills stand under its title. */
private val MEASUREMENT_TABS = listOf(
    "WEIGHT" to R.string.measurement_weight_title,
    "HEIGHT" to R.string.measurement_height_title,
    "HEART_RATE" to R.string.measurement_heart_rate_title,
    "SLEEP" to R.string.measurement_sleep_title,
    "GIRTH" to R.string.measurement_girth_title,
)

/** The section a measurement belongs to: the pulse is the heart's, a night is the night's, the rest is the body's. */
internal fun measurementGround(mode: String): PwnGround = when (mode) {
    "HEART_RATE" -> PwnGround.BLOOD
    "SLEEP" -> PwnGround.NIGHT
    else -> PwnGround.BLUE
}

/**
 * One measurement: its figure drawn in dots on the field, the kinds in a row of pills over it, and
 * on the sheet the ruler the figure is set with. A night is drawn as the face of a day with the hours
 * slept lit on it, and is set on the drawing itself.
 *
 * What is not the figure stands at the top right: the photographs that go with a weight, the devices
 * that can answer for the person, and everything measured before.
 */
@Composable
@Suppress("LongParameterList")
internal fun MeasurementForm(
    modifier: Modifier,
    title: String,
    sub: String,
    mode: String,
    figures: MeasuredFigures,
    readings: List<JournalEntry>,
    source: String,
    imperial: Boolean,
    scroll: ScrollState,
    onBack: () -> Unit,
    /** Changes the kind; none on a saved row, which offers no others — see [measurementTabsOffered]. */
    onMode: ((String) -> Unit)?,
    onWeightKg: (Double) -> Unit,
    onHeightCm: (Int) -> Unit,
    onHeartRateBpm: (Int) -> Unit,
    onSleepStartMinute: (Int) -> Unit,
    onSleepEndMinute: (Int) -> Unit,
    onGirthCm: (Vital, Int) -> Unit,
    onReading: (DeviceReading) -> Unit,
    /** The photographs of the body; none where the figure is not a weight. */
    onPhotos: (() -> Unit)?,
    onPhonePulse: () -> Unit,
    onHistory: () -> Unit,
    foot: @Composable ColumnScope.() -> Unit,
    lead: @Composable ColumnScope.() -> Unit,
    note: @Composable ColumnScope.() -> Unit,
) {
    var girth by rememberSaveable { mutableStateOf(Vital.WAIST) }
    var devices by remember { mutableStateOf(false) }
    val metric = !imperial
    val locale = LocalLocale.current.platformLocale
    val letters = rememberLetters(
        when (mode) {
            "HEIGHT" -> heightText(heightTick(figures.heightCm, metric), metric)
            "HEART_RATE" -> figures.heartRateBpm.toString()
            "GIRTH" -> figures.girthCm[girth]?.let { girthTick(it, metric).toString() } ?: "—"
            else -> String.format(locale, "%.1f", weightTick(figures.weightKg, metric) / 10.0)
        },
    )
    val night = remember(figures.sleepStartMinute, figures.sleepEndMinute) {
        SpanScene("sleep", figures.sleepStartMinute, figures.sleepEndMinute)
    }
    val asleep = mode == "SLEEP"
    FormPage(
        title = title,
        modifier = modifier,
        sub = sub,
        onBack = onBack,
        scene = if (asleep) night else letters,
        share = if (asleep) NIGHT_SHARE else FIGURE_SHARE,
        below = onMode?.let { { MeasurementTabs(mode, it) } },
        over = if (asleep) ({ SleepFace(figures, onSleepStartMinute, onSleepEndMinute) }) else null,
        actions = {
            onPhotos?.let {
                IconButton(onClick = it) {
                    Icon(Icons.Outlined.PhotoCamera, stringResource(R.string.progress_photo_title))
                }
            }
            if (measurementDeviceKinds(mode).isNotEmpty()) {
                IconButton(onClick = { devices = true }) {
                    Icon(Icons.Outlined.Bluetooth, stringResource(R.string.measurement_device_sync))
                }
            }
            IconButton(onClick = onHistory) {
                Icon(Icons.Outlined.History, stringResource(R.string.measurement_history))
            }
        },
        scroll = scroll,
        foot = foot,
    ) {
        // A window with no room for the field: what stands on it alone is said among the rows.
        if (!heroFits()) {
            onMode?.let { MeasurementChips(mode, it) }
            if (asleep) {
                Text(
                    nightText(figures),
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        lead()
        // A pulse and a weight ask different devices: the link and its list start again between them,
        // and stay across the kinds one scale answers.
        key(measurementDeviceKinds(mode)) {
            MeasurementDevicePanel(mode, devices, onOpen = { devices = it }, onReading = onReading)
        }
        when (mode) {
            "WEIGHT", "BOTH" -> {
                WeightPicker(figures.weightKg, metric, locale, onWeightKg)
                if (mode == "BOTH") {
                    Spacer(Modifier.height(20.dp))
                    HeightPicker(figures.heightCm, metric, onHeightCm)
                }
            }

            "HEIGHT" -> HeightPicker(figures.heightCm, metric, onHeightCm)

            "HEART_RATE" -> {
                PulsePicker(figures.heartRateBpm, onHeartRateBpm)
                Spacer(Modifier.height(16.dp))
                FormButton(stringResource(R.string.pulse_measure_title), tonal = true, onClick = onPhonePulse)
            }

            "GIRTH" -> GirthPicker(girth, { girth = it }, figures.girthCm, metric, onGirthCm)

            "SLEEP" -> SleepTimes(figures, onSleepStartMinute, onSleepEndMinute)
        }
        // Only a reading that came from somewhere else says where. "Source: Manual" under a form the
        // reader has just typed into is a line saying what typing into a form means.
        if (source.isNotBlank() && source != "MANUAL") {
            Text(
                stringResource(R.string.measurement_source_value, measurementSourceLabel(source)),
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
        }
        MeasurementMonth(readings, mode, girth, imperial)
        Spacer(Modifier.height(16.dp))
        note()
        Text(
            stringResource(measurementTipRes(mode)),
            Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = PwnMuted,
        )
    }
}

/** How much of the window the figure takes, and the face of a night, which is also what it is set with. */
private const val FIGURE_SHARE = 0.44f
private const val NIGHT_SHARE = 0.58f

/** The same choice as [MeasurementTabs], for the sheet. */
@Composable
private fun MeasurementChips(mode: String, onMode: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MEASUREMENT_TABS.forEach { (key, title) ->
            PwnFilterChip(selected = key == mode, onClick = { onMode(key) }, label = stringResource(title))
        }
    }
}

@Composable
private fun MeasurementTabs(mode: String, onMode: (String) -> Unit) {
    HeroTabs(
        MEASUREMENT_TABS.map { stringResource(it.second) },
        MEASUREMENT_TABS.indexOfFirst { it.first == mode },
        { onMode(MEASUREMENT_TABS[it].first) },
    )
}

@Composable
private fun WeightPicker(weightKg: Double, metric: Boolean, locale: Locale, onWeightKg: (Double) -> Unit) {
    // Remembered, not rebuilt: these are 3 800 boxed Ints, and the ruler recomposes on every frame
    // of a drag. Only the unit system can change what is in them.
    val choices = remember(metric) { weightTicks(metric).toList() }
    FigurePicker(
        name = stringResource(R.string.weight),
        unit = stringResource(if (metric) R.string.unit_kg else R.string.unit_lb),
        values = choices,
        value = weightTick(weightKg, metric),
        text = { String.format(locale, "%.1f", it / 10.0) },
        onValue = { onWeightKg(weightOfTick(it, metric)) },
        read = { typed -> typed.toDoubleOrNull()?.let { (it * 10).roundToInt() } },
    )
}

@Composable
private fun HeightPicker(heightCm: Int, metric: Boolean, onHeightCm: (Int) -> Unit) {
    val choices = remember(metric) { heightTicks(metric).toList() }
    FigurePicker(
        name = stringResource(R.string.height),
        unit = if (metric) stringResource(R.string.unit_cm) else "",
        values = choices,
        value = heightTick(heightCm, metric),
        text = { heightText(it, metric) },
        onValue = { onHeightCm(heightOfTick(it, metric)) },
        read = if (metric) ({ typed: String -> typed.toIntOrNull() }) else null,
    )
}

private fun heightText(tick: Int, metric: Boolean): String =
    if (metric) tick.toString() else "${tick / 12}′ ${tick % 12}″"

/** The pulse on a ruler: on the form, and on the phone's own measurement for a figure it took wrong. */
@Composable
internal fun PulsePicker(bpm: Int, onBpm: (Int) -> Unit) {
    val choices = remember { (PULSE_MIN..PULSE_MAX).toList() }
    FigurePicker(
        name = stringResource(R.string.heart_rate),
        unit = stringResource(R.string.unit_bpm),
        values = choices,
        value = bpm.coerceIn(PULSE_MIN, PULSE_MAX),
        text = Int::toString,
        onValue = onBpm,
        read = String::toIntOrNull,
    )
}

/**
 * The three circumferences side by side, one of them on the field and on the ruler. Stored in
 * centimetres whatever the ruler shows. One nobody has measured has a dash for its figure, so the
 * place its ruler opens on is never mistaken for a reading somebody took.
 */
@Composable
private fun GirthPicker(
    shown: Vital,
    onShown: (Vital) -> Unit,
    girthCm: Map<Vital, Int>,
    metric: Boolean,
    onGirthCm: (Vital, Int) -> Unit,
) {
    PwnLens(
        GIRTH_VITAL_ORDER.map { vital ->
            (girthCm[vital]?.let { girthTick(it, metric).toString() } ?: "—") to stringResource(vital.titleRes)
        },
        GIRTH_VITAL_ORDER.indexOf(shown),
        { onShown(GIRTH_VITAL_ORDER[it]) },
    )
    Spacer(Modifier.height(16.dp))
    val measured = girthCm[shown]
    val choices = remember(metric, shown) { girthTicks(shown, metric).toList() }
    key(shown) {
        FigurePicker(
            name = stringResource(shown.titleRes),
            unit = stringResource(if (metric) R.string.unit_cm else R.string.unit_in),
            values = choices,
            value = girthTick(measured ?: GIRTH_DEFAULT_CM.getValue(shown), metric),
            text = Int::toString,
            onValue = { onGirthCm(shown, girthOfTick(it, shown, metric)) },
            read = String::toIntOrNull,
            unset = if (measured == null) stringResource(R.string.measurement_girth_untouched) else null,
        )
    }
}

@Composable
private fun nightText(figures: MeasuredFigures): String =
    stringResource(R.string.measurement_sleep_value, figures.sleepMinutes / 60, figures.sleepMinutes % 60)

@Composable
private fun BoxScope.SleepFace(figures: MeasuredFigures, onStart: (Int) -> Unit, onEnd: (Int) -> Unit) {
    NightDial(
        startMinute = figures.sleepStartMinute,
        endMinute = figures.sleepEndMinute,
        figure = nightText(figures),
        caption = stringResource(
            R.string.sleep_clock_summary,
            clockText(figures.sleepStartMinute),
            clockText(figures.sleepEndMinute),
        ),
        onStart = onStart,
        onEnd = onEnd,
    )
}

/** The two times of a night as rows, for anyone who knows them to the minute: a tap on a time types it. */
@Composable
private fun SleepTimes(figures: MeasuredFigures, onStart: (Int) -> Unit, onEnd: (Int) -> Unit) {
    SleepTime(stringResource(R.string.sleep_start), figures.sleepStartMinute, onStart)
    SleepTime(stringResource(R.string.sleep_end), figures.sleepEndMinute, onEnd)
}

@Composable
private fun SleepTime(label: String, minute: Int, onMinute: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    fun step(by: Int) = onMinute((minute + by + MINUTES_IN_A_DAY) % MINUTES_IN_A_DAY)
    StepRow(
        title = label,
        figure = clockText(minute),
        onLess = { step(-SLEEP_STEP_MINUTES) },
        onMore = { step(SLEEP_STEP_MINUTES) },
        modifier = Modifier.clickable(role = Role.Button) { open = true },
    )
    if (open) {
        ClockTimePickerDialog(
            label = label,
            initialMinuteOfDay = minute,
            onDismiss = { open = false },
            onConfirm = {
                open = false
                onMinute(it)
            },
        )
    }
}

/** One tap of a plus beside a time of the night; the dial above it stops at the same minutes. */
private const val SLEEP_STEP_MINUTES = 5

/** The figure a reading holds of the kind shown, in the profile's unit; null for one that is no use as a line. */
private fun JournalEntry.drawn(mode: String, girth: Vital, metric: Boolean): Double? = when (mode) {
    "WEIGHT", "BOTH" -> measurementWeightKg?.let { weightTick(it, metric) / 10.0 }
    "HEART_RATE" -> measurementHeartRateBpm?.toDouble()
    "SLEEP" -> sleepEndAt?.let { end -> sleepStartAt?.let { (end - it) / 60_000.0 } }?.takeIf { it > 0 }
    "GIRTH" -> girthCm()[girth]?.toDouble()
    else -> null
}

/**
 * The last thirty days of readings as a line, with the one under the finger named over it. Drawn from
 * two readings up: one is a point, and the figure over it is already on the form.
 */
@Composable
private fun MeasurementMonth(readings: List<JournalEntry>, mode: String, girth: Vital, imperial: Boolean) {
    val today = rememberToday()
    val zone = ZoneId.systemDefault()
    val drawn = remember(readings, mode, girth, imperial, today) {
        val from = today.minusDays(MONTH_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()
        readings.filter { it.occurredAt >= from }
            .mapNotNull { entry -> entry.drawn(mode, girth, !imperial)?.let { entry to it } }
            .sortedBy { it.first.occurredAt }
    }
    if (drawn.size < 2) return
    val dayMonth = rememberDayMonth()
    val figures = drawn.map { it.first.measurementSummary(mode, imperial, girth) }
    // Another kind, another line: the point chosen on the last one is not a point of this one.
    key(mode, girth) {
        ReadingLine(
            title = stringResource(R.string.measurement_month),
            at = drawn.map { it.first.occurredAt },
            values = drawn.map { it.second },
            moment = { at ->
                val entry = drawn[at].first
                dayMonthClock(Instant.ofEpochMilli(entry.occurredAt).atZone(entry.clockZone(zone)), dayMonth)
            },
            figure = figures::get,
        )
    }
}

private const val MONTH_DAYS = 30L

/** How many past readings a kind's own page and its line are read from. */
// shortcut: the last hundred, composed at once; the calendar holds the rest.
internal const val MEASUREMENT_READINGS = 100

/** Everything measured of one kind, newest first, under the last of it. */
@Composable
internal fun MeasurementHistoryPage(readings: List<JournalEntry>, mode: String, imperial: Boolean, onBack: () -> Unit) {
    val title = MEASUREMENT_TABS.firstOrNull { it.first == mode }?.second ?: R.string.measurement_log_title
    val last = readings.firstOrNull()
    PwnSection(measurementGround(mode)) {
        FormPage(
            title = stringResource(title),
            sub = stringResource(R.string.measurement_history),
            onBack = onBack,
            scene = last?.let { rememberLetters(it.drawnText(mode, imperial)) },
            share = if (last == null) 0f else HISTORY_SHARE,
        ) {
            if (last == null) {
                Text(
                    stringResource(R.string.measurement_history_empty),
                    Modifier.padding(vertical = 16.dp),
                    color = PwnMuted,
                )
            }
            readings.forEach { MeasurementHistoryRow(it, mode, imperial) }
        }
    }
}

private const val HISTORY_SHARE = 0.34f

/** The figure alone, short enough to be drawn in dots: its unit is in the rows. */
@Composable
private fun JournalEntry.drawnText(mode: String, imperial: Boolean): String {
    val locale = LocalLocale.current.platformLocale
    return when (mode) {
        "HEIGHT" -> measurementHeightCm?.let { heightText(heightTick(it, !imperial), !imperial) }

        "HEART_RATE" -> measurementHeartRateBpm?.toString()

        "SLEEP" -> sleepEndAt?.let { end ->
            sleepStartAt?.let { clockText(((end - it) / 60_000).toInt().coerceIn(0, MINUTES_IN_A_DAY - 1)) }
        }

        "GIRTH" -> GIRTH_VITAL_ORDER.firstNotNullOfOrNull { girthCm()[it] }?.let { girthTick(it, !imperial).toString() }

        else -> measurementWeightKg?.let { String.format(locale, "%.1f", weightTick(it, !imperial) / 10.0) }
    } ?: "—"
}

@Composable
private fun MeasurementHistoryRow(entry: JournalEntry, mode: String, imperial: Boolean) {
    val clock = entry.clockZone(ZoneId.systemDefault())
    val time = dayMonthClock(Instant.ofEpochMilli(entry.occurredAt).atZone(clock), rememberDayMonth())
    val source = entry.measurementSource?.takeIf { it.isNotBlank() && it != "MANUAL" }?.let { vitalSourceLabel(it) }
    PwnRow(
        title = entry.measurementSummary(mode, imperial),
        // One stop for the reading and its time.
        modifier = Modifier.semantics(mergeDescendants = true) {},
        sub = listOfNotNull(time, source).joinToString(" · "),
        icon = measurementIcon(mode),
    )
}

/** Where a wheel opens for somebody who has never measured that circumference, in centimetres. */
private val GIRTH_DEFAULT_CM = mapOf(Vital.WAIST to 80, Vital.HIP to 95, Vital.CHEST to 95)

private fun measurementIcon(mode: String): ImageVector = when (mode) {
    "HEIGHT", "GIRTH" -> HeightIcon
    "HEART_RATE" -> HeartIcon
    "SLEEP" -> SleepIcon
    else -> WeightIcon
}

internal fun measurementTipRes(mode: String): Int = when (mode) {
    "HEIGHT" -> R.string.measurement_tip_height
    "HEART_RATE" -> R.string.measurement_tip_heart_rate
    "SLEEP" -> R.string.measurement_tip_sleep
    "GIRTH" -> R.string.measurement_tip_girth
    else -> R.string.measurement_tip_weight
}

/**
 * Lowest and highest pulse the ruler reaches. Not a resting range such as 40-140: that could not
 * log a working heart at 165, and — worse — a reading a strap or a ring had already written above
 * 140 would be dragged back to 140 by the first touch of the ruler, because the same constants clamp
 * what the ruler hands back. The bounds are the ones the save rule accepts, 30..250, so the control
 * and the validity check agree.
 */
private const val PULSE_MIN = 30
private const val PULSE_MAX = 250

@Composable
private fun JournalEntry.measurementSummary(
    mode: String,
    imperial: Boolean,
    /** The one circumference wanted out of a row that may hold three; all of them where none is named. */
    girth: Vital? = null,
): String = when {
    // The mode being browsed decides, not field presence: a row carrying both weight and height
    // must read as a height under the height tab, not as the weight that happens to be on it too.
    mode == "HEIGHT" && measurementHeightCm != null -> heightSummary(measurementHeightCm, imperial)

    // Stored in kilograms and centimetres; printed on the scale the picker above this list is
    // printed on, or the history contradicts the wheel it sits under.
    measurementWeightKg != null -> if (imperial) {
        "${imperialWeight(measurementWeightKg).shown()} ${stringResource(R.string.unit_lb)}"
    } else {
        stringResource(R.string.measurement_weight_value, measurementWeightKg.shown())
    }

    measurementHeightCm != null -> heightSummary(measurementHeightCm, imperial)

    measurementHeartRateBpm != null ->
        stringResource(R.string.measurement_heart_rate_value, measurementHeartRateBpm)

    sleepStartAt != null && sleepEndAt != null -> {
        val minutes = ((sleepEndAt - sleepStartAt).coerceAtLeast(0) / 60_000).toInt()
        stringResource(R.string.measurement_sleep_value, minutes / 60, minutes % 60)
    }

    // Whichever of the three the row actually carries, named: a waist alone is the common one, and
    // "80" with no word in front of it could be any of them.
    mode == "GIRTH" && girthCm().isNotEmpty() -> vitalFigures(girth?.let(::listOf) ?: GIRTH_VITAL_ORDER, imperial)

    else -> title
}

@Composable
private fun heightSummary(heightCm: Int, imperial: Boolean): String =
    if (imperial) imperialHeight(heightCm) else stringResource(R.string.measurement_height_value, heightCm)

/*
 * What the measurement rulers draw and what they hand back. A ruler draws the profile's unit and the
 * row stores kilograms and centimetres, so every tick is converted on the way out and back again on
 * the way in, and the trip has to land on the tick it left from: truncating both ways would make
 * 67 in convert back to the same 170 cm it came from, pinning the imperial ruler to one value
 * no matter the drag. Weight ticks are tenths of a kilogram or of a pound, height and girth ticks
 * whole centimetres or inches.
 */

internal fun weightTicks(metric: Boolean): IntRange = if (metric) 200..4_000 else 441..8_818

internal fun weightTick(kg: Double, metric: Boolean): Int =
    (kg * (if (metric) 1.0 else POUNDS_IN_A_KILOGRAM) * 10).roundToInt()

internal fun weightOfTick(tick: Int, metric: Boolean): Double =
    (tick / 10.0 / (if (metric) 1.0 else POUNDS_IN_A_KILOGRAM)).coerceIn(PLAUSIBLE_KG)

internal fun heightTicks(metric: Boolean): IntRange = if (metric) 50..250 else 20..98

internal fun heightTick(cm: Int, metric: Boolean): Int =
    if (metric) cm else (cm * INCHES_IN_A_CENTIMETRE).roundToInt()

internal fun heightOfTick(tick: Int, metric: Boolean): Int =
    (if (metric) tick else (tick / INCHES_IN_A_CENTIMETRE).roundToInt()).coerceIn(50, 250)

internal fun girthTicks(vital: Vital, metric: Boolean): IntRange {
    val range = girthRulerCm(vital)
    return girthTick(range.first, metric)..girthTick(range.last, metric)
}

internal fun girthTick(cm: Int, metric: Boolean): Int = if (metric) cm else imperialGirth(cm.toDouble()).roundToInt()

internal fun girthOfTick(tick: Int, vital: Vital, metric: Boolean): Int {
    val range = girthRulerCm(vital)
    return (if (metric) tick else (tick * CENTIMETRES_IN_AN_INCH).roundToInt()).coerceIn(range.first, range.last)
}

@Composable
internal fun measurementSourceLabel(source: String): String = if (source in
    IMPORTED_SOURCES
) {
    source
} else {
    stringResource(
        when (source) {
            "HEALTH_CONNECT" -> R.string.measurement_source_health_connect
            "BLUETOOTH_SCALE" -> R.string.measurement_source_scale
            "BLUETOOTH_HEART_RATE" -> R.string.direct_bluetooth_heart_rate
            "WATCH" -> R.string.measurement_source_watch
            "FITNESS_MACHINE" -> R.string.measurement_source_machine
            "PHONE_USAGE_ESTIMATE" -> R.string.measurement_source_phone_estimate
            "PHONE_SENSOR" -> R.string.measurement_source_phone_sensor
            else -> R.string.measurement_source_manual
        },
    )
}

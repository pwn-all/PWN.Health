package com.pwnall.health

import android.content.res.Resources
import android.icu.text.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Date
import kotlin.math.roundToInt

/** Today and the six preceding days. */
private const val MOOD_SCREEN_DAYS = 6L

/**
 * Mood logging, its seven-day reading, and the breathing practice that reading can suggest. One
 * screen because the three only make sense together: you log, you see the trend, you act on it.
 */
@Composable
fun MoodScreen(modifier: Modifier, onBreathing: () -> Unit, onBack: () -> Unit, day: String? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val scope = rememberCoroutineScope()
    val moodSavedText = stringResource(R.string.mood_saved)
    val today = rememberToday()
    // An earlier day opened from the calendar; today's page keeps its cooldown, that one has none to wait for.
    val earlier = day.toLocalDateOrNull()?.takeIf { it != today }
    val entries by remember(today) {
        dao.journalOfKindBetween(KIND_MOOD, today.minusDays(MOOD_SCREEN_DAYS).toString(), today.toString())
    }.collectAsStateWithLifecycle(emptyList())

    // A separate, longer window: seven days is a mood trend, and the weather is read over the four
    // months every measured link in the app is read over.
    val weatherFrom = today.minusDays(INSIGHT_WINDOW_DAYS - 1L).toString()
    val weatherMoods by remember(today) {
        dao.journalOfKindBetween(KIND_MOOD, weatherFrom, today.toString())
    }.collectAsStateWithLifecycle(emptyList())
    val barometerDays by remember(today) {
        dao.barometerDaysBetween(weatherFrom, today.toString())
    }.collectAsStateWithLifecycle(emptyList())

    val summary = remember(entries) { moodSummary(entries.filter { it.kind == KIND_MOOD }) }
    // Off the composition thread, as the profile's patterns are: the engine walks four months of two
    // series and bootstraps two thousand resamples of them.
    val weather by produceState<InsightLink?>(null, weatherMoods, barometerDays, today) {
        value = withContext(Dispatchers.Default) { pressureMoodReading(barometerDays, weatherMoods, today) }
    }
    var status by rememberStatusLine()
    // A save that threw says so here, on the card the quick-log tiles use, until it is tapped away.
    var failure by remember { mutableStateOf<String?>(null) }
    val notSavedText = stringResource(R.string.quick_log_not_saved)
    var targetScore by rememberSaveable { mutableFloatStateOf(Mood.NEUTRAL.score.toFloat()) }
    val shownScore by animateFloatAsState(
        targetScore,
        spring(dampingRatio = 1f, stiffness = 700f),
        label = "mood transition",
    )
    val pending = Mood.fromScore(targetScore.roundToInt()) ?: Mood.NEUTRAL
    // Held by name rather than by ordinal, so a rotation does not hand back a different answer if
    // the scale is ever reordered.
    var energyName by rememberSaveable { mutableStateOf<String?>(null) }
    val energy = Energy.entries.firstOrNull { it.name == energyName }
    var saved by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // The entry the data layer refused a save over, where the week above does not show it: one
    // stamped past midnight by a clock since put back is filed under tomorrow. Its moment puts the
    // countdown up, where the button would otherwise go on doing nothing.
    var refusedOver by remember { mutableStateOf<Long?>(null) }
    val lastMoodAt = (entries.filter { it.kind == KIND_MOOD }.map { it.occurredAt } + listOfNotNull(refusedOver))
        .maxOrNull()
    val cooldownLeft = if (earlier == null) moodCooldownLeftMs(lastMoodAt, now) else 0L

    // The countdown has to tick, otherwise the picker stays greyed out until the screen is
    // reopened and looks broken rather than deliberate. It ticks until the window after the newest
    // entry has run out, so one stamped ahead of the clock shuts the scale when the clock nears it —
    // on the minutes it prints, not every second ([moodCountdownWakeMs]).
    LaunchedEffect(lastMoodAt) {
        now = System.currentTimeMillis()
        while (lastMoodAt != null && now < lastMoodAt + MOOD_COOLDOWN_MS) {
            delay(moodCountdownWakeMs(moodCooldownLeftMs(lastMoodAt, now)))
            now = System.currentTimeMillis()
        }
    }

    val asking = !saved && cooldownLeft == 0L
    // The face is the mood being given, and once it is given the last one written down.
    val latest = entries.filter { it.kind == KIND_MOOD }.maxByOrNull { it.occurredAt }?.moodScore
    val standing = if (asking || earlier != null) targetScore else latest?.toFloat() ?: targetScore
    val scene = remember(standing) { FaceScene((standing - 3f) / 2f) }
    val sub = when {
        cooldownLeft > 0L -> {
            val minutesLeft = moodPauseMinutes(cooldownLeft)
            stringResource(R.string.mood_cooldown, minutesLeft / 60, minutesLeft % 60)
        }

        else -> (earlier ?: today).format(
            java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM),
        )
    }
    val save = {
        val mood = pending
        val second = energy
        saving = true
        failure = null
        val _ = scope.launch {
            try {
                // A write that throws — a full disk, a key the Keystore will not give — is said on the
                // failure card, as the quick-log tiles say it, rather than end the process from a click
                // handler. Cancellation is the one failure that has to travel.
                runCatching {
                    val filedUnder = day.orToday()
                    val entry = moodEntry(resources, mood, second, filedUnder).moodFiledOn(filedUnder)
                    if (withContext(NonCancellable) { db.logMood(entry) }) {
                        status = moodSavedText
                        saved = true
                    } else if (earlier == null) {
                        refusedOver = dao.lastMoodNear(entry.occurredAt)
                    } else {
                        failure = notSavedText
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                    failure = notSavedText
                }
                now = System.currentTimeMillis()
            } finally {
                saving = false
            }
        }
    }

    // The ground darkens with a low mood, under the face and the finger that moves it.
    PwnSection(if (standing < LOW_MOOD) PwnGround.NIGHT else PwnGround.INDIGO) {
        Column(modifier.fillMaxSize()) {
            PwnTopBar(stringResource(R.string.mood_title), onBack, sub = sub, scene = scene, share = FACE_SHARE)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxSize().panelVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    MoodWord(Mood.fromScore(standing.roundToInt()) ?: Mood.NEUTRAL)
                    if (asking) {
                        Column {
                            MoodSlider(targetScore, shownScore, !saving, given = true) { targetScore = it }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                // The slider says the mood itself; its two ends are for the eye.
                                listOf(Mood.BAD, Mood.FUN).forEach {
                                    Text(
                                        stringResource(it.titleRes),
                                        Modifier.clearAndSetSemantics {},
                                        color = PwnMuted,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                        EnergyQuestion(energy, !saving) { energyName = it?.name }
                    }
                    MoodWeekPart(entries, summary, today)
                    weather?.let { PressureMoodPart(it) }
                    // The practice has its own screen: it asks for two minutes of attention, and the week's
                    // mood sitting beside it competes for exactly that.
                    PwnRow(
                        title = stringResource(R.string.breathing_title),
                        sub = stringResource(summary.breathingHintRes()),
                        icon = Icons.Outlined.Air,
                        rule = false,
                        onClick = onBreathing,
                    )
                }
                // Over the page, not inside its scroll, so it cannot be pushed below the fold.
                PwnActionFlash(status)
                PwnFailureFlash(failure) { failure = null }
            }
            if (asking) {
                PageFoot {
                    PwnWideButton(
                        icon = Icons.Outlined.Check,
                        label = stringResource(R.string.mood_save_action),
                        onClick = save,
                        enabled = !saving,
                    )
                }
            }
        }
    }
}

/** How much of the window the face takes. */
private const val FACE_SHARE = 0.46f

/** Below this the ground is a night's. */
private const val LOW_MOOD = 2.5f

/** The mood the face stands on, said under it, and what it feels like. */
@Composable
private fun MoodWord(mood: Mood) {
    androidx.compose.animation.Crossfade(mood, animationSpec = tween(180), label = "mood word") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(it.titleRes),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(it.descriptionRes), color = PwnMuted, textAlign = TextAlign.Center)
        }
    }
}

/** The last seven days, a face to a day, and what they come to. */
@Composable
private fun MoodWeekPart(entries: List<JournalEntry>, summary: MoodSummary, today: LocalDate) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Where the bands come from is behind the dot beside the title; the week, the verdict and
        // the figures stay on the page.
        SheetHeading(
            stringResource(R.string.mood_week_title),
            help = { Text(stringResource(R.string.mood_disclaimer)) },
        )
        MoodWeek(entries, today)
        Text(
            stringResource(
                if (summary.entries > 0 && summary.state == MoodState.NO_DATA) {
                    R.string.mood_building_trend
                } else {
                    summary.state.titleRes()
                },
            ),
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.titleLarge,
            color = if (summary.suggestBreathing) PwnWarn else PwnInk,
        )
        if (summary.state == MoodState.LOW) {
            Text(stringResource(R.string.mood_low_talk), style = MaterialTheme.typography.bodyMedium)
        }
        // Gated on the state, not the raw count: one or two entries still read NO_DATA,
        // and an average printed under "No entries yet" contradicts the headline.
        if (summary.state != MoodState.NO_DATA) {
            Text(
                stringResource(
                    R.string.mood_week_value,
                    summary.average.shown(),
                    // Rounded, as the doctor's sheet prints it: cut short, 28.9%
                    // would read "28%" under a band that begins above 28.
                    summary.wellbeingPercent.roundToInt(),
                ) + " \u00b7 " + pluralStringResource(R.plurals.mood_entries, summary.entries, summary.entries),
                color = PwnMuted,
            )
        }
    }
}

/**
 * The second question, which nobody has to answer: that it may go unanswered, and why it is asked, is
 * behind the dot beside it. Five words rather than a second slider — a slider is the shape of the
 * main question, and this one should not look like a second main question.
 */
@Composable
private fun EnergyQuestion(selected: Energy?, enabled: Boolean, onSelect: (Energy?) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SheetHeading(
            stringResource(R.string.energy_title),
            help = { Text(stringResource(R.string.energy_optional)) },
        )
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(PwnSpacing.small),
        ) {
            Energy.entries.forEach { option ->
                PwnChoiceChip(
                    selected = option == selected,
                    // Tapping the chosen one again clears it, so an answer given by accident is not a
                    // thing somebody has to leave the screen to undo.
                    onClick = { onSelect(option.takeIf { it != selected }) },
                    label = stringResource(option.titleRes),
                    enabled = enabled,
                )
            }
        }
        selected?.let {
            Text(
                stringResource(it.descriptionRes),
                Modifier.padding(top = 4.dp),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * A row of answers to one question, one of them given (or none, at [selected] -1): each a target
 * the finger's size and a radio button to a screen reader.
 *
 * The given answer is drawn as a filled pill with its word in weight, as a segmented control marks
 * its segment. Told apart by colour alone, it would be a slightly darker word among five muted
 * ones, and on the second question nothing else on the screen would name the answer given. A cell the
 * finger can find stands at least the minimum target tall, and all five match the tallest, so a
 * word that wraps does not leave its neighbours shorter.
 *
 * Five answers share a phone's width, and a longer word — the Russian "Нейтральное" — can be wider
 * than its fifth of it. It is hyphenated where it breaks rather than split between two arbitrary
 * letters. Once the longest word is wider than [ANSWER_WORD_LINES] lines of its cell — at a large
 * font size — the answers stand one under another instead, each the page's width, so that no word
 * is chopped into syllables stacked down a narrow column.
 */
@Composable
private fun AnswerRow(labels: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val style = MaterialTheme.typography.labelSmall.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Measured at the phone's own font size, in the weight a given answer is set in.
    val longestWord = remember(labels, style, density) {
        val given = style.copy(fontWeight = FontWeight.SemiBold)
        with(density) {
            labels.flatMap { it.split(' ') }.maxOf { measurer.measure(it, given).size.width }.toDp()
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val line = maxWidth / labels.size - ANSWER_INSET * 2
        if (longestWord <= line * ANSWER_WORD_LINES) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    AnswerCell(label, index == selected, enabled, style, Modifier.weight(1f).fillMaxHeight()) {
                        onSelect(index)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    AnswerCell(label, index == selected, enabled, style, Modifier.fillMaxWidth()) { onSelect(index) }
                }
            }
        }
    }
}

/** One answer of an [AnswerRow], in a row of them or a column. */
@Composable
private fun AnswerCell(
    label: String,
    chosen: Boolean,
    enabled: Boolean,
    style: TextStyle,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val pill = RoundedCornerShape(percent = 50)
    val scheme = MaterialTheme.colorScheme
    Text(
        label,
        modifier
            .heightIn(min = PwnDimensions.minimumTarget)
            .background(if (chosen) scheme.primary else Color.Transparent, pill)
            .clip(pill)
            .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = ANSWER_INSET, vertical = 6.dp)
            .wrapContentHeight(),
        textAlign = TextAlign.Center,
        style = style,
        color = if (chosen) scheme.onPrimary else PwnMuted,
        fontWeight = if (chosen) FontWeight.SemiBold else style.fontWeight,
    )
}

/** The room either side of an answer's word inside its pill. */
private val ANSWER_INSET = 4.dp

/** How many lines of its cell the longest word may fill, hyphenated once, before the answers stack. */
private const val ANSWER_WORD_LINES = 2

internal fun breathingEntry(resources: Resources, cycles: Int, seconds: Int, day: LocalDate) =
    JournalEntry(
        day = day.toString(),
        occurredAt = System.currentTimeMillis(),
        kind = KIND_BREATHING,
        title = resources.getString(R.string.breathing_title),
        calories = 0.0,
        durationMinutes = seconds / 60.0,
        breathCycles = cycles,
    )

/**
 * Four months of weather against four months of mood, as [pressureMoodReading] measures them.
 *
 * The reading is stated even when there is nothing to report, because "no link found" is the honest
 * and much more likely answer, and a card that appears only on a hit would turn coincidence into a
 * finding by never showing the misses.
 */
@Composable
private fun PressureMoodPart(link: InsightLink) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // What is compared, and that it is not a cause, is behind the dot, as the patterns keep it.
        SheetHeading(
            stringResource(R.string.pressure_mood_title),
            help = { Text(stringResource(R.string.pressure_mood_disclaimer)) },
        )
        val line = pressureMoodLine(link)
        if (line == PressureMoodLine.NEED_DAYS) {
            val missingDays = INSIGHT_GATES.minPairedDays - link.pairedDays
            Text(
                pluralStringResource(R.plurals.pressure_mood_need, missingDays, missingDays),
                color = PwnMuted,
            )
        } else {
            val found = line != PressureMoodLine.NONE
            Text(
                stringResource(
                    when (line) {
                        PressureMoodLine.HIGH_BETTER -> R.string.pressure_mood_high_better
                        PressureMoodLine.HIGH_WORSE -> R.string.pressure_mood_high_worse
                        else -> R.string.pressure_mood_none
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                // The text-weight blue, as the pattern cards' verdicts use: the fill blue is
                // too pale for a 16sp line on the card in daylight.
                color = if (found) PwnBlueInk else PwnMuted,
            )
            // The two levels in the figure the person wrote down, as the pattern cards print
            // them, in place of a coefficient: that one is read as a fact, and at this size it
            // is not one.
            link.contrast?.takeIf { found }?.let { contrast ->
                Text(
                    stringResource(
                        R.string.pressure_mood_levels,
                        contrast.highShown.shown(),
                        contrast.lowShown.shown(),
                        pluralStringResource(R.plurals.count_days, link.pairedDays, link.pairedDays),
                    ),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * The face, its word and the slider under them as the chat asks for a mood ([MoodDialReply]).
 * [given] false is a dial nobody has touched yet — the face rests where it starts, no answer is lit
 * and a screen reader hears "Not set yet" — since a face resting on Neutral is where the control
 * starts, not an answer. The face and the word are silent to a screen reader, whose slider says the
 * mood. [interactionSource] lets a host see the slider dragged, to hold a clock while a finger is on it.
 */
@Composable
internal fun MoodDial(
    target: Float,
    shown: Float,
    enabled: Boolean,
    faceHeight: Dp,
    given: Boolean,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
    onScore: (Float) -> Unit,
) {
    val mood = Mood.fromScore(target.roundToInt()) ?: Mood.NEUTRAL
    val quiet = Modifier.clearAndSetSemantics {}
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        MorphingMoodFace(shown, Modifier.fillMaxWidth().height(faceHeight).then(quiet))
        Spacer(Modifier.height(8.dp))
        androidx.compose.animation.Crossfade(mood, animationSpec = tween(180), label = "mood label") {
            Text(stringResource(it.titleRes), quiet, style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(12.dp))
        MoodSlider(target, shown, enabled, given, interactionSource, onScore)
        AnswerRow(
            labels = Mood.entries.map { stringResource(it.titleRes) },
            selected = moodDialSelected(target, given),
            enabled = enabled,
            onSelect = { onScore(Mood.entries[it].score.toFloat()) },
        )
        androidx.compose.animation.Crossfade(mood, animationSpec = tween(180), label = "mood description") {
            Text(
                stringResource(it.descriptionRes),
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                textAlign = TextAlign.Center,
                color = PwnMuted,
            )
        }
    }
}

/**
 * The slider a mood is given on: it runs smoothly under the finger, the face with it, and settles on
 * the nearest of the five when let go. [given] false is one nobody has touched yet.
 */
@Composable
private fun MoodSlider(
    target: Float,
    shown: Float,
    enabled: Boolean,
    given: Boolean,
    interactionSource: MutableInteractionSource? = null,
    onScore: (Float) -> Unit,
) {
    val moodName = stringResource((Mood.fromScore(target.roundToInt()) ?: Mood.NEUTRAL).titleRes)
    val unset = stringResource(R.string.pain_nrs_unset)
    // The value the last drag or tap left, read when it ends. [target] is the one the last
    // composition saw, and a tap sets the value and ends it in the same frame.
    var moved by remember { mutableFloatStateOf(target) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    PwnSlider(
        state = rememberSyncedSliderState(shown, 1f..5f),
        onValueChange = {
            moved = it
            onScore(it)
        },
        onValueChangeFinished = { onScore(moved.roundToInt().toFloat()) },
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = Modifier
            .onPreviewKeyEvent { event ->
                // The slider's own keys move it by a sliver that the release then rounds straight
                // back, so an arrow key could never leave the mood it was on. Here they step a
                // whole mood instead.
                val step = if (enabled) moodKeyStep(event.key, rtl) else 0
                if (step != 0 && event.type == KeyEventType.KeyDown) {
                    onScore((target.roundToInt() + step).coerceIn(1, Mood.entries.size).toFloat())
                }
                step != 0
            }
            .semantics {
                stateDescription = moodDialState(given, moodName, unset)
                // Whole moods to a screen reader too: its swipes and volume keys would move the
                // slider a fraction of a mood, which the rounding would undo. Set outside the slider,
                // these stand over the slider's own.
                progressBarRangeInfo = ProgressBarRangeInfo(
                    target.roundToInt().toFloat(),
                    1f..Mood.entries.size.toFloat(),
                    steps = Mood.entries.size - 2,
                )
                if (enabled) {
                    setProgress { value ->
                        onScore(value.roundToInt().coerceIn(1, Mood.entries.size).toFloat())
                        true
                    }
                }
            },
    )
}

/** The answer lit on a dial at [target]: the mood under it once [given], none before (-1). */
internal fun moodDialSelected(target: Float, given: Boolean): Int =
    if (given) Mood.entries.indexOf(Mood.fromScore(target.roundToInt()) ?: Mood.NEUTRAL) else -1

/** What a screen reader hears of the dial: the mood once [given], else that it is not set yet ([unset]). */
internal fun moodDialState(given: Boolean, moodName: String, unset: String): String = if (given) moodName else unset

/** How many moods a key moves the slider: up, and forward in the reading direction, is better. */
private fun moodKeyStep(key: Key, rtl: Boolean): Int = when (key) {
    Key.DirectionUp, Key.PageUp -> 1
    Key.DirectionDown, Key.PageDown -> -1
    Key.DirectionRight -> if (rtl) -1 else 1
    Key.DirectionLeft -> if (rtl) 1 else -1
    else -> 0
}

@Composable
private fun MoodWeek(entries: List<JournalEntry>, today: LocalDate) {
    // Read off the composition rather than Locale.getDefault(), which a recomposition does not see:
    // the strip's seven initials are the one thing here that a language change has to redraw.
    val locale = LocalResources.current.configuration.locales[0]
    val byDay = entries.filter { it.kind == KIND_MOOD && Mood.fromScore(it.moodScore) != null }.groupBy { it.day }
    val none = stringResource(R.string.common_none)
    val dayName = remember(locale) { DateFormat.getInstanceForSkeleton("EEEEMMMMd", locale) }
    val zone = rememberZone()
    Row(Modifier.fillMaxWidth()) {
        for (offset in MOOD_SCREEN_DAYS downTo 0L) {
            val day = today.minusDays(offset)
            val scores = byDay[day.toString()].orEmpty().mapNotNull { it.moodScore }
            val mood = if (scores.isEmpty()) null else Mood.fromScore(scores.average().roundToInt())
            val moodName = mood?.let { stringResource(it.titleRes) }
            // One stop a day, named in full: the narrow initials repeat within a week, and a day with
            // nothing logged would be read out as its dash.
            val date = dayName.format(Date.from(day.atStartOfDay(zone).toInstant()))
            val spoken = "$date, ${moodName ?: none}"
            Column(
                Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                    if (mood == null) {
                        Text("—", color = PwnMuted)
                    } else {
                        MorphingMoodFace(mood.score.toFloat(), Modifier.size(36.dp))
                    }
                }
                Text(
                    day.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = PwnMuted,
                )
                Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall, color = PwnMuted)
            }
        }
    }
}

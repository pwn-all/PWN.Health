package com.pwnall.health

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconToggleButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What the blood work says, as opposed to where it is typed in.
 *
 * Reading a panel and entering one are two different visits: a person copies a sheet across once
 * and then comes back to this page for months afterwards to see whether a figure is moving. On one
 * screen, the form — twenty-odd fields behind seven folds — would stand between the results and
 * everything under them, so the form has a page of its own, reached from the plus in the title and
 * the button at the foot. This page is a drop filled with the share of the results that are inside
 * their range, a row per marker under it, and the bell that says a result landed outside; a marker's
 * own page holds its line, its range and what was drawn before.
 */
@Composable
fun LabResultsScreen(modifier: Modifier, profile: UserProfile, onBack: () -> Unit, onAdd: () -> Unit) {
    val context = LocalContext.current
    val dao = remember(context) { StepsDb.get(context).dao() }
    val today = rememberToday()
    val currentYear = today.year
    val imperial = profile.imperial
    var hiddenTopics by remember { mutableStateOf(AdviceLog.hidden(context)) }
    // Read off the main thread: any write anywhere in the app re-emits
    // the whole journal, and parsing every payload in composition is not free at a few thousand rows.
    val body = LocalCycleBody.current
    val labs by remember(profile, today, hiddenTopics, body) {
        combine(
            dao.journalBetween(labWindowStart(today), "9999-12-31"),
            dao.daysSince(today.minusDays(ACTIVITY_WINDOW_DAYS - 1L).toString()),
        ) { journal, days ->
            val history = labHistory(journal, profile)
            val readings = history.values.mapNotNull(List<LabReading>::lastOrNull)
            LabResultsView(
                history = history,
                journal = journal,
                readings = readings,
                notices = labNotices(history),
                advice = labsSectionAdvice(readings, journal, days, profile, currentYear, today, body)
                    .filter { it.topic.name !in hiddenTopics },
                egfrNotCalculated = egfrNotCalculated(history),
                sheets = journal.filter { it.kind == KIND_LABS }
                    .sortedByDescending(JournalEntry::occurredAt)
                    .flatMap { entry -> medicalAttachments(entry.labAttachments()).map { entry.day to it } },
                panels = journal.sortedByDescending(JournalEntry::occurredAt).mapNotNull { entry ->
                    entry.allergyPanel().takeIf(List<AllergenResult>::isNotEmpty)?.let { entry.day to it }
                },
            )
        }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(LabResultsView())

    // Held rather than read on every frame: pulling the shade down writes the row it was pulled on,
    // and the dot has to go out on that write rather than on the next trip through this screen.
    var seenUntil by remember { mutableLongStateOf(LabNoticeLog.seenUntil(context)) }
    var shade by rememberSaveable { mutableStateOf(false) }
    // By name, so a rotation — the chart's own sideways view included — comes back to the same marker.
    var openMarker by rememberSaveable { mutableStateOf<String?>(null) }
    var library by rememberSaveable { mutableStateOf(false) }
    val unread = unreadLabNotices(labs.notices, seenUntil)

    val marker = LabMarker.entries.firstOrNull { it.name == openMarker }
    val series = marker?.let { labs.history[it] }.orEmpty()
    // The list stays where it was read to while a page opened from it stands in its place.
    val pages = rememberSaveableStateHolder()
    when {
        library -> PwnSheetPage(onClose = { library = false }, modifier = modifier) {
            LabLibraryPage { library = false }
        }

        marker != null && series.isNotEmpty() -> PwnSheetPage(onClose = { openMarker = null }, modifier = modifier) {
            LabMarkerPage(marker, series, profile.sex, imperial, labs.journal) { openMarker = null }
        }

        else -> pages.SaveableStateProvider("list") {
            Box(modifier.fillMaxSize()) {
                // While the notice shade is down the page behind it is scenery for a screen reader.
                Column(Modifier.fillMaxSize().then(if (shade) Modifier.clearAndSetSemantics { } else Modifier)) {
                    LabResultsBar(labs, unread > 0, onBack, onAdd) {
                        shade = true
                        // The row the shade is about to show, not the clock: the mark is compared against
                        // journal row ids, and a wall-clock time is a number so large it would read as
                        // "everything, for ever" and put the dot out permanently.
                        val mark = labNoticeMark(labs.notices)
                        LabNoticeLog.markSeen(context, mark)
                        seenUntil = maxOf(seenUntil, mark)
                    }
                    LabResultsList(
                        labs = labs,
                        profile = profile,
                        ageNow = ageOn(today.toString(), profile.birthDate),
                        onOpen = { openMarker = it.name },
                        onHidden = { hiddenTopics = AdviceLog.hidden(context) },
                        onLibrary = { library = true },
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onAdd,
                        // A floor rather than a height, so a label that wraps at a large text size
                        // makes the button taller instead of being cut off.
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 8.dp, bottom = 12.dp + LocalBottomBarInset.current)
                            .heightIn(min = PwnDimensions.mediumButtonHeight),
                    ) { Text(stringResource(R.string.labs_add_title)) }
                }
                LabNoticeShade(labs.notices, profile.sex, imperial, shade) { shade = false }
            }
        }
    }
}

/** The title, the way to add a sheet, the bell, and the drop: as full as the results are inside their ranges. */
@Composable
private fun LabResultsBar(
    labs: LabResultsView,
    unread: Boolean,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onNotices: () -> Unit,
) {
    val tally = labBandTally(labs.readings)
    val latest = labs.readings.maxOfOrNull(LabReading::day)
    PwnTopBar(
        title = stringResource(R.string.labs_title),
        onBack = onBack,
        sub = latest?.let { stringResource(R.string.labs_latest, labDayText(it)) }
            ?: stringResource(R.string.labs_empty),
        scene = VesselScene(Vessel.DROP, if (tally.graded == 0) 0f else tally.inside.toFloat() / tally.graded),
    ) {
        NoticeBell(
            unread = unread,
            contentDescription = stringResource(
                if (unread) R.string.labs_notices_unread else R.string.labs_notices_open,
            ),
            onOpen = onNotices,
        )
        IconButton(onClick = onAdd) { Icon(Icons.Outlined.Add, stringResource(R.string.labs_add_title)) }
    }
}

/** Everything under the drop: the count, a row per marker, and what else the page keeps. */
@Composable
private fun LabResultsList(
    labs: LabResultsView,
    profile: UserProfile,
    ageNow: Int,
    onOpen: (LabMarker) -> Unit,
    onHidden: () -> Unit,
    onLibrary: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.fillMaxWidth()
            .panelVerticalScroll(rememberScrollState())
            // The tint under every other row runs a little past the text, so the rows bring the rest.
            .padding(horizontal = PAGE_SIDE - ROW_SIDE),
    ) {
        if (labs.history.isEmpty()) {
            // An ultrasound or an MRI is no figure, but it is a result: kept alone, it is
            // the shelf of sheets that stands where the empty line would.
            if (labs.sheets.isEmpty() && labs.panels.isEmpty()) {
                Text(
                    stringResource(R.string.labs_subtitle),
                    Modifier.padding(horizontal = ROW_SIDE, vertical = 12.dp),
                    color = PwnMuted,
                )
            }
        } else {
            LabCountRow(labBandTally(labs.readings), ageNow)
            // What fell outside of its range first: that is what the page is opened for.
            val rows = labs.history.entries.sortedByDescending { it.value.last().outside }
            rows.forEachIndexed { index, (marker, readings) ->
                key(marker) {
                    LabMarkerRow(marker, readings, profile.sex, profile.imperial, tinted = index % 2 == 1) {
                        onOpen(marker)
                    }
                }
            }
        }
        Column(
            Modifier.padding(horizontal = ROW_SIDE).padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (labs.egfrNotCalculated) {
                Text(
                    stringResource(R.string.labs_egfr_pediatric),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Under the figures rather than over them: the rows are what the page is
            // for, and three paragraphs of advice standing in front of them is a wall to
            // scroll past on every visit.
            labs.advice.forEach { one -> AdviceCard(one) { onHidden() } }
            AllergyPanelsCard(labs.panels)
            SavedLabSheets(labs.sheets)
            // The way into the reference reading, and the only way: it is never opened by
            // a result, because a page of what-happens-next triggered by somebody's own
            // figure is a different kind of software from this one. See [LAB_LIBRARY].
            PwnRow(
                title = stringResource(R.string.lab_library_open),
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                rule = false,
                onClick = onLibrary,
            )
            DataNoteLink(R.string.labs_disclaimer)
        }
    }
}

/** What the page draws, built away from the main thread and swapped in as one piece. */
private data class LabResultsView(
    val history: Map<LabMarker, List<LabReading>> = emptyMap(),
    /** The rows the readings came out of, which is also the diary the cards describe a draw by. */
    val journal: List<JournalEntry> = emptyList(),
    val readings: List<LabReading> = emptyList(),
    val notices: List<LabReading> = emptyList(),
    val advice: List<Advice> = emptyList(),
    val egfrNotCalculated: Boolean = false,
    val sheets: List<Pair<String, MedicalAttachment>> = emptyList(),
    /** Every allergy panel saved, newest first, by the day it was drawn. */
    val panels: List<Pair<String, List<AllergenResult>>> = emptyList(),
)

/**
 * How many of the results are inside their ranges, and the age they were read at.
 *
 * Over the readings that had a band, not over all of them: an insulin drawn after breakfast
 * passes nothing. With none graded at all — a urinalysis on its own — there is nothing to count,
 * and "0 of 0" would be a pass for figures nobody had judged.
 */
@Composable
private fun LabCountRow(tally: LabBandTally, ageNow: Int) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (tally.graded == 0) {
                stringResource(R.string.labs_norm_status)
            } else {
                pluralStringResource(R.plurals.labs_in_band, tally.inside, tally.inside, tally.graded)
            },
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            stringResource(R.string.labs_age, pluralStringResource(R.plurals.labs_years, ageNow, ageNow)),
            color = PwnMuted,
            style = MaterialTheme.typography.bodyMedium,
        )
        // Why the ranges move with age, behind the circle beside the age it is about.
        HelpDot(stringResource(R.string.labs_age_note_title)) {
            Text(stringResource(R.string.labs_age_note_body))
            Text(stringResource(R.string.labs_results_subtitle))
        }
    }
}

/**
 * One marker: its name and last figure, where that figure stands in the usual range, and what it
 * comes to in words. The whole row opens the marker's page.
 */
@Composable
private fun LabMarkerRow(
    marker: LabMarker,
    readings: List<LabReading>,
    sex: String,
    imperial: Boolean,
    tinted: Boolean,
    onOpen: () -> Unit,
) {
    val newest = readings.last()
    val band = marker.bandFor(sex, newest.ageYears, newest.fasting)
    val places = remember(readings, sex, imperial) { marker.printPlaces(readings, sex, imperial) }
    val fill = if (tinted) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(PwnCorners.extraLarge))
            .background(fill)
            // Named, so a screen reader says what the tap on the row does rather than a bare "activate".
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.m3_labs_open_chart),
                onClick = onOpen,
            )
            .padding(horizontal = ROW_SIDE, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(marker.titleRes),
                Modifier.weight(1f).alignByBaseline(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            val type = MaterialTheme.typography.titleMedium
            LabFigure(marker, newest, sex, imperial, places, type, Modifier.alignByBaseline())
        }
        band?.let { labStrip(it, newest) }?.let { (low, high, at) -> PwnRangeStrip(low, high, at) }
        LabVerdict(newest, band)
    }
}

/** A reading's figure with its unit, the unit a step quieter. */
@Composable
private fun LabFigure(
    marker: LabMarker,
    reading: LabReading,
    sex: String,
    imperial: Boolean,
    places: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    // A pH or a specific gravity has no unit, and a dash beside it would read as one.
    val unit = if (marker.unitless) null else stringResource(marker.unitLabelRes(imperial))
    val quiet = SpanStyle(
        color = PwnMuted,
        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
        fontWeight = FontWeight.Normal,
    )
    Text(
        buildAnnotatedString {
            append(shownFigure(marker.printed(reading, sex, imperial, places)))
            unit?.let { withStyle(quiet) { append("\u00A0$it") } }
        },
        modifier,
        style = style,
        fontWeight = FontWeight.Bold,
    )
}

/**
 * Where the reading fell, in the words the exported report uses, and when it was drawn. Outside of
 * the range the words take the warning's colour; inside they take none, since most markers have one
 * edge and "not above" is half a statement, never painted as a pass.
 */
@Composable
private fun LabVerdict(reading: LabReading, band: LabBand?, modifier: Modifier = Modifier) {
    val verdict = reading.status.reportVerdictRes(band)?.let { stringResource(it) }
    Text(
        listOfNotNull(verdict, reading.fastingRes?.let { stringResource(it) }, labDayText(reading.day))
            .joinToString(" · "),
        modifier,
        color = if (reading.outside) MaterialTheme.colorScheme.error else PwnMuted,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/**
 * Where [reading] stands on a strip that holds its [band] with some room around it: the ends of the
 * range and the reading, each a share of the strip. A range with one edge runs to the strip's own
 * end on the other side. Null where the band has no edge at all.
 */
internal fun labStrip(band: LabBand, reading: LabReading): Triple<Float, Float, Float>? {
    val low = band.low ?: band.veryLow
    val high = band.high ?: band.veryHigh
    val value = reading.value
    if (low == null && high == null) return null
    val from = if (low != null && high != null) max(0.0, minOf(low - (high - low) * STRIP_AIR, value)) else 0.0
    val to = if (high != null) maxOf(high * STRIP_TOP, value * 1.05) else max(value, low ?: value) * 1.35
    if (to <= from) return null
    fun share(at: Double) = ((at - from) / (to - from)).toFloat().coerceIn(0f, 1f)
    val bottom = low?.let(::share) ?: 0f
    val top = high?.let(::share) ?: 1f
    return Triple(bottom, top, reading.status.placed(share(value), bottom, top))
}

/** An edge itself can be the first value outside, and the point has to stand where the words say. */
private fun LabStatus?.placed(at: Float, bottom: Float, top: Float): Float = when (this) {
    LabStatus.ABOVE, LabStatus.FAR_ABOVE -> max(at, top + STRIP_STEP)
    LabStatus.BELOW, LabStatus.FAR_BELOW -> minOf(at, bottom - STRIP_STEP)
    else -> at.coerceIn(bottom, top)
}

/**
 * One marker's own page: its line on the field with the range behind it, the reading chosen on it,
 * the same line against its dates, the range it is read against, and every reading before it.
 */
@Composable
private fun LabMarkerPage(
    marker: LabMarker,
    readings: List<LabReading>,
    sex: String,
    imperial: Boolean,
    journal: List<JournalEntry>,
    onClose: () -> Unit,
) {
    // The last ones, as many as the field marks each by a dot: a year of a sensor's readings is a
    // hundred thousand of them, and the chart that opens out has room for all.
    val shown = remember(readings) { readings.takeLast(FIELD_READINGS) }
    // By its moment, so a turn of the phone keeps the reading that was picked.
    var pickedAt by rememberSaveable { mutableLongStateOf(shown.last().occurredAt) }
    val picked = shown.indexOfLast { it.occurredAt == pickedAt }.takeIf { it >= 0 } ?: shown.lastIndex
    val chosen = shown[picked]
    val newest = readings.last()
    val band = marker.bandFor(sex, newest.ageYears, newest.fasting)
    // One precision for the figure, the band and the chart under them, so none of them is rounded
    // across an edge another prints — see [printPlaces].
    val places = remember(readings, sex, imperial) { marker.printPlaces(readings, sex, imperial) }
    val chosenBand = marker.bandFor(sex, chosen.ageYears, chosen.fasting)
    val verdict = chosen.status.reportVerdictRes(chosenBand)?.let { stringResource(it) }
    var full by rememberSaveable { mutableStateOf(false) }
    val at = remember(shown) { labFieldPlaces(shown.map(LabReading::occurredAt)) }
    val scene = remember(marker, shown, picked, imperial, band) { labTrail(marker, shown, picked, at, band, imperial) }
    val spoken = stringResource(
        R.string.labs_notice_line,
        shownFigure(marker.printed(chosen, sex, imperial, places)),
        if (marker.unitless) "" else stringResource(marker.unitLabelRes(imperial)),
        listOfNotNull(verdict, labDayText(chosen.day)).joinToString(),
    )

    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            title = stringResource(marker.titleRes),
            onBack = onClose,
            sub = verdict,
            scene = scene,
            share = MARKER_SHARE,
            over = {
                if (shown.size > 1) {
                    TrailFinger(at, picked, "${stringResource(marker.titleRes)}: $spoken") {
                        pickedAt = shown[it].occurredAt
                    }
                }
            },
        ) {
            IconButton(onClick = { full = true }) {
                Icon(Icons.Outlined.Fullscreen, stringResource(R.string.m3_labs_open_chart))
            }
        }
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .panelVerticalScroll(rememberScrollState())
                .padding(horizontal = PAGE_SIDE - ROW_SIDE)
                .padding(bottom = 16.dp),
        ) {
            Column(Modifier.padding(horizontal = ROW_SIDE), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LabVerdict(chosen, chosenBand, Modifier.weight(1f).alignByBaseline())
                    LabFigure(
                        marker,
                        chosen,
                        sex,
                        imperial,
                        places,
                        MaterialTheme.typography.headlineMedium,
                        Modifier.alignByBaseline(),
                    )
                }
                val bounds = remember(readings) { labChartBounds(readings.map(LabReading::occurredAt)) }
                LabSeriesChart(
                    marker = marker,
                    readings = readings,
                    band = band,
                    sex = sex,
                    imperial = imperial,
                    places = places,
                    window = remember(bounds) { LabChartWindow(bounds.startMs, bounds.endMs) },
                    chosen = chosen,
                    modifier = Modifier.fillMaxWidth().height(PAGE_CHART_HEIGHT),
                )
                LabRangeRows(marker, newest, band, imperial, places)
                LabDietNote(marker, readings, journal)
            }
            LabSectionHead(stringResource(R.string.measurement_history), wholeNumber(readings.size))
            shown.indices.reversed().forEach { index ->
                val reading = shown[index]
                val tinted = (shown.lastIndex - index) % 2 == 1
                LabReadingRow(marker, reading, sex, imperial, places, index == picked, tinted) {
                    pickedAt = reading.occurredAt
                }
            }
            Column(Modifier.padding(horizontal = ROW_SIDE)) { DataNoteLink(R.string.labs_disclaimer) }
        }
    }

    if (full) LabChartPage(marker, readings, sex, imperial) { full = false }
}

/** A figure in the reader's own digits, for a count beside a heading. */
@Composable
private fun wholeNumber(count: Int): String = wholeNumber(count.toDouble(), LocalLocale.current.platformLocale)

/** A section's name inside the page's rows, with its count at the end. */
@Composable
private fun LabSectionHead(title: String, count: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE).padding(top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(count, color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The range the marker is read against, or why it has none, and the laboratory's own beside it. */
@Composable
private fun LabRangeRows(marker: LabMarker, newest: LabReading, band: LabBand?, imperial: Boolean, places: Int) {
    val unit = if (marker.unitless) "" else "\u00A0" + stringResource(marker.unitLabelRes(imperial))
    val figure: @Composable RowScope.(String) -> Unit = {
        Text(
            it,
            Modifier.widthIn(max = RANGE_WIDTH),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.End,
        )
    }
    // Which band the figure was read against, since that is the one thing about it a reader cannot
    // work out from the numbers. A marker with no band says why: insulin is graded by nothing, and a
    // child's figure is not held to an adult band.
    PwnRow(
        title = stringResource(R.string.labs_typical_range),
        sub = listOfNotNull(
            stringResource(marker.withoutBandRes).takeIf { band == null },
            marker.bandSourceRes?.takeIf { band != null }?.let { stringResource(it) },
            stringResource(
                R.string.labs_age,
                pluralStringResource(R.plurals.labs_years, newest.ageYears, newest.ageYears),
            ),
        ).joinToString("\n"),
        trailing = band?.let { { figure(bandText(marker, it, imperial, places) + unit) } },
    )
    // The laboratory's own range under the app's band, where the sheet printed one and it
    // was typed in: the two can disagree, and which of them a reading is outside is the
    // thing worth seeing.
    newest.reported?.let { reported ->
        PwnRow(
            title = stringResource(R.string.labs_reported_range),
            trailing = { figure(reportedText(marker, reported, imperial, places) + unit) },
        )
    }
}

/** One reading of the page's list: a tap puts it on the line above. */
@Composable
@Suppress("LongParameterList")
private fun LabReadingRow(
    marker: LabMarker,
    reading: LabReading,
    sex: String,
    imperial: Boolean,
    places: Int,
    selected: Boolean,
    tinted: Boolean,
    onPick: () -> Unit,
) {
    val fill = if (tinted) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(PwnCorners.largeIncreased))
            .background(fill)
            .selectable(selected, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = 56.dp)
            .padding(horizontal = ROW_SIDE, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dot = if (selected) PwnSun else MaterialTheme.colorScheme.outlineVariant
        Box(Modifier.size(12.dp).background(dot, CircleShape))
        LabVerdict(reading, marker.bandFor(sex, reading.ageYears, reading.fasting), Modifier.weight(1f))
        LabFigure(marker, reading, sex, imperial, places, MaterialTheme.typography.titleMedium)
    }
}

/** Where along the line each of the moments stands, 0 to 1: by its date, and in the middle when it is alone. */
internal fun labFieldPlaces(moments: List<Long>): List<Float> {
    val first = moments.first()
    val span = moments.last() - first
    return moments.map { if (span == 0L) 0.5f else ((it - first).toDouble() / span).toFloat() }
}

/** The [readings] as the field draws them, on the profile's scale, with the band they all share. */
private fun labTrail(
    marker: LabMarker,
    readings: List<LabReading>,
    picked: Int,
    places: List<Float>,
    band: LabBand?,
    imperial: Boolean,
): DotScene {
    val values = readings.map { marker.onScale(it.value, imperial) }
    val low = (band?.low ?: band?.veryLow)?.let { marker.onScale(it, imperial) }
    val high = (band?.high ?: band?.veryHigh)?.let { marker.onScale(it, imperial) }
    val (floor, ceiling) = labValueScale(values, low, high)
    // A range with one edge is drawn to the end of the room on its other side.
    val strip = if (low == null && high == null) {
        null
    } else {
        (low ?: floor).toFloat()..(high ?: ceiling).toFloat()
    }
    return TrailScene(
        key = marker.name,
        values = values.map(Double::toFloat),
        low = floor.toFloat(),
        high = ceiling.toFloat(),
        chosen = picked,
        band = strip,
        places = places,
    )
}

/**
 * The finger over a [TrailScene]: a tap or a sideways drag picks the reading nearest to it, and a
 * screen reader steps through them as through a slider's stops, hearing [spoken].
 */
@Composable
private fun BoxScope.TrailFinger(places: List<Float>, selected: Int, spoken: String, onSelected: (Int) -> Unit) {
    val pick by rememberUpdatedState(onSelected)
    Box(
        Modifier.matchParentSize()
            .semantics {
                contentDescription = spoken
                progressBarRangeInfo =
                    ProgressBarRangeInfo(selected.toFloat(), 0f..places.lastIndex.toFloat(), places.size - 2)
                setProgress { to ->
                    pick(to.roundToInt().coerceIn(places.indices))
                    true
                }
            }
            .pointerInput(places) {
                fun at(x: Float): Int {
                    val side = TRAIL_SIDE.toPx()
                    val share = (x - side) / (size.width - 2 * side)
                    return places.indices.minBy { abs(places[it] - share) }
                }
                pickAcross { pick(at(it)) }
            },
    )
}

/**
 * What the diary held in the stretch of time this marker was formed over.
 *
 * Anchored on the draw rather than on today, and offered for the newest reading that fell outside
 * its band *whenever that was* — the case this is for is a panel from three years ago, which every
 * other food rule in the app is blind to.
 *
 * The figures are printed on the card; what they cannot say — that food written down beside a
 * result is not its cause — stands behind the question mark beside their heading, as every
 * explanation in the app does.
 */
@Composable
private fun LabDietNote(marker: LabMarker, readings: List<LabReading>, journal: List<JournalEntry>) {
    val outside = remember(readings) { readings.lastOrNull(LabReading::outside) } ?: return
    val window by produceState<LabDietWindowResult?>(null, marker, outside.entryId, journal) {
        value = withContext(Dispatchers.Default) { foodBeforeDraw(journal, outside) }
    }
    val found = window ?: return
    val days = pluralStringResource(R.plurals.count_days, found.windowDays, found.windowDays)
    val logged = pluralStringResource(R.plurals.count_days, found.daysLogged, found.daysLogged)
    val drawn = labDayText(outside.day)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val title = stringResource(R.string.labs_diet_title, days, drawn)
        if (found.enough) {
            HelpTitle(title, style = MaterialTheme.typography.labelLarge) {
                Text(stringResource(R.string.labs_diet_note))
            }
        } else {
            Text(title, style = MaterialTheme.typography.labelLarge)
        }
        if (!found.enough) {
            // A refusal, written as one. No partial average, no estimate from six days, and no
            // nudge to fill the gap in afterwards: a backfilled meal carries a midday timestamp
            // and retrospective entry runs high.
            Text(
                stringResource(R.string.labs_diet_thin, logged, days),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            return@Column
        }
        Text(
            stringResource(R.string.labs_diet_logged, logged),
            color = PwnMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        if (found.readings.isEmpty()) {
            Text(
                stringResource(R.string.report_lab_context_food_no_columns),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        found.readings.forEach { reading ->
            val counted = pluralStringResource(R.plurals.count_days, reading.days, reading.days)
            val line = stringResource(
                R.string.labs_diet_line,
                stringResource(reading.labelRes) + " ($counted)".takeIf { reading.days < found.daysLogged }.orEmpty(),
                stringResource(R.string.dish_build_grams, reading.meanPerDay.shown()),
            )
            val usual = reading.usualPerDay
                ?.let {
                    stringResource(R.string.labs_diet_usual, stringResource(R.string.dish_build_grams, it.shown()))
                }
            val reference = reading.referenceG?.let {
                stringResource(R.string.labs_diet_reference, stringResource(R.string.dish_build_grams, it.shown()))
            }
            Text(
                listOfNotNull(line, usual, reference).joinToString(" "),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * The reference articles, one per panel, on a page of their own.
 *
 * Nothing on it is generated and nothing on it knows what the reader's own results were. That is
 * the point of it existing as a page rather than as a card under a figure — see [LAB_LIBRARY].
 */
@Composable
private fun LabLibraryPage(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PwnTopBar(stringResource(R.string.lab_library_title), onBack, scene = PaperScene(7), share = LIBRARY_SHARE)
        Column(
            Modifier.fillMaxSize()
                .panelVerticalScroll(rememberScrollState())
                .padding(horizontal = PAGE_SIDE)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.lab_library_intro), color = PwnMuted)
            LAB_LIBRARY.forEach { article ->
                Text(
                    stringResource(article.panel.titleRes),
                    Modifier.padding(top = 16.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(stringResource(article.bodyRes))
                Text(
                    stringResource(article.sourceRes),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The blood work's own notices, in the shade every screen shares. */
@Composable
private fun LabNoticeShade(
    notices: List<LabReading>,
    sex: String,
    imperial: Boolean,
    visible: Boolean,
    onHide: () -> Unit,
) {
    NoticeShade(visible, stringResource(R.string.labs_notices_title), onHide) {
        if (notices.isEmpty()) {
            Text(stringResource(R.string.labs_notices_empty), color = PwnMuted)
        } else {
            notices.take(LAB_NOTICE_LIMIT).forEach { LabNoticeRow(it, sex, imperial) }
        }
    }
}

/** One notice: which marker, what it read, which side of the band it fell, and when it was drawn. */
@Composable
private fun LabNoticeRow(reading: LabReading, sex: String, imperial: Boolean) {
    val band = reading.marker.bandFor(sex, reading.ageYears, reading.fasting)
    val verdict = reading.status.reportVerdictRes(band)?.let { stringResource(it) }.orEmpty()
    val resources = LocalResources.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.padding(top = 6.dp)
                .size(NOTICE_DOT)
                .clearAndSetSemantics { }
                .background(PwnBleed, CircleShape),
        )
        Column(Modifier.weight(1f)) {
            Text(stringResource(reading.marker.titleRes), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(
                    R.string.labs_notice_line,
                    shownFigure(
                        reading.marker.printed(
                            reading,
                            sex,
                            imperial,
                            reading.marker.printPlaces(listOf(reading), sex, imperial),
                        ),
                    ),
                    resources.getString(reading.marker.unitLabelRes(imperial)),
                    verdict,
                ),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(labDayText(reading.day), color = PwnMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun chartWindowSaver(bounds: LabChartBounds) = listSaver<LabChartWindow, Long>(
    save = { listOf(it.startMs, it.endMs) },
    restore = { (start, end) -> labChartWindow(bounds, end - start, (start + end) / 2L) },
)

/**
 * One marker's whole record, filling the screen.
 *
 * A chart is read along its time axis, and the long side of the phone is the one worth spending on
 * it — so the page offers to turn sideways, and gives the orientation back on the way out. Offered
 * rather than imposed: turning every phone the moment a chart opened would override a rotation lock
 * and a phone standing upright in a holder, and the chart reads in either direction. From Android 16 a
 * large screen ignores the request, and there the offer is not made ([labChartTurns]).
 *
 * A window of its own rather than a panel: "full screen" is the point, and a panel inside the page
 * that opened it can only ever be as big as that page.
 */
@Composable
private fun LabChartPage(
    marker: LabMarker,
    readings: List<LabReading>,
    sex: String,
    imperial: Boolean,
    onClose: () -> Unit,
) {
    val newest = readings.last()
    val band = marker.bandFor(sex, newest.ageYears, newest.fasting)
    val places = remember(readings, sex, imperial) { marker.printPlaces(readings, sex, imperial) }
    val bounds = remember(readings) { labChartBounds(readings.map(LabReading::occurredAt)) }
    // Kept past the turn this page itself offers, held inside the record as it stands now.
    var window by rememberSaveable(bounds, stateSaver = chartWindowSaver(bounds)) {
        mutableStateOf(labChartOpening(bounds))
    }
    var width by remember { mutableIntStateOf(1) }
    var sideways by rememberSaveable { mutableStateOf(false) }
    val turns = labChartTurns(Build.VERSION.SDK_INT, LocalConfiguration.current.smallestScreenWidthDp)
    val title = stringResource(marker.titleRes)
    val line = if (marker.unitless) {
        stringResource(
            R.string.labs_notice_line_bare,
            shownFigure(marker.printed(newest, sex, imperial, places)),
            labDayText(newest.day),
        )
    } else {
        stringResource(
            R.string.labs_notice_line,
            shownFigure(marker.printed(newest, sex, imperial, places)),
            stringResource(marker.unitLabelRes(imperial)),
            labDayText(newest.day),
        )
    }
    val properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    Dialog(onDismissRequest = onClose, properties = properties) {
        SidewaysWhileAsked(sideways)
        PwnWindow(LocalPwnGround.current) {
            // A window of its own, so it is announced by its name as it opens.
            Column(Modifier.fillMaxSize().semantics { paneTitle = title }) {
                PwnTopBar(title, onClose, sub = line) {
                    if (turns) {
                        // Filled while it holds the phone sideways, outlined while it does not.
                        OutlinedIconToggleButton(checked = sideways, onCheckedChange = { sideways = it }) {
                            Icon(Icons.Outlined.ScreenRotation, stringResource(R.string.m3_labs_chart_sideways))
                        }
                    }
                }
                LabSeriesChart(
                    marker = marker,
                    readings = readings,
                    band = band,
                    sex = sex,
                    imperial = imperial,
                    places = places,
                    window = window,
                    detailed = true,
                    modifier = Modifier.weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .onSizeChanged { width = it.width.coerceAtLeast(1) }
                        .pointerInput(bounds, width) {
                            // Measured against the whole page rather than the plot inside it: the
                            // figures up the side take a few per cent of the width, so the point
                            // held under a pinch drifts by that much. Naming the plot out here
                            // would mean measuring the axis twice, once to draw and once to touch.
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val focus = centroid.x / width
                                val moved = -(pan.x / width) * window.spanMs
                                val zoomed = labChartZoom(bounds, window, zoom, focus)
                                window = labChartPan(bounds, zoomed, moved.toLong())
                            }
                        },
                )
                LabChartControls(bounds, window) { window = it }
            }
        }
    }
}

/**
 * The chart's window moved by buttons as well as by fingers: earlier, further out, nearer in, later.
 *
 * A pinch takes two fingers and a pan a drag, and neither is open to a keyboard, a switch or a screen
 * reader — the page opens on the latest year, so without these the readings before it could not be
 * reached at all. Each button is off where its move would change nothing. Laid out left to right in
 * every language, because the time axis above them is drawn that way.
 */
@Composable
private fun LabChartControls(bounds: LabChartBounds, window: LabChartWindow, onWindow: (LabChartWindow) -> Unit) {
    val step = window.spanMs / 2L
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            ChartMove(
                labChartPan(bounds, window, -step),
                window,
                Icons.Outlined.ChevronLeft,
                R.string.m3_labs_chart_earlier,
                onWindow,
            )
            ChartMove(
                labChartZoom(bounds, window, 1f / CHART_ZOOM_STEP, CHART_ZOOM_FOCUS),
                window,
                Icons.Outlined.ZoomOut,
                R.string.a11y_zoom_out,
                onWindow,
            )
            ChartMove(
                labChartZoom(bounds, window, CHART_ZOOM_STEP, CHART_ZOOM_FOCUS),
                window,
                Icons.Outlined.ZoomIn,
                R.string.a11y_zoom_in,
                onWindow,
            )
            ChartMove(
                labChartPan(bounds, window, step),
                window,
                Icons.Outlined.ChevronRight,
                R.string.m3_labs_chart_later,
                onWindow,
            )
        }
    }
}

/** One of [LabChartControls]' buttons: the window it would move to, off where that is where it is. */
@Composable
private fun ChartMove(
    next: LabChartWindow,
    window: LabChartWindow,
    icon: ImageVector,
    labelRes: Int,
    onWindow: (LabChartWindow) -> Unit,
) {
    IconButton(onClick = {
        onWindow(next)
    }, enabled = next != window, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
        Icon(icon, stringResource(labelRes))
    }
}

/** Sideways while the person has asked for it, and whatever the phone was doing before, afterwards. */
@Composable
private fun SidewaysWhileAsked(sideways: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity, sideways) {
        if (activity != null && sideways) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            // Not while the turn it asked for is being made: the activity is torn down and rebuilt
            // on the way into landscape, and handing the orientation back in the middle of that is
            // how a page ends up flapping between the two.
            if (activity?.isChangingConfigurations != true) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}

/** A composable is handed a context, not an activity; this is the walk between them. */
private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The app's band for a marker as one phrase, on the scale the profile reads in.
 *
 * A band written only from the far edge still has an edge to print: glucose after food is read
 * against the random-plasma threshold alone, and "up to 11" is what that card means. The figures
 * are the last ones inside, not the edges themselves — the edge is the first value the card colours
 * red, and "up to 5.7" over a red 5.7% of HbA1c would be the range contradicting its own figure.
 */
@Composable
private fun bandText(marker: LabMarker, band: LabBand?, imperial: Boolean, places: Int): String {
    val (printedBottom, printedTop) = band?.let { marker.printedEdges(it, imperial, places) } ?: (null to null)
    val bottom = printedBottom?.let { shownFigure(it) }
    val top = printedTop?.let { shownFigure(it) }
    return when {
        bottom != null && top != null -> stringResource(R.string.labs_norm_range, bottom, top)

        top != null -> stringResource(R.string.labs_norm_up_to, top)

        bottom != null -> stringResource(R.string.labs_norm_from, bottom)

        // Insulin drawn after breakfast has no band at all, and the card should say that rather
        // than print a threshold the sample cannot be held to.
        else -> stringResource(R.string.labs_status_needs_fasting)
    }
}

/** The laboratory's printed range as one phrase, on the same scale and never coarser than it was typed. */
@Composable
internal fun reportedText(marker: LabMarker, reported: ReportedRange, imperial: Boolean, places: Int): String {
    val low = reported.low?.let { shownFigure(marker.printed(it, imperial, places)) }
    val high = reported.high?.let { shownFigure(marker.printed(it, imperial, places)) }
    return when {
        low != null && high != null -> stringResource(R.string.labs_norm_range, low, high)
        high != null -> stringResource(R.string.labs_norm_up_to, high)
        low != null -> stringResource(R.string.labs_norm_from, low)
        else -> stringResource(R.string.vitals_no_band)
    }
}

/**
 * The files attached to the panels already saved.
 *
 * Read-only. Removing one belongs with the panel it hangs on, in the journal row that owns it —
 * this is the shelf, not the editor.
 */
@Composable
private fun SavedLabSheets(sheets: List<Pair<String, MedicalAttachment>>) {
    val context = LocalContext.current
    if (sheets.isEmpty()) return
    Column {
        PwnSectionTitle(stringResource(R.string.attachments_title))
        sheets.forEachIndexed { index, (day, file) ->
            PwnRow(
                title = labFileName(file.uri),
                sub = listOf(
                    stringResource(file.kind.titleRes),
                    file.studyDay.ifBlank { labDayText(day) },
                    file.description,
                )
                    .filter { it.isNotBlank() }.joinToString(" · "),
                icon = Icons.Outlined.AttachFile,
                rule = index != sheets.lastIndex,
                onClick = { context.openAttachment(file.uri) },
            )
        }
    }
}

/** How far one press of a zoom button moves the window in or out, and the point it holds: the middle. */
private const val CHART_ZOOM_STEP = 1.5f
private const val CHART_ZOOM_FOCUS = 0.5f

/** The page's own margin, and the part of it a row on a tint keeps for itself. */
private val PAGE_SIDE = 20.dp
private val ROW_SIDE = 12.dp

/** How much of the window a marker's line and the reference page's sheet take. */
private const val MARKER_SHARE = 0.46f
private const val LIBRARY_SHARE = 0.34f

/** Where a [TrailScene]'s first and last readings stand from the edges, as [TrailRoom] draws them. */
private val TRAIL_SIDE = 30.dp

/** As many readings as the field marks each by a dot. */
private const val FIELD_READINGS = 40

private val PAGE_CHART_HEIGHT = 160.dp

/** How wide a range may grow beside its name before it wraps. */
private val RANGE_WIDTH = 180.dp

/** The air under a range's lower edge, as a share of the range, and how far over its upper edge the strip goes. */
private const val STRIP_AIR = 0.35
private const val STRIP_TOP = 1.3

/** How far past an edge a point stands that is outside by the edge itself. */
private const val STRIP_STEP = 0.02f

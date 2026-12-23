package com.pwnall.health

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * What the screen knows right now, opened from the signal pill over the map: the GPS first — how
 * good the position is, or why there is none — and then the walk, the one recording or else the
 * last one taken, with its details: the tiles, the key to
 * the line, the telemetry, the splits and the export. [state] is the walk's own: idle while [route]
 * is the last one taken rather than one still open. [points] and [rejected] are [allPoints] parted
 * by whether the filter accepted them.
 *
 * [onSaved] and [onFailed] carry the words an export ended on up to the screen, which shows them
 * over the middle of whatever is standing.
 */
@Composable
internal fun TrackInfoPage(
    signal: GpsSignal,
    route: TrackEntity?,
    state: RecordState,
    allPoints: List<TrackPointEntity>,
    points: List<TrackPointEntity>,
    rejected: List<TrackPointEntity>,
    kcal: Double,
    altitudes: Triple<Double, Double, Double>?,
    imperial: Boolean,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    onFailed: (String) -> Unit,
) {
    val searching = signal.level == 0 && !signal.blocked
    val signalTitle = stringResource(R.string.track_signal_title)
    Column(Modifier.fillMaxSize()) {
        PwnTopBar(
            stringResource(R.string.track_info_title),
            onBack,
            sub = listOfNotNull(signalWords(signal), signalAccuracy(signal, imperial))
                .joinToString(stringResource(R.string.list_comma)),
            scene = remember(signal.level, searching) { RadarScene(signalMarks(signal.level), searching) },
        ) {
            // The accuracy each count of bars stands for, in the unit the pill speaks.
            val accuracy = if (imperial) R.string.track_accuracy_value_ft else R.string.track_accuracy_value
            HelpDot(signalTitle) {
                Text(
                    stringResource(
                        R.string.track_signal_note,
                        stringResource(accuracy, heightValue(GOOD_ACCURACY_M.toDouble(), imperial)),
                        stringResource(accuracy, heightValue(FAIR_ACCURACY_M.toDouble(), imperial)),
                    ),
                )
            }
        }
        PageColumn {
            GpsSection(signal, waiting = state == RecordState.RECORDING && points.isEmpty())
            route?.let {
                RouteFigures(it, state, allPoints, points, rejected, kcal, altitudes, imperial, onSaved, onFailed)
            }
        }
    }
}

/**
 * How good the signal is, drawn as it is on the page's ground: a few bright points round the phone for
 * each bar, nearer the more bars there are. How many satellites answer the app is not told, and does not say.
 */
private fun signalMarks(level: Int): List<RadarMark> = List(level * MARKS_A_BAR) { index ->
    val distance = 0.94f - 0.13f * level + 0.14f * (index % MARKS_A_BAR) / MARKS_A_BAR
    RadarMark("bar$index", distance, index * GOLDEN_TURN % 1f, on = false)
}

/**
 * Why there is no position, with location off or not granted, and the way to the switch: the device's for
 * location turned off, the app's own page in Settings for the permission. [waiting] is a walk recording
 * with no fix on its line yet; a paused one is waiting for nothing, since it keeps no fix until it is
 * resumed. How good the position is stands in the page's head.
 */
@Composable
private fun GpsSection(signal: GpsSignal, waiting: Boolean) {
    val context = LocalContext.current

    // A device whose Settings has no such page is a device, not a bug: the tap does nothing rather
    // than taking the screen down with it.
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { if (it !is ActivityNotFoundException) throw it }
    }
    when {
        !signal.locationOn -> {
            Message(stringResource(R.string.track_location_off))
            Spacer(Modifier.height(8.dp))
            PwnOutlinedButton(
                onClick = { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.track_location_settings)) }
        }

        !signal.granted -> {
            Message(stringResource(R.string.track_permission_needed))
            Spacer(Modifier.height(8.dp))
            // Refused twice, Android answers every later request at once without showing its
            // question, and the app's page in Settings is the only place left to allow it.
            PwnOutlinedButton(
                onClick = {
                    open(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.permission_intro_settings)) }
        }

        waiting -> Message(stringResource(R.string.waiting_for_fix))
    }
}

/** The signal in words: how good, or in two words why there is none. */
@Composable
internal fun signalWords(signal: GpsSignal): String = stringResource(
    when {
        !signal.locationOn -> R.string.track_signal_location_off
        !signal.granted -> R.string.track_signal_no_access
        signal.level >= SIGNAL_BARS -> R.string.track_signal_good
        signal.level == SIGNAL_BARS - 1 -> R.string.track_signal_fair
        signal.level == 1 -> R.string.track_signal_poor
        else -> R.string.track_signal_searching
    },
)

/** How close the fix behind the bars is, while there is one to read; null otherwise. */
@Composable
internal fun signalAccuracy(signal: GpsSignal, imperial: Boolean): String? {
    val metres = signal.accuracyM?.takeIf { !signal.blocked && signal.level > 0 } ?: return null
    return stringResource(
        if (imperial) R.string.track_accuracy_value_ft else R.string.track_accuracy_value,
        heightValue(metres.toDouble(), imperial),
    )
}

/**
 * The walk's own figures, under its name. A walk already over is the last one, shown until the next
 * starts, and the circle beside its name says so. While the walk stands paused, what it is doing now
 * is the pause: its last fix is from before it, and no other is kept until it is resumed. Over, it is
 * doing nothing now: see [standingWord].
 */
@Composable
private fun RouteFigures(
    route: TrackEntity,
    state: RecordState,
    allPoints: List<TrackPointEntity>,
    points: List<TrackPointEntity>,
    rejected: List<TrackPointEntity>,
    kcal: Double,
    altitudes: Triple<Double, Double, Double>?,
    imperial: Boolean,
    onSaved: (String) -> Unit,
    onFailed: (String) -> Unit,
) {
    val resources = LocalResources.current
    val title = route.title(resources)
    val standing = standingWord(state)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (state == RecordState.IDLE) HelpDot(title) { Text(stringResource(R.string.track_showing_last)) }
    }
    RouteDistances(route, imperial)
    RouteLegend(mapStyle())
    RouteTotals(route, points, standing, kcal, imperial)
    RouteTelemetry(allPoints, points, rejected, altitudes, standing, imperial)
    val splitMetres = if (imperial) METRES_IN_A_MILE else METRES_IN_A_KILOMETRE
    SplitsTable(remember(points, splitMetres) { routeSplits(points, splitMetres) }, imperial)
    RouteExportButton(route, allPoints, onSaved = onSaved, onFailed = onFailed)
}

/**
 * What the current speed and the movement say instead of the last fix's, or null while the walk
 * records and that fix is now. Paused, it is from before the pause; over, from the walk's end, and the
 * page then shows the last walk taken, under "Current speed" and "Movement" all the same.
 */
internal fun standingWord(state: RecordState): Int? = when (state) {
    RecordState.RECORDING -> null
    RecordState.PAUSED -> R.string.track_value_paused
    RecordState.IDLE -> R.string.track_value_ended
}

/** How far the walk went, and how: a ride is marked, since none of it is walking. */
@Composable
private fun RouteDistances(route: TrackEntity, imperial: Boolean) {
    val resources = LocalResources.current
    val ways = listOf(
        Triple(R.string.track_total_route, Icons.Outlined.Route, route.distanceMeters),
        Triple(R.string.track_walking_counted, Icons.AutoMirrored.Outlined.DirectionsWalk, route.walkingDistanceMeters),
        Triple(R.string.track_running, Icons.AutoMirrored.Outlined.DirectionsRun, route.runningDistanceMeters),
        Triple(R.string.track_vehicle, Icons.Outlined.DirectionsBus, route.vehicleDistanceMeters),
    )
    Column(Modifier.padding(bottom = 16.dp)) {
        ways.forEach { (name, icon, metres) ->
            PwnRow(stringResource(name), icon = icon, rule = name != R.string.track_vehicle) {
                Text(
                    formatDistance(resources, metres, imperial),
                    color = if (name == R.string.track_vehicle && metres > 0) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/**
 * The rest of the walk's figures. Speed borrows the distance conversion rather than owning one: metres
 * a second times the seconds in an hour is metres an hour, and kilometres or miles out of that is the
 * same question the distances ask. The current speed is the last fix's, or [standing] where that fix is
 * not now.
 */
@Composable
private fun RouteTotals(
    route: TrackEntity,
    points: List<TrackPointEntity>,
    standing: Int?,
    kcal: Double,
    imperial: Boolean,
) {
    // Held against the fixes rather than walked again on every recomposition: a long recording is
    // tens of thousands of them.
    val stopCount = remember(points) { points.stopCount() }
    val speed = if (imperial) R.string.track_speed_value_mph else R.string.track_speed_value
    val metresAnHour = (points.lastOrNull()?.speedMps ?: 0f) * SECONDS_PER_HOUR
    Spacer(Modifier.height(16.dp))
    DetailList(
        listOf(
            stringResource(R.string.track_speed_now) to
                (standing?.let { stringResource(it) } ?: stringResource(speed, distanceValue(metresAnHour, imperial))),
            stringResource(R.string.track_speed_max) to
                stringResource(speed, distanceValue(route.maxSpeedMps * SECONDS_PER_HOUR, imperial)),
            stringResource(R.string.track_stops) to
                stringResource(R.string.track_stops_value, stopCount, route.stoppedMillis / 60_000),
            stringResource(R.string.track_elevation_gain) to stringResource(
                if (imperial) R.string.track_elevation_gain_value_ft else R.string.track_elevation_gain_value,
                heightValue(route.elevationGainM, imperial),
                heightValue(route.elevationLossM, imperial),
            ),
            // By [walkCalories]: the pace, the height and weight on the profile, and the climb and descent.
            // Through a template, as every figure above it: in the digits the language writes.
            stringResource(R.string.track_burned) to stringResource(R.string.entry_energy, kcal),
        ),
    )
}

/**
 * The fixes and the sensors behind the line. The [altitude]s are the last, lowest and highest of the
 * fixes that carried one at all, on one datum as the map lays the walk ([liftReadings]), worked out
 * where the fixes are read ([routeFixes]), not on the thread that draws. The movement is
 * the last fix's, as the current speed is, and says [standing] instead for the same reason.
 */
@Composable
private fun RouteTelemetry(
    allPoints: List<TrackPointEntity>,
    points: List<TrackPointEntity>,
    rejected: List<TrackPointEntity>,
    altitude: Triple<Double, Double, Double>?,
    standing: Int?,
    imperial: Boolean,
) {
    val spikes = remember(points) { points.count(TrackPointEntity::environmentSpike) }
    val current = points.lastOrNull()
    val unavailable = stringResource(R.string.track_sensor_unavailable)
    Spacer(Modifier.height(16.dp))
    TrackSectionTitle(stringResource(R.string.track_telemetry), stringResource(R.string.track_environment_note))
    DetailList(
        listOf(
            stringResource(R.string.track_gps_points) to points.size.toLong().formatted(),
            stringResource(R.string.track_raw_gps_points) to allPoints.size.toLong().formatted(),
            stringResource(R.string.track_rejected_points) to rejected.size.toLong().formatted(),
            stringResource(R.string.track_last_filter_reason) to
                stringResource(filterReasonLabel(rejected.lastOrNull()?.filterReason) ?: R.string.track_filter_none),
            stringResource(R.string.track_gps_accuracy) to (
                current?.accuracyM?.let {
                    stringResource(
                        if (imperial) R.string.track_accuracy_value_ft else R.string.track_accuracy_value,
                        heightValue(it.toDouble(), imperial),
                    )
                } ?: unavailable
                ),
            stringResource(R.string.track_movement) to
                stringResource(standing ?: movementLabel(current?.movementType)),
            stringResource(R.string.track_altitude) to (
                altitude?.let { (last, low, high) ->
                    stringResource(
                        if (imperial) R.string.track_altitude_value_ft else R.string.track_altitude_value,
                        heightValue(last, imperial),
                        heightValue(low, imperial),
                        heightValue(high, imperial),
                    )
                } ?: unavailable
                ),
            stringResource(R.string.track_pressure) to
                (current?.pressureHpa?.let { stringResource(R.string.track_pressure_value, it) } ?: unavailable),
            stringResource(R.string.track_temperature) to (
                current?.ambientTemperatureC?.let {
                    stringResource(
                        if (imperial) R.string.track_temperature_value_f else R.string.track_temperature_value,
                        temperatureValue(it.toDouble(), imperial),
                    )
                } ?: unavailable
                ),
            stringResource(R.string.track_environment_changes) to spikes.toLong().formatted(),
        ),
    )
}

/** The recorder's own actions: the saved routes while no walk is open, and the map alone. */
@Composable
internal fun TrackActions(
    browsing: Boolean,
    idle: Boolean,
    whole: Boolean,
    onHistory: () -> Unit,
    onWhole: () -> Unit,
) {
    val history = stringResource(R.string.track_history)
    if (browsing) {
        HelpDot(history) { Text(stringResource(R.string.track_history_note)) }
        return
    }
    // While a walk records or stands paused the map is that walk's, and nothing else is laid on it.
    if (idle) IconButton(onHistory) { Icon(Icons.Outlined.History, history) }
    IconButton(onWhole) {
        Icon(
            if (whole) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
            stringResource(if (whole) R.string.track_map_close else R.string.track_map_expand),
        )
    }
}

/**
 * The walk recording, in three figures that run as it does — noughts until one starts — and under them
 * the way to the page that says how good the signal is and what the walk is made of, through [onInfo],
 * and how the map is drawn.
 */
@Composable
internal fun TrackFigures(
    active: TrackEntity?,
    last: TrackPointEntity?,
    signal: GpsSignal,
    imperial: Boolean,
    onInfo: () -> Unit,
) {
    val resources = LocalResources.current
    val recording = recordState(active) == RecordState.RECORDING
    // The clock runs only while a walk does.
    val now by produceState(System.currentTimeMillis(), recording) {
        while (recording) {
            value = System.currentTimeMillis()
            delay(MILLIS_PER_SECOND - value % MILLIS_PER_SECOND)
        }
    }
    val metresAnHour = (last?.speedMps?.takeIf { recording } ?: 0f) * SECONDS_PER_HOUR
    val themePreferences = LocalThemePreferences.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        MapFigures(
            listOf(
                walkClock(active?.movingMillis(maxOf(now, active.startedAt)) ?: 0L) to
                    stringResource(R.string.walk_figure_time),
                formatDistance(resources, active?.distanceMeters ?: 0.0, imperial) to
                    stringResource(R.string.walk_figure_distance),
                stringResource(
                    if (imperial) R.string.track_speed_value_mph else R.string.track_speed_value,
                    distanceValue(metresAnHour, imperial),
                ) to stringResource(R.string.walk_figure_speed),
            ),
        )
        PwnRow(
            stringResource(R.string.track_info_title),
            Modifier.padding(top = 4.dp),
            sub = listOfNotNull(signalWords(signal), signalAccuracy(signal, imperial)).joinToString(" · "),
            icon = Icons.Outlined.Explore,
            onClick = onInfo,
        )
        PwnSwitchRow(
            title = stringResource(R.string.map_solid_title),
            body = stringResource(R.string.map_solid_body),
            checked = themePreferences.solidMap,
            onCheckedChange = themePreferences::saveSolidMap,
            contentPadding = PaddingValues(vertical = 12.dp),
        )
    }
}

/** How long a walk has gone on, as a clock reads: hours, minutes and seconds in the language's own digits. */
internal fun walkClock(millis: Long): String =
    DateUtils.formatElapsedTime(millis.coerceAtLeast(0L) / MILLIS_PER_SECOND)

/** How far this month's walks went together, for the head of the list; null in a month without one. */
@Composable
internal fun monthDistance(saved: List<TrackEntity>, imperial: Boolean): String? {
    val zone = ZoneId.systemDefault()
    val metres = remember(saved, zone) {
        val month = YearMonth.now(zone)
        saved.filter { YearMonth.from(Instant.ofEpochMilli(it.startedAt).atZone(zone)) == month }
            .sumOf { it.distanceMeters }
    }
    if (metres <= 0.0) return null
    return stringResource(R.string.walk_month_distance, formatDistance(LocalResources.current, metres, imperial))
}

/**
 * The walks already taken, newest first: a tap lays one on the map over the list, and a tap on the one
 * laid there, or the button at the foot, opens its own page through [onOpenWalk].
 */
@Composable
internal fun ColumnScope.SavedRoutes(
    saved: List<TrackEntity>,
    chosen: TrackEntity?,
    imperial: Boolean,
    onPick: (Long) -> Unit,
    onOpenWalk: (Long) -> Unit,
) {
    if (chosen == null) {
        Message(stringResource(R.string.track_history_empty))
        return
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(saved, key = { it.id }) { route ->
            PwnRow(
                route.title(resources),
                Modifier.semantics { selected = route.id == chosen.id },
                sub = listOf(
                    routeDate(context, route.startedAt),
                    walkClock(route.movingMillis(System.currentTimeMillis())),
                    pluralStringResource(R.plurals.track_history_points, route.points, route.points),
                ).joinToString(" · "),
                icon = Icons.Outlined.Route,
                chosen = route.id == chosen.id,
                rule = route.id != saved.last().id,
                onClick = { if (route.id == chosen.id) onOpenWalk(route.id) else onPick(route.id) },
            ) {
                Text(
                    formatDistance(resources, route.distanceMeters, imperial),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Button({ onOpenWalk(chosen.id) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.walk_open_route)) }
}

/**
 * The routes the history lists out of [tracks]: every one that has ended, newest first. Every one,
 * not only the latest twenty rows the track screen keeps for its map: a walk before those could
 * otherwise not be opened, shared or saved to a file, though it is still in the database and in
 * every backup.
 */
internal fun savedRoutes(tracks: List<TrackEntity>): List<TrackEntity> =
    tracks.filter { it.endedAt != null }.sortedByDescending { it.startedAt }

/**
 * Kilometre splits — mile splits on an imperial profile, because the tiles above this table already
 * read in miles and mph: the table every running app opens with.
 */
@Composable
private fun SplitsTable(splits: List<RouteSplit>, imperial: Boolean) {
    if (splits.isEmpty()) return
    Text(
        stringResource(if (imperial) R.string.track_splits_miles else R.string.track_splits),
        Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    DetailList(
        splits.map { split ->
            val part = if (split.partial) {
                stringResource(
                    if (imperial) R.string.track_split_partial_miles else R.string.track_split_partial,
                    split.index,
                    distanceValue(split.metres, imperial),
                )
            } else {
                stringResource(
                    if (imperial) R.string.track_split_index_miles else R.string.track_split_index,
                    split.index,
                )
            }
            part to stringResource(
                if (imperial) R.string.track_split_pace_miles else R.string.track_split_pace,
                formatPace(split.paceSeconds),
            )
        },
    )
}

/**
 * The JSON backup is for this app; these three are what everything else on earth reads. Written
 * straight to the place the person picks — no upload, no share sheet, no intermediary. One button,
 * and the format picked from the menu it opens, as the walk page's share button offers the same ones.
 *
 * [onSaved] and [onFailed] carry the words the write ended on up to the screen, which shows them over
 * the middle of the page rather than at the foot of a scroll the eye is nowhere near a second after
 * tapping.
 */
@Composable
private fun RouteExportButton(
    track: TrackEntity,
    points: List<TrackPointEntity>,
    onSaved: (String) -> Unit,
    onFailed: (String) -> Unit,
) {
    Spacer(Modifier.height(16.dp))
    TrackSectionTitle(stringResource(R.string.track_export_title), stringResource(R.string.track_export_note))
    Spacer(Modifier.height(6.dp))
    // A save picker for each format, all registered up front: the picker's file type is fixed when it
    // is registered, and the answer can come back to a screen composed afresh.
    val saves = RouteFormat.entries.associateWith { rememberRouteSave(it, track, onSaved, onFailed) }
    val enabled = RouteFormat.entries.any { it.availableFor(points) }
    var choosing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        PwnOutlinedButton(
            onClick = { choosing = true },
            modifier = Modifier.fillMaxWidth().opensMenu(choosing) { choosing = it },
            enabled = enabled,
        ) {
            // The resting slate, as the calendar's filter button draws its glyph; greyed out with the
            // button, which a fixed tint would not be.
            Icon(
                Icons.Outlined.FileDownload,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
                tint = if (enabled) PwnMuted else LocalContentColor.current,
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.track_export_save))
        }
        RouteFormatMenu(choosing, points, onDismiss = { choosing = false }) { format ->
            saves.getValue(format).launch("route-${track.id}.${format.extension}")
        }
    }
}

/**
 * The save picker for one [format]: the route is written into whatever document the person names
 * ([writeRouteDocument]), or the words of what went wrong are handed to [onFailed].
 */
@Composable
private fun rememberRouteSave(
    format: RouteFormat,
    track: TrackEntity,
    onSaved: (String) -> Unit,
    onFailed: (String) -> Unit,
): ManagedActivityResultLauncher<String, Uri?> {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val savedText = stringResource(R.string.track_exported)
    // A long recording is tens of thousands of fixes to read and serialise, and the chosen document
    // provider may be cloud-backed: none of it belongs on the thread that draws the screen.
    return rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { writeRouteDocument(context, uri, format, track) }
            }.onFailure { if (it is CancellationException) throw it }.fold(
                onSuccess = { onSaved(savedText) },
                onFailure = { onFailed(resources.getString(R.string.profile_export_error, it.message ?: "")) },
            )
        }
    }
}

/**
 * Writes [format]'s file of [track] into the document at [uri], from the fixes the database holds
 * as it does it ([routeFileText]). A failure takes the document away where this write spoiled it —
 * the empty one the picker just made, or the part that got across once it was opened for writing —
 * as [exportSpooled] does a backup's; one that still holds an earlier file, because the failure came
 * before it was opened, keeps it. Blocking: on the IO dispatcher.
 */
private suspend fun writeRouteDocument(context: Context, uri: Uri, format: RouteFormat, track: TrackEntity) {
    val resolver = context.contentResolver
    var opened = false
    runCatching {
        val dao = StepsDb.get(context).dao()
        // A route with nothing for this file fails here, as a provider with no stream to give does on
        // the next line: neither is a route exported.
        val text = routeFileText(format, track) { dao.trackPointsNow(it) }!!
        resolver.openOutputStream(uri, "wt")!!.use { out ->
            opened = true
            out.write(text.toByteArray())
        }
    }.onFailure {
        val spoiled = opened || runCatching { resolver.openInputStream(uri)?.use { s -> s.read() } }.getOrNull() == -1
        if (spoiled) {
            val _ = runCatching { DocumentsContract.deleteDocument(resolver, uri) }
        }
    }.getOrThrow()
}

/**
 * What a save writes into its document: the route as [format] writes it, from the fixes [fixesOf]
 * reads for it at that moment, or null when they give the file nothing to hold.
 *
 * Not from the fixes the page has in hand. The picker's answer can come back to a screen composed
 * afresh — the phone turned under the picker, or the process started again behind it — and it is
 * then delivered as the launcher is registered, in the same pass that first asks Room for the
 * route's fixes. The page's list is still the empty one it starts from, and a file written from it
 * would be a GPX with no point in it, reported as the route exported.
 */
internal suspend fun routeFileText(
    format: RouteFormat,
    track: TrackEntity,
    fixesOf: suspend (trackId: Long) -> List<TrackPointEntity>,
): String? = fixesOf(track.id).takeIf(format::availableFor)?.let { format.write(track, it) }

/**
 * A section's name, marked as a heading so a screen reader can walk the page by them, with what the
 * section's figures mean — [note] — behind the circle beside it rather than printed under them.
 */
@Composable
private fun TrackSectionTitle(title: String, note: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        HelpDot(title) { Text(note) }
    }
}

/**
 * A page's scrolling column. The panel it stands in runs on under the navigation bar — see
 * TrackPageSheet — so the column's foot is padded clear of the bar, and its last row can be
 * scrolled up out from under it.
 */
@Composable
private fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .panelVerticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 24.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        content = content,
    )
}

/**
 * Names and their values, every other row on a tint, so the eye crosses from one to the other on its
 * own line. The name yields and the value does not: weighted but not filling, the name wraps in a long
 * language and the figure the row is for keeps its whole width.
 */
@Composable
private fun DetailList(rows: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, (name, value) ->
            val tint = if (index % 2 == 0) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
            Row(
                Modifier.fillMaxWidth()
                    .background(tint.copy(alpha = tint.alpha * ROW_TINT_ALPHA), RoundedCornerShape(PwnCorners.medium))
                    .semantics(mergeDescendants = true) { }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(name, Modifier.weight(1f, fill = false).padding(end = 12.dp), color = PwnMuted)
                Text(value, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
            }
        }
    }
}

/** How strong the tint under every other row is, and how many points a bar of the signal is drawn as. */
private const val ROW_TINT_ALPHA = 0.55f
private const val MARKS_A_BAR = 4

/** The turn between two points of the signal that keeps any number of them apart. */
private const val GOLDEN_TURN = 0.382f

private const val MILLIS_PER_SECOND = 1_000L

/** What turns metres a second into metres an hour, for [distanceValue] to finish. */
private const val SECONDS_PER_HOUR = 3_600.0

private fun movementLabel(type: String?): Int = when (type) {
    RouteMovement.WALKING.name -> R.string.track_movement_walking
    RouteMovement.RUNNING.name -> R.string.track_movement_running
    RouteMovement.VEHICLE.name -> R.string.track_movement_vehicle
    RouteMovement.STOPPED.name -> R.string.track_movement_stopped
    else -> R.string.track_movement_unknown
}

/**
 * Why the filter threw a fix out, in the app's words; null for no reason, or for one this build does
 * not know, never the stored name itself — UNCONFIRMED_JUMP between two translated
 * lines. The two jumps read as one: a position the fixes after it did not bear out, whether or not
 * the line came straight back from it. The reasons a fix is kept with never reach the row, which
 * shows the last rejected fix's.
 */
internal fun filterReasonLabel(reason: String?): Int? = when (reason) {
    RouteFixReason.LOW_ACCURACY.name -> R.string.track_filter_low_accuracy
    RouteFixReason.STALE_FIX.name -> R.string.track_filter_stale_fix
    RouteFixReason.UNCONFIRMED_JUMP.name, RouteFixReason.RETURN_SPIKE.name -> R.string.track_filter_jump
    RouteFixReason.IMPOSSIBLE_SPEED.name -> R.string.track_filter_speed
    RouteFixReason.NON_MONOTONIC_TIME.name -> R.string.track_filter_time_order
    else -> null
}

/**
 * When a route started, as the phone writes a date and a time: its order of day, month and year and
 * the digits the language writes — the walk page's own date, with the time beside it. The time is
 * on the 24-hour clock whatever the phone is set to, as every other time in the app is: see
 * [clockText].
 */
internal fun routeDate(context: Context, startedAt: Long): String =
    skeletonDateText("yMMMdHm", context.resources.configuration.locales[0], startedAt, ZoneId.systemDefault())

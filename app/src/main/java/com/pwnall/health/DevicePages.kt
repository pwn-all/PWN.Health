package com.pwnall.health

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Rowing
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// The two pages of a Bluetooth device: what is near the phone, and one device with what passes between it
// and the phone. What they show and what a tap does is worked out in DirectBluetooth.kt.

/**
 * The instruments near the phone. A scale under a weight, a strap under a pulse and a machine under an
 * exercise are asked for from the form that wants the number, in a modal over it; what is left is
 * everything with no such form — a monitor, a meter, an oximeter, a thermometer, a ring. Opened from a
 * page that connects one group of them, the list comes narrowed to that group, [asked].
 */
@Composable
internal fun DevicesScreen(modifier: Modifier, profile: UserProfile, asked: DeviceGroup?, onBack: () -> Unit) {
    // A saved reading is confirmed over the middle of the page, where the eye already is.
    var status by rememberStatusLine()
    Box(modifier.fillMaxSize()) {
        DirectBluetoothPages(profile, asked, onBack, onSaved = { status = it })
        PwnActionFlash(status, Modifier.align(Alignment.Center))
    }
}

/** What a page of the app connects, and so what the list of devices opens narrowed to when it is asked from there. */
internal enum class DeviceGroup(@StringRes val label: Int, val kinds: Set<DirectDeviceKind>) {
    SCALE(R.string.device_group_scale, setOf(DirectDeviceKind.SCALE, DirectDeviceKind.BODY_COMPOSITION)),
    VITAL(
        R.string.device_group_vital,
        setOf(
            DirectDeviceKind.BLOOD_PRESSURE,
            DirectDeviceKind.PULSE_OXIMETER,
            DirectDeviceKind.THERMOMETER,
            DirectDeviceKind.GLUCOSE_METER,
            DirectDeviceKind.HEART_RATE,
        ),
    ),
    SPORT(
        R.string.device_group_sport,
        setOf(
            DirectDeviceKind.HEART_RATE,
            DirectDeviceKind.RUNNING_POD,
            DirectDeviceKind.CYCLING_SENSOR,
            DirectDeviceKind.FITNESS_MACHINE,
            DirectDeviceKind.CONCEPT2_PM5,
            DirectDeviceKind.KEISER_M3I,
        ),
    ),
    WEARABLE(R.string.device_group_wearable, setOf(DirectDeviceKind.COLMI_RING, DirectDeviceKind.BANGLE_JS2)),
}

/** The devices of [group], any where it is null, whose name or kind holds every word [typed]. */
internal fun devicesShown(
    devices: List<DirectDevice>,
    group: DeviceGroup?,
    typed: String,
    kindName: (DirectDeviceKind) -> String,
): List<DirectDevice> = devices.filter {
    (group == null || it.kind in group.kinds) && choiceMatches(it.name, typed, kindName(it.kind))
}

/** What a device of this kind looks like, in a row and in the picture of its page. */
internal fun DirectDeviceKind.icon(): ImageVector = when (this) {
    DirectDeviceKind.SCALE, DirectDeviceKind.BODY_COMPOSITION -> Icons.Outlined.MonitorWeight
    DirectDeviceKind.FITNESS_MACHINE -> Icons.Outlined.FitnessCenter
    DirectDeviceKind.CONCEPT2_PM5 -> Icons.Outlined.Rowing
    DirectDeviceKind.KEISER_M3I, DirectDeviceKind.CYCLING_SENSOR -> Icons.AutoMirrored.Outlined.DirectionsBike
    DirectDeviceKind.HEART_RATE, DirectDeviceKind.PULSE_OXIMETER -> Icons.Outlined.MonitorHeart
    DirectDeviceKind.RUNNING_POD -> Icons.AutoMirrored.Outlined.DirectionsRun
    DirectDeviceKind.BLOOD_PRESSURE -> Icons.Outlined.Speed
    DirectDeviceKind.THERMOMETER -> Icons.Outlined.DeviceThermostat
    DirectDeviceKind.GLUCOSE_METER -> Icons.Outlined.WaterDrop
    DirectDeviceKind.COLMI_RING -> Icons.Outlined.RadioButtonUnchecked
    DirectDeviceKind.BANGLE_JS2 -> Icons.Outlined.Watch
}

/** What a device of this kind sends, by the names its reading prints them under. */
internal fun DirectDeviceKind.sends(): List<Int> = when (this) {
    DirectDeviceKind.SCALE ->
        listOf(R.string.measurement_weight_title, R.string.direct_bluetooth_impedance_label)

    DirectDeviceKind.BODY_COMPOSITION -> listOf(
        R.string.measurement_weight_title,
        R.string.direct_bluetooth_body_fat,
        R.string.direct_bluetooth_muscle,
        R.string.direct_bluetooth_body_water,
        R.string.direct_bluetooth_impedance_label,
    )

    DirectDeviceKind.BLOOD_PRESSURE -> listOf(
        R.string.direct_bluetooth_systolic,
        R.string.direct_bluetooth_diastolic,
        R.string.direct_bluetooth_mean_pressure,
        R.string.heart_rate,
    )

    DirectDeviceKind.PULSE_OXIMETER ->
        listOf(R.string.direct_bluetooth_spo2, R.string.heart_rate, R.string.direct_bluetooth_perfusion_index)

    DirectDeviceKind.THERMOMETER -> listOf(R.string.direct_bluetooth_temperature)

    DirectDeviceKind.GLUCOSE_METER -> listOf(R.string.direct_bluetooth_glucose)

    DirectDeviceKind.HEART_RATE -> listOf(R.string.heart_rate, R.string.direct_bluetooth_hrv)

    DirectDeviceKind.RUNNING_POD -> listOf(
        R.string.direct_bluetooth_speed,
        R.string.direct_bluetooth_cadence,
        R.string.direct_bluetooth_stride,
        R.string.direct_bluetooth_distance,
    )

    DirectDeviceKind.CYCLING_SENSOR, DirectDeviceKind.KEISER_M3I ->
        listOf(R.string.direct_bluetooth_power, R.string.direct_bluetooth_cadence)

    DirectDeviceKind.FITNESS_MACHINE, DirectDeviceKind.CONCEPT2_PM5 -> listOf(
        R.string.direct_bluetooth_speed,
        R.string.direct_bluetooth_distance,
        R.string.direct_bluetooth_power,
        R.string.direct_bluetooth_cadence,
        R.string.heart_rate,
        R.string.direct_bluetooth_energy,
    )

    DirectDeviceKind.COLMI_RING -> listOf(R.string.direct_bluetooth_steps, R.string.direct_bluetooth_distance)

    DirectDeviceKind.BANGLE_JS2 -> listOf(R.string.direct_bluetooth_steps, R.string.heart_rate)
}

/**
 * What is near the phone: every device found stands round it on the ground, and in the sheet the list is
 * looked through by a name, a kind, or a whole [DeviceGroup] behind the filter icon — the one the person
 * came for, [asked], from the start.
 *
 * [near] says how the search stands, [notice] stands in the list's place while there is nothing to search
 * with, and [banner] over the list. [linked] is the address of the device the phone is linked to. [onOpen]
 * opens a device's own page; [foot] is the search's own button.
 */
@Composable
internal fun DeviceListPage(
    title: String,
    devices: List<DirectDevice>,
    scanning: Boolean,
    near: String?,
    linked: String?,
    asked: DeviceGroup?,
    onBack: () -> Unit,
    onOpen: (DirectDevice) -> Unit,
    notice: (@Composable ColumnScope.() -> Unit)?,
    banner: @Composable ColumnScope.() -> Unit,
    foot: @Composable ColumnScope.() -> Unit,
    help: @Composable ColumnScope.() -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    // By name, so a build that drops a group reopens unfiltered.
    var group by rememberSaveable { mutableStateOf(asked?.name) }
    val chosen = DeviceGroup.entries.firstOrNull { it.name == group }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    val shown = remember(devices.toList(), chosen, typed, resources) {
        devicesShown(devices, chosen, typed) { resources.getString(it.labelRes()) }
    }
    val marks = devices.take(RadarScene.MOST).map { it.mark(on = it.address == linked) }
    DevicePage(
        top = {
            PwnTopBar(
                title,
                onBack,
                scene = remember(marks, scanning) { RadarScene(marks, scanning) },
                below = { near?.let { GroundPill(it, PwnSun.takeIf { devices.isNotEmpty() }) } },
            ) { HelpDot(title, help) }
        },
        foot = foot,
    ) {
        banner()
        if (notice != null) {
            notice()
            return@DevicePage
        }
        DeviceFinder(typed, { typed = it }, choosing) { choosing = !choosing }
        AnimatedVisibility(choosing) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceGroup.entries.forEach {
                    PwnFilterChip(
                        selected = it == chosen,
                        onClick = {
                            group = it.name.takeIf { name -> name != group }
                            choosing = false
                        },
                        label = stringResource(it.label),
                    )
                }
            }
        }
        if (chosen != null && !choosing) {
            val clear = stringResource(R.string.device_filter_clear, stringResource(chosen.label))
            PwnFilterChip(
                selected = true,
                onClick = { group = null },
                label = stringResource(chosen.label),
                modifier = Modifier.semantics { contentDescription = clear },
                trailingIcon = Icons.Outlined.Close,
            )
        }
        Column {
            shown.forEach { DeviceLine(it, it.address == linked, rule = it !== shown.last()) { onOpen(it) } }
        }
        // Nothing left of what was found by the words or the group: said, or the list would only be empty.
        if (shown.isEmpty() && devices.isNotEmpty()) {
            Text(stringResource(R.string.device_picker_empty), color = PwnMuted)
        }
    }
}

/** One device near the phone: its name, its kind, and whether the phone is linked to it. */
@Composable
private fun DeviceLine(device: DirectDevice, linked: Boolean, rule: Boolean, onOpen: () -> Unit) {
    val state = stringResource(R.string.device_state_connected).takeIf { linked }
    PwnRow(
        device.name,
        sub = stringResource(device.kind.labelRes()),
        icon = device.kind.icon(),
        chosen = linked,
        rule = rule,
        onClick = onOpen,
        trailing = state?.let { words ->
            { Text(words, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/** The words the list is narrowed by, and in the same field the icon that opens the groups. */
@Composable
private fun DeviceFinder(typed: String, onTyped: (String) -> Unit, choosing: Boolean, onChoosing: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    TextField(
        typed,
        onTyped,
        Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.device_search_hint), maxLines = 1) },
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = {
            IconButton(onChoosing) {
                Icon(
                    Icons.Outlined.Tune,
                    stringResource(R.string.device_filter),
                    tint = if (choosing) scheme.onSurface else scheme.primary,
                )
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.primaryContainer,
            unfocusedContainerColor = scheme.primaryContainer,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/**
 * Where a device stands round the phone. The system tells neither how far it is nor on which side, so its
 * place is only its own, worked out of its address: the same one every time it is found.
 */
private fun DirectDevice.mark(on: Boolean): RadarMark {
    val place = address.hashCode()
    return RadarMark(address, 0.5f + (place ushr 16 and 0xFF) / 255f * 0.46f, (place and 0x3FF) / 1024f, on)
}

/**
 * One device. On the ground the phone and the device, and between them what has passed so far — or, once
 * a reading has come, the [figure] itself as large as it goes. [state] is the same in a word or two, and
 * [content] the way out of the link at the top.
 */
@Composable
internal fun DeviceHero(
    name: String,
    kind: DirectDeviceKind?,
    pair: PairState,
    figure: String?,
    state: String?,
    onBack: () -> Unit,
    content: (@Composable () -> Unit)?,
) {
    val icon = (kind ?: DirectDeviceKind.SCALE).icon()
    PwnTopBar(
        name,
        onBack,
        scene = remember(figure, icon, pair) {
            when (figure) {
                null -> PairScene(Icons.Outlined.Smartphone, icon, pair)
                else -> LettersScene(figure, largest = 96f)
            }
        },
        below = {
            state?.let {
                GroundPill(
                    it,
                    when (pair) {
                        PairState.APART -> null
                        PairState.FAILED -> Color(DotTone.RED.argb)
                        else -> PwnSun
                    },
                )
            }
        },
        content = content,
    )
}

/** What a device sends, as rows: before anything has come, the page says what to expect. */
@Composable
internal fun DeviceSends(kind: DirectDeviceKind) {
    val sends = kind.sends()
    Column {
        PwnSectionTitle(stringResource(R.string.device_sends))
        sends.forEach { PwnRow(stringResource(it), rule = it != sends.last()) }
    }
}

/** A device page's frame: the ground, the sheet that scrolls, and the one button that stands under the thumb. */
@Composable
internal fun DevicePage(
    top: @Composable () -> Unit,
    foot: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        top()
        Column(
            Modifier.weight(1f)
                .fillMaxWidth()
                .panelVerticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 12.dp),
            content = foot,
        )
    }
}

/** A word on the ground: in a pill of its own shade, so no dot of the picture runs behind it. */
@Composable
internal fun GroundPill(text: String, dot: Color?) {
    Row(
        Modifier.padding(start = 2.dp)
            .background(Color.Black.copy(alpha = PILL_SHADE), CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp)
            // Its words change in place while the page stands: a search ends, a device answers.
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dot?.let { Box(Modifier.size(8.dp).background(it, CircleShape)) }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** How the search stands: how many devices answered, or that the phone still listens; null before it began. */
@Composable
internal fun nearbyWords(found: Int, scanning: Boolean): String? = when {
    found > 0 -> pluralStringResource(R.plurals.device_nearby, found, found)
    scanning -> stringResource(R.string.device_looking)
    else -> null
}

private const val PILL_SHADE = 0.24f

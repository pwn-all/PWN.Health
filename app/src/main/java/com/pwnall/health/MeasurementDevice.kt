package com.pwnall.health

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Which devices can answer the question this form is asking.
 *
 * Deliberately narrow per mode: offering a heart-rate strap under a weight, or a scale under a
 * pulse, turns a device list into a catalogue of everything the app has ever supported and leaves
 * the person to work out which row could possibly help. A night's sleep has no device path at all
 * here, so its card is not drawn rather than drawn and useless.
 *
 * Narrow is not the same as short-changed: a Body Composition Service measurement carries a height
 * field, so the height form offers those scales too. Withholding them would make the same scale
 * available under "weight and height" and hidden under height alone, where height is the point.
 */
internal fun measurementDeviceKinds(mode: String): Set<DirectDeviceKind> = when (mode) {
    "WEIGHT", "BOTH", "HEIGHT" -> setOf(DirectDeviceKind.SCALE, DirectDeviceKind.BODY_COMPOSITION)
    "HEART_RATE" -> setOf(DirectDeviceKind.HEART_RATE)
    else -> emptySet()
}

/**
 * "Take it from a device", answered where it is asked.
 *
 * Not a door to the Sync tab, where the person would leave the half-filled form, find their scale
 * on another screen, save a row from there, and come back to a form that knew nothing about it.
 * The list opens over this form, the reading lands in the fields already on screen, and Save is
 * still the person's own — a scale is allowed to suggest a number, not to file it.
 */
@Composable
internal fun MeasurementDeviceCard(mode: String, onReading: (DeviceReading) -> Unit) {
    val kinds = measurementDeviceKinds(mode)
    if (kinds.isEmpty()) return

    val context = LocalContext.current
    // The form can change tabs under a connection that stays: the callbacks ask the tab it is on now.
    val currentMode by rememberUpdatedState(mode)
    val devices = remember { mutableStateListOf<DirectDevice>() }
    var scanning by remember { mutableStateOf(false) }
    var connection by remember { mutableStateOf(DirectConnectionState.IDLE) }
    var deviceName by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<DeviceReading?>(null) }
    var open by remember { mutableStateOf(false) }
    // A scale that speaks both services sends one weighing twice, a service at a time: the card shows
    // the two as one ([foldWeighingIntoComposition]), whichever came first.
    var weighing by remember { mutableStateOf<StandardScaleMeasurement?>(null) }
    var composition by remember { mutableStateOf<BodyCompositionMeasurement?>(null) }

    // The form is filled with the weighing being taken now, which is the newest the scale dates — by
    // its own clock, right or wrong, as no clock of a scale's is ever set from here: one out of its
    // memory, dated before what the card holds, is passed over, and one after it takes its place.
    fun olderThanHeld(dated: Long?, own: Long?, other: Long?): Boolean = passedOverByTheCard(dated, own, other)

    // The scale whose readings the card holds: another one's broadcast starts the card again.
    var heldSource by remember { mutableStateOf<String?>(null) }

    // Every way the card is put away or pointed elsewhere leaves nothing of the last device behind.
    fun forget() {
        reading = null
        weighing = null
        composition = null
        heldSource = null
    }

    val manager = remember {
        DirectBluetoothManager(
            context = context,
            onDevicesChanged = {
                devices.clear()
                devices.addAll(it)
            },
            onScanningChanged = { scanning = it },
            onConnectionChanged = { state, detail ->
                connection = state
                if (state != DirectConnectionState.ERROR && detail != null) deviceName = detail
                if (state == DirectConnectionState.CONNECTING) forget()
                // A pulse is the strap's while it is linked; a weighing taken is the scale's after it.
                if ((state == DirectConnectionState.DISCONNECTED || state == DirectConnectionState.ERROR) &&
                    reading?.heartRateBpm != null
                ) {
                    reading = null
                }
            },
            onScaleMeasurement = { measurement, sourceId ->
                if (heldSource != null && sourceId != heldSource) forget()
                heldSource = sourceId
                val composed = composition?.let { DirectProfileMeasurement.BodyComposition(it).deviceTime() }
                if (olderThanHeld(measurement.deviceTime(), weighing?.deviceTime(), composed)) {
                    return@DirectBluetoothManager
                }
                weighing = measurement
                val folded = foldWeighingIntoComposition(measurement, composition)
                // Held as folded, as when the composition comes second: its weight tells the next one apart.
                if (folded != null) composition = folded
                reading = folded?.toReading() ?: DeviceReading(
                    weightKg = measurement.weightKg,
                    heightCm = measurement.heightCm,
                    source = "BLUETOOTH_SCALE",
                    takenAt = measurement.deviceTime(),
                )
            },
            onFitnessMeasurement = {},
            onHeartRate = {
                // A strap off the skin goes on sending a number, and it is not a pulse — nor is the one it
                // sent before it came off, any more.
                reading = DeviceReading(heartRateBpm = it.bpm, source = "BLUETOOTH_HEART_RATE")
                    .takeIf { _ -> it.bpm > 0 && it.contact != false }
            },
            onRunning = {},
            onProfileMeasurement = { profile ->
                // A failed composition has nothing to offer, and leaves the weighing it came with.
                (profile as? DirectProfileMeasurement.BodyComposition)?.takeUnless {
                    val composed = composition?.let { held ->
                        DirectProfileMeasurement.BodyComposition(held).deviceTime()
                    }
                    olderThanHeld(it.deviceTime(), composed, weighing?.deviceTime())
                }?.value?.takeIf { it.successful }?.let { body ->
                    val folded = foldWeighingIntoComposition(weighing, body)
                    // Held as folded: the weight it took from the weighing is what tells the next one apart.
                    composition = folded ?: body
                    // One that is not this weighing's and holds nothing the form asks for leaves it be.
                    val next = (folded ?: body).toReading()
                    if (folded != null || next.answers(currentMode)) reading = next
                }
            },
        )
    }
    DisposableEffect(manager) { onDispose(manager::close) }

    if (open) {
        DevicePickerDialog(
            manager = manager,
            devices = devices,
            scanning = scanning,
            kinds = kinds,
            onPick = { device ->
                // Choosing replaces whatever was chosen before it: a graceful disconnect does not
                // free the handle in time, so the second tap would otherwise be refused while the first
                // device went on talking. A scale that only broadcasts is never dialled at all —
                // stepping on it is the whole interaction — and choose() knows the difference.
                forget()
                deviceName = device.name
                manager.choose(device)
                open = false
            },
            onDismiss = { open = false },
        )
    }

    PwnCard(Modifier.fillMaxWidth(), onClick = { open = true }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Bluetooth, null, tint = PwnMuted, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        stringResource(R.string.measurement_device_sync),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        deviceName ?: stringResource(deviceSyncBodyRes(mode)),
                        color = PwnMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // The card opens the list: an arrow that points on, drawn and mirrored with the
                // layout, and silent, where a typed "›" would be read out as a character.
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = PwnMuted)
            }
            // Only what this form asks for is offered: a weight taken on the height form would file the
            // height the form already held as the scale's.
            val offered = reading?.takeIf { it.answers(mode) }
            ConnectionStatus(connection, deviceName, waiting = offered == null)
            offered?.let { taken ->
                Spacer(Modifier.height(10.dp))
                // A reading out of the scale's memory says its day, as on the Devices page: Take still
                // files it under the form's time, which the person can see before taking it.
                taken.takenAt?.let { ReadingDate(it) }
                DirectMetric(
                    stringResource(R.string.weight),
                    taken.weightKg?.let { stringResource(R.string.direct_bluetooth_weight_value, it.shown()) },
                )
                // The unit from the resources, as the weight beside it is: "cm" typed in would stand in
                // Latin letters in every language the card is otherwise translated into.
                DirectMetric(
                    stringResource(R.string.height),
                    taken.heightCm?.let { stringResource(R.string.unit_cm_value, it) },
                )
                DirectMetric(
                    stringResource(R.string.heart_rate),
                    taken.heartRateBpm?.let { stringResource(R.string.measurement_heart_rate_value, it) },
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        onReading(taken)
                        manager.disconnect()
                        forget()
                        connection = DirectConnectionState.IDLE
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.machine_take_result)) }
            }
            if (connection == DirectConnectionState.CONNECTED || connection == DirectConnectionState.CONNECTING) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        manager.disconnect()
                        forget()
                        connection = DirectConnectionState.IDLE
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.direct_bluetooth_disconnect)) }
            }
        }
    }
}

/**
 * Where the connection stands, in one line that a screen reader announces as it changes.
 *
 * The slot is always there, empty or not, so the line is one node whose words change rather than
 * a node appearing and vanishing — the change is what a polite live region speaks, without taking
 * the person's focus off the form. A failed connection says so here rather than falling back to
 * the card's resting text with nothing said at all. The manager's detail is a raw code, not words, so
 * only the device's name goes into the line. A plain disconnect says nothing, since taking a
 * reading ends with one.
 */
@Composable
private fun ConnectionStatus(connection: DirectConnectionState, deviceName: String?, waiting: Boolean) {
    val status = when {
        connection == DirectConnectionState.CONNECTING ->
            stringResource(R.string.direct_bluetooth_connecting, deviceName.orEmpty())

        connection == DirectConnectionState.CONNECTED && waiting ->
            stringResource(R.string.direct_bluetooth_waiting_data)

        connection == DirectConnectionState.ERROR ->
            stringResource(R.string.direct_bluetooth_error, deviceName.orEmpty())

        else -> null
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        status?.let {
            Spacer(Modifier.height(10.dp))
            Text(
                it,
                color = if (connection == DirectConnectionState.ERROR) MaterialTheme.colorScheme.error else PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * Whether the form's card passes over a reading the scale dated [dated]: never further back than
 * the newest of its own service, [own], and no more than a minute before the other service's half,
 * [other] — the minute is for the two halves of one weighing, not for a memory sent newest first to
 * walk the card back a minute at a time.
 */
internal fun passedOverByTheCard(dated: Long?, own: Long?, other: Long?): Boolean =
    dated != null && ((own != null && dated < own) || datedBeforeHeld(dated, listOfNotNull(other)))

/**
 * Whether a reading the scale dated [dated] is older than one the card already holds: by more than a
 * scale's two services may date one weighing apart. Undated, it is the newest there is.
 */
internal fun datedBeforeHeld(dated: Long?, held: List<Long>): Boolean =
    dated != null && held.any { it - dated > HELD_READING_SLACK_MS }

/** How much earlier than the reading held a scale's two services may date one weighing. */
private const val HELD_READING_SLACK_MS = 60_000L

private fun BodyCompositionMeasurement.toReading() = DeviceReading(
    weightKg = weightKg,
    heightCm = heightCm?.roundToInt(),
    bodyFatPercent = bodyFatPercent,
    source = "BLUETOOTH_SCALE",
    takenAt = DirectProfileMeasurement.BodyComposition(this).deviceTime(),
)

/** Whether a reading holds the figure the form in [mode] is filled with. */
internal fun DeviceReading.answers(mode: String): Boolean = when (mode) {
    "HEIGHT" -> heightCm != null
    "HEART_RATE" -> heartRateBpm != null
    else -> weightKg != null
}

private fun deviceSyncBodyRes(mode: String): Int = if (mode == "HEART_RATE") {
    R.string.measurement_device_sync_heart_rate
} else {
    R.string.measurement_device_sync_body
}

package com.pwnall.health

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.roundToInt
import kotlin.reflect.KClass

// Health Connect as the pages ask for it, and what their cards share. The exchange they report on — what is read,
// what is written, how the two are kept in step — is HealthSync.kt, which draws nothing.

/**
 * The whole of what this app ever asks Health Connect for, as this device and this person make it.
 *
 * Every launcher goes through here — onboarding, the devices card and the import wizard — and that
 * is the point: built three times over, an age filter applied at one of the requests would be a
 * filter a minor walks around by opening either of the other two. What a person is
 * asked for is a promise the privacy policy makes in words, and a promise kept in one of three
 * places is not kept.
 *
 * It is also what the devices card counts against, so "connected" means every type this person was
 * actually offered rather than every type the app declares.
 */
@Composable
internal fun rememberHealthPermissions(birthDate: String?): Set<String> {
    val context = LocalContext.current
    val today = rememberToday()
    // Remembered, and apart from the age: fifty-seven package-manager lookups, on a screen somebody is standing on.
    val known = remember { healthPermissionsKnownTo(context) }
    return remember(known, birthDate, today) {
        if (sexLogOffered(birthDate, today)) known else withoutIntimateTypes(known)
    }
}

/**
 * Asks for the exchange, and reports back what Health Connect holds under the body pair.
 *
 * Onboarding calls this after the weight and height pickers, as their finish, and two things come
 * of it. What comes back decides whether the wheels' values are news to Health Connect or its own
 * numbers handed back to it — someone whose scale already writes there should not have their figure
 * published a second time as this app's own. The grant itself is what gives the first exchange,
 * which fires the moment the profile saves, anything at all to carry: asked for a weight and a
 * height alone, a new phone would count its own steps and nothing else would cross either way
 * until somebody found the devices screen.
 *
 * It asks for what that screen asks for, each type named beside its feature on the rationale
 * screen, less sexual activity for anyone the age gate does not offer that screen to. A device
 * without Health Connect, or a refused request, simply reports nothing and the pickers keep what
 * they were given.
 */
@Composable
internal fun rememberHealthConnectPrefill(
    birthDate: String?,
    onResult: (HealthConnectBody?) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val available = remember {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }
    val requested = rememberHealthPermissions(birthDate)
    val launcher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) {
        scope.launch {
            // A screen that left while Health Connect answered is not one that heard "nothing".
            val body = runCatching { readHealthConnectBody(context) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            onResult(body)
        }
    }
    return {
        // A Health Connect that reports itself available but has no screen to take the request answers
        // nothing, as a missing one does: onboarding's Next goes on rather than closing the app.
        if (!available || runCatching { launcher.launch(requested) }.isFailure) onResult(null)
    }
}

private suspend fun readHealthConnectBody(context: android.content.Context): HealthConnectBody {
    val client = HealthConnectClient.getOrCreate(context)
    val now = Instant.now()

    // Each on its own: a height not allowed throws, and is not to take the weight that was with it.
    suspend fun <T : Record> latest(type: KClass<T>): T? = runCatchingCancellable {
        client.readRecords(
            ReadRecordsRequest(
                recordType = type,
                timeRangeFilter = TimeRangeFilter.before(now),
                ascendingOrder = false,
                pageSize = 1,
            ),
        ).records.firstOrNull()
    }.getOrNull()
    return HealthConnectBody(
        latest(WeightRecord::class)?.weight?.inKilograms?.takeIf { it in PLAUSIBLE_KG },
        latest(HeightRecord::class)?.height?.inMeters?.times(100.0)?.roundToInt()?.takeIf { it in 50..250 },
    )
}

/**
 * [HealthConnectClient.getSdkStatus], asked again at every return: the provider is installed or updated in the store
 * the card sends the person to, and the page would otherwise come back from it still without one.
 */
@Composable
internal fun rememberHealthConnectStatus(): Int {
    val context = LocalContext.current
    var status by remember { mutableIntStateOf(HealthConnectClient.getSdkStatus(context)) }
    LifecycleResumeEffect(Unit) {
        status = HealthConnectClient.getSdkStatus(context)
        onPauseOrDispose { }
    }
    return status
}

/**
 * A rule between the readings of a device's page. The default outlineVariant is nearly the card's
 * own colour and the rules would vanish; the outline at this opacity measures 1.57:1 on the card by
 * day and 1.85:1 by night, a little firmer than the 1.39:1 of Material's baseline rule on its
 * container.
 */
@Composable
internal fun DeviceCardDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = CARD_RULE_ALPHA))
}

private const val CARD_RULE_ALPHA = 0.4f

/** Health Connect's store page, with the return its guide gives to an app that asked for the update. */
internal const val HEALTH_CONNECT_UPDATE =
    "market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"

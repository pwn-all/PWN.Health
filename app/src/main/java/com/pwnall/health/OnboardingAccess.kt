package com.pwnall.health

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

/** Runtime grants and special-access settings are separate Android flows, refreshed on every return. */
@Composable
internal fun OnboardingAccessScreen(onNext: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var revision by remember { mutableIntStateOf(0) }
    var asked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var unavailable by remember { mutableStateOf(false) }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { revision++ }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }
    val allowed = remember(revision) {
        OnboardingAccess.entries.associateWith { it.allowed(context) }
    }
    // Asked as the request itself asks ([rememberHealthConnectPrefill]). Where Health Connect is not
    // on the phone — Android 13 without the app, a ROM without Google's — Next asks for nothing, so
    // the page neither describes an exchange nor says one is offered next.
    val healthConnect = remember {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    }
    fun openSettings(action: String) {
        // Unavailable only when every attempt was refused: see [settingsAttempts].
        unavailable = !settings.openSettingsScreen(action, context.packageName)
    }
    fun request(access: OnboardingAccess) {
        unavailable = false
        if (access.permissions.isNotEmpty()) {
            val missing = access.permissions.filter {
                context.checkSelfPermission(it) !=
                    PackageManager.PERMISSION_GRANTED
            }
            val blocked = accessBlocked(missing, asked) { activity?.shouldShowRequestPermissionRationale(it) }
            if (blocked || missing.isEmpty()) {
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            } else {
                asked = asked + missing
                // Android requires coarse and fine location in the same request, even when
                // approximate location was already granted on an earlier attempt.
                runtime.launch(access.permissions.toList().toTypedArray())
            }
        } else {
            openSettings(access.settingsAction())
        }
    }
    val offered = remember { offeredAccess() }
    OnboardingPage(
        stringResource(R.string.import_access_title),
        // A dot for each of the rows below, large and yellow once it is allowed.
        scene = remember(allowed) {
            CellsScene(
                "access",
                columns = offered.size,
                offered.map { if (allowed[it] == true) DotCell(0.8f, 1f, DotTone.SUN) else DotCell(0.35f, 0.6f) },
                CellMargins(largest = 56f),
                strength = 0.8f,
            )
        },
        share = 0.3f,
        lead = stringResource(accessLeadRes(healthConnect)),
        action = {
            FootButton(stringResource(R.string.common_next), onClick = onNext)
        },
    ) {
        // Next on this page is what opens Health Connect's request, so what the exchange is stands
        // here, above the rows, where it is read before the button is reached: what is imported,
        // what is written back, and that the person chooses. Android's own screen lists the data
        // types and says none of that, and Play asks for it in the app, before the request. The
        // words are the Health Connect card's own, so the two cannot come to say different things.
        // Only where there is a request for Next to open.
        if (healthConnect) {
            Text(stringResource(R.string.sync_health_title), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.sync_health_body),
                Modifier.padding(top = 6.dp, bottom = 20.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
        }
        offered.forEach { access ->
            val granted = allowed[access] == true
            // Not pressed once allowed, rather than a row that swallows the tap: its tick already says why
            // there is nothing left to press.
            PwnRow(
                stringResource(access.title),
                sub = stringResource(access.body),
                icon = access.icon,
                onClick = { request(access) }.takeIf { !granted },
                // A row still to be allowed ends in the arrow every row that opens something has.
                trailing = if (granted) {
                    {
                        Icon(
                            Icons.Filled.CheckCircle,
                            stringResource(R.string.onboarding_allowed),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    null
                },
            )
        }
        // Appears after a settings screen failed to open, with focus still on the row that was
        // tapped, so it is announced rather than left to be found.
        if (unavailable) {
            Text(stringResource(R.string.permission_intro_settings), Modifier.politeLiveRegion(), color = PwnMuted)
        }
    }
}

/**
 * Whether a row's tap opens the app's settings page rather than the system's request: a permission
 * still [missing] that has been [asked] for twice, and for which the platform offers no
 * [rationale] (null while there is no activity to ask).
 *
 * Twice and not once. A dialog closed without an answer is no refusal and leaves the rationale where
 * it was — false until the first refusal — so once would send the second tap to settings while
 * the dialog would still come up. Two refusals are what stops the dialog, and after one
 * the rationale is true, so asking a second time costs a refusal nothing. A permission no dialog
 * shows any more — fixed by policy, or refused twice before [asked], which lives only as long as the
 * page, began counting — costs two taps that do nothing before settings.
 */
internal fun accessBlocked(missing: List<String>, asked: List<String>, rationale: (String) -> Boolean?): Boolean =
    missing.any { permission -> asked.count { it == permission } >= 2 && rationale(permission) == false }

/**
 * The page's opening paragraph: with its last sentence, that Health Connect is offered next, only
 * where it is ([healthConnect]). On a phone without it Next goes straight on, and the sentence
 * would promise a screen that never comes.
 */
internal fun accessLeadRes(healthConnect: Boolean): Int =
    if (healthConnect) R.string.onboarding_access_body else R.string.onboarding_access_body_alone

/**
 * What each attempt at a settings screen carries as its data, in the order they are tried: this
 * app's own row, and for Usage access the plain list after it, which is the null. The platform
 * documents that one screen as taking no input, and builds whose filter has no package scheme
 * refuse the row, so the list is tried rather than telling the person to find it by hand. The other
 * screens are documented to take the package, so there a refusal means the screen is not on the phone.
 */
internal fun settingsAttempts(action: String, packageName: String): List<String?> {
    val own = "package:$packageName"
    return if (action == Settings.ACTION_USAGE_ACCESS_SETTINGS) listOf(own, null) else listOf(own)
}

/**
 * Opens the settings screen [action] by each of its [settingsAttempts] until one is taken, and says
 * whether one was. The one opening for this page and for every Usage access button elsewhere
 * ([openUsageAccess]).
 */
internal fun ActivityResultLauncher<Intent>.openSettingsScreen(action: String, packageName: String): Boolean =
    settingsAttempts(action, packageName).any { data ->
        runCatching { launch(data?.let { Intent(action, it.toUri()) } ?: Intent(action)) }.isSuccess
    }

/** What this Android has to offer: the full-screen alarm has a permission of its own from 14 on. */
private fun offeredAccess(): List<OnboardingAccess> =
    OnboardingAccess.entries.filter { it != OnboardingAccess.FULL_SCREEN || Build.VERSION.SDK_INT >= 34 }

private enum class OnboardingAccess(
    val title: Int,
    val body: Int,
    val icon: ImageVector,
    vararg val permissions: String,
) {
    MOTION(
        R.string.onboarding_motion_title,
        R.string.onboarding_motion_body,
        Icons.AutoMirrored.Outlined.DirectionsWalk,
        Manifest.permission.ACTIVITY_RECOGNITION,
    ),
    NOTIFICATIONS(
        R.string.onboarding_notifications_title,
        R.string.onboarding_notifications_body,
        Icons.Outlined.NotificationsNone,
        Manifest.permission.POST_NOTIFICATIONS,
    ),
    BLUETOOTH(
        R.string.direct_bluetooth_allow,
        R.string.onboarding_bluetooth_body,
        Icons.Outlined.Bluetooth,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
    ),
    LOCATION(
        R.string.track_title,
        R.string.track_permission_needed,
        Icons.Outlined.Place,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ),
    EXACT_ALARMS(R.string.med_alarm_exact_access, R.string.med_alarm_settings_body, Icons.Outlined.Alarm),
    FULL_SCREEN(
        R.string.med_alarm_full_screen_access,
        R.string.med_alarm_settings_body,
        Icons.Outlined.ScreenLockPortrait,
    ),
    USAGE(R.string.profile_open_usage_access, R.string.profile_auto_sleep_body, Icons.Outlined.Bedtime),
    ;

    fun allowed(context: Context): Boolean = when (this) {
        EXACT_ALARMS -> context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        FULL_SCREEN -> MedicineAlarmNotification.fullScreenAllowed(context)

        USAGE -> hasUsageStatsAccess(context)

        NOTIFICATIONS -> context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        // Location counts only once it is precise: a route is recorded from fine location alone
        // (TrackStartActivity, StepService), so after "Approximate" the row still offers the
        // upgrade, which the system's dialog asks for when it is tapped.
        else -> permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    fun settingsAction(): String = when (this) {
        EXACT_ALARMS -> Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM

        FULL_SCREEN -> if (Build.VERSION.SDK_INT >= 34) {
            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT
        } else {
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        }

        USAGE -> Settings.ACTION_USAGE_ACCESS_SETTINGS

        else -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
    }
}

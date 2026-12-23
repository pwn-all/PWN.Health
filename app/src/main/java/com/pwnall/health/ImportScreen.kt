package com.pwnall.health

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the head of the import page is about: the page itself, or the one on Health Connect's history. */
@Composable
private fun ImportHead(importing: Boolean, brought: Boolean, onBack: () -> Unit) {
    val title = stringResource(if (importing) R.string.import_title else R.string.import_apps_title)
    val running = healthSyncRunningState.value || fileImportRunning.collectAsStateWithLifecycle().value
    PwnTopBar(
        title,
        onBack,
        scene = FlowScene(done = brought, running = running),
        share = 0.4f,
    ) {
        // What the exchange does and what it cannot reach, once, behind the question mark.
        if (importing) HelpDot(title) { ImportExplained() }
    }
}

/**
 * How a history kept in another app comes in: Health Connect — how much is allowed, how the last
 * exchange went — with the way to the page that runs the exchange on demand, and the file another app
 * exported, which needs no Health Connect at all. The exchange itself runs at every app start and return.
 */
@Composable
internal fun ImportScreen(modifier: Modifier, profile: UserProfile, onBack: () -> Unit) {
    // The import wizard is a page of this screen rather than a screen of the app: it is reached
    // from the row under Health Connect's own and from nowhere else, and back — the arrow or
    // the gesture — returns here rather than leaving.
    var page by rememberSaveable(stateSaver = DEVICES_PAGE_SAVER) { mutableStateOf(DevicesPage.MAIN) }
    val healthConnectAvailable = rememberHealthConnectStatus() == HealthConnectClient.SDK_AVAILABLE
    // A page restored after the provider went away would open on a client that cannot be built.
    val importing = page == DevicesPage.IMPORT && healthConnectAvailable
    BackHandler(enabled = importing) { page = DevicesPage.MAIN }
    // Held here, above the two pages, because the first leaves composition while the import is open
    // over it: one scroll inside it would come back at the top after every import, and drop the import
    // page in at the offset this page was left at.
    val mainScroll = rememberScrollState()
    val importScroll = rememberSaveable(importing, saver = ScrollState.Saver) { ScrollState(0) }
    val context = LocalContext.current
    val status = healthSyncStatusState.value ?: remember { healthSyncStatus(context) }
    PwnPageHost(sheet = importing, onClose = { page = DevicesPage.MAIN }, modifier = modifier) { pageBase ->
        Column(pageBase.fillMaxSize()) {
            // Each page has a head of its own, whose sheet is where that page's scroll left it.
            key(importing) {
                ImportHead(importing, brought = status.lastSuccessMs > 0L) {
                    if (importing) page = DevicesPage.MAIN else onBack()
                }
            }
            if (importing) {
                // The running flag lives beside the exchange and is private to it; the page
                // is handed its value so a rotation cannot leave "Import now" enabled over a
                // running import.
                ImportWizardPage(profile, syncRunning = healthSyncRunningState.value, scroll = importScroll)
            } else {
                val pick = rememberExportPicker(profile)
                Column(
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .panelVerticalScroll(mainScroll)
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 16.dp),
                ) {
                    HealthConnectSection(profile.birthDate) { page = DevicesPage.IMPORT }
                    // Outside Health Connect's own guard on purpose: a file another app exported is read
                    // off storage and needs no provider, and a phone without one has no other way to
                    // bring a history in.
                    FileImportSection(profile)
                }
                val reading by fileImportRunning.collectAsStateWithLifecycle()
                FootButton(stringResource(R.string.file_import_pick), enabled = !reading, onClick = pick)
            }
        }
    }
}

/**
 * Health Connect as seen from inside the app: what is allowed, when the last exchange ran and how
 * it ended, and the ways back in.
 *
 * The exchange itself runs on its own at every app start and return, so the section carries no plain
 * "sync now"; what it shows is how the last exchange went, and "Try again" appears only when it
 * failed. The import page behind [onHistory] runs one on demand. What cannot be automatic is
 * access, so the section keeps speaking once anything at all is allowed: somebody who ticked steps
 * during onboarding and refused the rest needs a way in the app to allow the rest later, the time
 * of the last exchange, and an error when it fails. Health Connect also stops showing its own dialog
 * after two refusals, so its settings page is the one door that always opens, and the section holds
 * it. The count of allowed grants is a count and not a complaint: allowing steps and refusing the
 * cycle is honoured everywhere else in the app, and here it reads as a number.
 */
@Composable
private fun HealthConnectSection(birthDate: String?, onHistory: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sdkStatus = rememberHealthConnectStatus()
    val client = remember(sdkStatus) {
        if (sdkStatus == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context.applicationContext)
        } else {
            null
        }
    }
    val requested = rememberHealthPermissions(birthDate)
    // The granted set arrives from a binder call, so it is unknown until the answer is in. A query
    // that failed is kept as a failure: defaulting it to "nothing granted" would show Connect to
    // people who are connected.
    var granted by remember { mutableStateOf<Result<Set<String>>?>(null) }
    val launcher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { permissions -> granted = Result.success(permissions) }
    // Asked again at every return to the foreground: Health Connect's own settings page is the
    // other place the grant changes, and this section is what the person comes back to from it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(client, lifecycle) {
        if (client == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Cancellation here is the lifecycle dropping below RESUMED mid-call, not Health
            // Connect refusing to answer: it travels on, so the section does not flash "could not
            // read" on the way out and settle only at the next resume.
            granted = runCatching { client.permissionController.getGrantedPermissions() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }
    // The tap's own flag covers the moment before the launched job has counted itself in; the
    // process-wide one covers the rotation, which resets this composition but not the exchange.
    var retrying by remember { mutableStateOf(false) }

    // What the exchange does is worth reading once, behind the title's circle rather than as a
    // grey paragraph on every visit; the counts, the last exchange and the errors stay on the page.
    SheetSection(
        stringResource(R.string.sync_health_title),
        help = stringResource(R.string.sync_health_body),
        first = true,
    )
    if (client == null) {
        // A phone whose Health Connect is missing or too old is a Play Store update away
        // from working, and silence would read as "this app does not do Health Connect".
        Text(stringResource(syncUnavailableText(sdkStatus)), color = MaterialTheme.colorScheme.error)
        // The update has a door, the store page Health Connect's own guide sends apps to; a
        // phone with no store to open it leaves the line above to say where to go.
        if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
            PwnOutlinedButton(
                onClick = {
                    val store = Intent(Intent.ACTION_VIEW, HEALTH_CONNECT_UPDATE.toUri())
                    val _ = runCatching { context.startActivity(store) }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) { Text(stringResource(R.string.sync_health_update)) }
        }
        return
    }
    HealthConnectRows(
        granted = granted,
        requested = requested,
        status = healthSyncStatusState.value ?: remember { healthSyncStatus(context) },
        running = retrying || healthSyncRunningState.value,
        onAllow = { launcher.launch(requested) },
        onRetry = {
            retrying = true
            scope.launch {
                val db = StepsDb.get(context)
                db.dao().profileNow()?.let { autoSyncHealthConnectIfDue(context, db, it, force = true) }
                retrying = false
            }
        },
        onHistory = onHistory,
    )
}

/**
 * The rows and buttons of a Health Connect that exists. Which buttons appear follows from
 * the two numbers: nothing allowed offers Connect, some allowed offers the rest, a failed exchange
 * offers another go, and the settings page is offered whatever the numbers say.
 */
@Composable
private fun HealthConnectRows(
    granted: Result<Set<String>>?,
    requested: Set<String>,
    status: HealthSyncStatus,
    running: Boolean,
    onAllow: () -> Unit,
    onRetry: () -> Unit,
    onHistory: () -> Unit,
) {
    val context = LocalContext.current
    val allowed = granted?.map { permissions -> permissions.count { it in requested } }
    val allowedCount = allowed?.getOrNull()
    val failed = !running && status.error != null
    val uncountedSource = status.uncountedStepSource
    // One line for the exchange, whose words change in place: running, then how it ended. A
    // greyed "Try again" alone would be the only sign of a run, and the outcome would replace it in
    // silence; as one live node, the change is spoken and the running state is written out in words.
    PwnRow(
        stringResource(R.string.sync_health_open),
        Modifier.politeLiveRegion(),
        sub = when {
            running -> stringResource(R.string.m3_sync_health_running)

            failed -> null

            status.lastSuccessMs > 0L -> stringResource(
                R.string.sync_health_last_exchange,
                DateUtils.getRelativeTimeSpanString(
                    status.lastSuccessMs,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                ),
                status.imported,
                status.exported,
            )

            else -> stringResource(R.string.sync_health_not_synced)
        },
        icon = Icons.Outlined.Sync,
        onClick = { context.openHealthConnect(manageData = uncountedSource != null) },
    )
    // The raw error is an exception class and an English platform message; it stays in
    // the preferences as a lead, and the page says what kind of failure it was.
    if (failed) {
        Fault(
            stringResource(R.string.sync_health_last_failed, stringResource(status.errorKind.reasonRes())),
            Modifier.politeLiveRegion(),
        )
    }
    if (status.error == null) {
        // The exchange ran and was refused this one type. Without this line the day simply reads zero
        // and the page reports a success: the person is told the steps are not there, when what
        // happened is that nobody was allowed to look.
        if (status.stepsBlocked) Fault(stringResource(R.string.sync_health_steps_blocked))
        if (status.stepsWriteBlocked) Fault(stringResource(R.string.sync_health_steps_write_blocked))
        // Records Health Connect holds and counts in no total. Nothing in the app can put an app on
        // that list — it is the person's, and only Health Connect's own screen changes it — so naming
        // the app and the screen is the whole of what can be done.
        uncountedSource?.let {
            Fault(stringResource(R.string.sync_health_steps_uncounted, installedAppName(context, it)))
        }
    }
    val incomplete = allowedCount != null && allowedCount < requested.size
    PwnRow(
        stringResource(R.string.import_access_title),
        sub = when {
            allowed == null -> null
            allowedCount == null -> stringResource(R.string.sync_health_permissions_unreadable)
            else -> stringResource(R.string.sync_health_allowed, allowedCount, requested.size)
        },
        icon = Icons.Outlined.VerifiedUser,
        trailing = if (incomplete) {
            {
                TextButton(onClick = onAllow) {
                    Text(
                        stringResource(
                            if (allowedCount == 0) R.string.sync_connect else R.string.sync_health_allow_more,
                        ),
                    )
                }
            }
        } else {
            null
        },
    )
    PwnRow(
        stringResource(R.string.import_title),
        sub = stringResource(R.string.import_door_body),
        icon = Icons.Outlined.History,
        rule = status.error != null,
        onClick = onHistory,
    )
    if (status.error != null) {
        PwnOutlinedButton(
            onClick = onRetry,
            enabled = !running,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        ) { Text(stringResource(R.string.sync_health_retry)) }
    }
}

@Composable
private fun Fault(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error)
}

/**
 * Health Connect's own page. When a source is going uncounted it is the manage-data screen
 * instead: the source list is on it, and the page has just asked the person to go there.
 *
 * Two actions for one door. `ACTION_HEALTH_CONNECT_SETTINGS` is the pre-Android-14
 * APK's own action; from 14 Health Connect is part of the platform and answers to
 * `HEALTH_HOME_SETTINGS` instead, and nothing on such a device resolves the older one —
 * so that one alone would open nothing at all on every version above the app's minimum.
 * Tried in turn, newest first, because minSdk 33 still reaches the APK. A Health Connect with no
 * settings page to open is ignored rather than shown twice.
 */
private fun Context.openHealthConnect(manageData: Boolean) {
    val doors = if (manageData) {
        listOf(HealthConnectClient.getHealthConnectManageDataIntent(this))
    } else {
        listOf(
            Intent(ACTION_HEALTH_HOME_SETTINGS),
            @Suppress("DEPRECATION")
            Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS),
        )
    }
    for (door in doors) {
        if (runCatching { startActivity(door) }.isSuccess) break
    }
}

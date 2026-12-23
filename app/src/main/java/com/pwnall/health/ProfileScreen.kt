package com.pwnall.health

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.time.format.TextStyle
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.system.exitProcess

private enum class ProfileSection {
    MAIN,
    SUMMARY,
    SETTINGS,
    THEME,
    SECURITY,
    DATA,
    SOURCES,
    HEALTH,
    ALLERGIES,
    MEDAL,
    ABOUT,
    ;

    /** The page this one was opened from, which is where back leads. */
    val up: ProfileSection
        get() = when (this) {
            THEME, SECURITY, ABOUT -> SETTINGS
            ALLERGIES -> HEALTH
            else -> MAIN
        }

    val ground: PwnGround
        get() = when (this) {
            HEALTH -> PwnGround.TEAL
            ALLERGIES -> PwnGround.FOREST
            SECURITY, DATA -> PwnGround.SLATE
            SOURCES -> PwnGround.AZURE
            else -> PwnGround.BLUE
        }
}

/** The sections that read the journal itself; the others, and the front page, never ask for its rows. */
private val JOURNAL_SECTIONS = setOf(ProfileSection.SOURCES, ProfileSection.HEALTH)

/** An enum is not one of the types a Bundle knows, so the open section travels as its name. */
private val SECTION_SAVER: Saver<ProfileSection, String> =
    Saver(save = { it.name }, restore = { ProfileSection.valueOf(it) })

// Two counts in one sentence: a <plurals> declines one quantity, so each noun gets its own.
private fun Resources.backupSummary(@StringRes template: Int, summary: BackupSummary): String =
    getString(
        template,
        getQuantityString(R.plurals.backup_days, summary.days, summary.days),
        getQuantityString(R.plurals.backup_records, summary.journalEntries, summary.journalEntries),
    ) + (if (summary.photosLost > 0) "\n" + getString(R.string.backup_photos_lost, summary.photosLost) else "") +
        heldBackLine(summary)

@Composable
fun ProfileScreen(
    modifier: Modifier,
    profile: UserProfile,
    baseProfile: UserProfile,
    onLabs: () -> Unit,
    onDevices: () -> Unit,
    onImport: () -> Unit,
    onSensors: () -> Unit,
    onPain: () -> Unit,
    onLevels: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val scope = rememberCoroutineScope()
    val days by remember { dao.daysSince("0000-01-01") }.collectAsStateWithLifecycle(emptyList())
    // Saveable, not remembered: these are the unsaved form, and a rotation while reading the long
    // explanations under it would otherwise hand back the stored profile with the edits gone.
    var unitSystem by rememberSaveable(baseProfile) { mutableStateOf(baseProfile.unitSystem) }
    var goal by rememberSaveable(baseProfile) { mutableIntStateOf(baseProfile.dailyStepGoal.toInt()) }
    var automaticSleepDetection by rememberSaveable(baseProfile) {
        mutableStateOf(baseProfile.automaticSleepDetection)
    }
    var energyGoal by rememberSaveable(baseProfile) { mutableStateOf(baseProfile.energyGoal) }
    var remindersEnabled by rememberSaveable(baseProfile) { mutableStateOf(baseProfile.remindersEnabled) }
    var usageAccessGranted by remember { mutableStateOf(hasUsageStatsAccess(context)) }
    val activity = LocalActivity.current
    // Asked again on every return: a screen lock is set in the phone's own settings, over this page.
    var lockAvailable by remember { mutableStateOf(AppLock.available(context)) }
    LifecycleResumeEffect(Unit) {
        lockAvailable = AppLock.available(context)
        onPauseOrDispose {}
    }
    var lockEnabled by remember { mutableStateOf(AppLock.enabled(context)) }
    // The switch's own answer; with the lock on, the window is secure whatever it says.
    var lockSecure by remember { mutableStateOf(AppLock.blocksScreenshots(context)) }
    // The encryption switch is read once and moved here; the file is only touched at the next
    // start, so there is nothing about it to observe. The error is the last start's, kept until the
    // switch moves again.
    var dbEncryption by remember { mutableStateOf(DatabaseEncryption.state(context)) }
    var dbEncryptionError by remember { mutableStateOf(DatabaseEncryption.lastError(context)) }
    // What waits beside the database in use, if anything ([SetAside]): read once, off the main thread
    // as it lists the databases folder, and again when a copy has been let go of, since a copy of
    // another kind may be waiting behind it.
    var setAside by remember { mutableStateOf<SetAside?>(null) }
    LaunchedEffect(Unit) { setAside = withContext(Dispatchers.IO) { DatabaseEncryption.setAside(context) } }
    // Every message written here — "Saved", the import's summary — takes itself back down after
    // the same window a quick log's tick is shown for, rather than sitting under the section until
    // the page is left, long after the thing it reported had happened.
    var status by rememberStatusLine()
    // A failure is not written into [status]: the tick there is green and gone in three seconds,
    // and "the backup was not made" is neither. It stays, under the error's mark, until it is tapped
    // away, replaced by the next report, or the section is left.
    var failure by remember { mutableStateOf<String?>(null) }

    fun confirm(message: String) {
        failure = null
        status = message
    }

    fun fail(message: String) {
        status = null
        failure = message
    }
    // An export's or an import's last word, said by whichever page is standing when it lands.
    LaunchedEffect(Unit) {
        backupReport.filterNotNull().collect { report ->
            if (report.failed) fail(report.text) else confirm(report.text)
            backupReport.compareAndSet(report, null)
        }
    }
    // Read from the preferences rather than held: the worker writes them in the background at three
    // in the morning, with no screen composed, so they are read again whenever a run ends, a
    // section opens or the status line changes — the three moments they can have moved.
    var lastExportMs by remember { mutableStateOf(AutoBackup.lastExportMs(context)) }
    var autoBackup by remember { mutableStateOf(AutoBackup.state(context)) }
    val autoRuns by remember { AutoBackup.runs(context) }.collectAsStateWithLifecycle(emptyList())
    val backupAge = backupAgeDays(lastExportMs, LocalDate.now(), ZoneId.systemDefault())
    // Only a tree that came back turns the switch on; a picker dismissed leaves it as it was.
    val pickBackupFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let {
            if (!AutoBackup.enable(context, it)) fail(resources.getString(R.string.backup_auto_folder_gone))
            autoBackup = AutoBackup.state(context)
        }
    }
    var protectExport by rememberSaveable { mutableStateOf(false) }
    // A protected backup that was picked and staged, waiting for the password that opens it.
    var lockedImport by remember { mutableStateOf<LockedImport?>(null) }
    var importPassword by remember { mutableStateOf("") }
    // A wrong password is said on the field it was typed into, beside the button that tried it.
    var importPasswordRejected by remember { mutableStateOf(false) }
    // The process's word, not this composition's: see [backupImportRunning].
    val importing by backupImportRunning.collectAsStateWithLifecycle()
    val fileImporting by fileImportRunning.collectAsStateWithLifecycle()
    val exporting by backupExportRunning.collectAsStateWithLifecycle()
    // The doors to [closeForDatabaseChange] stay shut while something is still writing, because the
    // close ends the process under it: a backup's photographs are put back after its rows commit, and
    // an import, an export or an exchange cut off halfway is reported nowhere.
    val writing = importing || fileImporting || exporting || healthSyncRunningState.value
    var section by rememberSaveable(stateSaver = SECTION_SAVER) {
        mutableStateOf(ProfileSection.MAIN)
    }
    // The export's password lives in plain memory for as long as the section does, never in saved
    // state: a Bundle outlives the screen and is the wrong place for a secret. Keyed by the section,
    // or it would stay typed for as long as the tab did, an eye's tap from being read by the next hand.
    var exportPassword by remember(section) { mutableStateOf("") }
    var exportPasswordRepeat by remember(section) { mutableStateOf("") }
    // The whole journal, and only while a section that reads it is open. Collected from the moment
    // the tab is, it would have the front page — a menu — read every row ever written into memory,
    // and again on every write, to learn whether there was one. Null until the rows
    // arrive, so that a section opening does not take "not read yet" for "nothing written".
    val readsJournal = section in JOURNAL_SECTIONS
    val journal by remember(readsJournal) {
        if (readsJournal) dao.journalBetween("0000-01-01", "9999-12-31") else flowOf<List<JournalEntry>?>(null)
    }.collectAsStateWithLifecycle(null)
    val bodyFat by remember { dao.latestBodyFat() }.collectAsStateWithLifecycle(null)
    // What the front page asks of the journal: whether there is anything in it to lose. Counted
    // again whenever a section opens or closes — an import or a first record happens behind one.
    val hasRecords by produceState(false, section) { value = dao.journalCount() > 0 }
    LaunchedEffect(autoRuns, status, section) {
        lastExportMs = AutoBackup.lastExportMs(context)
        autoBackup = AutoBackup.state(context)
    }

    // The five answers above that wait for the Save button, against what is stored. The lock, the
    // screenshot block and the encryption switch save on the spot and are not part of it.
    val settingsDirty = unitSystem != baseProfile.unitSystem ||
        goal.toLong() != baseProfile.dailyStepGoal ||
        automaticSleepDetection != baseProfile.automaticSleepDetection ||
        energyGoal != baseProfile.energyGoal ||
        remindersEnabled != baseProfile.remindersEnabled
    val saveSettings: () -> Unit = {
        // The answers as they stood at the tap: a switch moved while the write is under way is a
        // change not yet saved, and the reminders follow what was.
        val saved = baseProfile.copy(
            unitSystem = unitSystem,
            dailyStepGoal = goal.toLong(),
            automaticSleepDetection = automaticSleepDetection,
            energyGoal = energyGoal,
            remindersEnabled = remindersEnabled,
        )
        scope.launch {
            // Like every other write on this page: a tab tapped straight after Save leaves the page,
            // not the answers half-applied — saved with the reminders still as they were.
            withContext(NonCancellable) {
                if (runCatchingCancellable { db.saveProfile(saved) }.isFailure) {
                    fail(resources.getString(R.string.quick_log_not_saved))
                    return@withContext
                }
                Reminders.apply(context, saved.remindersEnabled)
                if (saved.automaticSleepDetection && hasUsageStatsAccess(context)) {
                    withContext(Dispatchers.IO) { detectEstimatedSleep(context) }
                }
                confirm(resources.getString(R.string.profile_saved))
            }
        }
    }

    // The switch turned on without Usage access opens that screen and stays off: it goes on only
    // when the access comes back granted.
    var wantsAutoSleep by rememberSaveable { mutableStateOf(false) }
    val requestUsageAccess = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        usageAccessGranted = hasUsageStatsAccess(context)
        if (wantsAutoSleep && usageAccessGranted) automaticSleepDetection = true
        wantsAutoSleep = false
    }

    // One writer for both export doors: the plain JSON and, behind a password, the same JSON
    // encrypted on its way out. Either is spooled in the cache and copied to the document after.
    val exportTo: (Uri, CharArray?) -> Unit = { uri, password ->
        scope.launch {
            withContext(NonCancellable) {
                // The password lives only in memory, and an Activity recreated under the picker
                // comes back without it. A file sealed under nothing is not written at all: the
                // empty document the picker already created is removed, and the failure card says why.
                backupReport.value = if (password != null && password.all(Char::isWhitespace)) {
                    withContext(Dispatchers.IO) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    }
                    BackupReport(resources.getString(R.string.profile_export_retype), failed = true)
                } else {
                    runCatching { whileExporting { exportSpooled(context, db, uri, password) } }.fold(
                        onSuccess = {
                            BackupReport(resources.backupSummary(R.string.profile_exported, it), failed = false)
                        },
                        onFailure = {
                            BackupReport(
                                resources.getString(R.string.profile_export_error, it.message ?: ""),
                                failed = true,
                            )
                        },
                    )
                }
                // The copy the picker's answer was handed; the field's own String cannot be wiped.
                password?.fill(Char(0))
                lastExportMs = AutoBackup.lastExportMs(context)
            }
        }
    }
    // The damaged database, zipped with its log into a document of the person's choosing: the app's
    // private storage is out of their reach, and the file is of use only where something can read it.
    val saveDamagedCopy = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        uri?.let { document ->
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val opened = context.contentResolver.openOutputStream(document, "wt")
                        (
                            opened ?: throw FileNotFoundException(
                                resources.getString(R.string.file_import_unopenable),
                            )
                            ).use { out ->
                            DatabaseEncryption.writeDamagedCopies(context, out)
                        }
                    }
                }.fold(
                    onSuccess = { confirm(resources.getString(R.string.db_damaged_saved)) },
                    onFailure = { fail(resources.getString(R.string.profile_export_error, it.message ?: "")) },
                )
            }
        }
    }
    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let { exportTo(it, null) } }
    val createLockedBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        uri?.let {
            exportTo(it, exportPassword.toCharArray())
            // Off the page once the export has its copy: kept typed after the file is written, it would stand
            // an eye's tap from being read for as long as the section stayed open. An export that
            // fails asks for it again, as one whose window was rebuilt under the picker does.
            exportPassword = ""
            exportPasswordRepeat = ""
        }
    }

    fun reportImport(result: Result<ImportOutcome>) {
        backupReport.value = result.fold(
            onSuccess = { outcome ->
                BackupReport(
                    when (outcome) {
                        is ImportOutcome.Merged -> resources.backupSummary(R.string.profile_imported, outcome.summary)

                        is ImportOutcome.Profile -> resources.getString(
                            if (outcome.found) R.string.profile_profile_restored else R.string.profile_profile_absent,
                        )
                    },
                    failed = false,
                )
            },
            onFailure = { BackupReport(importFailureText(resources, it), failed = true) },
        )
    }
    // Both import doors come through here. The document is staged locally first: the import is one
    // transaction, and a document provider can be a cloud folder — reading it from inside the
    // transaction would hold the database for as long as the network takes, while the step service
    // is trying to write the walk happening at that moment. A protected file stops here and waits
    // for its password; a plain one is imported at once.
    //
    // Both doors, and the password's button after them, run inside [asOnlyBackupImport]: the buttons
    // go grey while an import runs, but a tap can land before the page is drawn again, and a picker
    // opened earlier can still hand over its file. Either is then left undone, not run beside it.
    val pickBackup: (Uri, Boolean) -> Unit = { uri, profileOnly ->
        failure = null
        scope.launch {
            withContext(NonCancellable) {
                asOnlyBackupImport {
                    val staged = withContext(Dispatchers.IO) { runCatching { stageDocument(context, uri) } }
                        .getOrElse {
                            val reason = it.message ?: it.javaClass.simpleName
                            backupReport.value =
                                BackupReport(resources.getString(R.string.profile_import_error, reason), failed = true)
                            return@asOnlyBackupImport
                        }
                    // A staged file that cannot be read back is what the plain import below then says.
                    val encrypted =
                        withContext(Dispatchers.IO) { runCatching { staged.isEncryptedBackup() }.getOrDefault(false) }
                    if (encrypted && !scope.isActive) {
                        // The page turned on its side, or left, while the copy was made: its password
                        // card went with it, and so does the copy, rather than wait in the cache for
                        // [sweepExportLeftovers]. On the main thread, as the page's onDispose is.
                        staged.delete()
                    } else if (encrypted) {
                        lockedImport?.staged?.delete()
                        lockedImport = LockedImport(staged, profileOnly)
                        importPassword = ""
                        importPasswordRejected = false
                    } else {
                        // The file chosen now is the one wanted: a protected one still waiting for its
                        // password goes, or its card would later run an import nobody is asking for.
                        lockedImport?.takeUnless { it.claimed }?.let { waiting ->
                            waiting.staged.delete()
                            lockedImport = null
                            importPassword = ""
                            importPasswordRejected = false
                        }
                        reportImport(runCatching { importStaged(context, db, staged, null, profileOnly) })
                        staged.delete()
                    }
                }
            }
        }
    }
    val unlockImport: () -> Unit = {
        // Once: a second tap before the page has redrawn the button as busy finds the file taken.
        lockedImport?.takeUnless { it.claimed }?.let { locked ->
            failure = null
            locked.claimed = true
            // Undispatched, so the import is under way, beyond the page's cancelling, before the tap returns:
            // a page gone before a dispatched start would leave the file claimed by nothing.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    asOnlyBackupImport {
                        val typed = importPassword.toCharArray()
                        val result = runCatching { importStaged(context, db, locked.staged, typed, locked.profileOnly) }
                        typed.fill(Char(0))
                        // A wrong password keeps the file for another try, and is said on the field
                        // rather than over the page; anything else is reported and done with — see
                        // [keepsLockedImport] for the page that went while the password was tried.
                        // Kept only for a page still there to type it again into.
                        if (keepsLockedImport(result.exceptionOrNull(), locked.staged.exists() && scope.isActive)) {
                            importPasswordRejected = true
                        } else {
                            reportImport(result)
                            locked.staged.delete()
                            lockedImport = null
                            importPassword = ""
                        }
                    }
                    // Refused while another import ran, or done: the page owns the file again — or,
                    // gone while it waited, leaves it to nobody.
                    locked.claimed = false
                    if (!scope.isActive) locked.staged.delete()
                }
            }
        }
    }
    val dropLockedImport: () -> Unit = drop@{
        if (lockedImport?.claimed == true) return@drop
        lockedImport?.staged?.delete()
        lockedImport = null
        importPassword = ""
        importPasswordRejected = false
    }
    // The staged copy is the size of the whole backup and lives in the cache: a screen that goes
    // away — another tab, a rotation — takes it along rather than leaving it for the OS to find.
    DisposableEffect(Unit) {
        onDispose { lockedImport?.takeUnless { it.claimed }?.staged?.delete() }
    }
    // Its own picker, because it is its own decision: the merge deliberately leaves the profile
    // alone, and replacing a set of answers that carry no timestamps is something to ask for rather
    // than to receive.
    val openProfileBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { pickBackup(it, true) }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { pickBackup(it, false) }
    }

    val today = rememberToday()
    val bmiValue = bmi(profile.weightKg, profile.heightCm)
    val resting = restingCaloriesPerDay(profile, today)
    // The budget's own figure, not resting energy times an activity factor: the home screen
    // measures movement and credits it as it happens, so its target is built on a sedentary base,
    // and a second daily need on this page — 300 kcal apart from the first — would be two answers
    // to one question.
    val dailyNeed = energyBudget(profile, today).targetKcal
    val imperial = profile.imperial
    val weightText = if (imperial) {
        "${imperialWeight(profile.weightKg).shown()} ${stringResource(R.string.unit_lb)}"
    } else {
        "${profile.weightKg.shown()} ${stringResource(R.string.unit_kg)}"
    }
    val heightText = if (imperial) {
        imperialHeight(profile.heightCm)
    } else {
        "${profile.heightCm} ${stringResource(R.string.unit_cm)}"
    }

    val activeDays = days.count { it.steps > 0 }
    // The ladder is a calendar year's climb and empties every 1st of January, so the total printed
    // under it is that year's as well: a lifetime figure over medals that reset would be two
    // different counts on one card.
    val year = Year.now().value
    val yearSteps = remember(days, year) {
        days.filter { it.day.startsWith("$year-") }.sumOf(DaySteps::steps)
    }
    val badges = remember(days, year) { stepAchievements(days, year) }

    // Sections are internal state the app's history knows nothing about, so they answer the back
    // gesture here, before the app's own handler takes it for its trail.
    BackHandler(enabled = section != ProfileSection.MAIN) { section = section.up }
    LaunchedEffect(section) { failure = null }
    var medal by rememberSaveable { mutableLongStateOf(STEP_MEDALS.first()) }
    val xp = rememberAnnualXp(today)
    val body: @Composable ColumnScope.() -> Unit = {
        when (section) {
            ProfileSection.MAIN -> {
                YearGrid(
                    days,
                    profile.dailyStepGoal,
                    stringResource(R.string.achievement_year_value, yearSteps.formatted()),
                )
                StepMedals(badges, null) {
                    medal = it
                    section = ProfileSection.MEDAL
                }
                PwnRow(
                    stringResource(R.string.level_screen_title),
                    sub = stringResource(R.string.level_year_xp, xp.total.formatted()),
                    icon = Icons.Outlined.EmojiEvents,
                    onClick = onLevels,
                )
                // One row, and only when there is something to lose and no recent copy of it: a journal
                // with nothing in it has nothing to back up, and a month is how long a phone's worth of
                // records can reasonably go without one before the page should say so.
                if (hasRecords && backupNeedsAttention(backupAge, autoBackup.error)) {
                    PwnRow(
                        backupAgeText(backupAge),
                        // A failed nightly copy is named, with the reason the worker wrote
                        // down: "switch on the daily one" is no advice when it is on.
                        sub = autoBackup.error?.let { stringResource(R.string.backup_auto_failed, it) }
                            ?: stringResource(R.string.backup_nudge_body),
                        icon = Icons.Outlined.FileDownload,
                        onClick = { section = ProfileSection.DATA },
                    )
                }
                Spacer(Modifier.height(14.dp))
                // A database set aside beside the one in use ([SetAside]): this phone's own, which can be
                // opened again; one no key here opens, for which the export is the way back; or a damaged
                // one, which can be saved out to a file. Forgetting it is the other answer each time, and
                // it is the person's.
                setAside?.let { kind ->
                    SetAsideCard(
                        kind = kind,
                        actionEnabled = kind != SetAside.OWN || !writing,
                        onAction = {
                            when (kind) {
                                // A wish for the next start, like the switch's: the files change
                                // places before anything holds them open, so the app closes.
                                SetAside.OWN -> scope.launch {
                                    // Closed only once the wish is on the disk, or the
                                    // next start would not know what it was closed for.
                                    if (DatabaseEncryption.requestReturn(context)) {
                                        activity?.let(::closeForDatabaseChange)
                                    } else {
                                        // Said here, on the front page the card stands on.
                                        fail(
                                            resources.getString(
                                                R.string.db_encrypt_error,
                                                resources.getString(EncryptionFailure.STORAGE.text),
                                            ),
                                        )
                                    }
                                }

                                SetAside.LOCKED -> section = ProfileSection.DATA

                                SetAside.DAMAGED -> saveDamagedCopy.launch("pwn-health-damaged-database.zip")
                            }
                        },
                        // A whole database and its logs deleted: disk work, kept off the main thread.
                        onForget = {
                            scope.launch {
                                setAside = withContext(NonCancellable + Dispatchers.IO) {
                                    DatabaseEncryption.forget(context, kind)
                                    DatabaseEncryption.setAside(context)
                                }
                            }
                        },
                    )
                    Spacer(Modifier.height(14.dp))
                }
                ProfileDoors(backupAgeText(backupAge), onDevices) { section = it }
                Spacer(Modifier.height(10.dp))
                // A history kept in another app comes in here: through Health Connect, or as
                // the file that app exports. Not on the Bluetooth page, which is for a device
                // in the room.
                PwnRow(
                    stringResource(R.string.import_apps_title),
                    sub = stringResource(R.string.import_apps_menu_body),
                    icon = Icons.Outlined.FileUpload,
                    onClick = onImport,
                )
                // Which device or app wrote the number in front of me: the question that follows
                // connecting a second one.
                PwnRow(
                    stringResource(R.string.sources_title),
                    sub = stringResource(R.string.sources_menu_body),
                    icon = Icons.Outlined.Layers,
                    onClick = { section = ProfileSection.SOURCES },
                )
                PwnRow(
                    stringResource(R.string.profile_local_card_title),
                    sub = stringResource(R.string.profile_local_card_body),
                    icon = Icons.Outlined.VerifiedUser,
                    rule = false,
                )
            }

            ProfileSection.SUMMARY -> {
                PwnRow(stringResource(R.string.weight), trailing = { RowFigure(weightText) })
                PwnRow(stringResource(R.string.height), trailing = { RowFigure(heightText) })
                // The body fat a smart scale's impedance gives, kept as a figure of its own
                // rather than in a note.
                bodyFat?.let { read ->
                    val share = "${read.percent.shown()} ${stringResource(R.string.labs_unit_percent)}"
                    // Of the weight it was read at: a percentage of another day's is nobody's.
                    val mass = read.weightKg?.let { kg ->
                        val fat = fatMassKg(kg, read.percent)
                        "${(if (imperial) imperialWeight(fat) else fat).shown()} " +
                            stringResource(if (imperial) R.string.unit_lb else R.string.unit_kg)
                    }
                    SheetSection(
                        stringResource(R.string.body_fat_title),
                        help = stringResource(R.string.body_fat_note),
                        trailing = listOfNotNull(share, mass).joinToString(" · "),
                    )
                }
                SheetSection(
                    stringResource(R.string.profile_energy_guide),
                    help = stringResource(R.string.profile_energy_note),
                    trailing = stringResource(R.string.profile_kcal_day),
                )
                StatRow(
                    listOf(
                        "%.0f".format(resting) to stringResource(R.string.profile_rest),
                        "%.0f".format(dailyNeed) to stringResource(R.string.profile_energy_guide),
                        activeDays.toLong().formatted() to
                            "${stringResource(R.string.profile_days)} ${stringResource(R.string.profile_with_steps)}",
                    ),
                )
            }

            ProfileSection.SETTINGS -> {
                GoalPicker(goal) { goal = it }
                // Asked of an adult only: under eighteen the goal moves neither the budget, the advice
                // nor the step recommendation ([coachedEnergyGoal]), and a choice that changes nothing
                // is not offered.
                if (energyGoalOffered(profile.birthDate, today)) {
                    SheetSection(stringResource(R.string.goal_energy))
                    ChipChoice(
                        listOf(R.string.goal_maintain, R.string.goal_lose, R.string.goal_gain)
                            .map { stringResource(it) },
                        ENERGY_GOALS.indexOf(energyGoal).coerceAtLeast(0),
                    ) { energyGoal = ENERGY_GOALS[it] }
                    // Kept as chosen and not acted on for now, which it would otherwise never say.
                    val held = LocalCycleBody.current.nourishesTwoOn(today) ||
                        coachedEnergyGoal(profile.copy(energyGoal = energyGoal), today) != energyGoal
                    if (held && energyGoal != "MAINTAIN") MutedNote(stringResource(R.string.goal_on_hold))
                }
                SheetSection(stringResource(R.string.measurement_system))
                PwnSegmentedControl(
                    options = listOf(
                        stringResource(R.string.measurement_metric) to null,
                        stringResource(R.string.measurement_imperial) to null,
                    ),
                    selected = if (unitSystem == "METRIC") 0 else 1,
                    onSelected = { unitSystem = if (it == 0) "METRIC" else "IMPERIAL" },
                )
                Spacer(Modifier.height(14.dp))
                PwnSwitchRow(
                    title = stringResource(R.string.reminders_title),
                    body = stringResource(R.string.reminders_body),
                    checked = remindersEnabled,
                    onCheckedChange = { remindersEnabled = it },
                    contentPadding = SWITCH_PADDING,
                )
                if (remindersEnabled) MedicineAlarmSettings()
                SheetRule()
                PwnSwitchRow(
                    title = stringResource(R.string.profile_auto_sleep_title),
                    help = stringResource(R.string.profile_auto_sleep_body),
                    body = stringResource(
                        if (usageAccessGranted) {
                            R.string.profile_usage_access_granted
                        } else {
                            R.string.profile_usage_access_required
                        },
                    ),
                    checked = automaticSleepDetection && usageAccessGranted,
                    onCheckedChange = { on ->
                        if (on && !hasUsageStatsAccess(context)) {
                            wantsAutoSleep = true
                            requestUsageAccess.openUsageAccess(context)
                        } else {
                            automaticSleepDetection = on
                        }
                    },
                    contentPadding = SWITCH_PADDING,
                )
                if (!usageAccessGranted) {
                    PwnOutlinedButton(
                        onClick = { requestUsageAccess.openUsageAccess(context) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    ) { Text(stringResource(R.string.profile_open_usage_access)) }
                }
                SheetRule()
                val themePreferences = LocalThemePreferences.current
                PwnSwitchRow(
                    title = stringResource(R.string.map_solid_title),
                    body = stringResource(R.string.map_solid_body),
                    checked = themePreferences.solidMap,
                    onCheckedChange = themePreferences::saveSolidMap,
                    contentPadding = SWITCH_PADDING,
                )
                SheetRule()
                PwnRow(
                    stringResource(R.string.security_title),
                    sub = stringResource(R.string.security_body),
                    icon = Icons.Outlined.Fingerprint,
                    onClick = { section = ProfileSection.SECURITY },
                )
                PwnRow(
                    stringResource(R.string.theme_title),
                    sub = stringResource(R.string.theme_description),
                    icon = Icons.Outlined.Palette,
                    onClick = { section = ProfileSection.THEME },
                )
                // Under the settings rather than among the front page's doors: what a build is
                // and whom to write to are things looked for, not things looked at.
                val version = remember { appVersion(context) }
                PwnRow(
                    stringResource(R.string.about_title),
                    sub = stringResource(R.string.about_version, version.name, version.code),
                    icon = Icons.Outlined.Info,
                    rule = false,
                    onClick = { section = ProfileSection.ABOUT },
                )
            }

            ProfileSection.THEME -> ThemeSettingsSection()

            // Saved on the spot rather than with the settings' button: switching any of it off has to pass
            // the prompt first, and a setting you just authenticated for should not then be lost by
            // leaving the screen without saving.
            ProfileSection.SECURITY -> {
                PwnSwitchRow(
                    title = stringResource(R.string.lock_title),
                    body = stringResource(
                        if (lockAvailable) R.string.lock_body else R.string.lock_unavailable,
                    ),
                    checked = lockEnabled,
                    enabled = lockAvailable && activity != null,
                    onCheckedChange = { on ->
                        // Through the prompt both ways: on, to prove the lock can
                        // be opened before it is put on; off, because whoever was
                        // handed the phone with the app open could otherwise take it
                        // off with a tap, and find it open the next time too. The lock
                        // carries FLAG_SECURE with it, and the window is already
                        // up, so the flag follows the switch at once.
                        activity?.let {
                            AppLock.prompt(it) { ok ->
                                if (ok) {
                                    lockEnabled = on
                                    AppLock.setEnabled(context, on)
                                    // The answer the lock asks for: a window shut
                                    // under the prompt opens on it as well.
                                    AppLock.unlocked.value = true
                                }
                                AppLock.applySecure(it)
                            }
                        }
                    },
                    contentPadding = SWITCH_PADDING,
                )
                SheetRule()
                // Shown on and held there while the lock is on: the recents thumbnail
                // of a locked app is the one place its numbers could still be read.
                PwnSwitchRow(
                    title = stringResource(R.string.lock_secure_title),
                    body = stringResource(
                        if (lockEnabled) {
                            R.string.lock_secure_with_lock
                        } else {
                            R.string.lock_secure_body
                        },
                    ),
                    checked = lockSecure || lockEnabled,
                    enabled = !lockEnabled,
                    onCheckedChange = { on ->
                        lockSecure = on
                        AppLock.setSecure(context, on)
                        // The window is already up, so the flag has to be set on it now.
                        activity?.let { AppLock.applySecure(it) }
                    },
                    contentPadding = SWITCH_PADDING,
                )
                SheetRule()
                // The file at rest, which the two switches above do nothing for: a lock
                // on the screen leaves steps.db readable to whatever reads the storage.
                // Off by default for the reason written behind its question mark, and only a wish until
                // the next start — the file is never rewritten under a running Room.
                PwnSwitchRow(
                    title = stringResource(R.string.db_encrypt_title),
                    help = stringResource(R.string.db_encrypt_body),
                    checked = dbEncryption.wantsCipher,
                    onCheckedChange = { on ->
                        val move: () -> Unit = {
                            scope.launch {
                                val moved = DatabaseEncryption.request(context, on)
                                dbEncryption = moved ?: dbEncryption
                                dbEncryptionError = resources.getString(
                                    EncryptionFailure.STORAGE.text,
                                ).takeIf { moved == null }
                            }
                        }
                        // Taken off behind the lock's own question while the
                        // lock is on, as the lock itself is.
                        if (on || !lockEnabled) {
                            move()
                        } else {
                            activity?.let { host ->
                                AppLock.prompt(host) { ok ->
                                    if (ok) {
                                        move()
                                        AppLock.unlocked.value = true
                                    }
                                }
                            }
                        }
                    },
                    contentPadding = SWITCH_PADDING,
                )
                // The switch promises noise to whoever reads the storage; the daily
                // copies are the same record in plain text, and with both on
                // nothing else would say the two together.
                plainCopyWarning(dbEncryption.wantsCipher, autoBackup.folder != null)?.let {
                    Text(stringResource(it), color = PwnWarn, style = MaterialTheme.typography.bodySmall)
                }
                dbEncryptionError?.let {
                    Text(
                        stringResource(R.string.db_encrypt_error, it),
                        color = PwnWarn,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (dbEncryption.pending) {
                    Button(
                        onClick = { activity?.let(::closeForDatabaseChange) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        enabled = !writing,
                    ) { Text(stringResource(R.string.db_encrypt_restart)) }
                }
            }

            ProfileSection.ABOUT -> AboutSection(profile, lockEnabled, onSensors, onStatus = ::confirm)

            // A page of its own, with its own heading and foot: see [MedalPages] below.
            ProfileSection.MEDAL -> Unit

            ProfileSection.ALLERGIES -> {
                MutedNote(stringResource(R.string.allergy_profile_body))
                AllergyChoice(baseProfile.allergyAnswer()) { answer ->
                    scope.launch {
                        withContext(NonCancellable) {
                            dao.saveProfile(baseProfile.copy(allergies = answer.stored()))
                        }
                    }
                }
            }

            ProfileSection.HEALTH -> {
                // Asked once in onboarding and changeable here for the reason a test result
                // is: somebody who answers "never tested" and then goes and gets tested has
                // to be able to say so, or the card on the medicine page never goes away.
                PwnRow(
                    stringResource(R.string.allergy_title),
                    sub = allergyAnswerText(baseProfile.allergyAnswer()) ?: stringResource(R.string.allergy_pick),
                    icon = Icons.Outlined.Spa,
                    onClick = { section = ProfileSection.ALLERGIES },
                )
                // The labs live behind their own screen but belong to this section: the advice
                // below is half made of them, and this is where a person comes looking.
                //
                // The dot is the same one the bell on that screen carries: a result outside
                // its band that nobody has read yet. Worked out off the composition thread,
                // because it is the same parse of every payload in the journal the results
                // page runs, and this section is opened from a list rather than waited for.
                val unreadLabs by produceState(false, journal, profile) {
                    value = withContext(Dispatchers.Default) {
                        // The same years the results page reads: a dot raised by a row
                        // that page never shows could not be cleared by opening it.
                        val start = labWindowStart(LocalDate.now())
                        val inWindow = journal.orEmpty().filter { it.day >= start }
                        val notices = labNotices(labHistory(inWindow, profile))
                        unreadLabNotices(notices, LabNoticeLog.seenUntil(context)) > 0
                    }
                }
                val unreadLabel = stringResource(R.string.labs_notices_unread)
                PwnRow(
                    stringResource(R.string.labs_title),
                    sub = stringResource(R.string.add_labs_body),
                    icon = Icons.Outlined.Science,
                    onClick = onLabs,
                    trailing = {
                        if (unreadLabs) {
                            Box(
                                Modifier.size(10.dp)
                                    .semantics { contentDescription = unreadLabel }
                                    .background(PwnBleed, CircleShape),
                            )
                        }
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = PwnMuted)
                    },
                )
                PwnRow(
                    stringResource(R.string.pain_title),
                    sub = stringResource(R.string.pain_door_body),
                    icon = PainIcon,
                    rule = false,
                    onClick = onPain,
                )
                // The topics switched off, held as state rather than read inside the producer:
                // hiding one has to send the list round again, and a set read once at
                // composition would leave the hidden card on the page until this section was
                // left and opened afresh.
                var hiddenTopics by remember { mutableStateOf(AdviceLog.hidden(context)) }
                // The three below read today's steps, if at all, through a mean: a walk's
                // every write is no reason to run them again.
                val coarseDays = remember(days, today) { days.coarseToday(today.toString()) }
                // Null until read: a pregnancy still on its way is not the absence of one.
                val history by remember { StepsDb.get(context).dao().medicalHistory() }
                    .collectAsStateWithLifecycle<List<MedicalHistoryRow>?>(null)
                val cycleBody = remember(history, today) { history?.let { cycleBody(it, today) } }
                // Ten passes over every row ever written, re-run whenever anything is saved:
                // off the composition thread, so opening this section does not stutter.
                // Nothing at all until the rows have arrived, here and in the three
                // below: counted over no rows, the answer is the "nothing to say" line.
                val advice by produceState<List<Advice>?>(
                    null,
                    coarseDays,
                    journal,
                    profile,
                    hiddenTopics,
                    cycleBody,
                ) {
                    value = journal?.takeIf { cycleBody != null }?.let { rows ->
                        withContext(Dispatchers.Default) {
                            allAdvice(
                                coarseDays,
                                rows,
                                profile,
                                LocalDate.now(),
                                Year.now().value,
                                hiddenTopics,
                                checkNotNull(cycleBody),
                            )
                        }
                    }
                }
                advice?.let { found ->
                    SheetSection(stringResource(R.string.health_advice_title))
                    if (found.isEmpty()) MutedNote(stringResource(R.string.health_empty))
                    found.forEach { one ->
                        AdviceCard(one) { hiddenTopics = AdviceLog.hidden(context) }
                    }
                }
                // The way back sits directly under the advice it was thrown from, and only
                // when something is off: an empty list of switched-off topics is a section
                // nobody needs to read past. Turning one on writes the set and re-reads it,
                // so the producer above runs again and the topic returns to the page it left.
                // The list passes through the same gate the advice above does, because the
                // stored set is older than the profile in front of it: a backup restored on to
                // a profile with no birth date would otherwise have this card printing
                // "Intimate health" where the app shows nothing else of the kind.
                // The gate takes a date. [rememberToday] hands the same one back until the
                // day turns, so this is worked out again at midnight and not on every pass.
                val switchedOff = remember(hiddenTopics, profile, today) {
                    switchedOffTopics(hiddenTopics) { topicOffered(it, profile, today) }
                }
                if (switchedOff.isNotEmpty()) {
                    HiddenTopics(switchedOff) { topic ->
                        AdviceLog.show(context, topic)
                        hiddenTopics = AdviceLog.hidden(context)
                    }
                }
                // The same walk over every row the advice above takes, and for the same reason
                // off the composition thread: the journal re-emits on every glass of water.
                val baseline by produceState<Baseline?>(null, coarseDays, journal, cycleBody) {
                    value = journal?.takeIf { cycleBody != null }?.let { rows ->
                        withContext(Dispatchers.Default) {
                            personalBaseline(
                                coarseDays,
                                rows,
                                LocalDate.now(),
                                body = checkNotNull(cycleBody),
                            )
                        }
                    }
                }
                baseline?.let { BaselineLines(it) }
                // The summary the doctor's sheet prints, shown here too: the one summary
                // of sleep the app can honestly make is not to be the one thing its owner
                // cannot read.
                val sleep by produceState<SleepSummary?>(null, journal) {
                    value = journal?.let { rows ->
                        withContext(Dispatchers.Default) { sleepSummary(rows) }
                    }
                }
                sleep?.takeIf { it.nights > 0 }?.let { SleepLines(it) }
                // Off the composition thread like its neighbours: the engine walks four
                // months of two series and bootstraps two thousand resamples of each.
                val insights by produceState<InsightReport?>(null, coarseDays, journal, profile) {
                    value = journal?.let { rows ->
                        withContext(Dispatchers.Default) {
                            insightReport(coarseDays, rows, profile, LocalDate.now())
                        }
                    }
                }
                insights?.takeUnless { AdviceTopic.INSIGHTS.name in hiddenTopics }
                    ?.let { Insights(it) { hiddenTopics = AdviceLog.hidden(context) } }
            }

            ProfileSection.DATA -> {
                AutoBackupRow(
                    state = autoBackup,
                    onToggle = { on ->
                        if (on) {
                            // A phone with no document provider that offers a tree is a phone.
                            val _ = runCatching { pickBackupFolder.launch(null) }
                        } else {
                            AutoBackup.disable(context)
                            autoBackup = AutoBackup.state(context)
                        }
                    },
                )
                SheetRule()
                // The switch changes the button at the page's foot: on, the file goes out encrypted
                // under the password typed below it; off, the line underneath says what a plain
                // file is — at the moment that matters, not on a settings page.
                PwnSwitchRow(
                    title = stringResource(R.string.profile_export_protect),
                    body = stringResource(R.string.profile_export_plain_note).takeIf { !protectExport },
                    checked = protectExport,
                    onCheckedChange = { protectExport = it },
                    contentPadding = SWITCH_PADDING,
                )
                if (protectExport) {
                    PasswordField(
                        exportPassword,
                        { exportPassword = it },
                        R.string.profile_password,
                        error = exportPasswordError(resources, exportPassword),
                        imeAction = ImeAction.Next,
                    )
                    Spacer(Modifier.height(8.dp))
                    // Said on the field, not only by a button that stays grey.
                    PasswordField(
                        exportPasswordRepeat,
                        { exportPasswordRepeat = it },
                        R.string.profile_password_repeat,
                        error = if (passwordsDiverge(exportPassword, exportPasswordRepeat)) {
                            stringResource(R.string.m3_profile_password_mismatch)
                        } else {
                            null
                        },
                    )
                }
                SheetSection(stringResource(R.string.backup_bring_back))
                lockedImport?.let {
                    LockedImportCard(
                        password = importPassword,
                        rejected = importPasswordRejected,
                        onPassword = {
                            importPassword = it
                            importPasswordRejected = false
                        },
                        onUnlock = unlockImport,
                        onCancel = dropLockedImport,
                        busy = importing,
                    )
                }
                // A year of photographs takes its time, and every door here is shut
                // for all of it: said in words, and announced, the way the workout
                // file's card says it, rather than left to be guessed.
                if (importing) {
                    Row(
                        Modifier.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.file_import_working),
                            Modifier.politeLiveRegion(),
                            color = PwnMuted,
                        )
                    }
                }
                PwnRow(
                    stringResource(R.string.profile_import),
                    sub = stringResource(R.string.backup_merge_body),
                    icon = Icons.Outlined.FileUpload,
                    onClick = { openBackup.launch(BACKUP_MIME_TYPES) }.takeIf { !importing },
                )
                PwnRow(
                    stringResource(R.string.profile_restore_profile),
                    sub = stringResource(R.string.backup_profile_body),
                    icon = Icons.Outlined.PersonOutline,
                    rule = false,
                    onClick = { openProfileBackup.launch(BACKUP_MIME_TYPES) }.takeIf { !importing },
                )
            }

            // Once the rows have arrived: handed none, the page would say "no sources yet".
            ProfileSection.SOURCES -> journal?.let { DataSourceCards(it, profile) }
        }
    }
    val hero: @Composable () -> Unit = {
        // The arrow goes through the dispatcher, so the page's own handler plays the exit.
        val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        val back: () -> Unit = { dispatcher?.onBackPressed() }
        when (section) {
            ProfileSection.MAIN -> PwnHero(
                stringResource(R.string.profile_title),
                sub = stringResource(R.string.level_title, xp.progress.level) +
                    " · " +
                    if (xp.progress.level == MAX_USER_LEVEL) {
                        stringResource(R.string.level_max)
                    } else {
                        stringResource(
                            R.string.level_xp_of,
                            xp.progress.earned.formatted(),
                            xp.progress.required.formatted(),
                        )
                    },
                scene = HeartScene(xp.progress.fraction),
                share = 0.5f,
                actions = {
                    IconButton(onClick = { section = ProfileSection.SETTINGS }) {
                        Icon(Icons.Outlined.Settings, stringResource(R.string.profile_settings))
                    }
                },
            )

            ProfileSection.SUMMARY -> {
                val verdict = bmiLabelRes(bmiValue, profile.birthDate, today, LocalCycleBody.current.pregnant)
                SummaryHero(bmiValue, stringResource(verdict), verdict in BMI_VERDICTS, back)
            }

            ProfileSection.SETTINGS -> PwnTopBar(
                stringResource(R.string.profile_settings),
                back,
                sub = stringResource(R.string.profile_step_goal),
                scene = LettersScene(goal.toLong().formatted(), largest = 108f),
                share = 0.38f,
            )

            ProfileSection.THEME -> ThemeHero(back)

            ProfileSection.SECURITY -> PwnTopBar(
                stringResource(R.string.security_title),
                back,
                sub = stringResource(if (lockEnabled) R.string.security_locked else R.string.security_open),
                scene = LockScene(open = !lockEnabled),
                share = 0.44f,
            )

            ProfileSection.DATA -> {
                val title = stringResource(R.string.profile_local_data)
                PwnTopBar(
                    title,
                    back,
                    sub = backupAgeText(backupAge),
                    scene = LockScene(open = !protectExport),
                    share = 0.42f,
                ) { HelpDot(title) { Text(stringResource(R.string.profile_local_note)) } }
            }

            ProfileSection.SOURCES -> {
                val title = stringResource(R.string.sources_title)
                PwnTopBar(
                    title,
                    back,
                    sub = stringResource(R.string.sources_menu_body),
                    scene = FlowScene(done = true, running = false),
                    share = 0.36f,
                ) { HelpDot(title) { Text(stringResource(R.string.sources_note)) } }
            }

            ProfileSection.HEALTH -> HealthHero(today, back)

            ProfileSection.ALLERGIES -> AllergyHero(baseProfile.allergyAnswer(), back)

            ProfileSection.MEDAL -> Unit

            ProfileSection.ABOUT -> PwnTopBar(
                stringResource(R.string.app_name),
                back,
                sub = stringResource(R.string.about_title),
                scene = HeartScene(1f),
                share = 0.44f,
            )
        }
    }
    // What stands under the scroll rather than at the end of it, never out of the thumb's reach.
    val foot: @Composable () -> Unit = {
        when (section) {
            // Only while the form differs from what is stored. The switches on these pages that take
            // effect on the spot never raise it.
            ProfileSection.SETTINGS -> if (settingsDirty) {
                FootButton(stringResource(R.string.profile_save), onClick = saveSettings)
            }

            ProfileSection.DATA -> FootButton(
                stringResource(R.string.profile_export),
                // Not beside an import: a lab sheet's row is committed a moment
                // before its photograph takes its name.
                enabled = !importing && (!protectExport || exportPasswordReady(exportPassword, exportPasswordRepeat)),
            ) {
                failure = null
                val stamp = LocalDate.now()
                if (protectExport) {
                    createLockedBackup.launch("pwn-health-backup-$stamp.pwnfit")
                } else {
                    createBackup.launch("pwn-health-backup-$stamp.json")
                }
            }

            else -> Unit
        }
    }
    // Each section keeps its own scroll while a page of it is open over it, and starts at its top when
    // it is opened anew.
    val pages = rememberSaveableStateHolder()
    val leave: () -> Unit = {
        pages.removeState(section.name)
        section = section.up
    }
    pages.SaveableStateProvider(section.name) {
        PwnSection(section.ground) {
            PwnPageHost(sheet = section != ProfileSection.MAIN, onClose = leave, modifier = modifier) { pageBase ->
                if (section == ProfileSection.MEDAL) {
                    MedalPages(badges, medal, yearSteps, { medal = it }, leave, pageBase)
                    return@PwnPageHost
                }
                Box(pageBase.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        hero()
                        Column(
                            Modifier.weight(1f).fillMaxWidth()
                                .panelVerticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp)
                                .padding(bottom = LocalBottomBarInset.current + 16.dp),
                            content = body,
                        )
                        foot()
                    }
                    PwnActionFlash(status)
                    PwnFailureFlash(failure) { failure = null }
                }
            }
        }
    }
}

/** The answers of [bmiLabelRes] that grade a figure; the rest say why it is not graded. */
internal val BMI_VERDICTS = setOf(R.string.bmi_under, R.string.bmi_normal, R.string.bmi_over, R.string.bmi_high)

private val SWITCH_PADDING = PaddingValues(vertical = 12.dp)

/** A hairline between two switches, as [PwnRow] draws under itself. */
@Composable
private fun SheetRule() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/** The name of a section of the sheet, what it is about behind a question mark, and a word at its end. */
@Composable
internal fun SheetSection(title: String, help: String? = null, trailing: String? = null, first: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(top = if (first) 0.dp else 14.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                Modifier.weight(1f, fill = false).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            help?.let { HelpDot(title) { Text(it) } }
        }
        trailing?.let { Text(it, color = PwnMuted, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun MutedNote(text: String) {
    Text(text, Modifier.padding(vertical = 8.dp), color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
}

/** The figure at the end of a row. */
@Composable
internal fun RowFigure(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

/** The one button a page is for, under its scroll. */
@Composable
internal fun FootButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
            .heightIn(min = PwnDimensions.mediumButtonHeight),
    ) { Text(label, style = MaterialTheme.typography.titleMedium) }
}

/** The four pages of the person's own, as tiles. */
@Composable
private fun ProfileDoors(backup: String, onDevices: () -> Unit, onOpen: (ProfileSection) -> Unit) {
    PwnTileGrid(4, columns = 2) { index ->
        when (index) {
            0 -> PwnTile(
                null,
                stringResource(R.string.profile_summary_menu),
                stringResource(R.string.profile_summary_menu_body),
                Icons.Outlined.PersonOutline,
            ) { onOpen(ProfileSection.SUMMARY) }

            1 -> PwnTile(
                null,
                stringResource(R.string.health_title),
                stringResource(R.string.health_menu_body),
                Icons.Outlined.FavoriteBorder,
            ) { onOpen(ProfileSection.HEALTH) }

            // A watch is not a setting, so the door is on the front page rather than three
            // taps down behind a gear. What is behind it is narrow: the
            // scale, the strap and the machine are asked for from the forms that want their
            // numbers, and this is where the instruments with no form of their own live.
            2 -> PwnTile(
                null,
                stringResource(R.string.direct_bluetooth_title),
                stringResource(R.string.devices_menu_body),
                Icons.Outlined.Bluetooth,
                onClick = onDevices,
            )

            else -> PwnTile(
                null,
                stringResource(R.string.profile_local_data),
                backup,
                Icons.Outlined.Storage,
            ) { onOpen(ProfileSection.DATA) }
        }
    }
}

/** The body-mass index on WHO's adult scale; with nobody's bands to stand on, the scale alone. */
@Composable
private fun SummaryHero(bmi: Double, verdict: String, graded: Boolean, onBack: () -> Unit) {
    val title = stringResource(R.string.profile_summary_menu)
    val method = stringResource(R.string.profile_calorie_method)
    PwnTopBar(
        title,
        onBack,
        sub = stringResource(R.string.profile_bmi),
        scene = bmiScene(bmi, graded),
        share = 0.52f,
        over = { BmiFigure(bmi, verdict) },
    ) { HelpDot(method) { Text(stringResource(R.string.profile_calorie_method_body)) } }
}

/** Where [bmi] stands among the adult bands, none lit where they are not this person's; null before there is one. */
internal fun bmiScene(bmi: Double, graded: Boolean): DotScene? = if (bmi <= 0) {
    null
} else {
    GaugeScene(
        "bmi/$graded",
        bmi.toFloat().coerceIn(BMI_LOW + 0.3f, BMI_HIGH - 0.3f),
        listOf(BMI_LOW) + BMI_CUTS.map(Double::toFloat) + BMI_HIGH,
        good = if (graded) 1 else -1,
    )
}

/** The index under its dial, and what it comes to. */
@Composable
internal fun BoxScope.BmiFigure(bmi: Double, verdict: String) {
    Column(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp, start = 60.dp, end = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (bmi > 0) {
            Text("%.1f".format(shownBmi(bmi)), Modifier.onField(), style = MaterialTheme.typography.displaySmall)
        }
        Text(
            verdict,
            Modifier.onField(),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/** The ends of the scale the index is drawn on: the bands past them have no ends of their own. */
private const val BMI_LOW = 15f
private const val BMI_HIGH = 35f

/**
 * The day's goal under the finger: the slider for the reach of it, a button at each end for the last
 * [STEP_GOAL_STEP] steps, and the four goals most people come for.
 */
@Composable
private fun GoalPicker(goal: Int, onGoal: (Int) -> Unit) {
    val label = stringResource(R.string.profile_step_goal)
    val said = goal.toLong().formatted()
    val ends = PROFILE_GOALS
    fun nudge(by: Int) = onGoal((goal + by).coerceIn(ends))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton(onClick = { nudge(-STEP_GOAL_STEP) }, enabled = goal > ends.first) {
            Icon(Icons.Outlined.Remove, stringResource(R.string.ruler_decrease))
        }
        PwnSlider(
            rememberSyncedSliderState(log10(goal / ends.first.toFloat()), GOAL_DECADES),
            { onGoal(((ends.first * 10f.pow(it)) / STEP_GOAL_STEP).roundToInt() * STEP_GOAL_STEP) },
            Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = said
            },
        )
        IconButton(onClick = { nudge(STEP_GOAL_STEP) }, enabled = goal < ends.last) {
            Icon(Icons.Outlined.Add, stringResource(R.string.ruler_increase))
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 52.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(ends.first, ends.last).forEach {
            Text(it.toLong().formatted(), color = PwnMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
    Spacer(Modifier.height(8.dp))
    ChipChoice(USUAL_GOALS.map { it.toLong().formatted() }, USUAL_GOALS.indexOf(goal)) { onGoal(USUAL_GOALS[it]) }
}

private val PROFILE_GOALS = 1_000..100_000

/** The track in powers of ten: the goals people walk to stand in its middle, not crowded at its start. */
private val GOAL_DECADES = 0f..2f

private val USUAL_GOALS = listOf(6_000, 8_000, 10_000, 12_000)

/** One answer out of a few, as chips that wrap: the words are longer than a third of a row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipChoice(options: List<String>, selected: Int, onSelected: (Int) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            PwnChoiceChip(selected = index == selected, onClick = { onSelected(index) }, label = option)
        }
    }
}

/** The last seven days by the hour, a dot an hour, as large as what was walked in it; today's in yellow. */
@Composable
private fun HealthHero(today: LocalDate, onBack: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val week = remember(today) { List(DAYS_IN_WEEK) { today.minusDays((DAYS_IN_WEEK - 1L) - it) } }
    val hours by remember(today) {
        val dao = StepsDb.get(context).dao()
        combine(week.map { dao.hoursOn(it.toString()) }) { it.toList() }
    }.collectAsStateWithLifecycle(emptyList())
    val scene = remember(hours) {
        val most = hours.maxOfOrNull { day -> day.maxOfOrNull { it.steps } ?: 0L }?.coerceAtLeast(1L) ?: 1L
        CellsScene(
            "week",
            HOURS_IN_DAY,
            List(DAYS_IN_WEEK * HOURS_IN_DAY) { cell ->
                val steps = hours.getOrNull(cell / HOURS_IN_DAY)?.find { it.hour == cell % HOURS_IN_DAY }?.steps ?: 0L
                if (steps <= 0L) {
                    DotCell(0.16f, 0.35f)
                } else {
                    val tone = if (cell / HOURS_IN_DAY == DAYS_IN_WEEK - 1) DotTone.SUN else DotTone.WHITE
                    DotCell(0.2f + 0.8f * sqrt(steps.toFloat() / most), 1f, tone)
                }
            },
            PUNCH_MARGINS,
        )
    }
    PwnTopBar(
        stringResource(R.string.health_title),
        onBack,
        sub = stringResource(R.string.health_page_sub),
        scene = scene,
        share = 0.4f,
        over = {
            CellNames(
                rows = week.map { it.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale) },
                columns = listOf(0, 6, 12, 18).map { it to it.toString() },
                count = HOURS_IN_DAY,
                margins = PUNCH_MARGINS,
            )
        },
    )
}

private const val DAYS_IN_WEEK = 7
private const val HOURS_IN_DAY = 24
private val PUNCH_MARGINS = CellMargins(left = 46f, top = 26f, right = 14f, bottom = 12f)

/** The names of a [CellsScene]'s rows at its left and of some of its [count] columns over it. */
@Composable
private fun BoxScope.CellNames(
    rows: List<String>,
    columns: List<Pair<Int, String>>,
    count: Int,
    margins: CellMargins,
) {
    Layout(
        content = {
            (rows + columns.map { it.second }).forEach {
                Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        },
        // The scene says the same thing to nobody who cannot see it: the advice below is its words.
        modifier = Modifier.matchParentSize().clearAndSetSemantics {},
    ) { measurables, constraints ->
        val words = measurables.map { it.measure(Constraints()) }
        val across = (constraints.maxWidth - (margins.left + margins.right).dp.toPx()) / count
        val down = (constraints.maxHeight - (margins.top + margins.bottom).dp.toPx()) / rows.size
        layout(constraints.maxWidth, constraints.maxHeight) {
            words.forEachIndexed { index, word ->
                if (index < rows.size) {
                    val y = margins.top.dp.toPx() + down * (index + 0.5f) - word.height / 2f
                    word.place(HERO_SIDE.roundToPx(), y.roundToInt())
                } else {
                    val x = margins.left.dp.toPx() + across * (columns[index - rows.size].first + 0.5f)
                    word.place((x - word.width / 2f).roundToInt(), (margins.top.dp.toPx() - word.height).roundToInt())
                }
            }
        }
    }
}

/**
 * One piece of advice, with the window it was computed over and the body that published the number.
 * Both are on screen on purpose: a threshold you cannot check is just an app being bossy.
 *
 * The topic is named above the title because the title on its own is a single word — "Rarely",
 * "Loose", "Often" — and a word standing over a paragraph tells the person nothing about what the
 * app has decided to bring up. It is drawn in the quiet label the window line below already uses:
 * the subject, not a second heading.
 *
 * Under it, the level in words, in the level's colour. Colour alone is not enough: for some topics
 * "raise it with a clinician" and "keep an eye on
 * it" are built from the same title and body, so a reader who cannot tell the hues apart, or is
 * listening rather than looking, would be given no difference at all.
 *
 * The eye beside it switches that whole topic off everywhere, including the notifications; the way
 * back is the list of switched-off topics in the health section. Advice about a bowel or a bedroom
 * is not something to have to explain to whoever is sitting beside you when the page is opened, and
 * the way out has to be on the card itself rather than on a settings page found afterwards.
 * [AdviceLog.hide] is written here rather than by each screen so that both pages drawing this card
 * get the escape; [onHide] only tells the page to ask for the list again, so a caller with nothing
 * to recompute may leave it out.
 */
@Composable
internal fun AdviceCard(advice: Advice, onHide: (AdviceTopic) -> Unit = {}) {
    val context = LocalContext.current
    // The fill blue is too light to print on the sheet in daylight; the ink blue is its text weight.
    val levelColor = when (advice.level) {
        AdviceLevel.CLINICIAN -> PwnWarn
        AdviceLevel.ATTENTION -> PwnBlueInk
        AdviceLevel.HABIT -> PwnIndigo
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            PwnDisc(Icons.Outlined.Lightbulb)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(advice.topic.titleRes),
                    color = PwnMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    stringResource(adviceLevelLabel(advice.level)),
                    color = levelColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(advice.titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(
                onClick = {
                    AdviceLog.hide(context, advice.topic)
                    onHide(advice.topic)
                },
                colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted),
            ) {
                Icon(
                    Icons.Outlined.VisibilityOff,
                    stringResource(R.string.advice_hide),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(LocalResources.current.formatAdviceBody(advice), style = MaterialTheme.typography.bodyLarge)
        Text(
            LocalResources.current.formatAdviceWindow(advice),
            color = PwnMuted,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The level of a piece of advice in words, for the line under its topic. */
@StringRes
private fun adviceLevelLabel(level: AdviceLevel): Int = when (level) {
    AdviceLevel.CLINICIAN -> R.string.m3_profile_advice_level_clinician
    AdviceLevel.ATTENTION -> R.string.m3_profile_advice_level_attention
    AdviceLevel.HABIT -> R.string.m3_profile_advice_level_habit
}

/**
 * The topics that were switched off, and the one tap that brings each of them back.
 *
 * Hiding a topic is a single tap on the advice itself, which is what makes it easy to do by accident
 * — and without this list the only way back would be to clear the app's data, which is to say
 * to throw the journal away. So it lives here, under the advice, rather than on a settings
 * page of its own: the section that stopped saying something is the section a person looks in to
 * ask it to start again. The note behind the title says how far "off" reaches, because a topic
 * switched off here is also missing from the home screen and from the notifications, and none of
 * that is visible from a page where nothing is being shown.
 *
 * Drawn only when [topics] has something in it, so the section is unchanged for the
 * many people who have never hidden anything. [topics] is what the profile in front of the page may
 * be shown and not simply what the stored set holds: the age gate is read by the caller, which has
 * the profile, since a title printed here is the subject itself.
 */
@Composable
private fun HiddenTopics(topics: List<AdviceTopic>, onShow: (AdviceTopic) -> Unit) {
    SheetSection(stringResource(R.string.advice_hidden_title), help = stringResource(R.string.advice_hidden_note))
    topics.forEach { topic ->
        val name = stringResource(topic.titleRes)
        // Every button on this list says the same two words, so a screen reader would read
        // the subject and then a label that could belong to any row. The button carries the
        // subject in its description instead; the printed word stays short. Added to the
        // button's semantics rather than replacing them: replacing them would keep the words but
        // throw away the button's role and its click.
        val spoken = stringResource(R.string.advice_hidden_show_topic, name)
        PwnRow(name, trailing = {
            TextButton(
                onClick = { onShow(topic) },
                modifier = Modifier.semantics { contentDescription = spoken },
            ) { Text(stringResource(R.string.advice_hidden_show)) }
        })
    }
}

/**
 * What the engine found between two things the person writes down, which is usually nothing.
 *
 * "Nothing stood out" is drawn as an answer rather than as an empty state, because it is the
 * expected one: fewer than half of people have a detectable day-to-day pattern at all. And the
 * count of what was compared is given whatever the outcome — testing several things and showing
 * only the winner is how a tracker manufactures a discovery, and saying how many were asked is the
 * honest half of correcting for it.
 */
@Composable
private fun Insights(report: InsightReport, onHide: () -> Unit) {
    val title = stringResource(R.string.insights_title)
    val window = pluralStringResource(R.plurals.count_days, report.windowDays, report.windowDays)
    if (report.bestPairedDays < INSIGHT_GATES.minPairedDays) {
        SheetSection(title)
        // A counter, not a verdict: below the floor there is nothing to say and the honest
        // thing is to show how far off it is.
        MutedNote(
            stringResource(
                R.string.insights_counting,
                pluralStringResource(R.plurals.count_days, report.bestPairedDays, report.bestPairedDays),
                window,
                pluralStringResource(
                    R.plurals.count_days,
                    INSIGHT_GATES.minPairedDays,
                    INSIGHT_GATES.minPairedDays,
                ),
            ),
        )
    } else {
        // How many comparisons were run over how many days, and that none of it is a finding
        // about the person: read once, behind the title, not under it on every visit.
        SheetSection(
            title,
            help = stringResource(
                R.string.insights_disclosure,
                pluralStringResource(R.plurals.count_comparisons, report.tested, report.tested),
                window,
            ),
        )
        if (report.findings.isEmpty()) MutedNote(stringResource(R.string.insights_none))
    }
    report.findings.forEach { AdviceCard(it) { onHide() } }
}

/**
 * What the app can honestly say about sleep: how long, how regular, how far short.
 *
 * No stages and no score built on invented ones — see [sleepSummary]. The 0-100 figure is duration
 * against the target and bedtime regularity, and the note behind the title says which two things it
 * is made of rather than presenting it as a reading off an instrument.
 */
@Composable
private fun SleepLines(summary: SleepSummary) {
    // As text rather than as an integer: it is a score out of a hundred, not a count of
    // anything, so it wants the locale's own digits and not a plural form.
    val score = summary.score.toLong().formatted()
    SheetSection(
        stringResource(R.string.health_sleep_title),
        help = stringResource(R.string.health_sleep_score, score),
        trailing = "$score / ${100L.formatted()}",
    )
    PwnMeter(summary.score / 100f)
    Spacer(Modifier.height(8.dp))
    Lines(
        listOfNotNull(
            stringResource(
                R.string.health_sleep_nights,
                pluralStringResource(R.plurals.count_nights, summary.nights, summary.nights),
                formatSleepClock(summary.averageMinutes),
            ),
            stringResource(
                R.string.health_sleep_spread,
                pluralStringResource(
                    R.plurals.count_minutes,
                    summary.bedtimeSpreadMinutes,
                    summary.bedtimeSpreadMinutes,
                ),
            ),
            if (summary.debtMinutes > 0) {
                stringResource(R.string.health_sleep_debt, formatSleepClock(summary.debtMinutes))
            } else {
                null
            },
        ),
    )
}

/** The person's own numbers — the denominator the advice above is written against. */
@Composable
private fun BaselineLines(baseline: Baseline) {
    SheetSection(
        stringResource(R.string.health_baseline_title),
        help = stringResource(R.string.health_baseline_note),
    )
    val sleepSpread = baseline.sleepSpreadMinutes ?: 0
    val cycleSpread = baseline.cycleSpreadDays ?: 0
    Lines(
        listOfNotNull(
            baseline.meanStepsPerDay?.let { stringResource(R.string.health_baseline_steps, it.formatted()) },
            baseline.meanSleepMinutes?.let { minutes ->
                stringResource(
                    R.string.health_baseline_sleep,
                    formatSleepClock(minutes),
                    pluralStringResource(R.plurals.count_minutes, sleepSpread, sleepSpread),
                )
            },
            baseline.meanWaterMl?.let { stringResource(R.string.health_baseline_water, it) },
            baseline.meanFatG?.let { stringResource(R.string.health_baseline_fat, it.shown()) },
            baseline.meanMoodScore?.let { stringResource(R.string.health_baseline_mood, it.shown()) },
            baseline.usualCycleDays?.let { usual ->
                stringResource(
                    R.string.health_baseline_cycle,
                    pluralStringResource(R.plurals.count_days, usual, usual),
                    pluralStringResource(R.plurals.count_days, cycleSpread, cycleSpread),
                )
            },
        ),
    )
}

/** Sentences one under another, told apart by the tint of every second one. */
@Composable
private fun Lines(lines: List<String>) {
    lines.forEachIndexed { index, line ->
        Text(line, Modifier.fillMaxWidth().striped(index).padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

/** Every second line of a list of figures on a pale tint, which is what keeps the eye on one line. */
@Composable
internal fun Modifier.striped(index: Int): Modifier = if (index % 2 == 0) {
    background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
} else {
    this
}

/**
 * How strongly a walked day is shaded, from its share of the goal. The floor is what keeps the
 * faintest walked day apart from an empty one: it clears the 3:1 a meaningful graphic owes against
 * both the sheet and an empty cell in either palette, which YearGridContrastTest holds it to. The
 * rest of the range still darkens toward the goal, as the legend behind the title says.
 */
internal fun yearCellAlpha(share: Float): Float = YEAR_CELL_FLOOR + (1f - YEAR_CELL_FLOOR) * share

private const val YEAR_CELL_FLOOR = 0.8f

/** 53 columns of 7 days: a whole year whatever weekday it starts on. */
private const val YEAR_COLUMNS = 53

/** A year of days as one screen: the shape of the habit, not the numbers. */
@Composable
private fun YearGrid(days: List<DaySteps>, goal: Long, total: String) {
    val today = rememberToday()
    val byDay = remember(days) { days.associateBy(DaySteps::day) }
    SheetSection(
        stringResource(R.string.year_title),
        help = stringResource(R.string.year_legend),
        trailing = total,
        first = true,
    )
    // Read in composition: the draw lambda cannot ask the theme itself. An empty day is a
    // dim theme cell and a walked day is the accent ramp — in dark theme the raw pastels
    // would invert this, rendering stepless days BRIGHTER than walked ones.
    val emptyCell = MaterialTheme.colorScheme.surfaceVariant
    val walkedCell = MaterialTheme.colorScheme.primary
    // To a screen reader a canvas is a blank rectangle, so the year is counted out in
    // words over exactly the window the dots are drawn from. Two numbers, because the
    // dots are a picture of two numbers: the days walked at all, and the days that
    // reached the goal — the shade of each cell is the second one.
    val start = remember(today) { today.minusDays(YEAR_COLUMNS * 7L - 1) }
    val firstDay = start.toString()
    val walked = remember(days, firstDay) { days.count { it.day >= firstDay && it.steps > 0 } }
    val reached = remember(days, firstDay, goal) {
        if (goal <= 0L) 0 else days.count { it.day >= firstDay && it.steps >= goal }
    }
    val description = stringResource(
        R.string.year_grid_description,
        pluralStringResource(R.plurals.count_days, walked, walked),
        reached,
    )
    // One canvas: 371 composables would cost more than the whole rest of this screen.
    Canvas(
        Modifier.fillMaxWidth()
            .aspectRatio(YEAR_COLUMNS / 7f)
            .semantics { contentDescription = description },
    ) {
        val cell = size.width / YEAR_COLUMNS
        repeat(YEAR_COLUMNS * 7) { index ->
            val date = start.plusDays(index.toLong())
            if (date.isAfter(today)) return@repeat
            val steps = byDay[date.toString()]?.steps ?: 0L
            val share = if (goal <= 0L) 0f else (steps.toFloat() / goal).coerceIn(0f, 1f)
            drawCircle(
                color = if (share <= 0f) emptyCell else walkedCell.copy(alpha = yearCellAlpha(share)),
                radius = cell * 0.42f,
                center = Offset((index / 7 + 0.5f) * cell, (index % 7 + 0.5f) * cell),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** What the import pickers accept: the JSON this app writes, and the protected file it writes too. */
private val BACKUP_MIME_TYPES = arrayOf("application/json", "text/plain", "application/octet-stream")

/** A protected backup that was picked and staged, waiting for the password that opens it. */
private class LockedImport(val staged: File, val profileOnly: Boolean) {
    /**
     * Whether an import has taken the file, waiting perhaps behind a nightly copy: it is then the
     * import's to delete, and a page that goes away meanwhile leaves it be.
     */
    @Volatile
    var claimed = false
}

internal sealed interface ImportOutcome {
    data class Merged(val summary: BackupSummary) : ImportOutcome

    data class Profile(val found: Boolean) : ImportOutcome
}

/** "today", or "N days ago" in the medicine chart's words — the same phrase, and the same quantity. */
@Composable
private fun backupAgeWords(ageDays: Long): String = if (ageDays == 0L) {
    stringResource(R.string.backup_today)
} else {
    pluralStringResource(R.plurals.med_chart_days_ago, ageDays.toInt(), ageDays.toInt())
}

/** The one line the front page and the data section share, so the two never say different things. */
@Composable
private fun backupAgeText(ageDays: Long?): String = if (ageDays == null) {
    stringResource(R.string.backup_never)
} else {
    stringResource(R.string.backup_last, backupAgeWords(ageDays))
}

/**
 * The daily copy's switch, with what it does written under it. Off, the line says what the copy
 * would be — plain, since no password is kept to seal it with — because that is the moment it
 * matters. On, it names the folder and says how the last run went, since a worker that fails at
 * three in the morning has no other way to be heard.
 */
@Composable
private fun AutoBackupRow(state: AutoBackupState, onToggle: (Boolean) -> Unit) {
    val context = LocalContext.current
    // Toggleable on the row rather than PwnSwitchRow: the lines under the title are produced
    // as the provider answers and there can be three of them, which one body string cannot hold.
    Row(
        Modifier.fillMaxWidth()
            .toggleable(
                value = state.folder != null,
                role = Role.Switch,
                onValueChange = onToggle,
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.backup_auto_title), style = MaterialTheme.typography.titleMedium)
            val tree = state.folder
            if (tree == null) {
                Text(
                    stringResource(R.string.backup_auto_off_note),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                // The provider is asked off the main thread; until it answers the line
                // holds the folder's own id, which is at least where the folder is.
                val folder by produceState(tree.lastPathSegment?.substringAfterLast(':').orEmpty(), tree) {
                    value = withContext(Dispatchers.IO) { AutoBackup.folderName(context, tree) }
                }
                Text(
                    stringResource(R.string.backup_auto_on_note, folder),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                val lastCopy = state.lastCopyMs
                Text(
                    when {
                        state.error != null -> stringResource(R.string.backup_auto_failed, state.error)

                        lastCopy != null -> stringResource(
                            R.string.backup_auto_last,
                            backupAgeWords(backupAgeDays(lastCopy, LocalDate.now(), ZoneId.systemDefault()) ?: 0L),
                        )

                        else -> stringResource(R.string.backup_auto_pending)
                    },
                    color = if (state.error != null) PwnWarn else PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        PwnSwitch(checked = state.folder != null, onCheckedChange = null)
    }
}

/**
 * Ends the process so that the next one can convert the file. The activity is finished first, so
 * the task is gone and the system does not bring it straight back over a dead process; then the
 * exit, because a finished activity alone leaves the step service holding the process — and with it
 * the open database the conversion must not meet. The service comes back on its own, START_STICKY,
 * and the conversion runs under [StepsDb.get]'s lock before it reads a row.
 *
 * Nothing is opened again, and the button says so: "Restart now" over an app that only goes away
 * would look like a crash at the very moment encryption was switched on. Starting the app from a
 * process about to die is a race the system does not promise to lose kindly — a window launched
 * into the dying process is removed with it — so the words say what happens rather than the
 * restart being attempted.
 */
internal fun closeForDatabaseChange(activity: Activity) {
    // The pages keep the doors here shut while something writes; this is the last word on it, for a
    // write begun after the page last looked.
    if (somethingWriting()) return
    activity.finishAffinity()
    exitProcess(0)
}

/** Whether an import, an export or an exchange is writing, which a close would cut off halfway. */
private fun somethingWriting(): Boolean =
    backupImportRunning.value || backupExportRunning.value || fileImportRunning.value || healthSyncRunningState.value

/**
 * A database waiting beside the one in use ([SetAside]): what it is, and the two things that can be done
 * with it — the kind's own, and letting it go. Forgetting deletes the only copy of a record, so the button
 * asks to be pressed twice — the first press changes what it says, the second does it — inline, in the
 * card, rather than as a dialog over it: a sub-step of an open form stays in the form's own scroll.
 *
 * Without [onForget] the card offers the kind's own answer alone. That is how it stands on the first
 * page of onboarding ([OnboardingScreen]), where the app has just started on an empty database and
 * the record waiting beside it is the one thing its owner came for: deleting it is not offered there.
 * Without [onAction] either it only says what is waiting, as it does there of a record whose answer
 * — an import, a copy saved out — is the profile's. [actionEnabled] false greys the kind's own answer
 * out while it cannot be taken yet.
 */
@Composable
internal fun SetAsideCard(
    kind: SetAside,
    onAction: (() -> Unit)?,
    onForget: (() -> Unit)?,
    actionEnabled: Boolean = true,
) {
    // Keyed by the kind: the card that follows a forgotten copy is another record's, and starts unarmed.
    var forgetArmed by remember(kind) { mutableStateOf(false) }
    PwnCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(PwnDimensions.cardPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PwnDisc(Icons.Outlined.Lock)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(kind.title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(kind.body),
                        color = PwnMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Armed, the next press deletes the only copy, so it turns the error colour the
                // delete confirmation's own button wears as well as changing its words.
                val danger = MaterialTheme.colorScheme.error
                if (onForget != null) {
                    OutlinedButton(
                        onClick = { if (forgetArmed) onForget() else forgetArmed = true },
                        modifier = Modifier.weight(1f),
                        colors = if (forgetArmed) {
                            ButtonDefaults.outlinedButtonColors(contentColor = danger)
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                        border = if (forgetArmed) {
                            BorderStroke(1.dp, danger)
                        } else {
                            ButtonDefaults.outlinedButtonBorder()
                        },
                    ) {
                        Text(
                            stringResource(
                                if (forgetArmed) R.string.db_locked_forget_sure else R.string.db_locked_forget,
                            ),
                        )
                    }
                }
                if (onAction != null) {
                    Button(onClick = onAction, modifier = Modifier.weight(1f), enabled = actionEnabled) {
                        Text(stringResource(kind.action))
                    }
                }
            }
        }
    }
}

/** The document copied into the cache, where a transaction can read it without the network. */
private fun stageDocument(context: Context, uri: Uri): File {
    val staged = File.createTempFile("backup", STAGED_IMPORT_SUFFIX, context.cacheDir)
    // A provider that will not open, or a copy that breaks off, leaves no half-file in the cache. One
    // that answers with no stream at all is said in words: a bare NullPointerException would carry none.
    val _ = runCatching {
        val document = context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException(context.getString(R.string.file_import_unopenable))
        document.use { input -> staged.outputStream().use(input::copyTo) }
    }.onFailure { staged.delete() }.getOrThrow()
    return staged
}

/** Whether the staged file begins the way a protected export does; a JSON file begins with `{`. */
private fun File.isEncryptedBackup(): Boolean = inputStream().use { input ->
    val head = ByteArray(BackupCrypto.MAGIC_LENGTH)
    input.read(head) == head.size && BackupCrypto.isEncrypted(head)
}

/**
 * Whether a backup is being imported — the process's word, not one composition's. The import is not
 * cancellable, so it outlives the screen that began it, and the screen composed after a rotation or
 * a visit to another tab has to find the doors still shut.
 */
internal val backupImportRunning = MutableStateFlow(false)

/**
 * Whether a backup is being exported, for the doors that end the process ([closeForDatabaseChange]): a
 * document cut off halfway is a backup that is not one, and nothing would say so. Counted, as two
 * exports can overlap and the first to end must not open the doors under the second.
 */
internal val backupExportRunning = MutableStateFlow(false)
private val backupExportsInFlight = InFlightFlag { backupExportRunning.value = it }

/**
 * Held by every export, the nightly one's included, and by every import for the whole of its run. An
 * import commits its rows before its photographs take their names, and a copy read in between would
 * hold rows whose pictures it never found — and would still be counted a good copy and prune an
 * older one that had them.
 */
private val backupSnapshot = Mutex()

internal suspend fun <T> whileExporting(block: suspend () -> T): T {
    backupExportsInFlight.move(1)
    return try {
        backupSnapshot.withLock { block() }
    } finally {
        backupExportsInFlight.move(-1)
    }
}

/**
 * Runs [block] as the only backup import under way, or not at all while another one is.
 *
 * Two imports do not simply queue behind Room's transaction. The first one's photographs take
 * their names after its rows have committed, outside the transaction, and the second begins by
 * sweeping every `.part` out of the folders — the first one's parked pictures — and parks the same
 * ones again, their rows not being written yet. Each then reports photographs lost that the other
 * restored, and a picture named in between gets two rows.
 *
 * Refused, not queued: the second tap on "Decrypt and import" would otherwise run on a staged file
 * the first has deleted, and report that as the import having failed. Every call of
 * [LocalBackup.import] goes through [importStaged], and every call of that through here.
 */
internal suspend fun asOnlyBackupImport(block: suspend () -> Unit) {
    if (!backupImportRunning.compareAndSet(expect = false, update = true)) return
    try {
        backupSnapshot.withLock { block() }
    } finally {
        backupImportRunning.value = false
    }
}

/**
 * An export's or an import's last word, held for the page rather than written into it. Neither can be
 * called off once begun, so either outlives the page that began it: turned on its side halfway through
 * a year of photographs, the page is composed anew, and a summary written into the old one's state
 * would be shown to nobody — the doors opening again with nothing said. The page standing when it
 * lands says it, and takes it down.
 */
private val backupReport = MutableStateFlow<BackupReport?>(null)

/** One line for [backupReport]. Not a data class: the same words twice are two reports, said twice. */
private class BackupReport(val text: String, val failed: Boolean)

/**
 * Whether a password that did not open the staged file is said on its field, for another try. Only
 * while the file is still there: the page that held the file deletes it as it goes, and a wrong
 * password kept for a field nobody will see again would be the import ending in silence.
 */
internal fun keepsLockedImport(failure: Throwable?, stagedStillThere: Boolean): Boolean =
    failure is WrongBackupPasswordException && stagedStillThere

/**
 * The staged file, plain or opened with the password, run through whichever import was asked for.
 * A wrong password fails on the first chunk — before the transaction has written a row. A profile
 * restored is followed at once ([followProfile]): it lands after the resume its picker came back
 * through, and the password's door opens no picker at all.
 */
internal suspend fun importStaged(
    context: Context,
    db: StepsDb,
    staged: File,
    password: CharArray?,
    profileOnly: Boolean,
): ImportOutcome = withContext(Dispatchers.IO) {
    // The file held from the start: a header that will not read throws before the decrypting stream
    // exists to close it.
    staged.inputStream().use { raw ->
        val input = if (password == null) raw else BackupCrypto.decrypting(password, raw)
        input.use {
            if (profileOnly) {
                val found = LocalBackup.importProfile(db, it)
                if (found) followProfile(context, db.dao().profileNow())
                ImportOutcome.Profile(found)
            } else {
                ImportOutcome.Merged(
                    LocalBackup.import(
                        db,
                        it,
                        progressPhotoDir(context),
                        medicinePhotoDir(context),
                        walkPhotoDir(context),
                        installId(context),
                        routinePhotoDir(context),
                        labCaptureDir(context),
                        working = WorkClock.heldForRestore(context, db),
                    ),
                )
            }
        }
    }
}

/**
 * Whether the repeated password has already gone its own way. A repeat that is still the start of
 * the password is one being typed, not a mistake, so it is not marked until it differs.
 */
internal fun passwordsDiverge(password: String, repeat: String): Boolean =
    repeat.isNotEmpty() && !password.startsWith(repeat)

/**
 * A password field with the text field's own error line, a way to see what was typed, and the
 * keyboard's action key going on to the next field or finishing. Showing what was typed is never
 * remembered: the choice goes with the field.
 */
@Composable
internal fun PasswordField(
    value: String,
    onValue: (String) -> Unit,
    @StringRes label: Int,
    error: String? = null,
    imeAction: ImeAction = ImeAction.Done,
) {
    var visible by remember { mutableStateOf(false) }
    val text = rememberSyncedText(value, onValue)
    OutlinedSecureTextField(
        state = text.state,
        inputTransformation = text.handOff,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        isError = error != null,
        supportingText = error?.let { { Text(it, Modifier.politeLiveRegion()) } },
        trailingIcon = {
            IconButton(onClick = {
                visible = !visible
            }, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
                Icon(
                    if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    stringResource(
                        if (visible) R.string.m3_profile_password_hide else R.string.m3_profile_password_show,
                    ),
                )
            }
        },
        // Hidden rather than the default, which follows the phone's show-passwords setting and so
        // can show each character for a moment as it is typed: this field never shows one.
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
    )
}

/**
 * The password asked for where the file was picked, in the same column — not a dialog over it.
 * While an import runs ([busy]) neither button answers: it cannot be called off once begun, and
 * Cancel would delete the file under it and take this card away with the import still writing.
 */
@Composable
private fun LockedImportCard(
    password: String,
    rejected: Boolean,
    onPassword: (String) -> Unit,
    onUnlock: () -> Unit,
    onCancel: () -> Unit,
    busy: Boolean,
) {
    PwnCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(PwnDimensions.cardPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.profile_import_locked))
            PasswordField(
                password,
                onPassword,
                R.string.profile_password,
                error = if (rejected) stringResource(R.string.profile_import_wrong_password) else null,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PwnOutlinedButton(onClick = onCancel, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.common_cancel))
                }
                Button(onClick = onUnlock, enabled = password.isNotBlank() && !busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.profile_import_unlock))
                }
            }
        }
    }
}

package com.pwnall.health

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.format.TextStyle
import kotlin.math.min

/**
 * Time in the feed apps — TikTok, Instagram, YouTube, Reddit and their kind — read from Android's own
 * usage log, and the two reminders it feeds: the eyes, after a long sitting without a break, and the
 * head, after a long day of feed. Beside them, and only counted, video, messengers and games.
 *
 * Nothing is written to the journal and nothing leaves the phone. Without Usage access — the same
 * one the sleep estimate asks for — the page says what the access is for and opens its screen.
 */
@Composable
fun ScreenTimeScreen(modifier: Modifier, onBack: () -> Unit, onBreathing: () -> Unit) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(hasUsageStatsAccess(context)) }
    var days by remember { mutableStateOf<List<FeedDay>?>(null) }
    var settings by remember { mutableStateOf(ScreenTime.settings(context)) }
    // Bumped on every return to the page, so the figures are as fresh as the phone's log. Opening
    // the page is such a return too, so nothing is read before that first bump: read at once as
    // well, the week's log would be read twice, the first reading dropped as the bump came after it.
    var reads by remember { mutableIntStateOf(0) }
    var canPost by remember { mutableStateOf(ScreenTime.canPost(context)) }
    LifecycleResumeEffect(Unit) {
        access = hasUsageStatsAccess(context)
        canPost = ScreenTime.canPost(context)
        reads++
        onPauseOrDispose { }
    }
    LaunchedEffect(reads, access) {
        if (reads > 0) days = if (access) ScreenTime.read(context) else emptyList()
    }

    val usageAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        access = hasUsageStatsAccess(context)
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canPost = ScreenTime.canPost(context)
    }
    val notificationSettings = rememberNotificationSettings { canPost = ScreenTime.canPost(context) }
    fun change(next: ScreenTimeSettings) {
        val turnedOn = next.anyOn && !settings.anyOn
        settings = next
        ScreenTime.save(context, next)
        val granted =
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (turnedOn && !granted) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val read = days.orEmpty().takeIf { access }.orEmpty()
    Column(modifier.fillMaxSize()) {
        val title = stringResource(R.string.screen_time_title)
        PwnTopBar(
            title = title,
            onBack = onBack,
            sub = read.lastOrNull()?.let {
                stringResource(AppKind.FEED.titleRes) + " \u00b7 " + minutesText(it.totalMs)
            },
            scene = remember { EyeScene() },
            share = EYE_SHARE,
        ) { HelpDot(title) { Text(stringResource(R.string.screen_time_help)) } }
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!access) AccessPart { usageAccess.openUsageAccess(context) }
            read.lastOrNull()?.let { TodayPart(it, settings) }
            // Android's log has nothing yet, as on the first day: said, rather than a page with no figures.
            if (access && days?.isEmpty() == true) {
                Text(stringResource(R.string.screen_time_none_today), color = PwnMuted)
            }
            if (read.size > 1) WeekPart(read, settings)
            // Only the kinds the week has any time in: a part of zeroes for games
            // nobody plays is a page longer and says nothing.
            COUNTED_KINDS.forEach { kind ->
                if (read.any { it.msOf(kind) > 0 }) TrackedPart(read, kind)
            }
            Reminders(
                settings,
                enabled = access,
                allowNotices = notificationSettings.takeUnless { canPost },
                onChange = ::change,
            )
            Tips()
            Spacer(Modifier.height(8.dp))
        }
        PageFoot { PwnWideButton(Icons.Outlined.Air, stringResource(R.string.screen_time_breathing), onBreathing) }
    }
}

/** How much of the window the eye takes. */
private const val EYE_SHARE = 0.4f

/** The kinds counted and shown without a reminder, in the order their parts come. */
private val COUNTED_KINDS = listOf(AppKind.VIDEO, AppKind.MESSENGER, AppKind.GAME)

/** An app is listed from this much time in it: the rows are for where the time went. */
private const val SHOWN_FROM_MS = 60_000L

private val AppKind.titleRes: Int
    get() = when (this) {
        AppKind.FEED -> R.string.screen_time_feeds_title
        AppKind.VIDEO -> R.string.screen_time_video_title
        AppKind.MESSENGER -> R.string.screen_time_messengers_title
        AppKind.GAME -> R.string.screen_time_games_title
    }

/** The colour of a kind's bars. */
private val AppKind.color: Color
    @Composable get() = when (this) {
        AppKind.FEED -> PwnIndigo
        AppKind.VIDEO -> PwnBlue
        AppKind.MESSENGER -> PwnGreen
        AppKind.GAME -> PwnPurple
    }

/** [ms] as the page says every figure: "47 min" or "1 h 5 min", in whole minutes. */
@Composable
private fun minutesText(ms: Long): String = durationLabel(LocalResources.current, minutesOf(ms))

/** What the page needs from Android before it can count anything, and the way there. */
@Composable
private fun AccessPart(onOpen: () -> Unit) {
    SheetPart(stringResource(R.string.screen_time_access_title)) {
        Text(stringResource(R.string.screen_time_access_body), color = PwnMuted)
        FilledTonalButton(onClick = onOpen, modifier = Modifier.heightIn(min = PwnDimensions.minimumTarget)) {
            Text(stringResource(R.string.screen_time_access_button))
        }
    }
}

@Composable
private fun TodayPart(today: FeedDay, settings: ScreenTimeSettings) {
    val limitMs = settings.brainMinutes * 60_000L
    val overDay = today.totalMs >= limitMs
    val overSitting = today.longestSessionMs >= settings.eyesMinutes * 60_000L
    SheetPart(
        stringResource(AppKind.FEED.titleRes),
        trailing = { Total(today.totalMs, if (overDay) PwnWarn else MaterialTheme.colorScheme.onSurface) },
    ) {
        if (overDay) OverLine(settings.brainMinutes)
        UsedApps(today, AppKind.FEED) { ms -> ms.toFloat() / limitMs }
        PwnRow(
            title = stringResource(R.string.screen_time_longest, minutesText(today.longestSessionMs)),
            sub = if (overSitting) overText(settings.eyesMinutes) else null,
            icon = Icons.Outlined.Timer,
            rule = false,
        )
    }
}

/** The day's time in a kind of apps, at the end of its heading. */
@Composable
private fun Total(ms: Long, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(minutesText(ms), style = MaterialTheme.typography.titleLarge, color = color)
}

/**
 * "Over 2 h", under a figure drawn in the warning colour: the step it has passed said in words as
 * well, since a colour alone is lost on anybody who cannot tell it from the others.
 */
@Composable
private fun OverLine(minutes: Int) {
    Text(overText(minutes), style = MaterialTheme.typography.bodyMedium, color = PwnWarn)
}

@Composable
private fun overText(minutes: Int): String =
    stringResource(R.string.screen_time_over, durationLabel(LocalResources.current, minutes))

/** The feeds' days, one of them named over the bars with its time: today until another is tapped. */
@Composable
private fun WeekPart(days: List<FeedDay>, settings: ScreenTimeSettings) {
    val locale = LocalLocale.current.platformLocale
    var picked by rememberSaveable(days.size) { mutableIntStateOf(days.lastIndex) }
    val chosen = days[picked]
    val dayFormat = remember(locale) { localizedDatePattern(locale, "EEEEdMMMM", "EEEE, d MMMM") }
    val spoken = days.map { it.day.dayOfWeek.getDisplayName(TextStyle.FULL, locale) + " " + minutesText(it.totalMs) }
    SheetPart(
        sinceText(days) ?: stringResource(R.string.screen_time_week),
        trailing = { Total(chosen.totalMs) },
    ) {
        Text(chosen.day.format(dayFormat).replaceFirstChar { it.titlecase(locale) }, color = PwnMuted)
        DayBars(
            values = days.map { it.totalMs / 60_000.0 },
            picked = picked,
            onPick = { picked = it },
            spoken = spoken.joinToString(stringResource(R.string.list_comma)),
            goal = settings.brainMinutes.toDouble(),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(DAY_GAP)) {
                days.forEachIndexed { index, day ->
                    Text(
                        day.day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
                        Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (index == picked) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.screen_time_week_average, minutesText(days.dailyMean(FeedDay::totalMs))),
            style = MaterialTheme.typography.bodyMedium,
            color = PwnMuted,
        )
    }
}

/** "Since 21 Dec", where Android's log no longer holds the whole week; null where it does. */
@Composable
private fun sinceText(days: List<FeedDay>): String? {
    val locale = LocalLocale.current.platformLocale
    val pattern = remember(locale) { localizedDatePattern(locale, "dMMM", "d MMM") }
    return days.first().day.format(pattern).takeIf { days.size < FEED_DAYS }
        ?.let { stringResource(R.string.screen_time_since, it) }
}

/**
 * One counted-only kind — video, messengers, games — today per app, its longest sitting and the
 * week. No reminder reads it, so the bars are against the busiest app rather than a limit.
 */
@Composable
private fun TrackedPart(days: List<FeedDay>, kind: AppKind) {
    val today = days.last()
    val most = today.byApp.filterKeys { it.kind == kind }.values.fold(1L, ::maxOf)
    val week = days.sumOf { it.msOf(kind) }
    SheetPart(stringResource(kind.titleRes), trailing = { Total(today.msOf(kind)) }) {
        UsedApps(today, kind) { ms -> ms.toFloat() / most }
        val said = buildList {
            if (today.longestOf(kind) > 0) {
                add(stringResource(R.string.screen_time_category_longest, minutesText(today.longestOf(kind))))
            }
            if (days.size > 1) {
                val mean = minutesText(days.dailyMean { it.msOf(kind) })
                add(
                    sinceText(days)
                        ?.let { stringResource(R.string.screen_time_category_since, it, minutesText(week), mean) }
                        ?: stringResource(R.string.screen_time_category_week, minutesText(week), mean),
                )
            }
            add(stringResource(R.string.screen_time_tracked_note))
        }
        said.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PwnMuted) }
    }
}

/**
 * The apps of [kind] open [SHOWN_FROM_MS] or more [today], most time first, each bar the [share] of
 * its time. With nearly sixty apps listed, a row for each would bury the three that matter under
 * rows of zeroes; a day with none says so instead.
 */
@Composable
private fun UsedApps(today: FeedDay, kind: AppKind, share: (Long) -> Float) {
    val used = today.byApp
        .filter { (app, ms) -> app.kind == kind && ms >= SHOWN_FROM_MS }
        .toList()
        .sortedByDescending { it.second }
    // Two apps of half a minute each are a minute in the total and no row: not listed, but opened.
    if (today.msOf(kind) == 0L) {
        Text(
            stringResource(R.string.screen_time_none_today),
            style = MaterialTheme.typography.bodyMedium,
            color = PwnMuted,
        )
    }
    // Only the feeds' bars stand against a limit, the head's step, and their warning is said in
    // words as well ([OverLine]). The other kinds' stand against the busiest app, whose
    // full bar is no warning.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        used.forEach { (app, ms) ->
            val over = kind == AppKind.FEED && share(ms) >= 1f
            AppRow(app.label, minutesText(ms), share(ms), if (over) PwnWarn else kind.color)
        }
    }
}

@Composable
private fun AppRow(name: String, value: String, share: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.width(8.dp))
            Text(value, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
        }
        PwnMeter(share, color = color)
    }
}

/**
 * The two reminders. [enabled] is Usage access: without it neither can be switched on, and one already on can still
 * be switched off. [allowNotices] is the way to Android's notification settings, where those are what keeps a
 * reminder from showing.
 */
@Composable
private fun Reminders(
    settings: ScreenTimeSettings,
    enabled: Boolean,
    allowNotices: (() -> Unit)?,
    onChange: (ScreenTimeSettings) -> Unit,
) {
    Column {
        PwnSwitchRow(
            title = stringResource(R.string.screen_time_eyes_switch),
            body = stringResource(R.string.screen_time_eyes_switch_body),
            checked = settings.eyesOn,
            enabled = enabled || settings.eyesOn,
            onCheckedChange = { onChange(settings.copy(eyesOn = it)) },
            contentPadding = PaddingValues(vertical = 8.dp),
        )
        if (settings.eyesOn) {
            MinuteChoices(EYES_MINUTE_CHOICES, settings.eyesMinutes, enabled) {
                onChange(settings.copy(eyesMinutes = it))
            }
        }
        PwnSwitchRow(
            title = stringResource(R.string.screen_time_brain_switch),
            body = stringResource(R.string.screen_time_brain_switch_body),
            checked = settings.brainOn,
            enabled = enabled || settings.brainOn,
            onCheckedChange = { onChange(settings.copy(brainOn = it)) },
            contentPadding = PaddingValues(vertical = 8.dp),
        )
        if (settings.brainOn) {
            MinuteChoices(BRAIN_MINUTE_CHOICES, settings.brainMinutes, enabled) {
                onChange(settings.copy(brainMinutes = it))
            }
        }
        if (settings.anyOn && allowNotices != null) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(
                    stringResource(R.string.med_chat_ask_remind_notify),
                    style = MaterialTheme.typography.bodySmall,
                    color = PwnMuted,
                )
                PwnOutlinedButton(allowNotices, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.med_chat_notify_allow))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MinuteChoices(choices: List<Int>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val resources = LocalResources.current
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { minutes ->
            PwnChoiceChip(
                selected = minutes == selected,
                onClick = { onSelect(minutes) },
                label = durationLabel(resources, minutes),
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun Tips() {
    SheetPart(stringResource(R.string.screen_time_tips_title)) {
        listOf(
            R.string.screen_time_tip_eyes,
            R.string.screen_time_tip_blink,
            R.string.screen_time_tip_brain,
            R.string.screen_time_tip_night,
        ).forEach { Text("• " + stringResource(it), style = MaterialTheme.typography.bodyMedium) }
    }
}

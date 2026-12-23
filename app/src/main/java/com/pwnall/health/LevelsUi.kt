package com.pwnall.health

import android.content.Context
import android.database.SQLException
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Only foreground time counts, including an app left open through midnight on any screen. */
@Composable
internal fun RecordAppOpenDays() {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            recordOpenDays({ LocalDate.now() }) { day ->
                withContext(Dispatchers.IO) {
                    // A day opened for the first time moves the streak and the year's points, which a widget shows.
                    val first = StepsDb.get(context).dao().recordAppOpen(AppOpenDay(day.toString())) != -1L
                    if (first) refreshWidgets(context, WIDGETS_OF_LEVEL)
                }
            }
        }
    }
}

/**
 * The loop [RecordAppOpenDays] runs while the app is in front, with the clock and the write handed
 * in: each date [today] reads is recorded once, and a date that changes while the app stays open —
 * across midnight, on any screen — is recorded on the next round, within [OPEN_DAY_ROUND_MS].
 */
internal suspend fun recordOpenDays(today: () -> LocalDate, record: suspend (LocalDate) -> Unit) {
    var recorded: LocalDate? = null
    while (true) {
        val day = today()
        if (recorded != day) {
            // A full disk or a locked file is no reason to take the app down with it, at every
            // start, over a day on a badge: the day is asked for again on the next round.
            try {
                record(day)
                recorded = day
            } catch (failed: SQLException) {
                Log.w("Levels", "the day the app was opened was not recorded", failed)
            }
        }
        delay(OPEN_DAY_ROUND_MS)
    }
}

/** How often a foreground app looks at the date again. */
internal const val OPEN_DAY_ROUND_MS = 30_000L

/**
 * The last figure this process worked out, so the badge opens on it rather than on nothing.
 *
 * The counting is a database read and a fold over a year of rows, which takes a frame or two — and
 * the home screen is rebuilt every time the tab is left and come back to, so a count started again
 * from its zero each time would run the ring visibly up from LVL 0 on every visit. Held here it is
 * one value for the process, replaced only by a count of all four tables ([annualXpFlow]); a level
 * that has genuinely changed still arrives, one recomposition later.
 */
private val lastAnnualXp = mutableStateOf(AnnualXp())

/**
 * The year's count as the four tables behind it change: one figure for each answer they give
 * together, and none before the last of them has answered.
 *
 * Each table collected on its own from an empty list would finish the count over four empty lists
 * before the database had said anything: a zero on the badge and in [lastAnnualXp], then partial
 * sums as the tables came in one by one — the very run-up from LVL 0 the held value exists to spare
 * a returning visit.
 */
internal fun annualXpFlow(
    today: LocalDate,
    zone: ZoneId,
    days: Flow<List<DaySteps>>,
    journal: Flow<List<JournalEntry>>,
    visits: Flow<List<Appointment>>,
    opens: Flow<List<AppOpenDay>>,
): Flow<AnnualXp> = combine(days, journal, visits, opens) { stepDays, entries, appointments, openDays ->
    annualXp(today, stepDays, entries, appointments, openDays, zone)
}

@Composable
internal fun rememberAnnualXp(today: LocalDate): AnnualXp {
    val context = LocalContext.current
    val dao = remember(context) { StepsDb.get(context).dao() }
    val zone = ZoneId.systemDefault()
    val counts = remember(dao, today, zone) {
        val start = today.withDayOfYear(1).toString()
        val counted = annualXpFlow(
            today,
            zone,
            dao.daysSince(start),
            // The two kinds the year counts, not a year of a watch's readings.
            dao.journalOfKindsBetween(listOf(KIND_EAT, KIND_ACTIVITY), start, today.toString()),
            dao.appointments(),
            dao.appOpenDays(),
        )
        // The fold over a year of rows stays off the main thread.
        counted.flowOn(Dispatchers.Default).onEach { lastAnnualXp.value = it }
    }
    val xp by counts.collectAsStateWithLifecycle(lastAnnualXp.value)
    return xp
}

@Composable
internal fun LevelBadge(xp: AnnualXp, onOpen: () -> Unit) {
    val progress = xp.progress
    val level = progress.level.toLong().formatted()
    val spoken = "${stringResource(R.string.level_short)} $level"
    // A floor rather than a size: at a large font scale the figure outgrows the ring, and the
    // badge grows with it, square, instead of cutting the number off.
    Box(
        Modifier.squareAtLeast(48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.level_details), onClick = onOpen)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.matchParentSize().padding(2.dp),
            color = PwnSun,
            trackColor = Color.White.copy(alpha = 0.25f),
            strokeWidth = 3.5.dp,
        )
        Text(
            level,
            Modifier.padding(8.dp).clearAndSetSemantics { },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * The level on a page of its own: the year as a dot a day with the days the app was opened on, what the
 * level stands at, the medals, and the six kinds of record that pay for it. A page rather than a
 * dialog: a dialog is an interruption, and a year's progress is something to look at.
 */
@Composable
internal fun LevelsScreen(modifier: Modifier, onBack: () -> Unit) {
    val today = rememberToday()
    val xp = rememberAnnualXp(today)
    val context = LocalContext.current
    val dao = remember(context) { StepsDb.get(context).dao() }
    val opens by remember(dao) { dao.appOpenDays() }.collectAsStateWithLifecycle(emptyList())
    val days by remember(dao, today.year) { dao.daysSince(today.withDayOfYear(1).toString()) }
        .collectAsStateWithLifecycle(emptyList())
    val medals = remember(days, today.year) { stepAchievements(days, today.year) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    val scroll = rememberScrollState()
    val medal = opened?.takeIf { rung -> medals.any { it.threshold == rung } }
    PwnPageHost(sheet = medal != null, onClose = { opened = null }, modifier = modifier) { base ->
        if (medal == null) {
            LevelsPage(base, today, xp, opens, days, medals, scroll, onBack) { opened = it }
        } else {
            MedalPages(medals, medal, days.sumOf(DaySteps::steps), { opened = it }, { opened = null }, base)
        }
    }
}

/** The page of the medal for [opened] steps, and over it the picture to send once it is won. */
@Composable
internal fun MedalPages(
    medals: List<Achievement>,
    opened: Long,
    walked: Long,
    onOpen: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sharing by rememberSaveable { mutableStateOf(false) }
    val medal = medals.first { it.threshold == opened }
    val prize = medalPrize(medal, medals)
    if (sharing && prize != null) {
        BackHandler { sharing = false }
        PosterPage(prize, { sharing = false }, modifier)
    } else {
        MedalPage(modifier, medal, medals, walked, onClose, { sharing = true }, onOpen)
    }
}

@Composable
private fun LevelsPage(
    modifier: Modifier,
    today: LocalDate,
    xp: AnnualXp,
    opens: List<AppOpenDay>,
    days: List<DaySteps>,
    medals: List<Achievement>,
    scroll: ScrollState,
    onBack: () -> Unit,
    onMedal: (Long) -> Unit,
) {
    val streak = remember(opens, today) { openingStreak(opens, today) }
    val scene = remember(opens, today, streak) { yearScene(opens, today, streak) }
    val run = pluralStringResource(R.plurals.widget_level_streak, streak, streak)
    Column(modifier.fillMaxSize()) {
        PwnTopBar(
            stringResource(R.string.level_screen_title),
            onBack,
            sub = "${stringResource(R.string.level_dots)} · $run",
            scene = scene,
            share = YEAR_SHARE,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).panelVerticalScroll(scroll)
                .padding(horizontal = 20.dp)
                .padding(bottom = LocalBottomBarInset.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            LevelStanding(xp.progress)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PwnSectionTitle(
                    stringResource(R.string.level_step_medals),
                    stringResource(R.string.achievement_year_value, days.sumOf(DaySteps::steps).formatted()),
                )
                StepMedals(medals, null, onMedal)
            }
            LevelSources(xp)
        }
    }
}

/** A dot a day of the year: large where the app was opened, in yellow for the run of days that is still on. */
private fun yearScene(opens: List<AppOpenDay>, today: LocalDate, streak: Int): DotScene {
    val opened = opens.mapNotNullTo(HashSet()) { it.day.toLocalDateOrNull() }
    val last = if (today in opened) today else today.minusDays(1)
    val since = last.minusDays(streak.toLong())
    val cells = (1..today.lengthOfYear()).map(today::withDayOfYear).map { day ->
        when {
            day > since && day <= last -> DotCell(OPEN_DAY, tone = DotTone.SUN)
            day in opened -> DotCell(OPEN_DAY)
            else -> DotCell(QUIET_DAY, if (day > today) 0.3f else 0.45f)
        }
    }
    return CellsScene("year", DAYS_ACROSS, cells, CellMargins(largest = DAY_ROOM))
}

/** The level and how far into the next one it is. */
@Composable
private fun LevelStanding(progress: LevelProgress) {
    val maxed = progress.level == MAX_USER_LEVEL
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PwnSectionTitle(
            stringResource(R.string.level_title, progress.level),
            if (maxed) {
                null
            } else {
                stringResource(R.string.level_xp_of, progress.earned.formatted(), progress.required.formatted())
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(if (maxed) R.string.level_max else R.string.level_to_next)
                    .replaceFirstChar(Char::uppercase),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!maxed) {
                Text(
                    stringResource(R.string.level_xp_value, (progress.required - progress.earned).formatted()),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        PwnMeter(progress.fraction)
    }
}

/** The year's medals side by side, the won ones in yellow; [chosen] is the one its page is open on. */
@Composable
internal fun StepMedals(medals: List<Achievement>, chosen: Long?, onOpen: (Long) -> Unit) {
    val short = compactNumbers()
    Row(Modifier.fillMaxWidth()) {
        medals.forEach { medal ->
            val name = short.format(medal.threshold)
            val state = medal.earnedOnDay?.let { stringResource(R.string.achievement_earned_value, dayInWords(it)) }
                ?: stringResource(R.string.achievement_locked)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(PwnCorners.large))
                    .clickable(role = Role.Button) { onOpen(medal.threshold) }
                    .semantics(mergeDescendants = true) {
                        stateDescription = state
                        selected = medal.threshold == chosen
                    }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val ring = if (medal.threshold == chosen) MaterialTheme.colorScheme.primary else Color.Transparent
                Box(
                    Modifier.border(2.dp, ring, CircleShape).padding(4.dp).size(44.dp).background(
                        if (medal.earned) PwnSun else MaterialTheme.colorScheme.primaryContainer,
                        CircleShape,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.EmojiEvents,
                        null,
                        Modifier.size(24.dp),
                        tint = if (medal.earned) PwnOnSun else PwnMuted,
                    )
                }
                Text(
                    name,
                    color = if (medal.earned) PwnInk else PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** What earned the year's XP, one row per kind with the rule it is counted by. */
@Composable
private fun LevelSources(xp: AnnualXp) {
    val sources = listOf(
        LevelSource(R.string.level_opens, R.string.level_rule_opens, Icons.Outlined.Smartphone, xp.opens),
        LevelSource(R.string.level_steps, R.string.level_rule_steps, WalkIcon, xp.steps),
        LevelSource(R.string.level_meals, R.string.level_rule_meals, CalendarFilter.FOOD.icon, xp.meals),
        LevelSource(R.string.level_workouts, R.string.level_rule_workouts, CalendarFilter.WORKOUTS.icon, xp.workouts),
        LevelSource(R.string.level_visits, R.string.level_rule_visits, CalendarFilter.VISITS.icon, xp.visits),
        LevelSource(R.string.level_medals, R.string.level_rule_medals, Icons.Outlined.EmojiEvents, xp.medals),
    )
    Column {
        PwnSectionTitle(
            stringResource(R.string.level_sources),
            stringResource(R.string.level_year_xp, xp.total.formatted()),
        )
        sources.forEachIndexed { index, source ->
            PwnRow(
                stringResource(source.title),
                sub = stringResource(source.rule),
                icon = source.icon,
                rule = index < sources.lastIndex,
            ) {
                Text(
                    stringResource(R.string.level_xp_value, source.xp.formatted()),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

private class LevelSource(val title: Int, val rule: Int, val icon: ImageVector, val xp: Long)

/** One medal of the year: the medal itself, the day it was won or the way still left to it. */
@Composable
private fun MedalPage(
    modifier: Modifier,
    medal: Achievement,
    medals: List<Achievement>,
    walked: Long,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpen: (Long) -> Unit,
) {
    val scene = remember(medal) { MedalScene("${medal.threshold}", medal.earned, medal.progress) }
    val share = medal.earnedOnDay?.let { onShare }
    Column(modifier.fillMaxSize()) {
        PwnTopBar(
            stringResource(
                R.string.home_peak_hour,
                compactNumbers().format(medal.threshold),
                stringResource(R.string.steps_unit),
            ),
            onBack,
            sub = medal.earnedOnDay?.let { stringResource(R.string.achievement_earned_value, dayInWords(it)) }
                ?: stringResource(R.string.achievement_locked),
            scene = scene,
            share = MEDAL_SHARE,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).panelVerticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StepMedals(medals, medal.threshold, onOpen)
            if (medal.earned) {
                Text(
                    stringResource(R.string.achievement_year_value, medal.threshold.formatted()),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(R.string.medal_left, (medal.threshold - walked).coerceAtLeast(0).formatted()),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        stringResource(R.string.home_percent, (medal.progress * 100).toInt()),
                        color = PwnMuted,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                PwnMeter(medal.progress)
            }
        }
        share?.let {
            Button(
                it,
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = LocalBottomBarInset.current + 16.dp)
                    .heightIn(min = PwnDimensions.mediumButtonHeight),
            ) { Text(stringResource(R.string.poster_open)) }
        }
    }
}

/** What a won [medal]'s picture says; null for one that has no day to its name. */
@Composable
private fun medalPrize(medal: Achievement, medals: List<Achievement>): Prize? {
    val day = medal.earnedOnDay ?: return null
    val title = stringResource(R.string.achievement_earned_value, dayInWords(day))
    val unit = stringResource(R.string.prize_year)
    val won = PrizeFact(
        stringResource(R.string.routines_of, medals.count(Achievement::earned), medals.size),
        stringResource(R.string.level_step_medals),
    )
    return remember(medal, title, unit, won) {
        val name = "PWN.Health-${badgeLabel(medal.threshold)}"
        Prize(title, medal.threshold.formatted(), unit, listOf(won), MedalScene("poster", true), name)
    }
}

@Composable
private fun dayInWords(day: String): String {
    val locale = LocalLocale.current.platformLocale
    return dayLabel(day, remember(locale) { localizedDatePattern(locale, "yMMMMd", "d MMMM yyyy") })
}

/** How much of the window the year and a medal take on their pages. */
private const val YEAR_SHARE = 0.42f
private const val MEDAL_SHARE = 0.56f

/** The year in fourteen rows as wide as a phone, a day no further from the next row than from the next day. */
private const val DAYS_ACROSS = 27
private const val DAY_ROOM = 15f
private const val OPEN_DAY = 0.74f
private const val QUIET_DAY = 0.18f

/**
 * A square as large as its content needs and never smaller than [minimum]: a badge that grows with
 * the font scale instead of clipping its number, without claiming the width it is offered.
 */
private fun Modifier.squareAtLeast(minimum: Dp) = layout { measurable, constraints ->
    val side = maxOf(
        minimum.roundToPx(),
        measurable.maxIntrinsicWidth(constraints.maxHeight),
        measurable.maxIntrinsicHeight(constraints.maxWidth),
    ).coerceAtMost(minOf(constraints.maxWidth, constraints.maxHeight))
    val placeable = measurable.measure(Constraints.fixed(side, side))
    layout(side, side) { placeable.place(0, 0) }
}

/**
 * Whether this phone wants to see movement at all. A person who has turned animations off in
 * developer options or in accessibility gets the symptom chat's three dots standing still.
 */
internal fun Context.animationsOn(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

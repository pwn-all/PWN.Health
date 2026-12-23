package com.pwnall.health

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Morning from five, afternoon from noon, evening from six, and night from eleven round to five. */
internal fun greetingForHour(hour: Int): Int = when (hour) {
    in 5..11 -> R.string.home_good_morning
    in 12..17 -> R.string.home_good_afternoon
    in 18..22 -> R.string.home_good_evening
    else -> R.string.home_good_night
}

/**
 * The top of the home page: the greeting and the day, the figure of the metric chosen under it, and
 * the day drawn as hills behind them, one an hour, with what was written down standing on its hour.
 * A finger along the hills reads the figure back as it was at that hour.
 */
@Composable
internal fun HomeHero(
    today: HomeToday,
    face: MetricFace,
    doses: List<PlannedDose>,
    zone: ZoneId,
    content: @Composable () -> Unit,
) {
    // Read again every minute: a screen left open across noon says good afternoon on its own. Only
    // while it can be seen, and at once on the way back to it, rather than through a night in the
    // background the step service keeps the process for.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val minute by produceState(minuteNow(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = minuteNow()
                delay(60_000)
            }
        }
    }
    val now = minute / 60f
    val cursor = remember { DayCursor(now) }
    SideEffect { cursor.tick(now) }
    val stage = LocalDotStage.current
    LaunchedEffect(cursor, stage) { snapshotFlow { cursor.at }.collect { stage?.ask() } }
    val hills = remember(face.hours) {
        val top = face.hours.maxOrNull()?.takeIf { it > 0f } ?: 1f
        face.hours.map { it / top }
    }
    val scene = remember(hills, now) { ReliefScene(hills, { cursor.at }, now) }
    val pins = remember(today.journal, doses, now, zone) { dayPins(today.journal, doses, now, zone) }
    val pattern = localizedDatePattern(LocalLocale.current.platformLocale, "EEEEdMMMM", "EEEE, d MMMM")
    PwnHero(
        title = stringResource(greetingForHour(minute / 60)),
        sub = LocalDate.now().format(pattern).replaceFirstChar { it.titlecase(LocalLocale.current.platformLocale) },
        scene = scene,
        share = HOME_SHARE,
        below = { DayFigure(face, cursor) },
        over = { DayHills(hills, pins, cursor) },
        actions = content,
    )
}

private fun minuteNow(): Int = LocalTime.now().let { it.hour * 60 + it.minute }

/** What stands on the hills: the day's meals, workouts and doses taken, and the doses still to come. */
private fun dayPins(journal: List<JournalEntry>, doses: List<PlannedDose>, now: Float, zone: ZoneId): List<DayPin> =
    journal.filter { it.kind == KIND_EAT || it.kind == KIND_ACTIVITY || it.kind == KIND_MED }.map {
        val at = Instant.ofEpochMilli(it.occurredAt).atZone(zone)
        DayPin(at.hour + at.minute / 60f, it.visual().icon, "${it.title} ${clockText(at.hour * 60 + at.minute)}")
    } + doses.filterNot(PlannedDose::taken).map {
        val hour = it.minuteOfDay / 60f
        DayPin(hour, kindVisual(KIND_MED).icon, "${it.name} ${clockText(it.minuteOfDay)}", due = hour >= now)
    }

/**
 * The one thing the home page has to say now, and what answers it. With nothing to say, a line for
 * the day: one of a set, in turn.
 */
@Composable
internal fun HomeAsk(notice: HomeNotice?) {
    AnimatedContent(
        notice,
        contentKey = { it?.key },
        transitionSpec = { fadeIn(PwnMotion.effects()) togetherWith fadeOut(PwnMotion.effects()) },
        label = "ask",
    ) { said ->
        if (said == null) {
            val lines = stringArrayResource(R.array.home_motivations)
            Text(
                lines[LocalDate.now().dayOfYear % lines.size],
                Modifier.padding(vertical = 8.dp),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth()
                        .then(said.onClick?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            said.headline,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = NOTICE_HEADLINE_LINES,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            said.message,
                            color = PwnMuted,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = ASK_LINES,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (said.onDismiss != null) {
                        IconButton(said.onDismiss) {
                            Icon(
                                Icons.Outlined.Close,
                                stringResource(R.string.home_notice_dismiss, said.headline),
                                Modifier.size(NOTICE_DISMISS_GLYPH),
                                tint = PwnMuted,
                            )
                        }
                    } else if (said.onClick != null) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = PwnMuted)
                    }
                }
                said.action?.let { (word, act) -> Button(act) { Text(word) } }
            }
        }
    }
}

/** The rows under it: the water of the day with a glass to add, the figure's own page, and the chat. */
@Composable
internal fun HomeRows(
    face: MetricFace,
    journal: List<JournalEntry>,
    profile: UserProfile,
    quickLog: QuickLogState,
    onOpenMetric: () -> Unit,
    onChat: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val drunk = journal.filter { it.kind == KIND_WATER }.sumOf { it.servingG }.toInt()
    val target = waterTargetMl(profile.weightKg)
    val added = stringResource(R.string.water_title)
    Column {
        PwnRow(
            title = stringResource(R.string.water_title),
            sub = waterOfTargetText(resources, drunk, target, profile.imperial),
            icon = kindVisual(KIND_WATER).icon,
        ) {
            FilledTonalButton(
                onClick = {
                    quickLog.log(scope, KIND_WATER, added) {
                        StepsDb.get(context).logWater(waterEntry(resources, GLASS_ML, LocalDate.now().toString()))
                    }
                },
                enabled = !quickLog.locked(KIND_WATER),
            ) { Text(formatVolumeAdd(resources, GLASS_ML, profile.imperial)) }
        }
        PwnRow(face.chartTitle, sub = face.detail, icon = face.icon, onClick = onOpenMetric)
        PwnRow(
            stringResource(R.string.symptom_chat_title),
            icon = Icons.AutoMirrored.Outlined.Chat,
            rule = false,
            onClick = onChat,
        )
    }
}

/** One tap of water. */
private const val GLASS_ML = 250

/** How much of the window the day's hills take on the home page. */
private const val HOME_SHARE = 0.565f
private const val ASK_LINES = 3

/**
 * The notices this screen has already shown, by key.
 *
 * Not the single rising journal-row watermark the blood work keeps ([LabNoticeLog]): a home notice
 * is not a journal row at all — a cycle nudge is derived, advice carries a string id, a dose is a
 * course and a slot on a day. A set of keys is the only thing that can hold all three, and it is
 * pruned to what is on screen every time the shade opens, so it cannot grow without bound.
 */
internal object HomeNoticeLog {
    private const val PREFS = "home_notices"
    private const val SEEN = "seen_keys"

    fun seen(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(SEEN, emptySet()).orEmpty()

    /** Marks everything on screen read, and forgets every key that is no longer among them. */
    fun markSeen(context: Context, keys: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putStringSet(SEEN, keys) }
    }
}

/**
 * The keys the home screen files its advice notices under, one for each of [advice] and in its
 * order. An advice is named by what it says — its topic and its own id — and not by where it
 * stands in the list. The list grows and shrinks through the day: the two nutrition lines at its
 * head come and go with the hour and with what has been eaten. A key that carried the position
 * would move every advice below a line that left up one, match nothing in the seen-set and light
 * the bell again over notices already read.
 *
 * The count at the end is only for two advices sharing an id, which none does: the second of them
 * would get ":2", so that no two notices ever share a key.
 */
internal fun adviceNoticeKeys(advice: List<Advice>): List<String> {
    val met = HashMap<String, Int>()
    return advice.map { item ->
        val name = "advice:${item.topic.name}:${item.id}"
        val nth = (met[name] ?: 0) + 1
        met[name] = nth
        if (nth == 1) name else "$name:$nth"
    }
}

/**
 * One thing the home screen has to say under the cards: what it is about, the sentence itself,
 * and a line under that — the cycle's next date, the advice's detail, the word for what a tap does.
 */
internal data class HomeNotice(
    val key: String,
    val label: String,
    val headline: String,
    val message: String,
    val icon: ImageVector,
    /**
     * Sorts above everything else and stays until it is answered rather than until it is read.
     *
     * It does not mean "cannot be refused": the first-cycle ask is pinned and still carries its
     * permanent dismissal, because an app that keeps asking after a no is an app whose card gets
     * swiped past without being read. A missed dose has no dismissal because it clears itself the
     * moment the dose is marked.
     */
    val pinned: Boolean = false,
    /** What answers it at once, without opening anything: its word and the act. */
    val action: Pair<String, () -> Unit>? = null,
    val onDismiss: (() -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
)

/** The air on either side of the round art icon, so the text clears it rather than abutting it. */
private val NOTICE_ART_GAP = 10.dp

/** The same for the control on the right, which is a target to hit rather than a picture to read. */
private val NOTICE_CONTROL_GAP = 20.dp

/**
 * What is left of the card's own margin once the icons have taken their share of it on the outside.
 * Without this the ten and the twenty would stand on top of the sixteen every card on the page keeps
 * and the notice would sit visibly further in than its neighbours.
 */
private val NOTICE_CARD_PADDING = 16.dp - NOTICE_ART_GAP

/** An IconButton lays itself out at the minimum touch target whatever the glyph in it measures. */
private val NOTICE_TOUCH_TARGET = 48.dp

/** The close glyph drawn inside that target. */
private val NOTICE_DISMISS_GLYPH = 20.dp

/**
 * Half the difference between the dismiss button's touch target and its glyph is empty space the
 * button already carries, so padding it by the whole gap would stand the cross visibly further from
 * the text than the chevron stands; only the remainder is padding.
 */
private val NOTICE_DISMISS_PADDING = NOTICE_CONTROL_GAP - (NOTICE_TOUCH_TARGET - NOTICE_DISMISS_GLYPH) / 2

/** The air between the label, the headline and the sentence under it. */
private val NOTICE_LINE_GAP = 4.dp

/**
 * Two lines of headline and four of message.
 *
 * A shade scrolls, so a notice may stand taller than a pager page, and it has no height floor:
 * a list has no neighbouring page to be level with.
 */
private const val NOTICE_HEADLINE_LINES = 2
private const val NOTICE_MESSAGE_LINES = 4

/**
 * One notice in the shade: the round picture, what it is about, the sentence, and the control.
 *
 * Opening and dismissing are not alternatives: the row opens whatever has [HomeNotice.onClick], and
 * the cross dismisses whatever has [HomeNotice.onDismiss]. A pinned notice has to be openable
 * without also being swipeable past.
 */
@Composable
internal fun HomeNoticeRow(notice: HomeNotice, unread: Boolean) {
    // The card is the secondary container, and the muted grey every other card prints its small
    // lines in falls short of 4.5:1 on it in daylight. The container's own content colour carries
    // them instead; size and weight keep the label, headline and sentence apart.
    val secondaryInk = MaterialTheme.colorScheme.onSecondaryContainer
    PwnCard(Modifier.fillMaxWidth(), containerColor = PwnPurpleSoft, onClick = notice.onClick) {
        // Each gap is padding on the icon that asks for it rather than one arrangement spacing
        // shared by the row: the two add up, and the clearance the icons were given would have
        // shown on screen as that clearance plus another fourteen.
        Row(
            Modifier.padding(horizontal = NOTICE_CARD_PADDING, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.padding(horizontal = NOTICE_ART_GAP).size(48.dp)
                    .background(PwnSurfaceElevated, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(notice.icon, null, Modifier.size(24.dp), tint = PwnIndigo)
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(NOTICE_LINE_GAP),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (unread) {
                        Box(
                            // Said by the bell that brought the reader here; a second node would
                            // announce the dot as a control, which it is not.
                            Modifier.size(NOTICE_DOT).clearAndSetSemantics { }
                                .background(PwnBleed, CircleShape),
                        )
                    }
                    // As written and at the label role's own tracking: a line of capitals spaced
                    // wide is slower to read than the word, and weight marks it out just as well.
                    Text(
                        notice.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = secondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    notice.headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = NOTICE_HEADLINE_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
                // What will not fit is one tap away: the row opens the same advice in a dialog that
                // prints the whole of it. A notice tall enough to hold every sentence is a page.
                Text(
                    notice.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryInk,
                    maxLines = NOTICE_MESSAGE_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (notice.onDismiss != null) {
                IconButton(
                    notice.onDismiss,
                    Modifier.padding(horizontal = NOTICE_DISMISS_PADDING),
                    colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted),
                ) {
                    // Named for what it throws away: a bare "Close" beside the first-cycle ask
                    // would not say that the ask never comes back.
                    Icon(
                        Icons.Outlined.Close,
                        stringResource(R.string.home_notice_dismiss, notice.headline),
                        Modifier.size(NOTICE_DISMISS_GLYPH),
                    )
                }
            } else if (notice.onClick != null) {
                Box(
                    Modifier.padding(horizontal = NOTICE_CONTROL_GAP).size(34.dp)
                        .background(PwnSurfaceElevated, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(22.dp), tint = PwnMuted)
                }
            }
        }
    }
}

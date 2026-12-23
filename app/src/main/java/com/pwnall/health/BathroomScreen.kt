package com.pwnall.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The bathroom, on its own screen: the week in dots, one a visit, and the visit being written down
 * under it.
 *
 * Not a list on the habits screen beside alcohol and tobacco: these are separate questions asked at
 * separate moments. The two here are one question with two ends, so they are two halves of one
 * switch, and the field shows the week of whichever is chosen. What the visit felt like can be left
 * unsaid, and on most visits is.
 *
 * Nothing here reaches Health Connect: it has no record type for any of it, the sensations least
 * of all.
 */
@Composable
fun BathroomScreen(modifier: Modifier, onBack: () -> Unit, day: String? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val scope = rememberCoroutineScope()
    val filed = day.toLocalDateOrNull() ?: rememberToday()
    val quickLog = rememberQuickLog()
    val journal by remember(filed) {
        db.dao().journalOfKindsBetween(
            BATHROOM_KINDS,
            filed.minusDays(HABIT_WINDOW_DAYS - 1L).toString(),
            filed.toString(),
        )
    }.collectAsStateWithLifecycle(emptyList())
    val todays = remember(journal, filed) { bathroomDay(journal, filed) }
    val week = remember(journal, filed) { bathroomWeek(journal, filed) }
    var stool by rememberSaveable { mutableStateOf(true) }
    // Most visits are the normal one, so the commonest answer is already given.
    var chosen by rememberSaveable { mutableStateOf(StoolKind.NORMAL) }
    // The ticks belong to the visit being filed rather than to the screen: they go in with it and are
    // gone the moment it is filed, or the other half is turned to.
    var notes by rememberSaveable { mutableStateOf(emptySet<BathroomNote>()) }
    var history by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.bathroom_title)
    if (history) {
        RecordsPage(title, BATHROOM_KINDS, { history = false })
        return
    }
    val kind = chosen.takeIf { stool }
    val locale = LocalLocale.current.platformLocale
    val days = remember(filed) { List(HABIT_WINDOW_DAYS) { filed.minusDays(HABIT_WINDOW_DAYS - 1L - it) } }
    val counts = days.map { date -> bathroomDay(journal, date).let { if (stool) it.stools else it.urinations } }
    var shown by rememberSaveable { mutableIntStateOf(HABIT_WINDOW_DAYS - 1) }
    val said = pluralStringResource(R.plurals.bathroom_today, todays.stools, todays.stools)
    val visits = pluralStringResource(R.plurals.bathroom_today, todays.urinations, todays.urinations)

    FormPage(
        title = title,
        modifier = modifier,
        onBack = onBack,
        sub = otherDayText(day) ?: if (shown == days.lastIndex) {
            if (stool) said else visits
        } else {
            "${fullDayText(days[shown])}: ${counts[shown]}"
        },
        scene = remember(counts, shown) { TallyScene("bathroom", counts, shown) },
        share = TALLY_SHARE,
        over = {
            HeroBars(
                count = days.size,
                selected = shown,
                labels = days.mapIndexed { at, date ->
                    at to date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale)
                },
                spoken = "${fullDayText(days[shown])}: ${counts[shown]}",
                onSelected = { shown = it },
                side = TALLY_SIDE,
            )
        },
        actions = {
            // Why a visit is worth a tap: once, behind the question mark at the top.
            HelpDot(title) {
                Text(stringResource(R.string.bathroom_subtitle))
                Text(stringResource(R.string.urination_hint))
            }
            HistoryButton { history = true }
        },
        foot = {
            val added = quickLogAdded(stringResource(kind?.titleRes ?: R.string.urination_title))
            FormButton(stringResource(R.string.common_add), enabled = !quickLog.locked(bathroomKey(kind))) {
                // Taken out of the ticks here rather than inside the write: they are emptied below and
                // the write runs after that.
                val felt = BathroomNote.entries.filter { it in notes }
                quickLog.log(scope, bathroomKey(kind), added) {
                    // The day is read at the tap, not at composition: a screen left open
                    // across midnight would file this visit under yesterday.
                    val filedUnder = day.orToday()
                    if (kind == null) {
                        // Through logUrination rather than a plain save: the button
                        // shuts behind the confirmation, but the same three-second window
                        // guards the widgets, and a second visit logged by a bounced touch is
                        // invisible afterwards.
                        db.logUrination(urinationEntry(resources, filedUnder, felt))
                    } else {
                        db.saveJournalEvent(stoolEntry(resources, kind, filedUnder, felt))
                    }
                }
                notes = emptySet()
            }
        },
        flash = { QuickLogFlash(quickLog) },
    ) {
        PwnSegmentedControl(
            options = listOf(
                stringResource(R.string.stool_title) to null,
                stringResource(R.string.urination_title) to null,
            ),
            selected = if (stool) 0 else 1,
            onSelected = {
                stool = it == 0
                notes = emptySet()
            },
        )
        if (stool) {
            Column(Modifier.padding(top = 8.dp).selectableGroup()) {
                StoolKind.entries.forEach { option ->
                    PwnRow(
                        stringResource(option.titleRes),
                        Modifier.selectable(option == chosen, role = Role.RadioButton) { chosen = option },
                        sub = stringResource(option.detailRes),
                    ) { RadioButton(selected = option == chosen, onClick = null) }
                }
            }
        }
        FormHeading(stringResource(R.string.bathroom_notes_title))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BathroomNote.entries.forEach { note ->
                PwnFilterChip(
                    selected = note in notes,
                    onClick = { notes = if (note in notes) notes - note else notes + note },
                    label = stringResource(note.titleRes),
                )
            }
        }
        if (week.looseStools > 0) {
            // The words are the same either side of the line, so the colour is not left to say
            // alone that the week has crossed it: the line is set a step heavier as well.
            val noted = week.looseStools >= LOOSE_WEEK_NOTE
            Text(
                pluralStringResource(R.plurals.stool_loose_week, week.looseStools, week.looseStools),
                Modifier.padding(top = 12.dp),
                color = if (noted) PwnWarn else PwnMuted,
                fontWeight = if (noted) FontWeight.SemiBold else null,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        DataNoteLink(R.string.bathroom_disclaimer)
    }
}

private val BATHROOM_KINDS = listOf(KIND_STOOL, KIND_URINATION)
private const val TALLY_SHARE = 0.4f

/** Where the first column of a [TallyScene] starts. */
private const val TALLY_SIDE = 36f

/**
 * The Add button is one button, but its cooldown belongs to the answer it files: the three seconds
 * after a normal stool are no reason to refuse a loose one, and the urination side is not the bowel
 * side at all. Both ends of the lock — the write and the button's `enabled` — read the key here so
 * they cannot drift apart.
 */
private fun bathroomKey(kind: StoolKind?): String = kind?.name ?: "urination"

/** Loose stools in a week past which the line is worth colouring rather than just printing. */
private const val LOOSE_WEEK_NOTE = 3

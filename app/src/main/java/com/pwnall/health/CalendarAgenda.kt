package com.pwnall.health

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** One line of a day: a row, a workout session's rows ([foldedSessions]), or a visit. */
private data class AgendaItem(
    val at: Long,
    val entries: List<JournalEntry> = emptyList(),
    val visit: Appointment? = null,
) {
    val entry: JournalEntry? get() = entries.firstOrNull()
}

/**
 * A day's rows as the calendar lists them: each on its own, except a workout session's ([session]),
 * which are one workout, in the order they were done.
 */
internal fun List<JournalEntry>.foldedSessions(): List<List<JournalEntry>> =
    filter { it.session == null }.map(::listOf) +
        filter { it.session != null }.groupBy { it.session }.values.map { rows -> rows.sortedBy { it.occurredAt } }

@Composable
internal fun CalendarAgenda(
    entries: List<JournalEntry>,
    visits: List<Appointment>,
    imperial: Boolean,
    onEdit: (Long) -> Unit,
    onOpenVisit: (Long) -> Unit,
    onDeleteEntries: (List<JournalEntry>) -> Unit,
    onDeleteVisit: (Appointment) -> Unit,
) {
    val events = (
        entries.foldedSessions().map { AgendaItem(it.first().occurredAt, entries = it) } +
            visits.map { AgendaItem(it.atMs, visit = it) }
        )
        .sortedBy { it.at }
    if (events.isEmpty()) {
        Text(stringResource(R.string.calendar_empty), Modifier.padding(vertical = 8.dp), color = PwnMuted)
    }
    val zone = rememberZone()

    // Filed for a day gone by, a row stands at a midday nobody gave ([untimedAct]).
    fun clockOf(item: AgendaItem): String? = when {
        item.entry?.let { untimedAct(it, zone) } == true -> null
        else -> eventClock(item.at, item.entry?.clockZone(zone) ?: zone)
    }
    Column {
        events.forEach { item ->
            val session = item.entry?.session
            if (session != null) {
                key(session) { SessionItem(session, item.entries, clockOf(item), imperial, onEdit, onDeleteEntries) }
            } else {
                item.entry?.let { EntryRow(it, clockOf(item), imperial, onEdit, onDeleteEntries) }
                item.visit?.let { VisitRow(it, clockOf(item), onOpenVisit, onDeleteVisit) }
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: JournalEntry,
    clock: String?,
    imperial: Boolean,
    onEdit: (Long) -> Unit,
    onDeleteEntries: (List<JournalEntry>) -> Unit,
) {
    val details = if (entry.kind == KIND_EAT) {
        listOf(
            stringResource(R.string.burn_kcal, entry.calories.wholeKcal()),
            stringResource(
                R.string.entry_food_details,
                entry.proteinG.shown(),
                entry.fatG.shown(),
                entry.carbsG.shown(),
            ),
        )
    } else {
        listOf(entry.shortDetails(imperial))
    }
    PwnRow(
        entry.shownTitle(LocalResources.current),
        sub = agendaLine(listOf(clock) + details),
        icon = entry.visual().icon,
        iconName = stringResource(calendarEntryFilter(entry).title),
        onClick = { onEdit(entry.id) },
    ) { DeleteButton { onDeleteEntries(listOf(entry)) } }
}

@Composable
private fun VisitRow(
    visit: Appointment,
    clock: String?,
    onOpenVisit: (Long) -> Unit,
    onDeleteVisit: (Appointment) -> Unit,
) {
    PwnRow(
        visit.doctor.ifBlank { specialtyLabel(visit.specialty) },
        sub = agendaLine(listOf(clock, visit.place)),
        icon = CalendarFilter.VISITS.icon,
        iconName = stringResource(R.string.visit_title),
        onClick = { onOpenVisit(visit.id) },
    ) { DeleteButton { onDeleteVisit(visit) } }
}

private fun agendaLine(parts: List<String?>): String = parts.filter { !it.isNullOrBlank() }.joinToString(" · ")

/**
 * A workout session as one workout: "Freestyle #12", then how many exercises, the energy and the time
 * it took, rests between exercises included. A tap unfolds its exercises, each opening as its own row
 * does; the bin takes the whole session.
 */
@Composable
private fun SessionItem(
    session: String,
    rows: List<JournalEntry>,
    clock: String?,
    imperial: Boolean,
    onEdit: (Long) -> Unit,
    onDeleteEntries: (List<JournalEntry>) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    val done = rows.filter { it.kind == KIND_ACTIVITY }
    val details = listOf(
        clock,
        pluralStringResource(R.plurals.routines_exercises, done.size, done.size),
        stringResource(R.string.entry_energy_burned, done.sumOf { it.calories }),
        durationText(resources, (done.sumOf { it.durationMinutes ?: 0.0 } * 60).roundToInt()),
    )
    Column(Modifier.animateContentSize()) {
        PwnRow(
            session,
            Modifier.disclosureSemantics(open, disclosureState(open)) { open = it },
            sub = agendaLine(details),
            icon = rows.first().visual().icon,
            iconName = stringResource(calendarEntryFilter(rows.first()).title),
            onClick = { open = !open },
        ) {
            Icon(
                if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = PwnMuted,
            )
            DeleteButton { onDeleteEntries(rows) }
        }
        if (open) {
            rows.forEach { row ->
                PwnRow(
                    row.shownTitle(resources),
                    Modifier.padding(start = SESSION_INSET),
                    sub = row.shortDetails(imperial),
                    onClick = { onEdit(row.id) },
                )
            }
        }
    }
}

@Composable
private fun DeleteButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
        Icon(
            Icons.Outlined.DeleteOutline,
            stringResource(R.string.common_delete),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** The kinds of event the page can be narrowed to, the one in force marked. */
@Composable
internal fun CalendarFilterSheet(
    filter: CalendarFilter,
    onDismiss: () -> Unit,
    onSelect: (CalendarFilter) -> Unit,
) {
    PwnPickerSheet(stringResource(R.string.events_filter), stringResource(filter.title), onDismiss, action = null) {
        Column {
            CalendarFilter.entries.forEach { choice ->
                PwnRow(
                    stringResource(choice.title),
                    // The mark is drawn only; the choice in force is also said as selected.
                    Modifier.semantics { selected = choice == filter },
                    icon = choice.icon,
                    onClick = { onSelect(choice) },
                ) { if (choice == filter) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

/** An unfolded session's exercises stand under its words, not under its icon. */
private val SESSION_INSET = 58.dp

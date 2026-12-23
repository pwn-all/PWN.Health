package com.pwnall.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.Collator
import java.time.ZoneId

internal fun completedVisits(
    appointments: List<Appointment>,
    specialty: String?,
    doctor: String?,
    nowMs: Long,
): List<Appointment> = appointments.filter {
    it.doneAt != null && it.atMs <= nowMs &&
        (specialty == null || it.specialty == specialty) && (doctor == null || it.doctor == doctor)
}.sortedByDescending { it.atMs }

/**
 * The doctors the filter offers: those seen for [specialty], or for anything where it is null, in
 * [order] of the person's language — the code points put "Борис" before "анна" and "Ёлкин" before
 * both. The [doctor] chosen stays in the list even where the record no longer holds them, so the
 * field goes on saying what the list below is narrowed by.
 */
internal fun visitDoctors(
    visits: List<Appointment>,
    specialty: String?,
    doctor: String?,
    order: Comparator<in String>,
): List<String> = visits.filter { specialty == null || it.specialty == specialty }
    .map { it.doctor }.filter { it.isNotBlank() }.distinct().sortedWith(order)
    .plus(listOfNotNull(doctor)).distinct()

/**
 * The visits that happened, newest first, narrowed by who was seen and by what is typed.
 *
 * What it is narrowed by stands as pills over the list, each with a cross: a page opened from an
 * examination comes already narrowed to it, and the pill says so. The doctors and the kinds to
 * choose from are behind the icon in the search field.
 */
@Composable
internal fun MedicalVisitHistory(
    modifier: Modifier,
    appointments: List<Appointment>,
    specialty: String?,
    doctor: String?,
    nowMs: Long,
    zone: ZoneId,
    onSpecialty: (String?) -> Unit,
    onDoctor: (String?) -> Unit,
    onBack: () -> Unit,
    onOpen: (Appointment) -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val all = remember(appointments, nowMs) { completedVisits(appointments, null, null, nowMs) }
    val resources = LocalResources.current
    val visits = remember(all, specialty, doctor, typed, resources) {
        completedVisits(all, specialty, doctor, nowMs).filter {
            choiceMatches(
                listOf(resources.getString(specialtyTitleRes(it.specialty)), it.doctor, it.place).joinToString(" "),
                typed,
                also = it.note,
            )
        }
    }
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                stringResource(R.string.visit_history),
                onBack,
                sub = if (all.isEmpty()) null else pluralStringResource(R.plurals.backup_records, all.size, all.size),
                scene = remember(all.size) { PaperScene(all.size) },
                share = 0.38f,
            )
        },
    ) {
        if (all.isEmpty()) {
            Text(stringResource(R.string.visit_history_empty), Modifier.padding(top = 8.dp), color = PwnMuted)
            return@MedFrame
        }
        TextField(
            value = typed,
            onValueChange = { typed = it },
            placeholder = { Text(stringResource(R.string.visit_search)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = PwnMuted) },
            trailingIcon = {
                IconButton(onClick = { choosing = true }) {
                    Icon(
                        Icons.Outlined.Tune,
                        stringResource(R.string.visit_filter),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            singleLine = true,
            shape = CircleShape,
            colors = sheetFieldColors(),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        if (specialty != null || doctor != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                specialty?.let { ChosenPill(specialtyLabel(it)) { onSpecialty(null) } }
                doctor?.let { ChosenPill(it) { onDoctor(null) } }
            }
        }
        if (visits.isEmpty()) Text(stringResource(R.string.visit_none_found), color = PwnMuted)
        Column {
            visits.forEachIndexed { index, visit ->
                VisitRow(visit, zone, rule = index != visits.lastIndex, onOpen)
            }
        }
    }
    if (choosing) {
        VisitFilterSheet(all, specialty, doctor, onSpecialty, onDoctor) { choosing = false }
    }
}

/** What the list is narrowed by. The whole pill takes it away, and says so. */
@Composable
internal fun ChosenPill(label: String, onRemove: () -> Unit) {
    val remove = stringResource(R.string.med_contents_remove, label)
    PwnFilterChip(
        selected = true,
        onClick = onRemove,
        label = label,
        modifier = Modifier.semantics { onClick(label = remove, action = null) },
        trailingIcon = Icons.Outlined.Close,
    )
}

/** Every kind of doctor and every doctor on record; a second tap on the one chosen lets it go. */
@Composable
private fun VisitFilterSheet(
    visits: List<Appointment>,
    specialty: String?,
    doctor: String?,
    onSpecialty: (String?) -> Unit,
    onDoctor: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val order = remember(locale) { Collator.getInstance(locale) }
    val specialties = (visits.map { it.specialty } + listOfNotNull(specialty)).distinct()
    PwnPickerSheet(
        title = stringResource(R.string.visit_filter),
        subtitle = stringResource(R.string.visit_history),
        onDismiss = onDismiss,
        action = null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VisitFilter(
                stringResource(R.string.visit_specialty),
                specialties,
                specialties.map { specialtyLabel(it) },
                specialty,
                onSpecialty,
            )
            val doctors = visitDoctors(visits, specialty, doctor, order)
            if (doctors.isNotEmpty()) {
                VisitFilter(stringResource(R.string.visit_doctor), doctors, doctors, doctor, onDoctor)
            }
        }
    }
}

@Composable
private fun VisitFilter(
    label: String,
    options: List<String>,
    names: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    Text(
        label,
        Modifier.padding(top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            PwnFilterChip(
                selected = option == selected,
                onClick = { onSelect(option.takeIf { it != selected }) },
                label = names[index],
            )
        }
    }
}

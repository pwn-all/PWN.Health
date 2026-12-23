package com.pwnall.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The records of [codes] as the journal held them before this screen, read once, or null while the
 * read is under way — a null shows no badge rather than a wrong one. [excludeId] is the row being
 * edited, when it is one.
 */
@Composable
internal fun rememberRecordsBefore(codes: List<String>, excludeId: Long? = null): Map<String, ExerciseRecords>? {
    val context = LocalContext.current
    var records by remember(codes, excludeId) { mutableStateOf<Map<String, ExerciseRecords>?>(null) }
    LaunchedEffect(codes, excludeId) {
        records = recordsByExercise(StepsDb.get(context).dao(), codes, excludeId)
    }
    return records
}

/** A weight in kilograms as this profile reads it: "102.5 kg" or "226 lb", to the nearest [step] where one is given. */
@Composable
internal fun recordWeight(kg: Double, imperial: Boolean, step: Double? = null): String {
    val shown = if (imperial) imperialWeight(kg) else kg
    val figure = shownFigure((if (step == null) shown else (shown / step).roundToInt() * step).asTypedInput())
    return "$figure ${stringResource(if (imperial) R.string.unit_lb else R.string.unit_kg)}"
}

/** The word a set wears when it holds a record it set this session. */
@Composable
internal fun RecordBadge(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.strength_record_badge),
        modifier.background(
            PwnSun,
            CircleShape,
        ).padding(horizontal = 7.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = PwnOnSun,
    )
}

/**
 * The records a session broke, one line each: the exercise and which record on one side, the new
 * figure and the old one on the other. Nothing is drawn when nothing was broken — and nothing is ever
 * broken by an exercise's first session, which has no record to beat.
 */
@Composable
internal fun NewRecordsCard(broken: List<BrokenRecord>, imperial: Boolean, modifier: Modifier = Modifier) {
    if (broken.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        RoutineSection(stringResource(R.string.strength_new_records), trailing = broken.size.toString())
        broken.forEach { record ->
            val spec = ACTIVITY_CATALOG.firstOrNull { it.code == record.code }
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(vertical = 8.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(44.dp).background(PwnSun, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.EmojiEvents, null, Modifier.size(22.dp), tint = PwnOnSun)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        spec?.let { stringResource(it.titleRes) } ?: record.code,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        stringResource(record.kind.labelRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PwnMuted,
                    )
                }
                Text(
                    stringResource(
                        R.string.strength_record_was,
                        recordFigure(record.kind, record.value, imperial),
                        recordFigure(record.kind, record.was, imperial),
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (broken.any { it.kind == RecordKind.E1RM }) {
            Text(
                stringResource(R.string.strength_e1rm_note),
                style = MaterialTheme.typography.bodySmall,
                color = PwnMuted,
            )
        }
    }
}

/** The exercise's best under the form's "last time" ([recordLine]). Nothing before a first set. */
@Composable
internal fun ExerciseRecordLine(code: String, imperial: Boolean, excludeId: Long?) {
    val records = rememberRecordsBefore(listOf(code), excludeId)?.get(code) ?: return
    val text = recordLine(records, imperial) ?: return
    Spacer(Modifier.height(4.dp))
    Text(text, color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
}

/**
 * An exercise's best in a line: the heaviest set and the one-rep estimate it gives, or the most reps
 * for an exercise done without added weight.
 */
@Composable
internal fun recordLine(records: ExerciseRecords, imperial: Boolean): String? = records.bestE1rm?.let { best ->
    val e1rm = records.e1rmKg ?: return@let null
    stringResource(
        R.string.strength_record_line,
        "${recordWeight(best.loadKg, imperial)} × ${best.reps}",
        recordWeight(e1rm, imperial, step = 1.0),
    )
} ?: records.heaviest?.let {
    // Sets of more than a dozen reps give no estimate, and are a best all the same.
    stringResource(R.string.strength_record_line_reps, "${recordWeight(it.loadKg, imperial)} × ${it.reps}")
} ?: records.mostReps?.let {
    stringResource(
        R.string.strength_record_line_reps,
        pluralStringResource(R.plurals.count_repetitions, it.reps, it.reps),
    )
}

private val RecordKind.labelRes: Int
    get() = when (this) {
        RecordKind.E1RM -> R.string.strength_record_e1rm
        RecordKind.HEAVIEST -> R.string.strength_record_heaviest
        RecordKind.REPS -> R.string.strength_record_reps
        RecordKind.VOLUME -> R.string.strength_record_volume
    }

@Composable
private fun recordFigure(kind: RecordKind, value: Double, imperial: Boolean): String = when (kind) {
    RecordKind.REPS -> value.roundToInt().toString()

    RecordKind.VOLUME -> recordWeight(value, imperial, step = 1.0)

    // Twelve kilograms for ten and for eleven both come to 16.
    RecordKind.E1RM -> recordWeight(value, imperial, step = 0.1)

    RecordKind.HEAVIEST -> recordWeight(value, imperial)
}

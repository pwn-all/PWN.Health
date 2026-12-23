@file:Suppress("MatchingDeclarationName")

package com.pwnall.health

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

/** One workout of the journal: a session with all its exercises, or an exercise logged on its own. */
internal data class PastWorkout(
    val name: String,
    val day: LocalDate,
    val minutes: Double,
    val sets: Int,
    val liftedKg: Double,
)

/** The workouts [rows] are of, the latest first: a session's or a file's exercises are one. */
internal fun pastWorkouts(resources: Resources, rows: List<JournalEntry>): List<PastWorkout> = rows
    .filter { it.kind == KIND_ACTIVITY }
    .sortedByDescending { it.occurredAt }
    .groupBy { it.session ?: it.fileSession ?: it.id }
    .values
    .map { of ->
        val first = of.first()
        val sets = of.flatMap(::strengthSetsOf)
        PastWorkout(
            name = first.session ?: first.shownTitle(resources),
            day = LocalDate.parse(first.day),
            minutes = of.sumOf { it.durationMinutes ?: 0.0 },
            sets = sets.size,
            liftedKg = sets.sumOf { it.loadKg * it.reps },
        )
    }

/** The first days of the last [HISTORY_WEEKS] weeks, this one's the last. */
internal fun historyWeeks(today: LocalDate, locale: Locale): List<LocalDate> {
    val start = today.with(TemporalAdjusters.previousOrSame(WeekFields.of(locale).firstDayOfWeek))
    return (HISTORY_WEEKS - 1 downTo 0).map { start.minusWeeks(it.toLong()) }
}

/**
 * What has been trained: the last weeks as bars, by their minutes or by the weight lifted, the week
 * chosen in figures and workout by workout, and under it the best of every exercise.
 */
@Composable
internal fun GymHistoryPage(imperial: Boolean, sex: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var technique by rememberSaveable { mutableStateOf<String?>(null) }
    ACTIVITY_CATALOG.firstOrNull { it.code == technique }?.let { spec ->
        TechniquePage(spec, sex, onBack = { technique = null })
        return
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalLocale.current.platformLocale
    val dao = remember { StepsDb.get(context).dao() }
    val today = rememberToday()
    val weeks = remember(today, locale) { historyWeeks(today, locale) }
    val rows by remember(weeks) {
        dao.journalOfKindBetween(KIND_ACTIVITY, weeks.first().toString(), today.toString())
    }.collectHeld()
    val byWeek = remember(rows, weeks, resources) {
        val past = pastWorkouts(resources, rows.orEmpty())
            .groupBy { ChronoUnit.WEEKS.between(weeks.first(), it.day).toInt() }
        weeks.indices.map { past[it].orEmpty() }
    }
    // Not read off the weeks above: a record can be years old.
    val records by produceState<Map<String, ExerciseRecords>?>(null, rows) {
        value = recordsByExercise(dao, ACTIVITY_CATALOG.map { it.code })
    }
    var chosen by rememberSaveable { mutableIntStateOf(HISTORY_WEEKS - 1) }
    var lifted by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        HistoryHero(byWeek, weeks, chosen, lifted, onBack, { lifted = it }) { chosen = it }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .panelVerticalScroll(scroll)
                .padding(horizontal = GYM_SIDE)
                .padding(bottom = 24.dp),
        ) {
            // Nothing is said to be missing before it has been looked for.
            if (rows == null || records == null) return@Column
            val best = ACTIVITY_CATALOG.mapNotNull { spec -> records?.get(spec.code)?.let { spec to it } }
            if (byWeek.all { it.isEmpty() } && best.isEmpty()) {
                Text(stringResource(R.string.gym_history_empty), Modifier.padding(top = 8.dp), color = PwnMuted)
                return@Column
            }
            ChosenWeek(byWeek[chosen], weeks[chosen], imperial)
            if (best.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                RoutineSection(stringResource(R.string.gym_records), trailing = best.size.toString())
                best.forEach { (spec, record) ->
                    ExerciseRow(
                        spec = spec,
                        title = stringResource(spec.titleRes),
                        sub = recordLine(record, imperial).orEmpty(),
                        onTechnique = { technique = it.code },
                    )
                }
                if (best.any { it.second.e1rmKg != null }) {
                    Text(
                        stringResource(R.string.strength_e1rm_note),
                        Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = PwnMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryHero(
    byWeek: List<List<PastWorkout>>,
    weeks: List<LocalDate>,
    chosen: Int,
    lifted: Boolean,
    onBack: () -> Unit,
    onLifted: (Boolean) -> Unit,
    onChosen: (Int) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val values = remember(byWeek, lifted) {
        byWeek.map { week -> week.sumOf { if (lifted) it.liftedKg else it.minutes }.toFloat() }
    }
    val scene = remember(values, chosen) { StackScene("gym", values, chosen) }
    // A month is named at the first of its weeks here, and not where the next one's name would touch it.
    val months = remember(weeks, locale) {
        weeks.indices.filter { it > 0 && weeks[it].month != weeks[it - 1].month && it < weeks.lastIndex }
            .map { it to weeks[it].month.getDisplayName(TextStyle.SHORT_STANDALONE, locale) }
    }
    PwnTopBar(
        stringResource(R.string.gym_history),
        onBack,
        sub = stringResource(R.string.gym_history_sub),
        scene = scene,
        share = HISTORY_SHARE,
        below = {
            HeroTabs(
                listOf(stringResource(R.string.routines_total_work), stringResource(R.string.routines_total_lifted)),
                if (lifted) 1 else 0,
                { onLifted(it == 1) },
            )
        },
        over = {
            HeroBars(
                count = weeks.size,
                selected = chosen,
                labels = months,
                spoken = weekName(weeks[chosen], locale),
                onSelected = onChosen,
            )
        },
    )
}

@Composable
private fun weekName(from: LocalDate, locale: Locale): String {
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM")
    return stringResource(R.string.gym_week_from, from.format(DateTimeFormatter.ofPattern(pattern, locale)))
}

/** The chosen week: its figures, then its workouts, the latest first. */
@Composable
private fun ChosenWeek(week: List<PastWorkout>, from: LocalDate, imperial: Boolean) {
    val locale = LocalLocale.current.platformLocale
    val resources = LocalResources.current
    val date = remember(locale) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)
    }
    Spacer(Modifier.height(4.dp))
    StatRow(
        listOf(
            formatActivityClock(resources, week.sumOf { it.minutes }.roundToInt()) to
                stringResource(R.string.routines_total_work),
            week.size.toString() to stringResource(R.string.home_stat_workouts),
            recordWeight(week.sumOf { it.liftedKg }, imperial, step = 1.0) to
                stringResource(R.string.routines_total_lifted),
        ),
    )
    Spacer(Modifier.height(20.dp))
    RoutineSection(weekName(from, locale), trailing = week.size.toString().takeIf { week.isNotEmpty() })
    if (week.isEmpty()) {
        Text(stringResource(R.string.gym_week_empty), color = PwnMuted, style = MaterialTheme.typography.bodyLarge)
    }
    week.forEach { workout ->
        PwnRow(
            title = workout.name,
            sub = listOfNotNull(
                workout.day.format(date),
                formatActivityClock(resources, workout.minutes.roundToInt()).takeIf { workout.minutes >= 1 },
                workout.sets.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.gym_sets, it, it) },
            ).joinToString(" · "),
            trailing = if (workout.liftedKg <= 0) {
                null
            } else {
                {
                    Text(
                        recordWeight(workout.liftedKg, imperial, step = 1.0),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
    }
}

internal const val HISTORY_WEEKS = 12
private const val HISTORY_SHARE = 0.46f

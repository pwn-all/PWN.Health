package com.pwnall.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The way to the vitamin table from inside the meal flow, provided where the routes are.
 *
 * Ambient rather than a parameter for the reason [LocalAllergyAnswer] is: the door is on the food
 * hub, a page of the entry editor, which has no other reason to know this route exists. Null where
 * nothing provides it — a preview, a test — and then the hub draws no door, the way a screen draws
 * none for a callback it was not handed.
 */
internal val LocalOpenVitamins = compositionLocalOf<(() -> Unit)?> { null }

/** The windows the page offers, in days. Both reach [FOOD_MICROS_MIN_DAYS] counted days if logged. */
private val VITAMIN_PERIODS = listOf(30, 90)

/**
 * Vitamins and minerals against the daily figures for this person, over the last month or quarter:
 * the report's own table ([nutrientTable]), read over both halves — the meals and the doses —
 * because on the phone there is nothing to leave off.
 *
 * Every line says what it rests on, as the sheet does, and the page says nothing the sheet would
 * not. Where there is nothing to read yet it says what would fill it, rather than printing eighteen
 * rows of nothing.
 */
@Composable
internal fun VitaminsScreen(modifier: Modifier, profile: UserProfile, onBack: () -> Unit) {
    val context = LocalContext.current
    val dao = remember(context) { StepsDb.get(context).dao() }
    val today = rememberToday()
    var days by rememberSaveable { mutableIntStateOf(VITAMIN_PERIODS.first()) }
    val from = today.minusDays(days - 1L)
    // Each list rides with the first day it was read from: the collected state keeps the last
    // window's rows until the new query answers, and a quarter is not to be read off a month.
    val journal by remember(dao, from, today) {
        dao.journalBetween(from.toString(), today.toString()).map { from to it }
    }.collectAsStateWithLifecycle<Pair<LocalDate, List<JournalEntry>>?>(null)
    val medications by remember(dao) { dao.medications() }.collectAsStateWithLifecycle(emptyList())
    // Off the composition thread, as the report is built: the catalogue's figures are read in on
    // the first ask, and every meal of a quarter is matched against them.
    //
    // Emptied first, whatever changed: produceState keeps its last value across new keys, so a
    // switch to the quarter would go on showing the month's figures under the quarter's name until
    // the new table is ready.
    val body = LocalCycleBody.current
    // Coming back to the page counts it again: a dose falls due by the clock, and no row changes when it does.
    var shownAt by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        shownAt++
        onPauseOrDispose {}
    }
    val table by produceState<NutrientTable?>(null, journal, medications, profile, from, today, body, shownAt) {
        value = null
        val entries = journal?.takeIf { it.first == from }?.second ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val now = LocalTime.now()
            nutrientTable(
                entries,
                medications,
                profile,
                from,
                today,
                today,
                now.hour * 60 + now.minute,
                ZoneId.systemDefault(),
                includeFood = true,
                includeSupplements = true,
                body = body,
            )
        }
    }
    val resources = LocalResources.current
    val title = stringResource(R.string.report_part_micronutrients)
    val shown = table?.takeUnless { it.empty }
    FormPage(
        title = title,
        modifier = modifier,
        onBack = onBack,
        sub = shown?.let { foodLoggedText(it).resolve(resources) },
        // The field keeps its room while the table is being counted, so the sheet does not jump when it is.
        share = if (table?.empty == true) 0f else CELLS_SHARE,
        scene = remember(shown) {
            shown?.let { CellsScene("vitamins", CELL_COLUMNS, it.rows.map(NutrientRow::cell)) }
        },
        actions = {
            // What the table is read from, and what its figures cannot say, is worth reading once. The page
            // always reads both halves, so the caveat is the one for meals and doses together.
            HelpDot(title) {
                Text(stringResource(R.string.vitamins_intro))
                Text(stringResource(micronutrientCaveatRes(food = true, supplements = true)))
            }
        },
    ) {
        // Two short answers to one question, so the segmented control: the window in force is a
        // filled pill, not a tint, and a screen reader hears one chosen out of a pair.
        PwnSegmentedControl(
            options = VITAMIN_PERIODS.map { pluralStringResource(R.plurals.vitamins_period, it, it) to null },
            selected = VITAMIN_PERIODS.indexOf(days),
            onSelected = { days = VITAMIN_PERIODS[it] },
        )
        when {
            // Being counted: said here, where the table will stand, rather than by an empty page.
            table == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))

            shown == null -> Text(stringResource(R.string.vitamins_nothing_yet), Modifier.padding(vertical = 16.dp))

            else -> shown.rows.forEach { NutrientLine(it, shown.foodIncluded) }
        }
    }
}

/** What is known to have been taken, out of the daily figure; null where there is no figure or nothing is known. */
private fun NutrientRow.share(): Float? =
    reference?.let { (floorPerDay / it.amount).toFloat() }?.takeIf { it > 0f }

/** A nutrient on the field: larger with the share of its day it reached, yellow once it reached all of it. */
private fun NutrientRow.cell(): DotCell {
    val share = share() ?: return DotCell(0.2f, 0.35f)
    return if (share >= 1f) DotCell(CELL_WHOLE, 1f, DotTone.SUN) else DotCell(0.3f + (CELL_WHOLE - 0.3f) * share, 0.75f)
}

private const val CELL_COLUMNS = 6
private const val CELL_WHOLE = 0.8f
private const val CELLS_SHARE = 0.4f

/**
 * One nutrient: its name and what may be said about it, the daily figure and the upper levels, and
 * the food and the doses each with the days behind them — the sheet's three lines, in the same words.
 */
@Composable
private fun NutrientLine(row: NutrientRow, foodIncluded: Boolean) {
    val resources = LocalResources.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(row.nutrient.titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        // Drawn only: the lines under it say the same in figures.
        row.share()?.let { PwnMeter(it, Modifier.padding(vertical = 4.dp)) }
        row.statusText()?.let {
            Text(it.resolve(resources), color = PwnAccentInk, fontWeight = FontWeight.Medium)
        }
        Text(row.figuresText().resolve(resources), color = PwnMuted, style = MaterialTheme.typography.bodySmall)
        if (foodIncluded) {
            NutrientSource(
                stringResource(R.string.nutrient_from_food),
                row.foodText().resolve(resources),
                row.foodNote()?.resolve(resources),
            )
        }
        row.supplements?.let { window ->
            NutrientSource(
                stringResource(R.string.nutrient_from_supplements),
                window.markedText(row.nutrient, above = row.levelMarkedPast).resolve(resources),
                window.markedNote().resolve(resources),
            )
        }
    }
    HorizontalDivider(color = PwnBorder)
}

/** Where some of it came from, the figure on the right, and the counts it stands on under both. */
@Composable
private fun NutrientSource(label: String, value: String, note: String?) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
    }
    note?.let { Text(it, color = PwnMuted, style = MaterialTheme.typography.bodySmall) }
}

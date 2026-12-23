package com.pwnall.health

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.SmokingRooms
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Alcohol: a glass as full as the week is against the reporting line, and the pour it actually was —
 * its drink, its size and its strength, since not every beer is half a litre at 5% and a glass of
 * wine is whatever was poured.
 *
 * Tobacco has a screen of its own ([SmokingScreen]): the two answer the same question for a blood
 * panel, but they are not the same habit. Why any of this is asked and where it is kept are behind
 * the question mark at the top, one rule apart.
 *
 * Nothing here goes to Health Connect: it has no record type for alcohol.
 */
@Composable
fun AlcoholScreen(modifier: Modifier, onBack: () -> Unit, day: String? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val scope = rememberCoroutineScope()
    val filed = day.toLocalDateOrNull() ?: rememberToday()
    val journal by remember(filed) {
        db.dao().journalOfKindBetween(
            KIND_ALCOHOL,
            filed.minusDays(HABIT_WINDOW_DAYS - 1L).toString(),
            filed.toString(),
        )
    }.collectAsStateWithLifecycle(emptyList())
    val week = remember(journal, filed) { habitWeek(journal, filed) }
    val quickLog = rememberQuickLog()
    var drink by rememberSaveable { mutableStateOf(AlcoholDrink.BEER) }
    var typed by rememberSaveable(drink) { mutableStateOf(drink.ml.toString()) }
    var abvTenths by rememberSaveable(drink) { mutableIntStateOf(drink.abvTenths) }
    var history by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.alcohol_title)
    if (history) {
        RecordsPage(title, listOf(KIND_ALCOHOL), { history = false })
        return
    }
    val ml = typed.toIntOrNull()?.takeIf { it in 1..MAX_POUR_ML }
    val fill = (week.ethanolG / ALCOHOL_WEEKLY_G).toFloat()

    FormPage(
        title = title,
        modifier = modifier,
        onBack = onBack,
        sub = listOfNotNull(
            stringResource(
                R.string.alcohol_today,
                "${habitDay(journal, filed).ethanolG.roundToInt()} ${stringResource(R.string.unit_grams)}",
            ).sentence().takeIf { day == null },
            otherDayText(day),
        ).joinToString(" · "),
        scene = remember(fill) { VesselScene(Vessel.GLASS, fill) },
        share = GLASS_SHARE,
        actions = {
            HelpDot(title) {
                Text(stringResource(R.string.habits_subtitle))
                HorizontalDivider(color = PwnBorder)
                Text(stringResource(R.string.habits_disclaimer))
            }
            HistoryButton { history = true }
        },
        foot = {
            val added = quickLogAdded(stringResource(drink.titleRes))
            // An empty box or a slip past a bottle and a half files nothing, and says so by greying.
            FormButton(stringResource(R.string.common_add), enabled = ml != null && !quickLog.locked(drink.name)) {
                quickLog.log(scope, drink.name, added) {
                    // Today is read at the tap, not at composition: a screen left open across
                    // midnight would file this drink under yesterday. The guarded write rather
                    // than a bare save: a tap that arrives twice answers false and the tick
                    // comes straight back down, instead of claiming a drink nobody had.
                    db.logAlcohol(alcoholEntry(resources, drink, day.orToday(), ml ?: drink.ml, abvTenths))
                }
            }
        },
        flash = { QuickLogFlash(quickLog) },
    ) {
        PwnSegmentedControl(
            options = AlcoholDrink.entries.map { stringResource(it.titleRes) to null },
            selected = drink.ordinal,
            onSelected = { drink = AlcoholDrink.entries[it] },
        )
        Spacer(Modifier.height(8.dp))
        // The arrows step a beer through its three bottles and everything else by 25 ml; a size typed
        // steps from there to its neighbour. The word under it says what such a pour is called.
        val from = ml ?: drink.ml
        StepRow(
            title = stringResource(R.string.workout_volume),
            figure = typed,
            unit = stringResource(R.string.unit_ml),
            sub = stringResource(drink.sizeOf(from).titleRes),
            onLess = drink.stepMl(from, up = false)?.let { stop -> { typed = stop.toString() } },
            onMore = drink.stepMl(from, up = true)?.let { stop -> { typed = stop.toString() } },
            onTyped = { typed = it.digitsOnly() },
        )
        val strength = stringResource(R.string.alcohol_strength)
        FormHeading(strength)
        FigurePicker(
            name = strength,
            unit = "",
            values = remember(drink) { drink.abvRangeTenths.step(ABV_STEP_TENTHS).toList() },
            value = abvTenths,
            text = {
                resources.getString(
                    R.string.alcohol_abv_value,
                    (it / 10.0).pretty(resources.configuration.locales[0]),
                )
            },
            onValue = { abvTenths = it },
        )
        ml?.let {
            val grams = drink.pouredG(it, abvTenths)
            Text(
                stringResource(
                    R.string.alcohol_entry_value,
                    "${grams.roundToInt()} ${stringResource(R.string.unit_grams)}",
                    (grams / STANDARD_DRINK_G).shown(),
                ),
                Modifier.fillMaxWidth().padding(top = 8.dp),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
        // Read off the catalogue's own words for it: beer is barley, wine carries sulphites.
        Spacer(Modifier.height(8.dp))
        FoodAllergenLine(remember(drink) { FoodAllergens.named(drink.name) })
        WeekBars(filed, { habitDay(journal, it).standardDrinks }) { it.shown() }
        AlcoholWeek(week)
    }
}

private const val GLASS_SHARE = 0.42f

/** The week against the reporting line, and on how many days; set heavier and in the warning colour past it. */
@Composable
private fun AlcoholWeek(week: HabitWeek) {
    val overWeek = week.ethanolG >= ALCOHOL_WEEKLY_G
    Spacer(Modifier.height(12.dp))
    Text(
        pluralStringResource(
            R.plurals.alcohol_week,
            week.shownStandardDrinks,
            week.shownStandardDrinks,
            (ALCOHOL_WEEKLY_G / STANDARD_DRINK_G).roundToInt(),
        ),
        color = if (overWeek) PwnWarn else MaterialTheme.colorScheme.onSurface,
        fontWeight = if (overWeek) FontWeight.SemiBold else FontWeight.Normal,
        style = MaterialTheme.typography.bodyMedium,
    )
    if (week.drinkingDays > 0) {
        Text(
            pluralStringResource(R.plurals.habit_days, week.drinkingDays, week.drinkingDays),
            style = MaterialTheme.typography.bodyMedium,
            color = PwnMuted,
        )
    }
}

/** Half a percent: finer than any label prints a strength, and a beer still lands on its 4.5 or 5.5. */
private const val ABV_STEP_TENTHS = 5

/**
 * Tobacco: one tap per cigarette or heated stick, and for the two things that are sold in sizes and
 * strengths, one tap to open the choice and one to file what it settled on.
 *
 * The sibling of [AlcoholScreen]. Three hookah bowls and three snus tins as six more tiles would be a
 * grid of eight near-identical ones told apart by the last word of a label; each is one tile instead,
 * and the choice behind it — with the sentence that explains the choice — opens under the grid.
 */
@Composable
fun SmokingScreen(modifier: Modifier, onBack: () -> Unit, day: String? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val scope = rememberCoroutineScope()
    val filed = day.toLocalDateOrNull() ?: rememberToday()
    val journal by remember(filed) {
        db.dao().journalOfKindBetween(
            KIND_SMOKING,
            filed.minusDays(HABIT_WINDOW_DAYS - 1L).toString(),
            filed.toString(),
        )
    }.collectAsStateWithLifecycle(emptyList())
    val week = remember(journal, filed) { habitWeek(journal, filed) }
    val quickLog = rememberQuickLog()
    var chooser by rememberSaveable { mutableStateOf<TobaccoGroup?>(null) }
    var history by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.smoking_title)
    if (history) {
        RecordsPage(title, listOf(KIND_SMOKING), { history = false })
        return
    }
    // Guarded by portion, as a drink is: the same product twice inside the window is the tap that
    // bounced, and the stick beside the cigarette is another entry — its tile was never shut, so its
    // tap has to land.
    val smoke: (TobaccoProduct, String) -> Unit = { product, added ->
        quickLog.log(scope, product.name, added) { db.logSmoking(smokingEntry(resources, product, day.orToday())) }
    }
    val times = journal.count { it.day == filed.toString() }

    FormPage(
        title = title,
        modifier = modifier,
        onBack = onBack,
        sub = listOfNotNull(
            stringResource(R.string.smoking_today, habitDay(journal, filed).tobaccoG.shown()).sentence().takeIf {
                day ==
                    null
            },
            otherDayText(day),
        ).joinToString(" · "),
        scene = remember(times) { CigaretteScene(times, CIGARETTES_IN_A_PACK) },
        actions = {
            HelpDot(title) { Text(stringResource(R.string.habits_subtitle)) }
            HistoryButton { history = true }
        },
        flash = { QuickLogFlash(quickLog) },
    ) {
        // The two that are one tap, and after them the two that are a tap and a question.
        val groups = TobaccoGroup.entries
        TileGrid(SINGLE_TOBACCO.size + groups.size, columns = 2) { index ->
            val product = SINGLE_TOBACCO.getOrNull(index)
            if (product != null) {
                val label = stringResource(product.titleRes)
                val added = quickLogAdded(label)
                PwnTile(
                    art = null,
                    title = label,
                    detail = stringResource(product.detailRes),
                    icon = Icons.Outlined.SmokingRooms,
                    enabled = !quickLog.locked(product.name),
                ) { smoke(product, added) }
            } else {
                // A group tile files nothing by itself: it opens the choice below the grid, and a second
                // tap closes it again. So it says expanded or collapsed and holds no cooldown of its own;
                // the Add under the choice carries the lock for whichever of the three it is on.
                val group = groups[index - SINGLE_TOBACCO.size]
                PwnTile(
                    art = null,
                    title = stringResource(group.titleRes),
                    detail = stringResource(group.detailRes),
                    icon = if (group == TobaccoGroup.HOOKAH) Icons.Outlined.Air else Icons.Outlined.Eco,
                    expanded = chooser == group,
                ) { chooser = if (chooser == group) null else group }
            }
        }
        chooser?.let { group ->
            TobaccoChooser(group, quickLog) { product, added ->
                smoke(product, added)
                chooser = null
            }
        }
        WeekBars(filed, {
            habitDay(journal, it).tobaccoG
        }) { "${it.shown()} ${resources.getString(R.string.unit_grams)}" }
        Text(
            pluralStringResource(
                R.plurals.smoking_week,
                week.cigaretteEquivalents.roundToInt(),
                // To the tenth, as the day's line above prints it: one heated stick's 0.3 g
                // rounded to a whole gram would read as a week of none.
                week.tobaccoG.shown(),
                week.cigaretteEquivalents.roundToInt(),
            ),
            Modifier.padding(top = 12.dp),
            color = PwnMuted,
            style = MaterialTheme.typography.bodyMedium,
        )
        DataNoteLink(R.string.habits_disclaimer)
    }
}

/** How far one cigarette burns down over a day on the field: the whole of it is a pack. */
private const val CIGARETTES_IN_A_PACK = 20

/**
 * The one thing a group tile opens: which of the three it was, and an Add that files it.
 *
 * [onAdd] is handed both the product and the words to flash over it, because the name of that
 * product is a string only this has resolved.
 */
@Composable
private fun TobaccoChooser(
    group: TobaccoGroup,
    quickLog: QuickLogState,
    onAdd: (TobaccoProduct, String) -> Unit,
) {
    // The middle one to start: the ordinary bowl and the ordinary tin. Keyed to the group so that
    // opening the other tile does not inherit this choice.
    var index by rememberSaveable(group) { mutableIntStateOf(group.members.size / 2) }
    val member = group.members[index]
    val added = quickLogAdded(stringResource(member.titleRes))
    // How this kind of tobacco is counted, beside the question rather than under the figure.
    HelpTitle(stringResource(R.string.smoking_pick), Modifier.padding(top = 20.dp, bottom = 6.dp)) {
        Text(stringResource(group.hintRes))
    }
    Column(Modifier.selectableGroup()) {
        group.members.forEachIndexed { at, product ->
            PwnRow(
                stringResource(product.titleRes),
                Modifier.selectable(at == index, role = Role.RadioButton) { index = at },
                sub = stringResource(product.detailRes),
            ) { RadioButton(selected = at == index, onClick = null) }
        }
    }
    Spacer(Modifier.height(12.dp))
    FormButton(
        stringResource(R.string.common_add),
        // The same key the parent logs this member under, so the button that filed a large
        // bowl is the one that waits, and the other two are still within reach.
        enabled = !quickLog.locked(member.name),
    ) { onAdd(member, added) }
}

/** The day a tap files under: the one the calendar was opened on, or today as it is at the tap. */
internal fun String?.orToday(): LocalDate = toLocalDateOrNull() ?: LocalDate.now()

/** Which day a tap goes under, said only where it is not today. */
@Composable
internal fun OtherDayNote(day: String?) {
    otherDayText(day)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PwnMuted) }
}

/** The words of [OtherDayNote], for a page that says them under its title; null today. */
@Composable
internal fun otherDayText(day: String?): String? {
    val date = day.toLocalDateOrNull()?.takeIf { it != rememberToday() } ?: return null
    return stringResource(R.string.symptom_chat_for_day, painDayText("dMMMM", LocalLocale.current.platformLocale, date))
}

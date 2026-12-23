package com.pwnall.health

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.EmojiFoodBeverage
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalDrink
import androidx.compose.material.icons.outlined.WaterDrop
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

/**
 * Water: a drop as full as the day is against its target, and a glass that pours into it. The page
 * stays where it is after a tap, since what the tap did is seen on the field.
 */
@Composable
internal fun WaterPage(profile: UserProfile, day: String?, onBack: () -> Unit) {
    val resources = LocalResources.current
    val db = StepsDb.get(LocalContext.current)
    val scope = rememberCoroutineScope()
    val filed = day.toLocalDateOrNull() ?: rememberToday()
    val week by remember(filed) {
        db.dao().journalOfKindBetween(KIND_WATER, filed.minusDays(HABIT_WINDOW_DAYS - 1L).toString(), filed.toString())
    }.collectAsStateWithLifecycle(emptyList())
    fun drunkOn(day: LocalDate) = week.filter { it.day == day.toString() }.sumOf { it.servingG }
    val quickLog = rememberQuickLog()
    var own by rememberSaveable { mutableIntStateOf(OWN_POUR_ML) }
    var history by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.water_title)
    if (history) {
        RecordsPage(title, listOf(KIND_WATER), { history = false }, profile.imperial)
        return
    }
    val target = waterTargetMl(profile.weightKg)
    val share = (drunkOn(filed) / target).toFloat()

    @Composable
    fun pour(millilitres: Int): () -> Unit {
        val added = quickLogAdded(formatVolume(resources, millilitres, profile.imperial))
        return {
            quickLog.log(scope, millilitres.toString(), added) {
                // The day is read at the tap: a page left open across midnight files under the new one.
                db.logWater(waterEntry(resources, millilitres, day.orToday().toString()))
            }
        }
    }
    FormPage(
        title = title,
        onBack = onBack,
        sub = listOfNotNull(
            waterOfTargetText(resources, drunkOn(filed).toInt(), target, profile.imperial),
            otherDayText(day),
        ).joinToString(" · "),
        scene = remember(share) { VesselScene(Vessel.DROP, share) },
        share = DROP_SHARE,
        actions = { HistoryButton { history = true } },
        flash = { QuickLogFlash(quickLog) },
    ) {
        TileGrid(WATER_PORTIONS_ML.size, columns = 2) { index ->
            val portion = WATER_PORTIONS_ML[index]
            PwnTile(
                art = null,
                title = formatVolume(resources, portion, profile.imperial),
                detail = null,
                icon = if (portion < GLASS_ML) Icons.Outlined.WaterDrop else Icons.Outlined.LocalDrink,
                enabled = !quickLog.locked(portion.toString()),
                onClick = pour(portion),
            )
        }
        Spacer(Modifier.height(8.dp))
        StepRow(
            title = stringResource(R.string.drink_own_amount),
            figure = formatVolume(resources, own, profile.imperial),
            onLess = { own -= POUR_STEP_ML }.takeIf { own > POUR_STEP_ML },
            onMore = { own += POUR_STEP_ML }.takeIf { own < MAX_MILLILITRES },
        )
        Spacer(Modifier.height(8.dp))
        FormButton(
            stringResource(R.string.common_add),
            enabled = !quickLog.locked(own.toString()),
            tonal = true,
            onClick = pour(own),
        )
        WeekBars(filed, ::drunkOn) { formatVolume(resources, it.toInt(), profile.imperial) }
    }
}

private const val DROP_SHARE = 0.5f
private const val OWN_POUR_ML = 200
private const val POUR_STEP_ML = 50

/** From here up a pour is a glass and not a sip. */
private const val GLASS_ML = 300

/**
 * Coffee, tea and the rest: a cup as full as the day is against the daily figure for caffeine. The
 * size is chosen once, above the drinks, and every tile says what a cup of that size holds; anything
 * with a printed label goes in by its milligrams.
 */
@Composable
internal fun CaffeinePage(profile: UserProfile, day: String?, onBack: () -> Unit) {
    val resources = LocalResources.current
    val db = StepsDb.get(LocalContext.current)
    val scope = rememberCoroutineScope()
    val filed = day.toLocalDateOrNull() ?: rememberToday()
    // Meals with them: a cup with milk is filed as food that carries caffeine.
    val week by remember(filed) {
        db.dao().journalBetween(filed.minusDays(HABIT_WINDOW_DAYS - 1L).toString(), filed.toString())
    }.collectAsStateWithLifecycle(emptyList())
    fun takenOn(day: LocalDate) = dayCaffeineMg(week.filter { it.day == day.toString() })
    val quickLog = rememberQuickLog()
    var size by rememberSaveable { mutableIntStateOf(CUP_SIZE_DEFAULT_INDEX) }
    var own by rememberSaveable { mutableStateOf(OWN_CAFFEINE_MG.toString()) }
    var history by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.caffeine_title)
    if (history) {
        RecordsPage(title, listOf(KIND_CAFFEINE, KIND_EAT), { history = false }, profile.imperial) {
            dayCaffeineMg(listOf(it)) > 0
        }
        return
    }
    // Of the day the drink is filed under, not of today: a cup added to the week before is that week's.
    val most = caffeineDailyMg(
        ageOn(filed.toString(), profile.birthDate),
        profile.weightKg,
        forTwo = LocalCycleBody.current.nourishesTwoOn(filed),
    )
    val taken = takenOn(filed)
    val share = (taken / most).toFloat()
    val millilitres = CUP_SIZES[size].second
    FormPage(
        title = title,
        onBack = onBack,
        sub = listOfNotNull(stringResource(R.string.caffeine_value, taken.toInt(), most), otherDayText(day))
            .joinToString(" · "),
        scene = remember(share) { VesselScene(Vessel.CUP, share) },
        share = CUP_SHARE,
        actions = {
            HelpDot(stringResource(R.string.caffeine_energy_help_title)) {
                Text(stringResource(R.string.caffeine_energy_help_body))
            }
            HistoryButton { history = true }
        },
        flash = { QuickLogFlash(quickLog) },
    ) {
        PwnSegmentedControl(
            options = CUP_SIZES.map { (name, cup) ->
                "$name, ${formatVolume(resources, cup, profile.imperial)}" to null
            },
            selected = size,
            onSelected = { size = it },
        )
        Spacer(Modifier.height(12.dp))
        val drinks = CaffeineDrink.entries
        PwnTileGrid(drinks.size) { index ->
            val drink = drinks[index]
            val name = stringResource(drink.titleRes)
            val added = quickLogAdded(name)
            PwnTile(
                art = null,
                title = name,
                detail = stringResource(
                    R.string.caffeine_drink_tile,
                    caffeineForCup(drink, millilitres),
                    kcalForCup(drink, millilitres).toLong().formatted(),
                ),
                icon = when (drink) {
                    CaffeineDrink.TEA -> Icons.Outlined.EmojiFoodBeverage
                    CaffeineDrink.MATCHA -> Icons.Outlined.Eco
                    CaffeineDrink.ESPRESSO, CaffeineDrink.COFFEE -> Icons.Outlined.Coffee
                    CaffeineDrink.CAPPUCCINO -> Icons.Outlined.LocalCafe
                },
                enabled = !quickLog.locked(drink.name),
            ) {
                quickLog.log(scope, drink.name, added) {
                    db.logCaffeine(caffeineEntry(resources, drink, millilitres, day.orToday().toString()))
                }
            }
        }
        // One of the five is made with milk, and only somebody who reacts to it needs telling here.
        if (Allergen.MILK in LocalAllergyAnswer.current.allergens()) FoodAllergenLine(setOf(Allergen.MILK))
        Spacer(Modifier.height(8.dp))
        val milligrams = own.toIntOrNull() ?: 0
        StepRow(
            title = stringResource(R.string.drink_own_amount),
            figure = own,
            unit = stringResource(R.string.unit_milligrams),
            onLess = { own = (milligrams - CAFFEINE_STEP_MG).toString() }.takeIf { milligrams > CAFFEINE_STEP_MG },
            onMore = { own = (milligrams + CAFFEINE_STEP_MG).toString() },
            onTyped = { own = it.digitsOnly() },
        )
        Spacer(Modifier.height(8.dp))
        val added = quickLogAdded(stringResource(R.string.caffeine_entry_value, milligrams))
        FormButton(
            stringResource(R.string.common_add),
            enabled = milligrams > 0 && !quickLog.locked(OWN_CAFFEINE),
            tonal = true,
        ) {
            quickLog.log(scope, OWN_CAFFEINE, added) {
                db.logCaffeine(caffeineEntry(resources, milligrams, day.orToday().toString()))
            }
        }
        WeekBars(filed, ::takenOn) { resources.getString(R.string.caffeine_entry_value, it.toInt()) }
    }
}

private const val CUP_SHARE = 0.46f
private const val OWN_CAFFEINE_MG = 50
private const val CAFFEINE_STEP_MG = 10
private const val OWN_CAFFEINE = "own"

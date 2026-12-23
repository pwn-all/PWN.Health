package com.pwnall.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What a portion's energy comes from, as a round thing cut into its parts: protein, fat and
 * carbohydrate in the colours the day's own ring has them in. The figure stands in its hole.
 */
@Composable
internal fun rememberMealScene(state: FoodState): DotScene =
    remember(state.portionProtein, state.portionFat, state.portionCarbs) {
        SectorScene("meal", macroTones(state.portionProtein, state.portionFat, state.portionCarbs))
    }

/** The energy of each of the three, and the colour it has wherever a meal or a day is drawn. */
internal fun macroTones(proteinG: Double, fatG: Double, carbsG: Double): List<Pair<Float, DotTone>> = listOf(
    macroCalories(proteinG, 0.0, 0.0).toFloat() to DotTone.SKY,
    macroCalories(0.0, fatG, 0.0).toFloat() to DotTone.SUN,
    macroCalories(0.0, 0.0, carbsG).toFloat() to DotTone.WHITE,
)

/** A meal's fields: its name, its portion, and what is in it. */
@Composable
internal fun FoodFields(
    state: FoodState,
    catalogId: String?,
    preserveServing: Boolean = false,
    onState: (FoodState) -> Unit,
    /** The row, portion and fat content just picked — or null once the name no longer is that row's. */
    onCatalogPick: (DishItem?) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val selectedFood = remember(catalogId) {
        catalogId?.let(TOP_FOODS_BY_ID::get)
    }
    val pickFood: (TopFood) -> Unit = { food ->
        onCatalogPick(DishItem(food, food.defaultPortion.grams))
        onState(state.withCatalogFood(food, food.defaultPortion, locale))
    }
    val pickAtServing: (TopFood, Double?) -> Unit = { food, fat ->
        onCatalogPick(DishItem(food, state.servingG, fat))
        onState(state.withJournalCatalogFood(food, locale, fat))
    }
    var pickingJournalFood by rememberSaveable { mutableStateOf(false) }
    if (preserveServing) {
        TextButton(onClick = { pickingJournalFood = true }) { Text(stringResource(R.string.food_catalog_title)) }
        if (pickingJournalFood) {
            CatalogPicker(
                state.title,
                onPick = { picked ->
                    pickAtServing(picked, null)
                    pickingJournalFood = false
                },
                onDismiss = { pickingJournalFood = false },
            )
        }
    }

    MealHeader(
        title = state.title,
        subtitle = state.subtitle,
        // A name is not a nutrition figure: only the macro rows contradict a printed energy, and
        // the label reader leaves the name for the person to type after applying one.
        onTitle = {
            onCatalogPick(null)
            onState(state.copy(title = it.take(FOOD_NAME_MAX)))
        },
        onSubtitle = {
            onCatalogPick(null)
            onState(state.copy(subtitle = it.take(FOOD_SUBTITLE_MAX)))
        },
    )
    if (selectedFood == null && state.title.trim().length >= CATALOG_INLINE_QUERY_MIN) {
        val suggestions = rememberFoodSearch(state.title, limit = 3)
        if (suggestions.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            CatalogInlineSuggestions(suggestions) { food ->
                if (preserveServing) {
                    pickAtServing(food, null)
                } else {
                    pickFood(food)
                }
            }
        }
    }
    selectedFood?.let { food ->
        CatalogPortions(
            food = food,
            selectedGrams = state.servingG,
            selectedFat = state.per100Of(state.fat).takeIf { food.fatSteps.isNotEmpty() },
            // Each rail keeps the other's answer: the fat content the weight already on the form, and
            // the portion the figures already on it, whichever fat content or correction they carry.
            onFat = { fat -> pickAtServing(food, fat) },
        ) { picked -> onState(state.atServing(picked.grams)) }
    }
    // What "+" means when the field is still empty. The catalogue's own serving where the food is
    // known, and otherwise the hundred grams every per-100 figure is quoted against.
    PortionWeight(
        serving = state.serving,
        start = selectedFood?.defaultPortion?.grams ?: PORTION_START_G,
    ) { onState(state.copy(serving = it.decimalInput())) }
    Spacer(Modifier.height(14.dp))
    MealBasisSelector(state.basis, state.servingG) { onState(state.withBasis(it)) }
    MealNutrition(state, onState)
    ExtraNutrients(state, onState)
}

/**
 * Name and qualifier, both editable in place rather than in labelled boxes: they stand as the
 * heading of the thing being logged, and a name that reads as a heading until you touch it is what
 * a "what am I eating" field should look like.
 */
@Composable
private fun MealHeader(
    title: String,
    subtitle: String,
    onTitle: (String) -> Unit,
    onSubtitle: (String) -> Unit,
) {
    HeadingField(
        value = title,
        onValue = onTitle,
        name = stringResource(R.string.editor_food_name),
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        ink = MaterialTheme.colorScheme.onSurface,
        within = Alignment.BottomStart,
    )
    HeadingField(
        value = subtitle,
        onValue = onSubtitle,
        name = stringResource(R.string.editor_food_subtitle),
        style = MaterialTheme.typography.bodyLarge,
        ink = PwnMuted,
        within = Alignment.TopStart,
    )
}

/**
 * One line of [MealHeader], named for what it holds so that a filled one is more than its text to a
 * screen reader. The 48 dp a raw field does not carry go in the decoration box, inside the node that
 * owns the tap; the name sits against the bottom of its box and the detail against the top of its
 * own, so the two lines still read as one heading.
 */
@Composable
private fun HeadingField(
    value: String,
    onValue: (String) -> Unit,
    name: String,
    style: TextStyle,
    ink: Color,
    within: Alignment,
) {
    val text = rememberSyncedText(value, onValue)
    BasicTextField(
        state = text.state,
        inputTransformation = text.handOff,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style.copy(color = ink),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = name },
        decorator = TextFieldDecorator { field ->
            Box(Modifier.heightIn(min = PwnDimensions.minimumTarget), contentAlignment = within) {
                // The field already says this name; the placeholder only shows it.
                if (value.isEmpty()) Text(name, Modifier.clearAndSetSemantics {}, style = style, color = PwnMuted)
                field()
            }
        },
    )
}

/**
 * The weight of the portion: the figure between its steps for an exact one, and the slider for the
 * coarse gesture, which only ever moves in whole grams. A portion heavier than the track still
 * shows — its knob just stands at the far end rather than the weight being quietly rounded down.
 */
@Composable
private fun PortionWeight(serving: String, start: Double, onServing: (String) -> Unit) {
    // Both words are read twice: once as the heading a sighted person sees, once as the name and
    // the unit the slider below has to say for itself.
    val weightLabel = stringResource(R.string.editor_portion_weight)
    val gramsWord = stringResource(R.string.editor_unit_grams_long)
    val locale = LocalLocale.current.platformLocale
    val grams = serving.number()
    FormHeading(weightLabel) { Text(gramsWord, color = PwnMuted) }
    PortionStepper(serving, start, weightLabel, onServing)
    PwnSlider(
        state = rememberSyncedSliderState(
            grams.coerceIn(0.0, PORTION_SLIDER_MAX).toFloat(),
            0f..PORTION_SLIDER_MAX.toFloat(),
        ),
        onValueChange = { onServing(it.toDouble().roundToInt().toString()) },
        // A slider's own fallback is a bare percentage, "32 percent" for a 320 g portion, so both
        // the word portion and the word gram are said here.
        modifier = Modifier.semantics {
            contentDescription = weightLabel
            // Spoken in the language around it: "12,5 грамма", where the default reads a point.
            stateDescription = "${grams.asWeightText(locale)} $gramsWord"
        },
    )
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics {},
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (end in doubleArrayOf(0.0, PORTION_SLIDER_MAX)) {
            Text(end.asWeightText(locale), style = MaterialTheme.typography.labelMedium, color = PwnMuted)
        }
    }
}

/**
 * The weight's − / field / +: the food form's own, and a meal card's in the chat. [label] names
 * the field to a screen reader, which hears no heading from inside it; [start] is where + starts an
 * empty field. A weight is nudged far more often than it is retyped, but some are read off a scale,
 * and typing 137 beats tapping to it.
 */
@Composable
internal fun PortionStepper(serving: String, start: Double, label: String, onServing: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StepButton(Icons.Outlined.Remove, stringResource(R.string.editor_portion_less)) {
            onServing(serving.stepped(PORTION_STEP_G, -1))
        }
        val servingText = rememberSyncedText(serving, onServing)
        BasicTextField(
            state = servingText.state,
            inputTransformation = servingText.handOff,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            outputTransformation = rememberDecimalSeparator(),
            textStyle = MaterialTheme.typography.displaySmall.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            decorator = TextFieldDecorator { field ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = PwnDimensions.minimumTarget),
                    contentAlignment = Alignment.Center,
                ) {
                    if (serving.isEmpty()) {
                        Text(
                            stringResource(R.string.editor_portion_hint),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PwnMuted,
                        )
                    }
                    field()
                }
            },
        )
        // From empty, one step lands on a portion rather than on ten grams: for a meal repeated out of
        // Recent, whose energy is already filled in and whose weight the row never carried, ten grams
        // would turn the per-100 g column into the whole meal times ten.
        StepButton(Icons.Outlined.Add, stringResource(R.string.editor_portion_more)) {
            onServing(if (serving.isEmpty()) start.asWeightText() else serving.stepped(PORTION_STEP_G, 1))
        }
    }
}

/** Nudged by a rough mouthful rather than a gram: the field is there for anything exact. */
private const val PORTION_STEP_G = 10.0

/** Where a weight starts when nothing else suggests one: the unit the other basis is quoted in. */
private const val PORTION_START_G = 100.0
private const val PORTION_SLIDER_MAX = 1_000.0

/**
 * Which of the two columns of a nutrition table is typed, as one switch: a choice with two answers,
 * the explanation of whichever is lit written once underneath.
 */
@Composable
private fun MealBasisSelector(basis: MealBasis, servingG: Double, onBasis: (MealBasis) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    PwnSegmentedControl(
        options = listOf(
            stringResource(R.string.editor_basis_per_100) to null,
            stringResource(R.string.editor_basis_portion) to null,
        ),
        selected = if (basis.per100) 0 else 1,
        onSelected = { onBasis(if (it == 0) MealBasis.PER_100G else MealBasis.PER_PORTION) },
    )
    Text(
        if (basis.per100) {
            stringResource(R.string.editor_basis_per_100_body)
        } else if (servingG > 0.0) {
            stringResource(R.string.editor_basis_portion_body, servingG.asWeightText(locale))
        } else {
            stringResource(R.string.editor_basis_portion_body_empty)
        },
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = PwnMuted,
    )
}

@Composable
private fun MealNutrition(state: FoodState, onState: (FoodState) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    FormHeading(stringResource(R.string.editor_macros)) {
        Text(
            if (state.servingG > 0.0) {
                stringResource(R.string.editor_calculated_for, state.servingG.asWeightText(locale))
            } else {
                stringResource(R.string.editor_calculated_for_empty)
            },
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
        )
    }
    MacroRow(R.string.editor_protein, state, state.protein, state.portionProtein) {
        onState(state.copy(protein = it.decimalInput(), reportedEnergy = ""))
    }
    MacroRow(R.string.editor_fat, state, state.fat, state.portionFat) {
        onState(state.copy(fat = it.decimalInput(), reportedEnergy = ""))
    }
    MacroRow(R.string.editor_carbs, state, state.carbs, state.portionCarbs) {
        onState(state.copy(carbs = it.decimalInput(), reportedEnergy = ""))
    }
    // Energy is never typed here: it is the source's own figure when a catalogue row, a label
    // or a repeated meal supplied one, and the Atwater 4/9/4 estimate otherwise, so this row
    // is read-only in both bases. Its bar would always be full as a share of the macros, so it
    // tracks the day's budget instead.
    EnergyRow(state)
}

/**
 * One nutrient: the figure of the basis in force typed at the end of its line, its share of the
 * three under it, and what it comes to on the other basis in words below.
 */
@Composable
private fun MacroRow(label: Int, state: FoodState, typed: String, portionG: Double, onTyped: (String) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val per100 = state.basis.per100
    val unit = stringResource(R.string.unit_grams)
    val name = stringResource(label)
    val hundred = stringResource(R.string.editor_basis_per_100)
    val portion = stringResource(R.string.editor_basis_portion)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            // The field's own name: which nutrient, and on which of the two bases it is typed. Filled,
            // it would otherwise read as a bare "14.1, edit box" with nothing to say protein from carbs.
            MacroValue(typed, onTyped, unit, "$name, ${if (per100) hundred else portion}")
        }
        // Silent: the grams around it already say what the bar draws, and a bare percentage after
        // every nutrient would be three unnamed stops in a row.
        PwnMeter(
            macroShare(portionG, state.portionProtein, state.portionFat, state.portionCarbs),
            Modifier.clearAndSetSemantics {},
        )
        if (state.servingG > 0.0) {
            val other = (if (per100) state.portionOf(typed) else state.per100Of(typed)).asGramText(locale)
            OtherBasis("${if (per100) portion else hundred}: $other $unit")
        }
    }
}

@Composable
private fun OtherBasis(text: String) {
    Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = PwnMuted)
}

/**
 * A nutrient's figure as a bare field with its unit beside it. The product label page types its
 * figures here too, so a packet is corrected in the same field a meal is. The 48 dp a raw field
 * does not carry go into the decoration box, inside the node with the tap; aligned to the
 * bottom, the digits keep the baseline they share with the unit.
 */
@Composable
internal fun MacroValue(
    typed: String,
    onTyped: (String) -> Unit,
    unit: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.titleLarge.copy(
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val text = rememberSyncedText(typed, onTyped)
        BasicTextField(
            state = text.state,
            inputTransformation = text.handOff,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = style.copy(textAlign = TextAlign.End),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            outputTransformation = rememberDecimalSeparator(),
            modifier = Modifier.widthIn(min = 48.dp).width(IntrinsicSize.Min).semantics {
                contentDescription = description
            },
            decorator = TextFieldDecorator { field ->
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
                    if (typed.isEmpty()) {
                        Text("0", Modifier.clearAndSetSemantics {}, style = style, color = PwnMuted)
                    }
                    field()
                }
            },
        )
        Spacer(Modifier.width(4.dp))
        Text(unit, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
    }
}

@Composable
private fun EnergyRow(state: FoodState) {
    val shareName = stringResource(R.string.m3_editor_energy_share)
    val sharePercent = NumberFormat.getPercentInstance(LocalLocale.current.platformLocale)
        .format(state.energyShareOfDay)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = PwnDimensions.minimumTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.editor_calories),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                stringResource(R.string.editor_kcal_value, state.portionCalories.asKcalText()),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        // Unlike the macro bars this one says something printed nowhere else on the form — how
        // much of the day's energy target the portion is — so it is named rather than silenced.
        // With no target there is nothing to be a share of, and it is not drawn at all.
        if (state.dailyBudgetKcal > 0.0) {
            PwnMeter(
                state.energyShareOfDay.toFloat(),
                Modifier.semantics {
                    contentDescription = shareName
                    stateDescription = sharePercent
                },
                PwnSun,
            )
        }
        if (state.servingG > 0.0) {
            val hundred = stringResource(R.string.editor_kcal_value, state.per100Calories.asKcalText())
            OtherBasis("${stringResource(R.string.editor_basis_per_100)}: $hundred")
        }
    }
}

/**
 * Fibre, sugar and the rest: the second half of a nutrition table, folded away until wanted. The
 * values are typed straight into the rows, plain figures at the end of the line, which is also what
 * they look like on a packet.
 */
@Composable
private fun ExtraNutrients(state: FoodState, onState: (FoodState) -> Unit) {
    var open by rememberSaveable { mutableStateOf(true) }
    // A bare clickable Row is announced as static text, and the standard expand/collapse
    // actions say the fold state without asking sixteen languages for two new strings.
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .clickable(role = Role.Button) { open = !open }
            .semantics {
                if (open) {
                    collapse {
                        open = false
                        true
                    }
                } else {
                    expand {
                        open = true
                        true
                    }
                }
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.editor_extra_title),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        // Described by the row it stands in.
        Icon(if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null, tint = PwnMuted)
    }
    InlineReveal(open) {
        Column {
            ExtraNutrient.entries.forEach { nutrient ->
                ExtraNutrientRow(nutrient, state.extra[nutrient].orEmpty()) {
                    onState(state.withExtra(nutrient, it.decimalInput()))
                }
            }
        }
    }
}

/** One line of the table: what it is, and how much of it — typed in place, at the end of the line. */
@Composable
private fun ExtraNutrientRow(nutrient: ExtraNutrient, typed: String, onTyped: (String) -> Unit) {
    val label = stringResource(nutrient.labelRes)
    val text = rememberSyncedText(typed, onTyped)
    PwnRow(label, rule = nutrient != ExtraNutrient.entries.last()) {
        BasicTextField(
            state = text.state,
            inputTransformation = text.handOff,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            outputTransformation = rememberDecimalSeparator(),
            textStyle = MaterialTheme.typography.titleMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .width(EXTRA_VALUE_WIDTH)
                .heightIn(min = 48.dp)
                .semantics { contentDescription = label },
            decorator = TextFieldDecorator { field ->
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
                    // A dash rather than a blank: an empty end of a line that is asking for a number
                    // looks like the line failed to load.
                    if (typed.isEmpty()) {
                        Text(
                            stringResource(R.string.editor_extra_blank),
                            style = MaterialTheme.typography.bodyLarge,
                            color = PwnMuted,
                        )
                    }
                    field()
                }
            },
        )
        Text(stringResource(nutrient.unitRes), style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
    }
}

private const val FOOD_SUBTITLE_MAX = 40
private const val CATALOG_INLINE_QUERY_MIN = 2
private const val CATALOG_DIALOG_RESULT_LIMIT = 60

/** Wide enough for a four-figure sodium reading without the unit beside it moving. */
private val EXTRA_VALUE_WIDTH = 72.dp

/** The catalogue over a page: opened from a meal the chat wrote, and from a plate the camera read. */
@Composable
internal fun CatalogPicker(initialQuery: String, onPick: (TopFood) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
    var groupName by rememberSaveable { mutableStateOf("") }
    val group = FoodCategory.entries.firstOrNull { it.name == groupName }
    val results = rememberFoodSearchAnswer(query, group, CATALOG_DIALOG_RESULT_LIMIT)
    PwnPickerSheet(
        title = stringResource(R.string.food_catalog_title),
        subtitle = stringResource(R.string.food_catalog_per_100),
        onDismiss = onDismiss,
        action = null,
    ) {
        Column {
            FoodFinder(
                query = query,
                onQuery = { query = it.take(FOOD_NAME_MAX) },
                group = group,
                onGroup = { groupName = it?.name.orEmpty() },
                groups = TOP_FOOD_GROUPS,
            )
            Spacer(Modifier.height(8.dp))
            // Null until the first answer: the sheet opens on a query, and an empty list there
            // would say "nothing found" for the beat the search took.
            if (results?.isEmpty() == true) {
                Text(
                    stringResource(R.string.food_catalog_empty),
                    color = PwnMuted,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                results?.forEach { food -> CatalogFoodRow(food) { onPick(food) } }
            }
        }
    }
}

@Composable
internal fun CatalogInlineSuggestions(foods: List<TopFood>, onPick: (TopFood) -> Unit) {
    Column {
        Text(
            stringResource(R.string.food_catalog_suggestions),
            style = MaterialTheme.typography.labelLarge,
            color = PwnMuted,
        )
        foods.forEach { food -> CatalogFoodRow(food) { onPick(food) } }
    }
}

/** A line of the catalogue: what the food is, and what a hundred grams of it costs. */
@Composable
internal fun CatalogFoodRow(food: TopFood, onClick: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    FoodLine(
        title = food.name.localized(locale),
        detail = food.detail.localized(locale),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        allergens = food.allergens,
    ) {
        Column(horizontalAlignment = Alignment.End) {
            Text(
                stringResource(R.string.editor_kcal_value, food.nutrition.kcal.asKcalText()),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(R.string.food_catalog_per_100),
                style = MaterialTheme.typography.bodySmall,
                color = PwnMuted,
            )
        }
    }
}

/**
 * A food in a list: its name, what tells it from its neighbours, what its kind usually contains, and
 * whatever stands at its end. Two lines each, since catalogue variants share their first words and
 * at a large font one line would cut them down to the same stem.
 */
@Composable
internal fun FoodLine(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    allergens: Set<Allergen> = emptySet(),
    content: @Composable () -> Unit,
) {
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .then(modifier)
            .heightIn(min = 60.dp)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PwnMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FoodAllergenLine(allergens)
        }
        content()
    }
}

/**
 * What this kind of food usually contains, out of the fourteen a label has to declare — [typical],
 * as [FoodAllergens] reads it off one catalogue row or off every row a dish was made of.
 *
 * Two readings of the same line. For somebody who reported no allergens it is a quiet note naming
 * what is typically in this food. For somebody who did, the ones they react to are named first and
 * in the warning colour, because that is the whole reason they told the app.
 *
 * It never says a food is safe. An empty line means this matcher recognised nothing, which is not
 * the same as a packet that contains nothing, and the wording — "usually contains" — is chosen so
 * that no reading of it can be taken as a clearance.
 */
@Composable
internal fun FoodAllergenLine(typical: Set<Allergen>) {
    if (typical.isEmpty()) return
    val reacted = typical.intersect(LocalAllergyAnswer.current.allergens())
    // Only what this person reported, where they reported anything: a warning that read "what you
    // react to: milk, gluten" at somebody who reported only milk would be naming their allergy and
    // somebody else's in one breath, and the next one it named would be ignored.
    // map, not joinToString: the transform of a non-inline call cannot hold a composable, and
    // the allergen's own name is one.
    val named = if (reacted.isEmpty()) typical else reacted
    val shown = named.map { stringResource(it.titleRes) }.joinToString()
    Text(
        stringResource(
            if (reacted.isEmpty()) R.string.food_allergens_typical else R.string.food_allergens_yours,
            shown,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = if (reacted.isEmpty()) PwnMuted else PwnWarn,
        fontWeight = if (reacted.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
    )
}

/** The portions a food is sold or served in, and the fat contents of one a shop sells at several. */
@Composable
internal fun CatalogPortions(
    food: TopFood,
    selectedGrams: Double,
    selectedFat: Double? = null,
    onFat: ((Double) -> Unit)? = null,
    onPick: (CatalogPortion) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    Column(Modifier.fillMaxWidth()) {
        // That these are reference averages, beside the portions they are averages of.
        HelpTitle(stringResource(R.string.food_catalog_portion)) {
            Text(stringResource(R.string.food_catalog_disclaimer))
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            food.portions.forEach { portion ->
                PwnFilterChip(
                    selected = selectedGrams.sameWeightAs(portion.grams),
                    onClick = { onPick(portion) },
                    label = stringResource(
                        R.string.food_catalog_portion_value,
                        portion.label.localized(locale),
                        portion.grams.asWeightText(locale),
                    ),
                )
            }
        }
        // Curd is one product sold at five fat contents, not five rows. The chip picks the
        // percentage and the rest of the panel is recalculated from it.
        if (food.fatSteps.isNotEmpty() && onFat != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.food_catalog_fat),
                style = MaterialTheme.typography.labelLarge,
                color = PwnMuted,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val nearest = selectedFat?.let { fat -> food.fatSteps.minBy { abs(it - fat) } }
                food.fatSteps.forEach { step ->
                    PwnFilterChip(
                        selected = step == nearest,
                        onClick = { onFat(step) },
                        label = stringResource(R.string.food_catalog_fat_value, step.asGramText(locale)),
                    )
                }
            }
        }
    }
}

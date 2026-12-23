package com.pwnall.health

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What the model saw, before any of it is believed.
 *
 * Three things are adjustable here because three things are guesses: which dish it is (the model's
 * runners-up are one tap away), how big the plate was, and what is actually in it. Only the weights
 * are pure invention — the dish comes from the classifier and the nutrition from the catalogue —
 * which is why the portion chips and the per-row grams are the loudest controls on the sheet.
 */
@Composable
internal fun PhotoDishPage(photo: Uri, onDismiss: () -> Unit, onApply: (String, String, List<DishItem>) -> Unit) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    // null while the model is still running; empty means it finished and recognised nothing usable.
    var guesses by remember(photo) { mutableStateOf<PhotoGuesses?>(null) }
    // What a rebuilt activity brings back, a turn of the phone being one: the reading, as the
    // labels and scores it is made of again ([restoredGuesses]), and the sheet as the person left
    // it. Without them the sheet would come back recognising the photograph a second time, and on the
    // model's first guess again — the dish chosen, the portion and every weight typed gone with the turn.
    var savedGuesses by rememberSaveable(photo) { mutableStateOf<List<String>?>(null) }
    var chosenAt by rememberSaveable(photo) { mutableIntStateOf(NO_GUESS) }
    var portionName by rememberSaveable(photo) { mutableStateOf(PhotoPortion.MEDIUM.name) }
    var rows by rememberSaveable(photo, stateSaver = PHOTO_ROWS_SAVER) { mutableStateOf(emptyList<PhotoRow>()) }
    var adding by rememberSaveable(photo) { mutableStateOf(false) }
    val steps = remember(photo) { mutableStateListOf<DishStep>() }

    LaunchedEffect(photo) {
        val kept = savedGuesses
        val found = withContext(Dispatchers.Default) {
            // A photograph that cannot be decoded, or a model that will not load, is a dialog that
            // says nothing was recognised — never a crash in the middle of logging lunch. The log
            // line is the only place a broken model asset is distinguishable from a blurry plate.
            kept?.let(::restoredGuesses) ?: runCatching {
                val scores = FoodRecognizer.scores(context, photo) { step -> steps += step }
                photoGuesses(scores) { step -> steps += step }
            }
                .onFailure { Log.w("MealPhoto", "photo recognition failed", it) }
                .getOrDefault(PhotoGuesses(emptyList(), emptyList()))
        }
        guesses = found
        // Only a first reading opens the sheet on its best guess: one brought back keeps the dish,
        // the portion and the weights that were on it.
        if (kept == null) {
            savedGuesses = found.saved()
            chosenAt = found.chosen?.let { found.all.indexOf(it) } ?: NO_GUESS
            rows = found.chosen?.items.orEmpty().rows()
        }
    }

    val shown by produceState<Bitmap?>(null, photo) {
        value =
            withContext(Dispatchers.Default) {
                runCatching { decodePhotograph(context, photo, SCENE_SIDE) }.getOrNull()
            }
    }
    val found = guesses
    val dish = found?.all?.getOrNull(chosenAt)
    val portion = PhotoPortion.entries.firstOrNull { it.name == portionName } ?: PhotoPortion.MEDIUM
    val source = stringResource(R.string.photo_dish_source)
    FormPage(
        title = stringResource(R.string.photo_dish_title),
        onBack = onDismiss,
        sub = dish?.name?.localized(locale),
        scene = remember(shown) { shown?.let { PhotoScene("plate", it) } },
        share = PLATE_SHARE,
        foot = {
            // Enabled on the rows, not on the recognition: a photograph the models made nothing of
            // still ends in a saved meal once the person adds a product by hand.
            FormButton(stringResource(R.string.photo_dish_apply), enabled = rows.items().any { it.grams > 0.0 }) {
                val kept = rows.items().filter { it.grams > 0.0 }
                val title = dish?.name?.localized(locale) ?: kept.first().food.name.localized(locale)
                onApply(title, source, kept)
            }
        },
    ) {
        if (found == null) {
            DishRecognitionProgress(steps)
            return@FormPage
        }
        if (dish == null) {
            // Plain products are the models' blind spot — neither has a class for a fried
            // egg or a boiled chicken breast. The catalogue does, and it is one tap away.
            Text(stringResource(R.string.photo_dish_empty), Modifier.padding(top = 12.dp), color = PwnMuted)
        } else {
            PhotoDishGuesses(found, dish) { guess ->
                chosenAt = found.all.indexOf(guess)
                portionName = PhotoPortion.MEDIUM.name
                rows = guess.items.rows()
            }
            if (dish.confidence < LOW_CONFIDENCE) {
                Text(
                    stringResource(R.string.photo_dish_unsure),
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = PwnWarn,
                )
            }
            // The label's own words beside the products': a dish read as a plainer one of its kind
            // still says what its name does.
            FoodAllergenLine(
                remember(dish.label, rows) {
                    FoodAllergens.named(dish.label) + rows.flatMap { it.food.allergens }
                },
            )
            FormHeading(stringResource(R.string.photo_dish_portion))
            PwnSegmentedControl(
                options = PhotoPortion.entries.map { stringResource(it.labelRes) to null },
                selected = portion.ordinal,
                onSelected = { at ->
                    // Rescaled from what is on screen, not from the template, so a product
                    // added or a weight corrected by hand survives the change of portion.
                    val next = PhotoPortion.entries[at]
                    rows = rows.items().scaledBy(next.factor / portion.factor).rows()
                    portionName = next.name
                },
            )
        }
        PhotoDishItems(
            rows = rows,
            locale = locale,
            onGrams = { index, typed ->
                rows = rows.mapIndexed { at, row -> if (at == index) row.copy(grams = typed.decimalInput()) else row }
            },
            onRemove = { index -> rows = rows.filterIndexed { at, _ -> at != index } },
            onAdd = { adding = true },
        )
    }

    if (adding) {
        CatalogPicker(
            initialQuery = "",
            onPick = { food ->
                rows = rows + PhotoRow(food, food.defaultPortion.grams.asWeightText())
                adding = false
            },
            onDismiss = { adding = false },
        )
    }
}

/** The photograph in dots is a sketch of it: more pixels than this would all fall between them. */
private const val SCENE_SIDE = 512
private const val PLATE_SHARE = 0.44f

/** The plate recogniser thinking out loud, the same way the label reader does. */
@Composable
private fun DishRecognitionProgress(steps: List<DishStep>) {
    val locale = LocalLocale.current.platformLocale
    PhotoDishProgress(stringResource(R.string.photo_dish_working))
    steps.takeLast(PROGRESS_LINES).forEach { step ->
        Text(
            step.spoken(locale),
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DishStep.spoken(locale: Locale): String = when (this) {
    DishStep.Decoding -> stringResource(R.string.photo_dish_step_decode)

    is DishStep.Looking -> stringResource(
        if (dishes) R.string.photo_dish_step_dishes else R.string.photo_dish_step_products,
    )

    is DishStep.Guessed -> stringResource(
        R.string.photo_dish_step_guess,
        name.localized(locale),
        (confidence * PERCENT).roundToInt(),
        items,
    )

    DishStep.Empty -> stringResource(R.string.photo_dish_step_empty)
}

private const val PERCENT = 100

@Composable
private fun PhotoDishProgress(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        Text(text, color = PwnMuted)
    }
}

/** Enough of the reader's train of thought to watch, not so much that it becomes a log file. */
internal const val PROGRESS_LINES = 4

/**
 * The guesses as two rows of chips, dishes and then plain foods, one of them selected: the photo model's best
 * answers of each kind. The dish stays one tap away when a vegetable in it was the surer answer, and the plain
 * food when a dish was. The runners-up are right often enough to offer.
 */
@Composable
private fun PhotoDishGuesses(guesses: PhotoGuesses, chosen: DishGuess, onChoose: (DishGuess) -> Unit) {
    if (guesses.dishes.isNotEmpty()) {
        PhotoGuessRow(stringResource(R.string.photo_dish_guess), guesses.dishes, chosen, onChoose)
    }
    if (guesses.products.isNotEmpty()) {
        PhotoGuessRow(stringResource(R.string.photo_dish_guess_products), guesses.products, chosen, onChoose)
    }
}

@Composable
private fun PhotoGuessRow(label: String, row: List<DishGuess>, chosen: DishGuess, onChoose: (DishGuess) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    FormHeading(label)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        row.forEach { guess ->
            PwnFilterChip(
                selected = guess == chosen,
                onClick = { onChoose(guess) },
                label = stringResource(
                    R.string.photo_dish_match,
                    guess.name.localized(locale),
                    (guess.confidence * 100).roundToInt(),
                ),
            )
        }
    }
}

@Composable
private fun PhotoDishItems(
    rows: List<PhotoRow>,
    locale: Locale,
    onGrams: (Int, String) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    val items = rows.items()
    // Where the rows came from and what to do about a wrong one, beside the list rather than under its total.
    HelpTitle(stringResource(R.string.photo_dish_items), Modifier.padding(top = 20.dp)) {
        Text(stringResource(R.string.photo_dish_disclaimer))
    }
    rows.forEachIndexed { index, row ->
        DishItemRow(
            row = row,
            locale = locale,
            onGrams = { typed -> onGrams(index, typed) },
            onRemove = { onRemove(index) },
        )
    }
    PwnRow(stringResource(R.string.photo_dish_add), icon = Icons.Outlined.Add, onClick = onAdd)
    Text(
        stringResource(
            R.string.photo_dish_total,
            items.sumOf(DishItem::grams).asWeightText(locale),
            items.photoCalories().asKcalText(),
        ),
        Modifier.padding(vertical = 12.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

/**
 * One product of a dish: what it is on the first line, how much of it on the second.
 *
 * A person assembling a dish thinks in pieces for some things and grams for others — two eggs, but
 * a hundred and forty grams of rice — so the field always takes grams and the buttons appear only
 * beside a food that is genuinely counted: an egg, a slice, a burger, a packet. Buckwheat's
 * "portion" is a bare 150 g somebody typed into the catalogue, and a button stepping by that is a
 * worse offer than the keyboard. Where the buttons do appear, the unit is named beside them
 * ("1 шт. · 50 г") so the step is never a mystery.
 */
@Composable
private fun DishItemRow(row: PhotoRow, locale: Locale, onGrams: (String) -> Unit, onRemove: () -> Unit) {
    val portion = row.food.defaultPortion.takeIf { it.stepsInPieces }
    FoodLine(
        title = row.food.name.localized(locale),
        detail = "",
    ) {
        IconButton(onClick = onRemove, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.photo_dish_remove))
        }
    }
    Row(
        Modifier.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        portion?.let {
            StepButton(Icons.Outlined.Remove, stringResource(R.string.dish_build_step_down)) {
                onGrams(row.grams.stepped(it.grams, -1))
            }
        }
        // The state-based field, as the other weight fields are, because the separator drawn over
        // the stored dot is an output transformation. The rows stand by position, so the
        // field is keyed by its food: a removed row's cursor and undo do not pass to a row of
        // another food. Two rows of one food share no such key, and the row that moves up keeps
        // the removed one's.
        val grams = rememberSyncedText(row.grams, { onGrams(it.decimalInput()) }, row.food.id)
        // A floor rather than a width, and whatever the row has left beyond it: at a large font
        // size the digits and the unit beside them outgrow a fixed box.
        TextField(
            state = grams.state,
            inputTransformation = grams.handOff,
            outputTransformation = rememberDecimalSeparator(),
            modifier = Modifier.widthIn(min = 110.dp).weight(1f, fill = false),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            suffix = { Text(stringResource(R.string.unit_grams)) },
            shape = SheetFieldShape,
            colors = sheetFieldColors(),
        )
        portion?.let {
            StepButton(Icons.Outlined.Add, stringResource(R.string.dish_build_step_up)) {
                onGrams(row.grams.stepped(it.grams, 1))
            }
        }
    }
    // Under the stepper rather than beside it, where a caption would be cut off without a mark.
    portion?.let {
        Text(
            stringResource(R.string.dish_build_step, it.label.localized(locale), it.grams.asWeightText(locale)),
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
        )
    }
}

/**
 * One portion more or less of this food, never below nothing. Rounded to whole grams: a scale in
 * the kitchen does not read 133.3, and neither should a row built by tapping a button.
 */
internal fun String.stepped(portion: Double, direction: Int): String =
    (number() + portion * direction).coerceAtLeast(0.0).roundToInt().toString()

/**
 * A weight mid-edit is whatever was typed, including "1" on the way to "150" and "" on the way to
 * anything — the same string-first shape the rest of this form uses for every number a person can
 * touch.
 *
 * The fat content rides along untouched: nothing on this sheet offers it, but a row can arrive
 * carrying one, and a trip through here and back must not quietly turn 5% curd into whichever kind
 * the catalogue happens to list first.
 */
internal data class PhotoRow(val food: TopFood, val grams: String, val fatPercent: Double? = null)

/** [PhotoDishPage]'s place for the guess it stands on while there is none: nothing was recognised. */
private const val NO_GUESS = -1

/** A row is three cells of a saved state: the catalogue id, the weight as typed, the fat content or nothing. */
private const val SAVED_ROW_CELLS = 3

/**
 * The sheet's rows across a rebuilt activity. A catalogue product is nothing a saved state carries,
 * so each row crosses as its id and comes back as that id's product ([TOP_FOODS_BY_ID]).
 */
private val PHOTO_ROWS_SAVER = listSaver<List<PhotoRow>, String>(
    save = { rows -> rows.savedRows() },
    restore = { saved -> restoredRows(saved) },
)

internal fun List<PhotoRow>.savedRows(): List<String> =
    flatMap { listOf(it.food.id, it.grams, it.fatPercent?.toString().orEmpty()) }

/** The rows back out of [savedRows]; an id this build's catalogue does not hold goes with its weight. */
internal fun restoredRows(saved: List<String>): List<PhotoRow> = saved.chunked(SAVED_ROW_CELLS)
    .filter { it.size == SAVED_ROW_CELLS }
    .mapNotNull { (id, grams, fat) -> TOP_FOODS_BY_ID[id]?.let { PhotoRow(it, grams, fat.toDoubleOrNull()) } }

private fun List<DishItem>.rows(): List<PhotoRow> =
    map { PhotoRow(it.food, it.grams.asWeightText(), it.fatPercent) }

private fun List<PhotoRow>.items(): List<DishItem> = map { DishItem(it.food, it.grams.number(), it.fatPercent) }

private enum class PhotoPortion(val factor: Double, val labelRes: Int) {
    SMALL(0.7, R.string.photo_dish_small),
    MEDIUM(1.0, R.string.photo_dish_medium),
    LARGE(1.4, R.string.photo_dish_large),
}

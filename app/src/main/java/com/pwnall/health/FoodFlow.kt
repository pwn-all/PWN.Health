package com.pwnall.health

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.RamenDining
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

/**
 * Which of the two things is being logged, and so which recogniser a photograph of it belongs to.
 *
 * "Home cooked" and "packaged" is the one distinction that actually changes what the app can do
 * with a picture: a plate goes to the dish classifier, a packet to the label reader. It is a
 * routing choice and nothing more — no journal column records it, because what a saved row needs
 * to say about itself ("Fage, 0%", "Fruit") is the catalogue's own detail line, which already
 * exists.
 */
internal enum class FoodKind {
    MEAL,
    PRODUCT,
    ;

    /**
     * The half of the catalogue this door opens on.
     *
     * Landing both doors on the same five thousand rows would make the choice decorative: a
     * person who said "meal" would still scroll past raw beef to reach a Big Mac. The catalogue
     * already sorts itself along exactly this line — [FoodCategory.FAST_FOOD] and
     * [FoodCategory.DISH] are the fifteen hundred rows somebody cooked or a restaurant sold
     * (Big Mac, borscht, lasagne), and the other ten groups are the thirty-five hundred a shop
     * sells you to cook with (chicken breast, oats, milk). So the door is the filter.
     */
    val groups: Set<FoodCategory>
        get() = when (this) {
            MEAL -> MEAL_GROUPS
            PRODUCT -> FoodCategory.entries.toSet() - MEAL_GROUPS
        }
}

/** Cooked, composed or sold ready to eat. Everything else in the catalogue is an ingredient. */
private val MEAL_GROUPS = setOf(FoodCategory.FAST_FOOD, FoodCategory.DISH)

/** Which page of the food flow is on screen. */
internal enum class FoodStep { HUB, SEARCH, DISH, LABEL, EDIT, DONE }

/**
 * What a photograph needs, from the tap that opens a camera to the page that reads what came back:
 * [take] opens it, and [plate] is that page while a plate is being read.
 */
internal class FoodCamera(val take: (FoodKind) -> Unit, val plate: (@Composable (Modifier) -> Unit)?)

/**
 * Everything a photograph needs, from the tap that opens a camera to the sheet that reads what came
 * back — held in one place, so the whole flow shares one copy of it.
 *
 * Both cameras are the system camera app and both galleries the photo picker, so neither needs a
 * permission. The product photograph passes through [LabelCropDialog] first, where the printed
 * table is marked out by the finger that photographed it, and is then handed to the flow's own
 * label page ([ProductLabelPage]) through [onLabelPhoto]; the dish goes straight to the classifier,
 * which wants the whole plate. Every file is one fixed name in the cache, overwritten per shot and
 * deleted once whatever read it is done: the photograph is an input to a recogniser, not
 * something this app keeps. One whose reader never came back for it — the app closed behind the
 * camera and opened somewhere else — goes at a later start ([sweepLostCaptures]).
 */
@Composable
internal fun rememberFoodPhotography(
    onDish: (String, String, List<DishItem>) -> Unit,
    onLabelPhoto: (Uri) -> Unit,
): FoodCamera {
    val context = LocalContext.current
    // Saved rather than remembered, and as a string, the way the editor keeps the label page's
    // photograph. Turning the phone, a dark theme coming on or a second window rebuilds the
    // activity, and a photograph that was only remembered would take the dish sheet or the crop screen
    // off the display with it and leave the camera's file in the cache with nothing to delete it.
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    val photo = shot?.toUri()
    // Chosen at the tap and read when the photograph arrives. Saved rather than remembered: the
    // camera is another activity and the process can die behind it — the result is redelivered, so
    // a packet must not come back as a plate.
    var kind by rememberSaveable { mutableStateOf(FoodKind.MEAL) }
    val capture = remember(context) {
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.photos",
            File(sharedCacheDir(context), MEAL_PHOTO_FILE),
        )
    }
    val clearPhoto: () -> Unit = {
        clearFoodPhoto(context, photo)
        shot = null
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        // A camera can write the file and then report the shot as refused; nobody is left to read it.
        if (taken) shot = capture.toString() else clearFoodPhoto(context, capture)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) shot = picked.toString()
    }

    if (photo != null && kind == FoodKind.PRODUCT) {
        // The table is marked out first, then read — on the flow's own page, which takes the
        // photograph over from here, cache file and all: the packet decides where it printed
        // the table, and the page decides what becomes of the reading.
        LabelCropDialog(
            photo = photo,
            onDismiss = clearPhoto,
            onCrop = { chosen ->
                shot = null
                onLabelPhoto(chosen)
            },
        )
    }
    val plate: @Composable (Modifier) -> Unit = { modifier ->
        PwnSheetPage(onClose = clearPhoto, modifier = modifier) {
            PhotoDishPage(
                photo = photo ?: Uri.EMPTY,
                onDismiss = clearPhoto,
                onApply = { title, subtitle, items ->
                    clearPhoto()
                    onDish(title, subtitle, items)
                },
            )
        }
    }
    val take: (FoodKind) -> Unit = { chosen ->
        kind = chosen
        // A tablet without a camera app throws on launch; the gallery is the same feature, one step
        // later, so it stands in rather than the tap doing nothing.
        runCatching { camera.launch(capture) }.onFailure { _ ->
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
    return FoodCamera(take, plate.takeIf { photo != null && kind == FoodKind.MEAL })
}

/** The day a meal goes into, as its ring is drawn: what was eaten by what it was made of, and what is left. */
internal class FoodDay(val parts: List<Pair<Float, DotTone>>, val energy: EnergyDay)

/** [journal] and [steps] of [day] against the budget of [profile]. */
internal fun foodDay(profile: UserProfile, journal: List<JournalEntry>, steps: Long, day: LocalDate): FoodDay {
    val meals = journal.filter { it.kind == KIND_EAT }
    return FoodDay(
        macroTones(meals.sumOf { it.proteinG }, meals.sumOf { it.fatG }, meals.sumOf { it.carbsG }),
        energyDay(profile, journal, steps, day),
    )
}

/**
 * The first page: how this food is going to be named, and what has been named already.
 *
 * Everything here is a door — the two halves of the catalogue, the two cameras, a favourite, a
 * recent — and every one of them ends in the same edit form, except the vitamin table's, which
 * leaves the meal for a page of its own. The page keeps no state of its own.
 */
@Composable
@Suppress("LongParameterList")
internal fun FoodHubPage(
    modifier: Modifier,
    sub: String?,
    day: FoodDay?,
    selected: FoodState?,
    favorites: List<FavoriteFood>,
    recent: List<JournalEntry>,
    onBack: () -> Unit,
    onKind: (FoodKind) -> Unit,
    onPhoto: (FoodKind) -> Unit,
    onFavorite: (FavoriteFood) -> Unit,
    onRecent: (JournalEntry) -> Unit,
    onEditSelected: () -> Unit,
    onClearSelected: () -> Unit,
) {
    val left = day?.energy?.remainingKcal
    val word = stringResource(if ((left ?: 0.0) < 0) R.string.budget_over else R.string.budget_left)
    val scene = remember(day) { day?.let { BudgetScene("day", it.parts, it.energy.limitKcal.toFloat()) } }
    FormPage(
        title = stringResource(R.string.editor_food_title),
        modifier = modifier,
        onBack = onBack,
        // What the ring says is said here where a window has no room for the ring.
        sub = left?.takeUnless { heroFits() }?.let { "${abs(it).wholeKcal()} $word" } ?: sub,
        scene = scene,
        share = HUB_SHARE,
        over = { left?.let { HeroFigure(abs(it).wholeKcal(), word) } },
    ) {
        // Only once something has been named: an empty line headed "selected item" is a hole in the
        // page, and there is nothing to edit behind it.
        if (selected != null) {
            FormHeading(stringResource(R.string.food_selected))
            SelectedFoodCard(selected, onEditSelected, onClearSelected)
            Spacer(Modifier.height(16.dp))
        }
        TileGrid(FOOD_DOORS, columns = 2) { index ->
            val kind = if (index % 2 == 0) FoodKind.MEAL else FoodKind.PRODUCT
            when (index) {
                0 -> PwnTile(
                    null,
                    stringResource(R.string.photo_capture_meal),
                    stringResource(R.string.food_kind_meal_hint),
                    Icons.Outlined.RamenDining,
                ) { onKind(kind) }

                1 -> PwnTile(
                    null,
                    stringResource(R.string.photo_capture_product),
                    stringResource(R.string.food_kind_product_hint),
                    Icons.Outlined.ShoppingBasket,
                ) { onKind(kind) }

                2 -> PwnTile(
                    null,
                    stringResource(R.string.photo_dish_title),
                    stringResource(R.string.food_photograph_meal),
                    Icons.Outlined.PhotoCamera,
                ) { onPhoto(kind) }

                else -> PwnTile(
                    null,
                    stringResource(R.string.product_label_title),
                    stringResource(R.string.food_photograph_product),
                    Icons.Outlined.DocumentScanner,
                ) { onPhoto(kind) }
            }
        }
        if (favorites.isNotEmpty()) {
            FormHeading(stringResource(R.string.food_favourites))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                favorites.forEach { favorite ->
                    // A pill that opens the food, not a filter: nothing about it is on or off.
                    FilledTonalButton(onClick = { onFavorite(favorite) }) {
                        Text(favorite.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        FormHeading(stringResource(R.string.editor_recent))
        if (recent.isEmpty()) {
            Text(
                stringResource(R.string.food_recent_empty),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
        }
        recent.forEach { meal ->
            FoodLine(meal.title, meal.subtitle, Modifier.clickable(role = Role.Button) { onRecent(meal) }) {
                FoodEnergy(meal.calories)
            }
        }
        // A way out of the meal rather than into it, so it stands under the doors in and the recents:
        // what the meals picked here add up to against the day.
        LocalOpenVitamins.current?.let { openVitamins ->
            Spacer(Modifier.height(12.dp))
            PwnRow(
                stringResource(R.string.report_part_micronutrients),
                sub = stringResource(R.string.vitamins_door_body),
                icon = Icons.Outlined.Eco,
                rule = false,
                onClick = openVitamins,
            )
        }
    }
}

/** The two halves of the catalogue and the two cameras. */
private const val FOOD_DOORS = 4
private const val HUB_SHARE = 0.4f

/** What a whole portion of a food comes to, at the end of its line. */
@Composable
private fun FoodEnergy(kcal: Double) {
    Text(
        stringResource(R.string.entry_energy, kcal),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

/** What came back from whichever door was opened: a tap goes on editing it, the cross drops it. */
@Composable
internal fun SelectedFoodCard(selected: FoodState, onClick: () -> Unit, onClear: () -> Unit) {
    FoodLine(selected.title, selected.subtitle, Modifier.clickable(role = Role.Button, onClick = onClick)) {
        FoodEnergy(selected.portionCalories)
        IconButton(onClick = onClear, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
            Icon(Icons.Outlined.Close, stringResource(R.string.food_recent_clear), Modifier.size(20.dp))
        }
    }
}

/**
 * The picture for a food somebody logged, kept the same wherever that food appears: the catalogue
 * row's own where the name is a row verbatim ([catalogPhraseMatch]), and a guess from the words
 * otherwise. Both sides are map lookups, the name folded first, so the answer is remembered.
 */
@Composable
internal fun rememberFoodArt(title: String): Int =
    remember(title) { catalogPhraseMatch(title)?.art() ?: foodArt(title) }

/**
 * The catalogue as a page: one search over the half of it the door opened, with what was eaten
 * before standing where the results will. Its filter is in the field, and the category chosen in it
 * stands under the field as a pill that a tap takes off.
 */
@Composable
@Suppress("LongParameterList")
internal fun FoodSearchPage(
    modifier: Modifier,
    kind: FoodKind,
    query: String,
    onQuery: (String) -> Unit,
    favorites: List<FavoriteFood>,
    recent: List<JournalEntry>,
    onBack: () -> Unit,
    onPhoto: (FoodKind) -> Unit,
    /** Starts putting a dish together, or drops the one being put together. */
    onBuildDish: (Boolean) -> Unit,
    /** A food the catalogue has no row for, under the name that was searched. */
    onManual: (String) -> Unit,
    onPick: (TopFood) -> Unit,
    onFavorite: (FavoriteFood) -> Unit,
    onRecent: (JournalEntry) -> Unit,
    building: Boolean = false,
    picked: List<String> = emptyList(),
    onToggle: (TopFood) -> Unit = {},
    onContinue: () -> Unit = {},
    savedDishes: List<SavedDish> = emptyList(),
    onSavedDish: (SavedDish) -> Unit = {},
    onDeleteDish: (SavedDish) -> Unit = {},
) {
    // "Clear" hides the list, it does not delete anything. Recents are read straight off the food
    // diary, so wiping them would mean deleting meals somebody logged — which is not what a person
    // tidying a search page is asking for.
    var recentHidden by rememberSaveable { mutableStateOf(false) }
    var groupName by rememberSaveable { mutableStateOf("") }
    val group = remember(groupName) { FoodCategory.entries.firstOrNull { it.name == groupName } }
    val groups = remember(kind) { kind.groups }
    val results = rememberFoodSearchAnswer(query, group, CATALOG_PAGE_RESULT_LIMIT, groups)
    val searching = query.isNotBlank() || group != null
    val continues: @Composable ColumnScope.() -> Unit = {
        FormButton(stringResource(R.string.common_continue), enabled = picked.isNotEmpty(), onClick = onContinue)
    }

    FormPage(
        title = stringResource(
            if (kind == FoodKind.MEAL) R.string.photo_capture_meal else R.string.photo_capture_product,
        ),
        modifier = modifier,
        onBack = onBack,
        scene = rememberLetters(stringResource(R.string.food_find)),
        share = FIND_SHARE,
        foot = continues.takeIf { building },
    ) {
        FoodFinder(
            query = query,
            onQuery = onQuery,
            group = group,
            onGroup = { groupName = it?.name.orEmpty() },
            // Only the groups this door actually carries: "Dairy" on the meal page would be a filter
            // that empties the list.
            groups = remember(groups) { TOP_FOOD_GROUPS.filter { it in groups } },
            kind = kind,
            onPhoto = { onPhoto(kind) },
        )
        // A dish is several products, so the builder belongs on the products page and nowhere else.
        if (kind == FoodKind.PRODUCT) {
            Spacer(Modifier.height(8.dp))
            PwnSwitchRow(
                title = stringResource(R.string.dish_build_open),
                checked = building,
                onCheckedChange = onBuildDish,
                // What to do while nothing has been ticked, and how far along once something has.
                body = when {
                    !building -> stringResource(R.string.food_build_dish_hint)
                    picked.isEmpty() -> stringResource(R.string.dish_build_hint)
                    else -> stringResource(R.string.dish_build_chosen, picked.size)
                },
                contentPadding = PaddingValues(vertical = 8.dp),
            )
        }
        // Recents and favourites are what the page is for when nothing has been typed; once a
        // query narrows the catalogue they would only push the answer off the screen.
        if (!searching && !building) {
            if (favorites.isNotEmpty()) {
                FormHeading(stringResource(R.string.food_favourites))
                favorites.forEach { favorite ->
                    FoodLine(
                        favorite.title,
                        favorite.subtitle,
                        Modifier.clickable(role = Role.Button) { onFavorite(favorite) },
                    ) { FoodEnergy(favorite.calories) }
                }
            }
            if (recent.isNotEmpty() && !recentHidden) {
                FormHeading(stringResource(R.string.editor_recent)) {
                    TextButton(onClick = { recentHidden = true }) { Text(stringResource(R.string.food_recent_clear)) }
                }
                recent.forEach { meal ->
                    FoodLine(meal.title, meal.subtitle, Modifier.clickable(role = Role.Button) { onRecent(meal) }) {
                        FoodEnergy(meal.calories)
                    }
                }
            }
        }
        // A dish somebody built themselves outranks the catalogue: it is the one row on this
        // page they have already decided about. Hidden while assembling another one, where the
        // question is which products go in, not which finished plate to have.
        val matchingDishes = remember(savedDishes, query) {
            savedDishes.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
        }
        if (!building && matchingDishes.isNotEmpty()) {
            FormHeading(stringResource(R.string.dish_saved_section))
            matchingDishes.forEach { dish -> SavedDishRow(dish, { onSavedDish(dish) }, { onDeleteDish(dish) }) }
        }
        FormHeading(stringResource(if (searching) R.string.food_search_results else R.string.food_group_popular))
        if (results?.isEmpty() == true) {
            Text(
                stringResource(R.string.food_catalog_empty),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
        }
        results?.forEach { food ->
            if (building) {
                DishPickRow(food, food.id in picked) { onToggle(food) }
            } else {
                CatalogFoodRow(food) { onPick(food) }
            }
        }
        // Under the matches too, not only where there are none: the search forgives typos, so a dish
        // of one's own nearly always finds something it is not.
        if (!building && query.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { onManual(query.trim()) }) { Text(stringResource(R.string.food_enter_manually)) }
        }
    }
}

private const val FIND_SHARE = 0.28f

/** A catalogue row while a dish is being assembled: the same row, with a box to tick. */
@Composable
private fun DishPickRow(food: TopFood, checked: Boolean, onToggle: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    // Toggleable, not clickable: one node speaks the food and whether it is chosen, and the tick
    // becomes the drawing of that answer rather than a second control.
    FoodLine(
        title = food.name.localized(locale),
        detail = food.detail.localized(locale),
        modifier = Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
        allergens = food.allergens,
    ) {
        // A Checkbox handed no callback also drops Material's own 48dp floor; asked for by name, the
        // tick stays where every other row's end is.
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize())
    }
}

/**
 * The search field with its filter in it. The filter opens the categories of this list and wears a
 * mark while one is chosen; the one chosen stands under the field, with the cross that takes it off.
 */
@Composable
internal fun FoodFinder(
    query: String,
    onQuery: (String) -> Unit,
    group: FoodCategory?,
    onGroup: (FoodCategory?) -> Unit,
    groups: List<FoodCategory>,
    kind: FoodKind = FoodKind.MEAL,
    onPhoto: (() -> Unit)? = null,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    FoodSearchField(query, onQuery, kind, onPhoto, onFilter = { choosing = true })
    group?.let {
        PwnFilterChip(
            selected = true,
            onClick = { onGroup(null) },
            label = foodGroupLabel(it),
            modifier = Modifier.padding(top = 4.dp),
            trailingIcon = Icons.Outlined.Close,
        )
    }
    if (choosing) {
        PwnPickerSheet(
            title = stringResource(R.string.food_browse_categories),
            subtitle = stringResource(R.string.food_catalog_title),
            onDismiss = { choosing = false },
            action = null,
        ) {
            FlowRow(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                (listOf(null) + groups).forEach { choice ->
                    PwnChoiceChip(
                        selected = choice == group,
                        onClick = {
                            onGroup(choice)
                            choosing = false
                        },
                        // The whole of the list, in the order people ask for it.
                        label = choice?.let { foodGroupLabel(it) } ?: stringResource(R.string.food_group_all),
                    )
                }
            }
        }
    }
}

/**
 * The field: what is looked for, and at its end the filter and the lens. By the time anyone is here
 * the kind has already been chosen, so the lens knows whether it is looking at a plate or at a
 * printed table; it stands where typing a name has just failed to find the thing. A chat's record
 * card picks from the catalogue alone and has neither.
 */
@Composable
internal fun FoodSearchField(
    query: String,
    onQuery: (String) -> Unit,
    kind: FoodKind,
    onPhoto: (() -> Unit)?,
    onFilter: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
            .heightIn(min = 56.dp)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = PwnMuted, modifier = Modifier.size(22.dp))
        // The bare field rather than an OutlinedTextField: the pill around it is already the box.
        val text = rememberSyncedText(query, onQuery)
        BasicTextField(
            state = text.state,
            inputTransformation = text.handOff,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 16.dp),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = PwnInk),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorator = TextFieldDecorator { field ->
                if (query.isEmpty()) {
                    Text(
                        stringResource(R.string.food_search_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = PwnMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                field()
            },
        )
        val colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
        onFilter?.let {
            IconButton(onClick = it, colors = colors) {
                Icon(Icons.Outlined.Tune, stringResource(R.string.food_browse_categories))
            }
        }
        onPhoto?.let {
            IconButton(onClick = it, colors = colors) {
                Icon(
                    Icons.Outlined.PhotoCamera,
                    stringResource(
                        if (kind ==
                            FoodKind.PRODUCT
                        ) {
                            R.string.food_photograph_product
                        } else {
                            R.string.food_photograph_meal
                        },
                    ),
                )
            }
        }
    }
}

/**
 * The last page: what was written down, and the two things worth doing next.
 *
 * The row is already saved by the time this appears — "Add another" would otherwise have to decide
 * what to do with the meal behind it, and the sentence at the top says "logged" in the past tense
 * because that is true.
 */
@Composable
internal fun FoodSuccessPage(
    modifier: Modifier,
    state: FoodState,
    onAddAnother: () -> Unit,
    onDone: () -> Unit,
) {
    FormPage(
        title = stringResource(R.string.food_added),
        modifier = modifier,
        onBack = onDone,
        sub = stringResource(R.string.food_added_body, state.title),
        scene = remember { StarScene("meal") },
        foot = {
            FormButton(stringResource(R.string.common_done), onClick = onDone)
            FormButton(stringResource(R.string.food_add_another), tonal = true, onClick = onAddAnother)
        },
    ) {
        FormHeading(stringResource(R.string.photo_dish_portion)) {
            Text(
                grams(state.servingG),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        SummaryRow(R.string.editor_calories, stringResource(R.string.entry_energy, state.portionCalories))
        SummaryRow(R.string.editor_protein, grams(state.portionProtein))
        SummaryRow(R.string.editor_fat, grams(state.portionFat))
        SummaryRow(R.string.editor_carbs, grams(state.portionCarbs))
        ExtraNutrient.entries.forEach { extra ->
            state.portionExtra(extra)?.takeIf { it > 0.0 }?.let {
                SummaryRow(extra.labelRes, "${it.shown()} ${stringResource(extra.unitRes)}")
            }
        }
    }
}

/** A weight the way every other figure on this page reads it: the number, then its unit. */
@Composable
private fun grams(value: Double): String = "${value.shown()} ${stringResource(R.string.unit_grams)}"

@Composable
private fun SummaryRow(label: Int, value: String) {
    FoodLine(stringResource(label), "") {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** The heart on the edit page: filled when this food is already kept, outlined when it is not. */
@Composable
internal fun FavoriteToggle(marked: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
    IconButton(onClick = onToggle, enabled = enabled) {
        Icon(
            if (marked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = stringResource(
                if (marked) R.string.food_favourite_remove else R.string.food_favourite_add,
            ),
            tint = if (marked) PwnSun else LocalContentColor.current,
        )
    }
}

/**
 * What a favourite is filed under: the catalogue's id where there is one, and the folded name
 * otherwise, so the same food marked twice replaces itself instead of stacking up.
 *
 * The name stands behind [FAVORITE_NAME_PREFIX], where no id can. Bare, the two would share one set
 * of keys, and hundreds of ids are one lowercase word: a packet read and named "Kefir" would be filed
 * as "kefir", which is the catalogue's own row. Whichever of the two was kept second would replace
 * the first, the label page would call a packet kept that never was, and the kept packet would open
 * in the form as the catalogue's kefir, portion chips and all.
 */
internal fun favoriteKey(catalogId: String?, title: String): String =
    catalogId ?: (FAVORITE_NAME_PREFIX + title.trim().lowercase())

/**
 * The favourite [food], as it would be kept, already stands under: its own key's, or one of its name where one of the
 * two is a catalogue row and the other has the figures it was kept with — a packet named "Kefir" and logged from is
 * read as the catalogue's kefir once it is opened again, and so is a banana the camera named. A packet with figures of
 * its own is neither the catalogue's kefir nor its heart.
 */
internal fun List<FavoriteFood>.favoriteOf(food: FavoriteFood): FavoriteFood? = firstOrNull { it.key == food.key }
    ?: firstOrNull { it.title.trim().equals(food.title.trim(), ignoreCase = true) && isOneFood(it, food) }

private fun isOneFood(one: FavoriteFood, other: FavoriteFood): Boolean {
    val (named, kept) = listOf(one, other).partition { it.key.startsWith(FAVORITE_NAME_PREFIX) }
    val row = kept.singleOrNull()?.takeIf { it.key in TOP_FOODS_BY_ID } ?: return false
    return named.single().hasFiguresOf(row)
}

/** Marks a favourite's key as a name. A catalogue id is lowercase letters, digits and underscores. */
internal const val FAVORITE_NAME_PREFIX = "name:"

/** [this] food as a favourite; one typed per 100 g with no portion weighed yet is kept as 100 g of it. */
internal fun FoodState.toFavorite(catalogId: String?, source: String?, now: Long): FavoriteFood =
    (if (basis.per100 && servingG <= 0.0) copy(serving = "100") else this).asFavorite(catalogId, source, now)

private fun FoodState.asFavorite(catalogId: String?, source: String?, now: Long): FavoriteFood = FavoriteFood(
    key = favoriteKey(catalogId, title),
    title = title.trim(),
    subtitle = subtitle.trim(),
    servingG = servingG,
    calories = portionCalories,
    proteinG = portionProtein,
    fatG = portionFat,
    carbsG = portionCarbs,
    fiberG = portionExtra(ExtraNutrient.FIBER),
    sugarG = portionExtra(ExtraNutrient.SUGAR),
    saturatedFatG = portionExtra(ExtraNutrient.SATURATED_FAT),
    sodiumMg = portionExtra(ExtraNutrient.SODIUM),
    cholesterolMg = portionExtra(ExtraNutrient.CHOLESTEROL),
    caffeineMg = portionExtra(ExtraNutrient.CAFFEINE),
    foodSource = savedFoodSource(source, servingG),
    createdAt = now,
)

/**
 * A blank sheet, keeping only what belongs to the day rather than to the food — the energy budget
 * the calorie bar measures against outlives whatever was just logged.
 */
internal fun FoodState.cleared(): FoodState = FoodState(dailyBudgetKcal = dailyBudgetKcal)

/**
 * What a kept food is made of, as a meal's pointer at the portion it was kept at: the rows it was
 * kept with, or, for one kept before those were stored, the catalogue row it is — null where its
 * figures are not that row's.
 *
 * A key that is a catalogue id says where the food was picked, not what was kept. The form's
 * figures can be typed over after the pick and the heart tapped then, and that favourite is the
 * person's own food under the row's id; taking the row on the key alone would log it with the
 * catalogue's nutrients. So the figures have to be the row's too — at its own fat content or at a
 * step of its rail, which is also how the fat content a kept food does not store is read back. A
 * food kept without a row does not land on an id by its name — [favoriteKey] files names where no
 * id can stand — and the same check refuses a dish kept under a bare name such as "orange".
 */
internal fun FavoriteFood.foodSource(): String? = foodSource ?: TOP_FOODS_BY_ID[key]
    ?.let { food -> catalogVariant(food, servingG, calories, proteinG, fatG, carbsG) }
    ?.let { listOf(it).encodeDish() }

/**
 * What a whole portion of [servingG] grams holds, in the form.
 *
 * Written per 100 g where the portion has a weight: on the portion basis the figures would stand
 * still while the weight above them was changed, and half a plate would be logged with the energy of
 * a whole one. A stated nought is written "0", or a repeated glass of water could not be saved.
 */
internal fun FoodState.withPortion(
    servingG: Double,
    calories: Double?,
    proteinG: Double?,
    fatG: Double?,
    carbsG: Double?,
    extra: Map<ExtraNutrient, Double?>,
): FoodState {
    fun typed(portion: Double): String = when {
        portion == 0.0 -> "0"
        servingG > 0.0 -> per100FromPortion(portion, servingG).asTypedInput()
        else -> portion.asTypedInput()
    }
    return copy(
        serving = servingG.asTypedInput(),
        basis = if (servingG > 0.0) MealBasis.PER_100G else MealBasis.PER_PORTION,
        protein = proteinG?.let(::typed).orEmpty(),
        fat = fatG?.let(::typed).orEmpty(),
        carbs = carbsG?.let(::typed).orEmpty(),
        reportedEnergy = calories?.let(::typed).orEmpty(),
        extra = buildMap { extra.forEach { (nutrient, value) -> value?.let { put(nutrient, typed(it)) } } },
    )
}

/** A kept food back in the form, at the portion it was kept at. */
internal fun FoodState.withFavorite(favorite: FavoriteFood): FoodState = withPortion(
    servingG = favorite.servingG,
    calories = favorite.calories,
    proteinG = favorite.proteinG,
    fatG = favorite.fatG,
    carbsG = favorite.carbsG,
    extra = mapOf(
        ExtraNutrient.FIBER to favorite.fiberG,
        ExtraNutrient.SUGAR to favorite.sugarG,
        ExtraNutrient.SATURATED_FAT to favorite.saturatedFatG,
        ExtraNutrient.SODIUM to favorite.sodiumMg,
        ExtraNutrient.CHOLESTEROL to favorite.cholesterolMg,
        ExtraNutrient.CAFFEINE to favorite.caffeineMg,
    ),
).copy(title = favorite.title, subtitle = favorite.subtitle)

/** A past meal in the form, at the portion it was eaten at. */
internal fun FoodState.withMeal(meal: JournalEntry): FoodState = withPortion(
    servingG = meal.servingG,
    calories = meal.calories,
    // A row cannot say whether a macro was nought or never typed, so its box is left empty.
    proteinG = meal.proteinG.takeIf { it > 0.0 },
    fatG = meal.fatG.takeIf { it > 0.0 },
    carbsG = meal.carbsG.takeIf { it > 0.0 },
    extra = mapOf(
        ExtraNutrient.FIBER to meal.fiberG,
        ExtraNutrient.SUGAR to meal.sugarG,
        ExtraNutrient.SATURATED_FAT to meal.saturatedFatG,
        ExtraNutrient.SODIUM to meal.sodiumMg,
        ExtraNutrient.CHOLESTEROL to meal.cholesterolMg,
        ExtraNutrient.CAFFEINE to meal.caffeineMg,
    ),
).copy(title = meal.title, subtitle = meal.subtitle)

/**
 * The second half of building a dish: what was picked, and how much of each.
 *
 * One fold per ingredient rather than one long form, because a dish of six products is six
 * portion controls and all six open at once is a wall. Shut, a row says the name and the weight,
 * which is the whole of what a person scanning the list wants; open, it is the same standard
 * portion controls the catalogue offers anywhere else — the packet's own portions as chips, the
 * fat contents it is sold at where there are several, and a step for everything in between.
 *
 * Two ways in and one page: a dish being assembled for the first time, and a dish opened again out
 * of "your dishes". The second is [alreadySaved] and is here to be weighed and logged: it already
 * has a name, and its products are the ones it was kept with.
 *
 * The dish is recomputed into the form's own [FoodState], [state], on every change rather than at
 * the end, so the button at the foot is the same button the ordinary food form ends with and saves
 * by exactly the same road.
 */
@Composable
@Suppress("LongParameterList")
internal fun DishBuilderPage(
    modifier: Modifier,
    state: FoodState,
    foods: List<TopFood>,
    /** What the dish is kept under, and empty until it is kept. */
    name: String,
    grams: Map<String, Double>,
    fats: Map<String, Double>,
    calories: Double,
    saveable: Boolean,
    note: String,
    onNote: (String) -> Unit,
    onGrams: (TopFood, Double) -> Unit,
    onFat: (TopFood, Double) -> Unit,
    onRemove: (TopFood) -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    alreadySaved: Boolean,
    /** Keeps the dish under the name typed and answers with the one it got. */
    onSaveDish: (String) -> String,
) {
    val locale = LocalLocale.current.platformLocale
    var open by rememberSaveable { mutableStateOf(foods.firstOrNull()?.id.orEmpty()) }
    FormPage(
        title = stringResource(R.string.dish_build_title),
        modifier = modifier,
        onBack = onBack,
        sub = name.ifBlank { stringResource(R.string.dish_build_chosen, foods.size) },
        scene = rememberMealScene(state),
        over = { HeroFigure(calories.wholeKcal(), stringResource(R.string.unit_kcal)) },
        foot = { FormButton(stringResource(R.string.food_add), enabled = saveable, onClick = onAdd) },
    ) {
        foods.forEach { food ->
            DishIngredient(
                food = food,
                grams = grams[food.id] ?: food.defaultPortion.grams,
                fatPercent = fats[food.id],
                expanded = open == food.id,
                locale = locale,
                onToggle = { open = if (open == food.id) "" else food.id },
                onGrams = { onGrams(food, it) },
                onFat = { onFat(food, it) },
                onRemove = { onRemove(food) },
            )
        }
        // The products it is being put together from are the page behind this one.
        if (!alreadySaved) {
            PwnRow(stringResource(R.string.photo_dish_add), icon = Icons.Outlined.Add, onClick = onBack)
        }
        PwnRow(
            stringResource(R.string.dish_build_total),
            sub = grams(foods.sumOf { grams[it.id] ?: it.defaultPortion.grams }),
            rule = false,
        ) {
            Text(
                stringResource(R.string.entry_energy, calories),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        // The name may say what no product in it does: "chicken with peanut sauce", built of chicken and rice.
        FoodAllergenLine(remember(name) { FoodAllergens.typed(name) })
        Spacer(Modifier.height(12.dp))
        if (!alreadySaved) {
            SaveDishField(onSaveDish)
            Spacer(Modifier.height(12.dp))
        }
        NoteField(note, onNote)
    }
}

/**
 * Keeping the recipe, not the reckoning.
 *
 * Logging a dish writes what it was worth; this writes what it was made of, under a name, so the
 * same plate can be had again without picking its products over one at a time. It starts as a
 * button and grows into a field the way a note does — a text box sitting open under a dish nobody
 * has decided to keep is a question asked too early.
 */
@Composable
private fun SaveDishField(onSave: (String) -> String) {
    var open by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }

    when {
        // Worded, as the kept packet's row is: the tick is drawn for the eye, and a screen reader
        // handed the name alone would never hear that anything had been kept.
        saved -> KeptLine(stringResource(R.string.dish_kept, name))

        open -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = name,
                onValueChange = { name = it.take(FOOD_NAME_MAX) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.dish_name_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = SheetFieldShape,
                colors = sheetFieldColors(),
            )
            FoodAllergenLine(remember(name) { FoodAllergens.typed(name) })
            FormButton(stringResource(R.string.common_save), enabled = name.isNotBlank(), tonal = true) {
                name = onSave(name.trim())
                saved = true
            }
        }

        else -> FormButton(stringResource(R.string.dish_save), tonal = true) { open = true }
    }
}

/** That a thing has been kept, in the place of the button that kept it. */
@Composable
private fun KeptLine(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = PwnGreen)
        Spacer(Modifier.width(8.dp))
        Text(text, color = PwnMuted, fontWeight = FontWeight.SemiBold)
    }
}

/** A dish somebody built, offered back to them: its name, and what it is made of. */
@Composable
private fun SavedDishRow(dish: SavedDish, onClick: () -> Unit, onDelete: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    var deleting by rememberSaveable(dish.key) { mutableStateOf(false) }
    if (deleting) {
        // A recipe put together by hand, and the bin stands beside the row that opens it.
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.delete_record_title)) },
            text = { Text(dish.name) },
            confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = {
                TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    val items = remember(dish.items) { dish.items.decodeDish() }
    FoodLine(
        title = dish.name,
        detail = items.joinToString(" · ") { it.food.name.localized(locale) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    ) {
        IconButton(
            onClick = { deleting = true },
            colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted),
        ) { Icon(Icons.Outlined.Delete, stringResource(R.string.common_delete), Modifier.size(20.dp)) }
    }
}

/**
 * One ingredient: shut it is a name and a weight, open it is the catalogue's own portion controls.
 *
 * The same two rails a single food gets on the edit form — the portions this product is sold in,
 * and the fat contents it is sold at where a shop sells several of one thing. There is deliberately
 * no third rail for how it was cooked: grilled chicken and boiled chicken are two catalogue rows
 * with two sets of figures, not one row with a switch, so the preparation is chosen by picking the
 * right row in the search this page was reached through.
 */
@Composable
@Suppress("LongParameterList")
private fun DishIngredient(
    food: TopFood,
    grams: Double,
    fatPercent: Double?,
    expanded: Boolean,
    locale: java.util.Locale,
    onToggle: () -> Unit,
    onGrams: (Double) -> Unit,
    onFat: (Double) -> Unit,
    onRemove: () -> Unit,
) {
    val weight = stringResource(R.string.dish_build_grams, grams.asWeightText(locale))
    FoodLine(
        title = food.name.localized(locale),
        detail = weight,
        // Named on the product it is in, so that the dish can be saved without it.
        allergens = if (grams > 0.0) food.allergens else emptySet(),
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onToggle)
            // The chevron shows whether the portion controls are open; the expand and
            // collapse actions let a screen reader say it too.
            .semantics {
                if (expanded) {
                    collapse {
                        onToggle()
                        true
                    }
                } else {
                    expand {
                        onToggle()
                        true
                    }
                }
            },
    ) {
        Icon(
            if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            contentDescription = null,
            tint = PwnMuted,
        )
    }
    if (expanded) {
        CatalogPortions(
            food = food,
            selectedGrams = grams,
            // Nothing picked is not nothing on the plate: the row's own fat content is
            // one of the steps, so the rail opens on where the product already stands
            // rather than blank.
            selectedFat = fatPercent ?: food.nutrition.fatG,
            onFat = onFat,
        ) { portion -> onGrams(portion.grams) }
        StepRow(
            title = stringResource(R.string.editor_portion_weight),
            figure = weight,
            onLess = { onGrams((grams - DISH_STEP_G).coerceAtLeast(0.0)) }.takeIf { grams > 0.0 },
            onMore = { onGrams(grams + DISH_STEP_G) },
        )
        PwnRow(stringResource(R.string.common_delete), icon = Icons.Outlined.Delete, onClick = onRemove) {}
    }
}

/** A mouthful rather than a gram: the chips above cover the weights anyone actually measures. */
private const val DISH_STEP_G = 10.0

/** Enough rows to scroll through without the page turning into the whole catalogue. */
private const val CATALOG_PAGE_RESULT_LIMIT = 60

/**
 * Deletes what a photograph left in the cache. The crop screen hands back a file:// URI of the cut
 * it wrote itself; the system camera writes [MEAL_PHOTO_FILE] behind a content:// one. A picked
 * gallery image is neither, and is not this app's to delete.
 */
internal fun clearFoodPhoto(context: Context, photo: Uri?) {
    photo?.takeIf { it.scheme == "file" }?.path?.let { File(it).delete() }
    File(sharedCacheDir(context), MEAL_PHOTO_FILE).delete()
}

/**
 * The packet's printed table, read and offered — a page of the flow, where the dish builder is,
 * rather than a window over it.
 *
 * Not an `AlertDialog`: a window is the wrong shape for the step a person spends the longest on
 * with a packet in one hand: it cannot be scrolled comfortably, it hides the page it interrupts,
 * and it has nowhere to put the two things print cannot know — the name on the front of the pack
 * and whether this product is worth keeping. Both live here: the name is typed once, and one
 * tap files the product beside the favourites, so the next packet of it is a row to pick rather
 * than a photograph to take.
 *
 * The reader runs the moment the page opens and thinks out loud while it climbs; a table that
 * would not read says so, and the arrow leads back to a closer shot. What it did read stands in
 * fields, not in a sentence: print read through a camera gets a digit wrong now and then, and the
 * figures kept beside the favourites are the ones on this page, so they are corrected here. That
 * holds for sugar, fibre and sodium too, each a field where the packet printed one
 * ([figuresShown]): without one they would be kept as read without being shown, and they are the rows a reader gets
 * wrong most often. What the fields hold, the chosen basis, the name and the reading itself outlive
 * a turn of the phone; the reader does not climb a second time.
 */
@Composable
internal fun ProductLabelPage(
    modifier: Modifier,
    photo: Uri,
    favorites: List<FavoriteFood>,
    onBack: () -> Unit,
    onKeep: (String, NutritionLabel) -> Unit,
    onContinue: (String, NutritionLabel) -> Unit,
) {
    val context = LocalContext.current
    // What the page holds is saved, not merely remembered: a phone turned over the packet rebuilds
    // the activity, and the corrections typed with the packet in the other hand would go with it.
    // The reading is saved with them ([savedReading]) — null until the reader has finished, and
    // then what it read, nothing for a table that would not read. Unsaved, it would be read again
    // behind the fields on every rebuild: seconds of climbing for an answer already given, and a
    // second pass that filled the fields again where the person had emptied every one.
    var keptReading by rememberSaveable(photo) { mutableStateOf<List<String>?>(null) }
    // null while the reader is still climbing; a parse that found nothing shows the retake advice.
    var reading by remember(photo) { mutableStateOf(keptReading?.let(::restoredReading)) }
    var working by remember(photo) { mutableStateOf(keptReading == null) }
    val steps = remember(photo) { mutableStateListOf<LabelStep>() }

    // Null until the person overrules the packet; then it is their answer, not the reader's.
    var perHundred by rememberSaveable(photo) { mutableStateOf<Boolean?>(null) }
    // The figures as the fields hold them: the reader's, until typed over. Held as typed, so a
    // half-typed "12." is still there on the next keystroke.
    val typed = rememberSaveable(photo, saver = LABEL_FIELDS_SAVER) { mutableStateMapOf<LabelFigure, String>() }
    // The energy the reader only guessed at stops being a guess once somebody has typed it.
    var energyTyped by rememberSaveable(photo) { mutableStateOf(false) }
    var name by rememberSaveable(photo) { mutableStateOf("") }
    var justKept by rememberSaveable(photo) { mutableStateOf(false) }

    LaunchedEffect(photo) {
        if (keptReading != null) return@LaunchedEffect
        reading = withContext(Dispatchers.Default) {
            runCatching { LabelReader.label(context, photo) { step -> steps += step } }
                // A page left mid-climb cancels the reader between rungs: that is no failure to log.
                .onFailure { if (it is CancellationException) throw it }
                .onFailure { Log.w("ProductLabel", "label reading failed", it) }
                .getOrDefault(NutritionLabel())
        }.takeIf { it.found }
        // Only into fields nobody holds yet: a page rebuilt while the reader was still climbing
        // reads again, and the reader finishing a second time must not type over the person.
        if (typed.isEmpty()) reading?.let { typed.putAll(it.figuresRead()) }
        keptReading = reading.savedReading()
        working = false
    }

    val read = reading
    val corrected = read?.typedOver(typed, energyTyped)
    // Emptied fields can leave nothing worth logging, and then there is nothing to go on with.
    val found = corrected?.takeIf { it.found }?.onChosenBasis(perHundred)
    val named = name.trim()
    // Kept just now, or kept some other day under this same name: either way, not offered again.
    val kept = justKept ||
        (named.isNotEmpty() && found != null && favorites.favoriteOf(found.toFavorite(named, "", 0L)) != null)

    FormPage(
        title = stringResource(R.string.product_label_title),
        modifier = modifier,
        onBack = onBack,
        scene = remember { LabelScene() },
        actions = {
            // What the page is for and what keeping does are read once, not under the fields on
            // every packet.
            HelpDot(stringResource(R.string.product_label_title)) {
                Text(stringResource(R.string.photo_label_hint))
                Text(stringResource(R.string.product_keep_hint))
            }
        },
        foot = {
            FormButton(stringResource(R.string.common_continue), enabled = found != null) {
                found?.let { onContinue(named, it) }
            }
        },
    ) {
        Spacer(Modifier.height(8.dp))
        when {
            working -> LabelReadingProgress(steps)

            // The outcome is announced when it replaces the reader's progress, which takes
            // seconds and may be waited out with the phone held at the packet.
            read == null -> Text(
                stringResource(R.string.photo_label_empty),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = PwnMuted,
            )

            else -> PhotoLabelFound(
                reading = read,
                typed = typed,
                onTyped = { figure, value ->
                    typed[figure] = value
                    if (figure == LabelFigure.ENERGY) energyTyped = true
                },
                approximate = corrected?.approximate == true,
                perHundred = perHundred,
                onBasis = { perHundred = it },
            )
        }
        if (read != null) {
            Spacer(Modifier.height(12.dp))
            FoodAllergenLine(remember(named) { FoodAllergens.typed(named) })
            TextField(
                value = name,
                onValueChange = {
                    name = it.take(FOOD_NAME_MAX)
                    // A new name is a new product; what was kept was the old one.
                    justKept = false
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.product_name_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = SheetFieldShape,
                colors = sheetFieldColors(),
            )
            Spacer(Modifier.height(12.dp))
            // One tap keeps the packet; kept, the line says so and asks nothing more.
            if (kept) {
                KeptLine(stringResource(R.string.product_kept))
            } else {
                FormButton(
                    stringResource(R.string.product_keep),
                    enabled = named.isNotEmpty() && found != null,
                    tonal = true,
                ) {
                    found?.let { onKeep(named, it) }
                    justKept = true
                }
            }
        }
    }
}

/**
 * The nutrition table read off the packet: printed figures beat classified pixels, and a figure
 * misread is typed over in place. The basis is the one thing a wrong guess quietly triples, so
 * where the packet gave something to choose between it is offered as a choice rather than
 * announced — and the choice can be taken back.
 */
@Composable
private fun PhotoLabelFound(
    reading: NutritionLabel,
    typed: Map<LabelFigure, String>,
    onTyped: (LabelFigure, String) -> Unit,
    approximate: Boolean,
    perHundred: Boolean?,
    onBasis: (Boolean) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val shown = reading.onChosenBasis(perHundred)
    val basis = shown.perServingG?.let { grams ->
        stringResource(R.string.photo_label_found_serving, grams.asWeightText(locale))
    } ?: stringResource(R.string.photo_label_found)
    Text(
        basis,
        // Announced as it appears in place of the reader's progress lines; the figures under it
        // are fields, and each says its own name and value when reached.
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.labelMedium,
        color = PwnMuted,
    )
    reading.figuresShown().chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            pair.forEach { figure ->
                val label = stringResource(figure.label)
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = PwnMuted)
                    MacroValue(
                        typed = typed[figure].orEmpty(),
                        onTyped = { onTyped(figure, it.decimalInput()) },
                        unit = stringResource(figure.unit),
                        description = label,
                    )
                }
            }
            // A last figure without a neighbour keeps to its half, under the column above it.
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    if (approximate) {
        Spacer(Modifier.height(2.dp))
        Text(
            stringResource(R.string.photo_label_approximate),
            style = MaterialTheme.typography.bodySmall,
            color = PwnWarn,
        )
    }
    reading.perServingG?.let { grams ->
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PwnFilterChip(
                selected = perHundred != true,
                onClick = { onBasis(false) },
                label = stringResource(R.string.photo_label_basis_serving, grams.asWeightText(locale)),
            )
            PwnFilterChip(
                selected = perHundred == true,
                onClick = { onBasis(true) },
                label = stringResource(R.string.photo_label_basis_hundred),
            )
        }
    }
}

/** The basis the person chose, when they chose one; otherwise the one the packet declared. */
private fun NutritionLabel.onChosenBasis(perHundred: Boolean?): NutritionLabel =
    if (perHundred == true) copy(perServingG = null) else this

/**
 * The reader thinking out loud.
 *
 * Seconds pass while a packet is turned four ways and read in three scripts, and a bare spinner
 * spends them saying nothing. These are the steps as they happen — where it is looking, how much
 * text came back, what parsed out of it, and the moment it gives up on the frame and goes closer.
 */
@Composable
private fun LabelReadingProgress(steps: List<LabelStep>) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.photo_label_working), color = PwnMuted)
    }
    Spacer(Modifier.height(8.dp))
    steps.takeLast(PROGRESS_LINES).forEach { step ->
        Text(
            step.spoken(),
            style = MaterialTheme.typography.bodySmall,
            color = PwnMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LabelStep.spoken(): String = when (this) {
    is LabelStep.Turning -> stringResource(R.string.photo_label_step_turn, degrees)

    is LabelStep.Read -> stringResource(R.string.photo_label_step_read, fragments)

    is LabelStep.Found -> stringResource(
        R.string.photo_label_step_found,
        reading.kcal?.asKcalText() ?: EMPTY_READING,
        listOfNotNull(reading.proteinG, reading.fatG, reading.carbsG).size,
    )

    LabelStep.Closer -> stringResource(R.string.photo_label_step_closer)

    LabelStep.Done -> stringResource(R.string.photo_label_step_done)
}

/** What a label prints instead of a figure it does not state. */
private const val EMPTY_READING = "—"

/**
 * The figures a packet is read for, each one a field on the label page. The energy and the three
 * macros always have theirs, read or not: a packet that printed one the reader missed is typed in.
 * The [printedOnly] three have a field where the reader found the row and none where it did not —
 * most packets print no fibre, and three empty fields would ask for figures nobody has.
 */
internal enum class LabelFigure(
    @StringRes val label: Int,
    @StringRes val unit: Int,
    val printedOnly: Boolean = false,
) {
    ENERGY(R.string.editor_calories, R.string.unit_kcal),
    PROTEIN(R.string.editor_protein, R.string.unit_grams),
    FAT(R.string.editor_fat, R.string.unit_grams),
    CARBS(R.string.editor_carbs, R.string.unit_grams),
    SUGAR(R.string.editor_sugar, R.string.unit_grams, printedOnly = true),
    FIBER(R.string.editor_fiber, R.string.unit_grams, printedOnly = true),
    SODIUM(R.string.editor_sodium, R.string.unit_milligrams, printedOnly = true),
    ;

    fun of(label: NutritionLabel): Double? = when (this) {
        ENERGY -> label.kcal
        PROTEIN -> label.proteinG
        FAT -> label.fatG
        CARBS -> label.carbsG
        SUGAR -> label.sugarG
        FIBER -> label.fiberG
        SODIUM -> label.sodiumMg
    }

    fun into(label: NutritionLabel, value: Double?): NutritionLabel = when (this) {
        ENERGY -> label.copy(kcal = value)
        PROTEIN -> label.copy(proteinG = value)
        FAT -> label.copy(fatG = value)
        CARBS -> label.copy(carbsG = value)
        SUGAR -> label.copy(sugarG = value)
        FIBER -> label.copy(fiberG = value)
        SODIUM -> label.copy(sodiumMg = value)
    }
}

/**
 * The fields the label page draws for this reading, in the order it draws them. Everything the
 * reading states is among them, so nothing is kept or sent on to the form that was not shown first.
 */
internal fun NutritionLabel.figuresShown(): List<LabelFigure> =
    LabelFigure.entries.filter { figure -> !figure.printedOnly || figure.of(this) != null }

/** What those fields open on: each figure the reader found, as its field writes it. */
internal fun NutritionLabel.figuresRead(): Map<LabelFigure, String> =
    LabelFigure.entries.mapNotNull { figure -> figure.of(this)?.let { figure to figure.written(it) } }.toMap()

/** As printed, to the two decimals the field takes: 1.25 g is not 1.3. Energy, often converted from kJ, keeps one. */
private fun LabelFigure.written(value: Double): String =
    if (this == LabelFigure.ENERGY) value.asWeightText() else value.asTypedInput().ifEmpty { "0" }

/**
 * The reading with the label page's fields in place of its figures: a field emptied is a figure the
 * packet does not state, and an energy line typed by somebody who looked is no longer a guess. Only
 * the fields the page draws are asked, so nothing reaches the result past them.
 */
internal fun NutritionLabel.typedOver(typed: Map<LabelFigure, String>, energyTyped: Boolean): NutritionLabel =
    figuresShown().fold(this) { label, figure -> figure.into(label, typed[figure]?.toDoubleOrNull()) }
        .copy(approximate = approximate && !energyTyped)

/**
 * The label page's fields across a rebuilt activity. A state map is nothing a saved state carries,
 * so the fields cross as a flat list: a figure's name, then what its field holds.
 */
private val LABEL_FIELDS_SAVER = listSaver<SnapshotStateMap<LabelFigure, String>, String>(
    save = { fields -> fields.savedFields() },
    restore = { saved -> mutableStateMapOf<LabelFigure, String>().apply { putAll(restoredFields(saved)) } },
)

internal fun Map<LabelFigure, String>.savedFields(): List<String> =
    flatMap { (figure, text) -> listOf(figure.name, text) }

/** The fields back out of [savedFields]; a name that is no figure of this build goes with its text. */
internal fun restoredFields(saved: List<String>): Map<LabelFigure, String> = saved.chunked(2)
    .mapNotNull { pair ->
        LabelFigure.entries.firstOrNull { it.name == pair[0] }?.let { figure -> figure to pair.getOrElse(1) { "" } }
    }
    .toMap()

/** A reading is ten cells of a saved state: its eight figures, then whether it is per 100 g and approximate. */
private const val SAVED_READING_CELLS = 10

/**
 * A finished reading as a saved state carries it: the figures in the class's own order, one the
 * packet did not print left empty, then the two flags. Of no reading — a table that would not read
 * — the empty list, which is still "finished" to the page that asks.
 */
internal fun NutritionLabel?.savedReading(): List<String> = this?.run {
    listOf(kcal, proteinG, fatG, carbsG, sugarG, fiberG, sodiumMg, perServingG).map { it?.toString().orEmpty() } +
        listOf(perHundred.toString(), approximate.toString())
}.orEmpty()

/** The reading back out of [savedReading]; null of the empty list a table that would not read left. */
internal fun restoredReading(saved: List<String>): NutritionLabel? {
    if (saved.size != SAVED_READING_CELLS) return null
    val figures = saved.map(String::toDoubleOrNull)
    return NutritionLabel(
        kcal = figures[0],
        proteinG = figures[1],
        fatG = figures[2],
        carbsG = figures[3],
        sugarG = figures[4],
        fiberG = figures[5],
        sodiumMg = figures[6],
        perServingG = figures[7],
        perHundred = saved[8].toBoolean(),
        approximate = saved[9].toBoolean(),
    )
}

/**
 * The catalogue's answer to [query], found off the main thread and a beat after the last keystroke.
 *
 * Walking the 5 000 rows in composition at every letter typed, scoring each with a Levenshtein
 * distance, would make a visibly janky list on a mid-range phone. The previous answer stays on screen
 * until the next one is ready, and an empty query — the page as it opens — is answered in
 * composition: the popular-first list costs nothing to take once the catalogue is loaded, which
 * the app's window sees to as it opens ([warmFoodCatalog]).
 */
@Composable
internal fun rememberFoodSearch(
    query: String,
    group: FoodCategory? = null,
    limit: Int,
    groups: Set<FoodCategory>? = null,
): List<TopFood> = rememberFoodSearchAnswer(query, group, limit, groups).orEmpty()

/**
 * [rememberFoodSearch], with null until the first answer, for a list that says when nothing was
 * found: a page restored with a query already typed, or a dialog opened on one, has no earlier answer
 * to keep on screen, and an empty list would say "nothing found" for the beat the search took.
 */
@Composable
internal fun rememberFoodSearchAnswer(
    query: String,
    group: FoodCategory? = null,
    limit: Int,
    groups: Set<FoodCategory>? = null,
): List<TopFood>? {
    val opening = remember { if (query.isBlank()) searchTopFoods(query, group, limit, groups) else null }
    val results by produceState(opening, query, group, limit, groups) {
        if (query.isNotBlank()) delay(FOOD_SEARCH_DEBOUNCE_MS)
        value = withContext(Dispatchers.Default) { searchTopFoods(query, group, limit, groups) }
    }
    return results
}

/** A beat after the last keystroke: a word is typed faster than this, and only its end is searched. */
private const val FOOD_SEARCH_DEBOUNCE_MS = 150L

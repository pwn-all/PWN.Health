package com.pwnall.health

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmokingRooms
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Wc
import androidx.compose.material.icons.outlined.WineBar
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Sleep is not a kind of its own — it is the sleep face of the measurement form — so a caller that
 * has a sleep-shaped door to open says "SLEEP" and lands on it.
 */
private fun String.asEditorKind() =
    if (this in setOf("SLEEP", "HEIGHT", "HEART_RATE", "GIRTH")) KIND_MEASUREMENT else this

/**
 * Which form the editor's form scroll belongs to, for [kind] at meal step [foodStep].
 *
 * One per kind, kept through every page opened over the form — except a meal's. The meal flow's
 * pages do not stand over the form, they replace it: whoever comes back to it from the hub, the
 * search or the label reader brings a food with them, and that is a new form. Held at the last
 * food's offset, the next food's form opened halfway down, its name, portion and catalogue matches
 * above the fold and Save next to the bottom fields — a portion that could be logged unseen. So
 * the key is another one for as long as the flow stands in for the form, and the form is back at
 * its top whenever the flow hands it a food. Every other kind ignores the meal step, which reads
 * HUB on every new entry whatever is being logged.
 */
internal fun formScrollKey(kind: String, foodStep: FoodStep): String =
    if (kind == KIND_EAT && foodStep != FoodStep.EDIT) "$kind/flow" else kind

/**
 * Whether a new entry's form holds a workout that leaving it would throw away: a session under way
 * or a plan changed ([draftChanged]), another exercise chosen, a note or a duration typed.
 *
 * Nothing of a session is written down before its Save, so every road off the form asks first, and
 * all of them on this one answer: back here, and in MainActivity the bottom bar's tabs and a route
 * from a widget or a notification — see [leavesWorkout].
 */
internal fun workoutInputAtStake(
    kind: String,
    draftChanged: Boolean,
    activityCode: String,
    note: String,
    duration: String,
): Boolean = kind == KIND_ACTIVITY &&
    (draftChanged || activityCode != ACTIVITY_CATALOG.first().code || note.isNotBlank() || duration.isNotBlank())

/** The one question every such road asks: [onConfirm] is the leaving itself, [onDismiss] staying. */
@Composable
internal fun WorkoutDiscardDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workout_discard_title)) },
        text = { Text(stringResource(R.string.workout_discard_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.workout_discard_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

// One early return per page this screen can show instead of the form: the food flow, the progress
// gallery and the workout summary each replace the whole editor rather than unfolding inside it.
@Suppress("ReturnCount")
@Composable
fun EntryEditorScreen(
    modifier: Modifier,
    profile: UserProfile,
    entryId: Long?,
    /** Skips the type chooser when a widget already said what is being added. */
    initialKind: String = "",
    initialDay: String? = null,
    /** Bound model arguments carried by the chat; applying them never saves a record. */
    initialJournal: String? = null,
    onSaved: () -> Unit,
    onTrack: (() -> Unit)? = null,
    /** The work timer's screen; no callback, no door. */
    onWork: (() -> Unit)? = null,
    onMood: (() -> Unit)? = null,
    onBreathing: (() -> Unit)? = null,
    onLabs: (() -> Unit)? = null,
    onAlcohol: (() -> Unit)? = null,
    onSmoking: (() -> Unit)? = null,
    onBathroom: (() -> Unit)? = null,
    onScreenTime: (() -> Unit)? = null,
    onPain: (() -> Unit)? = null,
    /** A chat for the day the hub was opened for: only an earlier day's, today's is the home screen's circle. */
    onSymptom: (() -> Unit)? = null,
    onIntimate: (() -> Unit)? = null,
    onCycle: (() -> Unit)? = null,
    onRoutines: (() -> Unit)? = null,
    /** Opens a record a chat's card names, over this editor; none, no Open. */
    onOpenRecord: ((ChatRecordRef) -> Unit)? = null,
    onJournal: ((ChatJournalEvent) -> Unit)? = null,
    onLabDocument: ((String) -> Unit)? = null,
    /**
     * Told whether leaving this form now would lose a workout — see [workoutInputAtStake]. The add
     * tab is left by roads that pass no handler of this screen, the bottom bar's tabs and a widget's
     * route, and whoever owns those has to ask first as back does here.
     */
    onWorkoutAtStake: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val scope = rememberCoroutineScope()
    val loadUnitFactor = if (profile.imperial) POUNDS_IN_A_KILOGRAM else 1.0
    val journalSeed = remember(entryId, initialJournal) {
        if (entryId == null) journalPrefill(initialJournal) else null
    }
    var journalApplied by rememberSaveable(entryId, initialJournal) { mutableStateOf(false) }
    var chatFoodsJson by rememberSaveable(entryId, initialJournal) {
        mutableStateOf(journalSeed?.prefillFoods().orEmpty().encodeChatFoods())
    }
    val chatFoods = remember(chatFoodsJson) { chatFoodsJson.decodeChatFoods() }
    fun updateChatFood(index: Int, update: (ChatFoodDraft) -> ChatFoodDraft) {
        chatFoodsJson = chatFoodsJson.decodeChatFoods().mapIndexed { at, item ->
            if (at == index) update(item) else item
        }.encodeChatFoods()
    }
    val reportedWorkout = journalSeed?.type == ChatJournalType.WORKOUT_LOG
    val journalActivity = remember(journalSeed, resources) {
        journalSeed?.prefillExercise(ACTIVITY_CATALOG.associate { it.code to resources.getString(it.titleRes) })
    }
    var journalActivityConfirmed by rememberSaveable(entryId, initialJournal) {
        mutableStateOf(journalActivity != null)
    }
    // Read off the seed rather than off the boxes the effect below fills: the session's plan is made
    // the first time it is drawn, which is before that effect has run.
    val chatPlannedSets = remember(journalSeed, loadUnitFactor) {
        journalSeed?.takeIf { it.type == ChatJournalType.WORKOUT_PLAN }?.let { seed ->
            chatPlan(
                sets = seed.prefillCount("SETS"),
                reps = seed.prefillCount("REPS"),
                load = seed.prefillQuantity("LOAD", "mass")?.let {
                    it / 1000 * loadUnitFactor
                }?.asTypedInput().orEmpty(),
            )
        }.orEmpty()
    }
    var original by remember { mutableStateOf<JournalEntry?>(null) }
    // Saving is a round trip through Room, and the button stays on screen for all of it: a second
    // tap on a new row inserts it twice, since id 0 upserts as an insert. Saved with the fields,
    // because a recreation brings those back: a phone turned between the tap and the way back
    // would return the form filled in and looking unsaved over a row already written, and the next Save
    // would write it again. The write itself cannot be lost to a recreation — commitSave starts it before
    // it returns — so the page that comes back with this set only has the way back left to take,
    // and takes it in the effect under commitSave instead of standing there with a dead button.
    var saving by rememberSaveable(entryId) { mutableStateOf(false) }
    var kind by rememberSaveable(entryId, initialKind) {
        mutableStateOf(if (entryId == null) initialKind.asEditorKind() else KIND_EAT)
    }
    var title by rememberSaveable(entryId) { mutableStateOf("") }
    var subtitle by rememberSaveable(entryId) { mutableStateOf("") }
    var serving by rememberSaveable(entryId) { mutableStateOf("") }
    var protein by rememberSaveable(entryId) { mutableStateOf("") }
    var fat by rememberSaveable(entryId) { mutableStateOf("") }
    var carbs by rememberSaveable(entryId) { mutableStateOf("") }
    var reportedEnergy by rememberSaveable(entryId) { mutableStateOf("") }
    // Per 100 g by default: that is what a packet prints.
    var basisPer100 by rememberSaveable(entryId) { mutableStateOf(true) }
    // One string per optional nutrient rather than a map, because rememberSaveable can carry a
    // String across a configuration change and cannot carry a Map<ExtraNutrient, String>.
    var fiber by rememberSaveable(entryId) { mutableStateOf("") }
    var sugar by rememberSaveable(entryId) { mutableStateOf("") }
    var saturatedFat by rememberSaveable(entryId) { mutableStateOf("") }
    var sodium by rememberSaveable(entryId) { mutableStateOf("") }
    var cholesterol by rememberSaveable(entryId) { mutableStateOf("") }
    var foodCaffeine by rememberSaveable(entryId) { mutableStateOf("") }
    var activityCode by rememberSaveable(entryId) { mutableStateOf(ACTIVITY_CATALOG.first().code) }
    var duration by rememberSaveable(entryId) { mutableStateOf("") }
    var sets by rememberSaveable(entryId) { mutableStateOf("") }
    var reps by rememberSaveable(entryId) { mutableStateOf("") }
    var load by rememberSaveable(entryId) { mutableStateOf("") }
    var note by rememberSaveable(entryId) { mutableStateOf("") }
    // The per-set breakdown a workout session produced, JSON-encoded the same way it will be
    // saved — empty until a session runs, or when re-editing a row that holds no sets.
    var workoutSetsJson by rememberSaveable(entryId) { mutableStateOf("") }
    var workoutDraftChanged by rememberSaveable(entryId) { mutableStateOf(false) }
    var confirmWorkoutDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmCorrectionLeave by rememberSaveable(entryId) { mutableStateOf(false) }
    // The pair's second exercise, for as long as the session lasts. Never restored from a saved
    // row: reopening one of the two rows a superset wrote gives back that exercise, not the pair —
    // the pairing was a way of doing the work, and the work is now two facts in the journal.
    var partnerCode by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // Saved, not merely remembered: a machine session ends on this screen, and a phone turned on
    // the handlebars must not come back to an empty form with the ride gone.
    var showActivitySummary by rememberSaveable(entryId) { mutableStateOf(false) }
    // The gallery is a page of this screen rather than a screen of its own, the way the summary and
    // the food flow are: it is reached from the weight form and returns to it.
    var showPhotoGallery by rememberSaveable(entryId) { mutableStateOf(false) }
    // So are the phone's own pulse measurement and everything measured before.
    var showPhonePulse by rememberSaveable(entryId) { mutableStateOf(false) }
    var showReadings by rememberSaveable(entryId) { mutableStateOf(false) }

    /** The kind of drink whose page stands over the hub, empty while none does. */
    var drinkPage by rememberSaveable(entryId) { mutableStateOf("") }
    // What a body-composition scale measured beside the weight. This screen has no field for it,
    // so without keeping it the figure the scale actually took would be dropped on save.
    var deviceBodyFatPercent by rememberSaveable(entryId) { mutableStateOf<Double?>(null) }
    // What a training machine reported, when one did. The energy is the console's own measurement
    // of work done and the payload is its raw frame; both are kept apart from the MET estimate the
    // form computes, so that neither silently stands in for the other.
    var machineKcal by rememberSaveable(entryId) { mutableStateOf<Int?>(null) }
    var machinePayload by rememberSaveable(entryId) { mutableStateOf("") }
    var machineEndedAt by rememberSaveable(entryId) { mutableLongStateOf(0L) }
    // When the session run on this form was ended: its summary can stand open for as long as a call lasts.
    var sessionEndedAt by rememberSaveable(entryId) { mutableLongStateOf(0L) }
    // Up here and not with the counter: the summary takes the counter off the page, and back from it the next
    // set is still one more.
    var phoneCounted by rememberSaveable(entryId, activityCode) { mutableStateOf(PhoneCounted()) }
    // A set being counted is in no box yet: only Stop puts it there, and Save waits for it.
    var phoneCounting by remember { mutableStateOf(false) }
    // A meal walks through four pages; correcting a saved one opens straight at the form, because
    // the hub's whole job is choosing a food and that choice has already been made.
    var foodStep by rememberSaveable(entryId) {
        mutableStateOf(if (entryId == null && chatFoods.isEmpty()) FoodStep.HUB else FoodStep.EDIT)
    }
    // The packet photograph the label page is reading, as a string because a Uri does not survive
    // the process dying behind the camera and the page has to come back to the same picture.
    var labelPhoto by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // The catalogue row a food came from, when it came from one: what a favourite is filed under,
    // and what the portion chips need to offer their weights.
    var foodCatalogId by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // [foodCatalogId] where only the meal's name pointed at that row: enough for portion chips, not for a favourite,
    // since a packet named "Kefir" is not the catalogue's kefir.
    var foodNamesake by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // What the meal will point at in the catalogue: the rows the form was filled from, as encodeDish
    // writes them, at the grams they were chosen at — scaled to the saved portion on the way out.
    // Null for a food typed in, read off a label, or renamed after it was picked.
    var foodPicked by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // Which door was opened at the hub. It routes nothing but the camera: the search page's scan
    // button photographs a plate or a printed table depending on what was said one page earlier.
    var foodKind by rememberSaveable(entryId) { mutableStateOf(FoodKind.MEAL) }
    var measurementMode by rememberSaveable(entryId) {
        mutableStateOf(if (initialKind in setOf("SLEEP", "HEIGHT", "HEART_RATE", "GIRTH")) initialKind else "WEIGHT")
    }
    var measuredWeightKg by rememberSaveable(entryId) { mutableDoubleStateOf(profile.weightKg) }
    var measuredHeightCm by rememberSaveable(entryId) { mutableIntStateOf(profile.heightCm) }
    var measuredHeartRateBpm by rememberSaveable(entryId) { mutableIntStateOf(72) }
    // A tape measure writes only what somebody actually held it against: a girth left alone is
    // absent from the payload rather than saved at whatever the ruler happened to open on. The
    // three open on a plain default and say "not measured" until moved; a wheel nobody touched
    // writes nothing.
    var measuredGirthCm by rememberSaveable(entryId, saver = GIRTH_SAVER) {
        mutableStateOf(emptyMap<Vital, Int>())
    }
    var touchedGirth by rememberSaveable(entryId, saver = GIRTH_TOUCHED_SAVER) {
        mutableStateOf(emptySet<Vital>())
    }
    var sleepStartMinute by rememberSaveable(entryId) { mutableIntStateOf(23 * 60) }
    var sleepEndMinute by rememberSaveable(entryId) { mutableIntStateOf(7 * 60) }
    var sleepStartLaterOffset by rememberSaveable(entryId) { mutableStateOf(false) }
    var sleepEndLaterOffset by rememberSaveable(entryId) { mutableStateOf(false) }
    var chatSleepDuration by rememberSaveable(entryId, initialJournal) {
        mutableStateOf(
            journalSeed?.takeIf { it.type == ChatJournalType.SLEEP_LOG }
                ?.prefillQuantity("DURATION", "duration")?.asInput().orEmpty(),
        )
    }
    var measurementSource by rememberSaveable(entryId) { mutableStateOf("MANUAL") }

    // The tab a device's reading was taken on: its source is that tab's figure's, and a row saved on
    // another tab is the person's own.
    var deviceSourceMode by rememberSaveable(entryId) { mutableStateOf<String?>(null) }
    // The option a one-tap row was logged with, empty when its kind offers no choice.
    var simpleValue by rememberSaveable(entryId) { mutableStateOf("") }
    // The fields above survive an Activity recreation; the effect below does not, and would run a
    // second time. It has to refetch `original` — that one is plain remember — but filling the form
    // again would write the stored row over an edit that was still being typed.
    var loadedId by rememberSaveable { mutableStateOf<Long?>(null) }

    val todayDate = rememberToday()
    // The zone a night's hours were read off the row in: another one by the time of the Save, after a flight,
    // would move a night whose dial nobody touched.
    val sleepZone = ZoneId.of(rememberSaveable(entryId) { ZoneId.systemDefault().id })
    val sleepEndDay = original?.sleepEndAt?.let { Instant.ofEpochMilli(it).atZone(sleepZone).toLocalDate() }
        ?: initialDay?.toLocalDateOrNull()
        ?: todayDate

    LaunchedEffect(entryId, initialJournal) {
        val seed = journalSeed ?: return@LaunchedEffect
        if (journalApplied) return@LaunchedEffect
        note = seed.prefillNote()
        if (chatFoods.isNotEmpty()) foodStep = FoodStep.EDIT
        if (reportedWorkout || seed.type == ChatJournalType.WORKOUT_PLAN) {
            activityCode = journalActivity ?: "STRENGTH"
            duration = seed.prefillQuantity("DURATION", "duration")?.asInput().orEmpty()
            sets = seed.prefillCount("SETS")?.toString().orEmpty()
            reps = seed.prefillCount("REPS")?.toString().orEmpty()
            load = seed.prefillQuantity("LOAD", "mass")?.let { it / 1000 * loadUnitFactor }?.asTypedInput().orEmpty()
        }
        if (seed.type == ChatJournalType.SLEEP_LOG) {
            val (start, end) = seed.prefillNight(sleepEndMinute)
            val night = chatNightSelection(
                start = start,
                end = end,
                // As Save reads the box under it, so the dial opens on a night Save will take.
                minutes = chatSleepDuration.number().toInt(),
                opensAt = sleepStartMinute to sleepEndMinute,
                endDay = sleepEndDay,
                zone = sleepZone,
            )
            sleepStartMinute = night.startMinute
            sleepEndMinute = night.endMinute
            sleepStartLaterOffset = night.offsets.startLater
            sleepEndLaterOffset = night.offsets.endLater
        }
        journalApplied = true
    }

    LaunchedEffect(entryId) {
        if (entryId == null) return@LaunchedEffect
        // Read before the query: a page that comes back with `saving` set is already being let go by
        // the effect under commitSave, and a second way back would leave the page underneath too.
        val leaving = saving
        val entry = dao.journalEntry(entryId)
        // Deleted behind the link that opened it — by a sync, on another screen. Left standing, the page
        // would be an empty meal under "Edit" with a Save that could never light, so it goes back instead.
        if (entry == null) {
            if (!leaving) onSaved()
            return@LaunchedEffect
        }
        original = entry
        if (loadedId == entryId) return@LaunchedEffect
        kind = entry.kind
        chatFoodsJson = if (entry.kind == KIND_EAT) {
            savedChatFoods(entry.measurementPayloadJson).encodeChatFoods()
        } else {
            emptyList<ChatFoodDraft>().encodeChatFoods()
        }
        title = entry.title
        subtitle = entry.subtitle
        foodPicked = entry.foodSource
        foodCatalogId = entry.foodSource?.decodeDish()?.singleOrNull()?.food?.id
        serving = entry.servingG.asTypedInput()
        // Stored figures are always for the portion. Reopening on the basis they were typed on puts
        // the cursor back where the person left it, so an edit is a correction rather than a retype.
        basisPer100 = entry.enteredPer100g
        fun typed(portionValue: Double): String = when {
            portionValue == 0.0 -> ""
            entry.enteredPer100g -> per100FromPortion(portionValue, entry.servingG).asTypedInput()
            else -> portionValue.asTypedInput()
        }
        protein = typed(entry.proteinG)
        fat = typed(entry.fatG)
        carbs = typed(entry.carbsG)
        // In a nullable extra 0.0 is a stated "none", not an unfilled field: it must reopen as the
        // "0" that was typed, or the next save would turn it into an unsaid null.
        fun typedExtra(portionValue: Double): String =
            if (portionValue == 0.0) "0" else typed(portionValue)
        // So is a meal's nought: one is only saved where it was stated ([mealSaveable]), and reopened
        // as an empty box it would be a glass of water whose Save would not light again.
        reportedEnergy = typedExtra(entry.calories)
        fiber = entry.fiberG?.let(::typedExtra).orEmpty()
        sugar = entry.sugarG?.let(::typedExtra).orEmpty()
        saturatedFat = entry.saturatedFatG?.let(::typedExtra).orEmpty()
        sodium = entry.sodiumMg?.let(::typedExtra).orEmpty()
        cholesterol = entry.cholesterolMg?.let(::typedExtra).orEmpty()
        foodCaffeine = entry.caffeineMg?.let(::typedExtra).orEmpty()
        activityCode = entry.activityCode ?: ACTIVITY_CATALOG.first().code
        duration = entry.durationMinutes?.asTypedInput().orEmpty()
        sets = entry.sets?.toString().orEmpty()
        reps = entry.reps?.toString().orEmpty()
        load = entry.loadKg?.let { (it * loadUnitFactor).asTypedInput() }.orEmpty()
        workoutSetsJson = entry.measurementPayloadJson
            .takeIf { entry.kind == KIND_ACTIVITY && it?.isMachinePayload() != true }
            .orEmpty()
        note = entry.note
        measurementMode = when {
            entry.measurementWeightKg != null && entry.measurementHeightCm != null -> "BOTH"
            entry.measurementHeightCm != null -> "HEIGHT"
            entry.measurementHeartRateBpm != null -> "HEART_RATE"
            entry.sleepStartAt != null && entry.sleepEndAt != null -> "SLEEP"
            entry.girthCm().isNotEmpty() -> "GIRTH"
            else -> "WEIGHT"
        }
        measuredGirthCm = entry.girthCm()
        measuredWeightKg = entry.measurementWeightKg ?: profile.weightKg
        measuredHeightCm = entry.measurementHeightCm ?: profile.heightCm
        measuredHeartRateBpm = entry.measurementHeartRateBpm ?: 72
        if (entry.sleepStartAt != null && entry.sleepEndAt != null) {
            val start = Instant.ofEpochMilli(entry.sleepStartAt).atZone(sleepZone)
            val end = Instant.ofEpochMilli(entry.sleepEndAt).atZone(sleepZone)
            sleepStartMinute = start.hour * 60 + start.minute
            sleepEndMinute = end.hour * 60 + end.minute
            sleepStartLaterOffset = start.isLaterOffsetAtOverlap()
            sleepEndLaterOffset = end.isLaterOffsetAtOverlap()
        }
        measurementSource = entry.measurementSource ?: "MANUAL"
        // A machine session is reopened with the console's own account of it intact. Without this
        // the payload would identify the row as a machine's while the energy silently reverted to the
        // MET estimate on the next Save.
        machinePayload = entry.measurementPayloadJson?.takeIf { it.isMachinePayload() }.orEmpty()
        // Only where the frame says the energy is the console's ([machineFrame]): a frame that reported
        // none holds the MET estimate, which the box would have offered as the console's own count.
        machineKcal = entry.consoleKcal()
        simpleValue = simpleValueOf(entry)
        loadedId = entryId
    }

    // firstOrNull, not first: imports write codes that are not in the catalogue — "HEALTH_CONNECT"
    // from a synced session, "BLUETOOTH_RSCS" and friends from a sensor, anything at all from a
    // restored backup — and opening one of those entries with first() would throw inside composition.
    val spec = ACTIVITY_CATALOG.firstOrNull { it.code == activityCode } ?: ACTIVITY_CATALOG.first()
    val partnerSpec = partnerCode?.let { code -> ACTIVITY_CATALOG.firstOrNull { it.code == code } }
    // The fallback is only there so the form has something to draw. It may not become the row: on
    // save such a session keeps the code, name, MET and energy it arrived with, until the exercise
    // picker is used to name a catalogue one — see [workoutRow].
    val specTitle = stringResource(spec.titleRes)
    // Home's own target for the day, what its movement has paid for included.
    val dailyBudgetKcal by remember(profile, todayDate, kind) {
        // Of a meal's form alone: every step moves it, and the other forms would be drawn again for nothing.
        if (kind == KIND_EAT) {
            combine(dao.journalOn(todayDate.toString()), dao.day(todayDate.toString())) { journal, walked ->
                energyDay(profile, journal, walked?.steps ?: 0L, todayDate).limitKcal
            }
        } else {
            flowOf(energyBudget(profile, todayDate).targetKcal)
        }
    }.collectAsStateWithLifecycle(energyBudget(profile, todayDate).targetKcal)
    val manualFood = FoodState(
        title = title,
        subtitle = subtitle,
        serving = serving,
        protein = protein,
        fat = fat,
        carbs = carbs,
        reportedEnergy = reportedEnergy,
        basis = if (basisPer100) MealBasis.PER_100G else MealBasis.PER_PORTION,
        extra = buildMap {
            if (fiber.isNotEmpty()) put(ExtraNutrient.FIBER, fiber)
            if (sugar.isNotEmpty()) put(ExtraNutrient.SUGAR, sugar)
            if (saturatedFat.isNotEmpty()) put(ExtraNutrient.SATURATED_FAT, saturatedFat)
            if (sodium.isNotEmpty()) put(ExtraNutrient.SODIUM, sodium)
            if (cholesterol.isNotEmpty()) put(ExtraNutrient.CHOLESTEROL, cholesterol)
            if (foodCaffeine.isNotEmpty()) put(ExtraNutrient.CAFFEINE, foodCaffeine)
        },
        dailyBudgetKcal = dailyBudgetKcal,
    )
    val food = if (chatFoods.isEmpty()) manualFood else chatFoods.combinedFood().copy(dailyBudgetKcal = dailyBudgetKcal)
    val onFood: (FoodState) -> Unit = { next ->
        // Choosing another meal through the normal flow replaces the chat's ingredient draft.
        chatFoodsJson = emptyList<ChatFoodDraft>().encodeChatFoods()
        title = next.title
        subtitle = next.subtitle
        serving = next.serving
        protein = next.protein
        fat = next.fat
        carbs = next.carbs
        reportedEnergy = next.reportedEnergy
        basisPer100 = next.basis.per100
        fiber = next.extra[ExtraNutrient.FIBER].orEmpty()
        sugar = next.extra[ExtraNutrient.SUGAR].orEmpty()
        saturatedFat = next.extra[ExtraNutrient.SATURATED_FAT].orEmpty()
        sodium = next.extra[ExtraNutrient.SODIUM].orEmpty()
        cholesterol = next.extra[ExtraNutrient.CHOLESTEROL].orEmpty()
        foodCaffeine = next.extra[ExtraNutrient.CAFFEINE].orEmpty()
    }
    // The body the workout was done in and its age that day, as the journal prices it from then on.
    val doneAt = original?.occurredAt
        ?: initialDay?.toLocalDateOrNull()?.atTime(LocalTime.MAX)?.atZone(sleepZone)?.toInstant()?.toEpochMilli()
    val doer = rememberBodyAt(profile, doneAt)
    val restingRate = doneAt?.let(doer::restingKcalPerHourAt) ?: doer.restingKcalPerHour()
    val workoutCalories = original?.takeIf { it.activityCode == activityCode }?.statedEnergy(duration.number())
        ?: netActivityCalories(
            loadedMet(spec.code, spec.met, doer.weightKg, load.number() / loadUnitFactor),
            restingRate,
            duration.number(),
        )

    // Whether the form was opened for a day that is not today, asked once: a session begun late on
    // a form opened for today by its date must not turn into typed fields at midnight.
    val anotherDay = rememberSaveable(entryId, initialDay) {
        initialDay != null && initialDay != LocalDate.now().toString()
    }
    // An imported session's row — a synced one, a sensor's, a backup's — whose code names nothing in
    // the catalogue. [spec] is then only a fallback, and the row gets a form drawn without it: its
    // own name and energy, and the minutes ([ImportedSessionFields]).
    val imported = original?.takeIf { kind == KIND_ACTIVITY && spec.code != activityCode }
    val typedWorkout = workoutTyped(
        // A ride taken from a machine is over as well: back from its summary the form keeps it, with a Save.
        reported = reportedWorkout || (entryId == null && machinePayload.isNotBlank()),
        counted = spec.countedForm(workoutSetsJson),
        anotherDay = entryId == null && anotherDay,
        saved = original,
        imported = imported != null,
    )

    /**
     * Whether this activity runs as a session rather than as a form to fill in.
     *
     * The camera exercises keep typed fields — they count for you, and there is nothing to
     * start — unless the row already holds its sets ([countedForm]). A workout that is already over
     * is typed too ([workoutTyped]). Everything else gets planned sets and a "Start workout", and
     * its own page ends there: what a session is worth is settled on the summary, not before it.
     */
    val sessionWorkout = kind == KIND_ACTIVITY && !spec.countedForm(workoutSetsJson) && !typedWorkout

    // Which of the three forms this row gets, decided once and read everywhere below.
    //
    // The measurement form is claimed only by rows it can actually express — see
    // [measurementFormShows]. Handing it a blood pressure would let one tap on Save replace a
    // 128/84 with the profile's weight and drop the reading, and the Health Connect sweep would
    // then delete the record that reading had written.
    val measurementForm = kind == KIND_MEASUREMENT && measurementFormShows(original)
    val simpleForm = kind.isNotEmpty() && kind != KIND_EAT && kind != KIND_ACTIVITY && !measurementForm
    // None for a row logged as none of them — a drink poured to a size of its own ([rechoosable]).
    val simpleChoices = simpleOptions(kind, profile.imperial).takeIf { rechoosable(original) }.orEmpty()
    // A one-tap row is rebuilt by the factory that wrote it, keeping only its id and its time;
    // [journalEntry] has no fields for it and would flatten it into an empty husk labelled with
    // its old kind. Null means this build cannot rebuild the row — a day string it cannot
    // parse, an option it does not know — and then Save stays dark instead of flattening it.
    val rebuiltSimple = original
        ?.takeIf { simpleForm }
        ?.let { rebuiltSimpleEntry(resources, it, simpleValue) }

    val nightMinutes = sleepDurationMinutes(
        sleepEndDay,
        sleepStartMinute,
        sleepEndMinute,
        sleepZone,
        SleepDialOffsets(sleepStartLaterOffset, sleepEndLaterOffset),
    )
    val valid = when {
        kind.isEmpty() -> false

        kind == KIND_EAT -> mealSaveable(food) && chatFoods.all { it.valid }

        // An imported session is judged by its minutes alone: the sets and the load the fallback
        // exercise would be asked for are not its own, and its form does not draw them.
        kind == KIND_ACTIVITY && imported != null -> workoutMinutesValid(duration.number())

        // Only a workout is judged by a duration, and not as the `else` branch: a breathing practice
        // or a planned session — both of which carry a duration and neither of which this screen can
        // show — would then arrive with Save lit up over a weight wheel.
        kind == KIND_ACTIVITY -> (!reportedWorkout || journalActivityConfirmed) &&
            workoutMinutesValid(duration.number()) &&
            (spec.input == ActivityInput.DURATION || (sets.intNumber() > 0 && reps.intNumber() > 0)) &&
            // Nor is a weight asked for a move the phone counts: a calf raise is one with or without it.
            (spec.input != ActivityInput.WEIGHTED_SETS || spec.bodyWeight || spec.counted || load.number() > 0)

        measurementForm -> measurementValid(
            mode = measurementMode,
            weightKg = measuredWeightKg,
            heightCm = measuredHeightCm,
            heartRateBpm = measuredHeartRateBpm,
            sleepMinutes = nightMinutes,
            chatSleepDuration = chatSleepDuration,
            // Moved on a new entry, or read off the row being corrected: its note can be changed
            // without the tape being taken out again.
            girthMeasured = measuredGirthCm.isNotEmpty(),
        )

        // A one-fact row is saveable exactly when there is a choice on it to have made, and the
        // factory that wrote it can put the row back together from that choice.
        else -> simpleValue.isNotEmpty() && rebuiltSimple != null
    }

    val eating = kind == KIND_EAT
    val foodLocale = LocalLocale.current.platformLocale

    // Read for a meal only: a weight or a workout would otherwise go through years of the diary to open.
    val favorites by remember(eating) { if (eating) dao.favoriteFoods() else flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val recentMeals by remember(eating) { if (eating) dao.recentMeals() else flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    // Of a meal the chat wrote, the foods stand behind the figures and say what it is; the row's own do not.
    val favoriteId = if (chatFoods.isEmpty()) {
        foodCatalogId.takeUnless { (foodPicked == null && it == foodNamesake) || namesDishOf(food.title, it) }
    } else {
        chatFoods.singleOrNull()?.catalogId
    }
    val favoriteKept = favorites.takeIf { it.isNotEmpty() }?.favoriteOf(food.toFavorite(favoriteId, foodPicked, 0L))
    val labelSource = stringResource(R.string.photo_label_source)
    // One camera for the whole flow, opened from whichever tile was tapped. Both recognisers write
    // into the same form, so both land here rather than inside a page that is about to go away.
    val foodCamera = rememberFoodPhotography(
        onDish = { dishTitle, dishSubtitle, items ->
            // One product the camera named is that catalogue row, as it is when the meal is opened again.
            foodCatalogId = items.singleOrNull()?.food?.id
            foodPicked = items.encodeDish()
            onFood(food.withPhotoDish(dishTitle, dishSubtitle, items))
            foodStep = FoodStep.EDIT
        },
        onLabelPhoto = { taken ->
            labelPhoto = taken.toString()
            foodStep = FoodStep.LABEL
        },
    )
    // Back off the label page returns to the products, and the photograph goes with it: it was an
    // input to the reader, and the reader is done with it.
    val leaveLabelPage: () -> Unit = {
        clearFoodPhoto(context, labelPhoto?.toUri())
        labelPhoto = null
        foodStep = FoodStep.SEARCH
    }
    // Which catalogue rows are going into the dish, how much of each, and — for a product a shop
    // sells at several fat contents — which of them. Ids rather than TopFood so the three survive
    // the process dying behind a camera; the rows are looked up again on the way out, which is a
    // map lookup over a value the app already holds.
    var dishPicks by rememberSaveable(entryId) { mutableStateOf(listOf<String>()) }
    var dishGrams by rememberSaveable(entryId) { mutableStateOf(mapOf<String, Double>()) }
    var dishFats by rememberSaveable(entryId) { mutableStateOf(mapOf<String, Double>()) }
    // Whether the page is showing a dish out of "your dishes" rather than one being put together.
    // It is already kept, so it is offered to be logged instead of asked for a name a second time.
    var dishSaved by rememberSaveable(entryId) { mutableStateOf(false) }
    // The name it is kept under, which is what the journal calls it; a dish with none takes its first product's.
    var dishName by rememberSaveable(entryId) { mutableStateOf("") }
    // A lambda and not TOP_FOODS_BY_ID::get: a bound reference takes its receiver where it is
    // written, so an editor with no dish in it — a weight, a mood — would load the catalogue to open.
    val dishFoods = remember(dishPicks) { dishPicks.mapNotNull { TOP_FOODS_BY_ID[it] } }
    val dishItems = dishFoods.map { DishItem(it, dishGrams[it.id] ?: it.defaultPortion.grams, dishFats[it.id]) }
    val dishSource = stringResource(R.string.dish_build_source)
    val savedDishes by remember(eating) { if (eating) dao.savedDishes() else flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(foodStep, dishItems, dishName) {
        if (foodStep == FoodStep.DISH && dishItems.isNotEmpty()) {
            // The pointer follows the figures: backing out of the builder leaves the dish's sums on
            // the form, and a single row picked before it must not be saved under them.
            foodPicked = dishItems.encodeDish()
            foodCatalogId = null
            val name = dishName.ifBlank { dishItems.first().food.name.localized(foodLocale) }
            onFood(food.withPhotoDish(name, dishSource, dishItems))
        }
    }

    var dishBuilding by rememberSaveable(entryId) { mutableStateOf(false) }
    // What the search page looks for, kept through a photograph that was taken from it and dropped.
    var foodQuery by rememberSaveable(entryId) { mutableStateOf("") }
    // A dish left behind is a dish forgotten. Every way out of the flow comes through here, because
    // the one thing nobody means by "Build a dish" is last time's products still ticked — and a
    // plate that has been logged is finished with, not a draft the next meal starts from.
    val clearDish: () -> Unit = {
        dishPicks = emptyList()
        dishGrams = emptyMap()
        dishFats = emptyMap()
        dishSaved = false
        dishName = ""
    }
    // Back off the builder returns to the products behind it, which is where an assembly came from
    // and where its ticks must still be waiting. A saved dish came from nowhere on that page, so it
    // is dropped on the way rather than left lying in the state.
    val leaveDishPage: () -> Unit = {
        if (!dishBuilding) clearDish()
        foodStep = FoodStep.SEARCH
    }
    // What a row that has been written does to its page. A new meal stays for another, on the
    // success page — a dish's products going with it, so the next dish starts from nothing — and
    // every other save takes the way back. Read off the page's own state rather than handed to the
    // save, so that a page brought back by a recreation can still do it.
    val leaveSaved: () -> Unit = {
        saving = false
        showActivitySummary = false
        if (eating && entryId == null) {
            if (foodStep == FoodStep.DISH) {
                clearDish()
                dishBuilding = false
            }
            foodStep = FoodStep.DONE
        } else {
            onSaved()
        }
    }
    // What a write that threw does to its page — a full disk, a key the Keystore will not give: the
    // page stays where it is, its Save lit again for another try, and says so ([writeThenMirror]).
    var saveFailed by rememberSaveable(entryId) { mutableStateOf(false) }
    val saveRefused: () -> Unit = {
        saving = false
        saveFailed = true
    }

    // Split out of the Save button so an activity's summary screen can call the same commit its
    // Done button stands in front of, rather than the button underneath it saving a second time.
    fun commitSave() {
        // `enabled` only takes effect at the next recomposition, so a bounced touch that lands in
        // the same frame still arrives here. Once, as the onboarding finish button guards itself:
        // a new row upserts from id 0 and inserts. And not before the row being corrected is here
        // to be corrected — see [savedRowLoaded].
        if (saving || !savedRowLoaded(entryId, original)) return
        saving = true
        val previous = original
        // One reading of the clock for the day and the time both: read twice, a Save on the stroke
        // of midnight would take the old day's date and the new day's 00:00, and the row would go a day back.
        val endedAt = when {
            machinePayload.isNotBlank() -> machineEndedAt
            workoutSetsJson.isNotBlank() -> sessionEndedAt
            else -> 0L
        }.takeIf { it > 0L }
        val moment = recordingMoment(
            kind,
            // A session begun on today's form and ended past midnight is filed by its end.
            chosenDay = initialDay?.let(LocalDate::parse)?.takeIf { anotherDay || endedAt == null },
            endedAt = endedAt,
            now = LocalDateTime.now(),
        )
        val entry = rebuiltSimple ?: EditorForm(
            kind = kind,
            note = note,
            food = food,
            chatFoods = chatFoods,
            foodPicked = foodPicked,
            activityCode = activityCode,
            spec = spec,
            specTitle = specTitle,
            typedWorkout = typedWorkout,
            duration = duration,
            sets = sets,
            reps = reps,
            load = load,
            loadUnitFactor = loadUnitFactor,
            workoutCalories = workoutCalories,
            restingKcalPerHour = restingRate,
            workoutSetsJson = workoutSetsJson,
            machineKcal = machineKcal,
            machinePayload = machinePayload,
            measurementMode = measurementMode,
            measurementTitle = resources.getString(measurementTitleRes(measurementMode)),
            weightKg = measuredWeightKg,
            heightCm = measuredHeightCm,
            heartRateBpm = measuredHeartRateBpm,
            sleepStartMinute = sleepStartMinute,
            sleepEndMinute = sleepEndMinute,
            sleepOffsets = SleepDialOffsets(sleepStartLaterOffset, sleepEndLaterOffset),
            girthCm = measuredGirthCm,
            touchedGirth = touchedGirth,
            measurementSource =
            measurementSource.takeIf { deviceSourceMode == null || deviceSourceMode == measurementMode }
                ?: "MANUAL",
            // A scale's body fat goes with its weight, onto a weight row and no other.
            bodyFatPercent = deviceBodyFatPercent.takeIf {
                kind == KIND_MEASUREMENT && (measurementMode == "WEIGHT" || measurementMode == "BOTH")
            },
        ).journalEntry(
            previous = previous,
            recordingDay = moment.toLocalDate(),
            now = moment.toLocalTime(),
            zone = if (kind == KIND_MEASUREMENT && measurementMode == "SLEEP") sleepZone else ZoneId.systemDefault(),
        )
        // A glass of plain water picked among the foods is a glass of water, or the day's litres would miss it.
        // One with something typed into it — caffeine, sugar — stays the meal that can hold it.
        val waterMl = plainWaterMl(foodPicked, food.servingG)
            .takeIf { eating && previous == null && chatFoods.isEmpty() && entry.isNothingButWater() }
        // A new session is a row per exercise it held — see [sessionRowsOf]; a correction is its one row.
        val sessionEntries = if (kind == KIND_ACTIVITY && previous == null) {
            entry.sessionRowsOf(
                plan = decodeSetsFromJson(workoutSetsJson, loadUnitFactor),
                spec = spec,
                partner = partnerSpec,
                loadUnitFactor = loadUnitFactor,
                bodyKg = doer.weightKg,
                restingKcalPerHour = restingRate,
                titleOf = { resources.getString(it.titleRes) },
            )
        } else if (waterMl != null) {
            listOf(
                waterEntry(resources, waterMl, entry.day)
                    .copy(occurredAt = entry.occurredAt, note = entry.note, sodiumMg = entry.sodiumMg),
            )
        } else {
            listOf(entry)
        }
        // This scope dies with the screen, and a back press or a tab change can close it a frame
        // after the tap. A save that is confirmed is written and mirrored all the same, and the
        // page is let go in between — see [writeThenMirror]. Undispatched, so that the write has
        // begun before this returns: a launch still queued when the scope dies never runs, and
        // `saving` would then come back saying a row was written that never was.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            writeThenMirror(
                page = scope,
                write = {
                    if (sessionEntries.size == 1) {
                        db.saveJournalEvent(sessionEntries.single())
                    } else {
                        db.saveJournalEvents(sessionEntries)
                    }
                },
                release = leaveSaved,
                // Mirror whatever was just written, whatever its kind. A corrected meal is a
                // NutritionRecord that is now wrong in Health Connect, and
                // leaving it wrong until the next daily sync means the correction was only half made.
                mirror = { writeLocalHealthIfAvailable(context, db) },
                failed = saveRefused,
            )
        }
    }

    // A page that opens with `saving` set was recreated between its Save, or its bin, and its way
    // back: turned, or left behind another page while the row was being written. The coroutine that
    // would have let the page go died with the page it belonged to, and the write went on without it:
    // this page waits for how the write ended ([editorWrite]). Written, it takes the way back; refused,
    // it stands with its fields and says so rather than closing as if the row had gone in.
    LaunchedEffect(Unit) {
        if (saving) {
            val ended = editorWrite.first { it != EditorWrite.RUNNING }
            if (ended == EditorWrite.REFUSED) saveRefused() else leaveSaved()
        }
    }
    // A dialog rather than the failure card the other pages use: Save is reached from the form, the
    // workout's summary and the dish page, each drawn below in a layout of its own, and a dialog is
    // the one thing that stands over all three.
    if (saveFailed) {
        AlertDialog(
            onDismissRequest = { saveFailed = false },
            title = { Text(stringResource(R.string.quick_log_not_saved)) },
            confirmButton = {
                TextButton(onClick = { saveFailed = false }) { Text(stringResource(R.string.common_close)) }
            },
        )
    }
    val workoutAtStake =
        entryId == null && workoutInputAtStake(kind, workoutDraftChanged, activityCode, note, duration)
    // Said again whenever the answer changes, and taken back when this screen goes: a form that is
    // no longer standing has nothing left to ask about. Above every early return below, so the
    // summary of a finished session, which is not saved yet either, is still spoken for.
    DisposableEffect(workoutAtStake) {
        onWorkoutAtStake?.invoke(workoutAtStake)
        onDispose { onWorkoutAtStake?.invoke(false) }
    }
    fun takeMachineResult(result: MachineResult) {
        // The machine counted the time and, where it could, the energy; both go in the same fields a
        // hand-logged session fills, so the summary that follows is the ordinary one and every
        // figure on it stays correctable.
        duration = result.minutes.asTypedInput()
        // A lift asks for sets a machine has none of, and no yoga is done on one: over those, the ride is filed as
        // what the machine is.
        if (spec.input != ActivityInput.DURATION || !result.mayBe(spec.code)) activityCode = result.activityCode
        partnerCode = null
        sets = ""
        reps = ""
        load = ""
        machineKcal = result.kcal
        machinePayload = result.payloadJson
        machineEndedAt = result.endedAt ?: 0L
        // The machine's account replaces any plan typed before it. Left in place, the plan would win the
        // payload column while the console won the energy, and the saved row could be read back as
        // neither.
        workoutSetsJson = ""
        // Taking the numbers again replaces the line rather than adding a second copy of it: it says
        // which machine this came from, and there is one.
        note = if (note.contains(result.note)) {
            note
        } else {
            listOf(note, result.note).filter(String::isNotBlank).joinToString(" · ")
        }
        showActivitySummary = true
    }
    // Not saved: a turn of the phone drops the question, and the machine, still on the line until the answer is
    // yes, is there to be asked again.
    var machineOverSession by remember { mutableStateOf<Pair<MachineResult, () -> Unit>?>(null) }
    machineOverSession?.let { (result, hangUp) ->
        WorkoutDiscardDialog(
            onDismiss = { machineOverSession = null },
            onConfirm = {
                machineOverSession = null
                hangUp()
                takeMachineResult(result)
            },
        )
    }
    if (confirmWorkoutDiscard) {
        WorkoutDiscardDialog(
            onDismiss = { confirmWorkoutDiscard = false },
            onConfirm = {
                confirmWorkoutDiscard = false
                workoutDraftChanged = false
                workoutSetsJson = ""
                partnerCode = null
                duration = ""
                sets = ""
                reps = ""
                load = ""
                note = ""
                // And the machine's result taken into it: the next ride is not the discarded one's.
                machineKcal = null
                machinePayload = ""
                kind = ""
            },
        )
    }
    // A saved workout has no Save of its own: a set put right on it is written by End and the
    // summary's Done, and until then it is in this page and nowhere else. So Back asks first rather
    // than leaving with it gone and nothing said, and so does the page's own arrow.
    val savedRow = original
    val correctionAtStake = savedRow != null && sessionWorkout && savedWorkoutCorrected(
        draftChanged = workoutDraftChanged,
        formSets = workoutSetsJson,
        rowSets = savedRow.measurementPayloadJson?.takeUnless { it.isMachinePayload() },
    )
    if (confirmCorrectionLeave) {
        WorkoutCorrectionLeaveDialog(
            timed = spec.input == ActivityInput.DURATION,
            onDismiss = { confirmCorrectionLeave = false },
            onConfirm = {
                confirmCorrectionLeave = false
                onSaved()
            },
        )
    }
    // Two scrolls, held up here above every page that stands in for the form, so that each of them
    // is still where it was left when the form comes back. The chooser keeps one of its own: going
    // into a form and back out of it lands on the card that was tapped, not at the top of the list.
    // A form gets a fresh one for every kind it is opened as, and for every food a meal's flow puts
    // into it — see [formScrollKey] — and keeps it through anything opened over it: the workout
    // summary, the gallery, the saved templates.
    //
    // Not an effect keyed on the kind sending a new kind to the top: such an effect also runs every
    // time the add tab is composed again, so back from Symptoms, from any page opened off the
    // chooser, the tab would be put back where it was left and then thrown to its top a frame later.
    val chooserScroll = rememberScrollState()
    val formScroll = rememberSaveable(formScrollKey(kind, foodStep), saver = ScrollState.Saver) { ScrollState(0) }
    // What back means at the step this editor stands on, and nothing where it means leaving the editor.
    // Inside a meal it walks the flow: search returns to the hub, the form to wherever it was opened
    // from, and the success page is done with, so it goes home. The type chooser is a step too, and a
    // new record goes back to it before the editor is left.
    val stepBack: (() -> Unit)? = when {
        eating && foodStep == FoodStep.DONE -> onSaved

        eating && foodStep == FoodStep.EDIT && entryId == null -> ({ foodStep = FoodStep.HUB })

        eating && foodStep == FoodStep.LABEL -> leaveLabelPage

        eating && foodStep == FoodStep.DISH -> leaveDishPage

        eating && foodStep == FoodStep.SEARCH && dishBuilding -> (
            {
                dishBuilding = false
                clearDish()
            }
            )

        eating && foodStep == FoodStep.SEARCH -> ({ foodStep = FoodStep.HUB })

        drinkPage.isNotEmpty() -> ({ drinkPage = "" })

        showReadings -> ({ showReadings = false })

        showPhonePulse -> ({ showPhonePulse = false })

        showPhotoGallery -> ({ showPhotoGallery = false })

        showActivitySummary -> ({ showActivitySummary = false })

        correctionAtStake -> ({ confirmCorrectionLeave = true })

        workoutAtStake -> ({ confirmWorkoutDiscard = true })

        entryId == null && kind.isNotEmpty() -> ({ kind = "" })

        else -> null
    }
    BackHandler(enabled = stepBack != null) { stepBack?.invoke() }
    // The arrow of every page below, and the close of the ones that stand as a sheet of their own. Such
    // a sheet answers the back gesture itself, so a step is taken here and never sent through the
    // dispatcher: it would come straight back to the same sheet, for ever.
    val pageBack = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val leavePage: () -> Unit = { stepBack?.invoke() ?: pageBack?.onBackPressed() }

    // A pain is painted on the body, not typed into this form, and its page stands in for the
    // editor. Gated on the loaded row rather than on [kind], which reads "EAT" until it loads.
    original?.takeIf { it.kind == KIND_PAIN }?.let { row ->
        PainEntryPage(modifier, profile, entry = row, onBack = leavePage, onDone = onSaved)
        return
    }
    // A symptom is told in a chat, which stands in for the editor in the same way, on the same loaded
    // row: read as it was said, or carried on when it is today's and was left unfinished. A journal row
    // its cards name opens in this editor's place; a course would open on the medicine tab, which this
    // editor is drawn over, so a course's card offers no Open here.
    original?.takeIf { it.kind == KIND_SYMPTOM }?.let { row ->
        SymptomChatScreen(
            modifier,
            profile,
            entry = row,
            onBack = leavePage,
            onDone = onSaved,
            onBreathing = onBreathing,
            onLabs = onLabs,
            onOpenRecord = onOpenRecord,
            onJournal = onJournal,
            onLabDocument = onLabDocument,
            opensCourses = false,
        )
        return
    }

    foodCamera.plate?.takeIf { eating }?.let { plate ->
        PwnSection(PwnGround.TEAL) { plate(modifier) }
        return
    }

    if (eating && foodStep != FoodStep.EDIT) {
        // The day this meal goes into, for the ring of what is left of it.
        val mealDay = initialDay.toLocalDateOrNull() ?: todayDate
        val dayJournal by remember(mealDay) { dao.journalOn(mealDay.toString()) }.collectAsStateWithLifecycle(null)
        val daySteps by remember(mealDay) { dao.day(mealDay.toString()) }.collectAsStateWithLifecycle(null)
        val budgetDay = remember(profile, dayJournal, daySteps, mealDay) {
            dayJournal?.let { foodDay(profile, it, daySteps?.steps ?: 0L, mealDay) }
        }
        val pickFavorite: (FavoriteFood) -> Unit = { favorite ->
            foodCatalogId = favorite.key.takeIf(TOP_FOODS_BY_ID::containsKey)
            foodNamesake = null
            foodPicked = favorite.foodSource()
            onFood(food.withFavorite(favorite))
            foodStep = FoodStep.EDIT
        }
        // The id the portion chips need is the one row the meal points at, or, for a meal with no pointer,
        // the row its name finds: the chip the person just tapped already proved it, since its picture
        // comes from exactly this lookup. A dish has neither: named after its first product, it would be
        // offered that product's portions. Nulling the id here would make the form disagree with the chip
        // that opened it, and offer "matches from the offline catalogue" for a food that had just
        // been chosen — three guesses at something already answered, sitting where the portion
        // chips belong. The numbers still come from the row, not the catalogue, so a portion
        // someone edited survives being repeated.
        val pickRecent: (JournalEntry) -> Unit = { meal ->
            // Not the chip's lookup, which only has to find a picture: the pointer is the meal's own,
            // or the row an older meal's name and figures still are, and the save scales it.
            val source = meal.foodSourceOrInferred()
            foodPicked = source
            foodNamesake = if (source == null) catalogPhraseMatch(meal.title)?.id else null
            foodCatalogId = foodNamesake ?: source?.decodeDish()?.singleOrNull()?.food?.id
            onFood(food.withMeal(meal))
            foodStep = FoodStep.EDIT
        }
        val foodPage: @Composable (Modifier, FoodStep) -> Unit = { pageBase, shown ->
            when (shown) {
                FoodStep.HUB -> FoodHubPage(
                    modifier = pageBase,
                    sub = otherDayText(initialDay),
                    day = budgetDay,
                    selected = food.takeIf { it.title.isNotBlank() },
                    favorites = favorites,
                    recent = recentMeals,
                    onBack = leavePage,
                    onKind = { chosen ->
                        foodKind = chosen
                        foodQuery = ""
                        foodStep = FoodStep.SEARCH
                    },
                    onPhoto = { chosen ->
                        foodKind = chosen
                        foodCamera.take(chosen)
                    },
                    onFavorite = pickFavorite,
                    onRecent = pickRecent,
                    onEditSelected = { foodStep = FoodStep.EDIT },
                    onClearSelected = {
                        onFood(food.cleared())
                        note = ""
                        foodCatalogId = null
                        foodPicked = null
                    },
                )

                FoodStep.SEARCH -> FoodSearchPage(
                    modifier = pageBase,
                    kind = foodKind,
                    query = foodQuery,
                    onQuery = { foodQuery = it },
                    onPhoto = foodCamera.take,
                    onBuildDish = { on ->
                        // Every build opens empty: what went into the last dish is not a suggestion
                        // about this one, and a tick left over from it is a wrong meal waiting to be
                        // logged by somebody who did not look.
                        clearDish()
                        dishBuilding = on
                    },
                    favorites = favorites,
                    recent = recentMeals,
                    onBack = leavePage,
                    onManual = { name ->
                        foodCatalogId = null
                        foodPicked = null
                        onFood(food.cleared().copy(title = name.take(FOOD_NAME_MAX)))
                        foodStep = FoodStep.EDIT
                    },
                    onPick = { picked ->
                        foodCatalogId = picked.id
                        foodPicked = listOf(DishItem(picked, picked.defaultPortion.grams)).encodeDish()
                        onFood(food.withCatalogFood(picked, picked.defaultPortion, foodLocale))
                        foodStep = FoodStep.EDIT
                    },
                    onFavorite = pickFavorite,
                    onRecent = pickRecent,
                    building = dishBuilding,
                    picked = dishPicks,
                    onToggle = { food ->
                        dishPicks = if (food.id in dishPicks) dishPicks - food.id else dishPicks + food.id
                    },
                    onContinue = { foodStep = FoodStep.DISH },
                    savedDishes = savedDishes,
                    onSavedDish = { dish ->
                        // Back exactly as it was kept: the same rows, the same weights, the same fat
                        // contents, on the page that built them — so it can be adjusted before it is
                        // logged rather than only accepted. Kept it already is, which is what the page
                        // is told, so it drops the block asking to save it again.
                        val items = dish.items.decodeDish()
                        dishPicks = items.map { it.food.id }
                        dishGrams = items.associate { it.food.id to it.grams }
                        dishFats = items.mapNotNull { item -> item.fatPercent?.let { item.food.id to it } }.toMap()
                        dishSaved = true
                        dishName = dish.name
                        foodStep = FoodStep.DISH
                    },
                    onDeleteDish = { dish ->
                        scope.launch { withContext(NonCancellable) { dao.deleteSavedDish(dish.key) } }
                    },
                )

                FoodStep.DISH -> DishBuilderPage(
                    modifier = pageBase,
                    state = food,
                    foods = dishFoods,
                    name = dishName,
                    grams = dishGrams,
                    fats = dishFats,
                    calories = dishItems.photoCalories(),
                    // The form catches up with the page a frame after a weight is changed: an Add tapped
                    // inside it would save the dish as it was, and one with no weight left is no meal.
                    saveable = foodPicked == dishItems.encodeDish() && mealSaveable(food),
                    note = note,
                    onNote = { note = it },
                    onGrams = { picked, grams -> dishGrams = dishGrams + (picked.id to grams) },
                    onFat = { picked, percent -> dishFats = dishFats + (picked.id to percent) },
                    onRemove = { picked ->
                        dishPicks = dishPicks - picked.id
                        if (dishPicks.isEmpty()) leaveDishPage()
                    },
                    onBack = leaveDishPage,
                    alreadySaved = dishSaved,
                    onSaveDish = { typed ->
                        val name = savedDishName(typed, dishItems, savedDishes)
                        val row = SavedDish(
                            key = savedDishKey(name),
                            name = name,
                            items = dishItems.encodeDish(),
                            createdAt = System.currentTimeMillis(),
                        )
                        dishName = name
                        scope.launch { withContext(NonCancellable) { dao.saveSavedDish(row) } }
                        name
                    },
                    onAdd = {
                        // The dish is one row in the journal, summed from its parts, and it is saved by
                        // the same road every other food takes — the state is already up to date,
                        // because every change on that page wrote it. Once it is written the assembly
                        // is over: the products go with it, so the next dish starts from nothing.
                        foodCatalogId = null
                        foodPicked = dishItems.encodeDish()
                        commitSave()
                    },
                )

                // The packet, read: the name is typed here, the product can be kept here, and the
                // figures go to the same form every other food ends in.
                FoodStep.LABEL -> ProductLabelPage(
                    modifier = pageBase,
                    photo = labelPhoto?.toUri() ?: Uri.EMPTY,
                    favorites = favorites,
                    onBack = leaveLabelPage,
                    onKeep = { name, reading ->
                        val row = reading.toFavorite(name, labelSource, System.currentTimeMillis())
                        scope.launch { withContext(NonCancellable) { dao.saveFavoriteFood(row) } }
                    },
                    onContinue = { name, reading ->
                        foodCatalogId = null
                        foodPicked = null
                        onFood(food.withLabel(labelSource, reading).copy(title = name.ifBlank { food.title }))
                        clearFoodPhoto(context, labelPhoto?.toUri())
                        labelPhoto = null
                        foodStep = FoodStep.EDIT
                    },
                )

                FoodStep.DONE -> FoodSuccessPage(
                    modifier = pageBase,
                    state = food,
                    onAddAnother = {
                        // A fresh sheet, not the last meal with its numbers still in it.
                        onFood(food.cleared())
                        note = ""
                        foodCatalogId = null
                        foodPicked = null
                        foodStep = FoodStep.HUB
                    },
                    onDone = onSaved,
                )

                FoodStep.EDIT -> Unit
            }
        }
        PwnSection(PwnGround.TEAL) {
            PwnSheetPage(onClose = leavePage, modifier = modifier) { foodPage(Modifier, foodStep) }
        }
        return
    }

    // Everything measured of this kind before: the line under the figure and the history page.
    val readings by remember(measurementForm, measurementMode) {
        if (measurementForm) dao.recentMeasurements(measurementMode, MEASUREMENT_READINGS) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    // Not before the row has loaded: the day is what a new photograph is filed under, and an
    // unloaded row would file it under today. The same guard the card downstairs carries.
    if (showPhotoGallery && savedRowLoaded(entryId, original)) {
        PwnSheetPage(onClose = leavePage, modifier = modifier) {
            ProgressPhotosScreen(
                modifier = Modifier,
                day = original?.day ?: initialDay ?: rememberToday().toString(),
                onBack = { showPhotoGallery = false },
            )
        }
        return
    }

    if (measurementForm && (showPhonePulse || showReadings)) {
        PwnSheetPage(onClose = leavePage, modifier = modifier) {
            if (showPhonePulse) {
                PulseMeasurePage(
                    bpm = measuredHeartRateBpm,
                    onBpm = {
                        measuredHeartRateBpm = it
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    onMeasured = {
                        measuredHeartRateBpm = it
                        measurementSource = "PHONE_SENSOR"
                        deviceSourceMode = measurementMode
                    },
                    onBack = { showPhonePulse = false },
                    onSave = ::commitSave.takeIf { valid && !saving && savedRowLoaded(entryId, original) },
                )
            } else {
                MeasurementHistoryPage(readings, measurementMode, profile.imperial, onBack = { showReadings = false })
            }
        }
        return
    }

    if (showActivitySummary) {
        PwnSheetPage(onClose = leavePage, modifier = modifier) {
            WorkoutSummaryScreen(
                modifier = Modifier,
                spec = spec,
                partner = partnerSpec,
                calories = machineKcal
                    ?.let { netConsoleCalories(it, restingRate, duration.number()) }
                    ?: decodeSetsFromJson(workoutSetsJson, loadUnitFactor)
                        // A file's session is timed as a whole, its sets not.
                        .takeIf {
                            it.isNotEmpty() && original?.cameFromAFile != true
                        }?.groupBy { it.exercise(spec, partnerSpec) }
                        ?.entries?.sumOf { (exercise, completed) ->
                            val whole = completed.aggregate()
                            netActivityCalories(
                                loadedMet(exercise.code, exercise.met, doer.weightKg, whole.load / loadUnitFactor),
                                restingRate,
                                whole.durationMinutes,
                            )
                        } ?: workoutCalories,
                duration = duration,
                sets = sets,
                reps = reps,
                load = load,
                loadUnitRes = if (profile.imperial) R.string.unit_lb else R.string.unit_kg,
                plannedSets = decodeSetsFromJson(workoutSetsJson, loadUnitFactor),
                note = note,
                onNote = { note = it },
                onDone = ::commitSave,
                onBack = { showActivitySummary = false },
                // A machine session has no planned sets to go back and correct, so its two figures are
                // typed here or nowhere.
                onDuration = if (machinePayload.isNotBlank()) {
                    { duration = it }
                } else {
                    null
                },
                machineKcal = machineKcal,
                onMachineKcal = { machineKcal = it },
                // Typing the machine's minutes away is allowed; saving nought minutes as a workout is
                // not, and Done is the same commit the form's own Save button is.
                doneEnabled = machinePayload.isBlank() || valid,
                wholeTimed = original?.cameFromAFile == true,
            )
        }
        return
    }

    if (kind.isEmpty() && drinkPage.isNotEmpty()) {
        val closeDrink = { drinkPage = "" }
        PwnSection(if (drinkPage == KIND_WATER) PwnGround.AZURE else PwnGround.COFFEE) {
            PwnSheetPage(onClose = closeDrink, modifier = modifier) {
                if (drinkPage == KIND_WATER) {
                    WaterPage(profile, initialDay, closeDrink)
                } else {
                    CaffeinePage(profile, initialDay, closeDrink)
                }
            }
        }
        return
    }

    if (kind.isEmpty()) {
        AddHub(
            modifier = modifier,
            day = initialDay,
            onMeal = { kind = KIND_EAT },
            // Today's workout is chosen and run on the workouts page; an earlier day's is written
            // here, since a session cannot be run in the past.
            onWorkout = {
                val today = initialDay == null || initialDay == LocalDate.now().toString()
                onRoutines?.takeIf { today }?.invoke() ?: run { kind = KIND_ACTIVITY }
            },
            onTrack = { onTrack?.invoke() },
            onMeasurement = {
                measurementMode = "WEIGHT"
                kind = KIND_MEASUREMENT
            },
            // Everything a widget records, so a phone with no widget can still record it. No callback, no
            // tile: a profile's age, say, is not offered a drink or a cigarette ([AgeGate]).
            quick = listOfNotNull(
                QuickAdd(PwnGround.AZURE, Icons.Outlined.WaterDrop, R.string.water_title) { drinkPage = KIND_WATER },
                QuickAdd(PwnGround.COFFEE, Icons.Outlined.LocalCafe, R.string.caffeine_title) {
                    drinkPage = KIND_CAFFEINE
                },
                onAlcohol?.let { QuickAdd(PwnGround.PLUM, Icons.Outlined.WineBar, R.string.alcohol_title, it) },
                onSmoking?.let { QuickAdd(PwnGround.SLATE, Icons.Outlined.SmokingRooms, R.string.smoking_title, it) },
                onMood?.let { QuickAdd(PwnGround.INDIGO, Icons.Outlined.Mood, R.string.add_mood, it) },
                onBreathing?.let { QuickAdd(PwnGround.INDIGO, Icons.Outlined.Air, R.string.add_breathing, it) },
                onPain?.let { QuickAdd(PwnGround.ROSE, PainIcon, R.string.pain_title, it) },
                onLabs?.let { QuickAdd(PwnGround.BLOOD, Icons.Outlined.Science, R.string.add_labs, it) },
                onCycle?.let { QuickAdd(PwnGround.ROSE, Icons.Outlined.CalendarMonth, R.string.cycle_title, it) },
                onBathroom?.let { QuickAdd(PwnGround.SLATE, Icons.Outlined.Wc, R.string.bathroom_title, it) },
                onScreenTime?.let {
                    QuickAdd(PwnGround.VIOLET, Icons.Outlined.Visibility, R.string.screen_time_title, it)
                },
                onWork?.let { QuickAdd(PwnGround.INDIGO, Icons.Outlined.Work, R.string.work_title, it) },
                onIntimate?.let { QuickAdd(PwnGround.PLUM, Icons.Outlined.FavoriteBorder, R.string.sexual_title, it) },
                onSymptom?.let { QuickAdd(PwnGround.VIOLET, SymptomIcon, R.string.symptom_chat_title, it) },
            ),
            scroll = chooserScroll,
        )
        return
    }

    val formTitle = stringResource(if (entryId != null) R.string.editor_edit_title else R.string.editor_new_title)
    val formDay =
        otherDayText(initialDay) ?: fullDayText((original?.day ?: initialDay).toLocalDateOrNull() ?: todayDate)
    // A row with nothing to choose has nothing to save, and a session ends in its summary: neither has a Save.
    val save: @Composable ColumnScope.() -> Unit = {
        FormButton(
            label = stringResource(
                when {
                    entryId != null -> R.string.editor_save_changes

                    // "Add food": the food screen is a thing you add, not a form you save.
                    eating -> R.string.food_add

                    else -> R.string.common_save
                },
            ),
            // Dark until the row being corrected has loaded: the fields come back from a recreation
            // before it does, and a Save in between would write the correction as a new row dated
            // today.
            enabled = valid && !saving && !phoneCounting && savedRowLoaded(entryId, original),
        ) {
            // A workout gets a finish screen between Save and the actual write; a meal gets one
            // after it — see leaveSaved — because "add another" needs the first row already
            // written. Every other kind commits the moment its button is tapped, and so does an
            // imported session: the finish screen is drawn with the form's exercise, which for such
            // a row is only the fallback.
            if (kind == KIND_ACTIVITY && imported == null) {
                showActivitySummary = true
            } else {
                commitSave()
            }
        }
    }
    val foot = save.takeIf { (!simpleForm || simpleChoices.isNotEmpty()) && !sessionWorkout }
    val form: @Composable (Modifier) -> Unit = { base ->
        when {
            eating -> PwnSection(PwnGround.TEAL) {
                FormPage(
                    title = stringResource(
                        if (entryId == null) R.string.editor_food_title else R.string.editor_edit_title,
                    ),
                    modifier = base,
                    sub = formDay,
                    onBack = leavePage,
                    scene = rememberMealScene(food),
                    over = { HeroFigure(food.portionCalories.wholeKcal(), stringResource(R.string.unit_kcal)) },
                    actions = {
                        FavoriteToggle(favoriteKept != null, enabled = food.title.isNotBlank()) {
                            scope.launch {
                                // Not cut off by leaving the form: the star was tapped, so the row changes.
                                withContext(NonCancellable) {
                                    if (favoriteKept != null) {
                                        dao.deleteFavoriteFood(favoriteKept.key)
                                    } else {
                                        val now = System.currentTimeMillis()
                                        val source =
                                            if (chatFoods.isEmpty()) foodPicked else chatFoods.combinedFoodSource()
                                        dao.saveFavoriteFood(food.toFavorite(favoriteId, source, now))
                                    }
                                }
                            }
                        }
                    },
                    scroll = formScroll,
                    foot = foot,
                ) {
                    if (chatFoods.isEmpty()) {
                        FoodFields(
                            state = food,
                            catalogId = foodCatalogId,
                            onState = onFood,
                            onCatalogPick = { item ->
                                foodCatalogId = item?.food?.id
                                foodPicked = item?.let { listOf(it).encodeDish() }
                            },
                        )
                        // What the catalogue rows behind the meal usually contain, here as on the search
                        // row it may have been picked from: a plate the camera recognised and a dish put
                        // together never passed one, and without this would be logged with no reminder at all.
                        val pickedAllergens = remember(foodPicked, food.title, food.subtitle) {
                            // By the words as well: a product typed by hand or read off a label has no row behind it.
                            foodPicked?.decodeDish().orEmpty().flatMap { it.food.allergens }.toSet() +
                                FoodAllergens.typed(food.title, food.subtitle)
                        }
                        if (pickedAllergens.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            FoodAllergenLine(pickedAllergens)
                        }
                    } else {
                        chatFoods.forEachIndexed { index, item ->
                            if (index > 0) {
                                Spacer(Modifier.height(20.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(20.dp))
                            }
                            FoodFields(
                                state = item.state,
                                catalogId = item.catalogId,
                                preserveServing = true,
                                onState = { state -> updateChatFood(index) { it.copy(state = state) } },
                                onCatalogPick = { picked ->
                                    updateChatFood(index) {
                                        it.copy(catalogId = picked?.food?.id, fatPercent = picked?.fatPercent)
                                    }
                                },
                            )
                            val itemAllergens = remember(item.catalogId, item.state.title, item.state.subtitle) {
                                TOP_FOODS_BY_ID[item.catalogId]?.let(FoodAllergens::of).orEmpty() +
                                    FoodAllergens.typed(item.state.title, item.state.subtitle)
                            }
                            if (itemAllergens.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                FoodAllergenLine(itemAllergens)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    NoteField(note, { note = it })
                }
            }

            measurementForm -> PwnSection(measurementGround(measurementMode)) {
                MeasurementForm(
                    modifier = base,
                    title = formTitle,
                    sub = formDay,
                    mode = measurementMode,
                    figures = MeasuredFigures(
                        weightKg = measuredWeightKg,
                        heightCm = measuredHeightCm,
                        heartRateBpm = measuredHeartRateBpm,
                        girthCm = measuredGirthCm,
                        sleepStartMinute = sleepStartMinute,
                        sleepEndMinute = sleepEndMinute,
                        sleepMinutes = nightMinutes,
                    ),
                    readings = readings,
                    source =
                    measurementSource.takeIf { deviceSourceMode == null || deviceSourceMode == measurementMode }
                        ?: "MANUAL",
                    imperial = profile.imperial,
                    scroll = formScroll,
                    onBack = leavePage,
                    onMode = if (measurementTabsOffered(entryId)) {
                        { measurementMode = it }
                    } else {
                        null
                    },
                    onWeightKg = {
                        measuredWeightKg = it
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                        // The scale's body fat was of the weight it took, not of one set by hand.
                        deviceBodyFatPercent = null
                    },
                    onHeightCm = {
                        measuredHeightCm = it
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    onHeartRateBpm = {
                        measuredHeartRateBpm = it
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    // The length a chat said follows the dial once the dial is moved: the two are one
                    // night, and Save stays dark while they disagree, with nothing to say why.
                    onSleepStartMinute = {
                        sleepStartMinute = it
                        sleepStartLaterOffset = false
                        if (chatSleepDuration.isNotBlank()) {
                            chatSleepDuration = sleepDurationMinutes(
                                sleepEndDay,
                                it,
                                sleepEndMinute,
                                sleepZone,
                                SleepDialOffsets(startLater = false, endLater = sleepEndLaterOffset),
                            ).toString()
                        }
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    onSleepEndMinute = {
                        sleepEndMinute = it
                        sleepEndLaterOffset = false
                        if (chatSleepDuration.isNotBlank()) {
                            chatSleepDuration = sleepDurationMinutes(
                                sleepEndDay,
                                sleepStartMinute,
                                it,
                                sleepZone,
                                SleepDialOffsets(startLater = sleepStartLaterOffset, endLater = false),
                            ).toString()
                        }
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    onGirthCm = { vital, cm ->
                        measuredGirthCm = measuredGirthCm + (vital to cm)
                        touchedGirth = touchedGirth + vital
                        measurementSource = "MANUAL"
                        deviceSourceMode = measurementMode
                    },
                    onReading = { taken ->
                        taken.weightKg?.let { measuredWeightKg = it }
                        taken.heightCm?.let { measuredHeightCm = it }
                        taken.heartRateBpm?.let { measuredHeartRateBpm = it }
                        // A weighing taken again brings its own body fat, or none: never the last one's.
                        if (taken.weightKg != null) deviceBodyFatPercent = taken.bodyFatPercent
                        measurementSource = taken.source
                        deviceSourceMode = measurementMode
                    },
                    // The scale says how much; a photograph says where. Only with a weight — a pulse
                    // or a night's sleep has no picture worth keeping — and keyed by the row's day, so
                    // an old weigh-in reopened shows the pictures of its own day, not today's. Not
                    // before that row has loaded: a camera result redelivered after process death
                    // would otherwise file the picture under today.
                    onPhotos = { showPhotoGallery = true }.takeIf {
                        (measurementMode == "WEIGHT" || measurementMode == "BOTH") && savedRowLoaded(entryId, original)
                    },
                    onPhonePulse = { showPhonePulse = true },
                    onHistory = { showReadings = true },
                    foot = save,
                    lead = {
                        if (measurementMode == "SLEEP" && chatSleepDuration.isNotBlank()) {
                            NumberField(
                                chatSleepDuration,
                                { chatSleepDuration = it.decimalInput() },
                                stringResource(R.string.sleep_duration_label),
                                stringResource(R.string.unit_minutes),
                                decimal = true,
                            )
                            // Save takes a night only when this number and the dial agree, and while they
                            // do not it would stay dark with nothing to say why, so this line says what the
                            // dial shows: a chat that named both times and a length that contradicts them,
                            // or a number typed over.
                            sleepLengthMismatch(nightMinutes, chatSleepDuration)?.let { dialMinutes ->
                                Text(
                                    stringResource(R.string.sleep_duration_mismatch, dialMinutes.toString()),
                                    color = PwnWarn,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    },
                    note = { NoteField(note, { note = it }) },
                )
            }

            kind == KIND_ACTIVITY -> PwnSection(PwnGround.CORAL) {
                // Whether the equipment list is up. What it opens stands under the name, in this form's
                // own scroll, so choosing a bike never takes the person off the exercise they were logging.
                var machineOpen by rememberSaveable { mutableStateOf(false) }
                var howTo by rememberSaveable { mutableStateOf(false) }
                // What the exercise works stands on the field, and once there is energy to name, the energy.
                val energy = (
                    imported?.let { it.energyOver(it.copy(durationMinutes = duration.toDoubleOrNull())) }
                        ?: machineKcal?.toDouble()
                        ?: workoutCalories
                    ).wholeKcal()
                val letters = rememberLetters(energy)
                val dumbbell = remember { IconScene(Icons.Outlined.FitnessCenter) }
                val body = muscleScene(spec.muscles, profile.sex).takeIf {
                    imported == null && spec.muscles.isNotEmpty()
                }
                FormPage(
                    title = formTitle,
                    modifier = base,
                    sub = formDay,
                    onBack = leavePage,
                    scene = if (sessionWorkout || energy == "0") body ?: dumbbell else letters,
                    share = ENERGY_SHARE,
                    actions = {
                        if (imported == null) {
                            IconButton(onClick = { machineOpen = true }) {
                                Icon(Icons.Outlined.Bluetooth, stringResource(R.string.machine_connect))
                            }
                            val fold = {
                                howTo = !howTo
                                // It opens at the head of the form, which may have been scrolled past.
                                if (howTo) scope.launch { formScroll.animateScrollTo(0) }
                                Unit
                            }
                            IconButton(onClick = fold, Modifier.foldSemantics(howTo, fold)) {
                                Icon(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(R.string.workout_how_to))
                            }
                        }
                    },
                    scroll = formScroll,
                    foot = foot,
                ) {
                    if (imported != null) {
                        ImportedSessionFields(
                            session = imported,
                            fallback = spec,
                            duration = duration,
                            onDuration = { duration = it.decimalInput() },
                            onSpec = {
                                activityCode = it.code
                                // The console's frame, where the session came with one, was about the
                                // session it came with, not about an exercise that machine is not for.
                                if (!frameMayBe(machinePayload, it.code)) {
                                    machineKcal = null
                                    machinePayload = ""
                                }
                            },
                        )
                    } else {
                        ActivityFields(
                            spec = spec,
                            reported = typedWorkout,
                            duration = duration,
                            sets = sets,
                            reps = reps,
                            load = load,
                            calories = workoutCalories,
                            // The console's own energy, where the row holds one: Save writes it rather
                            // than the estimate ([workoutRow]), so the form shows it and lets it be typed.
                            machineKcal = machineKcal,
                            onMachineKcal = { kcal: Int? -> machineKcal = kcal }.takeIf { machinePayload.isNotBlank() },
                            loadUnitRes = if (profile.imperial) {
                                R.string.unit_lb
                            } else {
                                R.string.unit_kg
                            },
                            loadUnitFactor = loadUnitFactor,
                            workoutSetsJson = workoutSetsJson,
                            plannedFromChat = chatPlannedSets,
                            phoneCounted = phoneCounted,
                            onPhoneCounted = { phoneCounted = it },
                            onPhoneCounting = { phoneCounting = it },
                            draftChanged = workoutDraftChanged,
                            partner = partnerSpec,
                            onSpec = {
                                activityCode = it.code
                                journalActivityConfirmed = true
                                // The machine's numbers are about what may be done on it: a run put right to a
                                // walk keeps them, and yoga leaves them describing nothing.
                                if (!frameMayBe(machinePayload, it.code)) {
                                    machineKcal = null
                                    machinePayload = ""
                                }
                            },
                            onPartner = { partnerCode = it?.code },
                            onDuration = { duration = it.decimalInput() },
                            onSets = { sets = it.digitsOnly() },
                            onReps = { reps = it.digitsOnly() },
                            onLoad = { load = it.decimalInput() },
                            onDraftChanged = { workoutDraftChanged = it },
                            allowAdditionalExercises = entryId == null,
                            // Only on a new workout: a saved one is corrected here, and a template would
                            // start a different session on top of it.
                            onTemplates = onRoutines.takeIf { entryId == null },
                            onWorkoutFinished = { finished ->
                                // The flat columns on this row describe this row's exercise. The pair's
                                // other half is a row of its own, built from the sets flagged `second`, and
                                // the payload keeps the whole interleaved plan so the summary can read the
                                // round back in the order it happened.
                                val agg = finished.filter {
                                    it.exercise(spec, partnerSpec).code == spec.code
                                }.aggregate()
                                val whole = agg.durationMinutes + (original?.untimedMinutes() ?: 0.0)
                                duration = (whole.takeIf { it > 0.0 } ?: agg.durationMinutes).asTypedInput()
                                sets = agg.sets.takeIf { it > 0 }?.toString().orEmpty()
                                reps = agg.reps.takeIf { it > 0 }?.toString().orEmpty()
                                // Already in the box's own units — see WorkoutAggregate.load. Converting
                                // here and dividing again in commitSave would store 100 lb as 100 kg.
                                load = agg.load.asTypedInput()
                                // The payload, unlike the box above, stores kilograms.
                                // Ended once more after a figure was put right, it was over when it was over.
                                val before = decodeSetsFromJson(workoutSetsJson).count { it.completed }
                                if (finished.count { it.completed } > before) {
                                    sessionEndedAt = System.currentTimeMillis()
                                }
                                workoutSetsJson =
                                    finishedSetsJson(finished, original?.measurementPayloadJson, loadUnitFactor)
                                // Ending the workout is the end of the workout: it goes straight
                                // from the rest to the summary, rather than dropping back onto a form whose
                                // every field this session has just filled in.
                                // The sets just run are this session's own account of it. A machine's
                                // figures from earlier in the same form would otherwise be saved over
                                // them — its energy instead of the sets' MET estimate, its frame instead
                                // of the plan.
                                machineKcal = null
                                machinePayload = ""
                                if (agg.sets > 0) showActivitySummary = true
                            },
                            imperial = profile.imperial,
                            onMachineResult = { result, hangUp ->
                                if (machineReplacesSession(workoutDraftChanged, workoutSetsJson)) {
                                    machineOverSession = result to hangUp
                                } else {
                                    hangUp()
                                    takeMachineResult(result)
                                }
                            },
                            entryId = entryId,
                            machineOpen = machineOpen,
                            onMachineOpen = { machineOpen = it },
                            howTo = howTo,
                        )
                    }
                    if (!sessionWorkout) {
                        Spacer(Modifier.height(12.dp))
                        NoteField(note, { note = it })
                    }
                }
            }

            // No note on a one-tap row: there was never a field to type one in, and for a mood the
            // note column holds the word for the face, so offering it here would invite a person to
            // overwrite the label with a thought.
            else -> FormPage(
                title = formTitle,
                modifier = base,
                sub = formDay,
                onBack = leavePage,
                actions = {
                    // Only the one-tap kinds: every other form saves into a row the person can still
                    // reach from the day's list, and its deletion lives there.
                    original?.let { entry ->
                        IconButton(
                            onClick = {
                                // As with Save, its flag included: this scope dies with the screen, and
                                // a deletion the person confirmed may not be half applied. A second tap
                                // on the bin would take the way back twice, out of the page underneath as
                                // well; and a phone turned over the deletion would bring the page back
                                // standing over a row that was gone, with nothing on it to press.
                                if (!saving) {
                                    saving = true
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        writeThenMirror(
                                            page = scope,
                                            write = { db.deleteJournalEvent(entry.id) },
                                            release = leaveSaved,
                                            mirror = { writeLocalHealthIfAvailable(context, db) },
                                            failed = saveRefused,
                                        )
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Outlined.Delete, stringResource(R.string.common_delete))
                        }
                    }
                },
                scroll = formScroll,
                foot = foot,
            ) {
                if (simpleChoices.isNotEmpty()) {
                    SimpleEntryFields(simpleChoices, simpleValue) { simpleValue = it }
                } else {
                    ReadOnlyEntryCard(original, profile.imperial)
                }
            }
        }
    }
    // A new entry's form is a page opened from the chooser; a saved row's editor is one already.
    if (entryId == null) PwnSheetPage(onClose = leavePage, modifier = modifier) { form(Modifier) } else form(modifier)
}

/**
 * A confirmed save or deletion in the order its page needs: [write], then [release] if [page] is
 * still standing, then [mirror].
 *
 * The release comes before the mirror. The mirror queues for the lock a whole Health Connect
 * exchange holds, so with the mirror first, while an exchange ran the row would be in Room and the
 * form would stay up with a dead button until the exchange ended; a phone turned in that wait would
 * bring the form back looking unsaved, and a second Save would insert the row again. And the
 * release, which navigates back, would run whenever the wait ended, over whichever page was up by
 * then.
 *
 * One block that cannot be cancelled, because [page] dies with its screen: a confirmed write that
 * is dropped loses the entry, and dropping only the mirror leaves the journal and Health Connect
 * disagreeing until the next full sync. That is also why [page] is asked rather than this
 * coroutine, which reads as alive for as long as the block runs.
 *
 * A write that throws — a full disk, a key the Keystore will not give — has written nothing, so
 * there is no way back to take and nothing to mirror: [failed] is called in place of both, for a
 * page still standing. Uncaught, it would end the app, as nothing above the page's scope handles it.
 *
 * How the write ends goes into [editorWrite] as well, for a page recreated while it ran: [page] is
 * the one that went, and its [release] or [failed] is never called.
 */
internal suspend fun writeThenMirror(
    page: CoroutineScope,
    write: suspend () -> Unit,
    release: () -> Unit,
    mirror: suspend () -> Unit,
    failed: () -> Unit,
): Unit = withContext(NonCancellable) {
    editorWrite.value = EditorWrite.RUNNING
    if (runCatching { write() }.isFailure) {
        editorWrite.value = EditorWrite.REFUSED
        if (page.isActive) failed()
        return@withContext
    }
    editorWrite.value = EditorWrite.WRITTEN
    if (page.isActive) release()
    mirror()
}

/** Where the last write an editor page confirmed stands — see [editorWrite]. */
internal enum class EditorWrite { RUNNING, WRITTEN, REFUSED }

/**
 * How the last save or deletion an editor page confirmed ended; null when none has run in this
 * process. Kept outside composition, because the page that began the write can be recreated while
 * it runs — turned, or put behind another — and the page that comes back has its fields and its
 * `saving` flag but not the coroutine. Taking the way back on the flag alone, a write that then
 * failed would close the page with the row unwritten and nothing said. None at all is a process
 * that died with the write, which then most likely went in, and the page takes the way back.
 *
 * Limitation: one slot for the process, as only one editor page writes at a time.
 */
internal val editorWrite = MutableStateFlow<EditorWrite?>(null)

/**
 * Whether the row being corrected is here to be corrected; a new entry has none to wait for.
 *
 * The form's fields come back from a recreation at once and the row a moment later, out of Room. A
 * Save in between would find no row to correct and write the correction as a new one, dated today,
 * with the row it was meant for left as it was; a photograph taken then would be filed under today.
 */
internal fun savedRowLoaded(entryId: Long?, loaded: JournalEntry?): Boolean = entryId == null || loaded != null

/**
 * Whether a workout is typed into the form — minutes, sets, reps and load — instead of run as a
 * session.
 *
 * A session times each set between its Start and its Stop, which is right while the sets are being
 * done. For a workout that is already over those are the seconds between two taps: a bench press
 * of forty minutes entered for yesterday would be saved as one of twenty seconds, at next to no
 * energy, and go to Health Connect that long. So what is over is told, as a workout told to the chat
 * is ([reported]): a new one for a day that is not today ([anotherDay]), and a [saved] row that holds
 * no sets to correct — one typed here, or one logged without per-set figures — which would otherwise
 * reopen as an empty session with no Save at all.
 *
 * "No sets" is asked of what the payload holds and not of whether there is one. A ride taken from a
 * training machine keeps the console's frame in that column, and a synced or a sensor's session
 * its own figures: neither is a set, and both would reopen as that empty session — a row whose minutes
 * and note could be read on the day's list and corrected nowhere.
 *
 * The exercises the phone counts keep their own form ([counted]): it has the fields already. An
 * [imported] session — a code the catalogue does not know — is typed whatever else is true: the
 * session it would otherwise run is the fallback exercise's, a plank offered over a morning run.
 */
internal fun workoutTyped(
    reported: Boolean,
    counted: Boolean,
    anotherDay: Boolean,
    saved: JournalEntry?,
    imported: Boolean = false,
): Boolean {
    val holdsNoSets = saved != null && saved.kind == KIND_ACTIVITY &&
        decodeSetsFromJson(saved.measurementPayloadJson).isEmpty()
    return reported || imported || (!counted && (anotherDay || holdsNoSets))
}

/** The most energy one meal's row may hold. A feast is a few thousand; past this the figure is a slip. */
private const val MAX_MEAL_KCAL = 10_000.0

/** The most minutes one workout's row may hold: it is filed under one day, and a day has no more. */
private const val MAX_WORKOUT_MINUTES = 1_440.0

/**
 * Whether [food] is a meal there is something to log about: a name, and energy — or a stated nought
 * for a portion of something, a glass of water or a diet cola — and no more than [MAX_MEAL_KCAL].
 *
 * Nought is not refused outright, or the catalogue's waters, teas and zero colas would open on an
 * Add that never lights. A name and a weight with no figure stated still make no meal: that is a form
 * left unfilled rather than a food without energy, and it would undercount the day without a word.
 * The top is capped too, or seven figures typed into a box would go into the day's balance as they
 * were.
 */
internal fun mealSaveable(food: FoodState): Boolean {
    val kcal = food.portionCalories
    val stated = food.reportedEnergy.isNotEmpty() ||
        listOf(food.protein, food.fat, food.carbs).any(String::isNotEmpty)
    return food.title.isNotBlank() && kcal <= MAX_MEAL_KCAL && (kcal > 0 || (stated && food.servingG > 0))
}

/** Whether [minutes] is a workout's length rather than nothing or a slip — see [MAX_WORKOUT_MINUTES]. */
internal fun workoutMinutesValid(minutes: Double): Boolean = minutes > 0 && minutes <= MAX_WORKOUT_MINUTES

/**
 * A console's [frame] carrying the energy its row is saved with: the console's own count, or the one
 * typed in its place off the console's screen, and none once that box is emptied and the row holds
 * the MET estimate instead.
 *
 * The frame is all that tells the pass re-costing every workout ([recalculatedActivityTimeline]) that
 * the figure was measured ([hasMachineEnergy]). Without it, a count typed over a frame that reported
 * none would be re-costed as the estimate at the next weigh-in, and an estimate saved over an emptied
 * box would never be re-costed at all.
 */
internal fun machineFrame(frame: String, kcal: Int?): String {
    val json = frame.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return frame
    if (kcal != null && kcal > 0) json.put("totalEnergyKcal", kcal) else json.remove("totalEnergyKcal")
    return json.toString()
}

/**
 * The plan a chat's workout plan opens its session on: [sets] sets of [reps] at [load], in the load
 * box's own unit, at most [MAX_PLAN_SETS] of them; nothing, and the session opens on its one empty
 * set, where the chat named none of the three.
 *
 * Put into the typed boxes only, which a session that has not run does not draw,
 * "three sets of ten at sixty" would open as one empty set.
 */
internal fun chatPlan(sets: Int?, reps: Int?, load: String): List<PlannedSet> {
    if (sets == null && reps == null && load.isEmpty()) return emptyList()
    return List((sets ?: 1).coerceIn(1, MAX_PLAN_SETS)) { PlannedSet(reps = reps?.toString().orEmpty(), load = load) }
}

/**
 * The payload a session's End hands the form: the [finished] sets, and the rest served before End on
 * the last of them — the minutes count it, and a payload without it would give the summary and the
 * row opened again a shorter session than the one the journal was handed.
 *
 * And, on a row being corrected, the exercise its [saved] payload says it was paired with. A pair is
 * two rows that each name the other ([encodeToJson]); one of them corrected without it would stop
 * saying so on the day's list, while the other went on naming it. Nor does a template's exercise left short stop
 * saying what it was planned at.
 */
internal fun finishedSetsJson(finished: List<PlannedSet>, saved: String?, loadUnitFactor: Double): String = withPlanOf(
    saved,
    finished.encodeToJson(
        supersetWith = supersetPartnerCode(saved),
        loadUnitFactor = loadUnitFactor,
        preserveTrailingRest = true,
    ),
    finished,
)

/**
 * The rows a new session is written as, this being the row its form built.
 *
 * One row cannot honestly hold two exercises: the calorie arithmetic and the muscle map both read a
 * single activity code. So a session that moved between exercises ([PlannedSet.exerciseCode]) is a
 * row for each run of sets, and a superset's second exercise ([PlannedSet.second]) a row of its own,
 * each with its own MET and energy, and each half of a pair naming the other. The last row is stamped
 * at the finish and each one before it where the next began: sessionInterval() runs a hand-logged
 * session backwards from occurredAt, so this keeps them from overlapping and in the order done. Only
 * one row may claim an imported record, so the rows split off this one claim none.
 *
 * The [plan] holds loads in the profile's unit, divided by [loadUnitFactor] into the kilograms a
 * row holds.
 */
internal fun JournalEntry.sessionRowsOf(
    plan: List<PlannedSet>,
    spec: ActivitySpec,
    partner: ActivitySpec?,
    loadUnitFactor: Double,
    bodyKg: Double,
    restingKcalPerHour: Double,
    titleOf: (ActivitySpec) -> String,
    zone: ZoneId = ZoneId.systemDefault(),
): List<JournalEntry> {
    fun dayOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()
    fun lengthOf(row: JournalEntry) = ((row.durationMinutes ?: 0.0) * 60_000).toLong().coerceAtLeast(1_000)
    fun leg(exercise: ActivitySpec, done: List<PlannedSet>, endAt: Long, payload: String?): JournalEntry {
        val aggregate = done.aggregate()
        val loadKg = (aggregate.load / loadUnitFactor).takeIf { it > 0 }
        return copy(
            id = 0,
            occurredAt = endAt,
            day = dayOf(endAt),
            title = titleOf(exercise),
            activityCode = exercise.code,
            met = exercise.met,
            durationMinutes = aggregate.durationMinutes,
            sets = aggregate.sets.takeIf { it > 0 },
            reps = aggregate.reps.takeIf { it > 0 },
            loadKg = loadKg.takeIf { exercise.input == ActivityInput.WEIGHTED_SETS },
            calories = netActivityCalories(
                loadedMet(exercise.code, exercise.met, bodyKg, loadKg),
                restingKcalPerHour,
                aggregate.durationMinutes,
            ),
            measurementPayloadJson = payload,
            healthConnectRecordKey = null,
        )
    }
    val legB = plan.filter { it.second }
    return when {
        plan.any { it.exerciseCode != null } -> {
            var endAt = occurredAt
            plan.completedExerciseGroups(spec, partner).asReversed().map { (exercise, completed) ->
                val pairedWith = when {
                    completed.any { it.exerciseCode != null } -> null
                    exercise.code == spec.code -> partner?.code
                    else -> spec.code
                }
                val payload = completed.map { it.copy(exerciseCode = null) }
                    .encodeToJson(pairedWith, loadUnitFactor, preserveTrailingRest = true)
                leg(exercise, completed, endAt, payload).also { endAt -= lengthOf(it) }
            }.asReversed()
        }

        partner != null && legB.any { it.completed } -> {
            val rowB = leg(
                partner,
                legB,
                occurredAt,
                legB.encodeToJson(spec.code, loadUnitFactor, preserveTrailingRest = true).ifBlank { null },
            )
            val startB = occurredAt - lengthOf(rowB)
            val rowA = copy(
                occurredAt = startB,
                day = dayOf(startB),
                measurementPayloadJson = plan.filterNot { it.second }
                    .encodeToJson(partner.code, loadUnitFactor, preserveTrailingRest = true).ifBlank { null },
            )
            listOf(rowA, rowB)
        }

        else -> listOf(this)
    }
}

/**
 * Whether taking a machine's numbers would throw away a session: one under way or its plan changed
 * ([draftChanged]), or sets End has already handed the form. The machine's account replaces the
 * plan, and sets done by hand would go with it unasked.
 */
internal fun machineReplacesSession(draftChanged: Boolean, workoutSetsJson: String): Boolean =
    draftChanged || decodeSetsFromJson(workoutSetsJson).isNotEmpty()

/**
 * The form as it stands when Save is tapped: everything [journalEntry] reads to build the row.
 *
 * Taken as one value rather than put together inside the screen out of some forty of its variables,
 * where no test could reach it, the rule each column follows can be run without a screen, and a save
 * cannot quietly drop what the form does not show. No defaults:
 * a field the screen forgot to hand over has to fail to compile, not save as nothing.
 */
internal data class EditorForm(
    val kind: String,
    val note: String,
    /** The meal as typed, or the chat's reviewed ingredients summed when there are [chatFoods]. */
    val food: FoodState,
    val chatFoods: List<ChatFoodDraft>,
    /** The catalogue rows the meal was filled from — see [savedFoodSource]. */
    val foodPicked: String?,
    /** The row's own code. An imported session's is not in the catalogue, and is not [spec]'s. */
    val activityCode: String,
    val spec: ActivitySpec,
    val specTitle: String,
    /** Sets, reps and load were typed rather than run — see [workoutTyped]. */
    val typedWorkout: Boolean,
    val duration: String,
    val sets: String,
    val reps: String,
    /** In the unit its box is labelled with; [loadUnitFactor] of them make a kilogram. */
    val load: String,
    val loadUnitFactor: Double,
    /** The MET estimate for the minutes typed, which a console's own [machineKcal] outranks. */
    val workoutCalories: Double,
    val restingKcalPerHour: Double,
    val workoutSetsJson: String,
    val machineKcal: Int?,
    val machinePayload: String,
    /** The tab the measurement form stands on, "BOTH" for the body row, which has none. */
    val measurementMode: String,
    val measurementTitle: String,
    val weightKg: Double,
    val heightCm: Int,
    val heartRateBpm: Int,
    val sleepStartMinute: Int,
    val sleepEndMinute: Int,
    val sleepOffsets: SleepDialOffsets = SleepDialOffsets(),
    val girthCm: Map<Vital, Int>,
    val touchedGirth: Set<Vital>,
    val measurementSource: String,
    /** What a scale measured beside the weight; the form has no field for it. */
    val bodyFatPercent: Double?,
)

/**
 * The day and the hour a new row is filed under: [now], or when the workout was over ([endedAt]) — a machine's last
 * packet, the end of the session run on the form — however late it is saved. A workout of another day chosen in the
 * calendar stands at that day's noon, which says that its hour is not known ([coverSession]): at the hour it was typed
 * it would be taken for whatever the watch recorded then.
 */
internal fun recordingMoment(
    kind: String,
    chosenDay: LocalDate?,
    endedAt: Long?,
    now: LocalDateTime,
    zone: ZoneId = ZoneId.systemDefault(),
): LocalDateTime {
    val at = endedAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() } ?: now
    val day = chosenDay ?: return at
    return day.atTime(if (kind == KIND_ACTIVITY && day != at.toLocalDate()) LocalTime.NOON else at.toLocalTime())
}

/**
 * The row a tap on Save writes: [previous] as the form corrects it, or a new one for
 * [recordingDay] at [now].
 *
 * One rule for every column: a form writes what it shows, and what it does not show it keeps. The
 * columns nobody's form shows are kept in [carriedRow]; each kind's own are written over them by
 * [mealRow], [workoutRow] and [measurementRow]. A one-tap row never comes here — it is rebuilt by
 * the factory that wrote it ([rebuiltSimpleEntry]).
 */
internal fun EditorForm.journalEntry(
    previous: JournalEntry?,
    recordingDay: LocalDate,
    now: LocalTime,
    zone: ZoneId = ZoneId.systemDefault(),
): JournalEntry {
    val night = dialledNight(previous, recordingDay, zone)
    val occurredAt = night?.second ?: previous?.occurredAt
        ?: recordingDay.atTime(now).atZone(zone).toInstant().toEpochMilli()
    // A night is filed under the day it ended on, wherever its row stood before; one the dial did not
    // move stays where it is, or a note added to it after a flight would take it to another day.
    val day = night?.takeUnless { it == previous?.sleepSpan() }?.second
        ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
        ?: previous?.day ?: recordingDay.toString()
    val carried = carriedRow(previous, day, occurredAt)
    return when (kind) {
        KIND_EAT -> mealRow(carried, previous)
        KIND_ACTIVITY -> workoutRow(carried, previous)
        else -> measurementRow(carried, previous, night)
    }
}

/** The night on the dial as two instants, while the sleep tab is what is being saved. */
private fun EditorForm.dialledNight(
    previous: JournalEntry?,
    recordingDay: LocalDate,
    zone: ZoneId,
): Pair<Long, Long>? {
    if (kind != KIND_MEASUREMENT || measurementMode != "SLEEP") return null
    // A corrected night ends on the day it ended on; only a new one is of the day being recorded.
    val endDay = previous?.sleepEndAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: recordingDay
    val dialled = sleepEpochRange(endDay, sleepStartMinute, sleepEndMinute, zone, sleepOffsets)

    // The dial knows no seconds: one left where it stood is the night as it is held.
    fun Pair<Long, Long>.minutes() = first / 60_000 to second / 60_000
    return previous?.sleepSpan()?.takeIf { it.minutes() == dialled.minutes() } ?: dialled
}

/**
 * The row's identity and time, its note, and every column no form here has a field for, as
 * [previous] held them.
 *
 * Left out of the save, those columns would be reset to null by every save: a scale's
 * body-fat figure, a mood's score, a practice's breath count, and the payload that is the whole
 * content of a blood-pressure or glucose reading. An editor may not delete what it does not show.
 * The readings are here for the same reason — a meal or a workout shows none of them, and a
 * measurement only its own tab's.
 */
private fun EditorForm.carriedRow(previous: JournalEntry?, day: String, occurredAt: Long) = JournalEntry(
    id = previous?.id ?: 0,
    day = day,
    occurredAt = occurredAt,
    kind = kind,
    title = "",
    calories = 0.0,
    note = note.trim(),
    measurementSource = editedMeasurementSource(
        previous = previous?.measurementSource,
        kind = kind,
        selected = measurementSource,
    ),
    measurementWeightKg = previous?.measurementWeightKg,
    measurementHeightCm = previous?.measurementHeightCm,
    measurementHeartRateBpm = previous?.measurementHeartRateBpm,
    sleepStartAt = previous?.sleepStartAt,
    sleepEndAt = previous?.sleepEndAt,
    measurementPayloadJson = previous?.measurementPayloadJson,
    // Identity, not a field: no control on this screen writes it, and dropping it would let the
    // next sync import the record again.
    healthConnectRecordKey = previous?.healthConnectRecordKey,
    bodyFatPercent = bodyFatPercent ?: previous?.bodyFatPercent,
    moodScore = previous?.moodScore,
    energyScore = previous?.energyScore,
    breathCycles = previous?.breathCycles,
    caffeineMg = previous?.caffeineMg,
)

/** A meal's own columns over [carried]. */
private fun EditorForm.mealRow(carried: JournalEntry, previous: JournalEntry?) = carried.copy(
    title = food.title.trim(),
    subtitle = food.subtitle.trim(),
    calories = food.portionCalories,
    // Portion figures, whichever basis they were typed on: everything that reads a journal row
    // wants what was actually eaten.
    proteinG = food.portionProtein,
    fatG = food.portionFat,
    carbsG = food.portionCarbs,
    servingG = food.servingG,
    fiberG = food.portionExtra(ExtraNutrient.FIBER),
    sugarG = food.portionExtra(ExtraNutrient.SUGAR),
    saturatedFatG = food.portionExtra(ExtraNutrient.SATURATED_FAT),
    sodiumMg = food.portionExtra(ExtraNutrient.SODIUM),
    cholesterolMg = food.portionExtra(ExtraNutrient.CHOLESTEROL),
    caffeineMg = food.portionExtra(ExtraNutrient.CAFFEINE),
    enteredPer100g = food.basis.per100,
    // The chat's reviewed ingredients are kept here, beside whatever the row's payload already held.
    measurementPayloadJson = chatFoods.foodDraftPayload(previous?.measurementPayloadJson),
    // Worked out rather than carried: a corrected portion rescales it, and a meal renamed away from
    // its row has already let it go.
    foodSource = if (chatFoods.isEmpty()) {
        savedFoodSource(foodPicked, food.servingG)
    } else {
        chatFoods.combinedFoodSource()
    },
)

/**
 * What the workout cost on top of rest: by the console where one spoke, else the estimate, or a file's figure. A
 * console's count left as it was over the same minutes keeps what it came to.
 */
private fun EditorForm.energy(previous: JournalEntry?): Double {
    val console = machineKcal ?: return workoutCalories
    val untouched = previous?.takeIf { it.consoleKcal() == console && it.durationMinutes == minutes(it) }
    return untouched?.calories ?: netConsoleCalories(console, restingKcalPerHour, duration.number())
}

/** Its minutes, as exact as they were where the box still shows them: two decimals of a minute are not its seconds. */
private fun EditorForm.minutes(previous: JournalEntry?): Double =
    previous?.durationMinutes?.takeIf { it.asTypedInput() == duration } ?: duration.number()

/** A session stamped at its start keeps its hours under the name of an exercise that is stamped at its end. */
private fun JournalEntry.keepingTheHoursOf(previous: JournalEntry?): JournalEntry =
    if (previous?.startStamped != true || startStamped) {
        this
    } else {
        copy(occurredAt = previous.occurredAt + ((durationMinutes ?: 0.0) * 60_000).toLong())
    }

/** The energy of a session another app brought, over the length [corrected] gives it. */
private fun JournalEntry.energyOver(corrected: JournalEntry): Double =
    if (activityCode?.startsWith("HEALTH_CONNECT") == true) calories * lengthened(corrected) else calories

private fun JournalEntry.isAFilesOwn(code: String) = cameFromAFile && activityCode == code

/** A workout's own columns over [carried]. */
private fun EditorForm.workoutRow(carried: JournalEntry, previous: JournalEntry?): JournalEntry {
    val row = carried.copy(
        // A workout's is the session it was done in, or a synced session's measured figures:
        // neither is typed here, and a corrected row keeps it.
        subtitle = previous?.subtitle.orEmpty(),
        // The code as it stands, not the fallback spec's: "HEALTH_CONNECT" is what keeps a synced
        // session out of the export that would duplicate it.
        activityCode = activityCode,
        durationMinutes = minutes(previous),
        // A machine's frame and a hand-logged plan share this column. Taking a machine's numbers
        // clears the plan, so in practice only one of the two is ever set; where both somehow are,
        // the plan wins, because a strength row's reps and kilograms are the only record of it
        // there is.
        measurementPayloadJson = workoutSetsJson
            .ifBlank { machineFrame(machinePayload, machineKcal) }
            .ifBlank { null },
    ).keepingTheHoursOf(previous)
    return if (spec.code != activityCode) {
        // An imported session, drawn with a catalogue exercise it is not. "Morning Run" is its own
        // name, and the fallback's MET and input kind are not its own either: the energy they give
        // is an estimate of nothing, and judging its set columns by them would strip them.
        row.copy(
            title = previous?.title ?: specTitle,
            // Another app's figure for the length it stated, or an estimate for it.
            calories = previous?.energyOver(row) ?: workoutCalories,
            met = previous?.met,
            sets = previous?.sets,
            reps = previous?.reps,
            loadKg = previous?.loadKg,
        )
    } else {
        // A session a file brought keeps the name it came with, and the energy the file stated, which no pass may
        // take for an estimate ([statedEnergy]).
        val brought = previous?.takeIf { it.isAFilesOwn(activityCode) }
        row.copy(
            title = brought?.title ?: specTitle,
            // A console measured the work; the MET table estimates a population's average for the
            // exercise. Where the machine spoke, its figure is the one about this ride.
            calories = energy(previous),
            met = if (brought == null) spec.met else brought.met,
            // A session's own sets count whatever the exercise is timed by — a plank held for three
            // sets is three sets too — and so do the ones typed for a workout that is over.
            sets = sets.intNumber().takeIf {
                it > 0 && (workoutSetsJson.isNotBlank() || spec.input != ActivityInput.DURATION || typedWorkout)
            },
            // A counted exercise has no sets, so its repetitions are the whole session: 300 rope
            // jumps go in the same column as 3 × 10 push-ups.
            reps = reps.intNumber().takeIf {
                it > 0 && (spec.input != ActivityInput.DURATION || spec.counted || typedWorkout)
            },
            loadKg = (load.number() / loadUnitFactor).takeIf {
                it > 0 && (spec.input == ActivityInput.WEIGHTED_SETS || typedWorkout)
            },
        )
    }
}

/**
 * A measurement's own columns over [carried]: the reading of the tab that is open, and no other.
 *
 * The tab strip has no BOTH tab, so correcting one half of a row that carries both readings must
 * not null the half the tab does not show. Kept for weight and height alone, the rule would let a
 * touch on the Pulse tab on the body row onboarding writes for every user — weight and height
 * together, and no tab lit, because none of the four equals BOTH — rewrite it as a 72 bpm pulse
 * nobody measured, and take the two readings out of Room and, on the next mirror, out of Health
 * Connect. So every column keeps what the open tab does not own. The strip itself is not drawn over
 * a saved row — see [measurementTabsOffered] — so a correction cannot change tabs; the rule stands
 * for whatever else a row carries.
 */
private fun EditorForm.measurementRow(
    carried: JournalEntry,
    previous: JournalEntry?,
    night: Pair<Long, Long>?,
): JournalEntry {
    val mode = measurementMode.takeIf { kind == KIND_MEASUREMENT }
    val body = mode == "BOTH"
    return carried.copy(
        title = measurementTitle,
        measurementWeightKg = weightKg.takeIf { mode == "WEIGHT" || body } ?: previous?.measurementWeightKg,
        measurementHeightCm = heightCm.takeIf { mode == "HEIGHT" || body } ?: previous?.measurementHeightCm,
        measurementHeartRateBpm = heartRateBpm.takeIf { mode == "HEART_RATE" } ?: previous?.measurementHeartRateBpm,
        sleepStartAt = night?.first ?: previous?.sleepStartAt,
        sleepEndAt = night?.second ?: previous?.sleepEndAt,
        measurementPayloadJson = if (mode == "GIRTH") {
            // Merged into whatever the row already carried rather than replacing it: a payload
            // this form does not show is a payload it may not delete.
            girthPayload(previous?.measurementPayloadJson, girthCm, touchedGirth)
        } else {
            previous?.measurementPayloadJson
        },
    )
}

/** What a measurement saved from [mode]'s tab is titled; the tape and the body row share the plain one. */
private fun measurementTitleRes(mode: String): Int = when (mode) {
    "WEIGHT" -> R.string.measurement_weight_title
    "HEIGHT" -> R.string.measurement_height_title
    "HEART_RATE" -> R.string.measurement_heart_rate_title
    "SLEEP" -> R.string.measurement_sleep_title
    else -> R.string.measurement_log_title
}

/**
 * Whether the measurement form can show everything a [saved] row carries; a new entry it always can.
 *
 * A blood pressure, an SpO2 reading or a body-composition row carries its numbers in the payload
 * and in bodyFatPercent, which no field on this screen renders, and such a row is shown read-only
 * instead. The tape's three girths live in the payload too, and those the form does show: a waist
 * saved here would otherwise reopen as a card saying it was logged with a single tap and could only
 * be deleted. So a payload holding the tape's keys and nothing else is the form's own.
 */
internal fun measurementFormShows(saved: JournalEntry?): Boolean {
    if (saved == null) return true
    val payload = saved.measurementPayloadJson
    return saved.bodyFatPercent == null && (payload == null || payload.holdsOnlyGirths())
}

private fun String.holdsOnlyGirths(): Boolean {
    val payload = this
    val keys = runCatching { JSONObject(payload).keys().asSequence().toList() }.getOrNull()
    return keys != null && keys.all { key -> key == "schema" || GIRTH_VITAL_ORDER.any { it.key == key } }
}

/**
 * The night a chat told, as the dial's two hands: [start] and [end] where it named them, and where
 * it named one or neither, the missing hand set from the [minutes] it said the night lasted.
 *
 * "Slept six hours" names no clock time at all. The dial would then stay where it opens ([opensAt],
 * eleven to seven) beside a box reading 360, and Save — which takes a night only when the two
 * agree — would stay dark with nothing to say why. The waking is kept and the falling asleep counted
 * back from it, since the morning is the end most people can still name. A length that is no night,
 * nought or a day and more, moves nothing.
 */
internal data class SleepDialOffsets(
    val startLater: Boolean = false,
    val endLater: Boolean = false,
)

internal data class ChatNightSelection(
    val startMinute: Int,
    val endMinute: Int,
    val offsets: SleepDialOffsets = SleepDialOffsets(),
)

private fun ZonedDateTime.isLaterOffsetAtOverlap(): Boolean {
    val valid = zone.rules.getValidOffsets(toLocalDateTime())
    return valid.size > 1 && offset == valid[1]
}

internal fun chatNightSelection(
    start: Int?,
    end: Int?,
    minutes: Int,
    opensAt: Pair<Int, Int>,
    endDay: LocalDate? = null,
    zone: ZoneId = ZoneId.systemDefault(),
): ChatNightSelection {
    val wake = end ?: opensAt.second
    return when {
        minutes !in 1..1_439 || (start != null && end != null) ->
            ChatNightSelection(start ?: opensAt.first, wake)

        endDay != null && start != null -> {
            val sameDayEnd = endDay.atTime(start / 60, start % 60).atZone(zone).toInstant()
                .plusSeconds(minutes * 60L).atZone(zone)
            val resolvedEnd = if (sameDayEnd.toLocalDate() == endDay) {
                sameDayEnd
            } else {
                endDay.minusDays(1).atTime(start / 60, start % 60).atZone(zone).toInstant()
                    .plusSeconds(minutes * 60L).atZone(zone)
            }
            ChatNightSelection(
                startMinute = start,
                endMinute = resolvedEnd.hour * 60 + resolvedEnd.minute,
                offsets = SleepDialOffsets(endLater = resolvedEnd.isLaterOffsetAtOverlap()),
            )
        }

        endDay != null -> {
            val endInstant = endDay.atTime(wake / 60, wake % 60).atZone(zone).toInstant()
            val startZdt = endInstant.minusSeconds(minutes * 60L).atZone(zone)
            ChatNightSelection(
                startMinute = startZdt.hour * 60 + startZdt.minute,
                endMinute = wake,
                offsets = SleepDialOffsets(startLater = startZdt.isLaterOffsetAtOverlap()),
            )
        }

        start != null -> ChatNightSelection(start, (start + minutes) % 1_440)

        else -> ChatNightSelection((wake - minutes + 1_440) % 1_440, wake)
    }
}

internal fun chatNight(
    start: Int?,
    end: Int?,
    minutes: Int,
    opensAt: Pair<Int, Int>,
    endDay: LocalDate? = null,
    zone: ZoneId = ZoneId.systemDefault(),
): Pair<Int, Int> = chatNightSelection(start, end, minutes, opensAt, endDay, zone).let {
    it.startMinute to it.endMinute
}

/**
 * The night the dial shows, in minutes, where the length in the box beside it says another; null
 * while the two agree or the box is empty. One answer for the two places that ask: Save, which
 * takes a night only when they agree ([measurementValid]), and the line under the box that says
 * what the dial shows — so the button is never dark over a disagreement the form has not named.
 */
internal fun sleepLengthMismatch(dialMinutes: Int, chatSleepDuration: String): Int? =
    dialMinutes.takeIf { chatSleepDuration.isNotBlank() && it != chatSleepDuration.number().toInt() }

/**
 * Whether the measurement form, open on [mode], holds a reading to save.
 *
 * Each tab is judged by its own control. Falling through to the last branch, which is the body
 * row's — weight and height together, and those two open on the profile's figures — the tape would
 * have Save lit over three rulers that read "Not measured", writing a measurement with no value in it.
 * A tape has something to save once it holds a girth somebody measured ([girthMeasured]): a ruler
 * moved, or the reading of the row being corrected.
 */
internal fun measurementValid(
    mode: String,
    weightKg: Double,
    heightCm: Int,
    heartRateBpm: Int,
    sleepMinutes: Int,
    chatSleepDuration: String,
    girthMeasured: Boolean,
): Boolean = when (mode) {
    "WEIGHT" -> weightKg in PLAUSIBLE_KG
    "HEIGHT" -> heightCm in 50..250
    "HEART_RATE" -> heartRateBpm in 30..250
    "SLEEP" -> sleepMinutes in 1..1_439 && sleepLengthMismatch(sleepMinutes, chatSleepDuration) == null
    "GIRTH" -> girthMeasured
    else -> weightKg in PLAUSIBLE_KG && heightCm in 50..250
}

/**
 * Whether the measurement form draws its tab strip: over a new entry only.
 *
 * A saved row is corrected as what it is. The strip over one would turn it into another record: "Sleep"
 * on a weighing from the third would date the row today, at the end of a night nobody logged, with the
 * weight still on it, and "Pulse" would write the slider's untouched 72 beside it. A reading of another
 * kind is a new entry.
 */
internal fun measurementTabsOffered(entryId: Long?): Boolean = entryId == null

/**
 * The source a saved measurement reports.
 *
 * A measurement form shows this, so the form decides it: pinning an imported row to HEALTH_CONNECT
 * would make the screen read "manual" while it saved something else. Nothing depends on such a pin
 * — provenance is [JournalEntry.healthConnectRecordKey], which no control here can write — so an
 * imported reading someone corrects by hand may honestly say so. The kinds with no source field
 * inherit, because for them the column is the only place the origin is shown.
 */
internal fun editedMeasurementSource(previous: String?, kind: String, selected: String): String? = when {
    kind == KIND_MEASUREMENT -> if (previous == "PHONE_USAGE_ESTIMATE") "MANUAL" else selected
    else -> previous?.takeIf { it != "MANUAL" }
}

internal fun sleepDurationMinutes(startMinute: Int, endMinute: Int): Int =
    (endMinute.coerceIn(0, 1_439) - startMinute.coerceIn(0, 1_439) + 1_440) % 1_440

/**
 * Elapsed minutes of the night ending on [endDay] in [zone], matching [sleepEpochRange] across DST
 * transitions so the dial, validation and saved history always agree.
 */
internal fun sleepDurationMinutes(
    endDay: LocalDate,
    startMinute: Int,
    endMinute: Int,
    zone: ZoneId = ZoneId.systemDefault(),
    offsets: SleepDialOffsets = SleepDialOffsets(),
): Int {
    if (startMinute.coerceIn(0, 1_439) == endMinute.coerceIn(0, 1_439) &&
        offsets.startLater == offsets.endLater
    ) {
        return 0
    }
    val (startMs, endMs) = sleepEpochRange(endDay, startMinute, endMinute, zone, offsets)
    return ((endMs - startMs).coerceAtLeast(0L) / 60_000L).toInt()
}

/**
 * The instants two picked clock times name, resolved on the wall clock rather than on the epoch.
 *
 * Adding minutes to the start of the day walks the instant time line, so on a day that gains or
 * loses an hour it lands an hour away from the time that was picked — and the transition, 02:00 to
 * 03:00, sits inside almost every night's range. Building the local time and zoning it lets the
 * calendar resolve the gap and the overlap the way the person reading a clock would.
 */
internal fun sleepEpochRange(
    endDay: LocalDate,
    startMinute: Int,
    endMinute: Int,
    zone: ZoneId = ZoneId.systemDefault(),
    offsets: SleepDialOffsets = SleepDialOffsets(),
): Pair<Long, Long> {
    val safeStart = startMinute.coerceIn(0, 1_439)
    val safeEnd = endMinute.coerceIn(0, 1_439)
    val end = endDay.atTime(safeEnd / 60, safeEnd % 60).atZone(zone)
        .let { if (offsets.endLater) it.withLaterOffsetAtOverlap() else it }
        .toInstant()
    val sameDayStart = endDay.atTime(safeStart / 60, safeStart % 60).atZone(zone)
        .let { if (offsets.startLater) it.withLaterOffsetAtOverlap() else it }
        .toInstant()
    val start = if (sameDayStart.isBefore(end)) {
        sameDayStart
    } else {
        endDay.minusDays(1).atTime(safeStart / 60, safeStart % 60).atZone(zone)
            .let { if (offsets.startLater) it.withLaterOffsetAtOverlap() else it }
            .toInstant()
    }
    return start.toEpochMilli() to end.toEpochMilli()
}

/** A note is context, not an essay; the counter says so before the field stops accepting text. */
internal const val NOTE_MAX_CHARS = 120

/**
 * The three circumferences, in the order the form asks for them, and where each is stored.
 *
 * The keys are [Vital]'s own, so a reading typed here and a reading that arrives from anywhere else
 * land in the same place and are read back by the same parser.
 */
internal val GIRTH_VITAL_ORDER = listOf(Vital.WAIST, Vital.HIP, Vital.CHEST)

/**
 * What [vital]'s ruler offers, in centimetres: exactly the [Vital.valid] its reading is read back
 * through ([girthCm]). One range for all three starting at 30 would let a hip of 35 be written and
 * then dropped as unreadable — "not measured" on the very row it was saved to.
 */
internal fun girthRulerCm(vital: Vital): IntRange =
    vital.valid.start.roundToInt()..vital.valid.endInclusive.roundToInt()

/** The girths a measurement row already holds, read through the vitals' own payload keys. */
internal fun JournalEntry.girthCm(): Map<Vital, Int> {
    val payload = measurementPayloadJson ?: return emptyMap()
    val json = runCatching { JSONObject(payload) }.getOrNull() ?: return emptyMap()
    return GIRTH_VITAL_ORDER.mapNotNull { vital ->
        json.optDouble(vital.key, Double.NaN)
            .takeIf { !it.isNaN() && it in vital.valid }
            ?.let { vital to it.roundToInt() }
    }.toMap()
}

/**
 * The three wheels' values across a rotation, as two lists a Bundle will take.
 *
 * A map of an enum to an Int is not one of the types [rememberSaveable] knows, and the pair of
 * lists is smaller than teaching it one.
 */
private val GIRTH_SAVER: Saver<MutableState<Map<Vital, Int>>, Any> = listSaver(
    save = { state -> state.value.map { (vital, cm) -> "${vital.name}=$cm" } },
    restore = { saved ->
        mutableStateOf(
            saved.mapNotNull { entry ->
                val (name, cm) = entry.split("=", limit = 2).let { it[0] to it.getOrNull(1) }
                val vital = GIRTH_VITAL_ORDER.firstOrNull { it.name == name }
                val value = cm?.toIntOrNull()
                if (vital != null && value != null) vital to value else null
            }.toMap(),
        )
    },
)

/** The same, for which of the three the person has actually moved. */
private val GIRTH_TOUCHED_SAVER: Saver<MutableState<Set<Vital>>, Any> = listSaver(
    save = { state -> state.value.map(Vital::name) },
    restore = { saved ->
        mutableStateOf(saved.mapNotNull { name -> GIRTH_VITAL_ORDER.firstOrNull { it.name == name } }.toSet())
    },
)

/**
 * The row's payload with the girths that were actually measured written into it.
 *
 * A wheel nobody touched writes nothing: it opens on a plain 80 or 95, and saving that as a
 * measurement would put a number in the record that no tape ever read. A girth the row already
 * carried stays as it was stored, because correcting the waist may not delete the hips measured
 * with it — nor round them: the wheel shows whole centimetres, and an imported 82.5 it was never
 * moved off is still 82.5 after a correction of the note.
 */
internal fun girthPayload(existing: String?, girths: Map<Vital, Int>, touched: Set<Vital>): String? {
    val json = existing?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    GIRTH_VITAL_ORDER.forEach { vital ->
        val cm = girths[vital] ?: return@forEach
        if (vital in touched) json.put(vital.key, cm)
    }
    if (!json.has("schema")) json.put("schema", 1)
    return json.toString().takeIf { GIRTH_VITAL_ORDER.any { vital -> json.has(vital.key) } }
        ?: existing
}

/**
 * A counted exercise's own form, the typed fields and the rep counter, rather than a session. A row
 * that already holds its sets — from a session, a template or Freestyle — opens on those sets
 * instead: its reps column is their sum, which the form's "per set" box would show as 10 a set for
 * sets of 6 and 4.
 */
private fun ActivitySpec.countedForm(workoutSetsJson: String): Boolean =
    counted && decodeSetsFromJson(workoutSetsJson).isEmpty()

/** The [sets] the phone has counted for a form and the [reps] in all of them. */
internal data class PhoneCounted(val sets: Int = 0, val reps: Int = 0) : java.io.Serializable {
    /**
     * What the form's box of reps a set says of them.
     * shortcut: sets of 10 and 8 are written as two of 9, give the row its sets when the form can show them.
     */
    val each: Int get() = if (sets == 0) 0 else (reps.toDouble() / sets).roundToInt()

    /** With one more set of [counted], while the boxes still say what was counted before; else that set alone. */
    fun then(counted: Int, setsBox: String, repsBox: String): PhoneCounted =
        if (sets > 0 && setsBox.intNumber() == sets && repsBox.intNumber() == each) {
            PhoneCounted(sets + 1, reps + counted)
        } else {
            PhoneCounted(1, counted)
        }
}

/**
 * The exercises the button at the top of the workout form offers.
 *
 * The whole catalogue, except while a session is under way or its plan changed ([draftChanged]) on
 * a row that holds no sets yet. There an exercise the phone counts would put the rep counter's card
 * where the session stands — see [countedForm] — and the session is kept nowhere but in its own
 * page: three finished sets would go with a tap on "Squats", and nothing would ask. They are left out for
 * as long as that holds, as "Add another exercise" leaves them out. Once the row holds its sets the
 * session stays whatever is chosen, so a saved one can still be given any exercise's name.
 *
 * Never the pair's [partner], as the partner's list never holds the exercise being done: chosen
 * here, both halves would be counted on the first row and the second written again beside it.
 */
internal fun mainExerciseChoices(
    draftChanged: Boolean,
    workoutSetsJson: String,
    partner: ActivitySpec? = null,
): List<ActivitySpec> {
    val choices = if (draftChanged && decodeSetsFromJson(workoutSetsJson).isEmpty()) {
        PICKABLE_ACTIVITIES.filterNot { it.counted }
    } else {
        PICKABLE_ACTIVITIES
    }
    return choices.filterNot { it.code == partner?.code }
}

/**
 * The reps of each set a row holds, warm-ups left out as its load leaves them out: "2 × 5" when they match, "6 + 4"
 * when they do not; null for a row without sets. Its reps column is their sum, so "sets × reps" from the columns
 * would read 6 and 4 as "2 × 10".
 */
internal fun sessionRepsText(payload: String?): String? {
    val reps = decodeSetsFromJson(payload).working().map { it.reps.intNumber() }.filter { it > 0 }
    return when {
        reps.isEmpty() -> null
        reps.distinct().size == 1 -> "${reps.size} × ${reps.first()}"
        else -> reps.joinToString(" + ")
    }
}

/**
 * The numbers to beat. A logger that does not show them is a notebook.
 *
 * Never [excludeId], the row being corrected, as the records under it leave it out: correcting the
 * last workout would read "Last time" off that same workout.
 */
@Composable
private fun LastSession(activityCode: String, loadUnitRes: Int, excludeId: Long?) {
    val context = LocalContext.current
    val dao = remember { StepsDb.get(context).dao() }
    var last by remember(activityCode, excludeId) { mutableStateOf<JournalEntry?>(null) }
    LaunchedEffect(activityCode, excludeId) {
        last = dao.lastActivityOf(activityCode, excludeId)
    }

    val entry = last ?: return
    val parts = listOfNotNull(
        entry.durationMinutes?.let { stringResource(R.string.entry_duration, it.shown()) },
        sessionRepsText(entry.measurementPayloadJson) ?: entry.sets?.let { sets -> entry.reps?.let { "$sets × $it" } },
        entry.reps?.takeIf { entry.sets == null }?.let {
            pluralStringResource(R.plurals.count_repetitions, it, it)
        },
        // Stored in kilograms; printed beside the wheel that typed it, on the wheel's own scale.
        entry.loadKg?.takeIf { it > 0 }?.let {
            val shown = if (loadUnitRes == R.string.unit_lb) imperialWeight(it) else it
            "${shownFigure(shown.asTypedInput())} ${stringResource(loadUnitRes)}"
        },
    )
    if (parts.isEmpty()) return
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.editor_last_time, parts.joinToString(" · ")),
        color = PwnMuted,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** 40 minutes at 50 Hz. A set longer than that stops growing the buffer rather than the heap. */
private const val MAX_REP_SAMPLES = 120_000

/** 50 Hz. Fast enough to catch the peak of a landing, slow enough to stay unbatched and cheap. */
private const val REP_SENSOR_RATE_US = 20_000

/**
 * Counts repetitions from the phone's own sensors, for the exercises [REP_PROFILES] knows.
 *
 * It listens between Start and Stop and at no other time, and only for the exercise already chosen
 * above. Guessing the exercise from a signal that runs all day gets the exercise wrong and spends
 * battery doing it; being told which exercise it is turns the same signal into a count worth having.
 *
 * Stop writes the number into the field below, where it can be corrected — the sensor is evidence,
 * not the last word. A repetition it missed because the phone shifted in a pocket still happened.
 */
@Composable
private fun RepCounterCard(
    spec: ActivitySpec,
    /** The saved sessions, beside Start as on every other workout; no callback, no door. */
    onTemplates: (() -> Unit)?,
    onCounting: (Boolean) -> Unit,
    onStop: (reps: Int, seconds: Int) -> Unit,
) {
    val context = LocalContext.current
    val profile = REP_PROFILES.getValue(spec.code)
    val sensors = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember(spec.code) {
        sensors.getDefaultSensor(
            if (profile.signal == RepSignal.ROTATION) {
                Sensor.TYPE_GYROSCOPE
            } else {
                Sensor.TYPE_ACCELEROMETER
            },
        )
    }
    // Saved, as a session's clocks are: these exercises are done with the phone in a hand or a
    // pocket, where it turns, and a turn recreates the activity. Unsaved, the card would come back at
    // nought with Start showing, and Stop — the one thing that writes the count into the form — would
    // never be reached. The clock is elapsedRealtime, so a restored one simply keeps counting.
    var running by rememberSaveable(spec.code) { mutableStateOf(false) }
    var reps by rememberSaveable(spec.code) { mutableIntStateOf(0) }
    var seconds by rememberSaveable(spec.code) { mutableIntStateOf(0) }
    var startedAt by rememberSaveable(spec.code) { mutableLongStateOf(0L) }
    var count by remember(spec.code) { mutableStateOf(RepCount(0, 0.0, 0.0)) }
    // Far too many for a Bundle, so kept through a turn of the phone and no further.
    val samples = retain(spec.code) { mutableListOf<Accel>() }
    // A signal that went quiet behind the lock, or a list grown full, has part of the set in it, and a part is
    // not offered as the whole ([SetTracker]'s rule).
    var interrupted by rememberSaveable(spec.code) { mutableStateOf(false) }
    // A set that comes back running without its samples was cut off with the app's process.
    LaunchedEffect(spec.code) { if (running && samples.isEmpty()) interrupted = true }
    var lastSampleAt by remember(spec.code) { mutableLongStateOf(0L) }
    fun watchSignal() {
        val now = SystemClock.elapsedRealtime()
        if (lastSampleAt != 0L && signalLost(lastSampleAt, now)) interrupted = true
        lastSampleAt = now
    }

    DisposableEffect(running) {
        onCounting(running)
        onDispose { onCounting(false) }
    }

    // A set runs with nobody touching the screen for longer than most timeouts, and a phone that
    // dozes off stops delivering the samples — then, behind its lock, the app with them. The pulse
    // page keeps it awake for the same reason.
    val view = LocalView.current
    // Nothing to keep the phone awake or the sensor on for once the count is lost.
    val counting = running && !interrupted
    DisposableEffect(counting) {
        view.keepScreenOn = counting
        onDispose { view.keepScreenOn = false }
    }

    // SensorManager delivers on the main looper unless it is handed a Handler, which is also the
    // thread the recount below snapshots on: one list, one thread, no lock.
    DisposableEffect(counting, spec.code) {
        val listener = if (counting && sensor != null) {
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    watchSignal()
                    if (samples.size < MAX_REP_SAMPLES) {
                        samples += Accel(
                            event.timestamp,
                            event.values[0],
                            event.values[1],
                            event.values[2],
                        )
                    } else {
                        interrupted = true
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }.also {
                lastSampleAt = SystemClock.elapsedRealtime()
                sensors.registerListener(it, sensor, REP_SENSOR_RATE_US)
            }
        } else {
            null
        }
        onDispose { listener?.let(sensors::unregisterListener) }
    }

    // Recounting the whole set twice a second rather than counting incrementally: it is the same
    // function the trace analysis uses, so a threshold checked against a recording is the one
    // running here. Sorting and smoothing a 40-minute set is not free, so only the snapshot is
    // taken on the main thread — the count itself runs off it, or a long set janks the screen.
    LaunchedEffect(running, spec.code) {
        if (!running) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(500)
            seconds = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).toInt()
            if (interrupted) continue
            val snapshot = samples.toList()
            count = withContext(Dispatchers.Default) { RepCounter.count(snapshot, profile, handled = true) }
            reps = count.reps
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.rep_counter_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
        )
        // Where the phone goes for this exercise, as Freestyle's page says it.
        phonePlacementRes(spec.code)?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    reps.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
                Text(
                    stringResource(
                        R.string.rep_counter_rate,
                        "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
                        // In the decimal mark of the sentence it stands in: "0,85 Гц", not "0.85".
                        String.format(LocalLocale.current.platformLocale, "%.2f", count.cadenceHz),
                    ),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (interrupted) {
                    Text(
                        stringResource(R.string.track_count_interrupted),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                // Only for a set that actually left the ground: push-ups have no flight time,
                // and "0 cm" under every exercise is noise.
                if (count.bestJumpM > 0.0) {
                    Text(
                        stringResource(
                            R.string.rep_counter_jump,
                            (count.bestJumpM * 100).roundToInt(),
                        ),
                        color = PwnMuted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            // On the left of Start, as on the session of an exercise the phone does not count:
            // the templates are the other way to begin, and these exercises draw this card
            // instead of that session. Not while counting, when there is nothing to begin.
            if (!running) {
                onTemplates?.let {
                    TemplatesButton(it, ButtonDefaults.MinHeight)
                    Spacer(Modifier.width(8.dp))
                }
            }
            when {
                sensor == null -> Unit

                running -> TextButton(onClick = {
                    running = false
                    watchSignal()
                    seconds = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).toInt()
                    // Counted once more, to the end: the last look was up to half a second ago.
                    if (!interrupted) reps = RepCounter.count(samples, profile, handled = true).reps
                    onStop(if (interrupted) 0 else reps, seconds)
                }) {
                    Text(stringResource(R.string.editor_rest_stop))
                }

                // Tonal, not filled: Save is the form's one filled action, and a second solid
                // button beside it would make the two equally loud.
                else -> FilledTonalButton(onClick = {
                    samples.clear()
                    count = RepCount(0, 0.0, 0.0)
                    reps = 0
                    seconds = 0
                    interrupted = false
                    startedAt = SystemClock.elapsedRealtime()
                    running = true
                }) {
                    Text(stringResource(R.string.rep_counter_start))
                }
            }
        }
        if (sensor == null) {
            Text(
                stringResource(R.string.rep_counter_missing),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * A stopwatch, counting up. Counting up rather than down on purpose: the useful question is "how
 * long have I held this" — or been sitting here between sets — and a countdown that hits zero starts
 * nagging. [onStop] receives the elapsed seconds, which is how a plank fills its own duration field.
 *
 * Elapsed realtime deltas rather than counted ticks: a `delay(1_000)` loop drifts a few percent and
 * loses whole seconds whenever the composition is not being driven, which a held plank notices.
 */
@Composable
private fun ExerciseTimer(titleRes: Int, startRes: Int) {
    // Saved, as the rep counter's clock is: a rest is timed with the phone in a hand, where it turns,
    // and unsaved the turn would put the clock back at nought, stopped. The start is elapsedRealtime,
    // which the recreation does not touch, so a restored clock goes on from where it is.
    var startedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var typed by rememberSaveable { mutableIntStateOf(0) }
    var running by remember { mutableIntStateOf(0) }
    val shown = if (startedAt == null) typed else running

    LaunchedEffect(startedAt) {
        val at = startedAt ?: return@LaunchedEffect
        val from = typed
        // Read before the first wait, so a clock brought back by a turn does not show nought first.
        while (true) {
            running = from + ((SystemClock.elapsedRealtime() - at) / 1_000L).toInt()
            delay(200)
        }
    }

    TimerRow(
        titleRes = titleRes,
        startRes = startRes,
        seconds = shown,
        editable = startedAt == null,
        onSeconds = { typed = it },
        onStart = { startedAt = SystemClock.elapsedRealtime() },
        onStop = {
            startedAt = null
            typed = 0
            running = 0
        },
    )
}

/** The clock itself: a title, three fields, and the one button that applies. */
@Composable
private fun TimerRow(
    titleRes: Int,
    startRes: Int,
    seconds: Int,
    editable: Boolean,
    onSeconds: (Int) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(titleRes), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.editor_timer_mask),
                    style = MaterialTheme.typography.labelSmall,
                    color = PwnMuted,
                )
            }
            // Hours, minutes and seconds, each one a field. Before the clock starts they can be
            // typed into — a plank held before the phone was picked up is still a plank — and
            // while it runs they are read-only and tick.
            Row(verticalAlignment = Alignment.CenterVertically) {
                TimerPart(seconds / 3_600, MAX_TIMER_HOURS, editable, stringResource(R.string.a11y_hours)) {
                    onSeconds(it * 3_600 + seconds % 3_600)
                }
                TimerColon()
                TimerPart(
                    seconds % 3_600 / 60,
                    MAX_TIMER_MINUTE,
                    editable,
                    stringResource(R.string.a11y_minutes),
                ) {
                    onSeconds(seconds / 3_600 * 3_600 + it * 60 + seconds % 60)
                }
                TimerColon()
                TimerPart(seconds % 60, MAX_TIMER_MINUTE, editable, stringResource(R.string.a11y_seconds)) {
                    onSeconds(seconds / 60 * 60 + it)
                }
            }
        }
        if (editable) {
            // Tonal for the reason the rep counter's Start is: Save stays the one filled button.
            FilledTonalButton(onClick = onStart) { Text(stringResource(startRes)) }
        } else {
            TextButton(onClick = onStop) { Text(stringResource(R.string.editor_rest_stop)) }
        }
    }
}

/** Nobody planks for a day, and a field that would take one is a field that takes a typo. */
private const val MAX_TIMER_HOURS = 23
private const val MAX_TIMER_MINUTE = 59

/**
 * One two-digit field of the clock, named for the part of the time it holds: three fields reading
 * out "00, edit box" in a row would give no clue which of them is the minutes.
 */
@Composable
private fun TimerPart(value: Int, max: Int, enabled: Boolean, name: String, onValue: (Int) -> Unit) {
    val text = rememberSyncedText(value.toString().padStart(2, '0'), {
        onValue((it.filter(Char::isDigit).takeLast(2).toIntOrNull() ?: 0).coerceIn(0, max))
    })
    BasicTextField(
        state = text.state,
        inputTransformation = text.handOff,
        enabled = enabled,
        readOnly = !enabled,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = MaterialTheme.typography.headlineSmall.copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        // A raw BasicTextField inherits none of Material's 48dp minimum, so on its own this measures
        // 42x32dp — 58% of the 48x48dp target. The height is put in the decoration box, which
        // sits inside the node that owns the tap gesture, so the box grows to 48dp and the digits
        // stay centred on the colons; a height on the field's own modifier would have grown the
        // box but left the digits at its top. The width becomes a 48dp floor the two digits can
        // grow past instead of a hard 42dp they would be clipped in at font scale ~1.9.
        modifier = Modifier.widthIn(min = 48.dp).width(IntrinsicSize.Min).semantics { contentDescription = name },
        decorator = TextFieldDecorator { field ->
            Box(Modifier.heightIn(min = 48.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                field()
            }
        },
    )
}

/** Drawn between the fields and never read out: a colon is not a stop worth making. */
@Composable
private fun TimerColon() {
    Text(
        ":",
        Modifier.clearAndSetSemantics {},
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = PwnMuted,
    )
}

/**
 * Everything the meal form holds, plus the arithmetic hanging off it.
 *
 * One object rather than eleven `var`s so that switching the basis — which has to re-express every
 * typed figure at once — is a single assignment and cannot leave half the form on one basis and
 * half on the other.
 *
 * The typed strings are always read *through* [basis]. Nothing is stored twice, so the two columns
 * the screen shows can never disagree.
 */
internal data class FoodState(
    val title: String = "",
    val subtitle: String = "",
    val serving: String = "",
    val protein: String = "",
    val fat: String = "",
    val carbs: String = "",
    /** Source-reported energy on [basis]; blank means a manual entry should use 4/9/4. */
    val reportedEnergy: String = "",
    val basis: MealBasis = MealBasis.PER_100G,
    val extra: Map<ExtraNutrient, String> = emptyMap(),
    /** The day's energy target, for the calorie row's bar. Zero hides the bar rather than dividing. */
    val dailyBudgetKcal: Double = 0.0,
) {
    val servingG: Double get() = serving.number()

    fun portionOf(typed: String): Double =
        if (basis.per100) portionFromPer100(typed.number(), servingG) else typed.number()

    fun per100Of(typed: String): Double =
        if (basis.per100) typed.number() else per100FromPortion(typed.number(), servingG)

    val portionProtein: Double get() = portionOf(protein)
    val portionFat: Double get() = portionOf(fat)
    val portionCarbs: Double get() = portionOf(carbs)

    /** Labels and references win; 4/9/4 remains the honest fallback for a hand-entered meal. */
    val portionCalories: Double
        get() = if (reportedEnergy.isEmpty()) {
            macroCalories(portionProtein, portionFat, portionCarbs)
        } else {
            portionOf(reportedEnergy)
        }
    val per100Calories: Double get() = per100FromPortion(portionCalories, servingG)

    /** The portion over the day's target: past the whole of it for a meal past it, which only the bar cannot draw. */
    val energyShareOfDay: Double get() = if (dailyBudgetKcal <= 0.0) 0.0 else portionCalories / dailyBudgetKcal

    /** The same food at another weight: read per 100 g first, or the figures would stay the old portion's. */
    fun atServing(grams: Double): FoodState =
        (if (servingG > 0.0) withBasis(MealBasis.PER_100G) else this).copy(serving = grams.asWeightText())

    /** The portion figure for an optional nutrient, read through the same basis as the macros. */
    fun portionExtra(nutrient: ExtraNutrient): Double? =
        extra[nutrient]?.takeIf { it.isNotEmpty() }?.let { portionOf(it) }

    fun withExtra(nutrient: ExtraNutrient, typed: String): FoodState =
        copy(extra = extra + (nutrient to typed))

    /**
     * Switching the basis re-expresses what is on screen; it does not reinterpret it. Typing 14.1 g
     * of protein per 100 g and then tapping "for the portion" must leave the food unchanged and show
     * 31.02 — not silently decide the packet meant 14.1 g in the whole 220 g. To the two decimals a box holds,
     * or a trip there and back would make 0.3 g of 0.4.
     */
    fun withBasis(next: MealBasis): FoodState {
        if (next == basis) return this
        // No portion weight yet means nothing to re-express through: portionOf and per100Of both
        // collapse to zero, which would wipe every typed figure. Keep the strings as they are.
        if (servingG <= 0.0) return copy(basis = next)
        fun reExpress(typed: String): String {
            if (typed.isEmpty()) return typed
            val value = if (next.per100) per100Of(typed) else portionOf(typed)
            return value.asTypedInput().ifEmpty { "0" }
        }
        return copy(
            basis = next,
            protein = reExpress(protein),
            fat = reExpress(fat),
            carbs = reExpress(carbs),
            reportedEnergy = reExpress(reportedEnergy),
            extra = extra.mapValues { (_, typed) -> reExpress(typed) },
        )
    }
}

/**
 * The five optional nutrients the "additional information" sheet can add, in the order it lists them.
 */
internal enum class ExtraNutrient(val labelRes: Int, val unitRes: Int) {
    FIBER(R.string.editor_fiber, R.string.unit_grams),
    SUGAR(R.string.editor_sugar, R.string.unit_grams),
    SATURATED_FAT(R.string.editor_saturated_fat, R.string.unit_grams),
    SODIUM(R.string.editor_sodium, R.string.unit_milligrams),
    CHOLESTEROL(R.string.editor_cholesterol, R.string.unit_milligrams),
    CAFFEINE(R.string.caffeine_title, R.string.unit_milligrams),
}

internal fun FoodState.withJournalCatalogFood(food: TopFood, locale: Locale, fatPercent: Double? = null): FoodState =
    withCatalogFood(food, food.defaultPortion, locale, fatPercent).copy(serving = serving)

internal fun FoodState.withCatalogFood(
    food: TopFood,
    portion: CatalogPortion,
    locale: Locale,
    fatPercent: Double? = null,
): FoodState {
    val nutrition = fatPercent?.let(food.nutrition::atFatPercent) ?: food.nutrition
    return copy(
        title = food.name.localized(locale),
        subtitle = food.detail.localized(locale),
        serving = portion.grams.asWeightText(),
        protein = nutrition.proteinG.asGramText(),
        fat = nutrition.fatG.asGramText(),
        carbs = nutrition.carbsG.asGramText(),
        reportedEnergy = nutrition.kcal.asGramText(),
        basis = MealBasis.PER_100G,
        extra = buildMap {
            nutrition.fiberG?.let { put(ExtraNutrient.FIBER, it.asGramText()) }
            nutrition.sugarG?.let { put(ExtraNutrient.SUGAR, it.asGramText()) }
            nutrition.saturatedFatG?.let { put(ExtraNutrient.SATURATED_FAT, it.asGramText()) }
            nutrition.sodiumMg?.let { put(ExtraNutrient.SODIUM, it.asGramText()) }
            nutrition.cholesterolMg?.let { put(ExtraNutrient.CHOLESTEROL, it.asGramText()) }
            CATALOG_CAFFEINE_MG[food.id]?.let { put(ExtraNutrient.CAFFEINE, it.asTypedInput()) }
        },
    )
}

@Composable
internal fun foodGroupLabel(group: FoodCategory): String = stringResource(
    when (group) {
        FoodCategory.FAST_FOOD -> R.string.food_group_fast_food
        FoodCategory.MEAT -> R.string.food_group_meat
        FoodCategory.FISH -> R.string.food_group_fish
        FoodCategory.DAIRY -> R.string.food_group_dairy
        FoodCategory.GRAIN -> R.string.food_group_grain
        FoodCategory.VEGETABLE -> R.string.food_group_vegetable
        FoodCategory.FRUIT -> R.string.food_group_fruit
        FoodCategory.NUTS -> R.string.food_group_nuts
        FoodCategory.DISH -> R.string.food_group_dish
        FoodCategory.SWEET -> R.string.food_group_sweet
        FoodCategory.SNACK -> R.string.food_group_snack
        FoodCategory.DRINK -> R.string.food_group_drink
        FoodCategory.OTHER -> R.string.food_group_other
    },
)

/**
 * Shows the locale's decimal separator over the '.' the field actually stores.
 *
 * [decimalInput] normalises a typed comma to a dot so the string can be parsed, which would leave the
 * screen printing "1.6" in the column you type and "3,5" in the column beside it — on a Russian
 * screen that reads as two different numbers. A one-for-one character swap, so the offsets are
 * unchanged and the cursor needs no mapping.
 */
private class DecimalSeparatorTransformation(private val separator: String) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        for (index in 0 until length) {
            if (charAt(index) == '.') replace(index, index + 1, separator)
        }
    }
}

/** Null where the locale's separator is the dot already: there is nothing to draw over. */
@Composable
internal fun rememberDecimalSeparator(): OutputTransformation? {
    val locale = LocalLocale.current.platformLocale
    return remember(locale) {
        val separator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        if (separator == '.') null else DecimalSeparatorTransformation(separator.toString())
    }
}

/** The drawn set's plate for a category. All thirteen have one. */
internal fun FoodCategory.art(): Int = when (this) {
    FoodCategory.FAST_FOOD -> R.drawable.ic_art_fast_food
    FoodCategory.MEAT -> R.drawable.ic_art_meat
    FoodCategory.FISH -> R.drawable.ic_art_fish
    FoodCategory.DAIRY -> R.drawable.ic_art_dairy
    FoodCategory.GRAIN -> R.drawable.ic_art_grain
    FoodCategory.VEGETABLE -> R.drawable.ic_art_vegetable
    FoodCategory.FRUIT -> R.drawable.ic_art_fruit
    FoodCategory.NUTS -> R.drawable.ic_art_nuts
    FoodCategory.DISH -> R.drawable.ic_art_dish
    FoodCategory.SWEET -> R.drawable.ic_art_sweet
    FoodCategory.SNACK -> R.drawable.ic_art_snack
    FoodCategory.DRINK -> R.drawable.ic_art_drink
    FoodCategory.OTHER -> R.drawable.ic_art_other_food
}

/**
 * The catalogue is thirty-five exercises long, which a dropdown cannot show: it opens over the field,
 * scrolls badly and gives no room for a thumbnail. A sheet with a scrolling list does all three.
 */
@Composable
internal fun ActivityPicker(
    selected: ActivitySpec,
    onPick: (ActivitySpec) -> Unit,
    onDismiss: () -> Unit,
    catalogue: List<ActivitySpec> = PICKABLE_ACTIVITIES,
) {
    val context = LocalContext.current
    val dao = remember { StepsDb.get(context).dao() }
    val used by remember { dao.mostUsedActivities(ACTIVITY_MOST_USED) }
        .collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalResources.current
    // The names are resources, so the search has to read them here rather than filter on `code`.
    val locale = resources.configuration.locales[0]
    val named = remember(resources) {
        ACTIVITY_CATALOG.associateWith { resources.getString(it.titleRes).searchFolded(locale) }
    }
    val shown = remember(query, used, named, catalogue) {
        val typed = query.searchFolded(locale)
        val matching = if (typed.isEmpty()) {
            catalogue
        } else {
            catalogue.filter { named[it]?.contains(typed) == true }
        }
        // What gets done most comes first, in the order it is done — and only while nothing is
        // typed, because once there is a query the answer is what matches it.
        if (typed.isNotEmpty()) {
            matching
        } else {
            val top = used.mapNotNull { code -> matching.firstOrNull { it.code == code } }
            top + matching.filterNot { it in top }
        }
    }

    PwnPickerSheet(
        title = stringResource(R.string.editor_pick_activity),
        subtitle = stringResource(selected.titleRes),
        onDismiss = onDismiss,
        action = null,
    ) {
        Column {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.editor_search_activity)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = SheetFieldShape,
                modifier = Modifier.fillMaxWidth(),
                colors = sheetFieldColors(),
            )
            Spacer(Modifier.height(8.dp))
            if (shown.isEmpty()) {
                // The exercises' own words: the food catalogue's line offered to enter a product by hand.
                Text(
                    stringResource(R.string.routines_pick_empty),
                    color = PwnMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            shown.forEach { spec ->
                key(spec.code) { ActivityRow(spec, spec.code == selected.code) { onPick(spec) } }
            }
        }
    }
}

/** How many of the person's own exercises are lifted to the top of the catalogue. */
private const val ACTIVITY_MOST_USED = 6

/**
 * The workout form: the exercise, and under it a session to run, the phone's own counter, or — for
 * a workout that is already over ([reported], see [workoutTyped]) — the figures to type.
 *
 * A ride taken from a training machine is typed too once it is saved, and it is not this form's
 * estimate: the row holds the console's energy, and the card under the fields would have printed
 * the MET figure over a row Save writes the console's into. There the figure stands in a box of
 * its own ([onMachineKcal]), typed over like the minutes, and the estimate comes back only when
 * the box is emptied — which is what Save then writes.
 */
@Composable
private fun ActivityFields(
    spec: ActivitySpec,
    reported: Boolean = false,
    duration: String,
    sets: String,
    reps: String,
    load: String,
    calories: Double,
    machineKcal: Int? = null,
    onMachineKcal: ((Int?) -> Unit)? = null,
    loadUnitRes: Int,
    loadUnitFactor: Double,
    workoutSetsJson: String,
    /** What a chat's plan named, for a session not yet run to open on — see [chatPlan]. */
    plannedFromChat: List<PlannedSet>,
    /** What the phone has counted on this form so far. */
    phoneCounted: PhoneCounted,
    onPhoneCounted: (PhoneCounted) -> Unit,
    /** A set is being counted: what it comes to is not in the boxes yet. */
    onPhoneCounting: (Boolean) -> Unit,
    /** A session is under way or its plan was changed — what [mainExerciseChoices] is asked with. */
    draftChanged: Boolean,
    partner: ActivitySpec?,
    onSpec: (ActivitySpec) -> Unit,
    onPartner: (ActivitySpec?) -> Unit,
    onDuration: (String) -> Unit,
    onSets: (String) -> Unit,
    onReps: (String) -> Unit,
    onLoad: (String) -> Unit,
    onWorkoutFinished: (List<PlannedSet>) -> Unit,
    onDraftChanged: (Boolean) -> Unit,
    allowAdditionalExercises: Boolean,
    imperial: Boolean,
    onMachineResult: (MachineResult, hangUp: () -> Unit) -> Unit,
    onTemplates: (() -> Unit)?,
    /** The saved row this form edits, left out of its own records; null for a new entry. */
    entryId: Long? = null,
    /** The list of machines, and the step-by-step, both opened by an icon beside the page's title. */
    machineOpen: Boolean,
    onMachineOpen: (Boolean) -> Unit,
    howTo: Boolean,
) {
    var picking by remember { mutableStateOf(false) }
    // The pair's second exercise is chosen from the same catalogue by the same picker; only the
    // list it is given differs, and only where the answer lands.
    var pairing by remember { mutableStateOf(false) }
    ExerciseRow(
        spec,
        stringResource(spec.titleRes),
        spec.musclesLine().ifBlank { stringResource(R.string.editor_activity_type) },
        onClick = { picking = true },
    ) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = PwnMuted) }
    MachineSection(open = machineOpen, onOpen = onMachineOpen, imperial, onMachineResult)
    InlineReveal(howTo) {
        Column {
            Spacer(Modifier.height(10.dp))
            ActivityHowTo(spec)
        }
    }
    if (picking) {
        ActivityPicker(
            selected = spec,
            catalogue = mainExerciseChoices(draftChanged, workoutSetsJson, partner),
            onPick = {
                onSpec(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
    if (pairing) {
        ActivityPicker(
            selected = partner ?: spec,
            // A camera-counted exercise draws a rep counter instead of a session, so it can never
            // be half of a pair; neither can the exercise already being done.
            catalogue = PICKABLE_ACTIVITIES.filter { !it.counted && it.code != spec.code },
            onPick = {
                onPartner(it)
                pairing = false
            },
            onDismiss = { pairing = false },
        )
    }
    LastSession(spec.code, loadUnitRes, excludeId = entryId)
    // The best this exercise has been done, under the last time: the number to aim at, not only the
    // one to match.
    ExerciseRecordLine(spec.code, imperial = loadUnitRes == R.string.unit_lb, excludeId = entryId)
    Spacer(Modifier.height(12.dp))
    if (reported) {
        WorkoutFigure(R.string.editor_time, duration, onDuration, stringResource(R.string.unit_minutes), MINUTES_STEP)
        WorkoutFigure(R.string.editor_sets, sets, onSets)
        WorkoutFigure(R.string.editor_reps, reps, onReps, sub = stringResource(R.string.editor_reps_support))
        WorkoutFigure(R.string.editor_working_weight, load, onLoad, stringResource(loadUnitRes), LOAD_STEP)
    } else if (spec.countedForm(workoutSetsJson)) {
        // For a timed exercise too, which the counter adds its own time to: one done yesterday, or without
        // the phone, has no other place for its minutes.
        WorkoutFigure(R.string.editor_time, duration, onDuration, stringResource(R.string.unit_minutes), MINUTES_STEP)
        Spacer(Modifier.height(12.dp))
        RepCounterCard(spec, onTemplates, onPhoneCounting) { counted, seconds ->
            if (spec.input == ActivityInput.DURATION) {
                // Reps here are the whole session, so a second set adds on, as the time does. No more of them than
                // the box holds: one digit too many would be cut off its end.
                onReps((reps.intNumber() + counted).coerceAtMost(MAX_TYPED_COUNT).toString())
                onDuration((duration.number() + seconds / 60.0).timerMinutes())
            } else if (counted > 0) {
                // What was just counted is one set. Leaving the field empty would block saving
                // over a number the person never had reason to doubt.
                val all = phoneCounted.then(counted, sets, reps)
                onPhoneCounted(all)
                onReps(all.each.toString())
                if (sets.isBlank() || all.sets > 1) onSets(all.sets.toString())
            }
        }
        Spacer(Modifier.height(12.dp))
        // A timed exercise times itself and adds to the field above, so a second plank set does
        // not overwrite the first. Sets get the rest timer, which changes no field.
        if (spec.input != ActivityInput.DURATION) {
            ExerciseTimer(R.string.editor_rest_timer, R.string.editor_rest_start)
            WorkoutFigure(R.string.editor_sets, sets, onSets)
            WorkoutFigure(R.string.editor_reps, reps, onReps, sub = stringResource(R.string.editor_reps_support))
        } else {
            WorkoutFigure(
                R.string.editor_repetitions,
                reps,
                onReps,
                sub = stringResource(R.string.editor_repetitions_support),
            )
        }
        if (spec.input == ActivityInput.WEIGHTED_SETS) {
            WorkoutFigure(R.string.editor_working_weight, load, onLoad, stringResource(loadUnitRes), LOAD_STEP)
        }
    } else {
        // Every field below — duration, sets, reps, load — is the session's own result now, not
        // something typed ahead of it. It sits right here, under the muscle map above, rather
        // than behind a "Start workout" door of its own.
        WorkoutSessionInline(
            spec = spec,
            loadUnitRes = loadUnitRes,
            loadUnitFactor = loadUnitFactor,
            workoutSetsJson = workoutSetsJson,
            seed = plannedFromChat,
            partner = partner,
            onPartner = { pairing = true },
            onUnpair = { onPartner(null) },
            onFinished = onWorkoutFinished,
            onDraftChanged = onDraftChanged,
            allowAdditionalExercises = allowAdditionalExercises,
            onTemplates = onTemplates,
        )
        // No reckoning here: the session has not run, so there is nothing yet to reckon. The
        // summary carries it once there is.
    }
    if (spec.countedForm(workoutSetsJson) || reported) {
        if (onMachineKcal != null) {
            Spacer(Modifier.height(12.dp))
            MachineEnergyField(machineKcal, onMachineKcal)
        }
        // The estimate, where it is what Save will write: not beside a console's figure.
        if (machineKcal == null) {
            Spacer(Modifier.height(14.dp))
            CalculationLine(
                stringResource(R.string.entry_energy, calories),
                stringResource(R.string.editor_met_calculation, spec.met),
            )
        }
    }
}

/** The exercise being written down; it opens the catalogue it is chosen from. */
@Composable
private fun ExerciseRow(name: String, onClick: () -> Unit) {
    PwnRow(
        name,
        sub = stringResource(R.string.editor_activity_type),
        icon = Icons.Outlined.FitnessCenter,
        onClick = onClick,
    )
}

/** One figure of a workout that is over: typed as it was read off, or put right a step at a time. */
@Composable
private fun WorkoutFigure(
    title: Int,
    typed: String,
    onTyped: (String) -> Unit,
    unit: String = "",
    step: Double = 1.0,
    sub: String? = null,
) {
    val now = typed.number()
    StepRow(
        title = stringResource(title),
        figure = typed,
        onLess = { onTyped((now - step).coerceAtLeast(0.0).asTypedInput()) }.takeIf { now > 0 },
        onMore = { onTyped((now + step).asTypedInput()) },
        sub = sub,
        unit = unit,
        onTyped = onTyped,
    )
}

/** A panel an icon at the top folds out, told to a screen reader as open or shut. */
private fun Modifier.foldSemantics(open: Boolean, onFold: () -> Unit): Modifier = semantics {
    if (open) {
        collapse {
            onFold()
            true
        }
    } else {
        expand {
            onFold()
            true
        }
    }
}

private const val ENERGY_SHARE = 0.32f
private const val MINUTES_STEP = 5.0
private const val LOAD_STEP = 2.5
private const val KCAL_STEP = 10.0

/** A console's energy for the session, typed over as the summary lets it be: empty is "none said". */
@Composable
private fun MachineEnergyField(kcal: Int?, onKcal: (Int?) -> Unit) {
    WorkoutFigure(
        R.string.direct_bluetooth_energy,
        kcal?.toString().orEmpty(),
        { typed -> onKcal(typed.digitsOnly().toIntOrNull()) },
        stringResource(R.string.unit_kcal),
        KCAL_STEP,
    )
}

/**
 * An imported session's form: a synced workout, a sensor's, one a backup brought under a code this
 * build's catalogue does not know.
 *
 * Drawn as the workout form, it would show the catalogue's first exercise — a plank's muscles and
 * a plank's session to start, over a morning run — and no Save, so its minutes and its note
 * could be corrected nowhere. What Save keeps of such a row is its own name, energy and sets
 * ([workoutRow]), so that is what is shown and nothing is asked that would not be written: the
 * minutes are the one figure to type. The energy is the row's, printed without the MET arithmetic
 * that did not produce it. The button still opens the catalogue, [fallback] marked in it only
 * because the list has to mark something: naming an exercise there is how the row becomes one, and
 * the ordinary form takes over from that moment.
 */
@Composable
private fun ImportedSessionFields(
    session: JournalEntry,
    fallback: ActivitySpec,
    duration: String,
    onDuration: (String) -> Unit,
    onSpec: (ActivitySpec) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    ExerciseRow(session.title) { picking = true }
    WorkoutFigure(R.string.editor_time, duration, onDuration, stringResource(R.string.unit_minutes), MINUTES_STEP)
    if (session.calories > 0) {
        val kcal = session.energyOver(session.copy(durationMinutes = duration.toDoubleOrNull()))
        Spacer(Modifier.height(14.dp))
        CalculationLine(stringResource(R.string.entry_energy, kcal), explanation = null)
    }
    if (picking) {
        ActivityPicker(
            selected = fallback,
            onPick = {
                onSpec(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

/**
 * How large the exercise's own drawing stands when no step-by-step has been drawn for it yet:
 * something to look at, not a row's thumbnail.
 */
private val ACTIVITY_HOW_TO_ART = 160.dp

/**
 * How the exercise is done, answered in place under the picker.
 *
 * A panel and not a window, because a sub-view of a form belongs inside that form's own scroll: the
 * picture arrives where the question was asked, and scrolling back to the fields costs nothing.
 *
 * Where the wordless step-by-step has been drawn, it is what is shown: the start pose, the end
 * pose, the arrow between them and the rings on the joints that must not travel say the movement
 * without a sentence, so it takes the form's whole width at its own proportions and no line is
 * printed under it promising something that has already arrived. An exercise without one shows the
 * catalogue's portrait of the exercise, its name, and the muted line saying the step-by-step is not
 * drawn yet.
 */
@Composable
internal fun ActivityHowTo(spec: ActivitySpec) {
    val panel = spec.howTo()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (panel == null) {
            Image(
                themePainterResource(spec.art()),
                contentDescription = null,
                modifier = Modifier.size(ACTIVITY_HOW_TO_ART),
            )
        } else {
            // No height is imposed: the panel is about twice as wide as it is tall, and reading
            // the grip and the arrow is the entire point, so it is given the width and left to
            // work out its own height from that. Unlabelled on purpose — the exercise's name is
            // right underneath it and the button that opened it already said "How to?",
            // so a screen reader that announced a description here would only say one of those
            // twice, and there is no drawn-per-exercise sentence to say instead.
            Image(
                themePainterResource(panel),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(PwnCorners.large)),
                contentScale = ContentScale.FillWidth,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(spec.titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (panel == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.workout_how_to_soon),
                style = MaterialTheme.typography.bodySmall,
                color = PwnMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** What the workout comes to in energy, with the arithmetic behind the question mark beside it. */
@Composable
private fun CalculationLine(value: String, explanation: String?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        // A figure this form did not work out — an imported session's — has no arithmetic here to
        // show, and no dot. The dot is named "What is this?" rather than by the whole formula.
        explanation?.let { HelpDot(title = value) { Text(it) } }
    }
}

/**
 * Minutes with two decimals. `pretty()`'s single decimal is six seconds of slack, which is a fifth
 * of a plank.
 */
private fun Double.timerMinutes(): String =
    "%.2f".format(Locale.US, this).trimEnd('0').trimEnd('.')

/** A name long enough for "Куриная грудка запечённая с овощами", short enough for one line. */
internal const val FOOD_NAME_MAX = 80

/** One name, overwritten per shot: the classifier reads it, and nothing else ever wants it back. */
internal const val MEAL_PHOTO_FILE = "meal-photo.jpg"

/**
 * Whether a workout row's payload is a machine's frame rather than a plan of sets.
 *
 * The two share one column — a session run on equipment has no planned sets, so they never collide
 * — and this is how a reopened row tells which of the two it is holding.
 */
internal fun String.isMachinePayload(): Boolean = contains("\"machineType\"")

internal fun String.number(): Double = toDoubleOrNull() ?: 0.0
internal fun String.intNumber(): Int = toIntOrNull() ?: 0
private fun Double.asInput(): String = if (this == 0.0) "" else pretty()

/**
 * A saved figure, a meal's or a load, as the box it reopens in shows it: to the two decimals [decimalInput] lets
 * anyone type, so a meal saved again untouched writes back what it was saved with. One decimal would
 * turn 12.34 g into 12.3 on a Save of nothing.
 */
internal fun Double.asTypedInput(): String =
    if (this == 0.0) "" else "%.2f".format(Locale.US, this).trimEnd('0').trimEnd('.')

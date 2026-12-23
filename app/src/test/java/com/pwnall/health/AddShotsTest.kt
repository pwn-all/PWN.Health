package com.pwnall.health

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder
import java.io.File
import java.time.LocalDate

/**
 * The pages behind the add tab: a meal from the search to the saved row, a dish put together, the two
 * drinks, the pulse taken by the phone, the readings and photographs behind a weight. The pictures are taken
 * only with -Pscreens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class AddShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var dir: File

    /** The rows come off the database's own threads, and an endless scene never lets the page be idle. */
    private fun settle(ms: Int = 1_500) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun open(
        kind: String = "",
        dark: Boolean = false,
        screen: AppScreen = AppScreen.ADD,
        shots: Boolean = true,
        seed: suspend (StepsDb) -> Unit = {},
        page: (@Composable (UserProfile) -> Unit)? = null,
    ) {
        if (shots) dir = ScreenShots.shotsDir()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        // The provider keeps the folders of the first test's application, which is gone by the second.
        val folders = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
        (folders as MutableMap<*, *>).clear()
        val profile = DemoRecord.profile("FEMALE")
        runBlocking {
            // The process has one database, which outlives each test's application.
            val db = StepsDb.get(app)
            withContext(Dispatchers.IO) { db.clearAllTables() }
            DemoRecord.fill(db, app.resources, "FEMALE")
            seed(db)
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                CompositionLocalProvider(LocalAllergyAnswer provides profile.allergyAnswer()) {
                    page?.invoke(profile)
                        ?: MainNavigation(profile, profile, null, {}, start = screen, startKind = kind)
                }
            }
        }
        settle(4_000)
    }

    /** Two weeks of meals out of the catalogue, which the table of vitamins is read from. */
    private fun meals(): List<JournalEntry> {
        val foods = listOf(FoodCategory.FRUIT, FoodCategory.VEGETABLE, FoodCategory.FISH, FoodCategory.DAIRY)
            .map { group -> TOP_FOODS.first { it.group == group } }
        return List(14) { LocalDate.now().minusDays(it.toLong()) }.flatMap { day ->
            foods.map {
                JournalEntry(
                    day = "$day",
                    occurredAt = dayInstant("$day"),
                    kind = KIND_EAT,
                    title = it.name.ru,
                    calories = 90.0,
                    foodSource = "${it.id}=150.0",
                )
            }
        }
    }

    /** By its action and not by a touch: what is tapped may stand off the page. */
    private fun tap(res: Int) = tap(app.getString(res))

    private fun tap(text: String) {
        val byText = compose.onAllNodes(hasText(text) and hasClickAction())
        val found = if (byText.fetchSemanticsNodes().isEmpty()) {
            compose.onAllNodesWithContentDescription(
                text,
            )
        } else {
            byText
        }
        found.onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun scroll() {
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.75f, endY = height * 0.15f) }
        settle(1_000)
    }

    private fun shoot(name: String) = compose.shoot(dir, "add-$name")

    /** A page answers the back gesture itself, so a step that went back through the dispatcher never ended. */
    @Test
    fun everyPageGoesBackToTheOneItWasOpenedFrom() {
        open(shots = false)
        val tile = hasText(app.getString(R.string.water_title)) and hasClickAction()
        fun atHub() = assertTrue(compose.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty())
        atHub()
        tap(R.string.water_title)
        tap(R.string.common_back)
        atHub()
        tap(R.string.add_measurement)
        tap(R.string.measurement_history)
        tap(R.string.common_back)
        tap(R.string.common_back)
        atHub()
        tap(R.string.add_meal)
        tap(R.string.photo_capture_product)
        tap(R.string.common_back)
        tap(R.string.common_back)
        atHub()
    }

    @Test
    fun meal() {
        open(KIND_EAT)
        shoot("meal")
        scroll()
        shoot("meal-scrolled")
        tap(R.string.photo_capture_meal)
        shoot("search")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("рис")
        settle(3_000)
        shoot("search-typed")
        tap(R.string.food_browse_categories)
        shoot("search-filter")
        tap(R.string.common_close)
        tap(searchTopFoods("рис", groups = FoodKind.MEAL.groups).first().name.ru)
        shoot("edit")
        scroll()
        shoot("edit-scrolled")
        tap(R.string.food_add)
        settle(3_000)
        shoot("done")
    }

    @Test
    fun vitamins() {
        open(screen = AppScreen.VITAMINS, seed = { it.dao().saveJournalEntries(meals()) })
        settle(3_000)
        shoot("vitamins")
        scroll()
        shoot("vitamins-scrolled")
    }

    @Test
    fun drinks() {
        open()
        tap(R.string.water_title)
        shoot("water")
        scroll()
        shoot("water-scrolled")
        tap(R.string.measurement_history)
        shoot("water-history")
    }

    @Test
    fun coffee() {
        open()
        tap(R.string.caffeine_title)
        shoot("coffee")
        scroll()
        shoot("coffee-scrolled")
    }

    @Test
    fun pulse() {
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val accelerometer = SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build()
        sensors.addSensor(accelerometer)
        open(KIND_MEASUREMENT)
        tap(R.string.measurement_heart_rate_title)
        shoot("pulse")
        scroll()
        shoot("pulse-scrolled")
        tap(R.string.pulse_measure_title)
        shoot("pulse-phone")
        tap(R.string.pulse_measure_start)
        shoot("pulse-countdown")
        settle(5_000)
        repeat(300) { i ->
            val beat = if (i % 45 < 4) {
                0.35f
            } else if (i % 45 < 8) {
                -0.2f
            } else {
                0.02f * (i % 3 - 1)
            }
            sensors.sendSensorEventToListeners(
                SensorEventBuilder.newBuilder(accelerometer, floatArrayOf(0f, 0f, 9.81f + beat))
                    .setTimestamp(i * 20_000_000L).build(),
            )
        }
        settle(800)
        shoot("pulse-listening")
    }

    @Test
    fun weight() {
        open(KIND_MEASUREMENT)
        scroll()
        shoot("weight-scrolled")
        tap(R.string.measurement_history)
        shoot("weight-history")
    }

    @Test
    fun photographs() {
        open(KIND_MEASUREMENT)
        tap(R.string.progress_photo_title)
        shoot("photos")
    }

    /** Something round on a table, standing in for what a camera would hand over. */
    private fun photograph(): Uri {
        val picture = createBitmap(900, 1200)
        picture.eraseColor(0xFF6B4A2F.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        listOf(0xFFF2EFE8 to 380f, 0xFFC7502E to 230f, 0xFF5E8C3A to 90f).forEach { (colour, radius) ->
            paint.color = colour.toInt()
            Canvas(picture).drawCircle(450f, 600f, radius, paint)
        }
        val file = File(app.cacheDir, "photograph.jpg")
        file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        return file.toUri()
    }

    @Test
    fun keptPhotographs() {
        val today = LocalDate.now()
        open(KIND_MEASUREMENT, seed = { db ->
            listOf(0L, 0L, 30L, 60L, 61L).forEachIndexed { i, ago ->
                val day = today.minusDays(ago).toString()
                db.keepProgressPhoto(storeProgressPhoto(app, photograph(), day, dayInstant(day) + i))
            }
        })
        tap(R.string.progress_photo_title)
        settle(2_000)
        shoot("photos-kept")
    }

    @Test
    fun plate() {
        open { PwnWindow(PwnGround.TEAL) { PhotoDishPage(photograph(), {}, { _, _, _ -> }) } }
        settle(4_000)
        shoot("plate")
    }

    @Test
    fun label() {
        open { PwnWindow(PwnGround.TEAL) { LabelCropDialog(photograph(), {}, {}) } }
        settle(2_000)
        shoot("label")
    }

    @Test
    fun savedWeight() = saved("weight") { it.measurementWeightKg != null }

    @Test
    fun savedMeal() = saved("meal") { it.kind == KIND_EAT }

    @Test
    fun savedWorkout() = saved("workout") { it.kind == KIND_ACTIVITY }

    private fun saved(name: String, which: (JournalEntry) -> Boolean) {
        var id = 0L
        open(
            seed = { db -> id = db.dao().allJournal().first(which).id },
        ) { profile ->
            PwnWindow(PwnGround.BLUE) { EntryEditorScreen(Modifier, profile, id, onSaved = {}) }
        }
        shoot("saved-$name")
    }

    @Test
    fun dish() {
        open(KIND_EAT)
        tap(R.string.photo_capture_product)
        tap(R.string.dish_build_open)
        shoot("dish-search")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("рис")
        settle(3_000)
        tap(searchTopFoods("рис", groups = FoodKind.PRODUCT.groups).first().name.ru)
        shoot("dish-picked")
        tap(R.string.common_continue)
        shoot("dish")
    }

    @Test
    fun activity() {
        open(KIND_ACTIVITY)
        tap(PICKABLE_ACTIVITIES.first().titleRes)
        shoot("activity-picker")
        tap(PICKABLE_ACTIVITIES.first { it.counted }.titleRes)
        shoot("activity-counted")
        scroll()
        shoot("activity-counted-scrolled")
        tap(R.string.workout_how_to)
        shoot("activity-how-to")
    }

    @Test
    fun dark() {
        open(KIND_EAT, dark = true)
        shoot("dark-meal")
        tap(R.string.photo_capture_meal)
        shoot("dark-search")
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() {
        open(KIND_EAT)
        shoot("small-meal")
        tap(R.string.photo_capture_meal)
        shoot("small-search")
    }

    /** The pages most likely to break where the words are long, large or read from the right. */
    private fun every(prefix: String) {
        open()
        shoot("$prefix-hub")
        tap(R.string.water_title)
        shoot("$prefix-water")
        tap(R.string.common_back)
        tap(R.string.add_measurement)
        shoot("$prefix-weight")
        tap(R.string.measurement_sleep_title)
        shoot("$prefix-sleep")
        tap(R.string.measurement_girth_title)
        shoot("$prefix-girth")
        tap(R.string.common_back)
        tap(R.string.add_meal)
        tap(R.string.photo_capture_product)
        shoot("$prefix-search")
    }

    @Test
    @Config(qualifiers = "ar-w360dp-h700dp-xhdpi")
    fun rtl() = every("rtl")

    @Test
    @Config(qualifiers = "de-w360dp-h700dp-xhdpi")
    fun large() {
        RuntimeEnvironment.setFontScale(2f)
        every("large")
    }

    @Test
    @Config(qualifiers = "ru-w800dp-h360dp-land-xhdpi")
    fun lying() = every("lying")
}

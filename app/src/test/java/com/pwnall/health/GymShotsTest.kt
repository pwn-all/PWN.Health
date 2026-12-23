package com.pwnall.health

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.content.FileProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.LocalDate

/**
 * The pages behind the workouts page, reached by their own buttons over [DemoRecord]: a template and
 * how an exercise is done, a session from its first set to its end, Freestyle, the pages that write a
 * template, the history. Runs only with -Pscreens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class GymShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle(ms: Int = 2_500) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        compose.mainClock.advanceTimeBy(50)
    }

    private fun tap(text: String, part: Boolean = false) =
        press(compose.onAllNodesWithText(text, substring = part).onFirst())

    private fun icon(label: Int) =
        press(compose.onAllNodesWithContentDescription(app.getString(label)).onFirst())

    private fun press(node: SemanticsNodeInteraction) {
        val _ = node.performClick()
        settle()
    }

    /** The provider keeps the folders of the first test's app, which are gone by the second. */
    @Before
    fun forgetFolders() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun open(dark: Boolean = false) {
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking {
            val db = StepsDb.get(app)
            withContext(Dispatchers.IO) { db.clearAllTables() }
            DemoRecord.fill(db, app.resources, "FEMALE")
            // One planned set by set: its sets wait for the person, where the demo's run by the clock.
            val id = db.dao().insertRoutine(Routine(name = COUNTED, createdAt = 1))
            val sets = List(2) { RoutineSet(reps = 8, loadKg = 70.0, restSeconds = 90) }
            listOf("BENCH_PRESS", "HIP_THRUST").forEachIndexed { at, code ->
                db.dao().insertRoutineExercise(
                    RoutineExercise(
                        routineId = id,
                        position = at,
                        activityCode = code,
                        durationMinutes = routineSetsMinutes(sets),
                        setsJson = routineSetsJson(sets),
                    ),
                )
            }
        }
        val profile = DemoRecord.profile("FEMALE")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                CompositionLocalProvider(LocalAllergyAnswer provides profile.allergyAnswer()) {
                    MainNavigation(
                        profile = profile,
                        baseProfile = profile,
                        route = null,
                        onRouteHandled = {},
                        start = AppScreen.ROUTINES,
                    )
                }
            }
        }
        settle(3_500)
    }

    private fun shot(name: String) = compose.shoot(ScreenShots.shotsDir(), "gym-$prefix-$name")

    private var prefix = "light"

    @Test fun pages() = browse()

    @Test
    fun pagesDark() {
        prefix = "dark"
        browse(dark = true)
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun pagesSmall() {
        prefix = "small"
        browse()
    }

    private fun word(id: Int) = app.getString(id)

    /** The picture of the first exercise in sight, which opens how it is done. */
    private fun picture() {
        val how = word(R.string.workout_how_to)
        val opens = SemanticsMatcher("shows how it is done") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == how
        }
        press(compose.onAllNodes(opens).onFirst())
    }

    /** A button by its action rather than a tap: one that is held, or lies under the sheet's edge. */
    private fun act(label: Int) {
        val _ = compose.onAllNodesWithContentDescription(word(label)).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun browse(dark: Boolean = false) {
        val _ = ScreenShots.shotsDir()
        open(dark)
        shot("list")
        icon(R.string.gym_history)
        shot("history")
        icon(R.string.common_back)
        tap(TEMPLATE)
        shot("template")
        picture()
        shot("technique")
        icon(R.string.routines_show_muscles)
        shot("technique-muscles")
        icon(R.string.common_back)
        icon(R.string.common_back)
        tap(COUNTED)
        session()
    }

    private fun session() {
        tap(word(R.string.common_start))
        shot("play-ready")
        settle(4_000)
        shot("play-set")
        tap("Подход 1 ·", part = true)
        shot("play-lifted")
        act(R.string.workout_complete_set)
        shot("play-rest")
        tap(word(R.string.workout_start_next_set))
        tap(word(R.string.common_skip))
        shot("play-asking")
        tap(word(R.string.common_yes))
        tap(word(R.string.routines_finish))
        // The set that was under way is asked about before the workout ends.
        tap(word(R.string.common_yes))
        settle(2_000)
        shot("done")
        val _ = compose.onRoot().performTouchInput { swipeUp(startY = centerY * 1.4f) }
        settle()
        shot("done-end")
    }

    @Test fun freestyle() = free()

    @Test
    fun freestyleDark() {
        prefix = "dark"
        free(dark = true)
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun freestyleSmall() {
        prefix = "small"
        free()
    }

    private fun free(dark: Boolean = false) {
        val _ = ScreenShots.shotsDir()
        open(dark)
        tap(word(R.string.routines_freestyle))
        shot("pick")
        icon(R.string.gym_muscle_filter)
        tap(word(R.string.muscle_back))
        shot("pick-back")
        tap(word(R.string.activity_pullups))
        shot("free-idle")
        tap(word(R.string.common_start))
        settle(8_000)
        shot("free-set")
        tap(word(R.string.workout_stop))
        shot("free-asking")
        icon(R.string.common_back)
    }

    @Test fun builder() = build()

    @Test
    fun builderDark() {
        prefix = "dark"
        build(dark = true)
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun builderSmall() {
        prefix = "small"
        build()
    }

    private fun build(dark: Boolean = false) {
        val _ = ScreenShots.shotsDir()
        open(dark)
        tap(word(R.string.routines_create))
        shot("about")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Спина")
        settle()
        tap(word(R.string.common_continue))
        shot("flow-empty")
        tap(word(R.string.routines_add_exercise))
        // Further down the list than the window shows.
        val _ = compose.onAllNodesWithText(word(R.string.activity_bench_press)).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        settle()
        shot("count")
        tap(word(R.string.common_continue))
        shot("sets")
        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().indices.forEach {
            compose.onAllNodes(hasSetTextAction())[it].performTextInput("10")
            settle(200)
        }
        tap(word(R.string.common_save))
        shot("flow")
        tap(word(R.string.common_save))
        shot("saved")
    }

    @Test
    fun logged() {
        val _ = ScreenShots.shotsDir()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        compose.mainClock.autoAdvance = false
        val told = ChatJournalEvent(ChatJournalType.WORKOUT_LOG, ChatJournalSpan(0, 5, "жим"), sourceText = "жим")
        compose.setContent {
            Themed(dark = false) {
                PwnStage {
                    PwnSection(PwnGround.CORAL) {
                        PwnPage {
                            FreestyleLog(Modifier, told, LocalDate.now(), false, "FEMALE", { 120.0 }, { _, _ -> 1 }) {}
                        }
                    }
                }
            }
        }
        settle()
        shot("log")
    }

    private companion object {
        const val TEMPLATE = "Верх тела"
        const val COUNTED = "Жим и мост"
    }
}

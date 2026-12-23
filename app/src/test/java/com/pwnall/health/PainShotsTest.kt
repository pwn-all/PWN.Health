package com.pwnall.health

import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pain pages past the first look and a chat on its way, over [DemoRecord]. Runs only with -Pscreens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class PainShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private fun words(@StringRes id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun settle(ms: Int = 2_500) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun shot(name: String) = compose.shoot(ScreenShots.shotsDir(), name)

    private fun open(start: AppScreen, dark: Boolean = false) {
        val _ = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking { DemoRecord.fill(StepsDb.get(app), app.resources, "MALE") }
        val profile = DemoRecord.profile("MALE")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                MainNavigation(
                    profile = profile,
                    baseProfile = profile,
                    route = null,
                    onRouteHandled = {},
                    start = start,
                    startKind = "",
                )
            }
        }
        settle(4_000)
    }

    private fun tapIcon(@StringRes id: Int) {
        compose.onAllNodesWithContentDescription(words(id)).onFirst().performClick()
        settle()
    }

    private fun tap(text: String) {
        compose.onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
        settle()
    }

    /** A finger drawn over the window from one share of it to another. */
    private fun drag(from: Offset, to: Offset) {
        compose.onRoot().performTouchInput {
            swipe(
                Offset(width * from.x, height * from.y),
                Offset(width * to.x, height * to.y),
                durationMillis = 400,
            )
        }
        settle()
    }

    private val up = Offset(0.5f, 0.85f) to Offset(0.5f, 0.25f)

    @Test
    fun pages() {
        open(AppScreen.PAIN)
        shot("pain-1")
        repeat(4) {
            drag(up.first, up.second)
            shot("pain-1-down$it")
        }
    }

    @Test
    fun folds() {
        open(AppScreen.PAIN)
        drag(up.first, up.second)
        tap(words(R.string.insight_pain_training_title))
        tap(words(R.string.insight_pain_movement_title))
        shot("pain-folds")
    }

    @Test
    fun history() {
        open(AppScreen.PAIN)
        tapIcon(R.string.pain_history_title)
        shot("pain-history")
        tap("/10")
        shot("pain-entry")
        drag(up.first, up.second)
        shot("pain-entry-down")
        drag(Offset(0.5f, 0.4f), Offset(0.5f, 0.6f))
        shot("pain-entry-back")
        compose.onAllNodes(hasText(words(R.string.pain_intensity), substring = true) and hasClickAction())
            .onFirst().performClick()
        settle(800)
        shot("pain-entry-intensity")
        tap(words(R.string.pain_status))
        tap(words(R.string.pain_gone))
        shot("pain-entry-lasted")
    }

    @Test
    fun painting() {
        open(AppScreen.PAIN_ADD)
        drag(Offset(0.47f, 0.42f), Offset(0.53f, 0.44f))
        shot("pain-painted")
        drag(up.first, Offset(0.5f, 0.62f))
        shot("pain-asked")
    }

    @Test
    fun chat() {
        open(AppScreen.SYMPTOM_ADD)
        tap(words(R.string.pain_title))
        settle(4_000)
        shot("chat-pain")
        drag(Offset(0.45f, 0.6f), Offset(0.5f, 0.61f))
        drag(Offset(0.2f, 0.87f), Offset(0.2f, 0.3f))
        shot("chat-painted")
        compose.onAllNodes(hasContentDescription(words(R.string.symptom_chat_send)) and isEnabled())
            .onFirst().performClick()
        settle(5_000)
        shot("chat-sent")
        repeat(9) { step ->
            // Whatever is asked, its last chip; the rest of the steps have a slider or a knob to leave alone.
            drag(Offset(0.2f, 0.8f), Offset(0.2f, 0.4f))
            shot("chat-next-$step")
            val chips = compose.onAllNodes(isSelectable() or isToggleable())
            if (chips.fetchSemanticsNodes().isEmpty()) {
                drag(Offset(0.55f, 0.845f), Offset(0.7f, 0.845f))
            } else {
                chips.onLast().performClick()
            }
            settle(6_000)
        }
        tapIcon(R.string.symptom_chat_history)
        shot("chat-history")
    }

    /** The three pages at twice the letter size, in a language that runs from the right. */
    private fun large(start: AppScreen) {
        RuntimeEnvironment.setFontScale(2f)
        open(start)
        shot("large-$start")
        drag(up.first, up.second)
        shot("large-$start-down")
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h880dp-xhdpi")
    fun largePain() = large(AppScreen.PAIN)

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h880dp-xhdpi")
    fun largeEntry() = large(AppScreen.PAIN_ADD)

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h880dp-xhdpi")
    fun largeChat() = large(AppScreen.SYMPTOM_ADD)

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h880dp-xhdpi")
    fun fromTheRight() {
        open(AppScreen.PAIN)
        shot("right-pain")
    }

    @Test
    @Config(qualifiers = "ru-w880dp-h411dp-land-xhdpi")
    fun lying() {
        open(AppScreen.PAIN)
        shot("lying-pain")
    }

    @Test
    @Config(qualifiers = "ru-w880dp-h411dp-land-xhdpi")
    fun lyingEntry() {
        open(AppScreen.PAIN_ADD)
        shot("lying-entry")
        drag(up.first, up.second)
        shot("lying-entry-down")
    }

    @Test
    @Config(qualifiers = "ru-w880dp-h411dp-land-xhdpi")
    fun lyingChat() {
        open(AppScreen.SYMPTOM_ADD)
        shot("lying-chat")
    }
}

package com.pwnall.health

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The slider and the knob of a pain's questions: what stands on them is an answer only once the
 * person has touched it, and what they then leave them at is the answer that stays. Each of them is
 * told of a change and of the end of the touch separately, so a late word from the end of the touch
 * could put the old value back over the new one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class PainControlsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private var nrs by mutableStateOf<Int?>(null)
    private var lasted by mutableIntStateOf(PAIN_DURATIONS[4])
    private val told = mutableListOf<Int>()

    private fun text(res: Int) = RuntimeEnvironment.getApplication().getString(res)

    private fun slider() = compose.setContent {
        PwnFitTheme(darkTheme = false) { PainIntensity(nrs, { nrs = it }, onHeld = {}) {} }
    }

    private fun knob() = compose.setContent {
        PwnFitTheme(darkTheme = false) {
            PainLastedKnob(
                lasted,
                {
                    told += it
                    lasted = it
                },
                onHeld = {},
                label = null,
            ) {}
        }
    }

    private val unset get() = compose.onNodeWithContentDescription(text(R.string.pain_nrs_unset))
    private val dial get() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    @Test
    fun aTapWhereTheSliderRestsIsTheAnswerItRestsOn() {
        slider()
        unset.assertExists()
        assertNull(nrs)
        unset.performTouchInput { click(center.copy(x = width * 0.45f)) }
        compose.waitForIdle()
        assertEquals(DEFAULT_NRS, nrs)
        unset.assertDoesNotExist()
    }

    @Test
    fun aDragLeavesTheNumberItEndsOn() {
        slider()
        unset.performTouchInput { swipe(center.copy(x = width * 0.45f), centerRight, durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(10, nrs)
        // Short of the end: the slider's box is wider than the page by half a knob on either side.
        compose.onNodeWithContentDescription(text(R.string.pain_intensity))
            .performTouchInput { click(center.copy(x = width * 0.1f)) }
        compose.waitForIdle()
        assertEquals(1, nrs)
    }

    @Test
    fun aScreenReaderRecordsTheNumberUnderTheSlider() {
        slider()
        unset.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(DEFAULT_NRS, nrs)
    }

    @Test
    fun aTouchThatTurnsNothingGivesTheLengthTheKnobShows() {
        knob()
        dial.performTouchInput { click(topCenter.copy(y = height * 0.1f)) }
        compose.waitForIdle()
        assertEquals(listOf(PAIN_DURATIONS[4]), told)
        dial.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(PAIN_DURATIONS[4], PAIN_DURATIONS[4]), told)
    }

    @Test
    fun aTurnIsNotTakenBackWhenTheFingerLifts() {
        knob()
        dial.performTouchInput {
            swipe(topCenter.copy(y = height * 0.1f), centerRight.copy(x = width * 0.9f), durationMillis = 300)
        }
        compose.waitForIdle()
        assertTrue("the knob did not turn: $told", lasted > PAIN_DURATIONS[4])
        assertEquals(told.last(), lasted)
        assertEquals("the old length came back: $told", told.sorted(), told)
    }

    @Test
    fun aTurnPastTheShortestLengthIsNotTheLongest() {
        knob()
        dial.performTouchInput {
            swipe(topCenter.copy(y = height * 0.1f), centerLeft.copy(x = width * 0.1f), durationMillis = 300)
        }
        compose.waitForIdle()
        assertEquals(PAIN_DURATIONS.first(), lasted)
    }
}

package com.pwnall.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How far a page's sheet goes up over the field: as far as its rows need, and no further. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h913dp-xxhdpi", application = android.app.Application::class)
class SheetRiseTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private var rows by mutableStateOf(0.dp)

    /** A page whose sheet has [ROOM] for its rows while it rests. */
    @Composable
    private fun Page(content: @Composable () -> Unit) = MaterialTheme {
        PwnPage {
            Column(Modifier.fillMaxSize()) {
                PwnHero("Page", scene = RestScene, share = 0.42f)
                Column(Modifier.weight(1f).fillMaxWidth().testTag("room").panelVerticalScroll(rememberScrollState())) {
                    content()
                }
            }
        }
    }

    private fun open(over: Dp?) {
        compose.setContent { Page { Box(Modifier.fillMaxWidth().height(rows).testTag("rows")) } }
        compose.waitForIdle()
        val room = compose.onNodeWithTag("room").getUnclippedBoundsInRoot()
        rows = if (over == null) 40.dp else room.bottom - room.top + over
        compose.waitForIdle()
    }

    private fun top() = compose.onNodeWithTag("room").getUnclippedBoundsInRoot().top

    private fun swipe() {
        compose.onNodeWithTag("room").performTouchInput { swipeUp() }
        compose.waitForIdle()
    }

    @Test
    fun aSheetWhoseRowsAllFitStandsStill() {
        open(over = null)
        val rest = top()
        swipe()
        compose.onNodeWithTag("room").assertTopPositionInRootIsEqualTo(rest)
    }

    @Test
    fun aSheetRisesByWhatItHidesAndComesDownWhenItsRowsBecomeFewer() {
        open(over = 60.dp)
        val rest = top()
        swipe()
        assertEquals(60f, (rest - top()).value, 2f)
        val foot = compose.onNodeWithTag("rows").getUnclippedBoundsInRoot().bottom
        assertEquals(compose.onNodeWithTag("room").getUnclippedBoundsInRoot().bottom.value, foot.value, 2f)

        rows -= 40.dp
        compose.waitForIdle()
        assertEquals(20f, (rest - top()).value, 12f)
    }

    @Test
    fun aWheelTurnedInsideThePageDoesNotMoveTheSheet() {
        var year = 1990
        val years = (1900..2026).toList()
        compose.setContent {
            Page {
                Box(Modifier.fillMaxWidth().height(700.dp)) {
                    Box(Modifier.testTag("wheel")) { Wheel(years, year, Int::toString, { year = it }, {}) }
                }
            }
        }
        compose.waitForIdle()
        val rest = top()
        compose.onNodeWithTag("wheel").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(year > 1990)
        compose.onNodeWithTag("room").assertTopPositionInRootIsEqualTo(rest)
    }
}

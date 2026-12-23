package com.pwnall.health

import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import java.time.LocalDate

/**
 * The profile's pages, each opened from its own row, and each at its top and at its end. Runs only with
 * -Pscreens; with -Pscreens=settings,theme only the pages named.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class MeShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    /** A page's name in the pictures, and the rows pressed on the way to it from the profile. */
    private val pages: Map<String, List<Int>> = mapOf(
        "profile" to emptyList(),
        "medal" to listOf(0),
        "summary" to listOf(R.string.profile_summary_menu),
        "settings" to listOf(R.string.profile_settings),
        "theme" to listOf(R.string.profile_settings, R.string.theme_title),
        "security" to listOf(R.string.profile_settings, R.string.security_title),
        "about" to listOf(R.string.profile_settings, R.string.about_title),
        "data" to listOf(R.string.profile_local_data),
        "sources" to listOf(R.string.sources_title),
        "health" to listOf(R.string.health_title),
        "allergies" to listOf(R.string.health_title, R.string.allergy_title),
        "import" to listOf(R.string.import_apps_title),
    )

    private fun settle(ms: Int) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun press(@StringRes label: Int) {
        val app = RuntimeEnvironment.getApplication()
        val said = if (label == 0) app.getString(R.string.achievement_year_value, "500k") else app.getString(label)
        val row = compose.onAllNodes(
            hasClickAction() and (hasText(said) or hasContentDescription(said, substring = label == 0)),
        ).onFirst()
        val _ = runCatching { row.performScrollTo() }
        val _ = row.performSemanticsAction(SemanticsActions.OnClick)
        settle(3_500)
    }

    private fun shots(dark: Boolean, prefix: String) {
        val only = System.getProperty("screens.only").orEmpty().split(',').filter { it in pages }
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking { DemoRecord.fill(StepsDb.get(app), app.resources, "FEMALE") }
        val profile = DemoRecord.profile("FEMALE")
        var page by mutableStateOf("")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                CompositionLocalProvider(LocalAllergyAnswer provides profile.allergyAnswer()) {
                    key(page) {
                        MainNavigation(
                            profile = profile,
                            baseProfile = profile,
                            route = null,
                            onRouteHandled = {},
                            start = AppScreen.PROFILE,
                        )
                    }
                }
            }
        }
        only.ifEmpty { pages.keys.toList() }.forEach { name ->
            page = name
            settle(2_500)
            pages.getValue(name).forEach(::press)
            compose.shoot(dir, "$prefix-$name")
            repeat(8) {
                val _ = compose.onAllNodes(isRoot()).onLast()
                    .performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.4f, durationMillis = 300) }
                settle(400)
                if (it == 0) compose.shoot(dir, "$prefix-$name-b")
            }
            settle(600)
            compose.shoot(dir, "$prefix-$name-c")
        }
    }

    @Test fun light() = shots(dark = false, prefix = "me-light")

    @Test fun dark() = shots(dark = true, prefix = "me-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = shots(dark = false, prefix = "me-small")

    /** The windows that stand on their own, outside the app's navigation, and the drinks' dialogs. */
    private fun windows(dark: Boolean, prefix: String) {
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        val profile = DemoRecord.profile("FEMALE")
        val offered = offeredWidgetSlots(profile, LocalDate.now())
        val windows: Map<String, @Composable () -> Unit> = mapOf(
            "lock" to { LockFace {} },
            "unopened" to { RecordUnopened {} },
            "rationale" to { PwnWindow(PwnGround.AZURE) { HealthRationalePage(onPolicy = {}, onClose = {}) } },
            "widget" to { SlotPicker(offered.take(3), offered, onBack = {}) {} },
            "water" to { PwnSection(PwnGround.AZURE) { WidgetDrinkDialog(profile, WidgetRoute.WATER) {} } },
            "caffeine" to { PwnSection(PwnGround.COFFEE) { WidgetDrinkDialog(profile, WidgetRoute.CAFFEINE) {} } },
        )
        var shown by mutableStateOf(windows.keys.first())
        compose.mainClock.autoAdvance = false
        compose.setContent { Themed(dark = dark) { key(shown) { windows.getValue(shown)() } } }
        windows.keys.forEach {
            shown = it
            settle(2_500)
            compose.shoot(dir, "$prefix-$it")
        }
    }

    @Test fun windowsLight() = windows(dark = false, prefix = "win-light")

    @Test fun windowsDark() = windows(dark = true, prefix = "win-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi", fontScale = 1.5f)
    fun windowsSmall() = windows(dark = false, prefix = "win-small")
}

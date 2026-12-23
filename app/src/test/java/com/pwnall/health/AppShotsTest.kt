package com.pwnall.health

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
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

/**
 * Every page of the app through its own navigation, over [DemoRecord]. Runs only with -Pscreens; with
 * -Pscreens=HOME,ADD:EAT only the pages named, each as an [AppScreen] and, for the add tab, its form.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class AppShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val pages: List<String>
        get() = System.getProperty("screens.only").orEmpty().split(',').filter { it.isNotBlank() && it != "true" }
            .ifEmpty { AppScreen.entries.map { it.name } }

    /** The rows come off the database's own threads, and an endless scene never lets the page be idle. */
    private fun settle(ms: Int) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun shots(dark: Boolean, prefix: String, sex: String = "FEMALE", pulled: Boolean = false) {
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking { DemoRecord.fill(StepsDb.get(app), app.resources, sex) }
        val profile = DemoRecord.profile(sex)
        var page by mutableStateOf(pages.first())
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
                            start = AppScreen.valueOf(page.substringBefore(':')),
                            startKind = page.substringAfter(':', ""),
                        )
                    }
                }
            }
        }
        pages.forEach { next ->
            page = next
            settle(4_000)
            // By the margin, where no knob, wheel or ruler takes the finger.
            if (pulled) {
                repeat(3) {
                    compose.onRoot().performTouchInput {
                        swipe(Offset(width * 0.985f, height * 0.8f), Offset(width * 0.985f, height * 0.12f), 200)
                    }
                    settle(800)
                }
            }
            compose.shoot(dir, "$prefix-${next.replace(':', '-')}")
        }
    }

    @Test fun light() = shots(dark = false, prefix = "app-light")

    @Test fun dark() = shots(dark = true, prefix = "app-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = shots(dark = false, prefix = "app-small")

    /** Every page with its sheet pulled up as far as it goes: the last row at the foot, nothing under it. */
    @Test fun pulled() = shots(dark = false, prefix = "app-pulled", pulled = true)

    @Test
    @Config(qualifiers = "ru-w448dp-h998dp-xhdpi")
    fun pulledLarge() = shots(dark = false, prefix = "app-pulled-large", pulled = true)
}

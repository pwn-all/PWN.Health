package com.pwnall.health

import android.icu.text.CompactDecimalFormat
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.time.ZoneId
import java.util.Locale

/** The calendar's views and the level's pages one after another, over [DemoRecord]. Runs only with -Pscreens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class CalShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val res get() = RuntimeEnvironment.getApplication().resources

    private fun settle(ms: Int) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun tap(text: Int, vararg args: Any) {
        val word = res.getString(text, *args)
        // The last one: a sheet stands over the page whose words it repeats.
        compose.onAllNodes(hasText(word) or hasContentDescription(word)).onLast()
            .performSemanticsAction(SemanticsActions.OnClick)
        settle(2_500)
    }

    /** Down the page's own scroll. */
    private fun scroll(dp: Int) {
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
            .performSemanticsAction(SemanticsActions.ScrollBy) { by ->
                val _ = by(0f, dp * res.displayMetrics.density)
            }
        settle(800)
    }

    private fun open(start: AppScreen, dark: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking { DemoRecord.fill(StepsDb.get(app), app.resources, "FEMALE") }
        // More than one vital, for the tints of the readings' list.
        val cuff = (0..20).map { back ->
            val day = LocalDate.now().minusDays(back.toLong())
            JournalEntry(
                day = day.toString(),
                occurredAt = day.atTime(8, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                kind = KIND_MEASUREMENT,
                title = app.getString(R.string.measurement_log_title),
                calories = 0.0,
                measurementSource = "BLUETOOTH_BPS",
                measurementPayloadJson = JSONObject().put("schema", 1).put("systolicMmhg", 118 + back * 7 % 26)
                    .put("diastolicMmhg", 74 + back * 5 % 14).put("spo2Percent", 95 + back % 4).toString(),
            )
        }
        runBlocking { StepsDb.get(app).dao().insertJournalEntries(cuff) }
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
                        start = start,
                        startKind = "",
                    )
                }
            }
        }
        settle(4_000)
    }

    private fun calendar(prefix: String, dark: Boolean = false) {
        val dir = ScreenShots.shotsDir()
        fun shot(name: String) = compose.shoot(dir, "$prefix-$name")
        open(AppScreen.CALENDAR, dark)
        shot("day")
        scroll(420)
        shot("day-2")
        scroll(2000)
        shot("day-3")
        tap(R.string.poster_open)
        shot("poster-day")
        tap(R.string.common_back)
        tap(R.string.cal_whole_month)
        shot("month")
        tap(R.string.events_filter)
        shot("filter")
        tap(R.string.home_card_food)
        scroll(-3000)
        shot("filtered")
        tap(R.string.calendar_charts)
        shot("charts")
        scroll(3000)
        shot("charts-2")
        tap(R.string.poster_open)
        shot("poster-month")
        tap(R.string.common_back)
        tap(R.string.calendar_by_year)
        scroll(-3000)
        shot("year")
        scroll(3000)
        shot("year-2")
        tap(R.string.calendar_vitals)
        tap(R.string.calendar_by_month)
        scroll(-6000)
        shot("vitals")
        scroll(500)
        shot("vitals-2")
    }

    /** The first look of each view, for a window or a text size that is hard on them. */
    private fun glance(prefix: String) {
        val dir = ScreenShots.shotsDir()
        fun shot(name: String) = compose.shoot(dir, "$prefix-$name")
        open(AppScreen.CALENDAR, dark = false)
        shot("day")
        scroll(700)
        shot("day-2")
        scroll(5000)
        shot("day-3")
        tap(R.string.calendar_charts)
        scroll(-5000)
        shot("charts")
        scroll(500)
        shot("charts-2")
        tap(R.string.calendar_vitals)
        scroll(-5000)
        shot("vitals")
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h880dp-xhdpi")
    fun rightToLeft() = glance("cal-ar")

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(2f)
        glance("cal-big")
    }

    @Test
    @Config(qualifiers = "ru-w800dp-h360dp-xhdpi")
    fun lying() = glance("cal-land")

    private fun levels(prefix: String, dark: Boolean = false) {
        val dir = ScreenShots.shotsDir()
        fun shot(name: String) = compose.shoot(dir, "$prefix-$name")
        open(AppScreen.LEVELS, dark)
        shot("levels")
        scroll(1500)
        shot("levels-2")
        val short = CompactDecimalFormat.getInstance(Locale.getDefault(), CompactDecimalFormat.CompactStyle.SHORT)
        fun medal(threshold: Long) {
            compose.onAllNodes(hasText(short.format(threshold))).onLast()
                .performSemanticsAction(SemanticsActions.OnClick)
            settle(2_500)
        }
        medal(1_000_000)
        shot("medal")
        medal(3_000_000)
        shot("medal-ahead")
        medal(500_000)
        tap(R.string.poster_open)
        shot("medal-poster")
    }

    private fun metric(prefix: String) {
        val dir = ScreenShots.shotsDir()
        fun shot(name: String) = compose.shoot(dir, "$prefix-$name")
        open(AppScreen.METRIC, dark = false)
        shot("steps")
        scroll(2000)
        shot("steps-2")
        compose.onAllNodes(hasText(res.getString(R.string.activity_times))).onLast()
            .performSemanticsAction(SemanticsActions.OnClick)
        settle(500)
        scroll(2000)
        shot("steps-3")
        for ((name, tab) in listOf("burn" to R.string.home_card_calories, "food" to R.string.home_card_food)) {
            compose.onAllNodes(hasText(res.getString(tab)) and hasClickAction()).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick)
            settle(2_000)
            scroll(-3000)
            shot(name)
            scroll(3000)
            shot("$name-2")
        }
    }

    @Test fun levelsLight() = levels("lev")

    @Test fun levelsDark() = levels("lev-dark", dark = true)

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun levelsSmall() = levels("lev-small")

    @Test fun metricLight() = metric("met")

    @Test fun light() = calendar("cal")

    @Test fun dark() = calendar("cal-dark", dark = true)

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = calendar("cal-small")
}

package com.pwnall.health

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * The pages behind the lab results and the cycle: a marker's own page and its chart, the library, the
 * steps of adding a sheet, the calendar, and the cycle at the days it looks different on. Runs only
 * with -Pscreens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class LabShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val app get() = RuntimeEnvironment.getApplication()

    /** The rows come off the database's own threads, and an endless scene never lets the page be idle. */
    private fun settle(ms: Int = 2_000) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun open(screen: AppScreen, dark: Boolean = false, periods: List<Pair<Long, Long?>>? = null): File {
        val dir = ScreenShots.shotsDir()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        val profile = DemoRecord.profile("FEMALE")
        runBlocking {
            // The process has one database, which outlives each test's application.
            val db = StepsDb.get(app)
            withContext(Dispatchers.IO) { db.clearAllTables() }
            DemoRecord.fill(db, app.resources, "FEMALE")
            periods?.let { cycle(db, it) }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                CompositionLocalProvider(LocalAllergyAnswer provides profile.allergyAnswer()) {
                    MainNavigation(profile, profile, route = null, onRouteHandled = {}, start = screen)
                }
            }
        }
        settle(4_000)
        return dir
    }

    /** The demo's own periods replaced by [periods], each from and to so many days ago. */
    private suspend fun cycle(db: StepsDb, periods: List<Pair<Long, Long?>>) {
        val today = LocalDate.now()
        db.dao().allJournal().filter { it.kind == KIND_CYCLE || it.kind == KIND_CYCLE_END }
            .forEach { db.deleteJournalEvent(it.id) }
        periods.forEach { (from, to) ->
            db.logRememberedPeriod(app.resources, today.minusDays(from), to?.let(today::minusDays))
            val flow = listOf(CycleLog.FLOW_MEDIUM, CycleLog.FLOW_HEAVY, CycleLog.FLOW_LIGHT)
            flow.forEachIndexed { index, log ->
                val day = today.minusDays(from - index)
                if (!day.isAfter(today)) db.logCycleLog(cycleLogEntry(app.resources, log, "$day"), CycleSection.FLOW)
            }
        }
        val mucus = today.minusDays(2)
        db.logCycleLog(cycleLogEntry(app.resources, CycleLog.MUCUS_CREAMY, "$mucus"), CycleSection.MUCUS)
        db.logCycleLog(cycleLogEntry(app.resources, CycleLog.SPOTTING, "${mucus.minusDays(2)}"), CycleSection.FLOW)
    }

    private fun tapText(res: Int) = tap { compose.onAllNodesWithText(app.getString(res)).onFirst().performClick() }

    private fun tapIcon(res: Int) =
        tap { compose.onAllNodesWithContentDescription(app.getString(res)).onFirst().performClick() }

    private fun tap(act: () -> Unit) {
        act()
        settle()
    }

    private fun scroll() {
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.1f) }
        settle(1_000)
    }

    @Test
    fun marker() = markerPages(dark = false, "lab-light")

    @Test
    fun markerDark() = markerPages(dark = true, "lab-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun markerSmall() = markerPages(dark = false, "lab-small")

    private fun markerPages(dark: Boolean, prefix: String) {
        val dir = open(AppScreen.LABS, dark)
        scroll()
        compose.shoot(dir, "$prefix-list-scrolled")
        // By its action and not by a touch: the row may stand off the page after the scroll.
        val glucose = compose.onAllNodesWithText(app.getString(LabMarker.GLUCOSE.titleRes)).onFirst()
        tap { glucose.performSemanticsAction(SemanticsActions.OnClick) }
        compose.shoot(dir, "$prefix-marker")
        scroll()
        compose.shoot(dir, "$prefix-marker-scrolled")
        tapIcon(R.string.m3_labs_open_chart)
        compose.shoot(dir, "$prefix-marker-chart")
    }

    @Test
    fun library() {
        val dir = open(AppScreen.LABS)
        repeat(6) { scroll() }
        compose.shoot(dir, "lab-light-list-end")
        compose.onAllNodesWithText(app.getString(R.string.lab_library_open)).onFirst().performScrollTo()
        tapText(R.string.lab_library_open)
        compose.shoot(dir, "lab-light-library")
    }

    @Test fun adding() = addPages(dark = false, "add-light")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun addingSmall() = addPages(dark = false, "add-small")

    @Test fun addingDark() = addPages(dark = true, "add-dark")

    private fun addPages(dark: Boolean, prefix: String) {
        val dir = open(AppScreen.LABS_ADD, dark)
        compose.shoot(dir, "$prefix-1-type")
        tapText(R.string.labs_sample_blood)
        compose.shoot(dir, "$prefix-2-method")
        tapText(R.string.lab_add_manual)
        compose.shoot(dir, "$prefix-3-form")
        tapIcon(R.string.common_back)
        tapText(R.string.lab_add_photo)
        compose.shoot(dir, "$prefix-3-photo")
    }

    @Test fun fertile() = cyclePages(dark = false, "cycle-light")

    @Test fun fertileDark() = cyclePages(dark = true, "cycle-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun fertileSmall() = cyclePages(dark = false, "cycle-small")

    @Test
    @Config(qualifiers = "ar-w411dp-h880dp-xhdpi")
    fun fertileArabic() = cyclePages(dark = false, "cycle-ar")

    @Test
    @Config(qualifiers = "ru-w411dp-h880dp-xhdpi", fontScale = 2f)
    fun fertileLarge() = cyclePages(dark = false, "cycle-large")

    private fun cyclePages(dark: Boolean, prefix: String) {
        val dir = open(AppScreen.CYCLE, dark, listOf(95L to 91L, 67L to 63L, 39L to 35L, 11L to 7L))
        compose.shoot(dir, "$prefix-1")
        repeat(3) {
            scroll()
            compose.shoot(dir, "$prefix-${it + 2}")
        }
        tapIcon(R.string.cycle_calendar_title)
        compose.shoot(dir, "$prefix-calendar")
        repeat(2) { scroll() }
        compose.shoot(dir, "$prefix-calendar-end")
    }

    /** A phone on its side: too short for the ring and the month, which has to be somewhere all the same. */
    @Test
    @Config(qualifiers = "ru-w780dp-h360dp-land-xhdpi")
    fun fertileSideways() = cyclePages(dark = false, "cycle-land")

    @Test
    fun running() {
        val dir = open(AppScreen.CYCLE, periods = listOf(86L to 82L, 58L to 54L, 30L to 26L, 2L to null))
        compose.shoot(dir, "cycle-running")
    }

    @Test
    fun quiet() {
        val dir = open(AppScreen.CYCLE, periods = listOf(200L to 196L, 172L to 168L, 140L to 136L))
        compose.shoot(dir, "cycle-quiet")
    }

    @Test
    fun first() {
        val dir = open(AppScreen.CYCLE, periods = emptyList())
        compose.shoot(dir, "cycle-first")
    }

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun firstSmall() {
        val dir = open(AppScreen.CYCLE, periods = emptyList())
        compose.shoot(dir, "cycle-first-small")
    }
}

package com.pwnall.health

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.res.Resources
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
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
import java.time.ZoneId

/**
 * The pages behind an icon or a button of the breathing, mood, work and intimate pages, and the states
 * those pages pass through, over [DemoRecord]. Runs only with -Pscreens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = Application::class)
class MindShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private fun settle(ms: Int) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    /**
     * The way to a page: where it starts, what is in the record by then, and each step of it — the word or
     * the icon's name that is pressed — with the picture taken after it. A step without a picture is null.
     */
    private class Way(
        val page: AppScreen,
        vararg val steps: Pair<Int, String?>,
        val sex: String = "FEMALE",
        val before: suspend (StepsDb, Resources) -> Unit = { _, _ -> },
    )

    private val ways = listOf(
        Way(AppScreen.BREATHING, R.string.breathing_tab_stats to "breathstat"),
        Way(AppScreen.BREATHING, R.string.breathing_start to "breathrun"),
        Way(AppScreen.WORK, R.string.intimate_charts_title to "workstats"),
        Way(AppScreen.WORK, R.string.work_history_title to "workhist", R.string.work_add_past to "worksess"),
        Way(AppScreen.WORK, R.string.work_settings_title to "workset"),
        Way(AppScreen.WORK, R.string.work_start to "workrun"),
        Way(AppScreen.INTIMATE, R.string.cycle_sex_protected to "intimate", sex = "MALE", before = ::acts),
        Way(
            AppScreen.INTIMATE,
            R.string.intimate_history_title to "intims",
            R.string.cycle_sex_unprotected to "intimone",
        ),
        Way(AppScreen.INTIMATE, R.string.intimate_charts_title to "intimstats", sex = "MALE"),
        Way(AppScreen.MOOD, R.string.mood_save_action to "mooddone"),
    )

    /** Twelve weeks of acts, and of mornings with an answer. */
    private suspend fun acts(db: StepsDb, strings: Resources) {
        val today = LocalDate.now()
        repeat(80) { back ->
            val day = today.minusDays(back.toLong())
            val at = day.atTime(22, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val act = IntimateAct.entries[back / 5 % 3]
            val notes = if (back % 15 == 0) listOf(SexNote.LOW_DESIRE) else emptyList()
            if (back % 5 == 0 && back > 0) {
                val _ = db.saveJournalEvent(actEntry(strings, act, day, notes).copy(occurredAt = at))
            }
            val check = MorningCheck(MorningErection.entries[back * 7 % 3], at - 15 * 3_600_000L, WakeSource.TYPED)
            if (back > 0) {
                val _ = db.saveJournalEvent(morningCheckEntry(strings, day, check))
            }
        }
    }

    /** A week of apps opened, as Android's own log has it. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun apps(app: Application) {
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        val log = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        val now = System.currentTimeMillis()
        val used = listOf(
            "com.zhiliaoapp.musically" to 47,
            "com.instagram.android" to 32,
            "org.telegram.messenger" to 21,
        )
        repeat(8) { back ->
            used.forEachIndexed { index, (name, minutes) ->
                val from = now - (7 - back) * 86_400_000L - (index + 1) * 3_600_000L
                val long = (minutes - (7 - back) * 3) * 60_000L
                log.addEvent(name, from, UsageEvents.Event.ACTIVITY_RESUMED)
                log.addEvent(name, from + long, UsageEvents.Event.ACTIVITY_PAUSED)
            }
        }
    }

    private fun shots(dark: Boolean, prefix: String) {
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        val db = StepsDb.get(app)
        WorkManager.initialize(app, Configuration.Builder().build())
        runBlocking { DemoRecord.fill(db, app.resources, "FEMALE") }
        apps(app)
        val shown = ways + Way(AppScreen.SCREEN_TIME)
        var at by mutableIntStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val profile = DemoRecord.profile(shown[at].sex)
            Themed(dark = dark) {
                CompositionLocalProvider(LocalAllergyAnswer provides profile.allergyAnswer()) {
                    key(at) {
                        MainNavigation(
                            profile = profile,
                            baseProfile = profile,
                            route = null,
                            onRouteHandled = {},
                            start = shown[at].page,
                            startKind = "",
                        )
                    }
                }
            }
        }
        shown.forEachIndexed { index, way ->
            runBlocking {
                db.dao().saveProfile(DemoRecord.profile(way.sex))
                way.before(db, app.resources)
            }
            at = index
            settle(3_000)
            if (way.steps.isEmpty()) compose.shoot(dir, "$prefix-${way.page.name}")
            way.steps.forEach { (name, shot) ->
                val text = app.getString(name)
                compose.onAllNodes(hasText(text) or hasContentDescription(text)).onFirst().performTouchInput { click() }
                settle(3_000)
                shot?.let { compose.shoot(dir, "$prefix-$it") }
            }
        }
    }

    @Test fun light() = shots(dark = false, prefix = "mind-light")

    @Test fun dark() = shots(dark = true, prefix = "mind-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = shots(dark = false, prefix = "mind-small")
}

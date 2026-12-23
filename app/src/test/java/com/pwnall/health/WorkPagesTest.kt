package com.pwnall.health

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.location.LocationManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the work pages and the widget's face show and ask for, composed on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class WorkPagesTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val context: Context = RuntimeEnvironment.getApplication()

    /** Stopped at the cap in Tokyo on the 3rd, looked at from Los Angeles: the card names the 3rd. */
    @Test
    fun aCappedSessionsCardNamesTheDayItWasWorked() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val from = LocalDate.of(2026, 3, 3).atTime(8, 0).atZone(tokyo).toInstant().toEpochMilli()
        val row = checkNotNull(workEntry(listOf(WorkSegment(from, from + WORK_CAP_MS)), "Work", tokyo, capped = true))
            .copy(zoneOffsetSeconds = 9 * 3_600)
        val format = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
        compose.setContent {
            ScreenShots.Themed(dark = false) { WorkCappedCard(row, format, ZoneId.of("America/Los_Angeles")) {} }
        }
        compose.onNodeWithText("3 March", substring = true).assertIsDisplayed()
    }

    /**
     * The widget has one alarm, and while the word a tap leaves is up it is the one that takes the word away.
     * Once it has, the face asks to be drawn again in ten minutes, or its net time would stand still.
     */
    @Test
    fun theFaceAsksForItsNextDrawingOnceTheFlashHasGone() {
        val now = System.currentTimeMillis()
        WidgetClock.clearAsked(widgetClockAction(KIND_WORK))
        fun store(flashUntil: Long) = context.getSharedPreferences("work_clock", Context.MODE_PRIVATE)
            .edit(commit = true) {
                putString("state", WorkState.RUNNING.name)
                putLong("sessionStart", now)
                putLong("openSince", now)
                putLong("flashUntil", flashUntil)
            }
        store(flashUntil = now + 3_600_000L)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        var refreshes by mutableIntStateOf(0)
        var clock by mutableStateOf(WorkClock.snapshot(context))
        compose.setContent { KeepWorkFaceFresh(context, clock, refreshes) }
        compose.waitForIdle()
        assertNull(alarms.peekNextScheduledAlarm())

        store(flashUntil = 0L)
        clock = WorkClock.snapshot(context)
        refreshes++
        compose.waitForIdle()
        assertEquals(10L, (checkNotNull(alarms.peekNextScheduledAlarm()).triggerAtMs - now) / 60_000L)
    }

    /** With location off for the phone the first Save finds nothing, and the page says why, with the way to it. */
    @Test
    fun aSaveWithLocationOffSaysItIsOff() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        WorkPlaceStore.forget(context)
        var locating by mutableStateOf(false)
        compose.setContent {
            ScreenShots.Themed(dark = false) { WorkPlaceSection(locating, { locating = it }, onFlash = {}) }
        }
        val off = context.getString(R.string.work_place_access_location_body)
        compose.onNodeWithText(off).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.work_place_save)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(off).assertExists()
    }

    /** Beside each mean the days it is made of, which are fewer than the days worked. */
    @Test
    fun theLongDaysCardSaysHowManyDaysAreBehindEachMean() {
        val monday = LocalDate.of(2026, 3, 2)
        val zone = ZoneId.of("Europe/Berlin")
        fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val rows = (0L until 5L).map(monday::plusDays).flatMap { day ->
            val shift = checkNotNull(workEntry(listOf(WorkSegment(at(day, 8), at(day, 18))), "Work", zone))
            val evening = moodEntry({ "Mood" }, Mood.FUN, null, day).copy(occurredAt = at(day, 20))
            listOfNotNull(shift, evening.takeIf { day < monday.plusDays(3) })
        }
        val found = workDayComparisons(rows, monday..monday.plusDays(6), zone, longDayMinutes = 600)
        compose.setContent {
            ScreenShots.Themed(dark = false) { LongWorkDaysCard(found, "10 h", alcohol = false, Locale.ENGLISH) }
        }
        val name = context.getString(R.string.report_work_long_days)
        val mean = context.getString(R.string.insight_mood_value, "5")
        val days = context.resources.getQuantityString(R.plurals.count_days, 3, 3)
        compose.onNodeWithContentDescription("$name: $mean · $days").assertExists()
    }

    /** Nobody without a usual day off is told they worked on none of none. */
    @Test
    fun theDaysOffMeterNeedsADayOff() {
        val monday = LocalDate.of(2026, 3, 2)
        val zone = ZoneId.of("Europe/Berlin")
        val rows = (0L until 35L).map { day ->
            val from = monday.plusDays(day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            checkNotNull(workEntry(listOf(WorkSegment(from, from + 8 * 3_600_000L)), "Work", zone))
        }
        var daysOff by mutableStateOf(emptySet<DayOfWeek>())
        compose.setContent {
            val insights = workInsights(rows, monday.plusDays(35), zone, daysOff, WORK_LONG_DAY_DEFAULT_MINUTES)
            ScreenShots.Themed(dark = false) { WorkCountsCard(insights, "10 h", Locale.ENGLISH) }
        }
        val label = context.getString(R.string.report_work_days_off)
        compose.onNodeWithContentDescription(label, substring = true).assertDoesNotExist()
        daysOff = setOf(DayOfWeek.SUNDAY)
        compose.waitForIdle()
        compose.onNodeWithContentDescription(label, substring = true).assertExists()
    }
}

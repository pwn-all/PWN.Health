package com.pwnall.health

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

/** What the workout pages are drawn from: the packed movements, their steps in words, the weeks of the history. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class GymPagesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun `every packed movement belongs to an exercise and has a line for each step`() {
        val poses = Poses.of(app)
        assertEquals(42, poses.size)
        poses.forEach { (name, pose) ->
            val spec = ACTIVITY_CATALOG.first { it.code.lowercase(Locale.ROOT) == name }
            val words = app.resources.getStringArray(checkNotNull(spec.technique()) { name })
            assertEquals(name, pose.steps, words.size)
            assertTrue(name, words.none(String::isBlank))
        }
    }

    @Test
    fun `an unpacked movement stays on its own grid`() {
        Poses.of(app).values.forEach { pose ->
            val pitch = pose.pitch(360f, 360f)
            assertEquals(0, pitch % 2)
            for (step in 0 until pose.steps) {
                for (dot in 0 until pose.dots) {
                    assertTrue(pose.name, pose.x(step, dot) * pitch in 0f..pose.wide(pitch.toFloat()) + pitch)
                    assertTrue(pose.name, pose.level(step, dot) in 0..127)
                }
            }
        }
    }

    @Test
    fun `only an exercise with no drawing has no steps`() {
        ACTIVITY_CATALOG.filter { it.howTo() != null }.forEach { assertNotNull(it.code, it.technique()) }
        val undrawn = ACTIVITY_CATALOG.filter { it.code.lowercase(Locale.ROOT) !in Poses.of(app) }
        assertTrue(undrawn.isNotEmpty())
        undrawn.forEach { assertNull(it.code, it.technique()) }
    }

    @Test
    fun `a point is inside a shape or it is not`() {
        val notch = listOf(Offset(0f, 0f), Offset(4f, 0f), Offset(4f, 4f), Offset(2f, 1f), Offset(0f, 4f))
        assertTrue(inside(notch, 0.5f, 1f))
        assertFalse(inside(notch, 2f, 3f))
        assertFalse(inside(notch, 5f, 1f))
    }

    @Test
    fun `weeks begin on the locale's own day and this one is the last`() {
        val wednesday = LocalDate.of(2026, 12, 23)
        assertEquals(LocalDate.of(2026, 12, 21), historyWeeks(wednesday, Locale.GERMANY).last())
        assertEquals(LocalDate.of(2026, 12, 20), historyWeeks(wednesday, Locale.US).last())
        assertEquals(LocalDate.of(2026, 10, 5), historyWeeks(wednesday, Locale.GERMANY).first())
    }

    @Test
    fun `the rows of one session are one workout`() {
        fun row(id: Long, at: Long, session: String?) = JournalEntry(
            id = id,
            day = "2026-12-21",
            occurredAt = at,
            kind = KIND_ACTIVITY,
            title = "Row $id",
            calories = 100.0,
            subtitle = session.orEmpty(),
            durationMinutes = 10.0,
        )
        val past = pastWorkouts(app.resources, listOf(row(1, 1, "Push #1"), row(2, 2, "Push #1"), row(3, 3, null)))
        assertEquals(2, past.size)
        assertEquals(20.0, past.first { it.name == "Push #1" }.minutes, 0.0)
    }
}

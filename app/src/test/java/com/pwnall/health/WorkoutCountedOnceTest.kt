package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Where a workout saved from the form is filed, what the phone counted into it, and how many a day had. */
class WorkoutCountedOnceTest {
    private val day = LocalDate.of(2026, 11, 3)

    private fun row(at: String, minutes: Double, title: String = "", key: String? = null, code: String = "SQUATS") =
        JournalEntry(
            day = day.toString(),
            occurredAt = Instant.parse("${day}T$at:00Z").toEpochMilli(),
            kind = KIND_ACTIVITY,
            title = code,
            subtitle = title,
            calories = 50.0,
            activityCode = code,
            durationMinutes = minutes,
            healthConnectRecordKey = key,
        )

    /** Noon says that the hour is not known; a machine's is known, and so is that of a glass of water. */
    @Test
    fun aWorkoutOfAnotherDayStandsAtItsNoon() {
        val now = LocalDateTime.of(2026, 11, 5, 21, 40)
        fun at(kind: String, chosen: LocalDate?, ended: LocalDateTime? = null) =
            recordingMoment(kind, chosen, ended?.toInstant(ZoneOffset.UTC)?.toEpochMilli(), now, ZoneOffset.UTC)

        assertEquals(now, at(KIND_ACTIVITY, null))
        assertEquals(now, at(KIND_ACTIVITY, now.toLocalDate()))
        assertEquals(day.atTime(12, 0), at(KIND_ACTIVITY, day))
        assertEquals(day.atTime(21, 40), at("WATER", day))
        // Saved forty minutes after the belt stopped, or the morning after it did.
        assertEquals(now.minusMinutes(40), at(KIND_ACTIVITY, null, now.minusMinutes(40)))
        assertEquals(day.atTime(23, 50), at(KIND_ACTIVITY, day, day.atTime(23, 50)))
    }

    @Test
    fun setsCountedByThePhoneAddUpUntilTheirBoxesAreTypedOver() {
        val one = PhoneCounted().then(10, "", "")
        assertEquals(1 to 10, one.sets to one.each)
        val two = one.then(8, "1", "10")
        assertEquals(2 to 9, two.sets to two.each)
        assertEquals(PhoneCounted(3, 24), two.then(6, "2", "9"))
        assertEquals(PhoneCounted(1, 6), two.then(6, "4", "9"))
    }

    @Test
    fun aMachinesNumbersStayWithWhatIsDoneOnIt() {
        val belt = """{"schema":1,"machineType":"TREADMILL","totalEnergyKcal":322}"""
        assertTrue(frameMayBe(belt, "WALK"))
        assertFalse(frameMayBe(belt, "YOGA"))
        assertFalse(frameMayBe("", "WALK"))
    }

    /** The form's superset is one workout and two walks are two; a file's name is no session kept here. */
    @Test
    fun aDaysWorkoutsAreCountedByWhatWasDoneTogether() {
        assertEquals(1, listOf(row("10:10", 10.0), row("10:20", 10.0, code = "LUNGES")).workoutCount())
        assertEquals(2, listOf(row("08:30", 30.0), row("18:30", 30.0)).workoutCount())
        val push = listOf("10:10", "10:20").map { row(it, 10.0, title = "Push #1") }
        assertNotNull(push.first().session)
        assertEquals(2, (push + row("18:30", 30.0)).workoutCount())
        assertNull(push.first().copy(healthConnectRecordKey = "File import:Strong:2026-11-03T100000:Squat").session)
    }
}

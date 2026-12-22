package com.pwnall.health

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * One night can arrive several times over — the watch's own session, the session its companion
 * app republished, and the phone's guess from screen use — and the journal must not show all of
 * them: 21:05→6:25 next to 23:54→4:42 next to 22:55→4:51.
 */
class SleepImportTest {
    private fun night(source: String?, id: Long) = JournalEntry(
        id = id,
        day = "2026-08-01",
        occurredAt = id,
        kind = "MEASUREMENT",
        title = "Sleep",
        calories = 0.0,
        sleepStartAt = 0,
        sleepEndAt = 60_000,
        measurementSource = source,
    )

    /** What a session of the very hours of [night] does to the rows the day holds. */
    private fun replacedBy(recorded: List<JournalEntry>, startMs: Long = 0, endMs: Long = 60_000) =
        sleepGuessesToReplace(recorded, startMs, endMs)

    /** The nap after lunch is filed under the same day, and is no account of the night: neither gives way. */
    @Test
    fun aNapAndTheNightBeforeItStandSideBySide() {
        val lunch = 100 * 60_000L
        val nap = night("HEALTH_CONNECT", 2).copy(sleepStartAt = lunch, sleepEndAt = lunch + 60_000)

        assertEquals(emptyList<JournalEntry>(), replacedBy(listOf(night(PHONE_ESTIMATE, 1)), lunch, lunch + 60_000))
        assertEquals(listOf(1L), replacedBy(listOf(night(PHONE_ESTIMATE, 1), nap))?.map(JournalEntry::id))
    }

    @Test
    fun anEmptyNightTakesTheMeasurement() {
        val replaced = replacedBy(emptyList())

        assertTrue(replaced!!.isEmpty())
    }

    @Test
    fun aMeasurementReplacesTheGuessMadeFromScreenUse() {
        val replaced = replacedBy(listOf(night("PHONE_USAGE_ESTIMATE", 1)))

        assertEquals(listOf(1L), replaced?.map(JournalEntry::id))
    }

    @Test
    fun aNightThatAlreadyHasAMeasurementIsLeftAlone() {
        assertNull(replacedBy(listOf(night("HEALTH_CONNECT", 1))))
        assertNull(replacedBy(listOf(night("MANUAL", 1))))
        assertNull(
            replacedBy(listOf(night("PHONE_USAGE_ESTIMATE", 1), night("HEALTH_CONNECT", 2))),
        )
    }

    // A session in Health Connect goes on changing after an exchange has read it: the night met at
    // a quarter to five as 23:54→04:42 is longer by breakfast, and must not stay as it was first read.

    private val watchMarker = "Health Connect:com.example.watch:night-1"

    private fun imported(id: Long, marker: String, minutes: Long) =
        night("HEALTH_CONNECT", id).copy(sleepEndAt = minutes * 60_000, healthConnectRecordKey = marker)

    /** What the watch's session, [minutes] long from the same start, does to the rows its night holds. */
    private fun offered(recorded: List<JournalEntry>, minutes: Long) =
        sleepRowsToReplace(recorded, watchMarker, startMs = 0, endMs = minutes * 60_000)

    /** Nothing is replaced and the record goes on, to be refreshed in the row it was imported into. */
    @Test
    fun aNightReadEarlyLetsItsOwnRecordThroughAgain() {
        val replaced = offered(listOf(imported(1, watchMarker, 288)), minutes = 456)

        assertTrue(replaced!!.isEmpty())
    }

    /** A year of nights is read on every exchange, and one that has not moved is not written again. */
    @Test
    fun aNightThatHasNotMovedIsLeftAsItStands() {
        assertNull(offered(listOf(imported(1, watchMarker, 288)), minutes = 288))
    }

    @Test
    fun anImportedNightGivesWayToALongerSession() {
        val early = imported(1, "Health Connect:com.example.watch:night-0", 288)
        val guess = night("PHONE_USAGE_ESTIMATE", 2)

        val replaced = offered(listOf(early, guess), minutes = 456)

        assertEquals(setOf(1L, 2L), replaced?.map(JournalEntry::id)?.toSet())
        // A session no longer than the one standing is a piece of it.
        assertNull(offered(listOf(early), minutes = 288))
    }

    /** The night that arrives after a nap, or as the second half after a waking, leaves the other be. */
    @Test
    fun anImportedSleepOfOtherHoursIsNotOutgrown() {
        val lunch = 600 * 60_000L
        val nap = imported(1, "Health Connect:com.example.watch:nap", 0)
            .copy(sleepStartAt = lunch, sleepEndAt = lunch + 60 * 60_000)

        assertEquals(emptyList<JournalEntry>(), offered(listOf(nap), minutes = 456))
    }

    /** The watch's own session, longer now, may have grown over the guess that stood beside it. */
    @Test
    fun aSessionThatGrewOverAGuessReplacesIt() {
        val guess = night(PHONE_ESTIMATE, 2).copy(sleepStartAt = 400 * 60_000L, sleepEndAt = 460 * 60_000L)

        assertEquals(listOf(2L), offered(listOf(imported(1, watchMarker, 288), guess), 456)?.map(JournalEntry::id))
        assertNull(offered(listOf(imported(1, watchMarker, 456), guess), 456))
        // Or over the shorter session another record brought; one longer than it stays.
        val other = guess.copy(measurementSource = "HEALTH_CONNECT", healthConnectRecordKey = "Health Connect:a:b")
        assertEquals(listOf(2L), offered(listOf(imported(1, watchMarker, 288), other), 456)?.map(JournalEntry::id))
        val longer = other.copy(sleepEndAt = 1000 * 60_000L)
        assertNull(offered(listOf(imported(1, watchMarker, 288), longer), 456))
    }

    /** A night deleted here is not brought back in pieces, nor does a deleted piece keep the night out. */
    @Test
    fun aPieceOfADeletedNightIsThatNight() {
        fun at(hour: Int) = Instant.ofEpochSecond(hour * 3_600L)
        val night = at(23) to at(31)
        val half = at(23) to at(27)

        assertTrue(mostlyWithin(night, half))
        assertFalse(mostlyWithin(half, night))
        assertFalse(mostlyWithin(night, at(37) to at(38)))
    }

    /** Pieces of a night go to its longest account; a second half after a waking, and the nap, are their own. */
    @Test
    fun everyStretchOfSleepIsTakenOnceByItsLongestAccount() {
        fun session(from: String, to: String) = SleepSessionRecord(
            startTime = Instant.parse("2026-08-0$from:00Z"),
            startZoneOffset = null,
            endTime = Instant.parse("2026-08-0$to:00Z"),
            endZoneOffset = null,
            metadata = Metadata.manualEntry(),
        )
        val first = session("1T23:00", "2T02:00")
        val second = session("2T02:10", "2T07:00")
        val piece = session("2T03:00", "2T05:00")
        val nap = session("2T13:00", "2T14:00")

        fun offered(vararg sessions: SleepSessionRecord, store: (SleepSessionRecord) -> Boolean?) = buildSet {
            val _ = runBlocking {
                takeLongestFirst(sessions.toList()) { session -> store(session).also { if (it != null) add(session) } }
            }
        }
        assertEquals(setOf(first, second, nap), offered(first, piece, second, nap) { true })
        val whole = session("1T22:50", "2T07:05")
        assertEquals(setOf(whole, nap), offered(first, piece, second, nap, whole) { true })
        // Its first hours typed in by hand, the whole night is refused, and the second half still comes.
        val typedTill = Instant.parse("2026-08-02T02:05:00Z")
        val beside = offered(first, piece, second, nap, whole) { if (it.startTime < typedTill) null else false }
        assertEquals(setOf(second, nap), beside)
    }

    /** What no reader takes for a sleep, a session of days an early version let in, holds no hours. */
    @Test
    fun aBrokenRowKeepsNoNightOut() {
        val days = night("HEALTH_CONNECT", 1).copy(sleepEndAt = 26 * 3_600_000L)

        assertEquals(emptyList<JournalEntry>(), offered(listOf(days), minutes = 456))
    }

    /** A night typed in, corrected by hand or restored as this app's own is the person's, whatever arrives. */
    @Test
    fun aNightThePersonSettledIsLeftAloneHoweverLongTheSession() {
        val corrected = imported(1, "Health Connect:com.example.watch:night-0", 288).copy(editedAt = 1)

        assertNull(offered(listOf(corrected), minutes = 456))
        assertNull(offered(listOf(night("MANUAL", 1)), minutes = 456))
        assertNull(offered(listOf(night(null, 1)), minutes = 456))
    }

    // The day's heart rate is filed under its day and names no record, so nothing reports its
    // samples deleted at their source: a day is lost when they were there last time and are gone now.

    private fun day(date: String): LocalDate = LocalDate.parse(date)

    private fun dailyRate(id: Long, date: String) = night("HEALTH_CONNECT", id).copy(
        day = date,
        sleepStartAt = null,
        sleepEndAt = null,
        measurementHeartRateBpm = 61,
        healthConnectRecordKey = dailyHeartRateMarker(day(date)),
    )

    @Test
    fun aDayIsLostWhenItsSamplesWereThereLastTimeAndAreGoneNow() {
        val before = setOf(day("2026-08-03"), day("2026-08-04"), day("2026-08-05"))

        val lost = heartDaysLost(before, now = setOf(day("2026-08-05")), windowOpens = day("2026-08-03"))

        // Not the 3rd: the read began part-way through it, so its silence says nothing.
        assertEquals(setOf(day("2026-08-04")), lost)
    }

    /** A rate a backup or a phone transfer brought was never this Health Connect's to lose. */
    @Test
    fun aDayHealthConnectWasNeverSeenToHoldIsNotLost() {
        val lost = heartDaysLost(before = emptySet(), now = emptySet(), windowOpens = day("2026-08-01"))

        assertTrue(lost.isEmpty())
    }

    @Test
    fun aLostDaysImportedRateGoesAndNothingElseOfTheDayDoes() {
        val rate = dailyRate(1, "2026-08-04")
        val corrected = dailyRate(2, "2026-08-04").copy(editedAt = 1)
        val typed = dailyRate(3, "2026-08-04").copy(healthConnectRecordKey = null)
        val otherDay = dailyRate(4, "2026-08-05")

        val standing = listOf(rate, corrected, typed, otherDay)

        val vanished = vanishedDailyHeartRates(standing, lost = setOf(day("2026-08-04")))

        assertEquals(listOf(1L), vanished.map(JournalEntry::id))
    }

    /**
     * Held in memory, the days would go with the process, and samples deleted before the next one
     * began would leave their rows for good. They are written down where no transfer carries them.
     */
    @Test
    fun theDaysARateWasFoundOnOutliveTheProcessAndStayOnThePhone() {
        val file = java.io.File.createTempFile("heart-days", null).apply { deleteOnExit() }

        keepHeartDaysOffered(file, setOf(day("2026-08-05"), day("2026-08-04")))
        assertEquals(setOf(day("2026-08-04"), day("2026-08-05")), heartDaysOfferedIn(file))
        // A first exchange, or a file the disk lost, has seen no day.
        file.delete()
        assertTrue(heartDaysOfferedIn(file).isEmpty())

        val sync = java.io.File("src/main/java/com/pwnall/health/HealthSync.kt").readText()
        assertTrue("java.io.File(context.noBackupFilesDir, HEART_DAYS_FILE)" in sync)
    }
}

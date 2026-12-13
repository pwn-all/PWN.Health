package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ReReviewFixesRegressionTest {
    private val today = LocalDate.of(2026, 9, 25)
    private val utc = ZoneId.of("UTC")

    private fun boxes(vararg rows: List<String>): List<TextBox> = rows.flatMapIndexed { y, cells ->
        cells.mapIndexed { x, text ->
            val start = if (x == 0) 0 else 260 + (x - 1) * 150
            TextBox(Box(start, y * 40, start + if (x == 0) 220 else 120, y * 40 + 18), text)
        }
    }

    @Test
    fun concept2Pm5ResetsStalePowerAndEnergyWhenNewWorkoutStartsWithAdditionalStatusOne() {
        val acc = Concept2Pm5Accumulator()
        val general1 = ByteArray(19).apply {
            this[0] = 0x10 // 100.00 s (10000 = 0x2710)
            this[1] = 0x27
            this[3] = 0xE8.toByte() // 100.0 m (1000 = 0x03E8)
            this[4] = 0x03
        }
        val status2 = ByteArray(20).apply {
            this[0] = 0x10
            this[1] = 0x27
            this[4] = 0xC8.toByte() // 200 W
            this[6] = 0x64 // 100 kcal
        }
        val status1New = ByteArray(17).apply {
            this[0] = 0x64 // 1.00 s — new workout starts here without distanceMeters
        }
        val generalNew = ByteArray(19).apply {
            this[0] = 0x64 // 1.00 s, 0 m
        }

        acc.update(BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.generalStatusUuid, general1)!!)
        val first = acc.update(BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.additionalStatusTwoUuid, status2)!!)
        assertEquals(200, first.powerWatts)
        assertEquals(100, first.totalEnergyKcal)

        val afterStatus1 = acc.update(
            BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.additionalStatusOneUuid, status1New)!!,
        )
        assertNull(afterStatus1.powerWatts)
        assertNull(afterStatus1.totalEnergyKcal)
        assertNull(afterStatus1.totalDistanceMeters)

        val afterGeneral = acc.update(BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.generalStatusUuid, generalNew)!!)
        assertNull(afterGeneral.powerWatts)
        assertNull(afterGeneral.totalEnergyKcal)
        assertEquals(0, afterGeneral.totalDistanceMeters)
    }

    @Test
    fun concept2Pm5LateAdditionalStatusPacketDoesNotWipeLiveWorkout() {
        val acc = Concept2Pm5Accumulator()
        val general106 = ByteArray(19).apply {
            // 106.00 s = 10600 = 0x2968, 530.0 m = 5300 = 0x14B4
            this[0] = 0x68
            this[1] = 0x29
            this[3] = 0xB4.toByte()
            this[4] = 0x14
        }
        val status2 = ByteArray(20).apply {
            this[0] = 0x68
            this[1] = 0x29
            this[4] = 0xC8.toByte() // 200 W
            this[6] = 0x64 // 100 kcal
        }
        val lateStatus1 = ByteArray(17).apply {
            // 100.00 s = 10000 = 0x2710 — delayed packet, NOT a new piece
            this[0] = 0x10
            this[1] = 0x27
        }

        acc.update(BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.generalStatusUuid, general106)!!)
        acc.update(BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.additionalStatusTwoUuid, status2)!!)
        val afterLate = acc.update(
            BluetoothConcept2Pm5.parse(BluetoothConcept2Pm5.additionalStatusOneUuid, lateStatus1)!!,
        )
        assertEquals(530, afterLate.totalDistanceMeters)
        assertEquals(200, afterLate.powerWatts)
        assertEquals(100, afterLate.totalEnergyKcal)
    }

    @Test
    fun fallbackOverlapChatNightSelectionMatchesDurationAcrossAllThreeOverlapCases() {
        val newYork = ZoneId.of("America/New_York")
        val fallEnd = LocalDate.of(2024, 11, 3)

        // Case 1: Start 00:30, 120m -> ends at 01:30 EST (later offset) -> 120m
        val case1 = chatNightSelection(30, null, 120, 23 * 60 to 7 * 60, fallEnd, newYork)
        assertEquals(120, sleepDurationMinutes(fallEnd, case1.startMinute, case1.endMinute, newYork, case1.offsets))

        // Case 2: Wake 07:00, 330m -> starts at 01:30 EST (later offset) -> 330m
        val case2 = chatNightSelection(null, 7 * 60, 330, 23 * 60 to 7 * 60, fallEnd, newYork)
        assertEquals(330, sleepDurationMinutes(fallEnd, case2.startMinute, case2.endMinute, newYork, case2.offsets))

        // Case 3: Start 01:30, 30m -> ends at 01:00 EST (later offset) -> 30m, NOT 1410m
        val case3 = chatNightSelection(90, null, 30, 23 * 60 to 7 * 60, fallEnd, newYork)
        assertEquals(30, sleepDurationMinutes(fallEnd, case3.startMinute, case3.endMinute, newYork, case3.offsets))
    }

    @Test
    fun fitnessMachineAccumulatorDoesNotResurrectPowerClearedByUnavailableSentinel() {
        val acc = FitnessMachineAccumulator()
        // Frame 1: moreData=1 (0x0001) + power present (0x0040), power = 245 W
        val cont = BluetoothFitnessMachine.parse(
            BluetoothFitnessMachine.indoorBikeDataUuid,
            byteArrayOf(0x41, 0x00, 0xF5.toByte(), 0x00),
        )!!
        // Frame 2: primary with speed = 10.0 km/h (1000 = 0x03E8) + power present (0x0040) = 0x7FFF (unavailable)
        val unavail = BluetoothFitnessMachine.parse(
            BluetoothFitnessMachine.indoorBikeDataUuid,
            byteArrayOf(0x40, 0x00, 0xE8.toByte(), 0x03, 0xFF.toByte(), 0x7F),
        )!!
        // Frame 3: primary with speed = 10.0 km/h only (power flag omitted)
        val speedOnly = BluetoothFitnessMachine.parse(
            BluetoothFitnessMachine.indoorBikeDataUuid,
            byteArrayOf(0x00, 0x00, 0xE8.toByte(), 0x03),
        )!!

        assertEquals(245, acc.update(cont).powerWatts)
        assertNull(acc.update(unavail).powerWatts)
        assertNull(acc.update(speedOnly).powerWatts)
    }

    @Test
    fun sleepDurationReturnsZeroForEqualHandsOnDstAndChatNightMatchesElapsedMinutes() {
        val newYork = ZoneId.of("America/New_York")
        val springEnd = LocalDate.of(2024, 3, 10)

        val equalHands = sleepDurationMinutes(springEnd, 7 * 60, 7 * 60, newYork)
        assertEquals(0, equalHands)
        assertFalse(measurementValid("SLEEP", 75.0, 175, 65, equalHands, "", girthMeasured = false))

        val night = chatNight(
            start = null,
            end = null,
            minutes = 480,
            opensAt = 23 * 60 to 7 * 60,
            endDay = springEnd,
            zone = newYork,
        )
        assertEquals(22 * 60 to 7 * 60, night)
        val elapsed = sleepDurationMinutes(springEnd, night.first, night.second, newYork)
        assertEquals(480, elapsed)
        assertTrue(measurementValid("SLEEP", 75.0, 175, 65, elapsed, "480", girthMeasured = false))
    }

    @Test
    fun spanSecondsRejectsOverflowScientificAndNegativeBareNumbers() {
        assertNull(spanSeconds("1e309"))
        assertNull(spanSeconds("1e10"))
        assertNull(spanSeconds("-3.5"))
        assertEquals(123, spanSeconds("123s"))
    }

    @Test
    fun offsetQualifiedFallbackWorkoutsReceiveDistinctImportMarkers() {
        val newYork = ZoneId.of("America/New_York")
        val csv = """
            Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Seconds
            2025-11-02 01:30:00-04:00,Early,120,Squat,1,100,5,120
            2025-11-02 01:30:00-05:00,Early,120,Squat,1,100,5,120
        """.trimIndent()
        val parsed = readWorkoutExport(csv, newYork, imperial = false)!!
        val entries = importedJournalEntries(parsed, newYork, imperial = false, weightTitle = "Weight")
        assertEquals(2, entries.size)
        assertNotEquals(entries[0].healthConnectRecordKey, entries[1].healthConnectRecordKey)
    }

    @Test
    fun nutritionLabelKeepsCaloriesWhenCaloriesFromFatSharesSameLine() {
        val sameLine = nutritionLabel("Calories 200 Calories from Fat 90\nTotal Fat 10g\nProtein 5g")
        assertEquals(200.0, sameLine.kcal!!, 1e-6)

        val separateLine = nutritionLabel("Calories from Fat 90\nTotal Fat 10g\nProtein 5g")
        assertNull(separateLine.kcal)
    }

    @Test
    fun ocrGeometryDoesNotLendGermanSubNutrientFiguresToProtein() {
        val zuckerText = boxes(
            listOf("Per 100 g"),
            listOf("Calories 110"),
            listOf("Fat 5g"),
            listOf("Zucker 8g"),
            listOf("Protein"),
        ).asTableText()
        assertNull(nutritionLabel(zuckerText).proteinG)

        val salzText = boxes(
            listOf("Per 100 g"),
            listOf("Calories 110"),
            listOf("Fat 5g"),
            listOf("Salz 2g"),
            listOf("Protein"),
        ).asTableText()
        assertNull(nutritionLabel(salzText).proteinG)
    }

    @Test
    fun labSheetRejectsCensoredValueSplitAcrossAdjacentBoxes() {
        val crp = scanLabSheet(boxes(listOf("CRP", "<", "1", "mg/L", "<5")), today, monthFirst = false)
        assertTrue(crp.readings.isEmpty())
        assertEquals(1, crp.unread)

        val glucose = scanLabSheet(boxes(listOf("Glucose", "<", "5", "mmol/L", "3.9 - 6.1")), today, monthFirst = false)
        assertTrue(glucose.readings.isEmpty())
        assertEquals(1, glucose.unread)
    }

    @Test
    fun overlappingSleepRecordsMergePerDayAndRemainInCyclePattern() {
        val base = LocalDate.of(2026, 6, 1)
        val entries = mutableListOf<JournalEntry>()

        fun addDuplicateSleep(day: LocalDate, minutes: Long) {
            val start = day.atStartOfDay(utc).toInstant().toEpochMilli()
            val end = start + minutes * 60_000L
            entries += JournalEntry(
                day = day.toString(),
                occurredAt = start,
                kind = KIND_MEASUREMENT,
                title = "Sleep phone",
                calories = 0.0,
                sleepStartAt = start,
                sleepEndAt = end,
            )
            entries += JournalEntry(
                day = day.toString(),
                occurredAt = start,
                kind = KIND_MEASUREMENT,
                title = "Sleep watch",
                calories = 0.0,
                sleepStartAt = start,
                sleepEndAt = end,
            )
        }

        for (i in 0 until 8) {
            val d = base.plusDays(i.toLong())
            val start = d.atStartOfDay(utc).toInstant().toEpochMilli()
            entries += JournalEntry(
                day = d.toString(),
                occurredAt = start,
                kind = KIND_CYCLE,
                title = "Start",
                calories = 0.0,
            )
            addDuplicateSleep(d, 360L)
        }
        for (i in 10 until 18) {
            addDuplicateSleep(base.plusDays(i.toLong()), 480L)
        }

        val minutesByDay = cycleSleepMinutesByDay(entries)
        assertEquals(360, minutesByDay[base])
        assertEquals(480, minutesByDay[base.plusDays(10)])
        val insight = sleepPattern(entries, base.plusDays(25))
        assertNotNull(insight)
        assertEquals(360, insight!!.periodMinutes)
        assertEquals(480, insight.otherMinutes)
    }

    @Test
    fun mergeDirectBleDaysKeepsLargerFileImportedStepCountAcrossLaterPartialImport() {
        val full = DirectBleDaySteps("File import:Fitbit", "2026-08-10", 10_000, "Fitbit", updatedAt = 1_000L)
        val partialLater = DirectBleDaySteps("File import:Fitbit", "2026-08-10", 4_000, "Fitbit", updatedAt = 2_000L)

        assertEquals(listOf(full), mergeDirectBleDays(listOf(full), listOf(partialLater)))
        assertEquals(listOf(full), mergeDirectBleDays(listOf(partialLater), listOf(full)))
    }
}

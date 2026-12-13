package com.pwnall.health

import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Regression tests pinning the verified defects fixed across the multi-model audit. */
class AuditFixesRegressionTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    @Test
    fun crossMidnightMealAppliesToEarlyMorningMedicationDoses() {
        val monday = LocalDate.of(2026, 9, 7)
        val tuesday = monday.plusDays(1)
        val zone = ZoneOffset.UTC
        val dinnerAt = monday.atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
        val nowMs = tuesday.atTime(0, 10).atZone(zone).toInstant().toEpochMilli()
        val meal = JournalEntry(
            day = monday.toString(),
            occurredAt = dinnerAt,
            kind = KIND_EAT,
            title = "Dinner",
            calories = 500.0,
        )
        fun dose(food: MedFood) = Medication(
            id = 1,
            name = "Med",
            dose = "1",
            schedule = MedSchedule.CLOCK.name,
            times = "10",
            foodRelation = food.name,
            startDay = monday.toString(),
            createdAt = 0,
        )

        assertEquals(
            MedReason.WITH_FOOD,
            dueMedicine(listOf(dose(MedFood.WITH)), listOf(meal), nowMs, zone).single().nudge.reason,
        )
        assertEquals(
            MedReason.AFTER_FOOD,
            dueMedicine(listOf(dose(MedFood.AFTER)), listOf(meal), nowMs, zone).single().nudge.reason,
        )
        assertEquals(
            MedReason.MISSED_BEFORE_FOOD,
            dueMedicine(listOf(dose(MedFood.BEFORE)), listOf(meal), nowMs, zone).single().nudge.reason,
        )
    }

    @Test
    fun dstRollbackRefusesUndeliverableSnooze() {
        val day = LocalDate.of(2026, 10, 25)
        val first0250 = LocalDateTime.of(2026, 10, 25, 2, 50)
            .atZone(berlin)
            .withEarlierOffsetAtOverlap()
            .toInstant()
            .toEpochMilli()

        val anyDose = DatedMedNudge(
            day = day,
            nudge = MedNudge(
                dose = PlannedDose(
                    medicationId = 1,
                    name = "Any",
                    dose = "1",
                    slot = "150",
                    minuteOfDay = 150,
                    food = MedFood.ANY,
                    onWaking = false,
                ),
                reason = MedReason.DUE,
            ),
        )
        assertFalse(MedicineAlarms.snoozable(anyDose, first0250, berlin))

        val afterDose = DatedMedNudge(
            day = day,
            nudge = MedNudge(
                dose = PlannedDose(
                    medicationId = 2,
                    name = "After",
                    dose = "1",
                    slot = "75",
                    minuteOfDay = 75,
                    food = MedFood.AFTER,
                    onWaking = false,
                ),
                reason = MedReason.NEEDS_FOOD,
            ),
        )
        assertFalse(MedicineAlarms.snoozable(afterDose, first0250, berlin))
    }

    @Test
    fun dstSpringSchedulesWallClockMealFallbackOnTime() {
        val day = LocalDate.of(2026, 3, 29)
        val course = Medication(
            id = 1,
            name = "After",
            dose = "1",
            schedule = MedSchedule.CLOCK.name,
            times = "105",
            foodRelation = MedFood.AFTER.name,
            startDay = day.minusDays(1).toString(),
            createdAt = 0,
        )
        val at0145 = ZonedDateTime.of(2026, 3, 29, 1, 45, 0, 0, berlin).toInstant().toEpochMilli()
        val expected0315 = ZonedDateTime.of(2026, 3, 29, 3, 15, 0, 0, berlin).toInstant().toEpochMilli()
        assertEquals(expected0315, nextMedicineCheck(listOf(course), emptyList(), at0145, berlin))
    }

    @Test
    fun cycleSleepPatternAggregatesMultipleSessionsPerDay() {
        val base = LocalDate.of(2026, 6, 1)
        val entries = mutableListOf<JournalEntry>()
        for (i in 0 until 4) {
            val d = base.plusDays(i.toLong())
            val start = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            entries += JournalEntry(
                day = d.toString(),
                occurredAt = start,
                kind = KIND_CYCLE,
                title = "Start",
                calories = 0.0,
            )
            entries += JournalEntry(
                day = d.toString(),
                occurredAt = start + 6 * 3_600_000L,
                kind = KIND_MEASUREMENT,
                title = "Night",
                calories = 0.0,
                sleepStartAt = start,
                sleepEndAt = start + 6 * 3_600_000L,
            )
            entries += JournalEntry(
                day = d.toString(),
                occurredAt = start + 14 * 3_600_000L,
                kind = KIND_MEASUREMENT,
                title = "Nap",
                calories = 0.0,
                sleepStartAt = start + 12 * 3_600_000L,
                sleepEndAt = start + 14 * 3_600_000L,
            )
        }
        entries += JournalEntry(
            day = base.plusDays(3).toString(),
            occurredAt = base.plusDays(3).atTime(23, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
            kind = KIND_CYCLE_END,
            title = "End",
            calories = 0.0,
        )
        for (i in 4 until 12) {
            val d = base.plusDays(i.toLong())
            val start = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            entries += JournalEntry(
                day = d.toString(),
                occurredAt = start + 8 * 3_600_000L,
                kind = KIND_MEASUREMENT,
                title = "Night",
                calories = 0.0,
                sleepStartAt = start,
                sleepEndAt = start + 8 * 3_600_000L,
            )
        }
        assertNull(sleepPattern(entries, base.plusDays(15)))
    }

    @Test
    fun sleepSummaryDoesNotInventTwelveHourWakeSpreadAcrossDstRollback() {
        val s1Start = ZonedDateTime.of(2026, 10, 24, 1, 45, 0, 0, berlin).toInstant().toEpochMilli()
        val s1End = ZonedDateTime.of(2026, 10, 24, 2, 15, 0, 0, berlin).toInstant().toEpochMilli()
        val s2Start = LocalDateTime.of(2026, 10, 25, 2, 45)
            .atZone(berlin)
            .withEarlierOffsetAtOverlap()
            .toInstant()
            .toEpochMilli()
        val s2End = LocalDateTime.of(2026, 10, 25, 2, 15)
            .atZone(berlin)
            .withLaterOffsetAtOverlap()
            .toInstant()
            .toEpochMilli()

        val summary = sleepSummary(
            listOf(
                JournalEntry(
                    day = "2026-10-24",
                    occurredAt = s1End,
                    kind = KIND_MEASUREMENT,
                    title = "Sleep",
                    calories = 0.0,
                    sleepStartAt = s1Start,
                    sleepEndAt = s1End,
                ),
                JournalEntry(
                    day = "2026-10-25",
                    occurredAt = s2End,
                    kind = KIND_MEASUREMENT,
                    title = "Sleep",
                    calories = 0.0,
                    sleepStartAt = s2Start,
                    sleepEndAt = s2End,
                ),
            ),
            zone = berlin,
        )
        assertEquals(30, summary.averageMinutes)
        assertEquals(0, summary.wakeSpreadMinutes)
    }

    @Test
    fun jumpHeightRejectsContactSeparatedByTwoSecondSamplingGap() {
        val samples = mutableListOf<Accel>()
        for (i in 0..24) {
            samples += Accel(t = i * 20_000_000L, x = 0f, y = 0f, z = 9.81f)
        }
        samples += Accel(t = 500_000_000L, x = 0f, y = 0f, z = 20f)
        for (i in 0..19) {
            samples += Accel(t = 2_500_000_000L + i * 20_000_000L, x = 0f, y = 0f, z = 0.4f)
        }
        samples += Accel(t = 2_900_000_000L, x = 0f, y = 0f, z = 30f)
        for (i in 1..25) {
            samples += Accel(t = 2_900_000_000L + i * 20_000_000L, x = 0f, y = 0f, z = 9.81f)
        }
        assertEquals(0.0, jumpHeightM(samples), 1e-9)
    }

    @Test
    fun standbyCaloriesStayMonotonicAcrossDstRollback() {
        val profile = UserProfile(sex = "MALE", weightKg = 75.0, heightCm = 175, birthDate = "1990-01-01")
        val beforeRollback = LocalDateTime.of(2026, 10, 25, 2, 59, 59)
            .atZone(berlin)
            .withEarlierOffsetAtOverlap()
        val afterRollback = LocalDateTime.of(2026, 10, 25, 2, 0, 0)
            .atZone(berlin)
            .withLaterOffsetAtOverlap()
        assertTrue(standbyCaloriesSoFar(profile, afterRollback) > standbyCaloriesSoFar(profile, beforeRollback))
    }

    @Test
    fun menstruationPeriodAndFlowUseDistinctChangeTokenKeys() {
        val periodKey = changesTokenKey(MenstruationPeriodRecord::class)
        val flowKey = changesTokenKey(MenstruationFlowRecord::class)
        assertNotEquals(periodKey, flowKey)
        assertNotEquals(LEGACY_MENSTRUATION_KEY, periodKey)
        assertNotEquals(LEGACY_MENSTRUATION_KEY, flowKey)
    }

    @Test
    fun healthConnectRefreshUpdatesActivityCodeExplicitZeroesAndProtectsEditedHeartRate() {
        val workout = JournalEntry(
            day = "2026-09-01",
            occurredAt = 1_000L,
            kind = KIND_ACTIVITY,
            title = "Workout",
            calories = 310.0,
            activityCode = "HEALTH_CONNECT",
        )
        val walking = workout.copy(activityCode = "HEALTH_CONNECT_STEPS")
        val refreshedWorkout = workout.refreshedFromImport(walking)
        assertNotNull(refreshedWorkout)
        assertEquals("HEALTH_CONNECT_STEPS", refreshedWorkout?.activityCode)

        val meal = JournalEntry(
            day = "2026-09-01",
            occurredAt = 2_000L,
            kind = KIND_EAT,
            title = "Drink",
            calories = 100.0,
            carbsG = 25.0,
            caffeineMg = 50.0,
        )
        val zeroNutrition = NutritionRecord(
            startTime = Instant.ofEpochMilli(2_000L),
            startZoneOffset = ZoneOffset.UTC,
            endTime = Instant.ofEpochMilli(2_001L),
            endZoneOffset = ZoneOffset.UTC,
            energy = Energy.kilocalories(0.0),
            totalCarbohydrate = Mass.grams(0.0),
            caffeine = Mass.grams(0.0),
            metadata = Metadata.manualEntry(),
        )
        val refreshedMeal = meal.refreshedFromImport(
            meal.copy(calories = 0.0, carbsG = 0.0, caffeineMg = null),
            zeroNutrition,
        )
        assertNotNull(refreshedMeal)
        assertEquals(0.0, refreshedMeal?.calories ?: -1.0, 1e-9)
        assertEquals(0.0, refreshedMeal?.carbsG ?: -1.0, 1e-9)
        assertNull(refreshedMeal?.caffeineMg)

        val editedHr = JournalEntry(
            day = "2026-09-01",
            occurredAt = 3_000L,
            kind = KIND_MEASUREMENT,
            title = "HR",
            calories = 0.0,
            measurementHeartRateBpm = 60,
            editedAt = 3_500L,
        )
        assertNull(refreshedDailyHeartRate(editedHr, occurredAt = 4_000L, bpm = 78))
    }

    @Test
    fun garminWeightsKeepValidReadingAfterInvalidDuplicateAtSameTimestamp() {
        val json = """
            [
              {"weight": {"weight": 0, "timestampGMT": "2025-03-11T06:41:00.0"}, "userSetNullForWeight": false},
              {"weight": {"weight": 78400, "timestampGMT": "2025-03-11T06:41:00.0"}, "userSetNullForWeight": false}
            ]
        """.trimIndent()
        val file = readHealthExport(
            json.toByteArray(),
            "DI_CONNECT/DI-Connect-Wellness/1_userBioMetrics.json",
            ZoneOffset.UTC,
            imperial = false,
        )
        val weights = file?.records?.filterIsInstance<WeightRecord>().orEmpty()
        assertEquals(1, weights.size)
        assertEquals(78.4, weights.single().kg, 1e-9)
    }

    @Test
    fun fileImportedStepDaysCarryImportTimestampForBackupMerge() {
        val nowMs = 1_750_000_000_000L
        val imported = HealthImportFile(
            app = HealthExportApp.FITBIT,
            records = listOf(StepDayRecord(LocalDate.of(2025, 6, 1), 8_000L)),
        ).rows(
            zone = ZoneOffset.UTC,
            titles = HealthImportTitles(
                weight = "Weight",
                sleep = "Sleep",
                periodStart = "Start",
                periodEnd = "End",
                water = "Water",
                caffeine = "Caffeine",
                vital = { it.name },
                meal = { it.name },
            ),
            nowMs = nowMs,
        )
        assertEquals(nowMs, imported.stepDays.single().updatedAt)
    }

    @Test
    fun labChartTicksNeverExceedMaxLabels() {
        val zone = ZoneOffset.UTC
        val start = LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.of(2026, 5, 30).atStartOfDay(zone).toInstant().toEpochMilli()
        val ticks = labChartTicks(LabChartWindow(start, end), zone, maxLabels = 2)
        assertTrue("expected at most 2 ticks, got ${ticks.size}", ticks.size <= 2)
        assertTrue(ticks.all { it in start..end })
    }

    @Test
    fun allergensDoNotFlagPeanutButterPowderOrOatMilkBaristaAsMilk() {
        val pb = requireNotNull(TOP_FOODS_BY_ID["peanut_butter_powder"])
        assertEquals(setOf(Allergen.PEANUTS), FoodAllergens.of(pb))

        val oat = requireNotNull(TOP_FOODS_BY_ID["oat_milk_barista"])
        assertEquals(setOf(Allergen.GLUTEN), FoodAllergens.of(oat))
    }

    @Test
    fun nutritionLabelIgnoresCaloriesFromFatAndSaltedProductNames() {
        val fromFat = nutritionLabel(
            """
            Calories 200
            Calories from Fat 90
            Total Fat 10g
            Protein 5g
            """.trimIndent(),
        )
        assertEquals(200.0, fromFat.kcal ?: -1.0, 1e-9)
        assertEquals(10.0, fromFat.fatG ?: -1.0, 1e-9)

        val salted = nutritionLabel(
            """
            Salted peanuts 30 g
            Calories 200
            Salt 0.5 g
            """.trimIndent(),
        )
        assertEquals(200.0, salted.sodiumMg ?: -1.0, 1e-6)
    }

    @Test
    fun ocrGeometryBlocksSubNutrientLendingPreservesMgUnitsAndHandlesThreeDecimals() {
        val sugarDonor = listOf(
            TextBox(Box(0, 0, 100, 20), "Per 100 g"),
            TextBox(Box(0, 30, 100, 50), "Calories 110"),
            TextBox(Box(0, 60, 100, 80), "Fat 5g"),
            TextBox(Box(0, 90, 100, 110), "Sugar 8g"),
            TextBox(Box(0, 120, 100, 140), "Protein"),
        )
        val parsedNoLend = nutritionLabel(sugarDonor.asTableText())
        assertEquals(8.0, parsedNoLend.sugarG ?: -1.0, 1e-9)
        assertNull(parsedNoLend.proteinG)

        val mgUnit = listOf(
            TextBox(Box(0, 0, 100, 20), "Per 100 g"),
            TextBox(Box(0, 30, 100, 50), "Calories 110"),
            TextBox(Box(0, 60, 100, 80), "Fat 5g"),
            TextBox(Box(0, 90, 100, 110), "20 mg"),
            TextBox(Box(0, 120, 100, 140), "Protein"),
        )
        val parsedMg = nutritionLabel(mgUnit.asTableText())
        assertEquals(0.02, parsedMg.proteinG ?: -1.0, 1e-6)

        val threeDecimal = listOf(
            TextBox(Box(0, 0, 90, 20), "Nutrient"),
            TextBox(Box(100, 0, 190, 20), "Per serving"),
            TextBox(Box(200, 0, 290, 20), "Per 100 g"),
            TextBox(Box(0, 30, 90, 50), "Sodium"),
            TextBox(Box(100, 30, 190, 50), "0.125 g"),
            TextBox(Box(200, 30, 290, 50), "0.250 g"),
        )
        val columnText = threeDecimal.asPerHundredColumn()
        assertNotNull(columnText)
        assertEquals(250.0, nutritionLabel(columnText.orEmpty()).sodiumMg ?: -1.0, 1e-6)
    }

    @Test
    fun ftmsContinuationUnavailableSentinelClearsPriorPower() {
        val acc = FitnessMachineAccumulator()
        val primary = BluetoothFitnessMachine.parse(
            BluetoothFitnessMachine.indoorBikeDataUuid,
            byteArrayOf(0x40, 0x00, 0xE8.toByte(), 0x03, 0xF5.toByte(), 0x00),
        )
        assertNotNull(primary)
        assertEquals(245, primary?.let(acc::update)?.powerWatts)

        val continuation = BluetoothFitnessMachine.parse(
            BluetoothFitnessMachine.indoorBikeDataUuid,
            byteArrayOf(0x41, 0x00, 0xFF.toByte(), 0x7F),
        )
        assertNotNull(continuation)
        assertNull(continuation?.let(acc::update)?.powerWatts)
    }

    @Test
    fun concept2AccumulatorClearsTotalsOnConsoleReset() {
        val acc = Concept2Pm5Accumulator()
        acc.update(Concept2Pm5Measurement(elapsedSeconds = 3_000.0, totalEnergyKcal = 100, averagePowerWatts = 200))
        val afterReset = acc.update(Concept2Pm5Measurement(elapsedSeconds = 1.0, distanceMeters = 0.0))
        assertEquals(1, afterReset.elapsedSeconds)
        assertEquals(0, afterReset.totalDistanceMeters)
        assertNull(afterReset.totalEnergyKcal)
        assertNull(afterReset.powerWatts)
    }

    @Test
    fun restoredAnchorsRetainDistanceAnchorAcrossHeldFix() {
        val p0 = TrackPointEntity(
            trackId = 1,
            timestamp = 1_000L,
            elapsedRealtimeNanos = 1_000_000_000L,
            lat = 52.520000,
            lon = 13.405000,
            altitudeM = 35.0,
            accuracyM = 4f,
            speedMps = 1.2f,
            movementType = RouteMovement.WALKING.name,
            provider = "fused",
            accepted = true,
            segmentStart = true,
        )
        val p1 = p0.copy(
            timestamp = 2_000L,
            elapsedRealtimeNanos = 2_000_000_000L,
            lat = 52.520018,
            segmentStart = false,
        )
        val anchors = restoredAnchors(listOf(p0, p1))
        assertNotNull(anchors)
        assertEquals(p0.toRoutePosition(), anchors?.distance)
    }

    @Test
    fun glucoseAccumulatorRecomputesDeviceClockSetWhenOffsetIsInherited() {
        val zone = ZoneOffset.UTC
        val arrival = LocalDateTime.of(2026, 7, 31, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val acc = GlucoseRecordAccumulator()
        val first = acc.update(
            GlucoseMeasurement(1, LocalDateTime.of(2026, 7, 31, 10, 0), timeOffsetMinutes = 120),
            arrivalMillis = arrival,
            zoneId = zone,
        )
        assertNotNull(first)
        // Base time 11:50 looks plausible on its own, but +120m pushes user-facing time to 13:50
        // (110 minutes in the future), so deviceClockSet must become false.
        val second = acc.update(
            GlucoseMeasurement(2, LocalDateTime.of(2026, 7, 31, 11, 50), deviceClockSet = true),
            arrivalMillis = arrival,
            zoneId = zone,
        )
        assertNotNull(second)
        assertEquals(120, second?.measurement?.timeOffsetMinutes)
        assertFalse(second?.measurement?.deviceClockSet ?: true)
    }

    @Test
    fun healthConnectRefreshClearsIncompatibleFieldsWhenSwitchingMealAndCaffeine() {
        val caffeine = JournalEntry(
            day = "2026-09-01",
            occurredAt = 1_000L,
            kind = KIND_CAFFEINE,
            title = "Coffee",
            calories = 0.0,
            servingG = 95.0,
        )
        val mealIncoming = JournalEntry(
            day = "2026-09-01",
            occurredAt = 1_000L,
            kind = KIND_EAT,
            title = "Coffee with milk",
            calories = 100.0,
            carbsG = 25.0,
            servingG = 0.0,
            caffeineMg = 95.0,
        )
        val switchedToMeal = caffeine.refreshedFromImport(mealIncoming)
        assertNotNull(switchedToMeal)
        assertEquals(KIND_EAT, switchedToMeal?.kind)
        assertEquals(0.0, switchedToMeal?.servingG ?: -1.0, 1e-9)
        assertEquals(100.0, switchedToMeal?.calories ?: -1.0, 1e-9)

        val switchedBackToCaffeine = switchedToMeal?.refreshedFromImport(caffeine)
        assertNotNull(switchedBackToCaffeine)
        assertEquals(KIND_CAFFEINE, switchedBackToCaffeine?.kind)
        assertEquals(0.0, switchedBackToCaffeine?.calories ?: -1.0, 1e-9)
        assertEquals(0.0, switchedBackToCaffeine?.carbsG ?: -1.0, 1e-9)
        assertEquals(95.0, switchedBackToCaffeine?.servingG ?: -1.0, 1e-9)
        assertNull(switchedBackToCaffeine?.caffeineMg)
    }

    @Test
    fun dailyHeartRateAcceptsSameTimestampCorrectionAndWholeDayDeletionFallback() {
        val standing = JournalEntry(
            day = "2026-09-01",
            occurredAt = 1_754_000_000_000L,
            kind = KIND_MEASUREMENT,
            title = "HR",
            calories = 0.0,
            measurementHeartRateBpm = 110,
        )
        val sameTime = refreshedDailyHeartRate(standing, standing.occurredAt, bpm = 75)
        assertNotNull(sameTime)
        assertEquals(75, sameTime?.measurementHeartRateBpm)

        val earlierWholeDay = refreshedDailyHeartRate(
            standing,
            occurredAt = standing.occurredAt - 3_600_000L,
            bpm = 72,
            wholeDay = true,
        )
        assertNotNull(earlierWholeDay)
        assertEquals(72, earlierWholeDay?.measurementHeartRateBpm)

        // Partial day (wholeDay = false) still ignores earlier timestamps.
        assertNull(refreshedDailyHeartRate(standing, standing.occurredAt - 3_600_000L, bpm = 72))
    }

    @Test
    fun appleHealthDailyDrinkUsesStableCalendarDayMarkerAndRefreshesRevisedTotals() {
        val zone = ZoneOffset.UTC
        val titles = HealthImportTitles(
            weight = "Weight",
            sleep = "Sleep",
            periodStart = "Start",
            periodEnd = "End",
            water = "Water",
            caffeine = "Caffeine",
            vital = { it.name },
            meal = { it.name },
        )
        val firstAt = LocalDateTime.of(2026, 3, 1, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val earlierAt = LocalDateTime.of(2026, 3, 1, 8, 0).atZone(zone).toInstant().toEpochMilli()

        val firstRow = HealthImportFile(
            app = HealthExportApp.APPLE_HEALTH,
            records = listOf(DrinkRecord(firstAt, KIND_WATER, 500.0, dailyAggregate = true)),
        ).rows(zone, titles, nowMs = firstAt + 3_600_000L).entries.single()

        val revisedRow = HealthImportFile(
            app = HealthExportApp.APPLE_HEALTH,
            records = listOf(DrinkRecord(earlierAt, KIND_WATER, 750.0, dailyAggregate = true)),
        ).rows(zone, titles, nowMs = firstAt + 3_600_000L).entries.single()

        assertEquals("File import:Apple Health:water:2026-03-01", firstRow.healthConnectRecordKey)
        assertEquals(firstRow.healthConnectRecordKey, revisedRow.healthConnectRecordKey)
        assertEquals(
            "File import:Apple Health:water:2026-03-01",
            "File import:Apple Health:water:$firstAt".withAppleDrinkDayStamp(zone),
        )

        val updated = refreshedAppleDrink(firstRow, revisedRow)
        assertNotNull(updated)
        assertEquals(750.0, updated?.servingG ?: -1.0, 1e-9)
        assertEquals(earlierAt, updated?.occurredAt)

        // Manually edited rows are preserved.
        assertNull(refreshedAppleDrink(firstRow.copy(editedAt = firstAt + 1_000L), revisedRow))
    }
}

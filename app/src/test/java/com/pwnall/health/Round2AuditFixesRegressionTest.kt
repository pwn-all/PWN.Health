package com.pwnall.health

import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.PlannedExerciseStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class Round2AuditFixesRegressionTest {
    private val today = LocalDate.of(2026, 9, 25)
    private val prague = ZoneId.of("Europe/Prague")
    private val utc = ZoneId.of("UTC")

    private fun boxes(vararg rows: List<String>): List<TextBox> = rows.flatMapIndexed { y, cells ->
        cells.mapIndexed { x, text ->
            val start = if (x == 0) 0 else 260 + (x - 1) * 150
            TextBox(Box(start, y * 40, start + if (x == 0) 220 else 120, y * 40 + 18), text)
        }
    }

    // ─── Track 7: LabSheet, LabImport, SupplementResponse, Charts, NutrientTable, Micronutrients ─

    @Test
    fun labSheetRejectsCensoredResultSharingCellWithReferenceRange() {
        val crp = scanLabSheet(boxes(listOf("CRP", "<1 mg/L <5")), today, monthFirst = false)
        assertTrue(crp.readings.isEmpty())
        assertEquals(1, crp.unread)

        val glucose = scanLabSheet(boxes(listOf("Glucose", "<5 mmol/L 3.9 - 6.1")), today, monthFirst = false)
        assertTrue(glucose.readings.isEmpty())
        assertEquals(1, glucose.unread)

        // Exact result beside a one-sided reference limit still parses cleanly.
        val ast = scanLabSheet(boxes(listOf("AST", "25", "< 41 U/L")), today, monthFirst = false)
        assertEquals(25.0, ast.readings.single().value, 1e-6)
        assertEquals(0, ast.unread)
    }

    @Test
    fun labSheetRefusesAutoFillWhenMultipleCumulativeHeadersHaveDifferentNewestDates() {
        val conflicting = scanLabSheet(
            boxes(
                listOf("CMP", "01/15/2025", "06/15/2025"),
                listOf("Glucose", "90", "110", "mg/dL"),
                listOf("CBC", "01/15/2025", "09/15/2025"),
                listOf("Hemoglobin", "135", "140", "g/L"),
            ),
            today,
            monthFirst = true,
        )
        assertTrue(conflicting.readings.isEmpty())
        assertNull(conflicting.day)
        assertEquals(2, conflicting.unread)

        // Agreeing newest dates across two tables still fill cleanly.
        val agreeing = scanLabSheet(
            boxes(
                listOf("CMP", "01/15/2025", "09/15/2025"),
                listOf("Glucose", "90", "110", "mg/dL"),
                listOf("CBC", "01/15/2025", "09/15/2025"),
                listOf("Hemoglobin", "135", "140", "g/L"),
            ),
            today,
            monthFirst = true,
        )
        assertEquals(2, agreeing.readings.size)
        assertEquals(LocalDate.of(2025, 9, 15), agreeing.day)
    }

    @Test
    fun duplicateLabAgreementIsIndependentOfInputOrder() {
        val values = listOf(6.095, 6.100, 6.105)
        val perms = listOf(
            listOf(0, 1, 2),
            listOf(0, 2, 1),
            listOf(1, 0, 2),
            listOf(1, 2, 0),
            listOf(2, 0, 1),
            listOf(2, 1, 0),
        ).map { order -> order.map { values[it] } }

        perms.forEach { perm ->
            val pages = perm.mapIndexed { i, v ->
                LabImportPage("p$i", LabSheetScan(listOf(SheetReading(LabMarker.GLUCOSE, v)), day = today))
            }
            val draft = labImportDrafts(pages).single()
            assertTrue("Expected conflict for order $perm", draft.scan.readings.isEmpty())

            val rows = perm.map { v -> listOf("Glucose", v.toString(), "mmol/L") }.toTypedArray()
            val scan = scanLabSheet(boxes(*rows), today, monthFirst = false)
            assertTrue("Expected page conflict for order $perm", scan.readings.isEmpty())
        }
    }

    @Test
    fun supplementResponseDoesNotSumNonconcurrentSecondaryCourses() {
        val courseA = Medication(
            id = 1L,
            name = "Vit D A",
            dose = "1000 IU",
            times = "480",
            startDay = "2026-01-01",
            endDay = "2026-03-31",
            contents = "VITAMIN_D=25",
            createdAt = 1L,
        )
        val courseB = Medication(
            id = 2L,
            name = "Vit D B",
            dose = "400 IU",
            times = "480",
            startDay = "2026-01-01",
            endDay = "2026-01-31",
            contents = "VITAMIN_D=10",
            createdAt = 2L,
        )
        val courseC = Medication(
            id = 3L,
            name = "Vit D C",
            dose = "800 IU",
            times = "480",
            startDay = "2026-03-01",
            endDay = "2026-03-31",
            contents = "VITAMIN_D=20",
            createdAt = 3L,
        )
        val nonConcurrentRecord = ResponseRecord(
            courses = listOf(courseA, courseB, courseC),
            labs = emptyMap(),
            journal = emptyList(),
            until = LocalDate.of(2026, 3, 31),
            zone = utc,
        )
        val nonConcurrent = supplementResponses(courseA, nonConcurrentRecord, withFood = false).single()
        assertEquals(2, nonConcurrent.overlapping.size)
        assertNull(nonConcurrent.combinedPerDay)

        // When all three courses share a boundary day (Jan 31), combinedPerDay is valid.
        val concurrentC = courseC.copy(startDay = "2026-01-31")
        val concurrentRecord = ResponseRecord(
            courses = listOf(courseA, courseB, concurrentC),
            labs = emptyMap(),
            journal = emptyList(),
            until = LocalDate.of(2026, 3, 31),
            zone = utc,
        )
        val concurrent = supplementResponses(courseA, concurrentRecord, withFood = false).single()
        assertEquals(55.0, concurrent.combinedPerDay!!, 1e-9)
    }

    @Test
    fun longWindowNutritionChartsAggregateToWeeklyMeansWithoutOverlappingBars() {
        val profile = UserProfile(sex = "MALE", weightKg = 80.0, heightCm = 180, birthDate = "1990-01-01")
        val end = LocalDate.of(2026, 9, 25)
        val entries = buildList {
            for (dayOffset in listOf(1L, 2L, 3L, 15L, 16L, 30L)) {
                val day = end.minusDays(dayOffset).toString()
                val at = end.minusDays(dayOffset).atTime(12, 0).atZone(utc).toInstant().toEpochMilli()
                add(
                    JournalEntry(
                        day = day,
                        occurredAt = at,
                        kind = KIND_WATER,
                        title = "W",
                        calories = 0.0,
                        servingG = 2000.0,
                    ),
                )
                add(
                    JournalEntry(
                        day = day,
                        occurredAt = at + 1,
                        kind = KIND_CAFFEINE,
                        title = "C",
                        calories = 0.0,
                        servingG = 80.0,
                    ),
                )
                add(JournalEntry(day = day, occurredAt = at + 2, kind = KIND_EAT, title = "B", calories = 900.0))
                add(JournalEntry(day = day, occurredAt = at + 3, kind = KIND_EAT, title = "D", calories = 1100.0))
            }
        }
        val report24 = doctorReport(
            sources = ReportSources(profile, entries, emptyList(), emptyList()),
            request = ReportRequest(from = end.minusMonths(24), to = end, parts = setOf(ReportPart.NUTRITION)),
            today = end,
            zone = utc,
        )
        val charts = report24.sections.single { it.part == ReportPart.NUTRITION }.charts
        assertEquals(3, charts.size)
        charts.forEach { chart ->
            val title = chart.title as ReportText.Join
            assertTrue(title.parts.contains(ReportText.Res(R.string.report_chart_week_mean)))
            assertEquals(3, chart.series.single().points.size)
        }
    }

    @Test
    fun chartDrafterNormalizesMultilineTitlesAndRejectsInvertedPlotBoxes() {
        val drafter = ChartDrafter(
            text = { (it as ReportText.Plain).text },
            measure = { text, _ -> text.length * 6f },
            locale = Locale.US,
            datePattern = "MMM d, yyyy",
            rtl = false,
        )
        val chart = ReportChart(
            title = ReportText.Plain(List(12) { "A" }.joinToString("\n")),
            unit = ReportText.Plain("%"),
            from = today.minusDays(30),
            to = today,
            series = listOf(
                ChartSeries(
                    listOf(ChartPoint(today.minusDays(10), 80.0), ChartPoint(today, 90.0)),
                    ChartStyle.LINE,
                ),
            ),
            width = ChartWidth.HALF,
        )
        val op = drafter.draft(chart, ChartBox(0f, 0f, 249.5f, 130f))
        assertNotNull(op)
        assertTrue(op!!.plot.bottom > op.plot.top)

        // An impossibly short box omits the chart rather than emitting an inverted plot rectangle.
        assertNull(drafter.draft(chart, ChartBox(0f, 0f, 249.5f, 20f)))
    }

    @Test
    fun nutrientFigureRoundsDecimalMidpointsHalfUp() {
        assertEquals("2.6", nutrientFigure(2.55))
        assertEquals("0.04", nutrientFigure(0.04))
    }

    @Test
    fun micronutrientsRejectNonFiniteValuesOnParseAndSerialize() {
        val raw = "IRON=" + "9".repeat(400) + ";ZINC=5"
        val parsed = contentsOf(raw)
        assertEquals(mapOf(Nutrient.ZINC to 5.0), parsed)
        assertEquals("ZINC=5", contentsText(parsed))
        assertEquals("", contentsText(mapOf(Nutrient.IRON to Double.POSITIVE_INFINITY)))
        assertEquals("ZINC=5", contentsText(mapOf(Nutrient.IRON to Double.NaN, Nutrient.ZINC to 5.0)))
    }

    // ─── Track 9 (Grok 4.7): PainStats follow-up / long-standing rise guard ────────────────────

    @Test
    fun painRiseDoesNotCreateStartWhenEveryRowIsFollowUpOrLongStanding() {
        val day1 = LocalDate.of(2026, 3, 8)
        val day2 = LocalDate.of(2026, 3, 9)
        val at1 = day1.atTime(9, 0).atZone(prague).toInstant().toEpochMilli()
        val at2 = day2.atTime(9, 0).atZone(prague).toInstant().toEpochMilli()

        fun painRow(day: LocalDate, at: Long, nrs: Int, onset: PainOnset? = null, same: Long? = null) = JournalEntry(
            day = day.toString(),
            occurredAt = at,
            kind = KIND_PAIN,
            title = "Pain",
            calories = 0.0,
            measurementPayloadJson = encodePainPayload(
                PainReport(
                    regions = listOf(RegionSide(PainRegion.HEAD_FRONT, BodySide.CENTRE)),
                    nrs = nrs,
                    onset = onset,
                    same = same,
                ),
            ),
        )

        val window = LocalDate.of(2026, 3, 1)..LocalDate.of(2026, 3, 31)
        val followUpDiary = PainDiary(
            listOf(painRow(day1, at1, nrs = 3), painRow(day2, at2, nrs = 6, same = at1)),
            prague,
        )
        assertFalse(day2 in followUpDiary.starts(PainGroup.HEAD.areas, window))

        val oldOnsetDiary = PainDiary(
            listOf(painRow(day1, at1, nrs = 3), painRow(day2, at2, nrs = 6, onset = PainOnset.ABOUT_A_WEEK)),
            prague,
        )
        assertFalse(day2 in oldOnsetDiary.starts(PainGroup.HEAD.areas, window))
    }

    // ─── Track 8: SessionHealth, WorkoutImport, RouteExport, RoutineFreestyle, Walks, Activity ─

    @Test
    fun plannedExerciseStepUsesExerciseSegmentConstantsAndUnmultipliedTimedDurations() {
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING, healthConnectSegmentType("RUN"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING, healthConnectSegmentType("WALK"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING, healthConnectSegmentType("CYCLING"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, healthConnectSegmentType("PLANK"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, healthConnectSegmentType("BENCH_PRESS"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT, healthConnectSegmentType("UNKNOWN"))

        val plankSets = List(3) { RoutineSet(seconds = 60, restSeconds = 30) }
        val timedExercise = RoutineExercise(
            routineId = 1L,
            position = 0,
            activityCode = "PLANK",
            durationMinutes = 4.0,
            sets = 3,
            setsJson = routineSetsJson(plankSets),
        )
        val block = plannedExerciseBlock(RoutineBlock(listOf(timedExercise)))
        assertEquals(1, block.repetitions)
        assertEquals(5, block.steps.size)
        val durations = block.steps.map { (it.completionGoal as ExerciseCompletionGoal.DurationGoal).duration.seconds }
        assertEquals(listOf(60L, 30L, 60L, 30L, 60L), durations)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, block.steps[0].exerciseType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, block.steps[1].exerciseType)
        assertEquals(PlannedExerciseStep.EXERCISE_PHASE_REST, block.steps[1].exercisePhase)
    }

    @Test
    fun workoutImportHandlesUnitFirstStrongColumnsAndExplicitDistanceUnits() {
        val reordered = """
            Date;Workout Name;Exercise Name;Set Order;Weight Unit;Weight;Reps;Distance Unit;Distance;Seconds
            2025-06-06 18:39:56;Upper;Bench Press;1;kg;80;8;km;1;60
        """.trimIndent()
        val parsed = readWorkoutExport(reordered, prague, imperial = false)!!
        assertEquals(80.0, parsed.sets.single().loadKg!!, 1e-6)
        assertEquals(1_000.0, parsed.sets.single().distanceM!!, 1e-6)

        val cases = listOf(
            "Distance (mi)" to "" to (1.0 to 1_609.344),
            "Distance (m)" to "" to (100.0 to 100.0),
            "Distance (ft)" to "" to (100.0 to 30.48),
            "Distance (yd)" to "" to (100.0 to 91.44),
            "Distance" to "m" to (100.0 to 100.0),
            "Distance" to "м" to (100.0 to 100.0),
        )
        cases.forEach { (headers, values) ->
            val (col, unitVal) = headers
            val (raw, expectedM) = values
            val csv = """
                Date;Workout Name;Exercise Name;Set Order;Distance Unit;$col;Seconds
                2025-06-06 18:39:56;Cardio;Run;1;$unitVal;$raw;60
            """.trimIndent()
            val set = readWorkoutExport(csv, prague, imperial = false)!!.sets.single()
            assertEquals("Mismatch for $col / $unitVal", expectedM, set.distanceM!!, 0.01)
        }
    }

    @Test
    fun workoutImportPreservesWallClockMarkerAcrossDstGapAndHandlesNumericOverflow() {
        val newYork = ZoneId.of("America/New_York")
        val csv = """
            Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Distance,Seconds,Notes,Workout Notes,RPE
            2025-03-09 02:30:00,"Early",30m,"Squat",1,100,5,0,0,"","",8
            2025-03-09 03:30:00,"Later",30m,"Squat",1,105,5,0,0,"","",8
        """.trimIndent()
        val utcEntries = importedJournalEntries(readWorkoutExport(csv, utc, false)!!, utc, false, "Weight")
        val nyEntries = importedJournalEntries(readWorkoutExport(csv, newYork, false)!!, newYork, false, "Weight")

        assertEquals(2, nyEntries.size)
        assertEquals(utcEntries.map { it.healthConnectRecordKey }, nyEntries.map { it.healthConnectRecordKey })
        assertTrue(nyEntries[0].healthConnectRecordKey!!.contains(":2025-03-09T023000:"))
        assertTrue(nyEntries[1].healthConnectRecordKey!!.contains(":2025-03-09T033000:"))

        assertNull(spanSeconds("2147483648h"))
        assertNull(spanSeconds("1000000h"))
        assertNull(spanSeconds("999999999999s"))
        assertNull("File import:Hevy:9223372036854775808:Bench".withWallClockStamp(utc))
    }

    @Test
    fun routeExportHandlesExactAntimeridianAndCarriageReturnsInCsv() {
        val eastToWest = cutAtAntimeridian(
            listOf(
                GeoPosition(180.0, 10.0, 100.0),
                GeoPosition(-180.0, 11.0, 110.0),
                GeoPosition(179.9, 12.0, 120.0),
            ),
        )
        assertTrue(eastToWest.flatten().all { it.lon.isFinite() && it.lat.isFinite() && it.elevation!!.isFinite() })

        val westToEast = cutAtAntimeridian(
            listOf(
                GeoPosition(-180.0, 10.0, 100.0),
                GeoPosition(180.0, 11.0, 110.0),
            ),
        )
        assertTrue(westToEast.flatten().all { it.lon.isFinite() && it.lat.isFinite() && it.elevation!!.isFinite() })

        val csv = csvOf(
            listOf(
                TrackPointEntity(
                    trackId = 1L,
                    timestamp = 1_000L,
                    lat = 50.0,
                    lon = 14.0,
                    altitudeM = 200.0,
                    accuracyM = 5f,
                    provider = "gps",
                    speedMps = 1f,
                    accepted = false,
                    filterReason = "a\rb",
                ),
            ),
        )
        assertTrue(csv.contains("\"a\rb\""))
    }

    @Test
    fun freestyleLoggedSetsDistributeRemainderSeconds() {
        val three = loggedSets("BENCH_PRESS", 125, 3, 10, 80.0)
        assertEquals(listOf(42, 42, 41), three.map { it.seconds })
        assertEquals(125, three.sumOf { it.seconds })

        val short = loggedSets("BENCH_PRESS", 5, 6, 10, 80.0)
        assertEquals(5, short.sumOf { it.seconds })
    }

    @Test
    fun walkCaloriesPrecedingSegmentUnaffectedByResumedPointVerticalAccuracy() {
        val startMs = Instant.parse("2026-08-01T08:00:00Z").toEpochMilli()
        val climbing = (0..20).map { sec ->
            TrackPointEntity(
                trackId = 1L,
                timestamp = startMs + sec * 1_000L,
                lat = 50.0 + sec * 0.000009,
                lon = 14.0,
                altitudeM = 200.0 + sec * 0.25,
                verticalAccuracyM = 3f,
                accuracyM = 5f,
                provider = "gps",
                speedMps = 1.0f,
                movementType = RouteMovement.WALKING.name,
                accepted = true,
                segmentStart = sec == 0,
            )
        }
        val base = walkCalories(climbing, weightKg = 80.0, heightCm = 180, restingKcalPerHour = 74.0)
        val resumed = climbing + TrackPointEntity(
            trackId = 1L,
            timestamp = startMs + 600_000L,
            lat = 50.01,
            lon = 14.01,
            altitudeM = 210.0,
            verticalAccuracyM = 10f,
            accuracyM = 5f,
            provider = "gps",
            speedMps = 1.0f,
            movementType = RouteMovement.WALKING.name,
            accepted = true,
            segmentStart = true,
        )
        val afterResume = walkCalories(resumed, weightKg = 80.0, heightCm = 180, restingKcalPerHour = 74.0)
        assertEquals(base, afterResume, 1e-9)
    }

    @Test
    fun routineOutcomesPreserveMeasuredFloors() {
        val stairs = RoutineExercise(
            routineId = 1L,
            position = 0,
            activityCode = "STAIRS",
            durationMinutes = 3.0,
            sets = 1,
        )
        val phases = routinePhases(listOf(RoutineBlock(listOf(stairs))))
        val exerciseIdx = phases.indexOfFirst { it.kind == PhaseKind.EXERCISE }
        val spent = IntArray(phases.size).also { it[exerciseIdx] = 180 }
        val held = BooleanArray(phases.size)
        val doneReps = IntArray(phases.size) { -1 }.also { it[exerciseIdx] = 156 }
        val doneFloors = IntArray(phases.size).also { it[exerciseIdx] = 3 }
        val outcomes = routineOutcomes(
            phases = phases,
            spent = spent,
            held = held,
            doneReps = doneReps,
            doneFloors = doneFloors,
        )
        val set = outcomes.single().done.single()
        assertEquals(156, set.repsDone)
        assertEquals(3, set.floorsDone)
        assertEquals(3, set.asDone(stairs).floors)
    }

    // ─── Track 10 (Grok 4.7 + Direct): WorkPlace, SleepDial/EntryEditor, WidgetClock, Drink ────

    @Test
    fun workPlaceWestwardZoneChangeKeepsQuietDayQuietUntilNextLocalDay() {
        val london = ZoneId.of("Europe/London")
        val newYork = ZoneId.of("America/New_York")
        val tapAt = LocalDateTime.of(2026, 7, 11, 0, 20).atZone(london).toInstant().toEpochMilli()
        val memory = quietMemory(LocalDate.of(2026, 7, 11), tapAt)
        val idle = WorkSession()

        // Same instant in New York is 2026-07-10 19:20 EDT: must stay quiet and not auto-start.
        val nyDay = LocalDate.of(2026, 7, 10)
        assertFalse(memory.watching(idle, nyDay, newYork))
        val sameEvening = decideWorkCheck(memory, idle, PlaceReading.INSIDE, tapAt + 60_000L, nyDay, newYork)
        assertEquals(WorkAutoAct.None, sameEvening.act)

        // Next local day in New York (2026-07-11): watching resumes normally.
        val nextDay = LocalDate.of(2026, 7, 11)
        assertTrue(memory.watching(idle, nextDay, newYork))
    }

    @Test
    fun usualWorkHoursPreservesWallClockEndAcrossDstTransitions() {
        val newYork = ZoneId.of("America/New_York")

        fun dstSession(day: LocalDate): JournalEntry {
            val from = LocalDateTime.of(day, LocalTime.of(1, 0)).atZone(newYork).toInstant().toEpochMilli()
            val to = LocalDateTime.of(day, LocalTime.of(9, 0)).atZone(newYork).toInstant().toEpochMilli()
            return workEntry(listOf(WorkSegment(from, to)), "Work", newYork)!!
        }

        // Spring forward (2026-03-08) is 7 elapsed hours for 01:00..09:00 wall clock.
        val springRows = listOf(
            dstSession(LocalDate.of(2026, 3, 8)),
            dstSession(LocalDate.of(2026, 3, 9)),
            dstSession(LocalDate.of(2026, 3, 10)),
        )
        assertEquals(
            UsualHours(60, 540),
            usualWorkHours(springRows, LocalDate.of(2026, 3, 12), newYork, emptySet()),
        )

        // Fall back (2026-11-01) is 9 elapsed hours for 01:00..09:00 wall clock.
        val fallRows = listOf(
            dstSession(LocalDate.of(2026, 11, 1)),
            dstSession(LocalDate.of(2026, 11, 2)),
            dstSession(LocalDate.of(2026, 11, 3)),
        )
        assertEquals(
            UsualHours(60, 540),
            usualWorkHours(fallRows, LocalDate.of(2026, 11, 5), newYork, emptySet()),
        )
    }

    @Test
    fun sleepDurationMinutesMatchesElapsedNightAcrossDstTransitions() {
        val newYork = ZoneId.of("America/New_York")
        val springEnd = LocalDate.of(2024, 3, 10)
        val fallEnd = LocalDate.of(2024, 11, 3)

        assertEquals(420, sleepDurationMinutes(springEnd, 23 * 60, 7 * 60, newYork))
        assertEquals(540, sleepDurationMinutes(fallEnd, 23 * 60, 7 * 60, newYork))
        assertNull(sleepLengthMismatch(sleepDurationMinutes(springEnd, 23 * 60, 7 * 60, newYork), "420"))
    }
}

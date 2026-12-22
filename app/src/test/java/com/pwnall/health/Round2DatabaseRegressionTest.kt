package com.pwnall.health

import android.app.AlarmManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class Round2DatabaseRegressionTest {
    private lateinit var db: StepsDb
    private val utc = ZoneId.of("UTC")

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    }

    @After
    fun close() = db.close()

    @Test
    fun duplicateWgerRowsInOneFileAreInsertedOnce() = runBlocking {
        val csv = """
            Date,Weight
            2025-06-01 08:00:00+00:00,80.00
            2025-06-01 08:00:00+00:00,80.00
        """.trimIndent()
        val first = db.importWorkoutExport(csv, utc, imperial = false, weightTitle = "Weight")
        assertEquals(WorkoutExportApp.WGER, first.app)
        assertEquals(1, first.added)
        assertEquals(1, first.alreadyHeld)
        assertEquals(1, db.dao().allJournal().size)

        val second = db.importWorkoutExport(csv, utc, imperial = false, weightTitle = "Weight")
        assertEquals(0, second.added)
        assertEquals(2, second.alreadyHeld)
    }

    @Test
    fun partialLegacyRoutineSavesOnlyCompletedSetCountAndTimedStairsPersistsFloors() {
        val resources = RuntimeEnvironment.getApplication().resources
        val profile = UserProfile(sex = "MALE", weightKg = 80.0, heightCm = 180, birthDate = "1990-01-01")
        val day = LocalDate.of(2026, 9, 25)

        val legacyBench = RoutineExercise(
            routineId = 1L,
            position = 0,
            activityCode = "BENCH_PRESS",
            durationMinutes = 3.0,
            sets = 3,
            reps = 10,
            loadKg = 80.0,
            setsJson = "",
        )
        val phases = routinePhases(listOf(RoutineBlock(listOf(legacyBench))))
        val firstExercise = phases.indexOfFirst { it.kind == PhaseKind.EXERCISE }
        val partialOutcome = routineOutcomes(
            phases = phases,
            spent = IntArray(phases.size).also { it[firstExercise] = 60 },
            held = BooleanArray(phases.size),
            doneReps = IntArray(phases.size) { -1 },
        )
        val partialRow = sessionRows(resources, profile, partialOutcome, day, 1_000_000L).single()
        assertEquals(1, partialRow.sets)
        assertEquals(10, partialRow.reps)
        assertEquals(80.0, partialRow.loadKg!!, 1e-6)
        assertEquals(800.0, strengthSetsOf(partialRow).sumOf { it.loadKg * it.reps }, 1e-6)

        // Direct full-template logging (unsplit outcome with plannedSets == 1) still keeps exercise.sets.
        val wholeOutcome = listOf(
            RoutineOutcome(
                exercise = legacyBench,
                done = listOf(SetDone(null, 180, 0)),
                plannedSets = 1,
                plannedSeconds = 180,
            ),
        )
        val wholeRow = sessionRows(resources, profile, wholeOutcome, day, 1_000_000L).single()
        assertEquals(3, wholeRow.sets)

        // Timed stairs routine persists measured floors in the encoded set payload (even with 0 steps).
        val stairs = RoutineExercise(
            routineId = 2L,
            position = 0,
            activityCode = "STAIRS",
            durationMinutes = 2.0,
            sets = 1,
        )
        val stairsPhases = routinePhases(listOf(RoutineBlock(listOf(stairs))))
        val stairsIdx = stairsPhases.indexOfFirst { it.kind == PhaseKind.EXERCISE }
        val stairsOutcomes = routineOutcomes(
            phases = stairsPhases,
            spent = IntArray(stairsPhases.size).also { it[stairsIdx] = 120 },
            held = BooleanArray(stairsPhases.size),
            doneReps = IntArray(stairsPhases.size) { -1 },
            doneFloors = IntArray(stairsPhases.size).also { it[stairsIdx] = 3 },
        )
        val stairsRow = sessionRows(resources, profile, stairsOutcomes, day, 1_000_000L).single()
        val decoded = decodeSetsFromJson(stairsRow.measurementPayloadJson)
        assertEquals(1, decoded.size)
        assertEquals(3, decoded.single().floors)
    }

    private suspend fun seedExportTrack(startedAt: Long, endedAt: Long) {
        val trackId = db.dao().insertTrack(
            TrackEntity(
                startedAt = startedAt,
                endedAt = endedAt,
                distanceMeters = 2_000.0,
                elevationGainM = 45.0,
            ),
        )
        db.dao().insertPoint(
            TrackPointEntity(
                trackId = trackId,
                timestamp = startedAt,
                lat = 50.0,
                lon = 14.0,
                altitudeM = 200.0,
                accuracyM = 5f,
                provider = "gps",
                speedMps = 1.5f,
                accepted = true,
            ),
        )
        db.dao().insertPoint(
            TrackPointEntity(
                trackId = trackId,
                timestamp = endedAt,
                lat = 50.01,
                lon = 14.01,
                altitudeM = 245.0,
                accuracyM = 5f,
                provider = "gps",
                speedMps = 1.6f,
                accepted = true,
            ),
        )
    }

    @Test
    fun exportActivityRecordsCachesPublishedRouteOnlyWhenAllThreeInsertsSucceed() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val now = Instant.parse("2026-10-05T12:00:00Z")
        seedExportTrack(now.minusSeconds(1_800).toEpochMilli(), now.minusSeconds(600).toEpochMilli())

        var denyElevation = true
        var distanceAttempts = 0
        var elevationAttempts = 0
        val client = Proxy.newProxyInstance(
            HealthConnectClient::class.java.classLoader,
            arrayOf(HealthConnectClient::class.java),
        ) { _, method, args ->
            when (method.name) {
                "insertRecords" -> {
                    val records = args[0] as List<*>
                    if (records.any { it is DistanceRecord }) distanceAttempts++
                    if (records.any { it is ElevationGainedRecord }) {
                        elevationAttempts++
                        if (denyElevation) throw SecurityException("WRITE_ELEVATION_GAINED")
                    }
                    null
                }

                "readRecords" -> throw SecurityException("skip sweep")

                else -> error("unexpected ${method.name}")
            }
        } as HealthConnectClient

        val profile = UserProfile(sex = "MALE", weightKg = 80.0, heightCm = 180, birthDate = "1990-01-01")
        val bodies = BodyOverTime(profile, emptyList())
        suspend fun runExport() = exportActivityRecords(app, db, client, now, emptyList(), bodies, utc, 1L)

        // First run: elevation denied -> route must NOT be cached as published.
        runExport()
        assertEquals(1, distanceAttempts)
        assertEquals(1, elevationAttempts)

        // Second run: elevation now allowed -> route is retried and cached after all three succeed.
        denyElevation = false
        runExport()
        assertEquals(2, distanceAttempts)
        assertEquals(2, elevationAttempts)

        // Third run: cached route is skipped without re-uploading.
        runExport()
        assertEquals(2, distanceAttempts)
        assertEquals(2, elevationAttempts)
    }

    @Test
    fun widgetClockClearAskedAllowsReArmingSameTimestamp() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(AlarmManager::class.java)!!
        val shadow = shadowOf(manager)
        val action = widgetClockAction(KIND_WATER)
        val atMs = 1_800_000_000_000L

        WidgetClock.clearAsked(action)
        shadow.scheduledAlarms.clear()

        WidgetClock.redrawAt(app, KIND_WATER, atMs)
        assertEquals(1, shadow.scheduledAlarms.size)

        // Deduplicated while still armed for the same instant.
        WidgetClock.redrawAt(app, KIND_WATER, atMs)
        assertEquals(1, shadow.scheduledAlarms.size)

        // Clearing on delivery allows arming the same timestamp again.
        shadow.scheduledAlarms.clear()
        WidgetClock.clearAsked(action)
        WidgetClock.redrawAt(app, KIND_WATER, atMs)
        assertEquals(1, shadow.scheduledAlarms.size)
        WidgetClock.clearAsked(action)
    }

    @Test
    fun workPlaceStoreSettlePreservesQuietInstantAcrossWestwardZoneChange() {
        val app = RuntimeEnvironment.getApplication()
        val london = ZoneId.of("Europe/London")
        val newYork = ZoneId.of("America/New_York")
        val start = LocalDateTime.of(2026, 7, 10, 9, 0).atZone(london).toInstant().toEpochMilli()

        WorkPlaceStore.savePlace(app, WorkPlace(50.0870, 14.4210, 150, 12.0, 0L))
        WorkPlaceStore.setEnabled(app, true)
        try {
            WorkPlaceStore.saveMemory(app, WorkAutoMemory(ownStart = start, lastInside = start + 600_000L))
            // Ended with nobody's tap, the session's own day is quiet, and is still that day further west.
            val settled = WorkPlaceStore.settle(app, WorkSession(), london)
            assertEquals(start, settled.quietAt)
            assertFalse(settled.watching(WorkSession(), LocalDate.of(2026, 7, 10), newYork))
        } finally {
            WorkPlaceStore.forget(app)
        }
    }

    @Test
    fun offsetQualifiedFallbackWorkoutsBothSurviveDatabaseImport() = runBlocking {
        val newYork = ZoneId.of("America/New_York")
        val csv = """
            Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Seconds
            2025-11-02 01:30:00-04:00,Early,120,Squat,1,100,5,120
            2025-11-02 01:30:00-05:00,Early,120,Squat,1,100,5,120
        """.trimIndent()
        val outcome = db.importWorkoutExport(csv, newYork, imperial = false, weightTitle = "Weight")
        assertEquals(2, outcome.added)
        assertEquals(2, db.dao().allJournal().size)
    }

    @Test
    fun reimportingSpringForwardGapWorkoutDoesNotDuplicateLegacyResolvedRow() = runBlocking {
        val newYork = ZoneId.of("America/New_York")
        val resolvedAt = LocalDateTime.of(2024, 3, 10, 3, 30).atZone(newYork).toInstant().toEpochMilli()
        // Pre-existing row written by older build that resolved gap 02:30 -> 03:30 in its marker.
        db.dao().saveJournalEntry(
            JournalEntry(
                day = "2024-03-10",
                occurredAt = resolvedAt,
                kind = KIND_ACTIVITY,
                title = "Squat",
                calories = 0.0,
                healthConnectRecordKey = "File import:Strong:2024-03-10T033000:Squat",
            ),
        )
        val csv = """
            Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Seconds
            2024-03-10 02:30:00,Early,120,Squat,1,100,5,120
        """.trimIndent()
        val outcome = db.importWorkoutExport(csv, newYork, imperial = false, weightTitle = "Weight")
        assertEquals(0, outcome.added)
        assertEquals(1, outcome.alreadyHeld)
        assertEquals(1, db.dao().allJournal().size)
    }

    @Test
    fun refreshWidgetsAfterWriteSwallowsRefreshErrorAndRethrowsCancellation() = runBlocking {
        val previous = widgetApp
        widgetApp = RuntimeEnvironment.getApplication()
        try {
            var calls = 0
            db.refreshWidgetsAfterWrite(KIND_WATER) { _, _ ->
                calls++
                throw SecurityException("alarm denied")
            }
            assertEquals(1, calls)

            var cancelled = false
            try {
                db.refreshWidgetsAfterWrite(KIND_WATER) { _, _ ->
                    throw CancellationException("caller cancelled")
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
        } finally {
            widgetApp = previous
        }
    }
}

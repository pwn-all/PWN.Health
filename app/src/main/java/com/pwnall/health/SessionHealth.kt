package com.pwnall.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi
import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.records.metadata.Metadata
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** A routine someone put on a date. The journal row points back at the template it came from. */
const val KIND_PLAN = "PLAN"

/**
 * An exercise of a template session that was never done — begun not at all, or every set of it
 * skipped. A row of its own rather than an ACTIVITY of zero minutes, so the journal can say it was not
 * done while every count of workouts, every export and every report passes it by.
 */
const val KIND_NOT_DONE = "NOT_DONE"

/** Payload key holding the routine id a plan was made from. */
const val PLAN_ROUTINE_KEY = "routineId"

internal const val MINDFULNESS_CLIENT_ID_PREFIX = "pwnfit-journal-mindful:"
private const val PLAN_CLIENT_ID_PREFIX = "pwnfit-journal-plan:"

/**
 * The two sessions published here: a breathing practice that already happened, and a workout that
 * has not happened yet.
 *
 * The mindfulness record is still marked experimental in connect-client 1.1.0. The risk is one
 * rename at the next upgrade, against a practice log that otherwise goes nowhere.
 */
@OptIn(ExperimentalMindfulnessSessionApi::class)
internal suspend fun exportSessionRecords(
    context: Context,
    db: StepsDb,
    client: HealthConnectClient,
    now: Instant,
    localEvents: List<JournalEntry>,
    zone: ZoneId,
    version: Long,
) {
    // Each type is gated on this Health Connect knowing it — see [supportsFeature]. A type it does
    // not know is neither written nor swept: the sweep reads the same unknown type back and would
    // throw the same way.
    if (client.supportsFeature(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION)) {
        val mindfulnessRecords = localEvents.healthRecords { entry ->
            if (entry.kind != KIND_BREATHING) return@healthRecords null
            val (start, end) = entry.sessionInterval(now) ?: return@healthRecords null
            MindfulnessSessionRecord(
                startTime = start,
                startZoneOffset = entry.offsetAt(start, zone),
                endTime = end,
                endZoneOffset = entry.offsetAt(end, zone),
                metadata = Metadata.manualEntry(
                    clientRecordId = publishedClientId(context, MINDFULNESS_CLIENT_ID_PREFIX, entry.id),
                    clientRecordVersion = version,
                ),
                mindfulnessSessionType = MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING,
                title = context.getString(R.string.breathing_title),
            )
        }
        client.insertChanged(mindfulnessRecords)
        removeStalePwnFitRecords(
            context,
            client,
            now,
            MindfulnessSessionRecord::class,
            MINDFULNESS_CLIENT_ID_PREFIX,
            mindfulnessRecords.mapNotNull { it.metadata.clientRecordId }.toSet(),
        )
    }
    if (client.supportsFeature(HealthConnectFeatures.FEATURE_PLANNED_EXERCISE)) {
        val planRecords = plannedSessionRecords(db, localEvents, version, journalGeneration(context))
        // A plan of a day gone by stays as it was published: its template may have been rewritten since, and the
        // steps are read off the template as it is now.
        val midnight = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        client.insertChanged(planRecords.filter { it.startTime >= midnight })
        removeStalePwnFitRecords(
            context,
            client,
            // The sweep only reads back from the instant it is given, and plans live up to a year
            // ahead: swept from today, a deleted future plan would stay published until its date.
            now.plus(Duration.ofDays(PLAN_IMPORT_FUTURE_DAYS)),
            PlannedExerciseSessionRecord::class,
            PLAN_CLIENT_ID_PREFIX,
            planRecords.mapNotNull { it.metadata.clientRecordId }.toSet(),
            // A day holds more than one plan, each of them at the day's noon: the name tells them apart.
            span = { Triple(it.startTime, it.endTime, it.title) },
        )
    }
}

/**
 * Whether the Health Connect on this phone knows a record type. The platform module gained the
 * mindfulness and planned-exercise records in later extension releases, and connect-client 1.1.0
 * answers a read or a write of a type the module lacks with an IllegalArgumentException, not an
 * empty page — which would take the whole synchronisation down on a de-Googled Android 14 before the
 * export ever ran, so such a phone would never write a single record.
 */
internal fun HealthConnectClient.supportsFeature(feature: Int): Boolean =
    features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

/** One planned session per routine someone put on a date, with a block per exercise. */
private suspend fun plannedSessionRecords(
    db: StepsDb,
    localEvents: List<JournalEntry>,
    version: Long,
    generation: String,
): List<PlannedExerciseSessionRecord> {
    val plans = localEvents.filter { it.kind == KIND_PLAN }
    // Read before the records are built, not inside [healthRecords]: that catches whatever its block
    // throws, for a row Health Connect will not take, and a failed read is not such a row. Swallowed
    // there, a cancelled export would run on to its next suspension, and a read that failed would leave
    // its plan out of the list the sweep keeps, so the sweep would withdraw a plan that was still standing.
    val exercisesOf = plans.mapNotNull { it.planRoutineId() }.distinct()
        .associateWith { db.dao().routineExercises(it) }
    return plans
        .healthRecords { entry ->
            val day = entry.day.toLocalDateOrNull() ?: return@healthRecords null
            val routineId = entry.planRoutineId() ?: return@healthRecords null
            val exercises = exercisesOf[routineId].orEmpty().ifEmpty { return@healthRecords null }
            val blocks = plannedExerciseBlocks(routineBlocks(exercises))
            PlannedExerciseSessionRecord(
                metadata = Metadata.manualEntry(
                    clientRecordId = publishedClientId(PLAN_CLIENT_ID_PREFIX, generation, entry.id),
                    clientRecordVersion = version,
                ),
                // The plan is for a day, not an hour: nobody picked a time, so none is published.
                startDate = day,
                duration = Duration.ofSeconds(
                    ((entry.durationMinutes ?: 0.0) * 60).toLong().coerceAtLeast(1),
                ),
                blocks = blocks,
                exerciseType = healthConnectExerciseType(exercises.first().activityCode),
                title = entry.title,
            )
        }
}

/** Which routine a plan row was built from, or null if the payload is missing or foreign. */
internal fun JournalEntry.planRoutineId(): Long? {
    val json = measurementPayloadJson ?: return null
    return runCatching { JSONObject(json).optLong(PLAN_ROUTINE_KEY) }.getOrNull()?.takeIf { it > 0 }
}

/** A template's steps as blocks, the rest after each but the last a block of its own, as the player has it. */
internal fun plannedExerciseBlocks(blocks: List<RoutineBlock>): List<PlannedExerciseBlock> =
    blocks.flatMapIndexed { step, block ->
        val rest = block.restSeconds.takeIf { step < blocks.lastIndex && it > 0 }
        listOfNotNull(
            plannedExerciseBlock(block),
            rest?.let { PlannedExerciseBlock(1, listOf(restStep(it)), description = null) },
        )
    }

/**
 * One step of a template as a Health Connect [PlannedExerciseBlock]: an exercise of so many equal sets of reps is its
 * one step so many times over, and anything else is written out stretch by stretch in the order the player goes
 * through it, sets of 10, 8 and 6 or a superset's rounds, with the rests between.
 */
internal fun plannedExerciseBlock(block: RoutineBlock): PlannedExerciseBlock {
    val alike = block.exercises.singleOrNull()?.takeIf { it.setsJson.isEmpty() && (it.reps ?: 0) > 0 }
    // The first phase is the player's own seconds to get ready.
    val steps = if (alike == null) {
        routinePhases(listOf(block)).drop(1).map(::plannedStep)
    } else {
        listOf(activeStep(alike, ExerciseCompletionGoal.RepetitionsGoal(alike.reps ?: 1)))
    }
    return PlannedExerciseBlock(repetitions = alike?.sets?.coerceAtLeast(1) ?: 1, steps = steps, description = null)
}

private fun plannedStep(phase: RoutinePhase): PlannedExerciseStep {
    val exercise = phase.exercise ?: return restStep(phase.seconds)
    val reps = if (exercise.setsJson.isEmpty()) {
        exercise.reps ?: 0
    } else {
        routineSets(exercise).getOrNull((phase.set - 1).coerceAtLeast(0))?.takeIf { it.seconds == 0 }?.reps ?: 0
    }
    return activeStep(
        exercise,
        if (reps > 0) {
            ExerciseCompletionGoal.RepetitionsGoal(reps)
        } else {
            ExerciseCompletionGoal.DurationGoal(Duration.ofSeconds(phase.seconds.coerceAtLeast(1).toLong()))
        },
    )
}

private fun activeStep(exercise: RoutineExercise, goal: ExerciseCompletionGoal) = PlannedExerciseStep(
    exerciseType = healthConnectSegmentType(exercise.activityCode),
    exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_ACTIVE,
    performanceTargets = emptyList(),
    completionGoal = goal,
)

private fun restStep(seconds: Int) = PlannedExerciseStep(
    exerciseType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
    exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_REST,
    performanceTargets = emptyList(),
    completionGoal = ExerciseCompletionGoal.DurationGoal(Duration.ofSeconds(seconds.toLong())),
)

/**
 * Maps an app activity code to Health Connect's [ExerciseSegment] constant for [PlannedExerciseStep],
 * distinct from [healthConnectExerciseType] which returns [ExerciseSessionRecord] constants.
 */
@Suppress("CyclomaticComplexMethod")
internal fun healthConnectSegmentType(activityCode: String?): Int = when (activityCode) {
    "WALK" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING
    "RUN" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING
    "CYCLING" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING
    "STAIRS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_STAIR_CLIMBING
    "ELLIPTICAL" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_ELLIPTICAL
    "ROWING_MACHINE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE
    "SWIMMING" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_POOL
    "HIIT" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
    "JUMP_ROPE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_JUMP_ROPE
    "JUMPING_JACKS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_JUMPING_JACK
    "PLANK" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK
    "SQUATS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT
    "LUNGES" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE
    "PULLUPS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP
    "BURPEES" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BURPEE
    "BAR_LEG_RAISE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_RAISE
    "BENCH_PRESS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS
    "DEADLIFT" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT
    "BICEPS_CURL" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_ARM_CURL
    "OVERHEAD_PRESS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS
    "LAT_PULLDOWN", "LAT_PULLDOWN_CLOSE" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN
    "BACK_EXTENSION" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_BACK_EXTENSION
    "HIP_THRUST" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIP_THRUST
    "LEG_CURL" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL
    "LEG_EXTENSION" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_EXTENSION
    "LEG_PRESS" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS
    "STRENGTH" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING
    "YOGA" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_YOGA
    "PILATES" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_PILATES
    "STRETCHING" -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_STRETCHING
    else -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT
}

/**
 * The sessions back from Health Connect. A breathing practice comes home as the row the timer
 * would have written — sessions of any other mindfulness type are someone's meditation library,
 * not a breathing log, and stay where they are. A plan another app published becomes a titled
 * entry on its date; a plan of our own is never adopted back, because the routine it pointed at
 * lives only in the database that exported it.
 */
@OptIn(ExperimentalMindfulnessSessionApi::class)
internal suspend fun importSessionRecords(context: Context, imports: HealthImport, now: Instant): Int {
    val zone = ZoneId.systemDefault()
    var imported = 0
    imported += imports.read(MindfulnessSessionRecord::class) { record, marker ->
        val breathing = record.mindfulnessSessionType ==
            MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING
        if (!breathing || record.endTime <= record.startTime) {
            null
        } else {
            val loggedAt = importedSessionInstant(
                startTime = record.startTime,
                endTime = record.endTime,
                ownRecord = record.metadata.dataOrigin.packageName == context.packageName,
            )
            val offset = if (loggedAt == record.endTime) record.endZoneOffset else record.startZoneOffset
            JournalEntry(
                day = importedDay(loggedAt, offset, zone).toString(),
                occurredAt = loggedAt.toEpochMilli(),
                kind = KIND_BREATHING,
                title = record.title?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.breathing_title),
                calories = 0.0,
                durationMinutes = Duration.between(record.startTime, record.endTime)
                    .toMillis().coerceAtLeast(1_000) / 60_000.0,
                measurementSource = "HEALTH_CONNECT",
                healthConnectRecordKey = marker,
                zoneOffsetSeconds = offset?.totalSeconds,
            )
        }
    }
    // A plan is the one thing here that lives in the future, which the default import window ends.
    imported += imports.read(
        PlannedExerciseSessionRecord::class,
        window = ImportWindow(
            now.minus(Duration.ofDays(PLAN_IMPORT_PAST_DAYS)),
            now.plus(Duration.ofDays(PLAN_IMPORT_FUTURE_DAYS)),
        ),
    ) { record, marker ->
        if (record.metadata.dataOrigin.packageName == context.packageName) {
            null
        } else {
            JournalEntry(
                day = importedDay(record.startTime, record.startZoneOffset, zone).toString(),
                occurredAt = record.startTime.toEpochMilli(),
                kind = KIND_PLAN,
                // A plan need not have a title: it is named by what is to be done.
                title = record.title?.takeIf { it.isNotBlank() }
                    ?: context.getString(foreignActivity(record.exerciseType)?.titleRes ?: R.string.activity_synced),
                calories = 0.0,
                durationMinutes = (Duration.between(record.startTime, record.endTime).toMillis() / 60_000.0)
                    .takeIf { it > 0.0 },
                measurementSource = "HEALTH_CONNECT",
                healthConnectRecordKey = marker,
                zoneOffsetSeconds = record.startZoneOffset?.totalSeconds,
            )
        }
    }
    return imported
}

/** A stale plan is history nobody trains from; a month back keeps the current week's context. */
private const val PLAN_IMPORT_PAST_DAYS = 30L
private const val PLAN_IMPORT_FUTURE_DAYS = 365L

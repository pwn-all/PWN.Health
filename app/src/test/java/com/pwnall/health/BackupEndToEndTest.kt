package com.pwnall.health

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A whole record through a real export and a real import, for the orchestration no merge test on
 * lists sees: the order the members are read in, a dose following its course and a plan its template
 * to the ids this database gave them, a template's exercises, a walk's fixes, the chats, the
 * favourites and a deleted walk's tombstone — and what a second import, or a file of this very
 * installation's after an edit, does to all of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class BackupEndToEndTest {
    /**
     * A database moved aside and its name forgotten are one step: a process that dies after the move
     * leaves its marker, and the next start forgets the name before the fresh database opens under
     * it. A move that did not happen — refused, or a death before it — forgets nothing.
     */
    @Test
    fun aRecordSetAsideTakesItsNameWithItAcrossADeath() {
        val aside = File(context.cacheDir, "steps.db.aside").apply { delete() }
        val name = installId(context)
        assertEquals(false, startOver(context, aside.path) { false })
        assertEquals(name, installId(context))

        val _ = runCatching { startOver(context, aside.path) { error("died before the move") } }
        finishStartingOver(context)
        assertEquals("a record that never moved keeps its name", name, installId(context))

        val _ = runCatching {
            startOver(context, aside.path) {
                aside.writeText("rows")
                error("died after the move")
            }
        }
        assertEquals(name, installId(context))
        finishStartingOver(context)
        val fresh = installId(context)
        assertNotEquals(name, fresh)
        finishStartingOver(context)
        assertEquals("the marker went with the forgetting", fresh, installId(context))
        aside.delete()
    }

    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var source: StepsDb
    private lateinit var target: StepsDb

    @Before
    fun open() {
        source = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        target = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    }

    @After
    fun close() {
        source.close()
        target.close()
    }

    private fun entry(kind: String, title: String, at: Long, payload: String) = JournalEntry(
        day = DAY,
        occurredAt = at,
        kind = kind,
        title = title,
        calories = 0.0,
        measurementPayloadJson = payload,
    )

    private fun fix(trackId: Long, at: Long) = TrackPointEntity(
        trackId = trackId,
        timestamp = at,
        lat = 55.75,
        lon = 37.61,
        altitudeM = null,
        accuracyM = null,
        speedMps = null,
        provider = "gps",
        accepted = true,
    )

    /**
     * The source's record: a course and a dose of it, a template with an exercise and a plan of it,
     * a walk with three fixes, a chat, a favourite, and the tombstone of a walk deleted the day before.
     */
    private suspend fun fillSource() {
        val dao = source.dao()
        val course = dao.insertMedication(Medication(name = "Metformin", startDay = DAY, createdAt = 5))
        val routine = dao.insertRoutine(Routine(name = "Legs", createdAt = 7))
        dao.insertRoutineExercise(
            RoutineExercise(routineId = routine, position = 0, activityCode = "SQUAT", durationMinutes = 10.0),
        )
        dao.insertJournalEntries(
            listOf(
                entry(KIND_MED, "Metformin", AT, """{"$MED_COURSE_KEY":$course,"slot":"WAKE"}"""),
                entry(KIND_PLAN, "Legs", AT + MINUTE, """{"$PLAN_ROUTINE_KEY":$routine}"""),
            ),
        )
        val track = dao.insertTrack(TrackEntity(startedAt = AT, endedAt = AT + 3 * MINUTE, points = 3))
        dao.insertPoints((0..2).map { fix(track, AT + it * MINUTE) })
        dao.saveChats(listOf(ChatRow(key = "chat-1", day = DAY, startedAt = AT, updatedAt = AT, payload = "[]")))
        dao.saveFavoriteFoods(
            listOf(
                FavoriteFood(key = "oats", title = "Oats", calories = 370.0, createdAt = AT),
                FavoriteFood(
                    key = "flat",
                    title = "Flat white",
                    caffeineMg = 130.0,
                    foodSource = "a=1|b=2",
                    createdAt = AT,
                ),
            ),
        )
        dao.saveTombstones(listOf(JournalTombstone(routeTombstoneKey(AT - DAY_MS), deletedAt = AT)))
    }

    /** A course and a template of the target's own, so that the source's come back under other ids. */
    private suspend fun fillTarget() {
        target.dao().insertMedication(Medication(name = "Aspirin", startDay = DAY, createdAt = 1))
        target.dao().insertRoutine(Routine(name = "Arms", createdAt = 2))
    }

    private suspend fun exported(): ByteArray =
        ByteArrayOutputStream().also { LocalBackup.export(source, it, null, null, null, SOURCE) }.toByteArray()

    private suspend fun StepsDb.restore(bytes: ByteArray, install: String) =
        LocalBackup.import(this, bytes.inputStream(), null, null, null, install)

    /** Every table this file touches, in the order the DAO lists it. */
    private suspend fun StepsDb.snapshot(): List<Any> {
        val dao = dao()
        val tracks = dao.allTracks()
        return listOf(
            dao.allJournal(),
            dao.allMedications(),
            dao.allRoutinesNow(),
            dao.allRoutineExercisesNow(),
            tracks,
            tracks.flatMap { dao.trackPointsNow(it.id) },
            dao.allChats(),
            dao.allFavoriteFoods(),
            dao.allTombstones(),
        )
    }

    /** That the dose and the plan in [db] point at its own Metformin and Legs, and the exercise is the template's. */
    private suspend fun assertReferencesFollowTheirRows(db: StepsDb) {
        val dao = db.dao()
        val course = dao.allMedications().single { it.name == "Metformin" }
        val routine = dao.allRoutinesNow().single { it.name == "Legs" }
        val journal = dao.allJournal().associateBy(JournalEntry::kind)
        val dose = JSONObject(checkNotNull(journal.getValue(KIND_MED).measurementPayloadJson))
        val plan = JSONObject(checkNotNull(journal.getValue(KIND_PLAN).measurementPayloadJson))

        assertEquals(course.id, dose.getLong(MED_COURSE_KEY))
        assertEquals(routine.id, plan.getLong(PLAN_ROUTINE_KEY))
        val exercises = dao.allRoutineExercisesNow().filter { it.routineId == routine.id }
        assertEquals(listOf("SQUAT"), exercises.map { it.activityCode })
    }

    /**
     * Onto another installation that has a course and a template of its own: every row arrives, and
     * every reference follows its row to the id it was given here, not to whatever held the old one.
     * A second import of the same file changes nothing.
     */
    @Test
    fun aWholeRecordCrossesToAnotherInstallationAndASecondImportAddsNothing() = runBlocking {
        fillSource()
        fillTarget()
        val bytes = exported()

        target.restore(bytes, TARGET)

        val dao = target.dao()
        assertEquals(listOf("Aspirin", "Metformin"), dao.allMedications().map { it.name }.sorted())
        assertEquals(listOf("Arms", "Legs"), dao.allRoutinesNow().map { it.name }.sorted())
        assertReferencesFollowTheirRows(target)
        val walk = dao.allTracks().single()
        assertEquals(AT, walk.startedAt)
        assertEquals(listOf(AT, AT + MINUTE, AT + 2 * MINUTE), dao.trackPointsNow(walk.id).map { it.timestamp })
        assertEquals(source.dao().allChats(), dao.allChats())
        assertEquals(source.dao().allFavoriteFoods(), dao.allFavoriteFoods())
        assertEquals(source.dao().allTombstones(), dao.allTombstones())

        val once = target.snapshot()
        target.restore(bytes, TARGET)

        assertEquals(once, target.snapshot())
    }

    /** This installation's own file, after a course was renamed and a dose corrected: no old copy comes back. */
    @Test
    fun anOwnFileAfterAnEditPutsNoOldCopyBesideTheCorrection() = runBlocking {
        fillSource()
        val bytes = exported()
        val dao = source.dao()
        dao.saveMedication(dao.allMedications().single().copy(name = "Metformin XR"))
        val dose = dao.allJournal().single { it.kind == KIND_MED }
        dao.upsertJournalEntry(dose.copy(title = "Metformin XR", occurredAt = dose.occurredAt + MINUTE))
        val edited = source.snapshot()

        source.restore(bytes, SOURCE)

        assertEquals(edited, source.snapshot())
    }

    /**
     * A file signed with this installation's name — no secret, and a database started over under it
     * hands the same numbers out again — whose course, template and dose sit under ids rows of
     * another kind hold here. Each id is believed only for the row it described: the unrelated rows
     * stay, the file's come in beside them, and the dose and the plan follow the file's own.
     */
    @Test
    fun aFileUnderThisInstallationsNameLosesNoRowToAnUnrelatedOneOfItsId() = runBlocking {
        fillSource()
        fillTarget()
        target.dao().insertJournalEntries(listOf(entry(KIND_WATER, "Вода", AT - MINUTE, "{}")))
        val aspirin = target.dao().allMedications().single()

        target.restore(exported(), SOURCE)

        val dao = target.dao()
        assertEquals(listOf("Aspirin", "Metformin"), dao.allMedications().map { it.name }.sorted())
        assertEquals(aspirin, dao.allMedications().single { it.name == "Aspirin" })
        assertEquals(listOf("Arms", "Legs"), dao.allRoutinesNow().map { it.name }.sorted())
        assertEquals(listOf(KIND_MED, KIND_PLAN, KIND_WATER), dao.allJournal().map { it.kind }.sorted())
        assertReferencesFollowTheirRows(target)
    }

    private companion object {
        const val SOURCE = "end-to-end-source"
        const val TARGET = "end-to-end-target"
        const val DAY = "2026-11-18"
        const val AT = 1_795_000_000_000L
        const val MINUTE = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE
    }

    /**
     * A record holding a number no clock or scale reads — infinite calories on a meal, an infinite
     * accuracy on a fix — still goes out whole and comes back, with those cells as nothing.
     */
    @Test
    fun aNonFiniteNumberDoesNotStopTheBackup() = runBlocking {
        val dao = source.dao()
        dao.insertJournalEntries(
            listOf(entry(KIND_EAT, "Soup", AT, "").copy(calories = Double.POSITIVE_INFINITY, fiberG = Double.NaN)),
        )
        val walk = dao.insertTrack(TrackEntity(startedAt = AT, endedAt = AT + MINUTE, points = 1))
        val point = fix(walk, AT).copy(accuracyM = Float.POSITIVE_INFINITY, altitudeM = Double.NEGATIVE_INFINITY)
        dao.insertPoints(listOf(point))

        target.restore(exported(), TARGET)

        val meal = target.dao().allJournal().single { it.title == "Soup" }
        assertEquals(0.0, meal.calories, 0.0)
        assertEquals(null, meal.fiberG)
        val restored = target.dao().trackPointsNow(target.dao().allTracks().single().id).single()
        assertEquals(null, restored.accuracyM)
        assertEquals(null, restored.altitudeM)
    }

    /** A route a file leaves open arrives closed, at its start, with no pause standing: nothing records into it. */
    @Test
    fun aRouteAFileLeavesOpenArrivesClosed() = runBlocking {
        val file = """{"schema":11,"tracks":[{"id":7,"startedAt":$AT,"endedAt":null,"pausedAt":$AT}]}"""

        target.restore(file.toByteArray(), TARGET)

        val walk = target.dao().allTracks().single()
        assertEquals(AT, walk.endedAt)
        assertEquals(null, walk.pausedAt)
        assertEquals(null, target.dao().activeTrackNow())
    }

    /** A profile restored with another body counts every activity's calories again from it. */
    @Test
    fun aRestoredProfileOfAnotherBodyCountsTheActivitiesAgain() = runBlocking {
        val dao = target.dao()
        dao.saveProfile(UserProfile(sex = "MALE", weightKg = 70.0, heightCm = 180, birthDate = "1996-06-15"))
        val walk = entry(
            KIND_ACTIVITY,
            "Walk",
            AT,
            "",
        ).copy(activityCode = "WALKING", met = 4.0, durationMinutes = 60.0)
        dao.insertJournalEntries(listOf(walk))
        target.recalculateJournal()
        val before = dao.allJournal().single().calories
        val file = """{"schema":11,"profile":{"sex":"MALE","weightKg":90.0,"heightCm":180,"birthDate":"1996-06-15"}}"""

        assertEquals(true, LocalBackup.importProfile(target, file.byteInputStream()))

        assertTrue(dao.allJournal().single().calories > before)
    }

    /**
     * A period day deleted and marked again: the mark is live, its day's tombstone gone, and on
     * another phone the restored mark stays. A file that carries a tombstone beside a live row of
     * the same name — written before tombstones were taken back — brings the row too: the tombstone
     * is for files that come after it.
     */
    @Test
    fun aRowWrittenAgainAfterItsDeletionIsLiveEverywhere() = runBlocking {
        val start = entry(KIND_CYCLE, "Period", AT, "")
        source.deleteJournalEvent(source.saveJournalEvent(start))
        source.saveJournalEvent(start)
        assertEquals(
            emptyList<JournalTombstone>(),
            source.dao().allTombstones().filter {
                it.recordKey.startsWith("period:")
            },
        )

        target.restore(exported(), TARGET)
        assertEquals(1, target.dao().allJournal().count { it.kind == KIND_CYCLE })

        val elsewhere = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        try {
            val file = """{"schema":11,"journalTombstones":[{"recordKey":"chat:K","deletedAt":1},""" +
                """{"recordKey":"period:$DAY","deletedAt":1}],""" +
                """"chats":[{"key":"K","day":"$DAY","startedAt":$AT,"updatedAt":$AT,"payload":"[]"}],""" +
                """"journal":[{"id":9,"day":"$DAY","occurredAt":$AT,"kind":"$KIND_CYCLE",""" +
                """"title":"Period","calories":0.0}]}"""
            elsewhere.restore(file.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
            assertEquals(listOf("K"), elsewhere.dao().allChats().map { it.key })
            assertEquals(1, elsewhere.dao().allJournal().count { it.kind == KIND_CYCLE })
            // The file's tombstones of rows live here are not kept: a later file's newer copy of the
            // chat would be held back by them.
            assertEquals(emptyList<JournalTombstone>(), elsewhere.dao().allTombstones())
            // Deleted here on purpose, the same file is held back by this phone's own tombstone.
            elsewhere.dao().deleteChatRow("K")
            elsewhere.restore(file.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
            assertEquals(emptyList<ChatRow>(), elsewhere.dao().allChats())
        } finally {
            elsewhere.close()
        }
    }

    /**
     * A progress photograph's file already on the disk with no row here — this record's before it
     * began again, or a record set aside: the same picture is named again, never copied; another
     * picture of that moment is never written over, and the restored one takes the next free moment,
     * as a picture taken here would. A second import of the file adds nothing.
     */
    @Test
    fun aPhotographOnTheDiskIsNeverWrittenOver() = runBlocking {
        val dir = File(context.filesDir, "progress-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val encode = { text: String -> java.util.Base64.getEncoder().encodeToString(text.toByteArray()) }
        File(dir, progressPhotoName(AT)).writeText("mine")
        File(dir, progressPhotoName(AT + DAY_MS)).writeText("same")
        val file = """{"schema":11,"progressPhotos":[""" +
            """{"day":"$DAY","takenAt":$AT,"file":"x","jpeg":"${encode("theirs")}"},""" +
            """{"day":"$DAY","takenAt":${AT + DAY_MS},"file":"x","jpeg":"${encode("same")}"}]}"""

        repeat(2) { LocalBackup.import(target, file.toByteArray().inputStream(), dir, null, null, TARGET) }

        assertEquals("mine", File(dir, progressPhotoName(AT)).readText())
        assertEquals("theirs", File(dir, progressPhotoName(AT + 1)).readText())
        assertEquals(
            listOf(progressPhotoName(AT + 1), progressPhotoName(AT + DAY_MS)),
            target.dao().allProgressPhotos().map { it.file }.sorted(),
        )
        assertEquals(3, dir.listFiles().orEmpty().size)
        // Another picture of a moment that has a row here is kept beside it.
        val burst = """{"schema":11,"progressPhotos":[""" +
            """{"day":"$DAY","takenAt":${AT + DAY_MS},"file":"x","jpeg":"${encode("next")}"}]}"""
        repeat(2) { LocalBackup.import(target, burst.toByteArray().inputStream(), dir, null, null, TARGET) }
        assertEquals("same", File(dir, progressPhotoName(AT + DAY_MS)).readText())
        assertEquals("next", File(dir, progressPhotoName(AT + DAY_MS + 1)).readText())
        assertEquals(3, target.dao().allProgressPhotos().size)
        val _ = dir.deleteRecursively()
    }

    /**
     * A course out of a file too old to carry its moment, given one when it was next saved, then
     * deleted: the old file does not bring it back.
     */
    @Test
    fun aLegacyCourseDeletedAfterAnEditStaysDeleted() = runBlocking {
        val old = """{"schema":11,"medications":[{"id":3,"name":"Metformin","startDay":"$DAY","dose":"500 mg"}]}"""
        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
        val dao = target.dao()
        val course = dao.allMedications().single()
        assertEquals(0L, course.createdAt)
        dao.saveMedication(course.copy(createdAt = AT))
        target.withTransaction { dao.deleteCourse(course.copy(createdAt = AT)) }

        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(emptyList<Medication>(), dao.allMedications())
    }

    /**
     * A course out of a file too old to carry its moment, deleted here; another phone gave the same
     * course a moment and backed it up: its file does not bring it back. A live course of the same
     * name and day is matched to its own copy as before, and keeps the tombstone of the deleted one.
     */
    @Test
    fun aCourseDeletedUnderItsOldNameStaysDeletedUnderItsNewOne() = runBlocking {
        val old = """{"schema":11,"medications":[{"id":3,"name":"Metformin","startDay":"$DAY"}]}"""
        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
        val dao = target.dao()
        target.withTransaction { dao.deleteCourse(dao.allMedications().single()) }
        val renamed = """{"schema":11,"medications":[{"id":3,"name":"Metformin","startDay":"$DAY","createdAt":$AT}]}"""

        target.restore(renamed.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(emptyList<Medication>(), dao.allMedications())
    }

    /**
     * A course entered by mistake and deleted, then entered again with the same name and first day:
     * the second is another course with a moment of its own, and the first one's tombstones do not
     * keep it out of a restore on another phone.
     */
    @Test
    fun aCourseEnteredAgainAfterADeletedOneIsRestored() = runBlocking {
        val first = Medication(name = "Metformin", startDay = DAY, createdAt = AT)
        target.dao().insertMedication(first)
        target.withTransaction { target.dao().deleteCourse(target.dao().allMedications().single()) }
        val second = """{"schema":11,"medications":""" +
            """[{"id":4,"name":"Metformin","startDay":"$DAY","createdAt":${AT + 1}}]}"""

        target.restore(second.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(listOf(AT + 1), target.dao().allMedications().map { it.createdAt })
    }

    /**
     * A course here with a moment, beside the tombstone of a deleted course of the same name and day
     * that had none: the file's copy of the live course is matched to it, and its dose follows it.
     */
    @Test
    fun aLiveCourseIsMatchedDespiteAnOldNamesakesTombstone() = runBlocking {
        val dao = target.dao()
        dao.insertMedication(Medication(name = "Metformin", startDay = DAY, createdAt = AT))
        val live = dao.allMedications().single()
        dao.saveTombstones(
            listOf(
                JournalTombstone(
                    courseTombstoneKey(Medication(name = "Metformin", startDay = DAY, createdAt = 0)),
                    deletedAt = 1,
                ),
            ),
        )
        val file = """{"schema":11,"medications":[{"id":40,"name":"Metformin","startDay":"$DAY","createdAt":$AT}],""" +
            """"journal":[{"id":9,"day":"$DAY","occurredAt":$AT,"kind":"$KIND_MED","title":"Metformin",""" +
            """"calories":0.0,"measurementPayloadJson":"{\"$MED_COURSE_KEY\":40,\"slot\":\"WAKE\"}"}]}"""

        target.restore(file.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(listOf(live.id), dao.allMedications().map { it.id })
        val dose = JSONObject(checkNotNull(dao.allJournal().single { it.kind == KIND_MED }.measurementPayloadJson))
        assertEquals(live.id, dose.getLong(MED_COURSE_KEY))
    }

    /** A template renamed here after a restore is the file's template: the same file again adds none. */
    @Test
    fun aTemplateRenamedAfterARestoreIsNotRestoredTwice() = runBlocking {
        fillSource()
        target.restore(exported(), TARGET)
        val dao = target.dao()
        val legs = dao.allRoutinesNow().single { it.name == "Legs" }
        dao.updateRoutine(legs.copy(name = "Lower body"))

        target.restore(exported(), TARGET)

        assertEquals(listOf("Lower body"), dao.allRoutinesNow().map { it.name })
    }

    /** A record another app wrote, deleted on another phone and live here: its tombstone is not kept. */
    @Test
    fun anImportedRecordLiveHereDropsAnotherPhonesTombstone() = runBlocking {
        val marker = "${HEALTH_IMPORT_MARKER_PREFIX}com.example:abc"
        val file = """{"schema":11,"journalTombstones":[{"recordKey":"$marker","deletedAt":1}]}"""
        target.dao().insertJournalEntries(
            listOf(entry(KIND_WATER, "Water", AT, "").copy(healthConnectRecordKey = marker)),
        )

        target.restore(file.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(emptyList<JournalTombstone>(), target.dao().allTombstones())
    }

    /** A line of the history kept here while another phone deleted it stays open to that line's newer copies. */
    @Test
    fun aHistoryLineLiveHereTakesTheNewerCopyDespiteAnotherPhonesTombstone() = runBlocking {
        val line = { at: Long, text: String ->
            """{"key":"h1","kind":"DIAGNOSIS","title":"$text","createdAt":$AT,"updatedAt":$at}"""
        }
        val first = """{"schema":11,"journalTombstones":[{"recordKey":"history:h1","deletedAt":1}],""" +
            """"medicalHistory":[${line(AT, "Asthma")}]}"""
        target.restore(first.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
        val newer = """{"schema":11,"medicalHistory":[${line(AT + 1, "Asthma, mild")}]}"""

        target.restore(newer.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(listOf("Asthma, mild"), target.dao().allMedicalHistory().map { it.title })
    }

    /**
     * Two glasses at one moment, 200 ml and 250 ml, onto a phone that holds the 250: the 200 comes in
     * beside it, and the 250 is matched to its own, not taken by the 200 and put in again.
     */
    @Test
    fun aGlassIsMatchedToItsOwnPortionBeforeAnyOther() = runBlocking {
        val glass = { ml: Double -> entry(KIND_WATER, "Water", AT, "").copy(servingG = ml) }
        source.dao().insertJournalEntries(listOf(glass(200.0), glass(250.0)))
        target.dao().insertJournalEntries(listOf(glass(250.0)))

        target.restore(exported(), TARGET)

        assertEquals(listOf(200.0, 250.0), target.dao().allJournal().map { it.servingG }.sorted())
    }

    /** A course renamed here after it was restored is the same course: the same file again adds none. */
    @Test
    fun aCourseRenamedAfterARestoreIsNotRestoredTwice() = runBlocking {
        fillSource()
        target.restore(exported(), TARGET)
        val dao = target.dao()
        val course = dao.allMedications().single { it.name == "Metformin" }
        dao.saveMedication(course.copy(name = "Metformin XR", startDay = "2026-12-01"))

        target.restore(exported(), TARGET)

        assertEquals(listOf("Metformin XR"), dao.allMedications().map { it.name })
    }

    /** An id at the top of the range out of a file of this installation's own leaves the table room to number on. */
    @Test
    fun anOwnRowAtTheTopOfTheRangeIsNumberedAfresh() = runBlocking {
        val file = """{"schema":11,"installId":"$TARGET","appointments":[""" +
            """{"id":${Long.MAX_VALUE},"specialty":"Dentist","atMs":$AT}]}"""

        target.restore(file.toByteArray(), TARGET)
        target.dao().insertAppointment(Appointment(specialty = "GP", atMs = AT + DAY_MS))

        assertEquals(2, target.dao().allAppointments().size)
        assertTrue(target.dao().allAppointments().all { it.id < Long.MAX_VALUE })
    }

    /**
     * A course out of a file too old to carry its moment, edited here — which gives it one — is the
     * same course to that file: a second restore of the file adds no second course beside it.
     */
    @Test
    fun anEditedLegacyCourseIsNotRestoredTwice() = runBlocking {
        val old = """{"schema":11,"medications":[{"id":3,"name":"Metformin","startDay":"$DAY","dose":"500 mg"}]}"""
        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
        val dao = target.dao()
        dao.saveMedication(dao.allMedications().single().copy(dose = "850 mg", createdAt = AT))

        target.restore(old.toByteArray(), "00000000-0000-0000-0000-0000000000ee")

        assertEquals(listOf("850 mg"), dao.allMedications().map { it.dose })
    }

    /**
     * One dose, marked on two phones a few minutes apart: after the merge it is one mark, so that an
     * Undo of it leaves the dose open rather than still taken.
     */
    @Test
    fun aDoseMarkedOnTwoPhonesIsOneMarkAfterTheMerge() = runBlocking {
        val course = Medication(name = "Metformin", startDay = DAY, createdAt = AT, times = "480")
        source.dao().insertMedication(course)
        target.dao().insertMedication(course)
        val there = source.dao().allMedications().single().id
        val here = target.dao().allMedications().single().id
        val dose = { courseId: Long, at: Long ->
            entry(KIND_MED, "Metformin", at, """{"$MED_COURSE_KEY":$courseId,"$MED_SLOT_KEY":"480"}""")
        }
        source.dao().insertJournalEntries(listOf(dose(there, AT + 5 * MINUTE)))
        target.dao().insertJournalEntries(listOf(dose(here, AT + 3 * MINUTE)))

        target.restore(exported(), TARGET)

        assertEquals(1, target.dao().allJournal().count { it.kind == KIND_MED })
    }

    /** A visit moved to another day is the same visit: this phone's own older file puts no copy of it back. */
    @Test
    fun aVisitMovedToAnotherDayIsNotPutBackBesideItself() = runBlocking {
        val dao = source.dao()
        dao.insertAppointment(Appointment(specialty = "Dentist", atMs = AT))
        val id = dao.allAppointments().single().id
        val before = exported()
        dao.saveAppointment(dao.allAppointments().single().copy(atMs = AT + 3 * DAY_MS))

        source.restore(before, SOURCE)

        assertEquals(listOf(id to AT + 3 * DAY_MS), dao.allAppointments().map { it.id to it.atMs })
    }

    /**
     * A visit deleted on purpose stays deleted: an older file of this phone's, or one from another phone
     * that carries the visit, puts back neither it nor its reminder; a visit that is another one is let in.
     */
    @Test
    fun aDeletedVisitStaysDeleted() = runBlocking {
        val dao = source.dao()
        dao.insertAppointment(Appointment(specialty = "Dentist", atMs = AT))
        val before = exported()
        source.deleteVisit(context, dao.allAppointments().single())

        source.restore(before, SOURCE)
        target.restore(before, TARGET)
        assertEquals(emptyList<Appointment>(), dao.allAppointments())
        assertEquals(1, target.dao().allAppointments().size)

        // The tombstone travels: the phone that still had it takes the deletion from the next file.
        target.dao().deleteAppointment(target.dao().allAppointments().single().id)
        target.restore(exported(), TARGET)
        target.restore(before, TARGET)
        assertEquals(emptyList<Appointment>(), target.dao().allAppointments())

        // Moved before it was deleted, the copy of it as it was is no other visit either; a note added
        // leaves a reminder in the shade standing, a move takes it down.
        dao.insertAppointment(Appointment(specialty = "GP", atMs = AT, remindedAt = AT - DAY_MS))
        val booked = dao.allAppointments().single()
        val beforeMove = exported()
        assertFalse(source.saveVisit(booked.copy(note = "bring the letter")))
        assertTrue(source.saveVisit(booked.copy(atMs = AT + 2 * DAY_MS)))
        source.deleteVisit(context, dao.allAppointments().single())
        source.restore(beforeMove, SOURCE)
        assertEquals(emptyList<Appointment>(), dao.allAppointments())

        // Another visit at another hour is another visit.
        dao.insertAppointment(Appointment(specialty = "Dentist", atMs = AT + DAY_MS))
        val later = exported()
        dao.deleteAppointment(dao.allAppointments().single().id)
        source.restore(later, SOURCE)
        assertEquals(listOf(AT + DAY_MS), dao.allAppointments().map { it.atMs })
    }

    /** A count no day holds, out of a hand-edited file, stays out: the merge keeps the larger figure for good. */
    @Test
    fun anImpossibleStepCountStaysOut() = runBlocking {
        val file = """{"schema":11,"days":[{"day":"$DAY","steps":9000000000},{"day":"2026-01-02","steps":4000}],""" +
            """"hourlySteps":[{"day":"$DAY","hour":25,"steps":10},{"day":"$DAY","hour":9,"steps":-5},""" +
            """{"day":"2026-01-02","hour":9,"steps":4000},{"day":"2026-01-02","hour":4294967305,"steps":10},""" +
            """{"day":"2026-01-03","hour":9,"steps":900000},{"day":"2026-01-03","hour":9.75,"steps":10}],""" +
            """"directBleStepDays":[{"sourceId":"ring","day":"$DAY","steps":50000000,"updatedAt":1}]}"""
        val withDay = file.replace(""""days":[""", """"days":[{"day":"2026-01-03","steps":4000},""")

        target.restore(withDay.toByteArray(), TARGET)

        // An hour no person walks raises nothing, nor does an hour that is no whole hour.
        assertEquals(
            listOf("2026-01-02" to 4000L, "2026-01-03" to 4000L),
            target.dao().allLocalDays().map { it.day to it.steps },
        )
        // Every hour as it stands: none out of range, none fractional, none negative, none past an hour's walking.
        assertEquals(
            listOf(Triple("2026-01-02", 9, 4000L)),
            target.dao().allHourSteps().map { Triple(it.day, it.hour, it.steps) },
        )
        assertEquals(emptyList<DirectBleDaySteps>(), target.dao().allDirectBleDays())
    }

    /** Two identical glasses of water back-dated to one day: a phone holding one takes the second from the file. */
    @Test
    fun twoIdenticalRowsAreTwoRowsInTheMerge() = runBlocking {
        val water = entry(KIND_WATER, "Water", AT, "")
        source.dao().insertJournalEntries(listOf(water, water))
        target.dao().insertJournalEntries(listOf(water))

        target.restore(exported(), TARGET)

        assertEquals(2, target.dao().allJournal().count { it.kind == KIND_WATER })
        target.restore(exported(), TARGET)
        assertEquals(2, target.dao().allJournal().count { it.kind == KIND_WATER })
    }

    /** A chat gone on with after a first backup: the second one's row takes the first one's place, not beside it. */
    @Test
    fun aChatGoneOnWithBringsItsNewerRow() = runBlocking {
        suspend fun file(severity: SymptomSeverity, revision: Int): JournalEntry {
            val report = SymptomReport(Symptom.DIZZINESS, severity = severity, chat = SymptomChat())
            val row = entry(KIND_SYMPTOM, "Dizziness", AT, encodeSymptomPayload(report, "K"))
            val link = FiledLink(KIND_SYMPTOM, at = AT, title = "Dizziness", wsig = rowSig(row))
            val log = ChatLog(threads = listOf(ChatThread(0, report, filed = listOf(link))), next = 1, rev = revision)
            val dao = source.dao()
            dao.allJournal().forEach { dao.deleteJournalEntry(it.id) }
            val _ = dao.saveJournalEntry(row)
            dao.saveChats(listOf(ChatRow("K", DAY, AT, AT + revision, encodeChatLog(log, pending = false))))
            return row
        }
        val first = file(SymptomSeverity.MILD, 1)
        val older = exported()
        target.restore(older, TARGET)
        val second = file(SymptomSeverity.SEVERE, 2)
        assertNotEquals(rowSig(first), rowSig(second))

        target.restore(exported(), TARGET)
        assertEquals(listOf(rowSig(second)), target.dao().allJournal().map(::rowSig))
        // The older file again changes nothing.
        target.restore(older, TARGET)
        assertEquals(listOf(rowSig(second)), target.dao().allJournal().map(::rowSig))
    }

    /** A mood told by its dial, and what it was about after a first backup: one mood, the fuller one. */
    @Test
    fun aMoodToldFurtherAfterABackupIsOneMood() = runBlocking {
        suspend fun file(payload: String, revision: Int): JournalEntry {
            val row = entry(KIND_MOOD, "Mood", AT, payload).copy(moodScore = 3)
            val link = FiledLink(KIND_MOOD, at = AT, title = "Mood", wsig = rowSig(row))
            val thread = ChatThread(0, SymptomReport(Symptom.MOOD, chat = SymptomChat()), filed = listOf(link))
            val dao = source.dao()
            dao.allJournal().forEach { dao.deleteJournalEntry(it.id) }
            val _ = dao.saveJournalEntry(row)
            val log = ChatLog(threads = listOf(thread), next = 1, rev = revision)
            dao.saveChats(listOf(ChatRow("K", DAY, AT, AT + revision, encodeChatLog(log, pending = false))))
            return row
        }
        val _ = file("""{"kind":"MOMENT"}""", 1)
        val older = exported()
        target.restore(older, TARGET)
        val second = file("""{"kind":"MOMENT","labels":["SAD"]}""", 2)
        val newer = exported()

        target.restore(newer, TARGET)
        assertEquals(listOf(rowSig(second)), target.dao().allJournal().map(::rowSig))
        target.restore(older, TARGET)
        assertEquals(listOf(rowSig(second)), target.dao().allJournal().map(::rowSig))

        // Edited on its page since, it is the person's own, and no file writes over it.
        val mine = target.dao().allJournal().single()
        val _ = target.dao().saveJournalEntry(mine.copy(moodScore = 5))
        target.restore(newer, TARGET)
        assertEquals(5, target.dao().allJournal().single { it.id == mine.id }.moodScore)
    }

    /**
     * A course and a chat deleted on this phone, then an older backup that still holds them
     * restored: neither comes back, and on another phone the file's tombstones keep them out too.
     */
    @Test
    fun aDeletedCourseAndChatStayDeletedThroughAnOlderBackup() = runBlocking {
        fillSource()
        val older = exported()
        target.restore(older, SOURCE)
        val dao = target.dao()
        val course = dao.allMedications().single { it.name == "Metformin" }
        target.withTransaction {
            dao.deleteCourse(course)
            dao.deleteChatRow("chat-1")
        }

        target.restore(older, SOURCE)

        assertEquals(emptyList<Medication>(), dao.allMedications().filter { it.name == "Metformin" })
        assertEquals(emptyList<ChatRow>(), dao.allChats())

        val elsewhere = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        try {
            val now = ByteArrayOutputStream().also { LocalBackup.export(target, it, null, null, null, TARGET) }
            elsewhere.restore(now.toByteArray(), "00000000-0000-0000-0000-0000000000ee")
            elsewhere.restore(older, "00000000-0000-0000-0000-0000000000ee")
            assertEquals(emptyList<Medication>(), elsewhere.dao().allMedications().filter { it.name == "Metformin" })
            assertEquals(emptyList<ChatRow>(), elsewhere.dao().allChats())
        } finally {
            elsewhere.close()
        }
    }
}

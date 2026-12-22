package com.pwnall.health

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import androidx.annotation.StringRes
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import kotlin.math.abs

/**
 * The schema a backup is stamped with, raised only for what an older app cannot read safely.
 *
 * The reader skips members it does not know and merges the ones it does, so a member an older
 * reader can do without arrives under the current number: `externalStepDays` and `installId` came
 * under 7. A member an older reader does not survive quietly raises it, because a file that loses
 * its photographs in silence is worse than a file that is refused: an older app says
 * "unsupported version" and stops. Files of every schema from 1 on import here.
 *
 * Schema 8 is raised for three things a file of 7 can already carry: the progress photographs,
 * base64 rows an older reader skips with `skipValue` and drops without a word; the sealed
 * `PWNFITENC` container, which an older reader shows as a raw parse error rather than as a version
 * it does not know; and the `installId` whose absence changes which tombstones are believed.
 *
 * Schema 9 adds the chats. An older app would skip the member with `skipValue` and lose every
 * conversation without a word, and with it the only place a chat's words are kept, so it is refused
 * instead.
 *
 * Schema 10 adds the photographs taken on a walk. An older app would skip those base64 rows the
 * same way and bring every route back without its pictures, saying nothing, so it is refused too.
 *
 * Schema 11 adds the photographs of lab sheets. A panel's row names its sheet by a `content://`
 * reference into the app's own folder; without the folder in the file, a restore would bring the
 * row back pointing at nothing, and the report for the doctor would fail on it. An older app would
 * skip the member and lose every sheet the same quiet way, so it is refused.
 *
 * Schema 12 adds a favourite's caffeine and the source of its figures. An older app would bring the
 * coffee back as a food without caffeine, and every cup logged from it would count as none.
 */
private const val BACKUP_SCHEMA = 12

/** Points are read in pages because the table grows at roughly a row a second while tracking. */
private const val TRACK_POINT_PAGE = 2_000

/**
 * What an export holds — or, after an import, what the merge changed, so that a second import of one
 * file says zero: [days] counts the days the file brought or raised the total of ([changedDays]),
 * [journalEntries] the rows it added.
 */
data class BackupSummary(
    val days: Int,
    val journalEntries: Int,
    /** Pictures whose file could not take its name as the rows were committed; their rows were not written. */
    val photosLost: Int = 0,
    /**
     * Entries the file held that were deleted here on purpose, and so stayed out ([withoutTombstoned]).
     * Said beside the count, or "0 records" is all a person learns who imported a copy to get one back.
     */
    val heldBack: Int = 0,
    /**
     * Journal rows the file held whose day does not read as one, and so stayed out ([withReadableDays]).
     * Counted for the same reason: a row left out without a word is a history that came back short.
     */
    val undated: Int = 0,
    /**
     * Work sessions the file held that share worked time with one here, and so stayed out
     * ([withoutOverlappingWork]). Counted because one may hold an hour the session here does not.
     */
    val overlapping: Int = 0,
    /** Periods the file held that clash with one here, and so stayed out ([withBackupPeriodsThatFit]). */
    val clashingPeriods: Int = 0,
)

class UnsupportedBackupVersionException : IllegalArgumentException()

/**
 * Which sentence a failed import is reported with.
 *
 * A file that stops early, and one that is not what this app writes, are said in the reader's own
 * language: a copy cut short on its way out of a cloud folder is the commonest damaged file there
 * is, and "truncated backup" inside a translated sentence would tell most people nothing. What the reader
 * itself refuses — a member missing, a number that is not one, a token out of place — is a damaged
 * or foreign file whichever class reports it. Anything else, a full disk or a provider that went
 * away, keeps the general line, which ends in the system's own words.
 */
@StringRes
internal fun importFailureRes(failure: Throwable): Int = when (failure) {
    is WrongBackupPasswordException -> R.string.profile_import_wrong_password

    is UnsupportedBackupVersionException -> R.string.profile_import_unsupported

    is TruncatedBackupException, is EOFException -> R.string.profile_import_truncated

    is JSONException, is MalformedJsonException, is DateTimeException,
    is IllegalArgumentException, is IllegalStateException,
    -> R.string.profile_import_damaged

    else -> R.string.profile_import_error
}

/** [importFailureRes] as text; the two sentences that end in the failure's own words are given them. */
internal fun importFailureText(resources: Resources, failure: Throwable): String =
    when (val sentence = importFailureRes(failure)) {
        R.string.profile_import_damaged, R.string.profile_import_error ->
            resources.getString(sentence, failure.message ?: failure.javaClass.simpleName)

        else -> resources.getString(sentence)
    }

/**
 * The lines an import's summary ends with: one when the file held entries deleted here, one when it
 * held rows whose day could not be read, one when it held work sessions overlapping one here, one
 * when it held periods clashing with one here, and nothing where it held none of them.
 */
internal fun Resources.heldBackLine(summary: BackupSummary): String =
    (if (summary.heldBack > 0) "\n" + getString(R.string.backup_held_back, summary.heldBack) else "") +
        (if (summary.undated > 0) "\n" + getString(R.string.backup_undated, summary.undated) else "") +
        (if (summary.overlapping > 0) "\n" + getString(R.string.backup_overlapping_work, summary.overlapping) else "") +
        (
            if (summary.clashingPeriods > 0) {
                "\n" + getString(R.string.backup_clashing_periods, summary.clashingPeriods)
            } else {
                ""
            }
            )

/**
 * What the export's password field says under itself: that the password is still too short, or
 * nothing. Said on the field, as a repeat that differs is — a button that stays grey does not say
 * what it is waiting for.
 */
internal fun exportPasswordError(resources: Resources, password: String): String? =
    resources.getString(R.string.profile_password_short, BackupCrypto.MIN_PASSWORD_LENGTH)
        .takeIf { exportPasswordTooShort(password) }

object LocalBackup {
    /**
     * One transaction around every read, including the paged one that runs while the file is being
     * written: a recording started between two of them would otherwise put points in the file whose
     * track is not, and the foreign key would refuse the whole restore years later.
     *
     * The same transaction lasts for as long as [output] takes to accept the rows, so the caller
     * hands over something local — a file in the cache — and copies it to wherever the backup is
     * going afterwards. A document on a cloud provider takes as long as its upload, and Room's
     * write lock held for that long is the pedometer's inserts and a route's start waiting on the
     * network. The pictures are written after the transaction, from the rows read inside it: their
     * bytes are files beside the database, and encoding a year of them as base64 would hold the same
     * lock for as long as that took.
     *
     * A read transaction would not spare the writers what wait is left: over an open helper, as
     * here, Room 2.8.5 runs every transaction, a reader's too, one at a time on its transaction
     * thread, and SQLCipher begins a read-only one as an exclusive one.
     *
     * [installId] names the installation whose row ids the file's tombstones carry. [photos],
     * [medicinePhotos], [walkPhotos], [routinePhotos] and [labCaptures] are the directories the
     * progress pictures, the courses' photographs, the ones taken on a walk, the templates' pictures
     * and the lab sheets' photographs are read from; without one, that kind is left out of the file.
     */
    @Suppress("CyclomaticComplexMethod", "LongParameterList") // Every nullable field; a directory per kind of picture.
    suspend fun export(
        db: StepsDb,
        output: OutputStream,
        photos: File?,
        medicinePhotos: File?,
        walkPhotos: File?,
        installId: String,
        routinePhotos: File? = null,
        labCaptures: File? = null,
    ): BackupSummary = output.bufferedWriter().use { writer ->
        // Written a table and a row at a time: the whole database rendered as one string is more
        // than the heap holds once a phone has a year of tracks behind it.
        val pictured = db.withTransaction {
            val dao = db.dao()
            val profile = dao.profileNow()
            // `days` can contain pre-v15 totals of unknown origin. Keep their UI history together with
            // the provenance marker that prevents them from being exported as phone-owned data.
            val days = dao.allLocalDays()
            val directBleDays = dao.allDirectBleDays()
            val legacyStepDays = dao.allLegacyStepDays().map { it.day }
            val journal = dao.allJournal()
            val open = dao.openTrackSeen()
            val tracks = dao.allTracks().map { if (it.id == open?.id) open else it }
            writer.write("{\"schema\":$BACKUP_SCHEMA")
            writer.write(",\"exportedAt\":${System.currentTimeMillis()}")
            writer.write(",\"installId\":${JSONObject.quote(installId)}")
            writer.write(",\"profile\":${profile?.toJson() ?: JSONObject.NULL}")
            writer.write(",\"legacyStepDays\":${JSONArray(legacyStepDays)}")
            writer.writeTable("days", days, DaySteps::toJson)
            writer.writeTable("appOpenDays", dao.allAppOpenDays(), AppOpenDay::toJson)
            writer.writeTable("externalStepDays", dao.allExternalDays(), ExternalDaySteps::toJson)
            writer.writeTable("externalStepOriginDays", dao.allExternalOriginDays(), ExternalOriginDaySteps::toJson)
            writer.writeTable("directBleStepDays", directBleDays, DirectBleDaySteps::toJson)
            writer.writeTable("journal", journal, JournalEntry::toJson)
            writer.writeTable("tracks", tracks, TrackEntity::toJson)
            writer.writeTrackPoints(dao)
            writer.writeTable("appointments", dao.allAppointments(), Appointment::toJson)
            writer.writeTable("routineExercises", dao.allRoutineExercisesNow(), RoutineExercise::toJson)
            writer.writeTable("hourlySteps", dao.allHourSteps(), HourSteps::toJson)
            writer.writeTable("barometerDays", dao.allBarometerDays(), BarometerDay::toJson)
            writer.writeTable("journalTombstones", dao.allTombstones(), JournalTombstone::toJson)
            writer.writeTable("favoriteFoods", dao.allFavoriteFoods(), FavoriteFood::toJson)
            writer.writeTable("medicalHistory", dao.allMedicalHistory(), MedicalHistoryRow::toJson)
            writer.writeTable("chats", dao.allChats(), ChatRow::toJson)
            writer.writeTable("savedDishes", dao.allSavedDishes(), SavedDish::toJson)
            PicturedRows(
                BackupSummary(days.size, journal.size),
                dao.allTrackPhotos(),
                // The two tables that hold a plan rather than a measurement — these and the visits
                // above. Without them a restore would return every reading and silently drop the
                // prescription that explains half of them.
                dao.allMedications(),
                dao.allRoutinesNow(),
                dao.allProgressPhotos(),
                labCaptureNames(journal),
            )
        }
        // Still after the routes and their points, which is all the reader asks of their order. A
        // picture whose file has gone since its row was read is left out, as one already gone is.
        writer.writeTrackPhotos(pictured.trackPhotos, walkPhotos)
        writer.writeTable("medications", pictured.medications, Medication::toJson) {
            photoFile(it.photo, medicinePhotos)
        }
        writer.writeTable("routines", pictured.routines, Routine::toJson) { photoFile(it.photo, routinePhotos) }
        writer.writeProgressPhotos(pictured.progressPhotos, photos)
        writer.writeLabCaptures(pictured.labCaptures, labCaptures)
        writer.write("}")
        pictured.summary
    }

    /**
     * The profile out of a backup, and nothing else.
     *
     * Its own action because it is the one table a merge cannot decide. Every other table either
     * accumulates, so the larger figure wins, or is a row that is present or absent. A profile is a
     * set of current answers with no record of when each was given, so restoring it is a
     * replacement — and replacement is a thing to be asked for, not a side effect of importing a
     * journal. Returns false when the file carries no profile.
     */
    suspend fun importProfile(db: StepsDb, input: InputStream): Boolean {
        val profile = JsonReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
            reader.readSchemaFirst()
            var restored: UserProfile? = null
            while (reader.hasNext()) {
                if (reader.nextName() == "profile") {
                    restored = reader.nextNullableObject { it.toProfile().plausible() }
                } else {
                    reader.skipValue()
                }
            }
            reader.finishBackup()
            restored
        } ?: return false
        db.replaceProfile(profile)
        return true
    }

    /**
     * [photos] is where restored progress photographs are written; without one they are read past,
     * because a row naming a file that does not exist is worse than no row. [medicinePhotos] is the
     * same for the courses' photographs, and a course restored without one comes back without its
     * picture; [walkPhotos] for the photographs taken on a walk, without which a route comes back
     * without them; [routinePhotos] for the templates' pictures; [labCaptures] for the lab sheets'
     * photographs, whose rows keep pointing at the names the sheets come back under. [installId] is
     * this installation's, against which the file's own is checked before a tombstone naming a row
     * by its id is believed: see [importableTombstones]. [working] is what the work timer has on the clock,
     * which the file's sessions must not overlap any more than those written down.
     */
    @Suppress("CyclomaticComplexMethod", "LongParameterList") // Every optional list; a directory per kind of picture.
    internal suspend fun import(
        db: StepsDb,
        input: InputStream,
        photos: File?,
        medicinePhotos: File?,
        walkPhotos: File?,
        installId: String,
        routinePhotos: File? = null,
        labCaptures: File? = null,
        working: List<WorkSegment> = emptyList(),
    ): BackupSummary {
        val reader = JsonReader(InputStreamReader(input, StandardCharsets.UTF_8))
        // Photographs are parked beside their final names while the rows are in flight, and take
        // those names as the transaction's last step: a transaction that rolls back — a tag that
        // fails on the last chunk, a malformed row — must leave no picture behind on disk that no
        // row will ever point at, and one that commits must not leave a row naming a picture still
        // parked. See [importProgressPhotos] and [restoreStagedPhotos].
        val staged = mutableListOf<StagedPhoto>()
        var committed = false
        return try {
            importStream(
                db,
                reader,
                PhotoDirs(photos, medicinePhotos, walkPhotos, routinePhotos, labCaptures),
                staged,
                installId,
                working,
            ).also { committed = true }
        } finally {
            if (!committed) staged.forEach(StagedPhoto::discard)
        }.also {
            clearLandedRoutineMarkers(staged)
            // Restored courses ring at their hours and the widgets show the restored figures now, rather
            // than after whatever the next write happens to be.
            db.refreshAfterRecalculation()
            db.bookWorkChecksAfterWrite()
        }
    }
}

/**
 * Opens the object and takes the schema, which every file this app has ever written puts first.
 *
 * First so that a file from a newer version is refused before a single row of it is applied, and so
 * that neither reader has to carry "have I seen the schema yet" through its whole loop.
 */
private fun JsonReader.readSchemaFirst(): Int {
    beginObject()
    if (!hasNext() || nextName() != "schema") throw UnsupportedBackupVersionException()
    val schema = nextInt()
    if (!isSupportedBackupSchema(schema)) throw UnsupportedBackupVersionException()
    return schema
}

/** Reading through EOF also authenticates an encrypted backup's empty final chunk. */
private fun JsonReader.finishBackup() {
    endObject()
    require(peek() == JsonToken.END_DOCUMENT) { "trailing data in backup" }
}

/**
 * Reads the backup one member at a time. Only bounded metadata tables stay in memory; track points
 * go straight to Room in [TRACK_POINT_PAGE] batches, and the dedup index holds one track at a time,
 * so nothing here scales with the file. Files written by this app always put `schema` first and
 * parents before their children.
 *
 * The caller stages the document locally first: this runs in one transaction, and reading a cloud
 * provider from inside it would hold the database open for as long as the network takes.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod")
private suspend fun importStream(
    db: StepsDb,
    reader: JsonReader,
    dirs: PhotoDirs,
    staged: MutableList<StagedPhoto>,
    localInstallId: String,
    working: List<WorkSegment>,
): BackupSummary = db.withTransaction {
    val dao = db.dao()
    var fileInstallId: String? = null
    var days = emptyList<DaySteps>()
    var encodedLegacyDays: List<String>? = null
    var journal = emptyList<JournalEntry>()
    var undated = 0
    var courses = emptyList<Medication>()
    var medicationIds = emptyMap<Long, Long>()
    var routines = emptyList<JSONObject>()
    var exercises = emptyList<RoutineExercise>()
    var trackPlan: TrackImportPlan? = null
    var chatSides = ChatSides()
    // What was deleted here before this file arrived. The file's own tombstones are saved as they are
    // read, and are for files that come after it: one in the same file as a row under that key is a
    // row deleted there and written again, live in the very file that carries both.
    val tombstoned = dao.allTombstones().mapTo(HashSet()) { it.recordKey }

    // Whether the file is this very installation's: its ids are then this database's ids. The
    // header member is read before any table, in every file this app has written.
    fun sameInstall() = fileInstallId?.let { it == localInstallId } == true

    val schema = reader.readSchemaFirst()
    reader.use {
        while (it.hasNext()) {
            when (val name = it.nextName()) {
                "exportedAt" -> it.skipValue()

                "installId" -> fileInstallId = it.nextString()

                // Read past, never applied. The profile is one snapshot with no timestamps in it,
                // so a merge cannot tell which of two values is the newer one, and a restore into a
                // populated install would silently replace settings nobody asked it to touch.
                // [LocalBackup.importProfile] is where somebody asks for exactly that.
                "profile" -> it.skipValue()

                "legacyStepDays" -> encodedLegacyDays = it.nextStrings()

                "days" -> days = it.nextObjects(JSONObject::toDay).filter { day -> plausibleSteps(day.steps) }

                "appOpenDays" -> dao.restoreAppOpenDays(it.nextObjects(JSONObject::toAppOpenDay))

                // Health Connect's own totals, as this install last read them. Kept because a
                // restore may land on a phone whose Health Connect has none of it — a new device, a
                // provider that is not installed, a source app that is gone — and without them the
                // day totals lose whatever the watch contributed.
                "externalStepDays" -> {
                    val merged = mergeExternalDays(
                        dao.allExternalDays(),
                        it.nextObjects(JSONObject::toExternalDay).filter { day -> plausibleSteps(day.steps) },
                    )
                    if (merged.isNotEmpty()) dao.putExternalDays(merged)
                }

                // Who those totals came from. Carried for the same reason and merged by the same
                // rule; a reader that has never heard of this member skips it, which is what an
                // older app does with every table added since schema 7.
                "externalStepOriginDays" -> {
                    val merged = mergeExternalOriginDays(
                        dao.allExternalOriginDays(),
                        it.nextObjects(JSONObject::toExternalOriginDay).filter { day -> plausibleSteps(day.steps) },
                    )
                    if (merged.isNotEmpty()) dao.putExternalOriginDays(merged)
                }

                "directBleStepDays" -> {
                    val merged = mergeDirectBleDays(
                        dao.allDirectBleDays(),
                        it.nextObjects(JSONObject::toDirectBleDay).filter { day -> plausibleSteps(day.steps) },
                    )
                    if (merged.isNotEmpty()) dao.putDirectBleDays(merged)
                }

                "journal" -> {
                    // A note holding a Health Connect key is the files of schema 6 and before; a later
                    // file's note is what somebody typed, whatever it starts with.
                    val rows = it.nextObjects { row -> row.toJournal().keyFromNoteUpTo(schema) }
                    journal = withReadableDays(rows)
                    undated = rows.size - journal.size
                }

                // Every route arrives closed, as the writer sends it: a file that leaves one open would
                // have the recording pick an old route back up, location and all.
                "tracks" ->
                    trackPlan =
                        prepareTrackImport(dao, it.nextObjects { row -> row.toTrack().closed() }, tombstoned)

                "trackPoints" -> importTrackPoints(
                    it,
                    dao,
                    trackPlan ?: throw IllegalArgumentException("trackPoints precede tracks"),
                )

                "trackPhotos" -> importTrackPhotos(
                    it,
                    dao,
                    trackPlan ?: throw IllegalArgumentException("trackPhotos precede tracks"),
                    dirs.walk,
                    staged,
                )

                "medications" -> {
                    val filed = importMedications(it, dao, dirs.medicines, staged, sameInstall(), tombstoned)
                    courses = filed.first
                    medicationIds = filed.second
                }

                "appointments" ->
                    importAppointments(dao, it.nextObjects(JSONObject::toAppointment), sameInstall(), tombstoned)

                "routines" -> routines = it.nextObjects { row -> row }

                "routineExercises" -> exercises = it.nextObjects(JSONObject::toRoutineExercise)

                "hourlySteps" -> {
                    val merged = mergeHourSteps(
                        dao.allHourSteps(),
                        it.nextObjects(JSONObject::toHourSteps).filter { hour ->
                            hour.hour in 0..LAST_HOUR && hour.steps in 0L..MAX_IMPORTED_HOUR_STEPS
                        },
                    )
                    if (merged.isNotEmpty()) dao.putHours(merged)
                }

                "barometerDays" -> {
                    val merged = mergeBarometerDays(
                        dao.allBarometerDays(),
                        it.nextObjects(JSONObject::toBarometerDay),
                    )
                    if (merged.isNotEmpty()) dao.saveBarometerDays(merged)
                }

                "journalTombstones" -> {
                    val tombstones = importableTombstones(
                        it.nextObjects(JSONObject::toJournalTombstone),
                        fileInstallId,
                        localInstallId,
                    )
                    if (tombstones.isNotEmpty()) dao.saveTombstones(tombstones)
                }

                "savedDishes" -> {
                    val held = dao.allSavedDishes()
                    val dishes = newerImportedRows(
                        held,
                        it.nextObjects(JSONObject::toSavedDish).namedBeside(held),
                        SavedDish::key,
                        SavedDish::createdAt,
                    )
                    if (dishes.isNotEmpty()) dao.saveSavedDishes(dishes)
                }

                "medicalHistory" -> {
                    // A line deleted here on purpose stays deleted: [deleteMedicalHistory] left its tombstone.
                    val records = withoutDeletedHistory(
                        newerImportedRows(
                            dao.allMedicalHistory(),
                            it.nextObjects(JSONObject::toMedicalHistoryRow),
                            MedicalHistoryRow::key,
                            MedicalHistoryRow::updatedAt,
                        ),
                        tombstoned,
                    )
                    if (records.isNotEmpty()) dao.saveMedicalHistoryRows(records)
                }

                "chats" -> {
                    // Links inside a chat are moments, never ids, so the renumbering below leaves
                    // every one of them pointing at the record it named.
                    // A chat deleted here on purpose stays deleted: [deleteChatRow] left its tombstone.
                    chatSides = ChatSides(dao.allChats(), it.nextObjects(JSONObject::toChatRow))
                    val chats = newerImportedRows(
                        chatSides.here,
                        chatSides.filed,
                        ChatRow::key,
                        ChatRow::updatedAt,
                    ).filterNot { chat -> chatTombstoneKey(chat.key) in tombstoned }
                    if (chats.isNotEmpty()) dao.saveChats(chats)
                }

                "favoriteFoods" -> {
                    val here = dao.allFavoriteFoods()
                    it.nextObjects(JSONObject::toFavoriteFood).forEach { row ->
                        // One food kept under its name on one phone and under its row on the other is one favourite.
                        val standing = here.favoriteOf(row)
                        if (standing == null || standing.createdAt <= row.createdAt) {
                            if (standing != null && standing.key != row.key) dao.deleteFavoriteFood(standing.key)
                            dao.saveFavoriteFood(row)
                        }
                    }
                }

                "progressPhotos" -> importProgressPhotos(it, dao, dirs.progress, staged, tombstoned)

                "labCaptures" -> importLabCaptures(it, dirs.labCaptures, staged)

                else -> it.skipValue()
            }
        }
        it.finishBackup()
    }
    // A file with no days changes none, and every hour of a long history is not read to say so.
    val localDays = if (days.isEmpty()) emptyList() else dao.allLocalDays()
    // The hours are in by now, merged hour by hour: see [withHourTotals].
    val mergedDays = if (days.isEmpty()) {
        emptyList()
    } else {
        withHourTotals(
            mergeDaySteps(localDays, days),
            dao.allHourSteps(),
        )
    }
    mergedDays.forEach { dao.put(it) }
    val legacy = legacyStepDaysForBackupImport(schema, days.map(DaySteps::day), encodedLegacyDays)
    if (legacy.isNotEmpty()) dao.putLegacyStepDays(legacy.map(::LegacyStepDay))
    // The templates first: a plan in the journal names its template by id, and the id is this
    // database's only once the template is in.
    val routineIds = importRoutines(dao, routines, exercises, dirs.routines, staged, sameInstall(), tombstoned)
    // A template deleted here took its plans with it, and the file's copies of them stay out as it does.
    val deletedRoutines = routines.mapTo(HashSet()) { row -> row.getLong("id") } - routineIds.keys
    val planned = journal.filterNot { it.kind == KIND_PLAN && it.planRoutineId() in deletedRoutines }
    rewriteChatCourses(dao, courses, medicationIds, chatSides)
    val added = importJournal(
        dao,
        planned,
        medicationIds,
        routineIds,
        sameInstall(),
        tombstoned,
        chatSides,
        working,
    )
    dao.keepPlansAsTheirTemplates(routineIds.values.toSet())
    dao.dropTombstonesOfLiveRows()
    // A lab sheet's photograph comes in only with a row that still names it: one whose panel stayed
    // out — deleted here on purpose — would be a sheet on the disk that no page reaches.
    if (staged.any { it.labCapture }) {
        val sheets = dao.namedAttachments().mapNotNullTo(HashSet(), ::labCaptureFileName)
        staged.filter { it.labCapture && it.target.name !in sheets }.forEach { orphan ->
            orphan.discard()
            staged.remove(orphan)
        }
    }
    // In the same transaction as the rows that move it: a restored weighing committed without the
    // calories it changes would leave them stale for good, a second import finding nothing new.
    dao.recalculateActivities()
    BackupSummary(
        changedDays(localDays, mergedDays),
        added.inserted,
        photosLost = restoreStagedPhotos(dao, staged),
        heldBack = added.heldBack + journal.size - planned.size,
        undated = undated,
        overlapping = added.overlapping,
        clashingPeriods = added.clashingPeriods,
    )
}

/**
 * What a backup's rows mean for a database that may already hold some of them: [inserts] is the
 * content this install does not have yet, and [matched] maps a backed-up id to the local row that
 * already carries the same content.
 */
internal data class BackupMerge<T>(val inserts: List<T>, val matched: Map<Long, Long>)

internal fun mergeDaySteps(existing: List<DaySteps>, imported: List<DaySteps>): List<DaySteps> {
    val local = existing.associateBy(DaySteps::day)
    return imported.map { row -> row.copy(steps = maxOf(row.steps, local[row.day]?.steps ?: 0)) }
}

/**
 * [merged] raised, day by day, to what its [hours] add up to once the file's hours are merged in.
 *
 * The counter credits a day's total and its hour together, so on one phone the two agree. Two
 * phones that each counted part of a day — a move to a new one at lunchtime — do not: the hours
 * merge hour by hour, each from the phone that counted it, while the total takes the larger part
 * alone, and the day would come back short of its own hours.
 */
internal fun withHourTotals(merged: List<DaySteps>, hours: List<HourSteps>): List<DaySteps> {
    val counted = hours.groupingBy(HourSteps::day).fold(0L) { total, hour -> total + hour.steps }
    // Hours each plausible can still add up to a day that is not; such a sum raises nothing.
    return merged.map { row -> row.copy(steps = maxOf(row.steps, counted[row.day]?.takeIf(::plausibleSteps) ?: 0L)) }
}

/**
 * How many of [merged], the rows [mergeDaySteps] answered, say something [existing] does not: a day
 * new to this phone, or a total the file raised. Counting every day in the file would have a second
 * import of one file report its four hundred days again, having changed none.
 */
internal fun changedDays(existing: List<DaySteps>, merged: List<DaySteps>): Int {
    val local = existing.associateBy(DaySteps::day)
    return merged.count { it.steps != local[it.day]?.steps }
}

/** Same rule as [mergeDaySteps]: one number per day, and the larger one saw more of the day. */
internal fun mergeExternalDays(
    existing: List<ExternalDaySteps>,
    imported: List<ExternalDaySteps>,
): List<ExternalDaySteps> {
    val local = existing.associateBy(ExternalDaySteps::day)
    return imported.map { row -> row.copy(steps = maxOf(row.steps, local[row.day]?.steps ?: 0)) }
}

/** The same rule again, one number per app and day: the larger figure saw more of the day. */
internal fun mergeExternalOriginDays(
    existing: List<ExternalOriginDaySteps>,
    imported: List<ExternalOriginDaySteps>,
): List<ExternalOriginDaySteps> {
    val local = existing.associateBy { it.packageName to it.day }
    return imported.map { row ->
        row.copy(steps = maxOf(row.steps, local[row.packageName to row.day]?.steps ?: 0))
    }
}

internal fun mergeHourSteps(existing: List<HourSteps>, imported: List<HourSteps>): List<HourSteps> {
    val local = existing.associateBy { it.day to it.hour }
    return imported.map { row ->
        row.copy(steps = maxOf(row.steps, local[row.day to row.hour]?.steps ?: 0))
    }
}

internal fun mergeDirectBleDays(
    existing: List<DirectBleDaySteps>,
    imported: List<DirectBleDaySteps>,
): List<DirectBleDaySteps> {
    val local = existing.associateBy { it.sourceId to it.day }
    // A device's day only grows, and a file's is a part as often as a whole: the larger count is the
    // day, whichever installation saw it later ([noLowerThan]).
    return imported.map { row ->
        val held = local[row.sourceId to row.day] ?: return@map row
        when {
            held.steps > row.steps -> held
            held.steps < row.steps -> row
            held.updatedAt >= row.updatedAt -> held
            else -> row
        }
    }
}

internal fun mergeBarometerDays(
    existing: List<BarometerDay>,
    imported: List<BarometerDay>,
): List<BarometerDay> {
    val local = existing.associateBy(BarometerDay::day)
    return imported.map { row ->
        val held = local[row.day] ?: return@map row
        val pressure = if (held.pressureSamples >= row.pressureSamples) held else row
        pressure.copy(ascentM = maxOf(held.ascentM, row.ascentM))
    }
}

/**
 * The favourites or dishes in the file, less the ones a newer row already stands for here.
 *
 * Both tables are keyed by content — the catalogue id, the folded name — and stamped when saved,
 * and saving under a key that exists replaces the row, so of two rows under one key the later stamp
 * is the correction. The upsert alone would let the file's copy win regardless, and importing an old
 * backup would quietly put back the figures somebody had since fixed. A tie goes to the file.
 */
internal fun <T> newerImportedRows(
    existing: List<T>,
    imported: List<T>,
    key: (T) -> String,
    createdAt: (T) -> Long,
): List<T> {
    val local = existing.associateBy(key)
    return imported.filter { row -> (local[key(row)]?.let(createdAt) ?: Long.MIN_VALUE) <= createdAt(row) }
}

/**
 * The tombstones in a file this database may believe.
 *
 * A key of the `journal:<id>` kind names a row by the id this database gave it, and ids restart at 1
 * on every install. Read out of another phone's file, `journal:15` describes whichever row is the
 * fifteenth here — and the sync trusts that key to mean "deleted on purpose": it would refuse to
 * adopt that row's own Health Connect record, then sweep the record as stale, and the reading would
 * be gone from both stores. So a key naming a row is applied only when the file was written by this
 * very installation, which is what [fileInstallId] says; a file from before the id existed says
 * nothing, and is trusted with none of them. A marker key names a record by the id Health Connect
 * gave it, which is the same on every phone, so those always travel. So does a deleted route's
 * ([routeTombstoneKey]): the moment a recording started is what every phone's merge knows the route
 * by, and without its tombstone the route would come back on the next phone from any older file.
 * And so does the key of a row read out of an export file ([importMarker]), which names the service,
 * the fact and its wall clock and nothing of the phone that read it: left behind, the row deleted on
 * one phone would come back on the next from the same export. A deleted line of the medical history
 * travels too ([medicalHistoryTombstoneKey]): its key was made at random where the line was written,
 * so it names that line on every phone, and without it the line would come back from any older file.
 */
internal fun importableTombstones(
    imported: List<JournalTombstone>,
    fileInstallId: String?,
    localInstallId: String,
): List<JournalTombstone> {
    if (fileInstallId != null && fileInstallId == localInstallId) return imported
    return imported.filter { tombstone -> PORTABLE_TOMBSTONE_PREFIXES.any { tombstone.recordKey.startsWith(it) } }
}

/**
 * What the keys that name the same thing on every installation begin with. A deleted period is named
 * by its day ([periodTombstoneKey]), which every phone shares: left behind, the next phone's Health
 * Connect sync, or an older file, would bring it back.
 */
private val PORTABLE_TOMBSTONE_PREFIXES = listOf(
    HEALTH_IMPORT_MARKER_PREFIX,
    // A device reading is named by what the device sent, which is the same on the next phone.
    DEVICE_READING_TOMBSTONE_PREFIX,
    FILE_IMPORT_MARKER_PREFIX,
    ROUTE_TOMBSTONE_PREFIX,
    PERIOD_TOMBSTONE_PREFIX,
    PERIOD_END_TOMBSTONE_PREFIX,
    MEDICAL_HISTORY_TOMBSTONE_PREFIX,
    COURSE_TOMBSTONE_PREFIX,
    ROUTINE_TOMBSTONE_PREFIX,
    CHAT_TOMBSTONE_PREFIX,
    PHOTO_TOMBSTONE_PREFIX,
    VISIT_TOMBSTONE_PREFIX,
)

/**
 * The name this installation signs its backups with, so a file of its own can be told from a
 * neighbour's: a random id made once. A fresh install gets a fresh one, since its rows are numbered
 * from 1 again.
 *
 * So does a phone set up from another by a device-to-device transfer, which is why the id is kept
 * in the one folder no transfer reaches rather than in the preferences, which move with the
 * database. An id that moved would be right for the phone that took over and wrong once both went
 * on being used: each would give the same new ids to rows of its own under the one name, and a file
 * from either would be matched by id against the other's unrelated rows — an entry dropped as
 * already here, a dose moved to another course, a tombstone believed against a row it never
 * described, an insert under an id already taken that fails the whole import. Under two names the
 * old phone's files merge into the new one by content, as any other phone's do.
 */
@Synchronized
internal fun installId(context: Context): String = installIdIn(File(context.noBackupFilesDir, INSTALL_ID_FILE))

/**
 * The id [file] holds, or a new one written there. A disk that will not take it is no reason to
 * fail an export: the id is answered all the same, the next call makes another, and a file signed
 * with a name nothing recognises is merged by content, which is the careful way.
 */
internal fun installIdIn(file: File): String =
    runCatching { file.readText().trim() }.getOrNull()?.takeIf(::isWholeUuid)
        ?: UUID.randomUUID().toString().also { id ->
            // Written beside and renamed over, so a write cut off leaves the old name or none — never
            // half of one, which the daily copies' names would carry and their rotation not recognise.
            val _ = runCatching { File(file.path + ".new").apply { writeText(id) }.renameTo(file) }
        }

private fun isWholeUuid(text: String): Boolean = runCatching {
    UUID.fromString(text).toString() == text
}.getOrDefault(false)

/**
 * Forgets the name, for a database that is starting over: one set aside because no key here opens
 * it, or one quarantined as corrupt. The fresh database hands out ids from 1 again, and a file
 * signed with the old name would have its `journal:<id>` tombstones believed against rows they
 * never described — the very collision [importableTombstones] exists to refuse.
 *
 * What the Health Connect exchange remembers goes with it ([forgetHealthSyncState]). It describes
 * the same journal, and every place that starts a database over comes through here, so the two
 * cannot be forgotten apart. For the same reason the daily copy is told here: the copies made up to
 * today are the last of the record that was lost ([AutoBackup.markStartedOver]).
 */
internal fun forgetInstallId(context: Context) {
    File(context.noBackupFilesDir, INSTALL_ID_FILE).delete()
    forgetHealthSyncState(context)
    AutoBackup.markStartedOver(context)
}

/**
 * [move]s a database out from under the live name to [aside] and forgets its identity
 * ([forgetInstallId]) as one step: a marker naming [aside] goes down before the move and comes up
 * after the forgetting, and a start that finds it does the forgetting if the database got there
 * ([finishStartingOver]). A process that died between the two would otherwise open the fresh
 * database under the old name. Answers whether the database moved; one that did not keeps its
 * identity.
 */
internal fun startOver(context: Context, aside: String, move: () -> Boolean): Boolean {
    val marker = File(context.noBackupFilesDir, STARTING_OVER_FILE)
    val _ = runCatching { marker.writeText(aside) }
    val moved = move()
    if (moved) forgetInstallId(context)
    marker.delete()
    return moved
}

/**
 * The forgetting of a [startOver] the process died in the middle of, before the database opens:
 * only where the database reached the name the marker gives. One that never moved is the record it
 * was, under the name the backups know it by.
 */
internal fun finishStartingOver(context: Context) {
    val marker = File(context.noBackupFilesDir, STARTING_OVER_FILE)
    if (!marker.exists()) return
    val aside = runCatching { marker.readText() }.getOrDefault("")
    if (aside.isNotEmpty() && File(aside).exists()) forgetInstallId(context)
    marker.delete()
}

private const val STARTING_OVER_FILE = "starting-over"

/** The one preferences file [AutoBackup]'s keys live in. The install id is not among them: see [installId]. */
internal fun backupPrefs(context: Context): SharedPreferences =
    context.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE)

private const val BACKUP_PREFS = "backup"
private const val INSTALL_ID_FILE = "install-id"

/**
 * The backup written into the cache first and copied to the document only afterwards.
 *
 * [LocalBackup.export] renders its rows inside one Room transaction, and that transaction lasts as
 * long as its stream takes to accept them. Handed the document's own stream, it would last as long as
 * the upload when the document lives on a cloud provider, and every write in the app — the pedometer's
 * inserts, a route's start — would wait on the network behind the write lock. The cache is local, so the
 * lock is held for the rendering alone; the copy that follows holds nothing. A failure removes the
 * spool, and the document only where this call is what spoiled it: the empty one the picker just
 * made, or the half that got across once the document was opened for writing. A document that
 * still holds yesterday's copy, because the failure came before it was touched, keeps it.
 *
 * The spool is opened for reading before a byte of it is rendered, held open until the copy is done,
 * and its name removed the moment both ends are open. A file removed while it is held open is still
 * whole for whoever holds it, and gone with the last of them, so the record never lies in the cache
 * under a name: a plain export is the whole of it in plain text, and the database-encryption switch
 * promises that what can be read off the storage is noise. Named, it would stay there whenever the
 * process died mid-export — the nightly worker stopped, the app swiped away — until a fresh start
 * swept it an hour later at the soonest ([sweepExportLeftovers]).
 *
 * Every door out of the app comes through here — the plain export, the sealed one, the automatic
 * copy — so this is where a copy that made it across is put on record, and the "last backup" line
 * cannot disagree with what the pickers wrote.
 */
internal suspend fun exportSpooled(
    context: Context,
    db: StepsDb,
    uri: Uri,
    password: CharArray?,
    generation: String? = null,
    // The nightly copy says it was made once it is published under its name, not when its
    // unfinished document is written ([rotateAutomaticCopy]).
    stampExported: Boolean = true,
): BackupSummary = withContext(Dispatchers.IO) {
    spooledExport(
        context.cacheDir,
        render = { raw ->
            val sink = if (password == null) raw else BackupCrypto.encrypting(password, raw)
            // A session stopped a moment ago may still be waiting for its row, and the file reads rows alone.
            WorkClock.writeWaiting(context, db)
            sink.use {
                LocalBackup.export(
                    db,
                    it,
                    progressPhotoDir(context),
                    medicinePhotoDir(context),
                    walkPhotoDir(context),
                    generation ?: installId(context),
                    routinePhotoDir(context),
                    labCaptureDir(context),
                )
            }
        },
        // Said in words: the document's address means nothing to the person reading the failure.
        open = {
            context.contentResolver.openOutputStream(uri, "wt")
                ?: throw FileNotFoundException(context.getString(R.string.file_import_unopenable))
        },
        documentIsEmpty = { documentIsEmpty(context, uri) },
        discard = { DocumentsContract.deleteDocument(context.contentResolver, uri) },
    ).also { if (stampExported) AutoBackup.markExported(context) }
}

/**
 * [exportSpooled]'s steps in their order, apart from the provider they act on: [render] into a spool
 * in [spoolDir] that has no name by the time a byte reaches it, then [open] the document and copy
 * the spool across. A failure removes the document ([discard]) once it was opened, or when it is
 * still empty ([documentIsEmpty]); a discard the provider refuses does not hide that failure.
 */
internal suspend fun <T> spooledExport(
    spoolDir: File,
    render: suspend (OutputStream) -> T,
    open: () -> OutputStream,
    documentIsEmpty: () -> Boolean,
    discard: () -> Unit,
): T {
    var spool: File? = null
    var opened = false
    return runCatching {
        val cached = File.createTempFile("backup", ".out", spoolDir).also { spool = it }
        // The writer first, then the reader: both then hold the one file, whatever becomes of its name.
        cached.outputStream().use { raw ->
            cached.inputStream().use { rendered ->
                cached.delete()
                val summary = render(raw)
                open().use { document ->
                    // Only now is the document no longer what it was: a provider that refuses to
                    // open it has left yesterday's copy in it, and that copy is not to be deleted.
                    opened = true
                    rendered.copyTo(document)
                }
                summary
            }
        }
    }.onFailure {
        if (opened || documentIsEmpty()) {
            val _ = runCatching { discard() }
        }
    }.also { spool?.delete() }.getOrThrow()
}

/** Whether the document holds nothing yet; one that cannot be read is left as it is. */
private fun documentIsEmpty(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.openInputStream(uri)?.use { it.read() == -1 } ?: false
}.getOrDefault(false)

/**
 * Splits [imported] against [existing] by content rather than by primary key.
 *
 * Autoincrement ids restart at 1 on every install, so merging by id overwrites unrelated local
 * rows; merging by content leaves them alone and still makes a second import of the same file a
 * no-op, which is all that carrying the ids would buy.
 *
 * A file this installation signed is the exception, [byId]: its ids are the ids this database
 * gave, and they are never reused, so the row here under the file's id is the same row — corrected
 * since, perhaps, which is exactly when its content no longer matches and a second copy of the
 * old version would otherwise be put back beside the correction. [sameRow] is one more thing the
 * two must agree on before the id is believed; a database started over under an old signature
 * hands the same numbers to unrelated rows, and a kind that differs gives that away.
 */
internal fun <T> backupMerge(
    existing: List<T>,
    imported: List<T>,
    id: (T) -> Long,
    byId: Boolean = false,
    sameRow: (here: T, filed: T) -> Boolean = { _, _ -> true },
    exact: ((T) -> Any)? = null,
    key: (T) -> Any,
): BackupMerge<T> {
    // Each row here answers for one row of the file, not for every row that reads the same: two
    // glasses of water back-dated to one day are two rows, and a phone holding one of them must take
    // the second from the file.
    val local = HashMap<Any, ArrayDeque<T>>()
    existing.forEach { local.getOrPut(key(it)) { ArrayDeque() }.addLast(it) }
    val ownIds = if (byId) existing.associateBy(id) else emptyMap()
    // The rows the file names by their own ids are taken first, all of them, and only what is left
    // is matched by content: a row of the file taken by content first could take the very row a
    // later one names by its id, the two answered by one row here and one of them lost.
    val owned = HashMap<Long, T>()
    imported.forEach { row ->
        ownIds[id(row)]?.takeIf { sameRow(it, row) }?.let { mine ->
            local[key(mine)]?.removeIf { it === mine }
            owned[id(row)] = mine
        }
    }
    // Then the rows that read exactly as one here, before any is matched by the coarser key: a glass
    // of 200 ml and one of 250 ml at one moment share a key, and the 200 taken first by the 250 here
    // would put a second 250 in beside it.
    exact?.let { fine ->
        imported.filter { id(it) !in owned }.forEach { row ->
            local[key(row)]?.firstOrNull { fine(it) == fine(row) }?.let { mine ->
                local[key(row)]?.removeIf { it === mine }
                owned[id(row)] = mine
            }
        }
    }
    val inserts = mutableListOf<T>()
    val matched = mutableMapOf<Long, Long>()
    imported.forEach { row ->
        val match = owned[id(row)] ?: local[key(row)]?.removeFirstOrNull()
        if (match == null) inserts += row else matched[id(row)] = id(match)
    }
    return BackupMerge(inserts, matched)
}

// A row's identity across installs: the record it was imported from, or the moment it describes and
// what it says about it. Two foreign records of one instant reach the journal as two rows the
// content key cannot tell apart — the import keys them by their marker alone — and a marker is the
// same on every phone, so a marked row is named by it here too. A String never equals a List, so
// the two families cannot collide. A plan is its template on a day: its title and minutes follow the
// template's ([plansFollowing]), and a template renamed since the file was made would otherwise be
// planned twice on the date. A symptom told in a chat is that chat's row of its moment: the chat goes on
// and rewrites it, and the row of an older file would stand beside the newer one.
internal fun journalKey(entry: JournalEntry): Any =
    entry.healthConnectRecordKey
        ?: entry.takeIf { it.kind == KIND_PLAN }?.planRoutineId()?.let { listOf(KIND_PLAN, entry.day, it) }
        ?: chatKeyOf(entry)?.let { listOf(KIND_SYMPTOM, it, entry.occurredAt) }
        ?: listOf(entry.occurredAt, entry.kind, entry.title, entry.measurementPayloadJson)

// A course's moment survives every edit of it — its name, its first day — and no two courses share
// one; a course out of a file too old to carry it is told by its name and first day.
private fun medicationKey(row: Medication): Any =
    if (row.createdAt > 0L) listOf("created", row.createdAt) else listOf(row.name, row.startDay, 0L)

private fun appointmentKey(row: Appointment): Any = listOf(row.specialty, row.atMs, row.doctor)

// As a course's: the moment survives a rename, and a template renamed here is the file's template.
private fun routineKey(row: Routine): Any =
    if (row.createdAt > 0L) listOf("created", row.createdAt) else listOf(row.name, 0L)

/**
 * Returns the file's courses, and the one each of them ended up under, whether restored or already here.
 *
 * Streamed as the progress photographs are: a row may carry its picture, and every course ever
 * kept, the ended ones too, is in the file. Each picture's bytes go to a `.part` beside where it
 * will live the moment its row is read, so the heap holds one at a time; only the rows themselves
 * are kept for the merge.
 *
 * A picture is parked in [staged] under a name no picture here holds yet, and the course is given
 * that name only once the file has it (see [restoredMedicinePhotoName] for which courses get one).
 * A course whose picture cannot come with it — no bytes in the file, or nowhere to put them —
 * comes back without one rather than naming a file that is not there. A part that is not wanted,
 * or that a failure leaves unstaged, is deleted here; parts left by a process that died
 * mid-import are swept before the next one begins.
 */
private suspend fun importMedications(
    reader: JsonReader,
    dao: StepsDao,
    dir: File?,
    staged: MutableList<StagedPhoto>,
    sameInstall: Boolean,
    tombstoned: Set<String>,
): Pair<List<Medication>, Map<Long, Long>> {
    dir?.listFiles { file -> file.name.endsWith(PART_SUFFIX) }?.forEach(File::delete)
    val imported = mutableListOf<Medication>()
    // The backed-up course's id → its picture, already out of the heap and on disk.
    val parts = mutableMapOf<Long, File>()
    try {
        reader.beginArray()
        while (reader.hasNext()) {
            val json = reader.nextObject()
            val row = json.toMedication()
            imported += row
            val jpeg = json.optString("jpeg").takeIf(String::isNotEmpty)
            if (dir == null || jpeg == null || row.photo.isEmpty()) continue
            dir.mkdirs()
            val part = File(dir, "course-${imported.size}$PART_SUFFIX")
            part.writeBytes(Base64.getDecoder().decode(jpeg))
            parts.put(row.id, part)?.delete()
        }
        reader.endArray()
        val existing = dao.allMedications()
        // The moment a course was written down survives every edit of it, so a course here under the
        // file's id but of another moment is an unrelated one, and the file's goes in beside it.
        val merge = backupMerge(
            existing,
            imported,
            Medication::id,
            byId = sameInstall,
            sameRow = { here, filed -> here.createdAt == filed.createdAt },
            key = ::medicationKey,
        )
        val ids = merge.matched.toMutableMap()
        val legacy = legacyCoursesHere(merge.inserts, existing, ids)
        val taken = existing.mapTo(HashSet(), Medication::id)
        // A row of this install's own comes back under its own id: the doses that point at it, and
        // the Health Connect record published under it, then find it where they left it.
        // A course deleted here on purpose stays deleted, under whichever name it went by: [deleteCourse]
        // left its tombstones. Only what would go in is held back; a file's copy of a course still here
        // is matched to it as before, and its doses follow.
        val inserts = merge.inserts.filterNot { row ->
            row in legacy || courseHeldBackBy(row).any(tombstoned::contains)
        }
        insertIds(inserts, Medication::id, taken, sameInstall).forEach { (row, id) ->
            ids[row.id] = dao.insertMedication(row.copy(id = id, photo = ""))
        }
        if (dir != null) stageCoursePhotos(imported, parts, ids, existing, dir, staged)
        return imported to ids
    } finally {
        val kept = staged.mapTo(mutableSetOf(), StagedPhoto::part)
        parts.values.filterNot(kept::contains).forEach(File::delete)
    }
}

/** The courses' pictures parked for their landing, each under a name no picture here holds yet. */
private fun stageCoursePhotos(
    imported: List<Medication>,
    parts: Map<Long, File>,
    ids: Map<Long, Long>,
    existing: List<Medication>,
    dir: File,
    staged: MutableList<StagedPhoto>,
) {
    val here = existing.associateBy(Medication::id)
    val held = existing.map(Medication::photo).toMutableSet()
    val pictured = mutableSetOf<Long>()
    imported.forEach { row ->
        val part = parts[row.id] ?: return@forEach
        // A course held back by its tombstone has no id here, and its picture stays out with it.
        val courseId = ids[row.id] ?: return@forEach
        if (courseId in pictured) return@forEach
        val name = restoredMedicinePhotoName(
            backup = row.photo,
            here = here[courseId]?.photo,
            lands = { File(dir, it).isFile },
            taken = { it in held || File(dir, it).exists() },
        ) ?: return@forEach
        held += name
        pictured += courseId
        staged += StagedPhoto(row = null, part = part, target = File(dir, name), courseId = courseId)
    }
}

/**
 * The file's courses without a moment that are a course here given one when it was edited since:
 * matched, one for one, by the name and first day the file knows them by, among the courses the
 * merge left unanswered. Their ids go into [ids]; answers the file's rows so matched.
 */
private fun legacyCoursesHere(
    inserts: List<Medication>,
    existing: List<Medication>,
    ids: MutableMap<Long, Long>,
): Set<Medication> {
    val answered = ids.values.toMutableSet()
    return inserts.filter { it.createdAt == 0L }.mapNotNull { row ->
        existing.firstOrNull { it.id !in answered && it.name == row.name && it.startDay == row.startDay }
            ?.let { mine ->
                answered += mine.id
                ids[row.id] = mine.id
                row
            }
    }.toSet()
}

/**
 * How many rows the file added to the journal, and how many more it held that stayed out: deleted
 * here ([withoutTombstoned]) or taken back by their chat ([ChatSides.withoutTakenBack]), work overlapping
 * a session here ([withoutOverlappingWork]), or a period clashing with one here ([withBackupPeriodsThatFit]).
 */
private class JournalAdded(val inserted: Int, val heldBack: Int, val overlapping: Int, val clashingPeriods: Int)

/** The chats that stood here before a file's came, and the file's. */
private class ChatSides(val here: List<ChatRow> = emptyList(), val filed: List<ChatRow> = emptyList()) {
    private val both = here.mapTo(HashSet()) { it.key }.apply { retainAll(filed.mapTo(HashSet()) { it.key }) }
    private val ours by lazy { linksOf(here) }
    private val theirs by lazy { linksOf(filed) }

    /**
     * What names a chat's row while the chat goes on and rewrites it: a mood told by its dial and then by what
     * it was about is one row, though its payload — a part of [journalKey] — is another. Only for a row that
     * stands as its chat filed it, on both sides: one edited on its page is told by what it says. A symptom
     * names its chat itself ([chatKeyOf]).
     */
    fun rowKeys(mine: List<JournalEntry>, file: List<JournalEntry>): Map<JournalEntry, ChatRowKey> {
        val own = keysOf(mine.filter { it.kind != KIND_SYMPTOM }, ours)
        val others = keysOf(file.filter { it.kind != KIND_SYMPTOM }, theirs)
        val shared = own.values.toSet().intersect(others.values.toSet())
        return (own + others).filterValues { it in shared }
    }

    /**
     * The file's [rows] less those their chat no longer has as they are: it went on here since the file was made,
     * and the record was undone on its card, or an answer changed took it back or rewrote it.
     */
    suspend fun withoutTakenBack(dao: StepsDao, rows: List<JournalEntry>): List<JournalEntry> {
        val keys = keysOf(rows, theirs)
        return rows.filter { row -> chatFiled(dao, keys[row]?.chat, row.kind, row.occurredAt, rowSig(row)) != false }
    }

    /** The chat here that made [course], where the course stands as that chat wrote it. */
    fun makerOf(course: Medication): String? = ours[LINK_COURSE to course.createdAt]
        ?.firstOrNull { (_, link) -> link.wsig == courseSig(course) }?.first?.chat

    /** The records the chats both sides hold name as filed, by kind and moment. */
    private fun linksOf(chats: List<ChatRow>): Map<Pair<String, Long>, List<Pair<ChatRowKey, FiledLink>>> =
        chats.filter { it.key in both }.flatMap { chat ->
            decodeChatLog(chat.payload)?.threads.orEmpty().flatMap { thread ->
                thread.filed.filter { it.state == LinkState.FILED }.map { keyOf(chat.key, thread.id, it) to it }
            }
        }.groupBy { (_, link) -> link.kind to link.at }

    /** A record keeps its moment through every rewrite but a dose's, whose time is an answer: it goes by its link. */
    private fun keyOf(chat: String, thread: Int, link: FiledLink): ChatRowKey {
        val record = if (link.kind == KIND_MED) listOf(thread, link.role, link.slot, link.course) else link.at
        return ChatRowKey(chat, link.kind, record)
    }

    private fun keysOf(
        rows: List<JournalEntry>,
        links: Map<Pair<String, Long>, List<Pair<ChatRowKey, FiledLink>>>,
    ): Map<JournalEntry, ChatRowKey> = rows.mapNotNull { row ->
        links[row.kind to row.occurredAt]?.firstOrNull { it.second.wsig == rowSig(row) }?.let { row to it.first }
    }.toMap()
}

private data class ChatRowKey(val chat: String, val kind: String, val record: Any)

/**
 * The file's [courses] that are a later version of the one here ([ids]) written over it: a course a chat made, and
 * made again of answers changed since. One edited on its page, on either side, stays as it is here.
 */
private suspend fun rewriteChatCourses(
    dao: StepsDao,
    courses: List<Medication>,
    ids: Map<Long, Long>,
    chatSides: ChatSides,
) {
    val here = dao.allMedications().associateBy(Medication::id)
    courses.forEach { course ->
        val sig = courseSig(course)
        val mine = ids[course.id]?.let(here::get)?.takeIf { courseSig(it) != sig } ?: return@forEach
        val rewritten = chatFiled(dao, chatSides.makerOf(mine), LINK_COURSE, course.createdAt, sig) == true
        if (rewritten) dao.saveMedication(course.copy(id = mine.id))
    }
}

/**
 * This row of a file, pointing at the course or the template here. Only a marked dose points at a course: a glucose
 * reading carries a medicationId of its own — the GATT field — and rewriting that would change what the meter
 * measured. A plan points at its template the same way.
 */
private fun JournalEntry.pointedAt(medicationIds: Map<Long, Long>, routineIds: Map<Long, Long>): JournalEntry =
    when (kind) {
        KIND_MED -> copy(measurementPayloadJson = remappedDosePayload(measurementPayloadJson, medicationIds))
        KIND_PLAN -> copy(measurementPayloadJson = remappedPlanPayload(measurementPayloadJson, routineIds))
        else -> this
    }

private suspend fun importJournal(
    dao: StepsDao,
    imported: List<JournalEntry>,
    medicationIds: Map<Long, Long>,
    routineIds: Map<Long, Long>,
    sameInstall: Boolean,
    tombstoned: Set<String>,
    chatSides: ChatSides,
    working: List<WorkSegment>,
): JournalAdded {
    val pointed = imported.map { it.pointedAt(medicationIds, routineIds) }
    val here = dao.allJournal()
    val chatRows = chatSides.rowKeys(here, pointed)
    val merge = backupMerge(
        here,
        pointed,
        JournalEntry::id,
        byId = sameInstall,
        sameRow = { held, filed -> held.kind == filed.kind },
        exact = { entry ->
            val told = entry.measurementPayloadJson.takeIf { entry.kind == KIND_SYMPTOM }
            listOf(journalKey(entry), entry.servingG, entry.calories, entry.measurementWeightKg, told)
        },
        key = { chatRows[it] ?: journalKey(it) },
    )
    // A record's marker as any of its spellings ([markerAliases]): a row here filed under the old one,
    // or a tombstone left under it, still answers for the file's row under the new one, and back.
    val zone = ZoneId.systemDefault()
    val buried = tombstoned.flatMapTo(HashSet()) { markerAliases(it, zone) }
    val answered = here.mapNotNull { it.healthConnectRecordKey }.flatMapTo(HashSet(buried)) { markerAliases(it, zone) }
    // Deletions first: a row deleted here is no row to complete another one with either.
    // A period's start goes with an end deleted here, or it would stand open to today — paired over
    // the whole file, as a start already here still closes on its own end and no other.
    val periodsLeft = pointed.withoutDeletedPeriodDays(buried, perSource = false)
        .toCollection(java.util.Collections.newSetFromMap(java.util.IdentityHashMap()))
    val undeleted = withoutTombstoned(merge.inserts.filter { it in periodsLeft }, buried, sameInstall)
    val alive = chatSides.withoutTakenBack(dao, undeleted)
    val unanswered = alive.filterNot { it.answeredUnderAnotherSpelling(zone, answered) }
        .withoutRecordsHereUnderNewIds(here, pointed, zone)
    // Rows here that are the file's own events cut down to what Health Connect carries — adopted back
    // after a reinstall, before this file was restored — are completed from it instead of standing
    // beside a fuller twin, or keeping a meal without its portion and a workout without its sets.
    val byId = here.associateBy(JournalEntry::id)
    val exact = pointed.filterNot { it.buriedIn(buried, sameInstall) }
        .mapNotNull { filed -> merge.matched[filed.id]?.let(byId::get)?.let { filed to it } }
    val loose = sameEventsCutDown(unanswered, here, merge.matched.values.toHashSet(), Instant.now())
    // Two versions of a chat's row are the newer one whole: a note the chat took away is no blank to fill.
    val (versions, same) = exact.partition { (filed, mine) ->
        val key = chatRows[filed]
        val moved = filed.occurredAt != mine.occurredAt
        key != null && key == chatRows[mine] && (moved || rowSig(filed) != rowSig(mine))
    }
    val completed = same.mapNotNull { (filed, mine) -> mine.completedFrom(filed).takeIf { it != mine } } +
        // The file's row in the place of the cut-down one, with whatever that one held and the file's
        // did not — a body-fat figure Health Connect brought back beside the weight — kept.
        loose.map { (filed, mine) -> filed.copy(id = mine.id, editedAt = null).withFoodOf(mine).withRestOf(mine) }
    val written = completed + rewrittenByChats(dao, versions, same, chatRows)
    if (written.isNotEmpty()) dao.saveJournalEntries(written)
    val looseFiled = loose.mapTo(java.util.Collections.newSetFromMap(java.util.IdentityHashMap())) { it.first }
    val kept = unanswered.filterNot { it in looseFiled }
    // A second mark of a dose marked here is not a row held back: the dose is here, marked.
    val doses = withoutMarkedDoses(kept, here)
    // Nor is a watch's or a training log's account of a workout logged by this app, whichever is the file's.
    val own = (here + doses).filter { it.healthConnectRecordKey == null }
    val told = doses.copiesOf(own).toHashSet()
    val (fitting, clashing) = doses.filterNot { it in told }
        .withBackupPeriodsThatFit(pointed, here, LocalDate.now(zone))
    val known = pointed.filter { it.id in merge.matched } + looseFiled
    val inserts = withoutOverlappingWork(fitting, here, working).withSessionsOfTheirOwn(here, known)
    if (inserts.isNotEmpty()) dao.insertJournalEntries(journalInserts(inserts, here, sameInstall))
    val restoredAt = System.currentTimeMillis()
    here.copiesOf(doses.filter { it.healthConnectRecordKey == null }).forEach { session ->
        dao.deleteJournalEntry(session.id)
        session.sessionTombstoneKeys().forEach { dao.saveTombstone(JournalTombstone(it, restoredAt)) }
    }
    // Held back is what a tombstone refused; what was completed or already here is neither.
    return JournalAdded(inserts.size, merge.inserts.size - alive.size, fitting.size - inserts.size, clashing)
}

/**
 * These rows of a file, each session of them that has the name of another one [here] on its day given the next free
 * number: under one name the two would be one workout on the calendar, and go with one Delete. Not a session some of
 * which is here, [known] by its rows.
 */
internal fun List<JournalEntry>.withSessionsOfTheirOwn(
    here: List<JournalEntry>,
    known: List<JournalEntry>,
): List<JournalEntry> {
    fun JournalEntry.named() = session?.let { day to it }
    val taken = here.mapNotNullTo(HashSet()) { it.named() } - known.mapNotNullTo(HashSet()) { it.named() }
    val titles = (here + this).mapNotNullTo(ArrayList()) { it.session }
    val given = HashMap<Pair<String, String>, String>()
    return map { row ->
        val named = row.named()?.takeIf { it in taken } ?: return@map row
        row.copy(
            subtitle = given.getOrPut(named) {
                val name = named.second.substringBeforeLast(" #")
                sessionTitle(name, nextSessionNumber(titles, name)).also { titles += it }
            },
        )
    }
}

/**
 * The file's rows that go over the ones here: of the [versions] of a chat's row, and of a symptom in the [same]
 * place, those the newer chat has as the file does.
 */
private suspend fun rewrittenByChats(
    dao: StepsDao,
    versions: List<Pair<JournalEntry, JournalEntry>>,
    same: List<Pair<JournalEntry, JournalEntry>>,
    chatRows: Map<JournalEntry, ChatRowKey>,
): List<JournalEntry> {
    val symptoms = same.filter { (filed, mine) ->
        val chat = chatKeyOf(filed)
        chat != null && chat == chatKeyOf(mine) && rowSig(filed) != rowSig(mine)
    }
    return (versions + symptoms).filter { (filed, _) ->
        val chat = chatRows[filed]?.chat ?: chatKeyOf(filed)
        chatFiled(dao, chat, filed.kind, filed.occurredAt, rowSig(filed)) == true
    }.map { (filed, mine) -> filed.copy(id = mine.id) }
}

/**
 * Whether the chat under [key] has its record of [kind] at [at] as [sig] fingerprints it, not undone, nor changed by
 * a later thread: the chats are merged first, so the one here now is the newer of the two. Null where none can be read.
 */
private suspend fun chatFiled(dao: StepsDao, key: String?, kind: String, at: Long, sig: Int): Boolean? {
    val chat = key?.let { dao.chat(it) }?.let { decodeChatLog(it.payload) } ?: return null
    return chat.threads.flatMap { it.filed }
        .filter { it.state != LinkState.UNDONE && it.state != LinkState.SUPERSEDED }
        .any { it.kind == kind && it.at == at && it.wsig == sig }
}

/**
 * [rows] as they are inserted: under their own ids where the file is this install's ([sameInstall])
 * — the record each was published to Health Connect as is named by that id, and comes back as the
 * same record rather than a new one — and numbered afresh otherwise.
 *
 * Afresh as well where a row [here] already holds the id. [backupMerge] believes an id only for a row
 * of the same kind, so a row of another kind under it is an unrelated one — a database started over
 * under an old signature, a file that claims this install's name, which is no secret — and the insert
 * under a taken id would fail the whole import on the table's key.
 */
internal fun journalInserts(
    rows: List<JournalEntry>,
    here: List<JournalEntry>,
    sameInstall: Boolean,
): List<JournalEntry> = insertIds(rows, JournalEntry::id, here.mapTo(HashSet(), JournalEntry::id), sameInstall)
    .map { (row, id) -> row.copy(id = id) }

/**
 * Each of [rows] with the id it is inserted under, in the order to insert them: its own where the file
 * is this install's ([sameInstall]) and nothing [taken] here holds it, 0 to be numbered afresh
 * otherwise. The rows keeping their own go in first: a fresh number is the one after the highest in
 * use, and handed out before a later row's own id went in, it could be that id, and the import would
 * fail on the table's key.
 */
private fun <T> insertIds(rows: List<T>, id: (T) -> Long, taken: Set<Long>, sameInstall: Boolean): List<Pair<T, Long>> =
    rows.map { it to if (sameInstall && id(it) in 1..MAX_KEPT_ID && id(it) !in taken) id(it) else 0L }
        .sortedBy { it.second == 0L }

/**
 * The highest id of a file's own row that goes back in under it. A table numbers on from its highest
 * id, and one at the top of the range out of a hand-edited file would leave it no number for any
 * row written after; far past anything a phone numbers, it is given a fresh one instead.
 */
private const val MAX_KEPT_ID = 1L shl 40

/**
 * The file's new rows less the marks of doses already marked: a scheduled dose is one course, one day
 * and one slot, whenever it was marked. Two phones marked the same dose a few minutes apart, or this
 * one marked it again after an Undo; matched by the moment, both marks would stand, and an Undo would
 * then leave the dose taken. A dose taken outside its course, and a mark pointed at no course here,
 * are left to the rules they had.
 */
internal fun withoutMarkedDoses(rows: List<JournalEntry>, here: List<JournalEntry>): List<JournalEntry> {
    val marked = here.mapNotNullTo(HashSet(), ::scheduledDoseOf)
    return rows.filter { row -> scheduledDoseOf(row)?.let(marked::add) ?: true }
}

/** The course, day and slot a mark settles, or null for one that settles no scheduled dose here. */
private fun scheduledDoseOf(entry: JournalEntry): Triple<Long, String, String>? =
    medSlotOf(entry)
        ?.takeIf { (course, slot) -> course > 0L && !slot.startsWith(MED_ONE_OFF_PREFIX) }
        ?.let { (course, slot) -> Triple(course, entry.day, slot) }

/**
 * The file's new rows less the work sessions that share worked time with one here.
 *
 * The editor refuses such a session ([workSaveProblem]), because every per-day total would count the
 * shared time twice, and a restore would go round it. A file from another installation is merged by
 * content, so a session corrected here since that file was written is not the row the file holds,
 * and the old version would come back beside the correction. What is here counts, the session still on
 * the clock ([working]) with it. Two of the file's own that share time both come in, that time once
 * ([withWorkCountedOnce]).
 */
internal fun withoutOverlappingWork(
    rows: List<JournalEntry>,
    here: List<JournalEntry>,
    working: List<WorkSegment> = emptyList(),
): List<JournalEntry> {
    val worked = here.filter { it.kind == KIND_WORK }.flatMap(::workSegmentsOf) + working
    return rows.filterNot { row ->
        row.kind == KIND_WORK && workSegmentsOf(row).any { mine -> worked.any(mine::overlaps) }
    }.withWorkCountedOnce()
}

/**
 * These rows of one file, a session less the time of those begun after it. An end typed in could once be rounded
 * up past a timer started a minute later, and both rows are in the file. Holding one back, as beside a row here,
 * would lose its whole shift over those minutes, and nothing here has them. A session with nothing left goes.
 */
private fun List<JournalEntry>.withWorkCountedOnce(): List<JournalEntry> {
    val taken = mutableListOf<WorkSegment>()
    val less = java.util.IdentityHashMap<JournalEntry, List<WorkSegment>>()
    filter { it.kind == KIND_WORK }.sortedByDescending { it.occurredAt }.forEach { row ->
        val mine = workSegmentsOf(row)
        val shared = taken.filter { mine.any(it::overlaps) }
        if (shared.isNotEmpty()) less[row] = shared.fold(mine) { left, gone -> left.flatMap { it.without(gone) } }
        taken += mine
    }
    return mapNotNull { row ->
        val left = less[row] ?: return@mapNotNull row
        val net = left.sumOf { it.length }
        if (net < WORK_MIN_ROW_MS) return@mapNotNull null
        row.copy(
            occurredAt = left.minOf { it.from },
            durationMinutes = (net / WORK_MIN_ROW_MS).toDouble(),
            measurementPayloadJson = encodeWorkPayload(
                left,
                capped = workFlag(row, WORK_CAPPED),
                typed = workFlag(row, WORK_TYPED),
            ),
        )
    }
}

/**
 * The file's journal rows whose day reads as a day.
 *
 * Every page finds a row through its day: the calendar, the day list and the report all ask for a
 * date. A row filed under anything else — a damaged cell, a file another program wrote — would be
 * inserted all the same and then stand in the database where no page shows it and nothing can
 * delete it, counted as restored. This app writes the day itself, so a file of its own loses nothing.
 */
internal fun withReadableDays(rows: List<JournalEntry>): List<JournalEntry> =
    rows.filter { it.day.toLocalDateOrNull() != null }

/**
 * The file's records of other apps less those standing here under another id: the store on a new
 * phone, or the app put back, wrote the history again under ids of its own, and the row here holds
 * what the file's did — the same app, what it was and when. One for one: two dishes alike in the file
 * are answered by two here, and a row here the file names itself answers for no other.
 */
private fun List<JournalEntry>.withoutRecordsHereUnderNewIds(
    here: List<JournalEntry>,
    file: List<JournalEntry>,
    zone: ZoneId,
): List<JournalEntry> {
    val named = file.mapNotNull { it.healthConnectRecordKey }.flatMapTo(HashSet()) { markerAliases(it, zone) }
    val standing = here.filter { it.healthConnectRecordKey !in named }
        .mapNotNull { it.foreignFactTombstoneKey() }
        .groupingBy { it }.eachCountTo(HashMap())
    if (standing.isEmpty()) return this
    return filterNot { filed ->
        val fact = filed.foreignFactTombstoneKey() ?: return@filterNot false
        val left = standing[fact] ?: 0
        if (left > 0) standing[fact] = left - 1
        left > 0
    }
}

/**
 * Whether any spelling of this row's marker is held here, by a row or by a tombstone ([markerAliases]).
 * Not by its fact, which is too coarse to say a record is here: two dishes of a breakfast weigh alike.
 * A fact tombstone still holds the row back ([buriedIn]), where a collision costs a dish at most.
 */
private fun JournalEntry.answeredUnderAnotherSpelling(zone: ZoneId, answered: Set<String>): Boolean {
    val marker = healthConnectRecordKey ?: return false
    return markerAliases(marker, zone).any { it in answered }
}

/**
 * The file's unmatched rows that are events here in a cut-down form, each with the row here it is.
 *
 * Only a row nobody has corrected and no app's record names — what adoption after a reinstall
 * writes — and only of the same kind: a period boundary on its day (adopted at midnight, written at
 * the moment it was tapped); a workout of the same title whose span holds the other's moment (adopted
 * at its end, started at its start); anything else on the very moment with the very title (adopted
 * without the payload Health Connect does not carry). One row here answers for one row of the file.
 */
internal fun sameEventsCutDown(
    filed: List<JournalEntry>,
    here: List<JournalEntry>,
    taken: Set<Long>,
    now: Instant,
): List<Pair<JournalEntry, JournalEntry>> {
    val open = here
        .filter {
            it.kind in ADOPTED_KINDS && it.healthConnectRecordKey == null && it.editedAt == null &&
                it.id !in taken
        }
        .groupByTo(HashMap()) { it.kind }
    // Only this install's own rows on the file's side: one an app's record or a file names is matched
    // by that name, and is never anybody's cut-down copy.
    return filed.filter { it.healthConnectRecordKey == null }.mapNotNull { row ->
        // A panel's glucose left as a glucose reading, and came back as one: the panel is that reading.
        val kind = when {
            row.kind == KIND_LABS && row.glucoseMmolL() != null -> KIND_MEASUREMENT
            row.comesBackAsACup() -> KIND_CAFFEINE
            else -> row.kind
        }
        val candidates = open[kind] ?: return@mapNotNull null
        val mine = candidates.firstOrNull { it.completes(row, kind, now) } ?: return@mapNotNull null
        candidates.remove(mine)
        row to mine
    }
}

/** Whether this row here is [row]'s cut-down copy, looked for among the rows of [kind]. */
private fun JournalEntry.completes(row: JournalEntry, kind: String, now: Instant): Boolean = when (kind) {
    row.kind -> isCutDownCopyOf(row, now)

    KIND_CAFFEINE ->
        occurredAt == row.occurredAt && abs(servingG - (row.caffeineMg ?: 0.0)) < 0.5 &&
            foodSource == null && (note.isEmpty() || note == row.note)

    else -> occurredAt == row.occurredAt && sameGlucose(row) && carriesOnlyWhatHealthConnectKeeps(row)
}

/** An unsweetened tea logged as food holds nothing but caffeine, and Health Connect hands it back as a cup of it. */
private fun JournalEntry.comesBackAsACup(): Boolean = kind == KIND_EAT && (caffeineMg ?: 0.0) > 0.0 &&
    calories == 0.0 && proteinG == 0.0 && fatG == 0.0 && carbsG == 0.0

/** Whether this row is the tea that [cup], a caffeine record of ours, was published from. */
internal fun JournalEntry.isTheTeaOf(cup: JournalEntry): Boolean = cup.kind == KIND_CAFFEINE &&
    comesBackAsACup() && occurredAt == cup.occurredAt && abs(cup.servingG - (caffeineMg ?: 0.0)) < 0.5

// The cheap identity first, the evidence after: the evidence parses payloads, and most candidates
// are another moment's.
private fun JournalEntry.isCutDownCopyOf(filed: JournalEntry, now: Instant): Boolean =
    sameEventAs(filed, now) && carriesOnlyWhatHealthConnectKeeps(filed)

/** Whether this row and [filed] can be one event, before asking what each carries. */
private fun JournalEntry.sameEventAs(filed: JournalEntry, now: Instant): Boolean = when {
    kind == KIND_CYCLE || kind == KIND_CYCLE_END -> day == filed.day

    // Not by day: a live ride from 23:40 to 00:20 stands on its start's day, and comes back on its end's.
    kind == KIND_ACTIVITY -> title == filed.title && sameSession(this, filed, now)

    // Health Connect gives a measurement its own title back, not the one the editor wrote, and of a
    // cuff's or a meter's reading only the figures: those are what say it is the same reading.
    kind == KIND_MEASUREMENT -> sameReadingAs(filed)

    // A glass is its moment and its volume: the title is a word in the phone's language, and a phone
    // restored in another one names the same glass otherwise.
    kind == KIND_WATER || kind == KIND_CAFFEINE -> occurredAt == filed.occurredAt && servingG == filed.servingG

    // An act or an observation comes back as the one log it was published as, without the rest.
    kind == KIND_CYCLE_LOG -> occurredAt == filed.occurredAt && cycleLog() != null && cycleLog() == filed.cycleLog()

    else -> occurredAt == filed.occurredAt && title == filed.title
}

/**
 * Whether this row holds nothing Health Connect would not have handed back of [filed]: no note,
 * subtitle, sets or portion of its own — one Health Connect carries, like a workout's note, may be
 * there as long as it is [filed]'s — and a payload, if any, no more than a part of [filed]'s.
 */
private fun JournalEntry.carriesOnlyWhatHealthConnectKeeps(filed: JournalEntry): Boolean =
    (note.isEmpty() || note == filed.note) && (subtitle.isEmpty() || subtitle == filed.subtitle) &&
        foodSource == null && sets == null &&
        (servingG == 0.0 || (kind in DRINK_KINDS && servingG == filed.servingG)) &&
        payloadWithin(measurementPayloadJson.withoutGlucose(), filed.measurementPayloadJson) &&
        (glucoseMmolL() == null || sameGlucose(filed))

/**
 * One glucose reading in two units: a meter's mg/dL comes back from Health Connect as mmol/L, under
 * another key, and no key of the one is in the other.
 */
internal fun JournalEntry.sameGlucose(filed: JournalEntry): Boolean {
    val mine = glucoseMmolL() ?: return false
    val theirs = filed.glucoseMmolL() ?: return false
    return abs(mine - theirs) < GLUCOSE_TOLERANCE_MMOL_L
}

/** A glucose round trip through the other unit moves it no further than this. */
internal const val GLUCOSE_TOLERANCE_MMOL_L = 0.05

/**
 * The payload without its glucose, which a round trip restates in the other unit under another key:
 * that is compared as one figure ([sameGlucose]), and what else the payload holds key by key.
 */
private fun String?.withoutGlucose(): String? = this?.let { json ->
    runCatching {
        val payload = org.json.JSONObject(json)
        GLUCOSE_KEYS.forEach { payload.remove(it) }
        payload.toString()
    }.getOrDefault(json)
}

private val GLUCOSE_KEYS = listOf("concentrationMmolL", "concentrationMgDl")

/** Whether every value [part] states is stated alike in [whole]; no payload is within any. */

internal fun payloadWithin(part: String?, whole: String?, needsAFigure: Boolean = false): Boolean {
    if (part == null) return !needsAFigure
    if (whole == null) return false
    return runCatching {
        val mine = org.json.JSONObject(part)
        val theirs = org.json.JSONObject(whole)
        // As evidence of one reading a payload has to say something: `{}` is within anything.
        if (needsAFigure && mine.keys().asSequence().none { it !in ROUND_TRIP_KEYS }) return@runCatching false
        // What Health Connect adds of its own — a schema, a fasting flag it read off the meal context —
        // is no part of the event the file has to show.
        mine.keys().asSequence().filterNot { it in ROUND_TRIP_KEYS }
            .all { key -> theirs.has(key) && sameJsonValue(mine.get(key), theirs.get(key)) }
    }.getOrDefault(false)
}

private fun sameJsonValue(a: Any?, b: Any?): Boolean = when {
    a is Number && b is Number -> abs(a.toDouble() - b.toDouble()) < FIGURE_TOLERANCE

    // Health Connect has an ear and no eardrum: a tympanic reading comes back as an ear's.
    a == "EAR" && b == "TYMPANUM" -> true

    else -> a == b
}

/** One reading: the same moment, no figure that differs, and the title or a figure in common. */
private fun JournalEntry.sameReadingAs(filed: JournalEntry): Boolean =
    occurredAt == filed.occurredAt && figuresAgree(filed) && (title == filed.title || sameFigure(filed))

/** Whether no figure both rows hold differs: one weighing of 75 kg is not the file's 70 kg, whatever else agrees. */
private fun JournalEntry.figuresAgree(other: JournalEntry): Boolean = listOf(
    measurementWeightKg to other.measurementWeightKg,
    measurementHeightCm?.toDouble() to other.measurementHeightCm?.toDouble(),
    measurementHeartRateBpm?.toDouble() to other.measurementHeartRateBpm?.toDouble(),
    bodyFatPercent to other.bodyFatPercent,
).all { (mine, theirs) -> mine == null || theirs == null || abs(mine - theirs) < FIGURE_TOLERANCE }

private fun JournalEntry.sameFigure(other: JournalEntry): Boolean = listOf(
    measurementWeightKg to other.measurementWeightKg,
    measurementHeightCm?.toDouble() to other.measurementHeightCm?.toDouble(),
    measurementHeartRateBpm?.toDouble() to other.measurementHeartRateBpm?.toDouble(),
    bodyFatPercent to other.bodyFatPercent,
).any { (mine, theirs) -> mine != null && theirs != null && abs(mine - theirs) < FIGURE_TOLERANCE } ||
    payloadWithin(measurementPayloadJson, other.measurementPayloadJson, needsAFigure = true) ||
    sameGlucose(other)

/** Payload keys a round trip through Health Connect writes of its own accord. */
private val ROUND_TRIP_KEYS = setOf("schema", "fasting")

/** A figure's round trip through Health Connect's units moves it no further than this. */
private const val FIGURE_TOLERANCE = 0.01

/** The drinks, whose volume is what Health Connect carries of them, and is no sign of a row of somebody's. */
private val DRINK_KINDS = setOf(KIND_WATER, KIND_CAFFEINE)

/** The kinds a reinstall's exchange adopts back from this app's own records. */
private val ADOPTED_KINDS =
    setOf(
        KIND_EAT,
        KIND_WATER,
        KIND_CAFFEINE,
        KIND_ACTIVITY,
        KIND_MEASUREMENT,
        KIND_CYCLE,
        KIND_CYCLE_END,
        KIND_CYCLE_LOG,
    )

/**
 * This row with its blanks filled from [filed], the same event as a file has it: what Health Connect
 * does not carry — a portion, a catalogue pointer, a note, sets — comes back, and nothing standing
 * here is overwritten. A row someone corrected, or one an app's record names, is left as it is.
 */
internal fun JournalEntry.completedFrom(filed: JournalEntry): JournalEntry =
    if (editedAt != null ||
        healthConnectRecordKey != null
    ) {
        this
    } else {
        withFoodOf(filed).withRestOf(filed).withExerciseOf(filed)
    }

/**
 * The exercise the file names, where the row here names another for the same workout: Health Connect
 * carries a plank as calisthenics, and a row it gave back that way would be priced and drawn as one.
 */
private fun JournalEntry.withExerciseOf(filed: JournalEntry): JournalEntry =
    if (kind == KIND_ACTIVITY && filed.activityCode != null && activityCode != filed.activityCode) {
        copy(activityCode = filed.activityCode, met = filed.met ?: met)
    } else {
        this
    }

private fun Double.orIfNought(other: Double) = if (this != 0.0) this else other

private fun JournalEntry.withFoodOf(filed: JournalEntry) = copy(
    servingG = servingG.orIfNought(filed.servingG),
    proteinG = proteinG.orIfNought(filed.proteinG),
    fatG = fatG.orIfNought(filed.fatG),
    carbsG = carbsG.orIfNought(filed.carbsG),
    fiberG = fiberG ?: filed.fiberG,
    sugarG = sugarG ?: filed.sugarG,
    saturatedFatG = saturatedFatG ?: filed.saturatedFatG,
    sodiumMg = sodiumMg ?: filed.sodiumMg,
    cholesterolMg = cholesterolMg ?: filed.cholesterolMg,
    caffeineMg = caffeineMg ?: filed.caffeineMg,
    enteredPer100g = enteredPer100g || filed.enteredPer100g,
    foodSource = foodSource ?: filed.foodSource,
)

private fun JournalEntry.withRestOf(filed: JournalEntry) = copy(
    // A measurement Health Connect brought back one figure of: the weight, without the height the
    // same row of the file also holds.
    measurementWeightKg = measurementWeightKg ?: filed.measurementWeightKg,
    measurementHeightCm = measurementHeightCm ?: filed.measurementHeightCm,
    measurementHeartRateBpm = measurementHeartRateBpm ?: filed.measurementHeartRateBpm,
    bodyFatPercent = bodyFatPercent ?: filed.bodyFatPercent,
    subtitle = subtitle.ifEmpty { filed.subtitle },
    note = note.ifEmpty { filed.note },
    met = met ?: filed.met,
    durationMinutes = durationMinutes ?: filed.durationMinutes,
    sets = sets ?: filed.sets,
    reps = reps ?: filed.reps,
    loadKg = loadKg ?: filed.loadKg,
    breathCycles = breathCycles ?: filed.breathCycles,
    measurementPayloadJson = measurementPayloadJson ?: filed.measurementPayloadJson,
    measurementSource = measurementSource ?: filed.measurementSource,
    zoneOffsetSeconds = zoneOffsetSeconds ?: filed.zoneOffsetSeconds,
)

/**
 * The file's new rows less the ones deleted here on purpose: a backup must not resurrect them.
 *
 * A row from elsewhere is named by its marker, the same guard the Health Connect import applies. A
 * row this installation wrote is named by its id, which is what [deleteJournalEvent] leaves behind
 * — and the ids are never reused, so in a file this very installation signed ([sameInstall]) a row
 * still carrying id 15 after row 15 was deleted here is the older copy of that row, not a new one.
 * Another installation's 15 is whichever row was fifteenth there, and says nothing. A period's start
 * or end is named by its day on every phone ([periodTombstoneKey]).
 */

internal fun withoutTombstoned(
    rows: List<JournalEntry>,
    tombstoned: Set<String>,
    sameInstall: Boolean,
): List<JournalEntry> = rows.filterNot { it.buriedIn(tombstoned, sameInstall) }

/** Whether a tombstone here names this row of a file, by any of the names a deletion leaves. */
private fun JournalEntry.buriedIn(tombstoned: Set<String>, sameInstall: Boolean): Boolean =
    healthConnectRecordKey?.let { it in tombstoned } == true ||
        foreignFactTombstoneKey()?.let { it in tombstoned } == true ||
        (sameInstall && journalRecordKey(id) in tombstoned) ||
        periodTombstoneKey(kind, day)?.let { it in tombstoned } == true ||
        deviceReadingTombstoneKeys().any { it in tombstoned }

/**
 * Appointments as the other tables are merged: by id only where the row under it is still the same
 * visit, and inserted under their own id only where nothing here holds it — an unrelated row under
 * that id would otherwise take the file's visit's place, or fail the insert and the whole restore.
 */
private suspend fun importAppointments(
    dao: StepsDao,
    imported: List<Appointment>,
    sameInstall: Boolean,
    tombstoned: Set<String>,
) {
    val existing = dao.allAppointments()
    val merge = backupMerge(
        existing,
        imported,
        Appointment::id,
        byId = sameInstall,
        // The specialty, not the hour: a visit moved to another day is the same visit, and a copy of
        // it at the old hour put back beside it would be a second reminder for nothing.
        sameRow = { here, filed -> here.specialty == filed.specialty },
        key = ::appointmentKey,
    )
    // A visit deleted here on purpose stays deleted, and its reminder with it ([deleteVisit]).
    val inserts = merge.inserts.filterNot { visitTombstoneKey(it) in tombstoned }
    insertIds(inserts, Appointment::id, existing.mapTo(HashSet(), Appointment::id), sameInstall)
        .forEach { (row, id) -> dao.insertAppointment(row.copy(id = id)) }
}

/**
 * The local id each track in the file was given here, and the keys of one track's stored points.
 *
 * One track's worth, not every matched track's: the point table has no bound and a restore onto the
 * install that wrote the file matches all of it, so holding every key at once would trade the heap
 * the streaming reader just gave back. A file records one track at a time, so the walk through
 * `trackPoints` changes track a handful of times, and re-reading a track that comes back later is
 * correct anyway — the rows already inserted are in the same transaction.
 */
private class TrackImportPlan(val ids: Map<Long, Long>) {
    var cachedTrack = -1L
    var cachedKeys = mutableSetOf<TrackPointKey>()
}

private suspend fun prepareTrackImport(
    dao: StepsDao,
    tracks: List<TrackEntity>,
    tombstoned: Set<String>,
): TrackImportPlan {
    val local = dao.allTracks()
    // A route deleted here on purpose stays deleted: [deleteWalk] left its start as a tombstone, and
    // a file written before that must not bring it back. Its fixes and its photographs stay out
    // with it, since neither is taken for a route this plan holds no id for.
    val kept = withoutDeletedRoutes(tracks, tombstoned)
    val merge = backupMerge(local, kept, TrackEntity::id) { it.startedAt }
    val ids = merge.matched.toMutableMap()
    merge.inserts.forEach { ids[it.id] = dao.insertTrack(it.copy(id = 0)) }
    reconcileMatchedTracks(dao, local, tracks, merge.matched)
    return TrackImportPlan(ids)
}

/**
 * The summary of a recording both installs hold, when the file's copy saw more of it.
 *
 * Points are merged into a track that was already here, but distance, elevation, the category
 * splits and the maximum speed are not in those rows: they come from the live filter and its
 * classifier as the walk happened, and neither keeps enough state in the table to be recomputed
 * afterwards. So the summary is chosen rather than recalculated, on the one figure that says which
 * copy watched more of the route — [TrackEntity.points], the count of fixes the filter accepted.
 * A tie leaves the local row alone, and a merge that adds nothing changes nothing.
 */
private suspend fun reconcileMatchedTracks(
    dao: StepsDao,
    local: List<TrackEntity>,
    imported: List<TrackEntity>,
    matched: Map<Long, Long>,
) {
    val fuller = fullerMatchedTracks(local, imported, matched)
    if (fuller.isNotEmpty()) dao.saveTracks(fuller)
}

internal fun fullerMatchedTracks(
    local: List<TrackEntity>,
    imported: List<TrackEntity>,
    matched: Map<Long, Long>,
): List<TrackEntity> {
    val here = local.associateBy(TrackEntity::id)
    return imported.mapNotNull { file ->
        val standing = matched[file.id]?.let(here::get) ?: return@mapNotNull null
        file.copy(id = standing.id).takeIf { file.points > standing.points }
    }
}

private suspend fun importTrackPoints(
    reader: JsonReader,
    dao: StepsDao,
    plan: TrackImportPlan,
) {
    val batch = ArrayList<TrackPointEntity>(TRACK_POINT_PAGE)
    suspend fun flush() {
        if (batch.isNotEmpty()) {
            dao.insertPoints(batch)
            batch.clear()
        }
    }
    reader.beginArray()
    while (reader.hasNext()) {
        val point = reader.nextObject().toTrackPoint()
        val localId = plan.ids[point.trackId]
        if (localId != null) {
            if (localId != plan.cachedTrack) {
                // Buffered rows have to reach the table before its keys are read back, or a point
                // still waiting in the batch would not be seen as one this import already took.
                flush()
                plan.cachedTrack = localId
                plan.cachedKeys = dao.trackPointKeys(localId).toMutableSet()
            }
            if (plan.cachedKeys.add(trackPointKey(point))) {
                batch += point.copy(id = 0, trackId = localId)
            }
        }
        if (batch.size >= TRACK_POINT_PAGE) flush()
    }
    reader.endArray()
    flush()
}

/**
 * The photographs taken on a walk, streamed and parked as the progress photographs are: the bytes
 * go to a `.part` beside where the picture will live, and the row waits in [staged] for the
 * transaction to commit. Each comes back beside the route this phone holds it under — [plan] knows
 * by now, because the member follows `trackPoints` in the file. One this phone already has is
 * skipped, so a second import adds nothing; so is one without bytes. With nowhere to put them, the
 * whole member is read past.
 *
 * Only what this phone held before the file was opened counts as had. Two rows of the file under
 * one walk and one moment are two pictures — the moment is the camera app's own stamp when it wrote
 * one, which may name the second and nothing finer — so both come back, the second under the next
 * free name. A row here whose file has gone is not had: it takes the first such picture back under
 * its own name, as a progress photograph's row does.
 */
private suspend fun importTrackPhotos(
    reader: JsonReader,
    dao: StepsDao,
    plan: TrackImportPlan,
    dir: File?,
    staged: MutableList<StagedPhoto>,
) {
    if (dir == null) {
        reader.skipValue()
        return
    }
    dir.listFiles { file -> file.name.endsWith(PART_SUFFIX) }?.forEach(File::delete)
    val here = dao.allTrackPhotos()
    val held = here.map { it.trackId to it.takenAt }.toSet()
    val lost = here.filterNot { File(dir, it.file).isFile }.associateBy { it.trackId to it.takenAt }.toMutableMap()
    val names = here.mapTo(mutableSetOf(), TrackPhotoEntity::file)

    // What a row that brought its bytes comes back as: a lost picture's own row, or one under a free name.
    fun landing(filed: TrackPhotoEntity): TrackPhotoEntity? =
        plan.ids[filed.trackId]?.let { lost.remove(it to filed.takenAt) }
            ?: restoredTrackPhoto(filed, plan.ids, held) { it in names || File(dir, it).exists() }
    reader.beginArray()
    while (reader.hasNext()) {
        val row = reader.nextObject()
        val jpeg = row.optString("jpeg")
        val photo = row.takeIf { jpeg.isNotEmpty() }?.let { landing(it.toTrackPhoto()) } ?: continue
        names += photo.file
        dir.mkdirs()
        val part = File(dir, photo.file + PART_SUFFIX)
        part.writeBytes(Base64.getDecoder().decode(jpeg))
        staged += StagedPhoto(row = null, part = part, target = File(dir, photo.file), trackPhoto = photo)
    }
    reader.endArray()
}

/**
 * What a backed-up walk photograph comes back as, or null when it stays out: its route is not in
 * the file, or this phone already has a photograph of that route at that moment. [trackIds] maps
 * the file's routes to the ids they have here, and [held] holds a route and a moment for every
 * photograph here. The name is the one [toTrackPhoto] derived from the moment, moved on to the next
 * free stamp — the rule a course's picture is restored under — when [taken] says a picture already
 * holds it: a restore never writes over another photograph.
 */
internal fun restoredTrackPhoto(
    photo: TrackPhotoEntity,
    trackIds: Map<Long, Long>,
    held: Set<Pair<Long, Long>>,
    taken: (String) -> Boolean,
): TrackPhotoEntity? = trackIds[photo.trackId]
    ?.takeUnless { trackId -> (trackId to photo.takenAt) in held }
    ?.let { trackId -> photo.copy(trackId = trackId, file = freeMedicinePhotoName(photo.file, taken)) }

/** The file's plans of the templates kept here take the names and minutes those go by now ([plansFollowing]). */
private suspend fun StepsDao.keepPlansAsTheirTemplates(routines: Set<Long>) {
    val plans = journalAround(KIND_PLAN, Long.MIN_VALUE, Long.MAX_VALUE)
    if (plans.isEmpty()) return
    val today = java.time.LocalDate.now().toString()
    allRoutinesNow().filter { it.id in routines }.forEach { routine ->
        plansFollowing(plans, routine, routineExercises(routine.id), today).forEach { saveJournalEntry(it) }
    }
}

/**
 * Templates are matched by name and moment. One this phone does not have yet comes with its picture,
 * parked beside its final name until the import has committed, as a course's is, and with its
 * exercises ([restoredRoutineExercises]); one already here keeps its own of both, and one deleted here
 * stays deleted ([routineTombstoneKey]), with no id among those returned.
 *
 * Limitation: the pictures stay in the heap as text until the merge, all at once, which suits a
 * handful of templates; [importMedications] streams its pictures because a cabinet of courses can
 * hold hundreds.
 */
private suspend fun importRoutines(
    dao: StepsDao,
    rows: List<JSONObject>,
    exercises: List<RoutineExercise>,
    dir: File?,
    staged: MutableList<StagedPhoto>,
    sameInstall: Boolean,
    tombstoned: Set<String>,
): Map<Long, Long> {
    val routines = rows.map(JSONObject::toRoutine)
    val jpegs = rows.associate { it.getLong("id") to it.optString("jpeg") }
    val here = dao.allRoutinesNow()
    // As a course's: the moment a template was made survives its edits, and tells an unrelated one apart.
    val merge = backupMerge(
        here,
        routines,
        Routine::id,
        byId = sameInstall,
        sameRow = { held, filed -> held.createdAt == filed.createdAt },
        key = ::routineKey,
    )
    val inserts = merge.inserts.filterNot { routineTombstoneKey(it) in tombstoned }
    val ids = merge.matched.toMutableMap()
    val taken = here.mapTo(HashSet(), Routine::id)
    val hereById = here.associateBy(Routine::id)
    dir?.listFiles { file -> file.name.endsWith(PART_SUFFIX) }?.forEach(File::delete)
    insertIds(inserts, Routine::id, taken, sameInstall).forEach { (row, wanted) ->
        val id = dao.insertRoutine(row.copy(id = wanted, photo = ""))
        ids[row.id] = id
        stageRoutinePhoto(dir, id, row, jpegs, staged)
    }
    stagePendingRoutinePhotos(dir, routines, merge.matched, hereById, jpegs, staged)
    val inserted = inserts.associate { it.id to ids.getValue(it.id) }
    restoredRoutineExercises(exercises, inserted).forEach { dao.insertRoutineExercise(it) }
    return ids
}

private fun stageRoutinePhoto(
    dir: File?,
    localId: Long,
    row: Routine,
    jpegs: Map<Long, String>,
    staged: MutableList<StagedPhoto>,
) {
    val jpeg = jpegs[row.id].orEmpty()
    if (dir == null || jpeg.isEmpty() || row.photo.isEmpty()) return
    dir.mkdirs()
    // The picture first: bytes that will not decode or will not write leave no marker for an id the
    // rollback gives back.
    val part = File(dir, "routine-$localId$PART_SUFFIX").apply { writeBytes(Base64.getDecoder().decode(jpeg)) }
    val marker = pendingRoutinePhotoMarker(dir, localId)
    // A marker already there is an earlier import's, committed, waiting for its picture: not this
    // import's to take back should it roll back.
    val markerMade = !marker.exists()
    marker.writeBytes(ByteArray(0))
    val name = freeMedicinePhotoName(row.photo) { takenName ->
        File(dir, takenName).exists() || staged.any { it.target == File(dir, takenName) }
    }
    staged +=
        StagedPhoto(row = null, part = part, target = File(dir, name), routineId = localId, markerMade = markerMade)
}

private fun stagePendingRoutinePhotos(
    dir: File?,
    routines: List<Routine>,
    matched: Map<Long, Long>,
    hereById: Map<Long, Routine>,
    jpegs: Map<Long, String>,
    staged: MutableList<StagedPhoto>,
) {
    if (dir == null) return
    routines.forEach { row ->
        val localId = matched[row.id] ?: return@forEach
        val local = hereById[localId] ?: return@forEach
        if (local.photo.isEmpty() && pendingRoutinePhotoMarker(dir, localId).exists()) {
            stageRoutinePhoto(dir, localId, row, jpegs, staged)
        }
    }
}

/**
 * The file's exercises that go in, each under the id its template was given here: those of the
 * templates this import brought — [inserted], the file's id to the one here — and of no other.
 *
 * A template already here keeps its exercises as it keeps its picture. The editor writes every row
 * of a template anew at each save, so an exercise changed since the file was made no longer equals
 * the file's, and merging the two lists by content would put the old version back beside the
 * correction, and an exercise taken out back in.
 */
internal fun restoredRoutineExercises(
    exercises: List<RoutineExercise>,
    inserted: Map<Long, Long>,
): List<RoutineExercise> = exercises.mapNotNull { row ->
    inserted[row.routineId]?.let { row.copy(id = 0, routineId = it) }
}

internal fun trackPointKey(row: TrackPointEntity) = TrackPointKey(
    row.timestamp,
    row.lat,
    row.lon,
    row.elapsedRealtimeNanos,
)

/** What tells one fix of a route from another, and all a merge reads of the fixes already here. */
data class TrackPointKey(val timestamp: Long, val lat: Double, val lon: Double, val elapsedRealtimeNanos: Long)

/** The course reference inside a marked dose's payload, in the shape [medTakenEntry] writes it. */
private val DOSE_COURSE_REFERENCE = Regex("""("$MED_COURSE_KEY"$SPACE*:$SPACE*)([0-9]+)""")

/**
 * Points a restored dose at the course this database gave the imported prescription. Matched as
 * text rather than reparsed because org.json is a stub on the JVM these tests run on.
 */
internal fun remappedDosePayload(payload: String?, medicationIds: Map<Long, Long>): String? {
    if (payload == null) return null
    return DOSE_COURSE_REFERENCE.replace(payload) { match ->
        val restored = match.groupValues[2].toLongOrNull()?.let(medicationIds::get)
        // A course the file did not carry: kept as written, its id would name whatever local row
        // happens to hold it, so the dose is pointed at no course at all instead.
        "${match.groupValues[1]}${restored ?: 0L}"
    }
}

/**
 * A restored plan pointed at its template under the id this database gave the template. One whose
 * template the file did not carry points at none, as a dose does, rather than at whichever template
 * here happens to hold that id — deleting that one would take the plan with it.
 */
internal fun remappedPlanPayload(payload: String?, routineIds: Map<Long, Long>): String? {
    val json = payload?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return payload
    if (!json.has(PLAN_ROUTINE_KEY)) return payload
    return json.put(PLAN_ROUTINE_KEY, routineIds[json.optLong(PLAN_ROUTINE_KEY)] ?: 0L).toString()
}

/**
 * Writes one `"name":[…]` member a row at a time, so the rendered table never exists as a whole.
 */
private fun <T> Writer.writeTable(name: String, rows: List<T>, toJson: (T) -> JSONObject) {
    write(",\"$name\":[")
    rows.forEachIndexed { index, row ->
        if (index > 0) write(",")
        write(toJson(row).toString())
    }
    write("]")
}

/**
 * The progress photographs themselves, not their names: a file name means nothing on another
 * phone, so the bytes ride in the row as base64. One row at a time like every other table — a
 * year of weekly pictures is tens of megabytes, which is fine to stream and not fine to hold. A
 * row whose file has gone is left out rather than restored as a picture of nothing.
 */
private fun Writer.writeProgressPhotos(rows: List<ProgressPhoto>, dir: File?) =
    writePhotoRows(",\"progressPhotos\":[", rows, dir, ProgressPhoto::file, ProgressPhoto::toJson)

/**
 * The photographs taken on a walk, bytes and all, the way the progress photographs travel. Written
 * after the points, so that the reader knows by then where each route of the file went; a row
 * whose file has gone is left out as a progress photograph's is.
 */
internal fun Writer.writeTrackPhotos(rows: List<TrackPhotoEntity>, dir: File?) =
    writePhotoRows(",\"trackPhotos\":[", rows, dir, TrackPhotoEntity::file, TrackPhotoEntity::toJson)

/**
 * The lab sheets' photographs [names], bytes and all. The rows that name them keep their
 * `content://` reference as it is: the name under the app's own authority is the same on the phone
 * the file comes back to, so a sheet restored under its name is found by the reference already in
 * the row. Only the files a panel still names travel; a capture nobody saved stays where it is, and
 * a named file that has gone is left out rather than restored as a picture of nothing.
 *
 * The row is written piece by piece, the bytes a slice at a time ([writeBase64]). A sheet is the
 * largest picture the app keeps ([LAB_SHEET_SIDE] on its longer edge, so that its small print stays
 * readable): read whole, encoded whole and rendered through a JSONObject it would stand in the heap
 * several times over — one sheet too many, and no export of this phone would finish.
 */
internal fun Writer.writeLabCaptures(names: Set<String>, dir: File?) {
    write(",\"labCaptures\":[")
    var written = 0
    names.forEach { name ->
        val file = dir?.let { File(it, name) }?.takeIf(File::isFile) ?: return@forEach
        if (written > 0) write(",")
        write("{${JSONObject.quote("file")}:${JSONObject.quote(name)},${JSONObject.quote("jpeg")}:\"")
        writeBase64(file)
        write("\"}")
        written += 1
    }
    write("]")
}

/**
 * [file] as base64 text, never more than a slice of it in the heap. Three bytes make four
 * characters, so a slice that is a multiple of three ends on a whole group, and only the last one
 * is padded: the slices read back as one text.
 */
private fun Writer.writeBase64(file: File) {
    val encoder = Base64.getEncoder()
    val slice = ByteArray(BASE64_SLICE_BYTES)
    file.inputStream().use { input ->
        while (true) {
            val read = input.readNBytes(slice, 0, slice.size)
            if (read <= 0) break
            write(encoder.encodeToString(if (read == slice.size) slice else slice.copyOf(read)))
        }
    }
}

/** Bytes of a file encoded at a time by [writeBase64]: a multiple of three, 64 KiB as text. */
private const val BASE64_SLICE_BYTES = 3 * 16 * 1024

/** The files in the app's own folder that the journal's lab panels name as their sheets. */
internal fun labCaptureNames(journal: List<JournalEntry>): Set<String> = journal
    .filter { it.kind == KIND_LABS }
    .flatMap { attachmentUris(it.labAttachments()) }
    .mapNotNullTo(LinkedHashSet(), ::labCaptureFileName)

/**
 * The lab sheets' photographs, parked as the progress photographs are and named once the file has
 * landed. One already here under its name is the same sheet — the names are made once, by the
 * camera, and never reused — and is left alone. A name the camera does not give is not one this app
 * wrote ([isRestorableLabCapture]); without bytes, or with nowhere to put them, a row is read past.
 *
 * A sheet is read whole on the way in — android.util.JsonReader hands a string over in one piece —
 * and that is a few megabytes, not the tens the camera wrote: a sheet is brought down to
 * [LAB_SHEET_SIDE] the moment it is taken ([shrinkLabCapture]).
 */
private fun importLabCaptures(reader: JsonReader, dir: File?, staged: MutableList<StagedPhoto>) {
    dir?.listFiles { file -> file.name.endsWith(PART_SUFFIX) }?.forEach(File::delete)
    reader.beginArray()
    while (reader.hasNext()) {
        stagedLabCapture(reader.nextObject(), dir, staged)?.let(staged::add)
    }
    reader.endArray()
}

/** The sheet one row of the member brings, parked beside its name, or null where it is not wanted here. */
private fun stagedLabCapture(row: JSONObject, dir: File?, staged: List<StagedPhoto>): StagedPhoto? {
    val name = row.optString("file")
    val jpeg = row.optString("jpeg")
    val target = dir
        ?.takeIf { jpeg.isNotEmpty() && isRestorableLabCapture(name) }
        ?.let { File(it, name) }
        ?.takeUnless { it.exists() || staged.any { parked -> parked.target == it } }
        ?: return null
    target.parentFile?.mkdirs()
    val part = File(target.path + PART_SUFFIX).apply { writeBytes(Base64.getDecoder().decode(jpeg)) }
    return StagedPhoto(row = null, part = part, target = target, labCapture = true)
}

/**
 * Whether [name], out of a backup's `labCaptures`, is a sheet the camera could have written: the whole
 * of a reference's name ([isLabCaptureName]) and in the form [newLabCapture] gives one, `lab-….jpg`.
 * The folder is one the provider serves and the archive for the doctor copies out, under whatever
 * type a name's extension claims, so a file there under a name of the file's own choosing — a page,
 * a document — is not to be put there by a restore.
 */
internal fun isRestorableLabCapture(name: String): Boolean =
    isLabCaptureName(name) && name.startsWith("lab-") && name.endsWith(".jpg")

/**
 * One member of photograph rows, each carrying its file's bytes as base64 under "jpeg". [opening] is
 * the member's name and bracket written out whole, where BackupRoundTripEdgeCasesTest can read it.
 */
private fun <T> Writer.writePhotoRows(
    opening: String,
    rows: List<T>,
    dir: File?,
    fileOf: (T) -> String,
    toJson: (T, String) -> JSONObject,
) {
    write(opening)
    var written = 0
    rows.forEach { row ->
        val name = fileOf(row)
        // A name with a directory in it is not one this app wrote; it is not read either.
        if (name != File(name).name) return@forEach
        val file = dir?.let { File(it, name) }?.takeIf(File::isFile) ?: return@forEach
        if (written > 0) write(",")
        writeWithPhoto(toJson(row, "").apply { remove("jpeg") }, file)
        written += 1
    }
    write("]")
}

/** [writeTable] for rows that may carry a photograph, its bytes streamed in beside the row ([writeWithPhoto]). */
private fun <T> Writer.writeTable(
    name: String,
    rows: List<T>,
    toJson: (T) -> JSONObject,
    photoOf: (T) -> File?,
) {
    write(",\"$name\":[")
    rows.forEachIndexed { index, row ->
        if (index > 0) write(",")
        val file = photoOf(row)
        if (file == null) write(toJson(row).toString()) else writeWithPhoto(toJson(row), file)
    }
    write("]")
}

/**
 * [json] with [file]'s bytes as base64 under "jpeg", the bytes streamed a slice at a time
 * ([writeBase64]) rather than held whole, as base64 and as the row's text all at once.
 */
private fun Writer.writeWithPhoto(json: JSONObject, file: File) {
    val text = json.toString()
    write(text, 0, text.length - 1)
    write((if (json.length() > 0) "," else "") + JSONObject.quote("jpeg") + ":\"")
    writeBase64(file)
    write("\"}")
}

/**
 * Streamed rather than read into a list: each row carries a photograph, and a list of a year's
 * photographs is exactly what the heap should not hold. A picture this phone already has — a row of
 * the same file name, which is the moment it was taken, and its file — is skipped, so a second import
 * adds nothing; one that arrives without bytes, or with nowhere to put them, is skipped too. A row
 * here whose file has gone takes the file's picture back under its name, as a course does: it is
 * the same photograph, and skipped as one already here it would stay a picture of nothing however
 * often the file was restored.
 *
 * The bytes go to a `.part` file next to where the photograph will live, and the row goes into
 * [staged] rather than into the table: this runs inside the import's transaction, and a file
 * written here would outlive a rollback as an orphan nothing lists and nothing deletes. Parts
 * left by a process that died mid-import are swept before the next one begins.
 */
private suspend fun importProgressPhotos(
    reader: JsonReader,
    dao: StepsDao,
    dir: File?,
    staged: MutableList<StagedPhoto>,
    tombstoned: Set<String>,
) {
    dir?.listFiles { file -> file.name.endsWith(PART_SUFFIX) }?.forEach(File::delete)
    val here = dao.allProgressPhotos().associateBy(ProgressPhoto::file)
    val seen = mutableSetOf<String>()
    reader.beginArray()
    while (reader.hasNext()) {
        val row = reader.nextObject()
        val photo = row.toProgressPhoto()
        val jpeg = row.optString("jpeg").takeIf(String::isNotEmpty)
        // One deleted here on purpose stays deleted, as a chat does.
        val wanted = photoTombstoneKey(photo.file) !in tombstoned && seen.add(photo.file)
        if (dir != null && jpeg != null && wanted) {
            restoreProgressPhoto(dao, dir, photo, jpeg, here, staged)
        }
    }
    reader.endArray()
}

/** One row of [importProgressPhotos]: had already, named again, or parked for its landing. */
private suspend fun restoreProgressPhoto(
    dao: StepsDao,
    dir: File,
    photo: ProgressPhoto,
    jpeg: String,
    here: Map<String, ProgressPhoto>,
    staged: MutableList<StagedPhoto>,
) {
    dir.mkdirs()
    val bytes = Base64.getDecoder().decode(jpeg)
    // A row here with no file has its picture back; with one, it is had already or another of the same moment.
    val landing = here[photo.file]?.takeUnless { File(dir, photo.file).isFile }
        ?: freeProgressStamp(dir, photo, bytes, here, staged)
        ?: return
    if (File(dir, landing.file).isFile) {
        // The same picture already on the disk with no row naming it — a record set aside left
        // it, or this one before it began again: the row comes back naming it.
        dao.saveProgressPhoto(landing)
    } else {
        val part = File(dir, landing.file + PART_SUFFIX).apply { writeBytes(bytes) }
        staged += StagedPhoto(landing, part, File(dir, landing.file))
    }
}

/**
 * Where a restored progress photograph with no row here lands, by the rule a picture taken here
 * follows ([storeProgressPhoto]): its own moment, or the next free one, file and row together. A
 * file on the way that holds these very bytes is the picture itself, named again; one that holds
 * another picture — a record set aside owns it — is never written over, nor named by this row. Null
 * when a row here already names the picture at a later moment.
 */
private fun freeProgressStamp(
    dir: File,
    photo: ProgressPhoto,
    bytes: ByteArray,
    here: Map<String, ProgressPhoto>,
    staged: List<StagedPhoto>,
): ProgressPhoto? {
    var stamp = photo.takenAt
    while (true) {
        val name = progressPhotoName(stamp)
        val file = File(dir, name)
        val parked = staged.any { it.target == file }
        when {
            !file.isFile && !parked -> return photo.copy(takenAt = stamp, file = name)

            file.isFile && file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes) ->
                return photo.copy(takenAt = stamp, file = name).takeIf { here[name] == null }

            else -> stamp += 1
        }
    }
}

/**
 * A staged picture let go of after a rollback: its part, and a template's marker, which names an id
 * the rollback gave back — left, it would hand the file's picture to whichever template is made under
 * that id next.
 */
private fun StagedPhoto.discard() {
    part.delete()
    // Every target is a name nothing held when the picture was parked, so it is this import's to take back.
    if (landed) target.delete()
    if (routineId != 0L && markerMade) target.parentFile?.let { pendingRoutinePhotoMarker(it, routineId).delete() }
}

/**
 * A restored photograph between the transaction and its final name: a progress picture with the
 * [row] that waits for it, a walk's with its [trackPhoto] row, which waits the same way, the picture
 * of the template [routineId], or — all three unset — the picture of the course [courseId]. A course
 * and a template went in with the rest of their rows, and are named only once the file has landed.
 */
private class StagedPhoto(
    val row: ProgressPhoto?,
    val part: File,
    val target: File,
    val courseId: Long = 0L,
    val trackPhoto: TrackPhotoEntity? = null,
    val routineId: Long = 0L,
    /** A lab sheet's photograph: its row already names it, so landing is all it needs. */
    val labCapture: Boolean = false,
    /** Whether this import wrote the template's pending marker, rather than finding an earlier one's. */
    val markerMade: Boolean = false,
) {
    /** Whether [part] has taken [target]'s name: a rollback after that takes the picture back. */
    var landed = false
}

/** Where each kind of picture a backup carries is restored to; null leaves that kind out. */
private class PhotoDirs(
    val progress: File?,
    val medicines: File?,
    val walk: File?,
    val routines: File?,
    val labCaptures: File?,
)

/**
 * What [LocalBackup.export] read inside its transaction for the members it writes after it: the rows
 * that carry pictures, the lab sheets the journal names, and what the export holds.
 */
private class PicturedRows(
    val summary: BackupSummary,
    val trackPhotos: List<TrackPhotoEntity>,
    val medications: List<Medication>,
    val routines: List<Routine>,
    val progressPhotos: List<ProgressPhoto>,
    val labCaptures: Set<String>,
)

/** What a file still being written ends in; an import sweeps the ones a process that died left behind. */
internal const val PART_SUFFIX = ".part"

/**
 * The restored photographs a process that died mid-import left under [PART_SUFFIX], swept at a fresh
 * start. An import sweeps the folders it writes to as it begins, and nothing else would: a part is a
 * picture no row names and no screen shows, as large as the photographs the file carried, and it
 * would stay until a next import that may never come. Not while an import is running, whose parts are
 * waiting for their names — the process outlives the screen that began it — and only an hour-old
 * one, as the other sweeps of a fresh start keep.
 */
internal fun sweepRestoreParts(context: Context, now: Long = System.currentTimeMillis()) {
    if (backupImportRunning.value) return
    listOf(
        progressPhotoDir(context),
        medicinePhotoDir(context),
        walkPhotoDir(context),
        routinePhotoDir(context),
        labCaptureDir(context),
    ).forEach { dir ->
        dir.listFiles { file ->
            file.name.endsWith(PART_SUFFIX) && file.lastModified() < now - IN_FLIGHT_STALE_MS
        }?.forEach(File::delete)
    }
}

/**
 * The parked photographs take their names, and only then do the rows name them: a progress or a
 * walk photograph's row is written, a course is given its picture. None ever names a file that is
 * not there. The import's last step inside its transaction, so the commit that follows makes the
 * rows and the pictures one: a process that dies after it finds both, and one that dies before it
 * leaves pictures no row names rather than rows naming none. Answers how many could not take their
 * name — a full disk, a folder gone — so that the summary can say so rather than let the picture
 * vanish without a word.
 */
private suspend fun restoreStagedPhotos(dao: StepsDao, staged: List<StagedPhoto>): Int {
    var lost = 0
    staged.forEach { photo ->
        // Never over a file already there: a rename would take it, and a rollback after it delete it.
        val named = !photo.target.exists() && photo.part.renameTo(photo.target)
        photo.landed = named
        if (!named) photo.part.delete()
        when {
            !named -> lost += 1
            photo.labCapture -> Unit
            photo.row != null -> dao.saveProgressPhoto(photo.row)
            photo.trackPhoto != null -> dao.saveTrackPhoto(photo.trackPhoto)
            photo.routineId != 0L -> completeRoutinePhoto(dao, photo)
            else -> dao.setMedicationPhoto(photo.courseId, photo.target.name)
        }
    }
    return lost
}

private suspend fun completeRoutinePhoto(dao: StepsDao, photo: StagedPhoto) {
    dao.setRoutinePhoto(photo.routineId, photo.target.name)
}

/** The pending markers of the templates whose pictures landed, taken down once the rows naming them committed. */
private fun clearLandedRoutineMarkers(staged: List<StagedPhoto>) {
    staged.filter { it.routineId != 0L && it.landed }.forEach { photo ->
        photo.target.parentFile?.let { pendingRoutinePhotoMarker(it, photo.routineId).delete() }
    }
}

internal fun pendingRoutinePhotoMarker(dir: File, routineId: Long): File =
    File(dir, ".routine-$routineId.pending")

private fun ProgressPhoto.toJson(jpeg: String) = JSONObject()
    .put("day", day)
    .put("takenAt", takenAt)
    .put("file", file)
    .put("jpeg", jpeg)

/**
 * A fresh row: the id belongs to the install that wrote the file, the day and the moment do not —
 * and neither does the file name. It is derived from the moment, never read from the file: a
 * backup is something somebody else may have written, and `../databases/steps.db` is a name too.
 */
private fun JSONObject.toProgressPhoto(): ProgressPhoto {
    val takenAt = getLong("takenAt")
    return ProgressPhoto(day = isoDay("day"), takenAt = takenAt, file = progressPhotoName(takenAt))
}

/** The one table with no natural bound: a page at a time, so a long history stays exportable. */
private suspend fun Writer.writeTrackPoints(dao: StepsDao) {
    write(",\"trackPoints\":[")
    var written = 0
    var afterId = -1L
    while (true) {
        val page = dao.trackPointPageAfter(afterId, TRACK_POINT_PAGE)
        if (page.isEmpty()) break
        page.forEach { point ->
            if (written > 0) write(",")
            write(point.toJson().toString())
            written += 1
            afterId = point.id
        }
    }
    write("]")
}

private fun UserProfile.toJson() = JSONObject()
    .put("sex", sex)
    .put("weightKg", weightKg.finiteOrZero())
    .put("heightCm", heightCm)
    .put("birthDate", birthDate)
    .put("unitSystem", unitSystem)
    .put("activityLevel", activityLevel)
    .put("dailyStepGoal", dailyStepGoal)
    .put("automaticSleepDetection", automaticSleepDetection)
    .put("energyGoal", energyGoal)
    .put("allergies", allergies)
    .put("remindersEnabled", remindersEnabled)

private fun JSONObject.toProfile() = UserProfile(
    sex = getString("sex"),
    weightKg = requiredDouble("weightKg"),
    heightCm = getInt("heightCm"),
    birthDate = birthDateOf(),
    unitSystem = optString("unitSystem", "METRIC"),
    activityLevel = optString("activityLevel", "MODERATE"),
    dailyStepGoal = optLong("dailyStepGoal", 8_000),
    automaticSleepDetection = optBoolean("automaticSleepDetection", false),
    // opt*, not get*: a backup written before these two were carried is still readable, and falls
    // back to the same defaults UserProfile declares. Without the pair, exporting and re-importing
    // would reset a LOSE/GAIN goal to MAINTAIN and switch reminders back on.
    energyGoal = optString("energyGoal", "MAINTAIN"),
    remindersEnabled = optBoolean("remindersEnabled", true),
    // Same reasoning, and one more: an older backup carries no answer, and "never asked" is
    // exactly what an empty column means. Restoring it as "none known" would be inventing one.
    allergies = optString("allergies", ""),
)

/**
 * The profile, refused where a figure is not one a person has. A restore replaces the profile
 * outright and every formula reads it, so a weight of nought or a height of three metres out of a
 * hand-edited file would stand in for the person's own until they noticed. The bounds are the ones the
 * editor and every reading of a body measurement keep ([PLAUSIBLE_KG], 50 to 250 cm), and a step
 * goal has to be one at all.
 */
internal fun UserProfile.plausible(): UserProfile = also {
    require(weightKg in PLAUSIBLE_KG) { "weightKg $weightKg" }
    require(heightCm in 50..250) { "heightCm $heightCm" }
    require(dailyStepGoal > 0) { "dailyStepGoal $dailyStepGoal" }
}

/**
 * The birth date out of an exported profile, from either spelling.
 *
 * Backups written before the age screen carry a year and no day. They are completed the way the
 * database migration completes one — the last day of that year — which can only hold an age-gated
 * feature back for a few months, never hand one over early. A backup carrying neither comes back
 * blank, and blank is an age of nought: the gates close rather than guess.
 */
private fun JSONObject.birthDateOf(): String = optString("birthDate").ifEmpty {
    optInt("birthYear").takeIf { it > 0 }?.let { LocalDate.of(it, 12, 31).toString() }.orEmpty()
}

private fun AppOpenDay.toJson() = JSONObject().put("day", day)
private fun JSONObject.toAppOpenDay() = AppOpenDay(isoDay("day"))

/**
 * Whether a count of steps out of a file is one a day can hold. Every merge keeps the larger figure,
 * so one out of a hand-edited or damaged file would stand for good, no later import able to lower it:
 * such a row stays out.
 */
internal fun plausibleSteps(steps: Long): Boolean = steps in 0L..MAX_IMPORTED_DAY_STEPS

/** Far past any day a person walks, and far short of what wraps a sum of a year of them. */
private const val MAX_IMPORTED_DAY_STEPS = 1_000_000L

private const val LAST_HOUR = 23

/**
 * An hour out of a file as the day's hour it names, or -1, which nothing takes: read whole before it
 * is narrowed — an Int out of 4294967305 is 9 — and whole in the first place, 9.75 being no hour.
 */
private fun wholeHourOf(value: Any?): Int {
    val number = (value as? Number)?.toDouble() ?: return -1
    return if (number % 1.0 == 0.0 && number in 0.0..LAST_HOUR.toDouble()) number.toInt() else -1
}

/** Far past any hour a person walks: an hour out of a file past it stays out. */
private const val MAX_IMPORTED_HOUR_STEPS = 20_000L

private fun DaySteps.toJson() = JSONObject().put("day", day).put("steps", steps)
private fun JSONObject.toDay() = DaySteps(isoDay("day"), getLong("steps"))

private fun ExternalDaySteps.toJson() = JSONObject().put("day", day).put("steps", steps)
private fun JSONObject.toExternalDay() = ExternalDaySteps(isoDay("day"), getLong("steps"))

private fun ExternalOriginDaySteps.toJson() = JSONObject()
    .put("packageName", packageName)
    .put("day", day)
    .put("steps", steps)

private fun JSONObject.toExternalOriginDay() = ExternalOriginDaySteps(
    packageName = getString("packageName"),
    day = isoDay("day"),
    steps = getLong("steps"),
)

private fun DirectBleDaySteps.toJson() = JSONObject()
    .put("sourceId", sourceId)
    .put("day", day)
    .put("steps", steps)
    .put("sourceLabel", sourceLabel)
    .put("updatedAt", updatedAt)

private fun JSONObject.toDirectBleDay() = DirectBleDaySteps(
    sourceId = getString("sourceId"),
    day = isoDay("day"),
    steps = getLong("steps"),
    sourceLabel = nullableString("sourceLabel"),
    updatedAt = optLong("updatedAt", 0),
)

private fun JournalEntry.toJson() = JSONObject()
    .put("id", id)
    .put("day", day)
    .put("occurredAt", occurredAt)
    .put("kind", kind)
    .put("title", title)
    .put("subtitle", subtitle)
    .put("calories", calories.finiteOrZero())
    .put("proteinG", proteinG.finiteOrZero())
    .put("fatG", fatG.finiteOrZero())
    .put("carbsG", carbsG.finiteOrZero())
    .put("servingG", servingG.finiteOrZero())
    .put("fiberG", fiberG.finiteOrNull())
    .put("sugarG", sugarG.finiteOrNull())
    .put("saturatedFatG", saturatedFatG.finiteOrNull())
    .put("sodiumMg", sodiumMg.finiteOrNull())
    .put("cholesterolMg", cholesterolMg.finiteOrNull())
    .put("enteredPer100g", enteredPer100g)
    .put("activityCode", activityCode)
    .put("met", met.finiteOrNull())
    .put("durationMinutes", durationMinutes.finiteOrNull())
    .put("sets", sets)
    .put("reps", reps)
    .put("loadKg", loadKg.finiteOrNull())
    .put("measurementWeightKg", measurementWeightKg.finiteOrNull())
    .put("measurementHeightCm", measurementHeightCm)
    .put("measurementHeartRateBpm", measurementHeartRateBpm)
    .put("sleepStartAt", sleepStartAt)
    .put("sleepEndAt", sleepEndAt)
    .put("measurementSource", measurementSource)
    .put("measurementPayloadJson", measurementPayloadJson)
    .put("moodScore", moodScore)
    .put("energyScore", energyScore)
    .put("breathCycles", breathCycles)
    .put("bodyFatPercent", bodyFatPercent.finiteOrNull())
    .put("healthConnectRecordKey", healthConnectRecordKey)
    .put("caffeineMg", caffeineMg.finiteOrNull())
    .put("foodSource", foodSource)
    .put("note", note)
    .put("editedAt", editedAt)
    .put("zoneOffsetSeconds", zoneOffsetSeconds)

internal fun JSONObject.toJournal() = JournalEntry(
    id = getLong("id"),
    day = getString("day"),
    occurredAt = getLong("occurredAt"),
    kind = getString("kind"),
    title = getString("title"),
    subtitle = optString("subtitle", ""),
    calories = requiredDouble("calories"),
    proteinG = optFinite("proteinG"),
    fatG = optFinite("fatG"),
    carbsG = optFinite("carbsG"),
    servingG = optFinite("servingG"),
    fiberG = nullableDouble("fiberG"),
    saturatedFatG = nullableDouble("saturatedFatG"),
    sugarG = nullableDouble("sugarG"),
    sodiumMg = nullableDouble("sodiumMg"),
    cholesterolMg = nullableDouble("cholesterolMg"),
    enteredPer100g = optBoolean("enteredPer100g", false),
    activityCode = nullableString("activityCode"),
    met = nullableDouble("met"),
    durationMinutes = nullableDouble("durationMinutes"),
    sets = nullableInt("sets"),
    reps = nullableInt("reps"),
    loadKg = nullableDouble("loadKg"),
    measurementWeightKg = nullableDouble("measurementWeightKg"),
    measurementHeightCm = nullableInt("measurementHeightCm"),
    measurementHeartRateBpm = nullableInt("measurementHeartRateBpm"),
    sleepStartAt = nullableLong("sleepStartAt"),
    sleepEndAt = nullableLong("sleepEndAt"),
    measurementSource = nullableString("measurementSource"),
    measurementPayloadJson = nullableString("measurementPayloadJson"),
    moodScore = nullableInt("moodScore"),
    energyScore = nullableInt("energyScore"),
    breathCycles = nullableInt("breathCycles"),
    bodyFatPercent = nullableDouble("bodyFatPercent"),
    healthConnectRecordKey = nullableString("healthConnectRecordKey"),
    caffeineMg = nullableDouble("caffeineMg"),
    foodSource = nullableString("foodSource"),
    note = optString("note", ""),
    editedAt = nullableLong("editedAt"),
    // An offset no clock keeps is a damaged cell, and the export would throw on it at every exchange.
    zoneOffsetSeconds = nullableInt("zoneOffsetSeconds")?.takeIf { it in -MAX_OFFSET_SECONDS..MAX_OFFSET_SECONDS },
)

/** The last backup schema whose journal notes carried the Health Connect key ([withKeyTakenFromNote]). */
private const val NOTE_KEY_SCHEMA = 6

/** This row as a file of [schema] meant it: the key taken out of the note only where such files kept it there. */
private fun JournalEntry.keyFromNoteUpTo(schema: Int): JournalEntry =
    if (schema <= NOTE_KEY_SCHEMA) withKeyTakenFromNote() else this

/** Eighteen hours, the furthest from UTC an offset can be ([java.time.ZoneOffset]). */
private const val MAX_OFFSET_SECONDS = 18 * 60 * 60

/**
 * A row as a file of schema 6 or earlier carried it, brought to where the migration to schema 26
 * left the same row in the database.
 *
 * Those files kept the Health Connect key inside the note. Taking it from there keeps a restore of
 * an older file matching the same records it matched on the install that wrote it; left in the note
 * as well, the key would show in the editor as "Health Connect:com.x:uuid" where the
 * migration leaves an empty field. The note is given back on the migration's terms: a key is a
 * package and a record id, and neither can hold a space, so a note carrying one past the prefix is
 * something somebody typed and stays.
 */
internal fun JournalEntry.withKeyTakenFromNote(): JournalEntry {
    if (healthConnectRecordKey != null || !note.startsWith(HEALTH_IMPORT_MARKER_PREFIX)) return this
    val typed = ' ' in note.substring(HEALTH_IMPORT_MARKER_PREFIX.length)
    return copy(healthConnectRecordKey = note, note = if (typed) note else "")
}

// The attachments travel as the URIs they were granted as, which name the same files only on the
// phone that granted them — and that is the phone a restore of its own backup lands on.
internal fun Medication.toJson() = JSONObject()
    .put("id", id)
    .put("name", name)
    .put("dose", dose)
    .put("schedule", schedule)
    .put("times", times)
    .put("foodRelation", foodRelation)
    .put("startDay", startDay)
    .put("endDay", endDay)
    .put("note", note)
    .put("attachments", attachments)
    .put("contents", contents)
    .put("createdAt", createdAt)
    .put("photo", photo)

/**
 * A course's or a template's photograph itself beside its name, as a progress picture travels: the
 * name means nothing on another phone. A row whose file has gone is written without bytes, and
 * comes back without a picture rather than with a name pointing at nothing.
 */
private fun photoFile(photo: String, dir: File?): File? =
    dir?.takeIf { isMedicinePhotoName(photo) }?.let { File(it, photo) }?.takeIf(File::isFile)

/**
 * A photograph's name is believed only in the shape this app writes it, digits and `.jpg`: a backup
 * is something somebody else may have written, and `../databases/steps.db` is a name too.
 */
internal fun JSONObject.toMedication() = Medication(
    id = getLong("id"),
    name = getString("name"),
    dose = optString("dose", ""),
    schedule = optString("schedule", MedSchedule.CLOCK.name),
    times = optString("times", ""),
    foodRelation = optString("foodRelation", MedFood.ANY.name),
    startDay = isoDay("startDay"),
    endDay = nullableString("endDay")?.let { LocalDate.parse(it).toString() },
    note = optString("note", ""),
    attachments = optString("attachments", ""),
    contents = optString("contents", ""),
    createdAt = optLong("createdAt", 0),
    photo = optString("photo", "").takeIf(::isMedicinePhotoName).orEmpty(),
)

internal fun Appointment.toJson() = JSONObject()
    .put("id", id)
    .put("specialty", specialty)
    .put("doctor", doctor)
    .put("place", place)
    .put("atMs", atMs)
    .put("note", note)
    .put("remindDaysBefore", remindDaysBefore)
    .put("doneAt", doneAt)
    .put("remindedAt", remindedAt)
    .put("attachments", attachments)

internal fun JSONObject.toAppointment() = Appointment(
    id = getLong("id"),
    specialty = optString("specialty", VISIT_SPECIALTY_OTHER),
    doctor = optString("doctor", ""),
    place = optString("place", ""),
    atMs = getLong("atMs"),
    note = optString("note", ""),
    remindDaysBefore = optInt("remindDaysBefore", 1),
    doneAt = nullableLong("doneAt"),
    remindedAt = nullableLong("remindedAt"),
    attachments = optString("attachments", ""),
)

private fun Routine.toJson() = JSONObject()
    .put("id", id)
    .put("name", name)
    .put("createdAt", createdAt)
    .put("description", description)
    .put("photo", photo)
    .put("days", days)

/** A picture's name is believed only in the shape this app writes it, as a course's is. */
private fun JSONObject.toRoutine() = Routine(
    id = getLong("id"),
    name = getString("name"),
    createdAt = getLong("createdAt"),
    description = optString("description", ""),
    photo = optString("photo", "").takeIf(::isMedicinePhotoName).orEmpty(),
    days = optInt("days", 0) and ALL_ROUTINE_DAYS,
)

internal fun RoutineExercise.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("routineId", routineId)
    .put("position", position)
    .put("activityCode", activityCode)
    .put("durationMinutes", durationMinutes.finiteOrZero())
    .put("sets", sets)
    .put("reps", reps)
    .put("loadKg", loadKg.finiteOrNull())
    .put("superset", superset)
    .put("restSeconds", restSeconds)
    .put("setsJson", setsJson)

internal fun JSONObject.toRoutineExercise() = RoutineExercise(
    id = getLong("id"),
    routineId = getLong("routineId"),
    position = getInt("position"),
    activityCode = getString("activityCode"),
    durationMinutes = requiredDouble("durationMinutes"),
    sets = nullableInt("sets"),
    reps = nullableInt("reps"),
    loadKg = nullableDouble("loadKg"),
    superset = nullableInt("superset"),
    restSeconds = optInt("restSeconds", 0).coerceAtLeast(0),
    setsJson = optString("setsJson", ""),
)

private fun HourSteps.toJson() = JSONObject()
    .put("day", day)
    .put("hour", hour)
    .put("steps", steps)

private fun JSONObject.toHourSteps() = HourSteps(
    day = isoDay("day"),
    // Read whole before it is narrowed: an Int taken from 4294967305 is 9, and would pass for an hour.
    hour = wholeHourOf(opt("hour")),
    steps = getLong("steps"),
)

private fun BarometerDay.toJson() = JSONObject()
    .put("day", day)
    .put("ascentM", ascentM.finiteOrZero())
    .put("pressureSumHpa", pressureSumHpa.finiteOrZero())
    .put("pressureSamples", pressureSamples)

private fun JSONObject.toBarometerDay() = BarometerDay(
    day = isoDay("day"),
    ascentM = optFinite("ascentM"),
    pressureSumHpa = optFinite("pressureSumHpa"),
    pressureSamples = optLong("pressureSamples", 0),
)

private fun JournalTombstone.toJson() = JSONObject()
    .put("recordKey", recordKey)
    .put("deletedAt", deletedAt)

private fun JSONObject.toJournalTombstone() = JournalTombstone(
    recordKey = getString("recordKey"),
    deletedAt = getLong("deletedAt"),
)

private fun SavedDish.toJson() = JSONObject()
    .put("key", key)
    .put("name", name)
    .put("items", items)
    .put("createdAt", createdAt)

private fun JSONObject.toSavedDish() = SavedDish(
    key = getString("key"),
    name = getString("name"),
    items = optString("items"),
    createdAt = getLong("createdAt"),
)

private fun MedicalHistoryRow.toJson() = JSONObject()
    .put("key", key)
    .put("kind", kind)
    .put("title", title)
    .put("detail", detail)
    .put("startDay", startDay)
    .put("endDay", endDay)
    .put("note", note)
    .put("updatedAt", updatedAt)
    .put("answeredAt", answeredAt)

private fun JSONObject.toMedicalHistoryRow() = MedicalHistoryRow(
    key = getString("key"),
    kind = getString("kind"),
    title = getString("title"),
    detail = optString("detail"),
    startDay = optString("startDay"),
    endDay = optString("endDay"),
    note = optString("note"),
    updatedAt = getLong("updatedAt"),
    // A file from before the answer had a moment of its own: the last save is the only one it states.
    answeredAt = optLong("answeredAt", getLong("updatedAt")),
)

internal fun ChatRow.toJson() = JSONObject()
    .put("key", key)
    .put("day", day)
    .put("startedAt", startedAt)
    .put("updatedAt", updatedAt)
    .put("payload", payload)

internal fun JSONObject.toChatRow() = ChatRow(
    key = getString("key"),
    day = isoDay("day"),
    startedAt = getLong("startedAt"),
    updatedAt = optLong("updatedAt", getLong("startedAt")),
    payload = getString("payload"),
)

private fun FavoriteFood.toJson() = JSONObject()
    .put("key", key)
    .put("title", title)
    .put("subtitle", subtitle)
    .put("servingG", servingG.finiteOrZero())
    .put("calories", calories.finiteOrZero())
    .put("proteinG", proteinG.finiteOrZero())
    .put("fatG", fatG.finiteOrZero())
    .put("carbsG", carbsG.finiteOrZero())
    .put("fiberG", fiberG.finiteOrNull())
    .put("sugarG", sugarG.finiteOrNull())
    .put("saturatedFatG", saturatedFatG.finiteOrNull())
    .put("sodiumMg", sodiumMg.finiteOrNull())
    .put("cholesterolMg", cholesterolMg.finiteOrNull())
    .put("caffeineMg", caffeineMg.finiteOrNull())
    .put("foodSource", foodSource)
    .put("createdAt", createdAt)

private fun JSONObject.toFavoriteFood() = FavoriteFood(
    key = getString("key"),
    title = getString("title"),
    subtitle = optString("subtitle"),
    servingG = optFinite("servingG"),
    calories = optFinite("calories"),
    proteinG = optFinite("proteinG"),
    fatG = optFinite("fatG"),
    carbsG = optFinite("carbsG"),
    fiberG = nullableDouble("fiberG"),
    sugarG = nullableDouble("sugarG"),
    saturatedFatG = nullableDouble("saturatedFatG"),
    sodiumMg = nullableDouble("sodiumMg"),
    cholesterolMg = nullableDouble("cholesterolMg"),
    caffeineMg = nullableDouble("caffeineMg"),
    foodSource = nullableString("foodSource"),
    createdAt = getLong("createdAt"),
)

/**
 * A measurement that will not render, read as the nothing it says.
 *
 * JSONObject refuses a non-finite double outright, the export renders inside the database's own
 * transaction, and [exportSpooled] deletes the document behind a failure — so one such column ends
 * every backup this phone writes, on this run and on every later one, naming no row and offering no
 * way past it. SQLite keeps no NaN, but a quoted `1e999` or `Infinity` in a hand-edited or
 * third-party file reads out of `optDouble` as an infinity and is stored as one, which is why the
 * reader guards as well: the writer rescues a route already holding one, the reader is what stops
 * one arriving. Every table's reader takes its numbers through [optFinite], [requiredDouble],
 * [nullableDouble] or [nullableFloat] for that: one such figure in a journal row would end the
 * backups as surely as one in a route.
 */
private fun Double.finiteOrZero(): Double = takeIf { it.isFinite() } ?: 0.0

/** The same rescue for a reading that may be absent: one that will not render is read as absent. */
private fun Number?.finiteOrNull(): Double? = this?.toDouble()?.takeIf { it.isFinite() }

/**
 * A route still being recorded leaves the file closed at the moment of export. The row is open in
 * this database because this phone is writing it; on the phone that restores the file nothing is,
 * and an open row there is a recording the service resumes on its next start — location and all —
 * into a route that ended somewhere else.
 */
internal fun TrackEntity.toJson(exportedAt: Long = System.currentTimeMillis()) = JSONObject()
    .put("id", id)
    .put("startedAt", startedAt)
    .put("endedAt", endedAt ?: pausedAt ?: exportedAt)
    .put("distanceMeters", distanceMeters.finiteOrZero())
    .put("points", points)
    .put("walkingDistanceMeters", walkingDistanceMeters.finiteOrZero())
    .put("runningDistanceMeters", runningDistanceMeters.finiteOrZero())
    .put("vehicleDistanceMeters", vehicleDistanceMeters.finiteOrZero())
    .put("stoppedMillis", stoppedMillis)
    .put("elevationGainM", elevationGainM.finiteOrZero())
    .put("elevationLossM", elevationLossM.finiteOrZero())
    .put("maxSpeedMps", maxSpeedMps.finiteOrZero())
    .put("name", name)
    // Written closed, as endedAt is: a route that stands paused ended there ([StepsDao.endTrack]), so
    // it never arrives on another phone both ended and paused.
    .put("pausedAt", JSONObject.NULL)
    .put("pausedMillis", pausedMillis)
    .put("zoneOffsetSeconds", zoneOffsetSeconds)

/** This route ended, where it says nothing of an end at its start, and its pause let go. */
private fun TrackEntity.closed(): TrackEntity = copy(endedAt = endedAt ?: startedAt, pausedAt = null)

private fun JSONObject.toTrack() = TrackEntity(
    id = getLong("id"),
    startedAt = getLong("startedAt"),
    endedAt = nullableLong("endedAt"),
    distanceMeters = optFinite("distanceMeters"),
    points = optInt("points", 0),
    walkingDistanceMeters = optFinite("walkingDistanceMeters"),
    runningDistanceMeters = optFinite("runningDistanceMeters"),
    vehicleDistanceMeters = optFinite("vehicleDistanceMeters"),
    stoppedMillis = optLong("stoppedMillis", 0),
    elevationGainM = optFinite("elevationGainM"),
    elevationLossM = optFinite("elevationLossM"),
    maxSpeedMps = optFinite("maxSpeedMps"),
    name = optString("name", ""),
    pausedAt = nullableLong("pausedAt"),
    pausedMillis = optLong("pausedMillis", 0),
    zoneOffsetSeconds = nullableInt("zoneOffsetSeconds")?.takeIf { it in -MAX_OFFSET_SECONDS..MAX_OFFSET_SECONDS },
)

private fun TrackPointEntity.toJson() = JSONObject()
    .put("id", id)
    .put("trackId", trackId)
    .put("timestamp", timestamp)
    .put("elapsedRealtimeNanos", elapsedRealtimeNanos)
    .put("lat", lat.finiteOrZero())
    .put("lon", lon.finiteOrZero())
    .put("correctedLat", correctedLat.finiteOrNull())
    .put("correctedLon", correctedLon.finiteOrNull())
    .put("altitudeM", altitudeM.finiteOrNull())
    .put("verticalAccuracyM", verticalAccuracyM.finiteOrNull())
    .put("accuracyM", accuracyM.finiteOrNull())
    .put("speedMps", speedMps.finiteOrNull())
    .put("speedAccuracyMps", speedAccuracyMps.finiteOrNull())
    .put("pressureHpa", pressureHpa.finiteOrNull())
    .put("barometricAltitudeM", barometricAltitudeM.finiteOrNull())
    .put("ambientTemperatureC", ambientTemperatureC.finiteOrNull())
    .put("movementType", movementType)
    .put("cadenceHz", cadenceHz.toDouble().finiteOrZero())
    .put("motionStd", motionStd.toDouble().finiteOrZero())
    .put("environmentSpike", environmentSpike)
    .put("provider", provider)
    .put("accepted", accepted)
    .put("filterReason", filterReason)
    .put("altitudeMsl", altitudeMsl)
    .put("segmentStart", segmentStart)

private fun JSONObject.toTrackPoint() = TrackPointEntity(
    id = getLong("id"),
    trackId = getLong("trackId"),
    timestamp = getLong("timestamp"),
    elapsedRealtimeNanos = optLong("elapsedRealtimeNanos", 0),
    lat = requiredDouble("lat"),
    lon = requiredDouble("lon"),
    correctedLat = nullableDouble("correctedLat"),
    correctedLon = nullableDouble("correctedLon"),
    altitudeM = nullableDouble("altitudeM"),
    verticalAccuracyM = nullableFloat("verticalAccuracyM"),
    accuracyM = nullableFloat("accuracyM"),
    speedMps = nullableFloat("speedMps"),
    speedAccuracyMps = nullableFloat("speedAccuracyMps"),
    pressureHpa = nullableFloat("pressureHpa"),
    barometricAltitudeM = nullableFloat("barometricAltitudeM"),
    ambientTemperatureC = nullableFloat("ambientTemperatureC"),
    movementType = optString("movementType", RouteMovement.UNKNOWN.name),
    cadenceHz = nullableFloat("cadenceHz") ?: 0f,
    motionStd = nullableFloat("motionStd") ?: 0f,
    environmentSpike = optBoolean("environmentSpike", false),
    provider = getString("provider"),
    accepted = getBoolean("accepted"),
    filterReason = optString("filterReason", ""),
    altitudeMsl = optBoolean("altitudeMsl", false),
    segmentStart = optBoolean("segmentStart", false),
)

/**
 * Every column but the id, and the picture itself beside its name. A reading the phone could not
 * give is left out, which reads back as the null it was; so is one that will not render, for the
 * reason [finiteOrZero] gives — and a zero here would be a bearing due north, not an absence.
 */
internal fun TrackPhotoEntity.toJson(jpeg: String) = JSONObject()
    .put("trackId", trackId)
    .put("takenAt", takenAt)
    .put("file", file)
    .put("lat", lat.finiteOrNull())
    .put("lon", lon.finiteOrNull())
    .put("altitudeM", altitudeM.finiteOrNull())
    .put("accuracyM", accuracyM.finiteOrNull())
    .put("bearingDeg", bearingDeg.finiteOrNull())
    .put("bearingAccuracyDeg", bearingAccuracyDeg.finiteOrNull())
    .put("pitchDeg", pitchDeg.finiteOrNull())
    .put("rollDeg", rollDeg.finiteOrNull())
    .put("jpeg", jpeg)

/**
 * A fresh row, as a progress photograph's is: the id belongs to the install that wrote the file, and
 * so does the route's, which the importer replaces with the one this phone holds it under. The name
 * is derived from the moment, never read from the file — `../databases/steps.db` is a name too.
 */
internal fun JSONObject.toTrackPhoto(): TrackPhotoEntity {
    val takenAt = getLong("takenAt")
    return TrackPhotoEntity(
        trackId = getLong("trackId"),
        takenAt = takenAt,
        file = progressPhotoName(takenAt),
        lat = nullableDouble("lat"),
        lon = nullableDouble("lon"),
        altitudeM = nullableDouble("altitudeM"),
        accuracyM = nullableFloat("accuracyM"),
        bearingDeg = nullableFloat("bearingDeg"),
        bearingAccuracyDeg = nullableFloat("bearingAccuracyDeg"),
        pitchDeg = nullableFloat("pitchDeg"),
        rollDeg = nullableFloat("rollDeg"),
    )
}

private fun <T> JsonReader.nextObjects(transform: (JSONObject) -> T): List<T> {
    val rows = mutableListOf<T>()
    beginArray()
    while (hasNext()) rows += transform(nextObject())
    endArray()
    return rows
}

private fun JsonReader.nextStrings(): List<String> {
    val rows = mutableListOf<String>()
    beginArray()
    while (hasNext()) rows += nextString()
    endArray()
    return rows
}

private fun <T> JsonReader.nextNullableObject(transform: (JSONObject) -> T): T? =
    if (peek() == JsonToken.NULL) {
        nextNull()
        null
    } else {
        transform(nextObject())
    }

private fun JsonReader.nextObject(): JSONObject {
    val value = JSONObject()
    beginObject()
    while (hasNext()) value.put(nextName(), nextJsonValue())
    endObject()
    return value
}

private fun JsonReader.nextJsonValue(): Any = when (peek()) {
    JsonToken.BEGIN_OBJECT -> nextObject()

    JsonToken.BEGIN_ARRAY -> {
        val value = JSONArray()
        beginArray()
        while (hasNext()) value.put(nextJsonValue())
        endArray()
        value
    }

    JsonToken.STRING -> nextString()

    JsonToken.NUMBER -> nextString().let { it.toLongOrNull() ?: it.toDouble() }

    JsonToken.BOOLEAN -> nextBoolean()

    JsonToken.NULL -> {
        nextNull()
        JSONObject.NULL
    }

    else -> throw IllegalArgumentException("Unexpected JSON token ${peek()}")
}

private fun JSONObject.nullableString(name: String): String? =
    if (isNull(name)) null else getString(name)

/**
 * A day as every table keys its days, `2026-09-05`. One that does not read as a day refuses the file,
 * as a missing column does, and [importFailureRes] calls it damaged: stored as it stood, it would be
 * a row no page can place and nothing can delete, and a screen that took its day at its word would fall over.
 * The journal's rows are sorted out apart and counted ([withReadableDays]).
 */
private fun JSONObject.isoDay(name: String): String = LocalDate.parse(getString(name)).toString()

/**
 * A number the row cannot do without. One that is not finite is refused as a missing one is, and the
 * file with it, for the reason [finiteOrZero] gives: a zero in its place would be a meal of no
 * energy, or a fix in the Gulf of Guinea.
 */
private fun JSONObject.requiredDouble(name: String): Double =
    getDouble(name).also { require(it.isFinite()) { "$name is not a finite number" } }

/** A number that reads as nought when the file has none, and when what it has is not finite. */
private fun JSONObject.optFinite(name: String): Double = optDouble(name, 0.0).finiteOrZero()

/** A number that may be absent; one that is not finite is read as absent ([finiteOrZero]). */
private fun JSONObject.nullableDouble(name: String): Double? =
    if (isNull(name)) null else getDouble(name).takeIf { it.isFinite() }

/** The same for a column kept as a float, which a number too large for one would reach as an infinity. */
private fun JSONObject.nullableFloat(name: String): Float? =
    nullableDouble(name)?.toFloat()?.takeIf { it.isFinite() }

private fun JSONObject.nullableInt(name: String): Int? =
    if (isNull(name)) null else getInt(name)

private fun JSONObject.nullableLong(name: String): Long? =
    if (isNull(name)) null else getLong(name)

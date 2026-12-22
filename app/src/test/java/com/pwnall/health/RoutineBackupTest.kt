package com.pwnall.health

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/**
 * Workout templates and the dates they are planned for through a backup, onto another phone and back
 * onto the one that wrote it: a template deleted on purpose stays deleted with its plans, and one
 * renamed since keeps one plan on a date.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class RoutineBackupTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var phone: StepsDb
    private lateinit var other: StepsDb
    private val ahead = LocalDate.now().plusDays(3)
    private val squat = RoutineExercise(routineId = 0, position = 0, activityCode = "SQUATS", durationMinutes = 10.0)

    @Before
    fun open() {
        phone = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
        other = Room.inMemoryDatabaseBuilder(context, StepsDb::class.java).build()
    }

    @After
    fun close() {
        phone.close()
        other.close()
    }

    /** "Legs" and "Arms", each planned for [ahead], on [phone]. */
    private suspend fun planTwo() = listOf("Legs" to 7L, "Arms" to 8L).forEach { (name, made) ->
        val id = phone.dao().insertRoutine(Routine(name = name, createdAt = made))
        phone.dao().insertRoutineExercise(squat.copy(routineId = id))
        val rows = phone.dao().routineExercises(id)
        phone.dao().saveJournalEntry(planEntry(phone.template(name), rows, ahead))
    }

    private suspend fun StepsDb.template(name: String) = dao().allRoutinesNow().single { it.name == name }

    private suspend fun StepsDb.export(install: String): ByteArray =
        ByteArrayOutputStream().also { LocalBackup.export(this, it, null, null, null, install) }.toByteArray()

    private suspend fun StepsDb.restore(bytes: ByteArray, install: String) =
        LocalBackup.import(this, bytes.inputStream(), null, null, null, install)

    private suspend fun StepsDb.names() = dao().allRoutinesNow().map { it.name }

    private suspend fun StepsDb.plans() =
        dao().journalAround(KIND_PLAN, Long.MIN_VALUE, Long.MAX_VALUE).map { it.day to it.title }

    @Test
    fun aTemplateDeletedHereStaysDeletedWithItsPlans() = runBlocking {
        planTwo()
        val old = phone.export(PHONE)
        phone.deleteRoutineWithPlans(context, phone.template("Legs"))

        phone.restore(old, PHONE)

        assertEquals(listOf("Arms"), phone.names())
        assertEquals(listOf(ahead.toString() to "Arms"), phone.plans())
    }

    /** The deletion reaches the next phone in the newer file, and holds the older one's copy out there too. */
    @Test
    fun aDeletionTravelsToAnotherPhone() = runBlocking {
        planTwo()
        val old = phone.export(PHONE)
        phone.deleteRoutineWithPlans(context, phone.template("Legs"))
        other.restore(phone.export(PHONE), OTHER)

        val summary = other.restore(old, OTHER)

        assertEquals(listOf("Arms"), other.names())
        assertEquals(listOf(ahead.toString() to "Arms"), other.plans())
        assertEquals(1, summary.heldBack)
        val template = checkNotNull(other.dao().allJournal().single().planRoutineId())
        assertEquals(other.template("Arms").id, template)
    }

    /** A template kept here while another phone deleted it is live, and its tombstone goes. */
    @Test
    fun aTemplateLiveHereDropsAnotherPhonesTombstone() = runBlocking {
        planTwo()
        other.restore(phone.export(PHONE), OTHER)
        phone.deleteRoutineWithPlans(context, phone.template("Legs"))

        other.restore(phone.export(PHONE), OTHER)

        assertEquals(setOf("Legs", "Arms"), other.names().toSet())
        assertTrue(other.dao().tombstoneKeysStartingWith(ROUTINE_TOMBSTONE_PREFIX).isEmpty())
    }

    /** Renamed after the file was made, the template takes its plan's title along; the file's is that plan. */
    @Test
    fun aRenamedTemplateIsNotPlannedTwiceOnADate() = runBlocking {
        planTwo()
        val old = phone.export(PHONE)
        other.restore(old, OTHER)
        val legs = other.template("Legs")
        val blocks = listOf(RoutineBlock(listOf(squat)))
        other.saveRoutine(context, legs.copy(name = "Leg day"), before = "", pendingPhoto = false, blocks = blocks)

        other.restore(old, OTHER)

        assertEquals(setOf("Leg day", "Arms"), other.names().toSet())
        assertEquals(
            setOf(ahead.toString() to "Leg day", ahead.toString() to "Arms"),
            other.plans().toSet(),
        )
        assertEquals(2, other.plans().size)

        // A date planned there since is a plan of the template as it is called here.
        val template = phone.template("Legs")
        val later = ahead.plusDays(3)
        phone.dao().saveJournalEntry(planEntry(template, phone.dao().routineExercises(template.id), later))
        other.restore(phone.export(PHONE), OTHER)
        assertTrue(later.toString() to "Leg day" in other.plans())
    }

    private companion object {
        const val PHONE = "00000000-0000-0000-0000-0000000000aa"
        const val OTHER = "00000000-0000-0000-0000-0000000000bb"
    }
}

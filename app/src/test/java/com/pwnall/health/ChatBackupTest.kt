package com.pwnall.health

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/**
 * What a chat filed and then moved, undid or made again, through two backups of it restored in either order:
 * the newer chat's word on its own record stands, and what the person changed on the record's page does too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ChatBackupTest {
    private val source = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()
    private val target = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StepsDb::class.java).build()

    @After
    fun close() {
        source.close()
        target.close()
    }

    private fun dose(at: Long) = JournalEntry(
        day = DAY,
        occurredAt = at,
        kind = KIND_MED,
        title = "Ibuprofen",
        calories = 0.0,
        measurementPayloadJson = "",
    )

    private suspend fun exported(): ByteArray =
        ByteArrayOutputStream().also { LocalBackup.export(source, it, null, null, null, SOURCE) }.toByteArray()

    private suspend fun StepsDb.restore(bytes: ByteArray) =
        LocalBackup.import(this, bytes.inputStream(), null, null, null, TARGET)

    /** The source as a chat leaves it at [revision]: the records it links to, and the chat itself. */
    private suspend fun chatLeft(topic: Symptom, link: FiledLink, revision: Int, later: FiledLink? = null) {
        val threads = listOfNotNull(link, later).mapIndexed { id, filed ->
            ChatThread(id, SymptomReport(topic, chat = SymptomChat()), filed = listOf(filed))
        }
        val log = ChatLog(threads = threads, next = threads.size, rev = revision)
        source.dao().saveChats(listOf(ChatRow("K", DAY, AT, AT + revision, encodeChatLog(log, pending = false))))
    }

    /** A backup of a dose its chat says was taken at [at], or has undone. */
    private suspend fun doseLeft(at: Long, revision: Int, state: LinkState = LinkState.FILED): ByteArray {
        val dao = source.dao()
        val row = dose(at)
        dao.allJournal().forEach { dao.deleteJournalEntry(it.id) }
        if (state == LinkState.FILED) {
            val _ = dao.saveJournalEntry(row)
        }
        chatLeft(
            Symptom.DOSE,
            FiledLink(KIND_MED, at = at, title = "Ibuprofen", wsig = rowSig(row), state = state),
            revision,
        )
        return exported()
    }

    /** A dose whose time was put right in its chat after a first backup is one dose, at the time put right. */
    @Test
    fun aDoseMovedInItsChatIsOneDose() = runBlocking {
        val eight = doseLeft(AT, 1)
        val nine = doseLeft(AT + 60 * MINUTE, 2)
        val dao = target.dao()
        target.restore(eight)
        val id = dao.allJournal().single().id

        target.restore(nine)
        assertEquals(listOf(id to AT + 60 * MINUTE), dao.allJournal().map { it.id to it.occurredAt })
        target.restore(eight)
        assertEquals(listOf(id to AT + 60 * MINUTE), dao.allJournal().map { it.id to it.occurredAt })

        // Renamed on its page here, it is the person's own, which no file writes over.
        val _ = dao.saveJournalEntry(dao.allJournal().single().copy(title = "Ibuprofen 400"))
        target.restore(nine)
        assertTrue("Ibuprofen 400" in dao.allJournal().map { it.title })
    }

    /** A dose undone in its chat stays undone through the backups made before; one the chat never made comes in. */
    @Test
    fun aDoseUndoneInItsChatStaysUndone() = runBlocking {
        val taken = doseLeft(AT, 1)
        val undone = doseLeft(AT, 2, LinkState.UNDONE)
        val dao = target.dao()
        target.restore(undone)
        assertEquals(emptyList<JournalEntry>(), dao.allJournal())
        target.restore(taken)
        assertEquals(emptyList<JournalEntry>(), dao.allJournal())

        val _ = source.dao().saveJournalEntry(dose(AT + MINUTE))
        target.restore(exported())
        assertEquals(listOf(AT + MINUTE), dao.allJournal().map { it.occurredAt })
    }

    /** A record a later thread of its chat changed is not put back by the backup made before that. */
    @Test
    fun aRecordALaterThreadChangedStaysChanged() = runBlocking {
        val told = dose(AT).copy(kind = KIND_MOOD, title = "Calm")
        val changed = told.copy(title = "Tired")
        val first = FiledLink(KIND_MOOD, at = AT, title = "Calm", wsig = rowSig(told))
        val id = source.dao().saveJournalEntry(told)
        chatLeft(Symptom.MOOD, first, 1)
        val before = exported()
        val _ = source.dao().saveJournalEntry(changed.copy(id = id))
        chatLeft(Symptom.MOOD, first.copy(state = LinkState.SUPERSEDED), 2, first.copy(wsig = rowSig(changed)))
        val dao = target.dao()
        target.restore(exported())
        target.restore(before)
        assertEquals(listOf("Tired"), dao.allJournal().map { it.title })
    }

    /** A course given again in its chat after a first backup is as the chat has it; edited on its page, it stays. */
    @Test
    fun aCourseChangedInItsChatIsChangedByTheNewerBackup() = runBlocking {
        suspend fun courseLeft(times: String, revision: Int): ByteArray {
            val dao = source.dao()
            val course = Medication(
                id = dao.allMedications().singleOrNull()?.id ?: 0,
                name = "Sertraline",
                dose = "50 mg",
                times = times,
                startDay = DAY,
                createdAt = AT,
            )
            dao.saveMedication(course)
            chatLeft(
                Symptom.COURSE,
                FiledLink(LINK_COURSE, at = AT, title = "Sertraline", wsig = courseSig(course)),
                revision,
            )
            return exported()
        }
        val nine = courseLeft("540", 1)
        val ten = courseLeft("600", 2)
        val dao = target.dao()
        target.restore(nine)
        assertEquals(listOf("540"), dao.allMedications().map { it.times })
        target.restore(ten)
        assertEquals(listOf("600"), dao.allMedications().map { it.times })
        target.restore(nine)
        assertEquals(listOf("600"), dao.allMedications().map { it.times })

        dao.saveMedication(dao.allMedications().single().copy(times = "660"))
        target.restore(courseLeft("720", 3))
        assertEquals(listOf("660"), dao.allMedications().map { it.times })
    }

    private companion object {
        const val SOURCE = "chat-backup-source"
        const val TARGET = "chat-backup-target"
        const val DAY = "2026-11-18"
        const val AT = 1_795_000_000_000L
        const val MINUTE = 60_000L
    }
}

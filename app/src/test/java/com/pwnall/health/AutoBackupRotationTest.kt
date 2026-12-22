package com.pwnall.health

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

/**
 * The nightly copy's steps in their order, on a folder kept in a map: which document is written, and
 * what is pruned after it. The provider calls themselves need a phone; what is decided between them
 * does not.
 */
class AutoBackupRotationTest {
    private val today = LocalDate.of(2026, 9, 10)
    private val generation = "00000000-0000-0000-0000-000000000001"
    private val nonce = UUID(0, 0)
    private val next = autoBackupName(today, generation, 20L, nonce)
    private val unfinished = unfinishedAutoBackupName(next)

    /** A folder of the nine days before today, each copy's id its name with an `id:` before it. */
    private val nineDays = (1..9).associate { day ->
        "pwn-health-auto-2026-09-%02d.json".format(day).let { it to "id:$it" }
    }

    /** Every published copy begins so: written under the unfinished name, then given its own. */
    private val published =
        listOf("create new:$unfinished", "export new:$unfinished", "rename new:$unfinished to $next")

    /** What the rotation did to the folder, in the order it did it. */
    private class Folder(val children: Map<String, String>, val renames: Boolean = true) {
        val calls = mutableListOf<String>()

        fun create(name: String): String = "new:$name".also { calls += "create $it" }

        fun rename(document: String, name: String): Boolean {
            calls += "rename $document to $name"
            return renames
        }

        fun delete(id: String) {
            calls += "delete $id"
        }
    }

    private fun Folder.rotate(startedOver: Set<String> = emptySet(), export: (String) -> Unit = {}) = runBlocking {
        rotateAutomaticCopy(
            children,
            next,
            startedOver,
            create = this@rotate::create,
            export = { document ->
                calls += "export $document"
                export(document)
            },
            rename = this@rotate::rename,
            delete = this@rotate::delete,
        )
    }

    @Test
    fun aSecondRunInOneDayReplacesTheOldCopyOnlyAfterSuccess() {
        val old = autoBackupName(today, generation, 10L, nonce)
        val folder = Folder(mapOf(old to "id:today"))
        val failure = runCatching { folder.rotate { throw IOException("disk full") } }.exceptionOrNull()
        assertEquals("disk full", failure?.message)
        assertEquals(published.dropLast(1) + "delete new:$unfinished", folder.calls)

        folder.calls.clear()
        folder.rotate()
        assertEquals(published + "delete id:today", folder.calls)
    }

    @Test
    fun aDatabaseResetKeepsTheSameDaysCopyOfTheLostRecord() {
        val old = autoBackupName(today, "00000000-0000-0000-0000-000000000002", 10L, nonce)
        val legacy = "pwn-health-auto-$today.json"
        val folder = Folder(mapOf(old to "id:old", legacy to "id:legacy"))
        folder.rotate(startedOver = setOf(today.toString()))
        assertEquals(published, folder.calls)
    }

    /**
     * The copy first, then the pruning. The nine copies already there were named before copies carried
     * their installation, so nothing says they are this one's: they rotate among themselves, the
     * oldest two of nine going, and today's starts this installation's own seven.
     */
    @Test
    fun theOldestCopiesArePrunedOnlyAfterTodaysIsWritten() {
        val folder = Folder(nineDays)

        folder.rotate()

        assertEquals(published, folder.calls.take(3))
        assertEquals(
            (1..2).map { "delete id:pwn-health-auto-2026-09-%02d.json".format(it) },
            folder.calls.drop(3).sorted(),
        )
    }

    /** This installation's own copies: today's written, and of its eight the oldest goes. */
    @Test
    fun anInstallationsOwnCopiesRotateAfterTodaysIsWritten() {
        val own = (2..8).associate { day ->
            autoBackupName(LocalDate.of(2026, 9, day), generation, day.toLong(), nonce).let { it to "id:$day" }
        }
        val folder = Folder(own)

        folder.rotate()

        assertEquals(published + "delete id:2", folder.calls)
    }

    /** A copy that failed prunes nothing: the old copies are then all there is. */
    @Test
    fun aCopyThatFailedLeavesEveryOldCopyInTheFolder() {
        val folder = Folder(nineDays)

        val failure = runCatching { folder.rotate { throw IOException("disk full") } }.exceptionOrNull()

        assertEquals("disk full", failure?.message)
        assertTrue(folder.calls.none { it.startsWith("delete id:") })
    }

    /** A folder that will not take a new document is a failure, and nothing in it is touched. */
    @Test
    fun aFolderThatWillNotMakeTheDocumentFailsBeforeAnythingIsWritten() {
        val folder = Folder(nineDays)
        val gone = FileNotFoundException("gone")

        val failure = runCatching {
            runBlocking {
                rotateAutomaticCopy<String>(
                    folder.children,
                    next,
                    emptySet(),
                    create = { throw gone },
                    export = { folder.calls += "export $it" },
                    rename = folder::rename,
                    delete = folder::delete,
                )
            }
        }.exceptionOrNull()

        assertEquals(gone, failure)
        assertEquals(emptyList<String>(), folder.calls)
    }

    /** A stale copy the provider will not delete is left for tomorrow, and the copy still succeeded. */
    @Test
    fun aDeleteTheProviderRefusesDoesNotFailTheCopy() {
        val folder = Folder(nineDays)

        runBlocking {
            rotateAutomaticCopy(
                folder.children,
                next,
                emptySet(),
                create = folder::create,
                export = { folder.calls += "export $it" },
                rename = folder::rename,
                delete = { id ->
                    folder.calls += "refused $id"
                    throw SecurityException("read-only")
                },
            )
        }

        assertEquals(2, folder.calls.count { it.startsWith("refused") })
    }

    /** The days the record began again reach the pruning: the lost record's last copies stay. */
    @Test
    fun theCopiesOfARecordThatWasLostStayThroughTheRotation() {
        val folder = Folder(nineDays)

        // The record began again on the 8th, after that day's copy: the 1st to the 8th are the lost
        // record's, and only the oldest of those eight goes. Unmarked, the three oldest of ten would go.
        folder.rotate(startedOver = setOf("2026-09-08"))

        assertEquals(listOf("delete id:pwn-health-auto-2026-09-01.json"), folder.calls.drop(3))
    }

    /**
     * A copy cut off halfway is never counted as a day's copy. Seven good copies and a run that died
     * before today's: today's is written, the oldest good one goes, and the dead run's file with it.
     */
    @Test
    fun aCopyCutOffHalfwayPushesNoGoodCopyOut() {
        val dead = unfinishedAutoBackupName(autoBackupName(today.minusDays(1), generation, 15L, nonce))
        val sevenDays = (3..9).associate { day ->
            autoBackupName(LocalDate.of(2026, 9, day), generation, day.toLong(), nonce).let { it to "id:$day" }
        }
        val folder = Folder(sevenDays + (dead to "id:dead"))

        folder.rotate()

        assertEquals(published, folder.calls.take(3))
        assertEquals(listOf("delete id:3", "delete id:dead"), folder.calls.drop(3).sorted())
    }

    /** Another installation's copy still being written into the same folder is not this one's to remove. */
    @Test
    fun anotherInstallationsUnfinishedCopyIsLeftAlone() {
        val theirs = unfinishedAutoBackupName(
            autoBackupName(today, "00000000-0000-0000-0000-000000000009", 15L, nonce),
        )
        val folder = Folder(mapOf(theirs to "id:theirs"))

        folder.rotate()

        assertEquals(published, folder.calls)
    }

    /** A provider that cannot rename gets the copy under its own name, written again, and no unfinished file. */
    @Test
    fun aProviderThatCannotRenameStillEndsWithTheCopyUnderItsName() {
        val folder = Folder(emptyMap(), renames = false)

        folder.rotate()

        assertEquals(
            published + listOf("delete new:$unfinished", "create new:$next", "export new:$next"),
            folder.calls,
        )
    }

    /** A revoked grant is said in the app's words; anything else as it came, and never as nothing. */
    @Test
    fun aRevokedGrantIsSaidAsTheFolderGoneAndAnythingElseAsItCame() {
        assertEquals("folder gone", autoBackupFailureText(SecurityException("Permission Denial"), "folder gone"))
        assertEquals("disk full", autoBackupFailureText(IOException("disk full"), "folder gone"))
        assertEquals("IOException", autoBackupFailureText(IOException(), "folder gone"))
    }
}

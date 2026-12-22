package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The step service in front of a record whose key the Keystore does not hand over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class StepServiceRecordTest {
    private var asked = 0
    private var waited = 0

    private fun open(answersAt: Int): String = openPatiently(3, { waited++ }) {
        if (++asked < answersAt) throw KeystoreUnavailableException(IllegalStateException("not yet"))
        "record"
    }

    @Test
    fun aKeystoreThatComesUpLateIsWaitedFor() {
        assertEquals("record", open(answersAt = 3))
        assertEquals(2, waited)
    }

    @Test
    fun aKeystoreThatNeverAnswersIsGivenUpOn() {
        assertThrows(KeystoreUnavailableException::class.java) { open(answersAt = Int.MAX_VALUE) }
        assertEquals("three waits and a last question", 4 to 3, asked to waited)
    }

    @Test
    fun anyOtherFailureIsNotWaitedOut() {
        assertThrows(IllegalArgumentException::class.java) {
            openPatiently(3, { waited++ }) { throw IllegalArgumentException("a different fault") }
        }
        assertEquals(0, waited)
    }
}

package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Test

/** A chat's messages are read once each, the last ones asked about are kept, and none once the chat is closed. */
class ReadOnceTest {
    @Test
    fun theSameWordsAreReadOnceUntilForgotten() {
        val read = ArrayList<String>()
        val length = ReadOnce<String, Int> { text -> text.length.also { read += text } }
        repeat(3) { assertEquals(4, length("boli")) }
        assertEquals(listOf("boli"), read)
        repeat(200) { assertEquals(5, length("n%04d".format(it))) }
        assertEquals(4, length("boli"))
        assertEquals("the oldest gave way", 2, read.count { it == "boli" })
        length.forget()
        assertEquals(4, length("boli"))
        assertEquals(3, read.count { it == "boli" })
    }
}

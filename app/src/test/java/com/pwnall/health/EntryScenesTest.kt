package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the entry pages draw on the field, worked out from what is being written down. */
class EntryScenesTest {
    @Test
    fun aNightIsLitAcrossMidnight() {
        val from = 23 * 60
        val to = 7 * 60
        listOf(0f, 60f, 6 * 60f, 23 * 60 + 30f).forEach { assertEquals("$it", 1f, SpanScene.lit(from, to, it), 0f) }
        listOf(8 * 60f, 12 * 60f, 22 * 60f).forEach { assertEquals("$it", 0f, SpanScene.lit(from, to, it), 0f) }
        // Both ends are where the light turns, so a drag of five minutes is seen at once.
        assertEquals(0.5f, SpanScene.lit(from, to, from.toFloat()), 1e-3f)
        assertEquals(0.5f, SpanScene.lit(from, to, to.toFloat()), 1e-3f)
    }

    private fun recording(seconds: Int, chest: (Int) -> Float) =
        List(seconds * 50) { Accel(it * 20_000_000L, 0f, 0f, 9.81f + chest(it)) }

    @Test
    fun theTraceFillsTheRingWithAHeartbeatAndNotWithNoise() {
        val still = chestTrace(recording(10) { if (it % 2 == 0) 0.001f else -0.001f })
        assertTrue(still.max().toString(), still.max() < 0.1f)
        val beat = chestTrace(recording(10) { if (it % 50 < 5) 0.4f else 0f })
        assertTrue(beat.all { it in -1f..1f })
        assertTrue(beat.max().toString(), beat.max() > still.max())
    }

    @Test
    fun aRecordingJustBegunLeavesTheStartOfTheTraceEmpty() {
        assertTrue(chestTrace(emptyList()).all { it == 0f })
        val trace = chestTrace(recording(1) { if (it % 2 == 0) 0.4f else -0.4f })
        assertEquals(0f, trace.first(), 0f)
        assertTrue(trace.takeLast(5).any { it != 0f })
    }
}

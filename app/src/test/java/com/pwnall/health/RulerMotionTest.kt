package com.pwnall.health

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class RulerMotionTest {
    @Test
    fun zeroTerminalVelocityUsesRecentMovementButNotAHold() {
        val velocity = RulerDragVelocity()
        velocity.reset(1_000)
        velocity.record(-200f, 1_040)
        velocity.record(-200f, 1_080)
        assertEquals(-5_000f, velocity.released(0f, 1_090), 0.1f)
        assertEquals(0f, velocity.released(0f, 1_300), 0f)
        assertEquals(300f, velocity.released(300f, 1_090), 0f)
        velocity.reset(2_000)
        assertEquals(0f, velocity.released(0f, 2_000), 0f)
    }

    @Test
    fun aThrowRunsOnInItsDirectionAndIsAtRestOnATickWithinASecondAndAHalf() = runBlocking {
        val clock = BroadcastFrameClock()
        for (thrown in listOf(60f, -60f, 10_000f)) {
            val picked = mutableListOf<Int>()
            val motion = RulerMotion(100, 500, CoroutineScope(coroutineContext + clock), picked::add)
            motion.fling(thrown)
            clock.run(SECOND_AND_A_HALF)
            assertTrue(!motion.moving)
            assertEquals(motion.position, picked.last().toFloat(), 0f)
            assertEquals(if (thrown > 100) 153f else 100f + (thrown / 4.5f).roundToInt(), motion.position, 0f)
        }
    }

    @Test
    fun touchStopsAThrow() = runBlocking {
        val clock = BroadcastFrameClock()
        val motion = RulerMotion(50, 500, CoroutineScope(coroutineContext + clock)) {}
        motion.fling(120f)
        clock.run(20)
        assertTrue(motion.moving)
        assertTrue(motion.position > 55f)
        motion.stop()
        yield()
        val stopped = motion.position
        clock.run(50)
        assertEquals(stopped, motion.position, 0f)
        assertTrue(!motion.moving)
    }

    private var at = 0L

    private suspend fun BroadcastFrameClock.run(frames: Int) {
        yield()
        repeat(frames) {
            at += 16_000_000L
            sendFrame(at)
            yield()
        }
    }

    @Test
    fun fractionalDragReportsOnlyTheVisibleSelectionAndStopsAtEitherEnd() {
        val picked = mutableListOf<Int>()
        val motion = RulerMotion(5, 10, CoroutineScope(Dispatchers.Unconfined), picked::add)
        motion.stop()
        motion.drag(0.3f)
        assertTrue(picked.isEmpty())
        motion.drag(0.3f)
        assertEquals(listOf(6), picked)
        motion.drag(100f)
        motion.drag(100f)
        motion.drag(-200f)
        assertEquals(listOf(6, 10, 0), picked)
        assertEquals(0f, motion.position, 0f)
    }

    /**
     * A coasting ruler passes a value a frame. Whether sound is on is a call into the system server,
     * and it is asked once a gap rather than once a value — on a silenced phone as well, where no
     * tick ever sounds for the gap to be counted from.
     */
    @Test
    fun theTickAsksWhetherSoundIsOnOnceAGapAndNotOnceAValue() {
        for (on in listOf(true, false)) {
            var asked = 0
            val gate = RulerTickGate {
                asked++
                on
            }
            val ticks = (10_000L until 10_100L).count { gate.opens(it) }
            assertEquals(4, asked)
            assertEquals(if (on) 4 else 0, ticks)
        }
    }

    @Test
    fun externalValueCanSyncAtRestButCannotResetAnOngoingDrag() {
        val motion = RulerMotion(5, 10, CoroutineScope(Dispatchers.Unconfined)) { }
        motion.sync(7)
        assertEquals(7f, motion.position, 0f)
        motion.stop()
        motion.drag(0.25f)
        motion.sync(7)
        assertEquals(7.25f, motion.position, 0f)
        motion.fling(0f)
        motion.sync(8)
        assertEquals(8f, motion.position, 0f)
    }

    /**
     * A page that stops being shown halts its ruler with no finger on it. Halted the way a touch
     * stops it, the ruler would stay held for a drag nobody was making, and after Next and a quick
     * Back the steps page's suggestion would change the figure and leave the strip where it was.
     */
    @Test
    fun aRulerHaltedWithNoFingerOnItStillTakesTheNextValue() = runBlocking {
        val clock = BroadcastFrameClock()
        val motion = RulerMotion(5, 500, CoroutineScope(coroutineContext + clock)) { }
        motion.fling(60f)
        yield()
        repeat(10) { frame ->
            clock.sendFrame(frame * 16_000_000L)
            yield()
        }
        motion.halt()
        yield()
        motion.sync(7)
        assertEquals(7f, motion.position, 0f)
        assertTrue(!motion.moving)
    }

    private companion object {
        /** In frames of 16 ms. */
        const val SECOND_AND_A_HALF = 94
    }
}

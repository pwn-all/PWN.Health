package com.pwnall.health

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

private var made = 0
private var drawn = 0

/** As a query of the database answers: off the main thread, and a moment after the page asked. */
private fun late(): Flow<Unit> = flow {
    delay(100)
    emit(Unit)
}.flowOn(Dispatchers.IO)

/** A page drawn once its rows are read, keeping an object of its own as a set's tracker is kept. */
class PageOverLateRows : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val rows by remember { late() }.collectHeld()
            if (rows != null) {
                val _ = retain { Any().also { made++ } }
                SideEffect { drawn++ }
            }
        }
    }
}

/** What a page keeps through a turn of the phone is kept only if the first frame after it draws the page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, instrumentedPackages = ["held.through.rotation"])
class HeldThroughRotationTest {
    /** Runs frames until the page is on the screen; its rows come off a thread that may be slow to get its turn. */
    private fun frames() {
        val giveUpAt = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (drawn == 0 && System.nanoTime() < giveUpAt) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
        }
        assertTrue("drawn", drawn > 0)
    }

    @Test
    fun aPageOverRowsReadLateKeepsItsOwnThroughATurn() {
        made = 0
        drawn = 0
        val page = Robolectric.buildActivity(PageOverLateRows::class.java).setup()
        frames()
        assertEquals("made", 1, made)

        drawn = 0
        page.recreate()
        frames()

        assertEquals("and drawn again as it was", 1, made)
    }
}

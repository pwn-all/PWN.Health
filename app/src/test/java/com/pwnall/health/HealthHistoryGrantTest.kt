package com.pwnall.health

import android.content.Context
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The change tokens taken while Health Connect allowed thirty days are retired once it allows the
 * year: their feed only moves forward, and the year behind them would never be read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class HealthHistoryGrantTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("history_grant", Context.MODE_PRIVATE)

    @Test
    fun tokensTakenWithoutHistoryAreRetiredWhenItIsGranted() {
        prefs.edit { putString("changesToken:WeightRecord", "t1") }
        // The first look only writes down what it finds.
        retireChangeTokensIfHistoryGranted(prefs, historyGranted = false)
        assertEquals("t1", prefs.getString("changesToken:WeightRecord", null))

        retireChangeTokensIfHistoryGranted(prefs, historyGranted = true)
        assertFalse(prefs.contains("changesToken:WeightRecord"))
        assertTrue(prefs.all.values.contains("t1"))

        // Taken again with the year allowed, they stay.
        prefs.edit { putString("changesToken:WeightRecord", "t2") }
        retireChangeTokensIfHistoryGranted(prefs, historyGranted = true)
        assertEquals("t2", prefs.getString("changesToken:WeightRecord", null))
    }

    @Test
    fun theFirstLookRetiresNothing() {
        prefs.edit { putString("changesToken:WeightRecord", "t1") }
        retireChangeTokensIfHistoryGranted(prefs, historyGranted = true)
        assertEquals("t1", prefs.getString("changesToken:WeightRecord", null))
    }
}

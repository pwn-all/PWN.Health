package com.pwnall.health

import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bars of an hour, a day and a month are the only drawing in the sheet of when the activity
 * happened, so even the quiet ones are meaningful graphics and owe 3:1 against the sheet, on every
 * ground a page can stand on.
 */
class HomeChartContrastTest {
    @Test
    fun quietBarsStillClearGraphicsContrastOnTheSheet() {
        for (dark in listOf(false, true)) {
            for (ground in PwnGround.entries) {
                val scheme = (if (dark) PwnDarkColors else PwnLightColors).on(ground, dark)
                val bar = lerp(scheme.background, scheme.primary, QUIET_BAR)
                val ratio = contrastRatio(bar, scheme.background)
                assertTrue("$ground, dark $dark: $ratio < 3", ratio >= 3f)
            }
        }
    }
}

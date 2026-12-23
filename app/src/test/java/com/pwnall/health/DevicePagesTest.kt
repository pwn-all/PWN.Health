package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the list of devices is narrowed to: a group asked for by the page it is opened from, and the words typed. */
class DevicePagesTest {
    private val scale = DirectDevice("1", "Mi Scale 2", DirectDeviceKind.SCALE)
    private val cuff = DirectDevice("2", "BLESmart_0001", DirectDeviceKind.BLOOD_PRESSURE)
    private val strap = DirectDevice("3", "Polar H10", DirectDeviceKind.HEART_RATE)
    private val all = listOf(scale, cuff, strap)

    private fun shown(group: DeviceGroup?, typed: String) =
        devicesShown(all, group, typed) { it.name.lowercase().replace('_', ' ') }

    @Test
    fun aGroupKeepsItsOwnKindsAndNoGroupKeepsAll() {
        assertEquals(all, shown(null, ""))
        assertEquals(listOf(scale), shown(DeviceGroup.SCALE, ""))
        assertEquals(listOf(cuff, strap), shown(DeviceGroup.VITAL, ""))
        // A strap is worn for a pulse and for a workout alike.
        assertEquals(listOf(strap), shown(DeviceGroup.SPORT, ""))
    }

    @Test
    fun wordsFindADeviceByItsNameAndByItsKind() {
        assertEquals(listOf(strap), shown(null, "polar"))
        assertEquals(listOf(cuff), shown(null, "pressure"))
        assertEquals(emptyList<DirectDevice>(), shown(DeviceGroup.SCALE, "polar"))
    }

    /** Every kind the list can hold is reached by some group, and has something to say it sends. */
    @Test
    fun everyKindListedHasAGroup() {
        (DirectDeviceKind.entries - DirectDeviceKind.KEISER_M3I).forEach { kind ->
            assertTrue(kind.name, DeviceGroup.entries.any { kind in it.kinds })
            assertTrue(kind.name, kind.sends().isNotEmpty())
        }
    }
}

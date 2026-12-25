package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryReadingTest {
    @Test
    fun lowBatteryAlertFiresOnceOnThresholdOrUnplug() {
        val battery = BatteryReading()
        fun alert(percent: Int, plugged: Boolean = false): Int? {
            battery.update(percent, 100)
            return battery.lowBatteryAlert(plugged)
        }
        assertNull(alert(16))
        assertEquals(15, alert(15))
        assertNull(alert(14))
        assertNull(alert(14, plugged = true))
        assertEquals(14, alert(14))
        assertNull(alert(14))
        assertNull(alert(18))
        assertEquals(12, alert(12))
    }

    @Test
    fun unavailableCapacityNeverFabricatesOrReplacesAReading() {
        val battery = BatteryReading()
        assertFalse(battery.update(Int.MIN_VALUE, 100))
        assertNull(battery.percent)
        assertTrue(battery.update(4, 5))
        assertFalse(battery.update(0, 0))
        assertFalse(battery.update(110, 100))
        assertEquals(80, battery.percent)
        assertFalse(battery.update(99, 100))
        assertEquals(99, battery.percent)
        assertTrue(battery.update(79, 100))
        assertTrue(battery.update(0, 100))
    }
}

package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryReadingTest {
    @Test
    fun lowReadingsOnlyTriggerUpdatesWhenTheGaugeChanges() {
        val battery = BatteryReading()
        assertTrue(battery.update(20, 100))
        assertTrue(battery.update(19, 100))
        assertFalse(battery.update(15, 100))
        assertEquals(15, battery.percent)
        assertFalse(battery.update(0, 100))
        assertTrue(battery.update(20, 100))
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

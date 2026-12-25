package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectDelayTest {
    @Test
    fun retriesSlowDownUntilSuccessOrManualRetry() {
        val retry = ReconnectDelay()
        assertEquals(
            listOf(3500L, 7000L, 14000L, 28000L, 56000L, 60000L, 60000L),
            List(7) { retry.next() }
        )
        assertTrue(retry.atLimit)
        assertTrue(retry.isBackingOff)
        retry.reset()
        assertFalse(retry.atLimit)
        assertFalse(retry.isBackingOff)
        assertEquals(3500L, retry.next())
        assertTrue(retry.isBackingOff)
        assertFalse(retry.atLimit)
    }
}

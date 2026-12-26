package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    private val retry = ReconnectPolicy()

    @Test
    fun linkLossRetriesTheVerifiedAddressOnceBeforeScanning() {
        assertEquals(3500L, retry.next(LinkPhase.LINKED))
        assertEquals("saved", retry.directAddress("saved", true) { "other" })
        assertEquals(2000L, retry.next(LinkPhase.CONNECTING))
        assertEquals("saved", retry.directAddress("saved", true) { null })
        assertEquals(7000L, retry.next(LinkPhase.CONNECTING))
        assertNull(retry.directAddress("saved", true) { "other" })
        assertEquals(14000L, retry.next(LinkPhase.SCANNING))
        assertEquals("paired", retry.directAddress("saved", true) { "paired" })
    }

    @Test
    fun resetClearsTheQuickRetryAndColdFailuresStillScan() {
        retry.next(LinkPhase.LINKED)
        retry.reset()
        assertNull(retry.directAddress("saved", true) { null })
        assertEquals(3500L, retry.next(LinkPhase.CONNECTING))
        assertNull(retry.directAddress("saved", true) { "paired" })
        retry.reset()
        assertEquals("paired", retry.directAddress(null, true) { "paired" })
    }

    @Test
    fun missingScanPermissionStillAllowsDirectConnections() {
        retry.next(LinkPhase.CONNECTING)
        assertEquals("paired", retry.directAddress(null, false) { "paired" })
        assertEquals("saved", retry.directAddress("saved", false) { null })
        assertNull(retry.directAddress(null, false) { null })
    }

    @Test
    fun retriesSlowDownUntilSuccessOrManualRetry() {
        assertEquals(
            listOf(3500L, 7000L, 14000L, 28000L, 56000L, 60000L, 60000L),
            List(7) { retry.next(LinkPhase.SCANNING) }
        )
        assertTrue(retry.atLimit)
        assertTrue(retry.isBackingOff)
        retry.reset()
        assertFalse(retry.atLimit)
        assertFalse(retry.isBackingOff)
        assertEquals(3500L, retry.next(LinkPhase.SCANNING))
        assertTrue(retry.isBackingOff)
        assertFalse(retry.atLimit)
    }
}

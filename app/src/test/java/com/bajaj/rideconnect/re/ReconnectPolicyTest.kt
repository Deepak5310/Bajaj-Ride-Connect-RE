package com.bajaj.rideconnect.re

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    private val retry = ReconnectPolicy(Build.VERSION_CODES.S)

    @Test
    fun android10And11RetryDirectlyEvenWithLocationGranted() {
        for (sdk in listOf(Build.VERSION_CODES.Q, Build.VERSION_CODES.R)) {
            val policy = ReconnectPolicy(sdk)
            assertEquals(3500L, policy.next(LinkPhase.CONNECTING, LinkDetail.CONNECT_FAILED))
            assertFalse(policy.shouldScan(true))
            policy.reset()
            assertEquals(5000L, policy.next(LinkPhase.LINKED, LinkDetail.NO_RESPONSE))
            assertTrue(policy.shortConnect)
            assertEquals(1000L, policy.next(LinkPhase.CONNECTING, LinkDetail.SETUP_FAILED))
            assertFalse(policy.shortConnect)
            for (delay in listOf(3500L, 7000L, 14000L, 28000L, 56000L, 60000L, 60000L)) {
                assertEquals(delay, policy.next(LinkPhase.CONNECTING, LinkDetail.NO_RESPONSE))
                assertFalse(policy.shortConnect)
                assertFalse(policy.shouldScan(true))
                assertFalse(policy.shouldScan(false))
            }
        }
    }

    @Test
    fun countdownRoundsUpAndNeverGoesNegative() {
        val remaining = listOf(60_000L, 3_500L, 3_001L, 3_000L, 1L, 0L, -250L)
        assertEquals(listOf(60L, 4L, 4L, 3L, 1L, 0L, 0L), remaining.map(::retrySeconds))
    }

    @Test
    fun linkLossRetriesDirectlyOnceBeforeScanning() {
        assertEquals(3500L, retry.next(LinkPhase.LINKED, LinkDetail.NO_RESPONSE))
        assertFalse(retry.shouldScan(true))
        assertEquals(1000L, retry.next(LinkPhase.CONNECTING, LinkDetail.SETUP_FAILED))
        assertFalse(retry.shouldScan(true))
        assertEquals(3500L, retry.next(LinkPhase.CONNECTING, LinkDetail.NO_RESPONSE))
        assertTrue(retry.shouldScan(true))
        assertEquals(7000L, retry.next(LinkPhase.SCANNING, LinkDetail.NOT_FOUND))
        assertFalse(retry.shouldScan(true))
    }

    @Test
    fun resetClearsTheQuickRetryAndColdFailuresStillScan() {
        assertEquals(1000L, retry.next(LinkPhase.LINKED, LinkDetail.LINK_LOST))
        assertTrue(retry.shortConnect)
        retry.reset()
        assertFalse(retry.shortConnect)
        assertFalse(retry.shouldScan(true))
        assertEquals(3500L, retry.next(LinkPhase.CONNECTING, LinkDetail.CONNECT_FAILED))
        assertTrue(retry.shouldScan(true))
        retry.reset()
        assertFalse(retry.shouldScan(true))
    }

    @Test
    fun missingScanPermissionStillAllowsDirectConnections() {
        retry.next(LinkPhase.CONNECTING, LinkDetail.CONNECT_FAILED)
        assertFalse(retry.shouldScan(false))
        assertTrue(retry.shouldScan(true))
    }

    @Test
    fun retriesSlowDownUntilSuccessOrManualRetry() {
        assertEquals(
            listOf(3500L, 7000L, 14000L, 28000L, 56000L, 60000L, 60000L),
            List(7) { retry.next(LinkPhase.SCANNING, LinkDetail.NOT_FOUND) }
        )
        assertTrue(retry.atLimit)
        assertTrue(retry.isBackingOff)
        retry.reset()
        assertFalse(retry.atLimit)
        assertFalse(retry.isBackingOff)
        assertEquals(3500L, retry.next(LinkPhase.SCANNING, LinkDetail.NOT_FOUND))
        assertTrue(retry.isBackingOff)
        assertFalse(retry.atLimit)
    }
}

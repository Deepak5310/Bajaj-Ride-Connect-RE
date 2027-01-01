package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeListTest {
    private val first = Bike("02:00:00:00:00:01", "Cluster")
    private val second = Bike("02:00:00:00:00:02", "Cluster")

    @Test
    fun oldInstallKeepsItsVerifiedAddressWithoutNeedingAName() {
        val bikes = BikeList.restore(mapOf(BikeList.LAST to first.address))
        assertEquals(Bike(first.address), bikes.preferred)
        assertEquals(listOf(first), bikes.verified(first).saved)
    }

    @Test
    fun invalidPreferencesCannotSelectADevice() {
        val prefs = mapOf(BikeList.LAST to "invalid", "bike_invalid" to "Cluster", "other" to true)
        assertEquals(BikeList(), BikeList.restore(prefs))
    }

    @Test
    fun discoveryDeduplicatesByAddressAndNeverChoosesADevice() {
        val list = BikeList(paired = listOf(first, second), discovery = Discovery.SEARCHING)
        val discovered = list.discover(second)
        assertEquals(listOf(first), discovered.paired)
        assertEquals(listOf(second), discovered.nearby)
        assertSame(discovered, discovered.discover(second))
        assertNull(discovered.preferred)
        assertFalse(discovered.retryAfterLoss(first.address))
        assertNull(discovered.endDiscovery().find(second.address))
    }

    @Test
    fun failedSwitchKeepsThePreviousDefaultUntilTheNewHandshakeSucceeds() {
        val saved = BikeList().verified(first)
        val search = saved.discover(second)
        assertEquals(second, search.find(second.address))
        val attempt = search.endDiscovery()
        assertEquals(first, attempt.preferred)
        assertNull(attempt.find(second.address))
        assertFalse(attempt.retryAfterLoss(second.address))
        assertTrue(attempt.retryAfterLoss(first.address))
        val switched = attempt.verified(second)
        assertEquals(listOf(second, first), switched.saved)
        assertTrue(switched.retryAfterLoss(second.address))
        assertFalse(switched.retryAfterLoss(first.address))
        assertSame(switched, switched.discover(first))
        assertEquals(listOf(first, second), switched.verified(first).saved)
    }

    @Test
    fun reopeningThePickerDoesNotDuplicateAnAttemptAlreadyInTheList() {
        for (phase in listOf(LinkPhase.CONNECTING, LinkPhase.FAILED)) {
            val connection = BleConnectionState(phase, first.name, first.address)
            assertEquals(first, BikeList().pendingBike(connection))
            assertNull(BikeList(paired = listOf(first)).pendingBike(connection))
            assertNull(BikeList().discover(first).pendingBike(connection))
            assertNull(BikeList().verified(first).pendingBike(connection))
        }
    }

    @Test
    fun blockedSearchKeepsPairedBikesSelectableAndSavedBikeRetriesActive() {
        val bikes = BikeList().verified(first).copy(paired = listOf(second))
        for (state in listOf(Discovery.IDLE, Discovery.PERMISSION, Discovery.LOCATION_OFF)) {
            val list = bikes.copy(discovery = state)
            assertEquals(second, list.find(second.address))
            assertTrue(list.retryAfterLoss(first.address))
            assertFalse(list.retryAfterLoss(second.address))
        }
    }

    @Test
    fun closingBlockedDiscoveryResumesOnlyAnIdleSavedBike() {
        val saved = BikeList().verified(first)
        for (discovery in Discovery.entries) {
            val list = saved.copy(discovery = discovery)
            assertEquals(discovery != Discovery.IDLE, list.shouldResumeOnClose(LinkPhase.STANDBY))
            assertFalse(list.forget(first.address).shouldResumeOnClose(LinkPhase.STANDBY))
            for (phase in LinkPhase.entries) {
                if (phase != LinkPhase.STANDBY) assertFalse(list.shouldResumeOnClose(phase))
            }
        }
    }

    @Test
    fun manualSearchSuspendsAutomaticRetriesUntilClosed() {
        val search = BikeList().verified(first).copy(discovery = Discovery.SEARCHING)
        assertFalse(search.retryAfterLoss(first.address))
        assertFalse(search.copy(discovery = Discovery.FINISHED).retryAfterLoss(first.address))
        assertTrue(search.endDiscovery().retryAfterLoss(first.address))
    }

    @Test
    fun forgettingTheDefaultDoesNotSilentlySwitchToAnotherBike() {
        val saved = BikeList().verified(first).verified(second)
        assertEquals(second, saved.forget(first.address).preferred)
        val remaining = saved.forget(second.address)
        assertNull(remaining.preferred)
        assertNull(remaining.find(second.address))
        assertEquals(listOf(first), remaining.saved)
        assertEquals(remaining, BikeList.restore(mapOf(BikeList.PREFIX + first.address to first.name)))
    }
}

package com.bajaj.rideconnect.re

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsNavigationTest {
    @Test
    fun explicitExitWorksOnOngoingGuidanceWithoutACategory() {
        for (label in listOf(" EXIT NAVIGATION ", "Stop navigation", "End navigation", "नेविगेशन बंद करें")) {
            assertTrue(MapsNavigation.isStopAction(label, navigation = false, ongoing = true, stop = false))
            assertFalse(MapsNavigation.isStopAction(label, navigation = false, ongoing = false, stop = false))
        }
    }

    @Test
    fun shortLabelsAndSemanticStopRequireNavigationCategory() {
        assertTrue(MapsNavigation.isStopAction("Exit", navigation = true, ongoing = true, stop = false))
        assertTrue(MapsNavigation.isStopAction(null, navigation = true, ongoing = true, stop = true))
        assertFalse(MapsNavigation.isStopAction("Stop", navigation = false, ongoing = true, stop = true))
    }

    @Test
    fun unrelatedActionsAreIgnoredEvenOnNavigationNotifications() {
        for (label in listOf(null, "Mute", "Share trip", "Stop sharing location", "Exit preview", "Resume navigation")) {
            assertFalse(MapsNavigation.isStopAction(label, navigation = true, ongoing = true, stop = false))
        }
    }
}

package com.bajaj.rideconnect.re

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallControlsTest {
    private val controls = CallControls()
    private val current = "call" to 100L

    @Test
    fun onlyExplicitAnswerOrDeclineActionsMatch() {
        assertTrue(CallControls.matches(" ANSWER ", true))
        assertTrue(CallControls.matches("Reject call", false))
        assertFalse(CallControls.matches("Reject with SMS", false))
        assertFalse(CallControls.matches("End call", false))
        assertFalse(CallControls.matches("Answer", false))
        assertFalse(CallControls.matches(null, true))
    }

    @Test
    fun rejectsStaleCallsForeignActionsAndUntrustedDevices() {
        assertFalse(controls.claim(null, current, "A", "A", "dialer", "dialer"))
        assertFalse(controls.claim("call" to 99L, current, "A", "A", "dialer", "dialer"))
        assertFalse(controls.claim(current, current, "A", "B", "dialer", "dialer"))
        assertFalse(controls.claim(current, current, null, null, "dialer", "dialer"))
        assertFalse(controls.claim(current, current, "A", "A", "other", "dialer"))
    }

    @Test
    fun handlesOneActionUntilTheIncomingNotificationEnds() {
        fun claim() = controls.claim(current, current, "A", "A", "dialer", "dialer")
        assertTrue(claim())
        controls.observe("call")
        assertFalse(claim())
        controls.observe(null)
        assertTrue(claim())
    }
}

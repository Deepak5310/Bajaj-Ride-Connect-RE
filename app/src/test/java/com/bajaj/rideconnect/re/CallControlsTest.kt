package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.PulsarProtocol.Call
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallControlsTest {
    private val incoming = CallSnapshot("call", 100L, Call.INCOMING)
    private val controls = CallControls().apply { observe(incoming, 100) }

    @Test
    fun onlyExplicitCallActionsMatch() {
        assertTrue(CallAction.ANSWER.matches(" ANSWER "))
        assertTrue(CallAction.ANSWER.matches("Accept call"))
        assertTrue(CallAction.DECLINE.matches("Reject call"))
        assertTrue(CallAction.END.matches("Hang up"))
        assertFalse(CallAction.DECLINE.matches("Reject with SMS"))
        assertFalse(CallAction.DECLINE.matches("End call"))
        assertFalse(CallAction.DECLINE.matches("Answer"))
        assertFalse(CallAction.ANSWER.matches(null))
        assertFalse(CallAction.END.matches("End and answer"))
    }

    @Test
    fun ambiguousScreeningAndIncompleteActionsDoNotIdentifyAnActiveCall() {
        assertEquals(Call.IDLE, callFromActions(true, false, true, true))
        assertEquals(Call.IDLE, callFromActions(false, true, true, true))
        assertEquals(Call.IDLE, callFromActions(false, false, true, false))
        assertEquals(Call.IDLE, callFromActions(false, false, false, true))
        assertEquals(Call.ACTIVE, callFromActions(false, false, true, true))
        assertEquals(Call.INCOMING, callFromActions(true, true, false, true))
    }

    @Test
    fun rejectsStaleCallsForeignActionsAndUntrustedDevices() {
        assertNull(controls.action(null, true, false, 150))
        assertNull(controls.action(incoming.copy(posted = 99), true, false, 150))
        assertNull(controls.action(incoming.copy(key = "other"), false, false, 150))
        assertFalse(controls.claim("A", "B", "dialer", "dialer"))
        assertFalse(controls.claim(null, null, "dialer", "dialer"))
        assertFalse(controls.claim("A", "A", "other", "dialer"))
        assertFalse(controls.claim("A", "A", null, null))
    }

    @Test
    fun incomingActionsAreExclusiveEvenWhenTheNotificationIsReposted() {
        assertEquals(CallAction.ANSWER, controls.action(incoming, true, false, 120))
        assertEquals(CallAction.DECLINE, controls.action(incoming, false, true, 120))
        assertTrue(controls.claim("A", "A", "dialer", "dialer"))
        val updated = incoming.copy(posted = 150)
        controls.observe(updated, 150)
        assertNull(controls.action(updated, false, true, 160))
        assertFalse(controls.claim("A", "A", "dialer", "dialer"))
        controls.observe(null, 200)
        assertFalse(controls.claim("A", "A", "dialer", "dialer"))
        controls.observe(incoming, 300)
        assertEquals(CallAction.ANSWER, controls.action(incoming, true, false, 310))
    }

    @Test
    fun endRequiresOptInAndAStableActiveCallAfterAnswering() {
        assertTrue(controls.claim("A", "A", "dialer", "dialer"))
        val active = incoming.copy(state = Call.ACTIVE)
        controls.observe(active, 500)
        assertNull(controls.action(incoming, false, true, 2500))
        assertNull(controls.action(active, false, true, 2499))
        controls.observe(active, 2500)
        assertNull(controls.action(active, false, false, 2500))
        assertNull(controls.action(active, true, true, 2500))
        assertEquals(CallAction.END, controls.action(active, false, true, 2500))
        assertTrue(controls.claim("A", "A", "dialer", "dialer"))
        assertNull(controls.action(active, false, true, 5000))
    }

    @Test
    fun neitherButtonActsOnIdleOrOutgoingCalls() {
        for (state in listOf(Call.IDLE, Call.OUTGOING)) {
            val snapshot = incoming.copy(state = state)
            controls.observe(snapshot, 500)
            assertNull(controls.action(snapshot, true, true, 5000))
            assertNull(controls.action(snapshot, false, true, 5000))
        }
    }
}

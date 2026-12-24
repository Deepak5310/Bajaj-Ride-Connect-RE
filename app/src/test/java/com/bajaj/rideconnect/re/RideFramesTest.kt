package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.PulsarProtocol.AlertType
import com.bajaj.rideconnect.re.PulsarProtocol.Alerts
import com.bajaj.rideconnect.re.PulsarProtocol.Call
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideFramesTest {
    @Test
    fun incomingCallPreservesGaugesAndSequence() {
        val frame = PulsarProtocol.buildCompactTelemetryFrame(
            81, 2, 8, true, 42, Alerts(Call.INCOMING, "श".repeat(11), 2, 300)
        )
        assertEquals(55, frame.size)
        assertEquals(0xD8, frame[0].toInt() and 255)
        assertEquals(33, frame[1].toInt())
        assertEquals(2, frame[2].toInt())
        assertEquals(2, frame[13].toInt())
        assertEquals(255, frame[15].toInt() and 255)
        assertEquals(1, frame[18].toInt())
        assertEquals(30, frame[20].toInt())
        assertEquals("श".repeat(10), String(frame, 21, 30, Charsets.UTF_8))
        assertEquals(42, frame[53].toInt())
        assertEquals(frame[53], frame[54])
    }

    @Test
    fun activeFlagsAndCallerClearWhenCallEnds() {
        fun frame(call: Call) = PulsarProtocol.buildCompactTelemetryFrame(
            0, 0, alerts = Alerts(call, "Test")
        )
        assertEquals(2, frame(Call.OUTGOING)[1].toInt())
        assertArrayEquals(byteArrayOf(3, 0, 1, 0), frame(Call.ACTIVE).copyOfRange(1, 5))
        val idle = frame(Call.IDLE)
        assertEquals(1, idle[4].toInt())
        assertTrue(idle.copyOfRange(18, 53).all { it == 0.toByte() })
    }

    @Test
    fun alertsUseSenderOnlyAndRespectUtf8Boundaries() {
        for (type in AlertType.entries) {
            val frame = PulsarProtocol.buildAlertFrame(type, "A".repeat(30) + "श")
            assertEquals(if (type == AlertType.MISSED_CALL) 74 else 40, frame.size)
            assertEquals(if (type == AlertType.WHATSAPP) 2 else 1, frame[0].toInt())
            assertEquals(30, frame[1].toInt())
            assertTrue(frame.drop(32).all { it == 0.toByte() })
        }
    }

    @Test
    fun metricTurnUsesReversedDistancePairsAndAdditiveChecksum() {
        val turn = MapsDirections.parse("250 m · Turn left onto MG Road", "20 min · 8.5 km · ETA 7:45 PM")
        assertEquals(Turn('I', 250, 8500, 19 * 60 + 45, "MG Road"), turn)
        val frame = PulsarProtocol.buildTurnFrame(turn)
        assertEquals(48, frame.size)
        assertArrayEquals(
            byteArrayOf(0x91.toByte(), 73, 0, 0, -6, 0, 45, 7, 50, 0, 8, 0, 4, 0, 7),
            frame.copyOfRange(0, 15)
        )
        assertEquals("MG Road", String(frame, 15, 7, Charsets.US_ASCII))
        assertEquals(frame.take(47).sum().toByte(), frame[47])
    }

    @Test
    fun kilometersAndRoundaboutExitAtMidnight() {
        val turn = MapsDirections.parse(
            "1.25 km · At the roundabout take the 3rd exit onto Road", "5 km · 12:01 AM"
        )
        assertEquals(Turn('N', 1250, 5000, 1, "Road", 3), turn)
        val frame = PulsarProtocol.buildTurnFrame(turn)
        assertEquals(1, frame[0].toInt())
        assertEquals(25, frame[2].toInt())
        assertEquals(0x3C, frame[7].toInt())
    }

    @Test
    fun incompleteOrUnsupportedGuidanceClearsTheArrow() {
        assertNull(MapsDirections.parse("Turn right", "2 km · 11:30"))
        assertNull(MapsDirections.parse("200 m rerouting", "4 km · 11:30"))
        assertNull(MapsDirections.parse("100 ft turn right", "4 mi · 11:30"))
        assertNull(MapsDirections.parse("300 m turn right", "4 km · 25:00"))
        assertArrayEquals(ByteArray(48), PulsarProtocol.buildTurnFrame(null))
    }
}

package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlCaptureTest {
    @Test
    fun ns400zRideReplaysBothPauseEdgesAndEachSkipOnce() {
        // Mi A3, 2026-12-25. Relative timestamps and 0a10 control bytes only.
        val trace = """
            0 B 0100000000000000000000000000000000FFFFFF000000000000
            2717 N 0700000000000000000000000000000000FFFFFF000000000000
            7722 N 0100000000000000000000000000000000FFFFFF000000000000
            11142 N 0100000000000001000000000000000000FFFFFF000000000000
            12750 N 0100000000000000000000000000000000FFFFFF000000000000
            22440 N 0100000000000000010000000000000000FFFFFF000000000000
            26476 N 0100000000000000010100000000000000FFFFFF000000000000
        """.trimIndent()
        val replay = ControlCapture.replay(trace)
        assertEquals(
            listOf("No action", "Volume 7", "Volume 1", "Pause", "Pause", "Next", "Previous"),
            replay.map { it.action }
        )
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { error("Restart") }
        val decoder = ControlDecoder()
        for (reading in replay) {
            val packet = reading.sample.packet
            val event = decoder.decode(packet, polled = true)
            assertNull(decoder.decode(packet, polled = true))
            if (event != null && (event.musicNext || event.musicPrev)) {
                skips.dispatch(event.musicNext, reading.sample.ms)
            }
        }
        assertEquals(listOf("next", "previous"), commands)
    }

    @Test
    fun demoReplaysWithNoSharedBaseline() {
        val actions = ControlCapture.replay(ControlCapture.demo()).map { it.action }
        assertEquals(
            listOf("No action", "Play", "Pause", "Next", "Previous", "Volume 6", "Stop", "Collapse HUD"),
            actions
        )
    }

    @Test
    fun midRideCaptureCopiesBuffersAndRestartsOnReconnect() {
        val trace = ControlCapture()
        val packet = ByteArray(20)
        packet[8] = -1
        trace.observe(1, packet, true, null)
        trace.start(100)
        packet[8] = 0
        trace.observe(150, packet, false, null)
        trace.observe(155, packet, false, null)
        packet[8] = 1
        trace.observe(200, packet, true, null)
        val replay = ControlCapture.replay(trace.stop())
        assertEquals(listOf("No action", "Next", "No action", "No action"), replay.map { it.action })
        assertEquals("B8  255 -> 0  (+1)", replay[1].changes)
        assertEquals(50L, replay[1].sample.ms)
        assertEquals("Unchanged", replay[2].changes)
    }

    @Test
    fun recordingStopsAtLimitAndInvalidLinesAreSkipped() {
        val trace = ControlCapture()
        trace.start(0)
        repeat(300) { trace.observe(it.toLong(), ByteArray(20), it == 0, null) }
        assertFalse(trace.recording)
        assertEquals(ControlCapture.LIMIT, ControlCapture.replay(trace.stop()).size)
        assertTrue(ControlCapture.replay("bad\n1 N xx").isEmpty())
    }
}

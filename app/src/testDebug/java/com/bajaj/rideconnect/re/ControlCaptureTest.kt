package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlCaptureTest {
    @Test
    fun capturedSwitchFramesShowBothPauseEdgesAndEachSkip() {
        val replay = ControlCapture.replay(capturedControls)
        assertEquals(
            listOf("No action", "Volume 7", "Volume 1", "Pause", "Pause", "Next", "Previous"),
            replay.map { it.action }
        )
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
    fun saveWithoutFreshDataCannotReplaceAnEarlierRecording() {
        val trace = ControlCapture()
        trace.observe(1, ByteArray(20), true, null)
        trace.start(100)
        assertEquals(0, trace.count)
        assertTrue(trace.stop().isEmpty())
        trace.start(200)
        trace.observe(210, ByteArray(2), false, null)
        assertTrue(trace.stop().isEmpty())
        trace.start(300)
        trace.observe(310, ByteArray(26), true, null)
        assertEquals(1, trace.count)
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

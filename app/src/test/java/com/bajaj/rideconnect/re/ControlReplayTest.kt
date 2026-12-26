package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Captured 0a10 control bytes with relative timestamps.
internal val capturedControls = """
    0 B 0100000000000000000000000000000000FFFFFF000000000000
    2717 N 0700000000000000000000000000000000FFFFFF000000000000
    7722 N 0100000000000000000000000000000000FFFFFF000000000000
    11142 N 0100000000000001000000000000000000FFFFFF000000000000
    12750 N 0100000000000000000000000000000000FFFFFF000000000000
    22440 N 0100000000000000010000000000000000FFFFFF000000000000
    26476 N 0100000000000000010100000000000000FFFFFF000000000000
""".trimIndent()

class ControlReplayTest {
    @Test
    fun recordedControlsDispatchOnceForPollingAndNotifications() {
        for (polled in listOf(true, false)) {
            val commands = mutableListOf<String>()
            val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { error("Unexpected restart") }
            val decoder = ControlDecoder()
            for (line in capturedControls.lines()) {
                val time = line.substringBefore(' ').toLong()
                val packet = line.substringAfterLast(' ').hexToByteArray()
                val event = decoder.decode(packet, polled)
                assertNull(decoder.decode(packet, polled))
                if (event == null) continue
                if (event.volumeChanged) commands.add("volume ${event.volumeLevel}")
                if (event.musicPause) commands.add("pause")
                if (event.musicNext || event.musicPrev) skips.dispatch(event.musicNext, time)
                check(!event.musicStop && !event.musicPlay && !event.dismissHud)
            }
            assertEquals(listOf("volume 7", "volume 1", "pause", "pause", "next", "previous"), commands)
        }
    }
}

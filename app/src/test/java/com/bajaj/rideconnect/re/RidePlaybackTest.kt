package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RidePlaybackTest {
    private var playing: String? = "music"
    private var paused: String? = "music"
    private var pauseAccepted = true
    private val commands = mutableListOf<String>()
    private val ride = RidePlayback(
        playing = { playing },
        pause = {
            commands.add("pause $it")
            pauseAccepted
        },
        paused = { paused },
        resume = { commands.add("resume $it") }
    )

    @Test
    fun exitPausesEvenWithoutALinkAndNeverArmsResume() {
        ride.exit()
        ride.update(true, true)
        ride.exit()
        assertFalse(ride.update(false, true))
        ride.update(true, true)
        assertEquals(listOf("pause music", "pause music"), commands)
    }

    @Test
    fun exitWhilePausedCancelsPendingResumeWithoutAnotherCommand() {
        ride.update(true, true)
        ride.update(false, true)
        playing = null
        ride.exit()
        ride.update(true, true)
        assertEquals(listOf("pause music"), commands)
    }

    @Test
    fun immediatePauseOnceOnLossEvenWithResumeOff() {
        assertFalse(ride.update(false, false))
        assertTrue(ride.update(true, false))
        assertTrue(commands.isEmpty())
        assertTrue(ride.update(false, false))
        assertEquals(listOf("pause music"), commands)
        repeat(5) { assertFalse(ride.update(false, false)) }
        ride.update(true, true)
        assertEquals(listOf("pause music"), commands)
    }

    @Test
    fun reconnectResumesOnlyOnceAfterOurPause() {
        ride.update(true, true)
        ride.update(false, true)
        repeat(3) { ride.update(false, true) }
        repeat(3) { ride.update(true, true) }
        assertEquals(listOf("pause music", "resume music"), commands)
    }

    @Test
    fun reconnectSkipsReplacedOrAlreadyPlayingSessions() {
        ride.update(true, true)
        ride.update(false, true)
        paused = "other"
        ride.update(true, true)
        ride.update(false, true)
        paused = null
        ride.update(true, true)
        assertEquals(listOf("pause music", "pause music"), commands)
    }

    @Test
    fun idleFailedAndCancelledPausesNeverResume() {
        ride.update(true, true)
        playing = null
        ride.update(false, true)
        ride.update(true, true)
        assertTrue(commands.isEmpty())
        playing = "music"
        pauseAccepted = false
        ride.update(false, true)
        ride.update(true, true)
        pauseAccepted = true
        ride.update(false, true)
        ride.cancelResume()
        ride.update(true, true)
        ride.update(false, true)
        ride.update(true, false)
        assertEquals(List(3) { "pause music" }, commands)
    }
}

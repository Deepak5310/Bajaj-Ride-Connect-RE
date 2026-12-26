package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.ui.cockpit.HudState
import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import com.bajaj.rideconnect.re.ui.cockpit.PillNotice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HudStateTest {
    @Test
    fun batteryNoticeSurvivesDockChangesAndOtherNoticesUntilDismissed() {
        val hud = HudState()
        val battery = PillNotice.Battery(15)
        val volume = PillNotice.Volume(6)
        hud.pin(true)
        hud.showNotice(battery)
        hud.showNotice(PillNotice.Link(false))
        hud.collapse(true)
        hud.showNotice(PillNotice.Track("New track"))
        hud.showNotice(volume)
        assertSame(battery, hud.notice)
        hud.showNotice(null)
        hud.showNotice(volume)
        assertSame(volume, hud.notice)
    }

    @Test
    fun seekingRequiresBothADurationAndPlayerSupport() {
        val track = MediaTrackInfo(durationSec = 180)
        assertFalse(track.canSeek)
        val seekable = track.copy(seekSupported = true)
        assertTrue(seekable.canSeek)
        assertFalse(seekable.copy(durationSec = 0).canSeek)
        assertFalse(seekable.copy(seekSupported = false).canSeek)
    }
}

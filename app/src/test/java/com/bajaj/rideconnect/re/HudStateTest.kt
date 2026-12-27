package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import com.bajaj.rideconnect.re.ui.cockpit.PillNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HudStateTest {
    @Test
    fun volumeNoticeExpiresSoonerThanTrackAndLinkNotices() {
        assertEquals(1_500L, PillNotice.Volume(6).duration.inWholeMilliseconds)
        assertEquals(3_000L, PillNotice.Track("New track").duration.inWholeMilliseconds)
        assertEquals(3_000L, PillNotice.Link(false).duration.inWholeMilliseconds)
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

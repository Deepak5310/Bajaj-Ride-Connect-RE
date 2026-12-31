package com.bajaj.rideconnect.re

import androidx.compose.ui.unit.sp
import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import com.bajaj.rideconnect.re.ui.cockpit.PillNotice
import com.bajaj.rideconnect.re.ui.cockpit.labelFor
import com.bajaj.rideconnect.re.ui.cockpit.titleFontSize
import com.bajaj.rideconnect.re.ui.cockpit.titleScrollMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HudStateTest {
    @Test
    fun titleUsesLargestReadableSizeThatFitsOrScrollsAtFullSize() {
        for (size in listOf(11, 14, 18)) {
            val preferred = size.sp
            assertEquals(preferred, titleFontSize(preferred) { true })
            assertEquals((size - 0.5f).sp, titleFontSize(preferred) { it < preferred })
            assertEquals((size - 1).sp, titleFontSize(preferred) { it <= (size - 1).sp })
            assertEquals(preferred, titleFontSize(preferred) { false })
        }
    }

    @Test
    fun shortScrollHasTimeToReadAndResumesAtTheSameSpeed() {
        assertEquals(800, titleScrollMillis(12, 0, 48f))
        assertEquals(400, titleScrollMillis(12, 6, 48f))
        assertEquals(2_000, titleScrollMillis(96, 0, 48f))
        assertEquals(2_000, titleScrollMillis(48, 0, 24f))
        assertEquals(0, titleScrollMillis(0, 0, 24f))
        assertEquals(0, titleScrollMillis(48, 48, 24f))
    }

    @Test
    fun volumeNoticeExpiresSoonerThanTrackAndLinkNotices() {
        assertEquals(1_500L, PillNotice.Volume(6).duration.inWholeMilliseconds)
        assertEquals(3_000L, PillNotice.Track("New track").duration.inWholeMilliseconds)
        assertEquals(3_000L, PillNotice.Link(false).duration.inWholeMilliseconds)
    }

    @Test
    fun linkNoticeShowsTheActualFailureWhenRetriesStop() {
        val lost = PillNotice.Link(false)
        for (phase in listOf(LinkPhase.RETRY, LinkPhase.SCANNING, LinkPhase.CONNECTING)) {
            assertEquals(R.string.pill_reconnecting, lost.labelFor(BleConnectionState(phase)))
        }
        for (phase in listOf(LinkPhase.OFF, LinkPhase.STANDBY, LinkPhase.PERMISSION, LinkPhase.LINKED)) {
            assertEquals(phase.label, lost.labelFor(BleConnectionState(phase)))
        }
        val failed = BleConnectionState(LinkPhase.FAILED, detail = LinkDetail.INCOMPATIBLE)
        assertEquals(R.string.status_incompatible, lost.labelFor(failed))
    }

    @Test
    fun trackIdentitySurvivesPlaybackUpdatesButDistinguishesSimilarTracks() {
        val track = MediaTrackInfo(title = "Title", artist = "Artist", source = "Player")
        assertEquals(track.trackKey, track.copy(isPlaying = true, durationSec = 90, seekSupported = true).trackKey)
        assertNotEquals(track.trackKey, track.copy(title = "Other title").trackKey)
        assertNotEquals(track.trackKey, track.copy(artist = "Other artist").trackKey)
        assertNotEquals(track.trackKey, track.copy(source = "Other player").trackKey)
    }

    @Test
    fun emptyPlayerDoesNotHidePausedTracksOrStreamsWithMissingMetadata() {
        assertFalse(MediaTrackInfo().hasTrack)
        assertFalse(MediaTrackInfo(title = " ", source = "Player").hasTrack)
        assertTrue(MediaTrackInfo(title = "Night drive").hasTrack)
        assertTrue(MediaTrackInfo(artist = "City radio").hasTrack)
        assertTrue(MediaTrackInfo(durationSec = 180).hasTrack)
        assertTrue(MediaTrackInfo(isPlaying = true).hasTrack)
    }

    @Test
    fun missingTitleFallsBackToThePlaybackState() {
        assertEquals(R.string.media_no_track, MediaTrackInfo(title = " ").statusLabel)
        assertEquals(R.string.media_status_playing, MediaTrackInfo(isPlaying = true).statusLabel)
        assertEquals(R.string.media_status_paused, MediaTrackInfo(durationSec = 180).statusLabel)
    }
}

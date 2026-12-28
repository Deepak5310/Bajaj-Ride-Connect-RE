package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSyncTest {
    private val levels = mutableListOf<Int>()
    private val volume = VolumeSync(3)

    private fun press(value: Int, now: Long) = volume.fromCluster(value, now, levels::add)

    @Test
    fun lockedHudNeedsTicksOnlyForPlayingMusicOnALinkedCluster() {
        assertFalse(needsProgress(playing = false, timelineVisible = true, linked = true))
        assertFalse(needsProgress(playing = true, timelineVisible = false, linked = false))
        assertTrue(needsProgress(playing = true, timelineVisible = false, linked = true))
        assertTrue(needsProgress(playing = true, timelineVisible = true, linked = false))
    }

    @Test
    fun timelineNeedsBothSeekSupportAndAKnownDuration() {
        val track = MediaTrackInfo(durationSec = 180)
        assertFalse(track.canSeek)
        val seekable = track.copy(seekSupported = true)
        assertTrue(seekable.canSeek)
        assertFalse(seekable.copy(durationSec = 0).canSeek)
        assertFalse(seekable.copy(seekSupported = false).canSeek)
    }

    @Test
    fun playbackTicksPreserveQueuedFramesAndRefreshChangedMetadata() {
        val frames = mutableListOf<ByteArray>()
        val link = ClusterMedia(frames::add) { 0L }
        fun send(artist: String, album: String, position: Int, duration: Int, state: Int) {
            link.send("Song", artist, album, position, duration, state)
        }
        send("Artist", "Album", 1, 180, 2)
        send("Artist", "Album", 2, 181, 1)
        send("Artist", "Other", 2, 181, 1)
        send("Guest", "Other", 2, 181, 1)
        assertArrayEquals(PulsarProtocol.buildMediaFrame("Song", "Artist", "Album", 1, 180, 2), frames[0])
        assertArrayEquals(PulsarProtocol.buildMediaFrame("Song", "Artist", "Album", 2, 181, 1), frames[1])
        assertArrayEquals(PulsarProtocol.buildMediaFrame("Song", "Artist", "Other", 2, 181, 1), frames[2])
        assertArrayEquals(PulsarProtocol.buildMediaFrame("Song", "Guest", "Other", 2, 181, 1), frames[3])
    }

    @Test
    fun duplicateMediaUpdatesAreSuppressedWithoutDroppingTicksSeeksOrReconnects() {
        val frames = mutableListOf<ByteArray>()
        var now = 0L
        fun openLink() = ClusterMedia(frames::add) { now }
        var link = openLink()
        fun send(position: Int = 10, state: Int = 2, title: String = "Song") {
            link.send(title, "Artist", "Album", position, 180, state)
        }
        send()
        now = 300L
        repeat(4) { send() }
        assertEquals(1, frames.size)
        now = 1_000L
        send()
        send(position = 11)
        send(position = 0)
        send(position = 0, state = 1)
        send(position = 0, state = 1, title = "Other")
        assertEquals(6, frames.size)
        link = openLink()
        send(position = 0, state = 1, title = "Other")
        assertEquals(7, frames.size)
    }

    @Test
    fun mediaVolumeRespectsNonZeroMinimumAndCoarseSteps() {
        val scale = VolumeScale(1, 5)
        assertEquals(0, scale.tenths(1))
        assertEquals(10, scale.tenths(5))
        assertEquals(5, scale.tenths(3))
        assertEquals(1, scale.step(0, 5))
        assertEquals(4, scale.step(9, 10))
        assertEquals(2, scale.step(1, 0))
        assertEquals(5, scale.step(10, 9))
        assertEquals(8, VolumeScale(0, 15).step(5, 4))
        assertEquals(0, VolumeScale(0, 0).tenths(0))
    }

    @Test
    fun rapidMediaStepsNeverReverseDirectionBeforeSystemReadback() {
        val scale = VolumeScale(1, 5)
        val up = (1..10).map { scale.step(it, it - 1) }
        val down = (9 downTo 0).map { scale.step(it, it + 1) }
        assertEquals(up.sorted(), up)
        assertEquals(down.sortedDescending(), down)
    }

    @Test
    fun fiveRapidDownPressesWithReleasePulsesLeaveThreeBars() {
        val sync = VolumeSync(8)
        val scale = VolumeScale(0, 15)
        for (i in 1..5) {
            val time = i * 160L
            assertTrue(sync.fromCluster(8 - i, time) { levels.add(scale.step(it, sync.level)) })
            assertFalse(sync.fromCluster(0, time + 80, levels::add))
        }
        assertEquals(listOf(11, 9, 8, 6, 5), levels)
        assertEquals(3, sync.level)
    }

    @Test
    fun rapidDownStepsCanReachMuteWithoutAnExtraPress() {
        press(2, 100)
        press(1, 200)
        press(0, 300)
        assertEquals(listOf(2, 1, 0), levels)
        assertEquals(0, volume.level)
    }

    @Test
    fun switchFrameReleaseAfterLastBarDoesNotMuteEvenDuringRapidSteps() {
        val decoder = ControlDecoder()
        val frame = "0600000000000000000000000000000000FFFFFF000000000000".hexToByteArray()
        decoder.decode(frame)
        volume.fromSystem(6)
        val received = listOf(0, 5, 0, 4, 0, 3, 0, 2, 0, 1, 0, 1, 0)
        received.forEachIndexed { index, raw ->
            frame[0] = raw.toByte()
            val event = decoder.decode(frame)
            if (event?.volumeChanged == true) {
                press(event.volumeLevel, index * 240L)
                decoder.syncAuthoritativeVolume(volume.level)
            }
        }
        assertEquals(listOf(5, 4, 3, 2, 1), levels)
        assertEquals(1, volume.level)
    }

    @Test
    fun releasePulseCannotMuteHighVolumeOrUndoAnUpStep() {
        assertFalse(press(0, 100))
        volume.fromSystem(0)
        assertTrue(press(1, 200))
        assertFalse(press(0, 250))
        assertFalse(press(0, 1_399))
        assertTrue(press(0, 1_400))
        assertEquals(listOf(1, 0), levels)
    }

    @Test
    fun invalidDuplicateAndFailedRequestsLeaveVolumeUntouched() {
        assertFalse(press(15, 100))
        assertFalse(press(3, 200))
        assertFalse(volume.fromCluster(4, 300) { false })
        assertTrue(levels.isEmpty())
        assertEquals(3, volume.level)
        assertEquals(0L, volume.remainingDelay(300))
    }

    @Test
    fun rapidStepsMoveTheSystemReadbackDeadline() {
        press(4, 100)
        press(5, 400)
        assertEquals(300L, volume.remainingDelay(600))
        assertEquals(0L, volume.remainingDelay(900))
        assertTrue(volume.fromSystem(7))
        assertFalse(volume.fromSystem(7))
        assertEquals(7, volume.level)
    }

    @Test
    fun downHoldRestartsAtFiveSecondsThenAllowsAnotherHoldForPrevious() {
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { commands.add("restart") }
        skips.dispatch(false, 0L, 60_000L)
        skips.dispatch(false, 120L, 120L)
        assertEquals(listOf("restart"), commands)
        skips.dispatch(false, 1_500L, 1_500L)
        skips.dispatch(false, 1_620L, 120L)
        assertEquals(listOf("restart", "previous"), commands)
        skips.dispatch(false, 10_000L, 5_000L)
        skips.dispatch(false, 15_000L, 4_999L)
        skips.dispatch(true, 20_000L, 60_000L)
        skips.dispatch(false, 25_000L, null)
        assertEquals(listOf("restart", "previous", "restart", "previous", "next", "previous"), commands)
    }

    @Test
    fun rapidDownIgnoresOnlyPositionsPredatingTheLastSkipOrRestart() {
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { commands.add("restart") }
        skips.dispatch(true, 1_000)
        skips.dispatch(false, 1_499, 61_000, 900)
        skips.dispatch(false, 1_500, 61_000, 900)
        assertEquals(listOf("next", "previous"), commands)

        skips.dispatch(true, 2_100)
        skips.dispatch(false, 2_700, 5_000, 2_600)
        skips.dispatch(false, 3_300, 5_600, 2_600)
        assertEquals(listOf("next", "previous", "next", "restart", "previous"), commands)

        skips.dispatch(true, 4_000)
        skips.dispatch(false, 6_800, 6_000, 0)
        assertEquals("restart", commands.last())
        skips.reset()
        skips.dispatch(false, 6_900, 6_000, 0)
        assertEquals(listOf("restart", "restart"), commands.takeLast(2))
    }

    @Test
    fun previousCounterWrapAndDuplicateProduceOneCommand() {
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { error("Unexpected restart") }
        val packet = ByteArray(20)
        val decoder = ControlDecoder()
        packet[9] = -1
        assertNull(decoder.decode(packet))
        packet[9] = 0
        val event = requireNotNull(decoder.decode(packet))
        assertTrue(event.musicPrev)
        skips.dispatch(event.musicNext, 5_000)
        assertNull(decoder.decode(packet))
        skips.dispatch(forward = false, now = 5_120)
        assertEquals(listOf("previous"), commands)
        skips.dispatch(forward = false, now = 7_799)
        assertEquals(listOf("previous"), commands)
        skips.dispatch(forward = false, now = 7_800)
        skips.dispatch(forward = true, now = 8_299)
        assertEquals(listOf("previous", "previous"), commands)
        skips.dispatch(forward = true, now = 8_300)
        skips.reset()
        skips.dispatch(forward = false, now = 8_400)
        assertEquals(listOf("previous", "previous", "next", "previous"), commands)
    }

    @Test
    fun recordedDirectionChangeSurvivesTheSkipGuard() {
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") }) { commands.add("restart") }
        skips.dispatch(false, 188_568L, 60_000L)
        skips.dispatch(false, 192_237L, 3_669L)
        skips.dispatch(true, 195_867L)
        skips.dispatch(true, 201_889L)
        assertEquals(listOf("restart", "previous", "next", "next"), commands)
    }

    @Test
    fun missingFutureAndPausedTimestampsDoNotAdvancePlayback() {
        assertEquals(400L, playbackPositionMs(400, 0, 99_000, 1f, true))
        assertEquals(400L, playbackPositionMs(400, 5_000, 4_000, 1f, true))
        assertEquals(400L, playbackPositionMs(400, 100, 4_000, 1f, false))
        assertEquals(0L, playbackPositionMs(-1, 100, 4_000, 1f, true))
    }

    @Test
    fun validPlaybackUsesReportedSpeed() {
        assertEquals(1_600L, playbackPositionMs(100, 500, 1_500, 1.5f, true))
        assertEquals(100L, playbackPositionMs(100, 500, 1_500, 0f, true))
    }

    @Test
    fun lcdTimesSaturateInsteadOfWrapping() {
        val frame = PulsarProtocol.buildMediaFrame(null, null, null, -1, 72_000, 2)
        assertEquals(listOf(0, 0, 255, 255, 2), frame.takeLast(5).map { it.toInt() and 255 })
    }

    @Test
    fun playerAndSeekPreviewUseTheSameMinuteBoundaries() {
        assertEquals("0:00", formatSeconds(0))
        assertEquals("0:59", formatSeconds(59))
        assertEquals("1:00", formatSeconds(60))
        assertEquals("62:07", formatSeconds(3727))
    }
}

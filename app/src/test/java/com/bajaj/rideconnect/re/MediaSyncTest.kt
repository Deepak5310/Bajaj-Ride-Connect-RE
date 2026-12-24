package com.bajaj.rideconnect.re

import android.media.AudioManager
import com.bajaj.rideconnect.re.PulsarProtocol.Call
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
    fun onlyAnActiveCallUsesVoiceVolume() {
        assertEquals(AudioManager.STREAM_MUSIC, volumeStream(Call.INCOMING))
        assertEquals(AudioManager.STREAM_MUSIC, volumeStream(Call.OUTGOING))
        assertEquals(AudioManager.STREAM_VOICE_CALL, volumeStream(Call.ACTIVE))
        assertEquals(AudioManager.STREAM_MUSIC, volumeStream(Call.IDLE))
    }

    @Test
    fun voiceVolumeRespectsNonZeroMinimumAndCoarseSteps() {
        val voice = VolumeScale(1, 5)
        assertEquals(0, voice.tenths(1))
        assertEquals(10, voice.tenths(5))
        assertEquals(5, voice.tenths(3))
        assertEquals(1, voice.step(0, 5))
        assertEquals(4, voice.step(9, 10))
        assertEquals(2, voice.step(1, 0))
        assertEquals(5, voice.step(10, 9))
        assertEquals(8, VolumeScale(0, 15).step(5, 4))
        assertEquals(0, VolumeScale(0, 0).tenths(0))
    }

    @Test
    fun rapidVoiceStepsNeverReverseDirectionBeforePhoneReadback() {
        val voice = VolumeScale(1, 5)
        val up = (1..10).map { voice.step(it, it - 1) }
        val down = (9 downTo 0).map { voice.step(it, it + 1) }
        assertEquals(up.sorted(), up)
        assertEquals(down.sortedDescending(), down)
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
    fun releasePulseCannotMuteHighVolumeOrUndoAnUpStep() {
        assertFalse(press(0, 100))
        volume.fromPhone(0)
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
    fun rapidStepsMoveThePhoneReadbackDeadline() {
        press(4, 100)
        press(5, 400)
        assertEquals(300L, volume.remainingDelay(600))
        assertEquals(0L, volume.remainingDelay(900))
        assertTrue(volume.fromPhone(7))
        assertFalse(volume.fromPhone(7))
        assertEquals(7, volume.level)
    }

    @Test
    fun previousCounterWrapAndDuplicateProduceOneCommand() {
        val commands = mutableListOf<String>()
        val skips = TrackSkips({ commands.add("next") }, { commands.add("previous") })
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
        skips.dispatch(forward = true, now = 8_999)
        assertEquals(listOf("previous"), commands)
        skips.dispatch(forward = true, now = 9_000)
        skips.dispatch(forward = true, now = 11_800)
        skips.reset()
        skips.dispatch(forward = false, now = 11_900)
        assertEquals(listOf("previous", "next", "next", "previous"), commands)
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

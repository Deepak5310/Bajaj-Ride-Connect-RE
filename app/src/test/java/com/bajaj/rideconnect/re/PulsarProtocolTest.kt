package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import kotlin.random.Random

class PulsarProtocolTest {

    private val decoder = ControlDecoder()

    @Test
    fun switchFramesToggleOnEachMediaPressAndIgnoreRepeats() {
        val controls = ControlDecoder()
        val frame = "0100000000000000000000000000000000FFFFFF000000000000".hexToByteArray()
        assertNull(controls.decode(frame))
        for (index in 6..9) {
            for (bit in listOf(1, 0)) {
                frame[index] = bit.toByte()
                val action = requireNotNull(controls.decode(frame))
                assertEquals(index == 6, action.musicPlay)
                assertEquals(index == 7, action.musicPause)
                assertEquals(index == 8, action.musicNext)
                assertEquals(index == 9, action.musicPrev)
                assertFalse(action.volumeChanged)
                assertNull(controls.decode(frame))
            }
        }
        frame[8] = 1
        frame[9] = 1
        assertFalse(requireNotNull(controls.decode(frame)).hasAction())
        frame.fill(0)
        assertFalse(requireNotNull(controls.decode(frame)).hasAction())
    }

    @Test
    fun testBatteryLevelCalculation() {
        assertEquals(0, PulsarProtocol.getBatteryLevel(0))
        assertEquals(0, PulsarProtocol.getBatteryLevel(19))
        assertEquals(1, PulsarProtocol.getBatteryLevel(20))
        assertEquals(1, PulsarProtocol.getBatteryLevel(39))
        assertEquals(2, PulsarProtocol.getBatteryLevel(40))
        assertEquals(3, PulsarProtocol.getBatteryLevel(60))
        assertEquals(4, PulsarProtocol.getBatteryLevel(80))
        assertEquals(4, PulsarProtocol.getBatteryLevel(100))
        assertEquals(0, PulsarProtocol.getBatteryLevel(-10))
        assertEquals(4, PulsarProtocol.getBatteryLevel(150))
    }

    @Test
    fun testBuildCompactTelemetryFrameStructure() {
        val frame = PulsarProtocol.buildCompactTelemetryFrame(
            batteryPercent = 85,
            volumeLevel = 7,
            isHeadset = true,
            seqCounter = 0x2A.toByte()
        )

        assertEquals(55, frame.size)

        val byte0 = frame[0].toInt() and 0xFF
        assertTrue("Byte 0 should have 0xC0 marker bits set", (byte0 and 0xC0) == 0xC0)
        assertEquals("Headset bit should be set in bit 4", 1, (byte0 shr 4) and 0x01)
        assertEquals("Volume should be 7 in lower nibble", 7, byte0 and 0x0F)

        val byte1 = frame[1].toInt() and 0xFF
        val batteryLevel = (byte1 shr 3) and 0x07
        assertEquals("Battery level for 85% should be 4", 4, batteryLevel)

        val byte2 = frame[2].toInt() and 0xFF
        assertEquals("Signal bars should be 4", 4, byte2 and 0x07)

        assertEquals(1, frame[4].toInt())
        assertEquals(0x2A.toByte(), frame[53])
        assertEquals(0x2A.toByte(), frame[54])
    }

    @Test
    fun batteryUpdatesLeaveSignalFixedAndUnusedFieldsIdle() {
        for (bars in 0..4) {
            val frame = PulsarProtocol.buildCompactTelemetryFrame(batteryPercent = bars * 20)
            assertEquals(bars shl 3, frame[1].toInt())
            assertEquals(4, frame[2].toInt())
            assertEquals(0, frame[3].toInt())
            assertEquals(1, frame[4].toInt())
            assertTrue(frame.slice(5..52).all { it.toInt() == 0 })
        }
    }

    @Test
    fun testBuildCompactTelemetryFrameVolumeClamping() {
        val frameUnder = PulsarProtocol.buildCompactTelemetryFrame(
            batteryPercent = 50, volumeLevel = -5, isHeadset = false
        )
        assertEquals(0, frameUnder[0].toInt() and 0x0F)

        val frameOver = PulsarProtocol.buildCompactTelemetryFrame(
            batteryPercent = 50, volumeLevel = 15, isHeadset = false
        )
        assertEquals(10, frameOver[0].toInt() and 0x0F)
    }

    @Test
    fun testBuildMediaFrameStructure() {
        val title = "Starboy"
        val artist = "The Weeknd"
        val album = "Starboy"
        val posSec = 75
        val durSec = 230
        val playbackState = 1

        val frame = PulsarProtocol.buildMediaFrame(
            title = title,
            artist = artist,
            album = album,
            positionSec = posSec,
            durationSec = durSec,
            playbackState = playbackState
        )

        assertEquals(105, frame.size)
        assertEquals(0x01.toByte(), frame[0])

        val titleLen = frame[1].toInt() and 0xFF
        assertEquals(title.length, titleLen)
        val extractedTitle = String(frame, 2, titleLen, StandardCharsets.UTF_8)
        assertEquals(title, extractedTitle)

        val artistLen = frame[34].toInt() and 0xFF
        assertEquals(artist.length, artistLen)
        val extractedArtist = String(frame, 35, artistLen, StandardCharsets.UTF_8)
        assertEquals(artist, extractedArtist)

        val albumLen = frame[67].toInt() and 0xFF
        assertEquals(album.length, albumLen)
        val extractedAlbum = String(frame, 68, albumLen, StandardCharsets.UTF_8)
        assertEquals(album, extractedAlbum)

        val extractedPos = ((frame[100].toInt() and 0xFF) shl 8) or (frame[101].toInt() and 0xFF)
        assertEquals(posSec, extractedPos)

        val extractedDur = ((frame[102].toInt() and 0xFF) shl 8) or (frame[103].toInt() and 0xFF)
        assertEquals(durSec, extractedDur)

        assertEquals(playbackState, frame[104].toInt() and 0xFF)
    }

    @Test
    fun mediaFieldsKeepTheLongestCompleteUtf8Prefix() {
        val random = Random(37)
        val symbols = listOf("a", " ", "é", "क", "ि", "🎵", "🏍")
        fun verify(title: String?, artist: String?, album: String?) {
            val frame = PulsarProtocol.buildMediaFrame(title, artist, album, 60, 300, 2)
            listOf(title, artist, album).forEachIndexed { index, field ->
                val offset = 1 + index * 33
                val size = frame[offset].toInt()
                assertTrue(size in 0..32)
                val decoded = frame.decodeToString(offset + 1, offset + 1 + size, throwOnInvalidSequence = true)
                val original = field.orEmpty()
                assertTrue(original.startsWith(decoded))
                if (decoded.length < original.length) {
                    val next = Character.offsetByCodePoints(original, decoded.length, 1)
                    assertTrue(original.substring(0, next).encodeToByteArray().size > 32)
                }
                assertTrue((size until 32).all { frame[offset + 1 + it] == 0.toByte() })
            }
        }

        verify("नमस्ते दुनिया नमस्ते दुनिया नमस्ते दुनिया", null, null)
        verify("a".repeat(32), "b".repeat(28) + "🎵", "c".repeat(29) + "🎵")
        fun randomField() = buildString { repeat(random.nextInt(70)) { append(symbols.random(random)) } }
        repeat(2_000) { verify(randomField(), randomField(), randomField()) }
    }

    @Test
    fun testHandlebarPacketParsingAndBaselineInitialization() {
        val initialPacket = ByteArray(20) { 0 }
        initialPacket[0] = 0x05 // Volume 5
        initialPacket[6] = 0x10 // Play ctr 16
        initialPacket[7] = 0x02 // Pause ctr 2
        initialPacket[8] = 0x07 // Next ctr 7
        initialPacket[9] = 0x01 // Prev ctr 1
        initialPacket[10] = 0x00 // Stop ctr 0

        val firstResult = decoder.decode(initialPacket)
        assertNull("First packet primes baseline and must return null", firstResult)

        val duplicateResult = decoder.decode(initialPacket)
        assertNull("Duplicate identical packet must return null", duplicateResult)

        val nextPacket = initialPacket.clone()
        nextPacket[8] = 0x08 // Next ctr incremented to 8
        val nextResult = decoder.decode(nextPacket)
        assertNotNull(nextResult)
        assertTrue(nextResult!!.musicNext)
        assertFalse(nextResult.musicPrev)
        assertFalse(nextResult.musicPlay)
        assertFalse(nextResult.volumeChanged)
    }

    @Test
    fun testHandlebarVolumeChangeParsing() {
        val initialPacket = ByteArray(20) { 0 }
        initialPacket[0] = 0x04
        decoder.decode(initialPacket)

        val volUpPacket = initialPacket.clone()
        volUpPacket[0] = 0x05
        val volResult = decoder.decode(volUpPacket)
        assertNotNull(volResult)
        assertTrue(volResult!!.volumeChanged)
        assertEquals(5, volResult.volumeLevel)
    }

    @Test
    fun testAuthoritativeVolumeSyncAfterPulseRejection() {
        val baseline = ByteArray(20) { 0 }
        baseline[0] = 0x03
        decoder.decode(baseline)

        // Cluster emits release pulse 0
        val pulsePacket = baseline.clone()
        pulsePacket[0] = 0x00
        val pulseResult = decoder.decode(pulsePacket)
        assertNotNull(pulseResult)
        assertTrue(pulseResult!!.volumeChanged)
        assertEquals(0, pulseResult.volumeLevel)

        // MediaStateListener rejects the pulse and calls syncAuthoritativeVolume(3)
        decoder.syncAuthoritativeVolume(3)

        // Rider later intentionally steps down to 0
        val realMutePacket = baseline.clone()
        realMutePacket[0] = 0x00
        val realMuteResult = decoder.decode(realMutePacket)
        assertNotNull("Intentional mute to 0 must be parsed after authoritative resync", realMuteResult)
        assertTrue(realMuteResult!!.volumeChanged)
        assertEquals(0, realMuteResult.volumeLevel)
    }

    @Test
    fun dismissRequiresOneFreshUnambiguousPress() {
        val packet = ByteArray(20)
        packet[2] = -1
        assertNull(decoder.decode(packet))
        packet[2] = 0
        assertTrue(decoder.decode(packet)!!.dismissHud)
        assertNull(decoder.decode(packet))
        packet[1]++
        assertFalse(decoder.decode(packet)!!.hasAction())
        packet[1]++
        packet[2]++
        assertFalse(decoder.decode(packet)!!.hasAction())
        packet[2] = 4
        assertFalse(decoder.decode(packet)!!.hasAction())
        packet[2]++
        assertNull(ControlDecoder().decode(packet))
    }

    @Test
    fun jumpsAndConflictingActionsRebaseWithoutTriggering() {
        val frame = ByteArray(20)
        frame[8] = 13
        decoder.decode(frame)
        frame[8] = 0
        assertFalse(requireNotNull(decoder.decode(frame)).hasAction())
        frame[8]++
        assertTrue(requireNotNull(decoder.decode(frame)).musicNext)
        frame[7] = 3
        assertFalse(requireNotNull(decoder.decode(frame)).hasAction())
        frame[6]++
        frame[7]++
        assertFalse(requireNotNull(decoder.decode(frame)).hasAction())
        frame[1]++
        frame[9]++
        assertFalse(requireNotNull(decoder.decode(frame)).hasAction())
        frame[2]++
        frame[3]++
        assertFalse(requireNotNull(decoder.decode(frame)).hasAction())
        frame[6]++
        assertTrue(requireNotNull(decoder.decode(frame)).musicPlay)
    }

    @Test
    fun singleStepsWrapAndAckAtByteBoundaries() {
        val frame = ByteArray(20)
        val acks = ControlAcks()
        decoder.decode(frame)
        repeat(256) {
            frame[6]++
            val event = requireNotNull(decoder.decode(frame))
            assertTrue(event.musicPlay)
            assertTrue(acks.receive(event, frame))
            val status = PulsarProtocol.buildCompactTelemetryFrame(80, acks = acks)
            assertEquals(frame[6], status[7])
        }
    }
}

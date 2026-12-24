package com.bajaj.rideconnect.re

import java.nio.charset.StandardCharsets

object PulsarProtocol {

    const val SERVICE_UUID: String = "0010676e-6972-6565-6e69-676e4543544f"
    const val CHAR_TELEMETRY_UUID: String = "0210676e-6972-6565-6e69-676e4543544f"
    const val CHAR_MEDIA_UUID: String = "0610676e-6972-6565-6e69-676e4543544f"
    const val CHAR_CONTROLS_UUID: String = "0a10676e-6972-6565-6e69-676e4543544f"
    const val CCCD_DESCRIPTOR_UUID: String = "00002902-0000-1000-8000-00805f9b34fb"

    internal const val MEDIA_BYTES = 105
    internal const val MIN_CONTROL_BYTES = 11
    private const val MAX_MEDIA_FIELD_BYTES = 32

    fun getBatteryLevel(percent: Int): Int = (percent / 20).coerceIn(0, 4)

    fun buildCompactTelemetryFrame(
        batteryPercent: Int,
        signalBars: Int,
        volumeLevel: Int = 5,
        isHeadset: Boolean = false,
        seqCounter: Byte = 0
    ): ByteArray {
        val frame = ByteArray(55)
        val headsetBit = if (isHeadset) 1 else 0
        val clampedVol = volumeLevel.coerceIn(0, 10)
        frame[0] = ((headsetBit shl 4) or (clampedVol and 0x0F) or 0xC0).toByte()

        val batteryLevel = getBatteryLevel(batteryPercent)
        frame[1] = ((batteryLevel and 0x07) shl 3).toByte()
        frame[2] = (signalBars.coerceIn(0, 4) and 0x07).toByte()
        frame[4] = 1.toByte()

        frame[53] = seqCounter
        frame[54] = seqCounter
        return frame
    }

    fun buildMediaFrame(
        title: String?,
        artist: String?,
        album: String?,
        positionSec: Int,
        durationSec: Int,
        playbackState: Int
    ): ByteArray {
        val frame = ByteArray(MEDIA_BYTES)
        frame[0] = 0x01.toByte()

        writeUtf8Field(frame, lengthOffset = 1, dataOffset = 2, text = title)
        writeUtf8Field(frame, lengthOffset = 34, dataOffset = 35, text = artist)
        writeUtf8Field(frame, lengthOffset = 67, dataOffset = 68, text = album)

        writeSeconds(frame, 100, positionSec)
        writeSeconds(frame, 102, durationSec)
        frame[104] = (playbackState and 0xFF).toByte()

        return frame
    }

    private fun writeSeconds(frame: ByteArray, offset: Int, seconds: Int) {
        val value = seconds.coerceIn(0, 0xFFFF)
        frame[offset] = (value shr 8).toByte()
        frame[offset + 1] = value.toByte()
    }

    private fun writeUtf8Field(
        frame: ByteArray,
        lengthOffset: Int,
        dataOffset: Int,
        text: String?,
        maxBytes: Int = MAX_MEDIA_FIELD_BYTES
    ) {
        if (text.isNullOrEmpty()) return
        val rawBytes = text.toByteArray(StandardCharsets.UTF_8)
        var len = rawBytes.size.coerceAtMost(maxBytes)
        if (rawBytes.size > maxBytes) {
            while (len > 0 && (rawBytes[len].toInt() and 0xC0) == 0x80) {
                len--
            }
        }
        frame[lengthOffset] = len.toByte()
        if (len > 0) {
            System.arraycopy(rawBytes, 0, frame, dataOffset, len)
        }
    }

    data class HandlebarEvent(
        val musicPlay: Boolean = false,
        val musicPause: Boolean = false,
        val musicNext: Boolean = false,
        val musicPrev: Boolean = false,
        val musicStop: Boolean = false,
        val volumeChanged: Boolean = false,
        val volumeLevel: Int = 0
    ) {
        fun hasAction(): Boolean =
            musicPlay || musicPause || musicNext || musicPrev || musicStop || volumeChanged
    }

    private var lastMusicPlayCtr = 0
    private var lastMusicPauseCtr = 0
    private var lastMusicNextCtr = 0
    private var lastMusicPrevCtr = 0
    private var lastMusicStopCtr = 0
    private var lastVolumeNibble = -1
    private var handlebarInitialized = false
    private var lastRawPacket: ByteArray? = null

    @Synchronized
    fun resetHandlebarCounters() {
        handlebarInitialized = false
        lastVolumeNibble = -1
        lastRawPacket = null
    }

    @Synchronized
    fun syncAuthoritativeVolume(vol: Int) {
        lastVolumeNibble = vol
        lastRawPacket = null
    }

    @Synchronized
    fun parseHandlebarPacket(data: ByteArray?): HandlebarEvent? {
        if (data == null || data.size < MIN_CONTROL_BYTES) return null

        val prevRaw = lastRawPacket
        if (prevRaw != null && prevRaw.contentEquals(data)) {
            return null
        }
        lastRawPacket = data.clone()

        val volNibble = data[0].toInt() and 0x0F
        val musicPlay = data[6].toInt() and 0xFF
        val musicPause = data[7].toInt() and 0xFF
        val musicNext = data[8].toInt() and 0xFF
        val musicPrev = data[9].toInt() and 0xFF
        val musicStop = data[10].toInt() and 0xFF

        if (!handlebarInitialized) {
            lastMusicPlayCtr = musicPlay
            lastMusicPauseCtr = musicPause
            lastMusicNextCtr = musicNext
            lastMusicPrevCtr = musicPrev
            lastMusicStopCtr = musicStop
            lastVolumeNibble = volNibble
            handlebarInitialized = true
            return null
        }

        val volChanged = volNibble != lastVolumeNibble
        if (volChanged) lastVolumeNibble = volNibble

        val play = musicPlay != lastMusicPlayCtr
        if (play) lastMusicPlayCtr = musicPlay

        val pause = musicPause != lastMusicPauseCtr
        if (pause) lastMusicPauseCtr = musicPause

        val nextChanged = musicNext != lastMusicNextCtr
        val prevChanged = musicPrev != lastMusicPrevCtr
        val prev = prevChanged && !nextChanged
        if (nextChanged) lastMusicNextCtr = musicNext
        if (prevChanged) lastMusicPrevCtr = musicPrev

        val stop = musicStop != lastMusicStopCtr
        if (stop) lastMusicStopCtr = musicStop

        return HandlebarEvent(
            musicPlay = play,
            musicPause = pause,
            musicNext = nextChanged,
            musicPrev = prev,
            musicStop = stop,
            volumeChanged = volChanged,
            volumeLevel = volNibble
        )
    }
}
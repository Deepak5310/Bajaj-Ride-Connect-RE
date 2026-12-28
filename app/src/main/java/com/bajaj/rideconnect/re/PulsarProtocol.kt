package com.bajaj.rideconnect.re

object PulsarProtocol {

    private const val OTC_SUFFIX = "10676e-6972-6565-6e69-676e4543544f"
    const val SERVICE_UUID = "00$OTC_SUFFIX"
    const val CHAR_TELEMETRY_UUID = "02$OTC_SUFFIX"
    const val CHAR_MEDIA_UUID = "06$OTC_SUFFIX"
    const val CHAR_CONTROLS_UUID = "0a$OTC_SUFFIX"
    const val CCCD_DESCRIPTOR_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    internal const val MEDIA_BYTES = 105
    internal const val MIN_CONTROL_BYTES = 11
    private const val MAX_MEDIA_FIELD_BYTES = 32

    fun getBatteryLevel(percent: Int): Int = (percent / 20).coerceIn(0, 4)

    internal fun buildCompactTelemetryFrame(
        batteryPercent: Int,
        volumeLevel: Int = 5,
        isHeadset: Boolean = false,
        seqCounter: Byte = 0,
        acks: ControlAcks? = null
    ): ByteArray {
        val frame = ByteArray(55)
        val headsetBit = if (isHeadset) 1 else 0
        val clampedVol = volumeLevel.coerceIn(0, 10)
        frame[0] = ((headsetBit shl 4) or (clampedVol and 0x0F) or 0xC0).toByte()

        frame[1] = (getBatteryLevel(batteryPercent) shl 3).toByte()
        frame[2] = 4 // Fixed signal gauge. No cellular data is collected.
        frame[4] = 1 // Idle flag required by the compact layout.
        acks?.writeTo(frame)

        frame[53] = seqCounter
        frame[54] = seqCounter
        return frame
    }

    fun buildMediaFrame(title: String?, artist: String?, album: String?, positionSec: Int, durationSec: Int, playbackState: Int): ByteArray {
        val frame = ByteArray(MEDIA_BYTES)
        frame[0] = 0x01.toByte()

        writeUtf8Field(frame, lengthOffset = 1, dataOffset = 2, text = title)
        writeUtf8Field(frame, lengthOffset = 34, dataOffset = 35, text = artist)
        writeUtf8Field(frame, lengthOffset = 67, dataOffset = 68, text = album)

        updateMediaPlayback(frame, positionSec, durationSec, playbackState)
        return frame
    }

    internal fun updateMediaPlayback(frame: ByteArray, positionSec: Int, durationSec: Int, playbackState: Int) {
        writeSeconds(frame, 100, positionSec)
        writeSeconds(frame, 102, durationSec)
        frame[104] = (playbackState and 0xFF).toByte()
    }

    private fun writeSeconds(frame: ByteArray, offset: Int, seconds: Int) {
        val value = seconds.coerceIn(0, 0xFFFF)
        frame[offset] = (value shr 8).toByte()
        frame[offset + 1] = value.toByte()
    }

    private fun writeUtf8Field(frame: ByteArray, lengthOffset: Int, dataOffset: Int, text: String?) {
        if (text.isNullOrEmpty()) return
        val rawBytes = text.toByteArray()
        var len = rawBytes.size.coerceAtMost(MAX_MEDIA_FIELD_BYTES)
        // Back up to a UTF-8 character boundary if the field cuts through a code point.
        while (len in 1 until rawBytes.size && (rawBytes[len].toInt() and 0xC0) == 0x80) {
            len--
        }
        frame[lengthOffset] = len.toByte()
        rawBytes.copyInto(frame, destinationOffset = dataOffset, endIndex = len)
    }

    data class HandlebarEvent(
        val dismissHud: Boolean = false,
        val musicPlay: Boolean = false,
        val musicPause: Boolean = false,
        val musicNext: Boolean = false,
        val musicPrev: Boolean = false,
        val bothSkips: Boolean = false,
        val musicStop: Boolean = false,
        val volumeChanged: Boolean = false,
        val volumeLevel: Int = 0
    ) {
        fun hasAction(): Boolean = dismissHud || musicPlay || musicPause || musicNext || musicPrev || musicStop || volumeChanged
    }
}

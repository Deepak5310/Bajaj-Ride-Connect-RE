package com.bajaj.rideconnect.re

import java.nio.charset.StandardCharsets

object PulsarProtocol {

    private const val OTC_SUFFIX = "10676e-6972-6565-6e69-676e4543544f"
    const val SERVICE_UUID = "00$OTC_SUFFIX"
    const val CHAR_NAV_UUID = "01$OTC_SUFFIX"
    const val CHAR_TELEMETRY_UUID = "02$OTC_SUFFIX"
    const val CHAR_MISSED_UUID = "03$OTC_SUFFIX"
    const val CHAR_ALERT_UUID = "04$OTC_SUFFIX"
    const val CHAR_MEDIA_UUID = "06$OTC_SUFFIX"
    const val CHAR_CONTROLS_UUID = "0a$OTC_SUFFIX"
    const val CCCD_DESCRIPTOR_UUID: String = "00002902-0000-1000-8000-00805f9b34fb"

    internal const val MEDIA_BYTES = 105
    internal const val MIN_CONTROL_BYTES = 11
    private const val MAX_MEDIA_FIELD_BYTES = 32

    fun getBatteryLevel(percent: Int): Int = (percent / 20).coerceIn(0, 4)

    enum class Call(val code: Int) { IDLE(0), INCOMING(1), OUTGOING(2), ACTIVE(3) }

    data class Alerts(
        val call: Call = Call.IDLE,
        val caller: String? = null,
        val missed: Int = 0,
        val messages: Int = 0
    )

    fun buildCompactTelemetryFrame(
        batteryPercent: Int,
        signalBars: Int,
        volumeLevel: Int = 5,
        isHeadset: Boolean = false,
        seqCounter: Byte = 0,
        alerts: Alerts = Alerts()
    ): ByteArray {
        val frame = ByteArray(55)
        val headsetBit = if (isHeadset) 1 else 0
        val clampedVol = volumeLevel.coerceIn(0, 10)
        frame[0] = ((headsetBit shl 4) or (clampedVol and 0x0F) or 0xC0).toByte()

        val batteryLevel = getBatteryLevel(batteryPercent)
        frame[1] = ((batteryLevel shl 3) or alerts.call.code).toByte()
        frame[2] = (signalBars.coerceIn(0, 4) and 0x07).toByte()
        if (alerts.call == Call.ACTIVE) frame[3] = 1 else frame[4] = 1
        frame[13] = alerts.missed.coerceIn(0, 255).toByte()
        frame[15] = alerts.messages.coerceIn(0, 255).toByte()
        if (alerts.call != Call.IDLE && !alerts.caller.isNullOrBlank()) {
            frame[18] = 1
            writeUtf8Field(frame, 20, 21, alerts.caller, 30)
        }

        frame[53] = seqCounter
        frame[54] = seqCounter
        return frame
    }

    enum class AlertType(val code: Byte, val length: Int) {
        MISSED_CALL(1, 74), SMS(1, 40), WHATSAPP(2, 40)
    }

    fun buildAlertFrame(type: AlertType, sender: String): ByteArray {
        val frame = ByteArray(type.length)
        frame[0] = type.code
        writeUtf8Field(frame, 1, 2, sender)
        return frame
    }

    internal fun buildTurnFrame(turn: Turn?): ByteArray {
        val frame = ByteArray(48)
        if (turn == null) return frame
        fun distance(offset: Int, meters: Int): Int {
            val metric = meters < 1000
            val whole = if (metric) meters else meters / 1000
            frame[offset] = if (metric) 0 else (meters % 1000 / 10).toByte()
            frame[offset + 2] = whole.toByte()
            frame[offset + 3] = (whole shr 8).toByte()
            return if (metric) 1 else 0
        }

        val hour = turn.arrivalMinutes / 60
        val pm = if (hour >= 12) 0x80 else 0
        frame[0] = (1 or (distance(2, turn.stepMeters) shl 4) or pm).toByte()
        frame[1] = turn.glyph.code.toByte()
        frame[6] = (turn.arrivalMinutes % 60).toByte()
        frame[7] = (((hour + 11) % 12 + 1) or (turn.exit shl 4)).toByte()
        frame[12] = (4 or distance(8, turn.remainingMeters)).toByte()
        writeUtf8Field(frame, 14, 15, turn.street, 31)
        frame[47] = frame.sum().toByte()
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
        val acceptCall: Boolean = false,
        val rejectOrDismiss: Boolean = false,
        val musicPlay: Boolean = false,
        val musicPause: Boolean = false,
        val musicNext: Boolean = false,
        val musicPrev: Boolean = false,
        val musicStop: Boolean = false,
        val volumeChanged: Boolean = false,
        val volumeLevel: Int = 0
    ) {
        fun hasAction(): Boolean =
            acceptCall || rejectOrDismiss || musicPlay || musicPause || musicNext || musicPrev || musicStop || volumeChanged
    }

    private var lastVolumeNibble = -1
    private var lastRawPacket: ByteArray? = null

    @Synchronized
    fun resetHandlebarCounters() {
        lastVolumeNibble = -1
        lastRawPacket = null
    }

    @Synchronized
    fun syncAuthoritativeVolume(vol: Int) {
        lastVolumeNibble = vol
    }

    @Synchronized
    fun parseHandlebarPacket(data: ByteArray?): HandlebarEvent? {
        if (data == null || data.size < MIN_CONTROL_BYTES) return null

        val previous = lastRawPacket
        val volNibble = data[0].toInt() and 0x0F
        val volumeChanged = volNibble != lastVolumeNibble
        if (!volumeChanged && previous != null && previous.contentEquals(data)) return null

        lastVolumeNibble = volNibble
        lastRawPacket = data.clone()
        if (previous == null) return null

        fun delta(index: Int) = (data[index] - previous[index]) and 0xFF
        val next = delta(8) != 0
        // Require an unambiguous single press for call control, including 255 -> 0.
        return HandlebarEvent(
            acceptCall = delta(1) == 1 && delta(2) == 0,
            rejectOrDismiss = delta(2) == 1 && delta(1) == 0,
            musicPlay = delta(6) != 0,
            musicPause = delta(7) != 0,
            musicNext = next,
            musicPrev = !next && delta(9) != 0,
            musicStop = delta(10) != 0,
            volumeChanged = volumeChanged,
            volumeLevel = volNibble
        )
    }
}
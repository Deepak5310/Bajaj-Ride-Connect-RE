package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.PulsarProtocol.HandlebarEvent

/** Each live link and offline replay has its own packet baseline. */
internal class ControlDecoder {
    private var lastVolumeNibble = -1
    private var lastRawPacket: ByteArray? = null

    fun syncAuthoritativeVolume(vol: Int) {
        lastVolumeNibble = vol
    }

    fun decode(data: ByteArray): HandlebarEvent? {
        if (data.size < PulsarProtocol.MIN_CONTROL_BYTES) return null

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
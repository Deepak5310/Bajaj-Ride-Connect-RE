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
        // Rebase on a jump or reset. A single 255 -> 0 step is a valid press.
        if (delta(1) > 1 || delta(2) > 1 || delta(3) > 1 || (6..10).any { delta(it) > 1 }) {
            return HandlebarEvent()
        }
        val answer = delta(1) == 1
        val reject = delta(2) == 1
        val play = delta(6) == 1
        val pause = delta(7) == 1
        val next = delta(8) == 1
        val prev = delta(9) == 1
        val stop = delta(10) == 1
        val media = play || pause || next || prev || stop
        if (answer || reject || delta(3) != 0) {
            if (answer == reject || delta(3) != 0 || media) return HandlebarEvent()
            return HandlebarEvent(acceptCall = answer, rejectOrDismiss = reject)
        }
        val ambiguous = (play && pause) || ((play || pause) && (next || prev || stop)) ||
            (stop && (next || prev))
        if (ambiguous) return HandlebarEvent()
        return HandlebarEvent(
            musicPlay = play,
            musicPause = pause,
            musicNext = next,
            musicPrev = !next && prev,
            bothSkips = next && prev,
            musicStop = stop,
            volumeChanged = volumeChanged && volNibble <= 10,
            volumeLevel = volNibble
        )
    }
}

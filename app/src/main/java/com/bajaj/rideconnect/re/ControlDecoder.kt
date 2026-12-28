package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.PulsarProtocol.HandlebarEvent

/** Each live link and offline replay has its own packet baseline. */
internal class ControlDecoder {
    private var lastVolumeNibble = -1
    private var lastRawPacket: ByteArray? = null

    private fun ByteArray.isSwitchFrame() = size == 26 && (17..19).all { this[it].toInt() == -1 }

    fun syncAuthoritativeVolume(vol: Int) { lastVolumeNibble = vol }

    fun decode(data: ByteArray): HandlebarEvent? {
        if (data.size < PulsarProtocol.MIN_CONTROL_BYTES) return null

        val previous = lastRawPacket
        if (previous != null && previous.contentEquals(data)) return null
        lastRawPacket = data.clone()
        val volNibble = data[0].toInt() and 0x0F
        if (previous == null) {
            lastVolumeNibble = volNibble
            return null
        }
        // Both reads and notifications can repeat an old level after a phone volume change.
        val volumeChanged = volNibble != lastVolumeNibble && volNibble != (previous[0].toInt() and 0x0F)
        if (volumeChanged) lastVolumeNibble = volNibble

        // Switch frames toggle media bits on each press and return volume to zero on release.
        val switches = data.isSwitchFrame()
        val toggles = switches && previous.isSwitchFrame()
        fun delta(index: Int): Int {
            if (toggles && index in 6..9 && previous[index].toInt() == 1 && data[index].toInt() == 0) { return 1 }
            return (data[index] - previous[index]) and 0xFF
        }
        // Rebase on a jump or reset. A single 255 -> 0 step is a valid press.
        // Changes to unsupported counters also invalidate mixed presses.
        if (delta(1) != 0 || delta(3) != 0 || delta(2) > 1 || (6..10).any { delta(it) > 1 }) { return HandlebarEvent() }
        val play = delta(6) == 1
        val pause = delta(7) == 1
        val next = delta(8) == 1
        val prev = delta(9) == 1
        val stop = delta(10) == 1
        // A switch cluster can restore a single media bit when its markers first appear after reconnect.
        if (toggles && next && prev) return HandlebarEvent()
        if ((switches || (next && prev)) && data.size >= 20 && previous.size >= 20 &&
            (17..19).all { previous[it].toInt() == 0 && data[it].toInt() == -1 }
        ) return HandlebarEvent()
        if (delta(2) == 1) { return HandlebarEvent(dismissHud = !(play || pause || next || prev || stop)) }
        val ambiguous = (play && pause) || ((play || pause) && (next || prev || stop)) || (stop && (next || prev))
        if (ambiguous) return HandlebarEvent()
        return HandlebarEvent(
            musicPlay = play,
            musicPause = pause,
            musicNext = next,
            musicPrev = !next && prev,
            bothSkips = next && prev,
            musicStop = stop,
            volumeChanged = volumeChanged && volNibble <= 10 && !(switches && volNibble == 0),
            volumeLevel = volNibble
        )
    }
}

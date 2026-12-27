package com.bajaj.rideconnect.re

internal class BatteryReading {
    var percent: Int? = null
        private set

    /** Only a change visible on the four-bar gauge needs an extra write. */
    fun update(level: Int, scale: Int): Boolean {
        if (scale <= 0 || level !in 0..scale) return false
        val previous = percent
        val current = (level * 100L / scale).toInt()
        percent = current
        return previous == null || PulsarProtocol.getBatteryLevel(previous) != PulsarProtocol.getBatteryLevel(current)
    }
}

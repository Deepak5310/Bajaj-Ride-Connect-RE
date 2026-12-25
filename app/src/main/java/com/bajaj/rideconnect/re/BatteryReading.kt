package com.bajaj.rideconnect.re

internal class BatteryReading {
    var percent: Int? = null
        private set

    private var low = false

    fun lowBatteryAlert(plugged: Boolean): Int? {
        val level = percent ?: return null
        val wasLow = low
        low = !plugged && level <= 15
        return level.takeIf { low && !wasLow }
    }

    /** Only a change visible on the four-bar gauge needs an extra write. */
    fun update(level: Int, scale: Int): Boolean {
        if (scale <= 0 || level !in 0..scale) return false
        val previous = percent
        val current = (level * 100L / scale).toInt()
        percent = current
        return previous == null || PulsarProtocol.getBatteryLevel(previous) != PulsarProtocol.getBatteryLevel(current)
    }
}

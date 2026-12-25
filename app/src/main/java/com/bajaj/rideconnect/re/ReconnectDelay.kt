package com.bajaj.rideconnect.re

internal class ReconnectDelay {
    private var delay = INITIAL_MS

    val atLimit: Boolean get() = delay == MAX_MS
    val isBackingOff: Boolean get() = delay > INITIAL_MS

    fun next(): Long {
        val current = delay
        delay = (delay * 2).coerceAtMost(MAX_MS)
        return current
    }

    fun reset() {
        delay = INITIAL_MS
    }

    private companion object {
        const val MAX_MS = 60_000L
        const val INITIAL_MS = 3_500L
    }
}

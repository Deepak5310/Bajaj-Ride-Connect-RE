package com.bajaj.rideconnect.re

internal class ReconnectDelay {
    private var delay = INITIAL_MS

    val isBackingOff: Boolean get() = delay > INITIAL_MS

    fun next(): Long {
        val current = delay
        delay = (delay * 2).coerceAtMost(60_000L)
        return current
    }

    fun reset() {
        delay = INITIAL_MS
    }

    private companion object {
        const val INITIAL_MS = 3_500L
    }
}

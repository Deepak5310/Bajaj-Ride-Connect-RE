package com.bajaj.rideconnect.re

internal class ReconnectPolicy {
    private enum class Attempt { NORMAL, RECONNECT, QUICK_RETRY, SCAN }

    private var attempt = Attempt.NORMAL
    private var delay = INITIAL_MS

    val atLimit: Boolean get() = delay == MAX_MS
    val isBackingOff: Boolean get() = delay > INITIAL_MS

    fun directAddress(saved: String?, canScan: Boolean, paired: () -> String?): String? {
        if (attempt == Attempt.SCAN && canScan) return null
        if ((attempt == Attempt.RECONNECT || attempt == Attempt.QUICK_RETRY) && !saved.isNullOrEmpty()) return saved
        return paired() ?: saved?.takeUnless { canScan }
    }

    fun next(phase: LinkPhase): Long {
        // A power-cycled cluster can reconnect before its GATT service is ready.
        attempt = when (phase) {
            LinkPhase.LINKED -> Attempt.RECONNECT
            LinkPhase.CONNECTING -> if (attempt == Attempt.RECONNECT) Attempt.QUICK_RETRY else Attempt.SCAN
            else -> Attempt.NORMAL
        }
        if (attempt == Attempt.QUICK_RETRY) return 2_000L

        val current = delay
        delay = (delay * 2).coerceAtMost(MAX_MS)
        return current
    }

    fun reset() {
        attempt = Attempt.NORMAL
        delay = INITIAL_MS
    }

    private companion object {
        const val MAX_MS = 60_000L
        const val INITIAL_MS = 3_500L
    }
}

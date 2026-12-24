package com.bajaj.rideconnect.re

/** Cluster levels are tenths. The phone may have a different number of steps. */
internal class VolumeSync(initialLevel: Int) {
    var level = initialLevel
        private set
    private var ignoreMuteUntil = 0L
    private var settleUntil = 0L

    fun fromCluster(request: Int, now: Long, apply: (Int) -> Boolean): Boolean {
        if (request !in 0..10 || request == level) return false
        if (request == 0 && (level > 1 || now < ignoreMuteUntil)) return false
        if (!apply(request)) return false
        ignoreMuteUntil = if (request > level) now + 1_200L else 0L
        settleUntil = now + 500L
        level = request
        return true
    }

    fun remainingDelay(now: Long): Long = (settleUntil - now).coerceAtLeast(0L)

    fun fromPhone(actual: Int): Boolean {
        if (level == actual) return false
        level = actual
        ignoreMuteUntil = 0L
        return true
    }
}

internal class TrackSkips(private val next: () -> Unit, private val previous: () -> Unit) {
    private var lastSkip: Long? = null
    private var lastForward = false

    fun reset() {
        lastSkip = null
    }

    fun dispatch(forward: Boolean, now: Long) {
        val last = lastSkip
        // Match the original handlebar guard. HUD taps bypass this filter.
        val quietPeriod = if (lastForward == forward) 2_800L else 4_000L
        if (last != null && now - last < quietPeriod) return
        lastForward = forward
        lastSkip = now
        if (forward) next() else previous()
    }
}

internal fun playbackPositionMs(
    position: Long, updatedAt: Long, now: Long, speed: Float, playing: Boolean
): Long {
    if (position < 0) return 0
    if (!playing || updatedAt <= 0 || updatedAt >= now || !speed.isFinite()) return position
    return (position + ((now - updatedAt) * speed).toLong()).coerceAtLeast(0L)
}

internal fun formatSeconds(seconds: Int): String {
    val minutes = seconds / 60
    val remainder = seconds % 60
    return "$minutes:" + remainder.toString().padStart(2, '0')
}

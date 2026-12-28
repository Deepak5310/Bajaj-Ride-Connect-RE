package com.bajaj.rideconnect.re

import kotlin.math.roundToInt

/** One instance per link. Metadata callbacks can repeat the same frame between progress ticks. */
internal class ClusterMedia(private val enqueue: (ByteArray) -> Unit, private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var lastFrame: ByteArray? = null
    private var lastTitle = ""
    private var lastArtist = ""
    private var lastAlbum = ""
    private var lastSentMs = 0L

    fun send(title: String, artist: String, album: String, position: Int, duration: Int, state: Int) {
        val previous = lastFrame
        val frame = if (previous != null && title == lastTitle && artist == lastArtist && album == lastAlbum) {
            // A pending GATT write may still own the previous frame.
            previous.copyOf().also { PulsarProtocol.updateMediaPlayback(it, position, duration, state) }
        } else {
            lastTitle = title
            lastArtist = artist
            lastAlbum = album
            PulsarProtocol.buildMediaFrame(title, artist, album, position, duration, state)
        }
        val now = nowMs()
        if (now - lastSentMs < 1_000L && frame.contentEquals(previous)) return
        lastFrame = frame
        lastSentMs = now
        enqueue(frame)
    }
}

internal class VolumeScale(private val min: Int, private val max: Int) {
    fun tenths(step: Int): Int {
        if (max <= min) return 0
        return ((step - min) * 10.0 / (max - min)).roundToInt().coerceIn(0, 10)
    }

    fun step(level: Int, previous: Int): Int {
        if (max <= min) return min
        val target = min + (level * (max - min) / 10.0).roundToInt()
        // Coarse volume ranges can round the first press back to the same step.
        // During a rapid sequence, keep following the requested absolute levels.
        val delta = if (tenths(target) == previous) level.compareTo(previous) else 0
        return (target + delta).coerceIn(min, max)
    }
}

/** Cluster levels are tenths. Android may have a different number of steps. */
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

    fun fromSystem(actual: Int): Boolean {
        if (level == actual) return false
        level = actual
        ignoreMuteUntil = 0L
        return true
    }
}

internal class TrackSkips(private val next: () -> Unit, private val previous: () -> Unit, private val restart: () -> Unit) {
    private var lastSkip: Long? = null
    private var lastForward = false
    private var restarted = false

    fun reset() {
        lastSkip = null
        restarted = false
    }

    fun dispatch(forward: Boolean, now: Long, seekablePositionMs: Long? = null, positionUpdatedAt: Long = 0L) {
        val last = lastSkip
        val quietPeriod = if (lastForward != forward || restarted) 500L else REPEAT_GUARD_MS
        if (last != null && now - last < quietPeriod) return
        // A rapid Down can arrive before the player publishes the new track or seek position.
        val stalePosition = last != null && positionUpdatedAt <= last && now - last < REPEAT_GUARD_MS
        lastForward = forward
        lastSkip = now
        restarted = !forward && !stalePosition && seekablePositionMs != null && seekablePositionMs >= 5_000L
        when {
            forward -> next()
            restarted -> restart()
            else -> previous()
        }
    }

    private companion object {
        const val REPEAT_GUARD_MS = 2_800L
    }
}

internal fun needsProgress(playing: Boolean, timelineVisible: Boolean, linked: Boolean) = playing && (timelineVisible || linked)

internal fun playbackPositionMs(position: Long, updatedAt: Long, now: Long, speed: Float, playing: Boolean): Long {
    if (position < 0) return 0
    if (!playing || updatedAt <= 0 || updatedAt >= now || !speed.isFinite()) return position
    return (position + ((now - updatedAt) * speed).toLong()).coerceAtLeast(0L)
}

internal fun formatSeconds(seconds: Int): String {
    val minutes = seconds / 60
    val remainder = seconds % 60
    return "$minutes:" + remainder.toString().padStart(2, '0')
}

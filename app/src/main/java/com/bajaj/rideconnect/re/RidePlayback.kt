package com.bajaj.rideconnect.re

/** On reconnect, only the session paused by this service instance can play automatically. */
internal class RidePlayback<T : Any>(
    private val playing: () -> T?,
    private val pause: (T) -> Boolean,
    private val paused: () -> T?,
    private val resume: (T) -> Unit
) {
    private var linked = false
    private var resumeTarget: T? = null

    fun cancelResume() { resumeTarget = null }

    private fun pausePlaying(): T? = playing()?.takeIf(pause)

    fun exit() {
        linked = false
        cancelResume()
        pausePlaying()
    }

    /** Report each link edge once. Initial scans and failed retries never control music. */
    fun update(connected: Boolean, autoResume: Boolean): Boolean {
        if (linked == connected) return false
        linked = connected
        val target = resumeTarget
        cancelResume()
        if (connected) {
            if (autoResume && target != null && paused() == target) resume(target)
        } else {
            val session = pausePlaying()
            if (autoResume) resumeTarget = session
        }
        return true
    }
}

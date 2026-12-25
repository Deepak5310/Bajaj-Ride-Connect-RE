package com.bajaj.rideconnect.re

/** A resume belongs to the session we paused during this service lifetime. */
internal class RidePlayback<T : Any>(
    private val playing: () -> T?,
    private val pause: (T) -> Boolean,
    private val paused: () -> T?,
    private val resume: (T) -> Unit
) {
    private var linked = false
    private var resumeTarget: T? = null

    fun cancelResume() {
        resumeTarget = null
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
            val session = playing()
            if (session != null) {
                val sent = pause(session)
                if (sent && autoResume) resumeTarget = session
            }
        }
        return true
    }
}

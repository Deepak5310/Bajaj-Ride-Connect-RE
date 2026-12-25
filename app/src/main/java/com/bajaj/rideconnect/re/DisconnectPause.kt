package com.bajaj.rideconnect.re

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Only a transition out of LINKED starts the grace period. Scans and retries never extend it. */
internal class DisconnectPause<T : Any>(
    private val scope: CoroutineScope,
    private val playing: () -> T?,
    private val pause: (T) -> Unit,
    private val waitForReconnect: suspend (Duration) -> Unit = { delay(it) }
) {
    private var linked = false
    private var pending: Job? = null

    /** Returns true exactly once per link transition. */
    fun update(connected: Boolean): Boolean {
        if (linked == connected) return false
        linked = connected
        pending?.cancel()
        pending = if (connected) null else playing()?.let { session ->
            scope.launch {
                waitForReconnect(30.seconds)
                if (!linked && playing() == session) pause(session)
            }
        }
        return true
    }
}

package com.bajaj.rideconnect.re

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class DisconnectPauseTest {
    @Test
    fun onlyARealDisconnectStartsOneTimerAcrossRetries() = runBlocking {
        val deadline = CompletableDeferred<Unit>()
        val pauses = mutableListOf<String>()
        var started = 0
        val timer = DisconnectPause(this, { "music" }, pauses::add) {
            assertEquals(30.seconds, it)
            started++
            deadline.await()
        }
        assertFalse(timer.update(false))
        yield()
        assertEquals(0, started)
        assertTrue(timer.update(true))
        assertFalse(timer.update(true))
        assertTrue(timer.update(false))
        repeat(4) { assertFalse(timer.update(false)) }
        yield()
        assertEquals(1, started)
        assertTrue(pauses.isEmpty())
        deadline.complete(Unit)
        yield()
        timer.update(false)
        assertEquals(listOf("music"), pauses)
    }

    @Test
    fun reconnectAndSessionChangesProtectPlayback() = runBlocking {
        var playing: String? = "first"
        val pauses = mutableListOf<String>()
        val timer = DisconnectPause(this, { playing }, pauses::add) { yield() }
        timer.update(true)
        timer.update(false)
        yield()
        timer.update(true)
        yield()
        timer.update(false)
        playing = "second"
        repeat(2) { yield() }
        timer.update(true)
        playing = null
        timer.update(false)
        playing = "second"
        repeat(2) { yield() }
        assertTrue(pauses.isEmpty())
    }
}

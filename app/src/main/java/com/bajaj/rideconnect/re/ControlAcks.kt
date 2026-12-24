package com.bajaj.rideconnect.re

/** Receipt counters for a single compact (55-byte) 0210 session. */
internal class ControlAcks {
    private var reject: Byte = 0
    private var play: Byte = 0
    private var pause: Byte = 0
    private var next: Byte = 0
    private var previous: Byte = 0
    private var stop: Byte = 0

    fun receive(event: PulsarProtocol.HandlebarEvent, packet: ByteArray): Boolean {
        when {
            event.rejectOrDismiss -> reject = packet[2]
            event.musicPlay -> play++
            event.musicPause -> pause++
            event.musicNext || event.musicPrev -> {
                // A cluster can advance both counters together. Dispatch next only.
                if (event.musicNext) next = packet[8]
                if (event.musicPrev || event.bothSkips) previous = packet[9]
            }
            event.musicStop -> stop++
            else -> return false
        }
        return true
    }

    fun writeTo(frame: ByteArray) {
        // Byte 4 is the inverse active-call flag in this layout, not an answer ACK.
        frame[5] = reject
        frame[7] = play
        frame[8] = pause
        frame[9] = next
        frame[10] = previous
        frame[11] = stop
    }
}

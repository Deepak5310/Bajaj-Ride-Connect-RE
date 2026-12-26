package com.bajaj.rideconnect.re

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bajaj.rideconnect.re.PulsarProtocol.HandlebarEvent

internal class ControlSample(val ms: Long, val baseline: Boolean, val packet: ByteArray) {
    val hex: String get() = packet.toHexString(HexFormat.UpperCase)
    fun encode(): String = "$ms ${if (baseline) 'B' else 'N'} $hex"

    fun changes(previous: ControlSample?): String {
        if (packet.size < PulsarProtocol.MIN_CONTROL_BYTES) return "Short packet"
        if (baseline || previous == null) return "Baseline"
        return buildList {
            for (index in 0 until minOf(packet.size, previous.packet.size)) {
                val old = previous.packet[index].toInt() and 255
                val value = packet[index].toInt() and 255
                if (old == value) continue
                val delta = if (index == 0) (value and 15) - (old and 15) else (value - old) and 255
                add("B$index  $old -> $value  (${if (delta >= 0) "+" else ""}$delta)")
            }
        }.joinToString("\n").ifEmpty { "Unchanged" }
    }

    companion object {
        fun read(line: String): ControlSample? {
            val fields = line.split(' ')
            if (fields.size != 3 || fields[1] !in setOf("B", "N")) return null
            val ms = fields[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val packet = runCatching { fields[2].hexToByteArray() }.getOrNull() ?: return null
            return ControlSample(ms, fields[1] == "B", packet)
        }
    }
}

internal class ControlReading(val sample: ControlSample, previous: ControlSample?, event: HandlebarEvent?) {
    val changes = sample.changes(previous)
    val action = buildList {
        if (event?.dismissHud == true) add("Collapse HUD")
        if (event?.musicPlay == true) add("Play")
        if (event?.musicPause == true) add("Pause")
        if (event?.musicNext == true) add("Next")
        if (event?.musicPrev == true) add("Previous")
        if (event?.musicStop == true) add("Stop")
        if (event?.volumeChanged == true) add("Volume ${event.volumeLevel}")
    }.joinToString(" + ").ifEmpty { "No action" }
}

internal class ControlCapture {
    private val samples = mutableListOf<ControlSample>()
    private var previous: ControlSample? = null
    private var start = 0L
    val count get() = samples.size
    var recording by mutableStateOf(false)
        private set

    fun start(now: Long) {
        samples.clear()
        start = now
        recording = true
    }

    fun stop(): String {
        recording = false
        return samples.joinToString("\n") { it.encode() }
    }

    fun observe(now: Long, packet: ByteArray, baseline: Boolean, event: HandlebarEvent?): ControlReading {
        val sample = ControlSample(if (recording) now - start else 0L, baseline, packet.copyOf())
        val reading = ControlReading(sample, previous, event)
        if (packet.size < PulsarProtocol.MIN_CONTROL_BYTES) return reading
        if (recording) {
            // Seed a mid-ride replay only when the first fresh update arrives.
            if (samples.isEmpty() && !baseline) previous?.let { samples.add(ControlSample(0, true, it.packet)) }
            samples.add(sample)
            if (count >= LIMIT) recording = false
        }
        previous = sample
        return reading
    }

    companion object {
        const val LIMIT = 256

        fun replay(text: String): List<ControlReading> {
            var decoder = ControlDecoder()
            var previous: ControlSample? = null
            return text.lineSequence().take(LIMIT).mapNotNull { line ->
                val sample = ControlSample.read(line) ?: return@mapNotNull null
                if (sample.baseline) {
                    decoder = ControlDecoder()
                    previous = null
                }
                val event = decoder.decode(sample.packet)
                val reading = ControlReading(sample, previous, event)
                if (sample.packet.size >= PulsarProtocol.MIN_CONTROL_BYTES) previous = sample
                reading
            }.toList()
        }

        fun demo(): String {
            val bytes = ByteArray(20)
            bytes[0] = 5
            return listOf(-1, 6, 7, 8, 9, 0, 10, 2).mapIndexed { index, offset ->
                if (offset >= 0) bytes[offset]++
                ControlSample(index * 1000L, index == 0, bytes).encode()
            }.joinToString("\n")
        }
    }
}

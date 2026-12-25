package com.bajaj.rideconnect.re

import java.util.UUID

/** One GATT connection, driven exclusively on the main looper. */
internal class GattSession(
    private val start: (Step) -> Boolean,
    private val write: (UUID, ByteArray) -> Boolean,
    private val setTimeout: (Long?) -> Unit,
    private val onReady: () -> Unit,
    private val onFailure: (String) -> Unit,
    private val monitor: ControlMonitor? = null,
    private val onPollStarted: () -> Unit = {},
    private val onAck: () -> Unit = {}
) {
    enum class Step { CONNECT, MTU, DISCOVER, SUBSCRIBE, BASELINE }

    val controls = ControlDecoder()
    val acks = ControlAcks()
    private var waitingFor: Step? = Step.CONNECT
    var polling = false
        private set
    private var reading = false
    private var pollDue = false
    private var closed = false
    private val pending = linkedMapOf<UUID, ByteArray>()

    private class Write(val uuid: UUID, val frame: ByteArray, val retry: Boolean = false)

    private var active: Write? = null

    val ready: Boolean get() = !closed && waitingFor == null

    fun connect() = begin(Step.CONNECT)

    private fun begin(step: Step) {
        waitingFor = step
        setTimeout(if (step == Step.CONNECT) 15_000L else 5_000L)
        if (!start(step)) fail("Could not start $step")
    }

    fun discovered(success: Boolean, poll: Boolean) {
        if (closed || waitingFor != Step.DISCOVER) return
        polling = poll
        complete(Step.DISCOVER, success)
    }

    fun complete(step: Step, success: Boolean) {
        if (closed || waitingFor != step) return
        if (!success) {
            fail("Failed at $step")
            return
        }
        val next = when (step) {
            Step.CONNECT -> Step.MTU
            Step.MTU -> Step.DISCOVER
            Step.DISCOVER -> if (polling) Step.BASELINE else Step.SUBSCRIBE
            Step.SUBSCRIBE -> Step.BASELINE
            Step.BASELINE -> null
        }
        if (next == null) {
            waitingFor = null
            setTimeout(null)
            onReady()
        } else {
            begin(next)
        }
    }

    fun baseline(data: ByteArray?, success: Boolean) {
        if (closed || waitingFor != Step.BASELINE) return
        val valid = success && data != null && data.size >= PulsarProtocol.MIN_CONTROL_BYTES
        if (valid) {
            controls.decode(data)
            monitor?.observe(data, baseline = true, event = null)
        }
        complete(Step.BASELINE, valid)
    }

    // Read-only clusters share the same single outstanding GATT operation with writes.
    fun poll() {
        if (!ready || !polling) return
        if (reading || active != null) {
            pollDue = true
            return
        }
        pollDue = false
        reading = true
        setTimeout(1_500L)
        if (!start(Step.BASELINE)) return fail("Could not read controls")
        onPollStarted()
    }

    fun polled(data: ByteArray?, success: Boolean): PulsarProtocol.HandlebarEvent? {
        if (!ready || !reading) return null
        reading = false
        setTimeout(null)
        if (!success || data == null || data.size < PulsarProtocol.MIN_CONTROL_BYTES) {
            fail("Failed control read")
            return null
        }
        // Alternate under load so neither telemetry nor a due control read can starve.
        if (pollDue && pending.isEmpty()) poll() else drain()
        return notification(data)
    }

    fun notification(data: ByteArray): PulsarProtocol.HandlebarEvent? {
        if (!ready) return null
        val event = controls.decode(data, polled = polling)
        if (polling && event == null) return null
        monitor?.observe(data, baseline = false, event = event)
        if (monitor?.monitorOnly == true || event == null || !event.hasAction()) return null
        if (acks.receive(event, data)) onAck()
        return event
    }

    fun enqueue(uuid: UUID, frame: ByteArray) {
        if (!ready) return
        pending[uuid] = frame
        if (!reading && active == null) drain()
    }

    private fun drain() {
        val uuid = pending.keys.firstOrNull() ?: return
        send(Write(uuid, pending.getValue(uuid)))
    }

    private fun send(task: Write) {
        pending.remove(task.uuid)
        active = task
        setTimeout(1_000L)
        if (!write(task.uuid, task.frame)) written(task.uuid, false)
    }

    fun written(uuid: UUID, success: Boolean) {
        val task = active ?: return
        if (closed || task.uuid != uuid) return
        if (success) {
            setTimeout(null)
            active = null
            if (pollDue) poll() else drain()
        } else if (task.retry) {
            fail("Write failed twice for $uuid")
        } else {
            send(Write(uuid, pending[uuid] ?: task.frame, retry = true))
        }
    }

    fun timeout() {
        // The callback has no sequence number. Never reuse a timed-out link for another write.
        if (closed) return
        if (reading) return fail("Control read timed out")
        val operation = waitingFor ?: active?.uuid ?: return
        fail("Timeout waiting for $operation")
    }

    private fun fail(reason: String) {
        closed = true
        setTimeout(null)
        onFailure(reason)
    }
}

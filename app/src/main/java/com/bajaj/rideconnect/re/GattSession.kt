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
    private val onAck: () -> Unit = {}
) {
    enum class Step { CONNECT, MTU, DISCOVER, SUBSCRIBE, BASELINE }

    val controls = ControlDecoder()
    val acks = ControlAcks()
    private var waitingFor: Step? = Step.CONNECT
    private var closed = false
    private val pending = linkedMapOf<UUID, ByteArray>()

    private class Write(val uuid: UUID, val frame: ByteArray, val retry: Boolean = false) {
        var cancelled = false
    }

    private var active: Write? = null

    val ready: Boolean get() = !closed && waitingFor == null

    fun connect() = begin(Step.CONNECT)

    private fun begin(step: Step) {
        waitingFor = step
        setTimeout(if (step == Step.CONNECT) 15_000L else 5_000L)
        if (!start(step)) fail("Could not start $step")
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
            Step.DISCOVER -> Step.SUBSCRIBE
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

    fun notification(data: ByteArray): PulsarProtocol.HandlebarEvent? {
        if (!ready) return null
        val event = controls.decode(data)
        monitor?.observe(data, baseline = false, event = event)
        if (monitor?.monitorOnly == true || event == null || !event.hasAction()) return null
        if (acks.receive(event, data)) onAck()
        return event
    }

    fun enqueue(uuid: UUID, frame: ByteArray) {
        if (!ready) return
        pending[uuid] = frame
        if (active == null) drain()
    }

    fun cancel(uuid: UUID) {
        pending.remove(uuid)
        active?.takeIf { it.uuid == uuid }?.cancelled = true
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
        if (success || task.cancelled) {
            setTimeout(null)
            active = null
            drain()
        } else if (task.retry) {
            fail("Write failed twice for $uuid")
        } else {
            send(Write(uuid, pending[uuid] ?: task.frame, retry = true))
        }
    }

    fun timeout() {
        // The callback has no sequence number. Never reuse a timed-out link for another write.
        if (closed) return
        val operation = waitingFor ?: active?.uuid ?: return
        fail("Timeout waiting for $operation")
    }

    private fun fail(reason: String) {
        closed = true
        setTimeout(null)
        onFailure(reason)
    }
}

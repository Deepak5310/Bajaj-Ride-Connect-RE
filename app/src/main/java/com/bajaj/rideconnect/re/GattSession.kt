package com.bajaj.rideconnect.re

import java.util.UUID

/** One GATT connection, driven exclusively on the main looper. */
internal class GattSession(
    private val start: (Step) -> Boolean,
    private val write: (UUID, ByteArray) -> Boolean,
    private val setTimeout: (Long?) -> Unit,
    private val onReady: () -> Unit,
    private val onFailure: (Failure) -> Unit,
    private val monitor: ControlMonitor? = null,
    private val onPollStarted: () -> Unit = {},
    private val onAck: () -> Unit = {}
) {
    enum class Step { CONNECT, MTU, DISCOVER, SUBSCRIBE, BASELINE }
    data class Failure(val detail: LinkDetail, val message: String)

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

    fun connect(shortConnect: Boolean = false) = begin(Step.CONNECT, if (shortConnect) 7_000L else 15_000L)

    private fun begin(step: Step, timeoutMs: Long = 5_000L) {
        if (closed) return
        waitingFor = step
        setTimeout(timeoutMs)
        if (!start(step)) fail(step.failure(), "Could not start $step")
    }

    private fun Step.failure() = when (this) {
        Step.CONNECT -> LinkDetail.CONNECT_FAILED
        Step.MTU, Step.DISCOVER -> LinkDetail.SETUP_FAILED
        Step.SUBSCRIBE, Step.BASELINE -> LinkDetail.CONTROLS_FAILED
    }

    fun mtuChanged(success: Boolean, mtu: Int) {
        if (closed || waitingFor != Step.MTU) return
        // The media frame and ATT header must fit in a single write.
        if (success && mtu < PulsarProtocol.MEDIA_BYTES + 3) return fail(LinkDetail.INCOMPATIBLE, "MTU too small: $mtu")
        complete(Step.MTU, success)
    }

    fun discovered(success: Boolean, poll: Boolean, compatible: Boolean = true) {
        if (closed || waitingFor != Step.DISCOVER) return
        if (success && !compatible) return fail(LinkDetail.INCOMPATIBLE, "Missing required OTC capabilities")
        polling = poll
        complete(Step.DISCOVER, success)
    }

    fun complete(step: Step, success: Boolean) {
        if (closed || waitingFor != step) return
        if (!success) {
            fail(step.failure(), "Failed at $step")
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
        if (!start(Step.BASELINE)) return fail(LinkDetail.CONTROLS_FAILED, "Could not read controls")
        onPollStarted()
    }

    fun polled(data: ByteArray?, success: Boolean): PulsarProtocol.HandlebarEvent? {
        if (!ready || !reading) return null
        reading = false
        setTimeout(null)
        if (!success || data == null || data.size < PulsarProtocol.MIN_CONTROL_BYTES) {
            fail(LinkDetail.CONTROLS_FAILED, "Failed control read")
            return null
        }
        // Alternate under load so neither telemetry nor a due control read can starve.
        if (pollDue && pending.isEmpty()) poll() else drain()
        return notification(data)
    }

    fun notification(data: ByteArray): PulsarProtocol.HandlebarEvent? {
        if (!ready) return null
        val event = controls.decode(data)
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
            fail(LinkDetail.SYNC_FAILED, "Write failed twice for $uuid")
        } else {
            send(Write(uuid, pending[uuid] ?: task.frame, retry = true))
        }
    }

    fun timeout() {
        // The callback has no sequence number. Never reuse a timed-out link for another write.
        if (closed) return
        if (reading) return fail(LinkDetail.NO_RESPONSE, "Control read timed out")
        val operation = waitingFor ?: active?.uuid ?: return
        fail(LinkDetail.NO_RESPONSE, "Timeout waiting for $operation")
    }

    fun close() {
        if (closed) return
        closed = true
        setTimeout(null)
        active = null
        pending.clear()
        reading = false
        pollDue = false
    }

    private fun fail(detail: LinkDetail, message: String) {
        close()
        onFailure(Failure(detail, message))
    }
}

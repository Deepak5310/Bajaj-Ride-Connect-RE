package com.bajaj.rideconnect.re

import android.bluetooth.BluetoothGattCharacteristic as Characteristic
import androidx.compose.runtime.Composable
import com.bajaj.rideconnect.re.GattSession.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GattSessionTest {
    private val media = UUID.fromString(PulsarProtocol.CHAR_MEDIA_UUID)
    private val telemetry = UUID.fromString(PulsarProtocol.CHAR_TELEMETRY_UUID)
    private val steps = mutableListOf<Step>()
    private val writes = mutableListOf<Pair<UUID, Byte>>()
    private val failures = mutableListOf<GattSession.Failure>()
    private var timeout: Long? = null
    private var connections = 0
    private var scheduledPolls = 0
    private var reject: Step? = null
    private var acceptWrites = true
    private val baseline = ByteArray(20).apply { this[8] = 12 }

    private fun newLink(monitor: ControlMonitor? = null, shortConnect: Boolean = false, onAck: () -> Unit = {}): GattSession = GattSession(
        onAck = onAck,
        onPollStarted = { scheduledPolls++ },
        monitor = monitor,
        start = {
            steps.add(it)
            it != reject
        },
        write = { uuid, data ->
            writes.add(uuid to data.first())
            acceptWrites
        },
        setTimeout = { timeout = it },
        onReady = { connections++ },
        onFailure = { failures.add(it) }
    ).apply { connect(shortConnect) }

    private fun GattSession.handshake() {
        complete(Step.CONNECT, true)
        complete(Step.MTU, true)
        complete(Step.DISCOVER, true)
        complete(Step.SUBSCRIBE, true)
    }

    private fun GattSession.startPolling(frame: ByteArray) {
        complete(Step.CONNECT, true)
        mtuChanged(true, 146)
        discovered(success = true, poll = true)
        baseline(frame, true)
    }

    private fun pollingLink() = newLink().apply { startPolling(baseline) }

    @Test
    fun closingDuringReadsAndWritesDiscardsQueuedWorkAndLateCallbacks() {
        repeat(1_000) { round ->
            val link = pollingLink()
            if (round % 2 == 0) link.poll()
            link.enqueue(media, byteArrayOf(1))
            link.enqueue(telemetry, byteArrayOf(2))
            link.poll()
            link.close()
            assertFalse(link.ready)
            assertNull(timeout)

            val fresh = newLink()
            link.close()
            link.written(media, false)
            link.timeout()
            link.poll()
            assertNull(link.polled(baseline, true))
            assertNull(link.notification(baseline))
            assertEquals(15_000L, timeout)
            fresh.close()
        }
        assertEquals(500, scheduledPolls)
        assertEquals(500, writes.size)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun writeTypeRejectsUnwritableChannelsAndRespectsBothSupportedModes() {
        val both = Characteristic.PROPERTY_WRITE or Characteristic.PROPERTY_WRITE_NO_RESPONSE
        for (media in listOf(false, true)) {
            assertNull(gattWriteType(0, media))
            assertNull(gattWriteType(Characteristic.PROPERTY_READ or Characteristic.PROPERTY_NOTIFY, media))
            assertEquals(Characteristic.WRITE_TYPE_DEFAULT, gattWriteType(Characteristic.PROPERTY_WRITE, media))
            assertEquals(Characteristic.WRITE_TYPE_NO_RESPONSE, gattWriteType(Characteristic.PROPERTY_WRITE_NO_RESPONSE, media))
        }
        assertEquals(Characteristic.WRITE_TYPE_DEFAULT, gattWriteType(both, false))
        assertEquals(Characteristic.WRITE_TYPE_NO_RESPONSE, gattWriteType(both, true))
    }

    @Test
    fun oldNotificationVolumeDoesNotUndoPhoneChangesOrBlockFreshCommands() {
        val link = readyLink()
        val data = baseline.copyOf().apply { this[0] = 5 }
        assertTrue(requireNotNull(link.notification(data)).volumeChanged)
        link.controls.syncAuthoritativeVolume(7)
        assertNull(link.notification(data))
        data[8]++
        val next = requireNotNull(link.notification(data))
        assertTrue(next.musicNext)
        assertFalse(next.volumeChanged)
        data[0] = 6
        assertTrue(requireNotNull(link.notification(data)).volumeChanged)
    }

    @Test
    fun readOnlyControlsShareTheQueueAndIgnoreUnchangedSamples() {
        val link = pollingLink()
        assertTrue(link.ready)
        assertFalse(steps.contains(Step.SUBSCRIBE))
        link.poll()
        link.poll()
        assertEquals(2, steps.count { it == Step.BASELINE })
        link.enqueue(telemetry, byteArrayOf(1))
        link.enqueue(telemetry, byteArrayOf(2))
        assertTrue(writes.isEmpty())
        link.controls.syncAuthoritativeVolume(6)
        assertNull(link.polled(baseline, true))
        assertEquals(2.toByte(), writes.single().second)
        link.poll()
        assertEquals(2, steps.count { it == Step.BASELINE })
        link.written(telemetry, true)
        assertEquals(2, scheduledPolls)
        val input = baseline.copyOf().apply { this[8]++ }
        val event = requireNotNull(link.polled(input, true))
        assertTrue(event.musicNext)
        assertFalse(event.volumeChanged)
        link.poll()
        assertNull(link.polled(input, true))
        assertNull(timeout)
    }

    @Test
    fun pollingDefersOneReadDuringBusyWritesAndAlternatesUnderLoad() {
        val link = pollingLink()
        link.enqueue(media, byteArrayOf(1))
        link.enqueue(telemetry, byteArrayOf(2))
        repeat(4) { link.poll() }
        assertEquals(0, scheduledPolls)
        link.written(media, true)
        assertEquals(1, scheduledPolls)
        assertEquals(1, writes.size)
        link.poll()
        link.polled(baseline, true)
        assertEquals(telemetry, writes.last().first)
        assertEquals(1, scheduledPolls)
        link.written(telemetry, true)
        assertEquals(2, scheduledPolls)
        link.polled(baseline, true)
        assertNull(timeout)
        link.poll()
        link.timeout()
        link.poll()
        assertEquals(3, scheduledPolls)
        readyLink().poll()
        assertEquals(3, scheduledPolls)
    }

    @Test
    fun recordedVolumeBurstsKeepEveryObservedLevelWhileWritesArePending() {
        val link = newLink()
        val frame = "0000000000000101010000000000000000FFFFFF000000000000".hexToByteArray()
        link.startPolling(frame)
        val volume = VolumeSync(8)
        val scale = VolumeScale(0, 15)
        val phoneSteps = mutableListOf<Int>()
        // Relative timestamps and absolute levels from three recorded tap bursts.
        val samples = listOf(
            0L to 7, 279L to 6, 544L to 4, 781L to 0, 1028L to 3, 1271L to 2, 1538L to 0,
            6346L to 3, 6611L to 4, 6870L to 6, 7258L to 0,
            11829L to 5, 12103L to 4, 12375L to 2, 12629L to 1, 13170L to 0
        )
        for ((time, level) in samples) {
            link.enqueue(media, byteArrayOf(1))
            link.poll()
            link.enqueue(telemetry, byteArrayOf(2))
            link.written(media, true)
            frame[0] = level.toByte()
            val event = link.polled(frame, true)
            if (event != null) {
                assertTrue(event.volumeChanged)
                assertTrue(volume.fromCluster(event.volumeLevel, time) { phoneSteps.add(scale.step(it, volume.level)) })
                link.controls.syncAuthoritativeVolume(volume.level)
            }
            link.poll()
            link.written(telemetry, true)
            assertNull(link.polled(frame, true))
        }
        assertEquals(listOf(11, 9, 6, 5, 3, 5, 6, 9, 8, 6, 3, 2), phoneSteps)
        assertEquals(1, volume.level)
        assertEquals(samples.size * 2, scheduledPolls)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun eightHoursOfReadOnlyControlsAndTelemetryPreserveEveryObservedEdge() {
        val link = pollingLink()
        val input = baseline.copyOf()
        var commands = 0
        repeat(8 * 60 * 60 * 1000 / 120) { tick ->
            link.poll()
            if (tick % 100 == 0) {
                link.enqueue(telemetry, byteArrayOf(1))
                input[8]++
            }
            if (link.polled(input, true)?.musicNext == true) commands++
            if (tick % 100 == 0) link.written(telemetry, true)
            assertNull(timeout)
        }
        assertEquals(240_000, scheduledPolls)
        assertEquals(2_400, commands)
        assertEquals(2_400, writes.size)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun clusterInitializationIsNotASkip() {
        val link = pollingLink()
        val input = baseline.copyOf(26).apply {
            this[8]++
            this[9]++
            fill(-1, 17, 20)
        }
        link.poll()
        assertNull(link.polled(input, true))
        input[8]++
        link.poll()
        assertTrue(link.polled(input, true)?.musicNext == true)
    }

    @Test
    fun failedOrLatePollNeverDispatchesOrUnlocksQueuedWrites() {
        val link = pollingLink()
        link.poll()
        link.enqueue(media, byteArrayOf(1))
        link.timeout()
        assertNull(link.polled(baseline, true))
        assertFalse(link.ready)
        assertTrue(writes.isEmpty())
        val other = pollingLink()
        other.poll()
        assertNull(other.polled(null, false))
        assertFalse(other.ready)
        assertEquals(2, failures.size)
    }

    @Test
    fun reconnectPrimesLateSwitchMarkersWithoutSkippingOrAcknowledgingATrack() {
        var acks = 0
        val link = newLink(shortConnect = true) { acks++ }
        val frame = ByteArray(26)
        link.startPolling(frame)

        frame[8] = 1
        frame.fill(-1, 17, 20)
        link.poll()
        assertNull(link.polled(frame, true))
        assertEquals(0, acks)

        frame[8] = 0
        link.poll()
        assertTrue(requireNotNull(link.polled(frame, true)).musicNext)
        assertEquals(1, acks)
    }

    @Test
    fun reconnectTimeoutAndFailedMtuCannotCompleteTheNextHandshake() {
        val stale = newLink(shortConnect = true)
        assertEquals(7_000L, timeout)
        stale.complete(Step.CONNECT, true)
        assertEquals(5_000L, timeout)
        stale.mtuChanged(false, 23)
        assertEquals(LinkDetail.SETUP_FAILED, failures.single().detail)

        val retry = newLink()
        assertEquals(15_000L, timeout)
        stale.mtuChanged(true, 146)
        retry.timeout()
        assertEquals(LinkDetail.NO_RESPONSE, failures.last().detail)

        val fresh = newLink()
        retry.complete(Step.CONNECT, true)
        assertEquals(15_000L, timeout)
        fresh.complete(Step.CONNECT, true)
        fresh.mtuChanged(true, 146)
        fresh.discovered(success = true, poll = true)
        assertFalse(fresh.ready)
        fresh.baseline(ByteArray(26), true)
        assertEquals(1, connections)
        assertEquals(2, failures.size)
        assertNull(timeout)
    }

    @Test
    fun onlyValidBaselineUnlocksWritesAndPrimesCountersOnce() {
        val link = newLink()
        assertEquals(15_000L, timeout)
        link.complete(Step.DISCOVER, true)
        link.handshake()
        assertEquals(Step.entries, steps)
        assertEquals(5_000L, timeout)
        link.enqueue(media, byteArrayOf(1))
        assertTrue(writes.isEmpty())
        assertFalse(link.ready)
        link.baseline(baseline, true)
        link.baseline(ByteArray(20), true)
        assertEquals(1, connections)
        assertTrue(link.ready)
        assertNull(timeout)
        assertNull(link.notification(baseline))
        val next = baseline.copyOf().apply { this[8]++ }
        assertTrue(link.notification(next)?.musicNext == true)
    }

    @Test
    fun incompatibleRequiresASuccessfulResponseWithUnsupportedCapabilities() {
        for (success in listOf(false, true)) {
            newLink().apply {
                complete(Step.CONNECT, true)
                mtuChanged(success, PulsarProtocol.MEDIA_BYTES + 2)
            }
            newLink().apply {
                complete(Step.CONNECT, true)
                mtuChanged(true, PulsarProtocol.MEDIA_BYTES + 3)
                discovered(success, poll = false, compatible = false)
            }
        }
        assertEquals(
            listOf(LinkDetail.SETUP_FAILED, LinkDetail.SETUP_FAILED, LinkDetail.INCOMPATIBLE, LinkDetail.INCOMPATIBLE),
            failures.map { it.detail }
        )
        assertEquals(0, connections)
    }

    @Test
    fun everySetupTimeoutRejectsLateCallbacks() {
        for (step in Step.entries) {
            val link = newLink()
            Step.entries.takeWhile { it != step }.forEach { link.complete(it, true) }
            link.timeout()
            link.complete(step, true)
            link.baseline(baseline, true)
            link.timeout()
            assertFalse(link.ready)
            assertNull(timeout)
        }
        assertEquals(Step.entries.size, failures.size)
        assertTrue(failures.all { it.detail == LinkDetail.NO_RESPONSE })
        assertEquals(0, connections)
    }

    @Test
    fun rejectedConnectCancelsTimeoutAndIgnoresLateSuccess() {
        reject = Step.CONNECT
        val link = newLink()
        link.complete(Step.CONNECT, true)
        link.timeout()
        assertNull(timeout)
        assertEquals(listOf(Step.CONNECT), steps)
        assertEquals(LinkDetail.CONNECT_FAILED, failures.single().detail)
        assertFalse(link.ready)
    }

    @Test
    fun immediateRejectionAndFailedSubscriptionNeverPublishReady() {
        reject = Step.MTU
        newLink().handshake()
        reject = null
        val link = newLink()
        link.complete(Step.CONNECT, true)
        link.complete(Step.MTU, true)
        link.complete(Step.DISCOVER, true)
        link.complete(Step.SUBSCRIBE, false)
        link.baseline(baseline, true)
        assertEquals(listOf(LinkDetail.SETUP_FAILED, LinkDetail.CONTROLS_FAILED), failures.map { it.detail })
        assertEquals(0, connections)
    }

    @Test
    fun truncatedOrFailedBaselineCannotEnableControls() {
        newLink().apply {
            handshake()
            baseline(ByteArray(10), true)
        }
        newLink().apply {
            handshake()
            baseline(baseline, false)
        }
        assertEquals(2, failures.size)
        assertEquals(0, connections)
    }

    private fun readyLink() = newLink().apply {
        handshake()
        baseline(baseline, true)
    }

    @Test
    fun writesAreSerializedAndSupersededFramesAreCoalesced() {
        val link = readyLink()
        link.enqueue(media, byteArrayOf(1))
        link.enqueue(telemetry, byteArrayOf(2))
        link.enqueue(telemetry, byteArrayOf(3))
        link.written(telemetry, true)
        assertEquals(1, writes.size)
        assertEquals(1_000L, timeout)
        link.written(media, true)
        assertEquals(listOf(media to 1.toByte(), telemetry to 3.toByte()), writes)
        link.written(telemetry, true)
        assertNull(timeout)
        link.timeout()
        assertTrue(link.ready)
    }

    @Test
    fun explicitFailureRetriesLatestValueOnce() {
        val link = readyLink()
        link.enqueue(media, byteArrayOf(1))
        link.enqueue(media, byteArrayOf(2))
        link.written(media, false)
        assertEquals(listOf(media to 1.toByte(), media to 2.toByte()), writes)
        link.written(media, false)
        assertEquals(LinkDetail.SYNC_FAILED, failures.single().detail)
        assertFalse(link.ready)
    }

    @Test
    fun rejectedWriteCannotLeaveQueueBusy() {
        acceptWrites = false
        readyLink().enqueue(media, byteArrayOf(1))
        assertEquals(2, writes.size)
        assertEquals(1, failures.size)
        assertNull(timeout)
    }

    @Test
    fun timedOutWriteCannotReleaseNewerWriteOnSameUuid() {
        val old = readyLink()
        old.enqueue(media, byteArrayOf(1))
        old.enqueue(media, byteArrayOf(2))
        old.timeout()
        val replacement = readyLink()
        replacement.enqueue(media, byteArrayOf(3))
        replacement.enqueue(telemetry, byteArrayOf(4))
        old.written(media, true)
        assertEquals(2, writes.size)
        replacement.written(media, true)
        assertEquals(3, writes.size)
        assertEquals(1, failures.size)
    }

    @Test
    fun eightHoursOfMediaAndHeartbeatUpdatesStaySerialized() {
        val link = newLink()
        link.handshake()
        link.baseline(baseline, true)
        repeat(8 * 3600) { second ->
            val count = writes.size
            link.enqueue(media, byteArrayOf(second.toByte()))
            val heartbeat = second % 4 == 0
            if (heartbeat) link.enqueue(telemetry, byteArrayOf((second / 4).toByte()))
            assertEquals(count + 1, writes.size)
            link.written(media, true)
            if (heartbeat) {
                assertEquals(telemetry, writes.last().first)
                link.written(telemetry, true)
            }
            assertNull(timeout)
        }
        assertEquals(36_000, writes.size)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun monitorSuppressesAllActionsButAdvancesTheLiveBaseline() {
        val observed = mutableListOf<Boolean>()
        val monitor = object : ControlMonitor {
            override var monitorOnly = true
            override fun observe(packet: ByteArray, baseline: Boolean, event: PulsarProtocol.HandlebarEvent?) {
                observed.add(baseline)
            }
            override fun close() = Unit
            @Composable override fun Panel() = Unit
        }
        var acks = 0
        val link = newLink(monitor) { acks++ }
        assertNull(link.notification(baseline))
        link.handshake()
        link.baseline(baseline, true)
        val frame = baseline.copyOf()
        frame[0] = 3
        frame[8]++
        assertNull(link.notification(frame))
        frame[1]++
        assertNull(link.notification(frame))
        assertEquals(0, acks)
        monitor.monitorOnly = false
        assertNull(link.notification(frame))
        frame[7]++
        val event = requireNotNull(link.notification(frame))
        assertTrue(event.musicPause)
        assertFalse(event.dismissHud || event.musicNext || event.volumeChanged)
        assertEquals(listOf(true, false, false, false, false), observed)
        assertEquals(1, acks)
        frame[9]++
        assertTrue(requireNotNull(link.notification(frame)).musicPrev)
        val status = PulsarProtocol.buildCompactTelemetryFrame(70, acks = link.acks)
        assertEquals(0, status[9].toInt())
    }

    @Test
    fun compactAcksFollowOnlyFreshCommandsAndResetWithLink() {
        var changes = 0
        fun readyLink() = newLink(onAck = { changes++ }).apply {
            handshake()
            baseline(baseline, true)
        }
        val link = readyLink()
        val input = baseline.copyOf()
        fun press(index: Int) {
            input[index]++
            assertTrue(link.notification(input)?.hasAction() == true)
            assertNull(link.notification(input))
        }
        fun frame(session: GattSession) = PulsarProtocol.buildCompactTelemetryFrame(
            62, seqCounter = 44, acks = session.acks
        )
        assertEquals(0, changes)
        input[1]++
        assertNull(link.notification(input))
        press(2)
        assertEquals(0, changes)
        press(6)
        press(7)
        press(6)
        press(8)
        press(9)
        press(10)
        assertEquals(6, changes)
        val data = frame(link)
        assertEquals(55, data.size)
        assertEquals(1, data[4].toInt())
        assertEquals(listOf(0, 0, 2, 1, 13, 1, 1), data.slice(5..11).map { it.toInt() })
        assertEquals(44, data[54].toInt())
        input[8] = 0
        assertNull(link.notification(input))
        assertEquals(6, changes)
        assertEquals(13, frame(link)[9].toInt())
        assertTrue(frame(readyLink()).slice(5..11).all { it.toInt() == 0 })
    }

    @Test
    fun simultaneousSkipCountersAcknowledgeBothAndPressNextOnce() {
        val link = newLink()
        link.handshake()
        link.baseline(baseline, true)
        val input = baseline.copyOf().apply {
            this[8]++
            this[9]++
        }
        val event = requireNotNull(link.notification(input))
        assertTrue(event.musicNext)
        assertFalse(event.musicPrev)
        val frame = ByteArray(55)
        link.acks.writeTo(frame)
        assertEquals(input[8], frame[9])
        assertEquals(input[9], frame[10])
        assertNull(link.notification(input))
    }
}

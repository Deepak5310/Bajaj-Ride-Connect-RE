package com.bajaj.rideconnect.re

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.bajaj.rideconnect.re.GattSession.Step
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal fun gattWriteType(properties: Int, preferNoResponse: Boolean): Int? {
    val noResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
    val acknowledged = properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
    return when {
        noResponse && (preferNoResponse || !acknowledged) -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        acknowledged -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else -> null
    }
}

enum class LinkPhase(val label: Int) {
    OFF(R.string.status_off),
    STANDBY(R.string.status_standby),
    PERMISSION(R.string.status_permission),
    SCANNING(R.string.status_scanning),
    CONNECTING(R.string.status_connecting),
    RETRY(R.string.status_retry),
    FAILED(R.string.status_failed),
    LINKED(R.string.status_linked)
}

enum class LinkDetail(val label: Int) {
    CHECKING(R.string.status_checking),
    CONNECT_FAILED(R.string.status_failed),
    NO_RESPONSE(R.string.status_no_response),
    NOT_FOUND(R.string.status_not_found),
    LINK_LOST(R.string.status_link_lost),
    SETUP_FAILED(R.string.status_setup_failed),
    CONTROLS_FAILED(R.string.status_controls_failed),
    SYNC_FAILED(R.string.status_sync_failed),
    INCOMPATIBLE(R.string.status_incompatible),
    SCAN_FAILED(R.string.bikes_failed),
    SCAN_PERMISSION(R.string.status_permission)
}

data class BleConnectionState(
    val phase: LinkPhase = LinkPhase.STANDBY,
    val deviceName: String = "",
    val address: String = "",
    val detail: LinkDetail? = null,
    val retryAtMs: Long? = null
) {
    val label: Int get() = detail?.label ?: phase.label
    val isConnected: Boolean get() = phase == LinkPhase.LINKED
    val busy: Boolean get() = phase == LinkPhase.CONNECTING || phase == LinkPhase.SCANNING
}

class PulsarBleManager(context: Context) {

    private val context: Context = context.applicationContext
    private var bluetoothAdapter = this.context.getSystemService(BluetoothManager::class.java)?.adapter
    private var bluetoothGatt: BluetoothGatt? = null

    internal val monitor = controlMonitorFactory(this.context)
    private var session: GattSession? = null
    private var controlChannel: BluetoothGattCharacteristic? = null
    private val pollControls = Runnable { session?.poll() }
    private val operationTimeout = Runnable { session?.timeout() }

    private val _connectionState = MutableStateFlow(BleConnectionState())
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    internal var onControlAck: (() -> Unit)? = null
    var handlebarListener: ((PulsarProtocol.HandlebarEvent) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val prefs = this.context.getSharedPreferences("pulsar_ble_prefs", Context.MODE_PRIVATE)
    private val _bikes = MutableStateFlow(BikeList.restore(prefs.all))
    internal val bikes = _bikes.asStateFlow()
    private val picking get() = bikes.value.discovery.pausesReconnect
    private var scan: ScanCallback? = null
    private val retry = ReconnectPolicy(Build.VERSION.SDK_INT)
    private var telemetrySeq: Byte = 0

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    Log.i(TAG, "Bluetooth turned ON")
                    startScanOrConnect()
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    Log.i(TAG, "Bluetooth turned OFF. Resetting connection state...")
                    disconnect()
                }
            }
        }
    }

    private val scanTimeoutRunnable = Runnable { finishScan(Discovery.FINISHED) }
    private val reconnectRunnable = Runnable {
        if (connectionState.value.phase == LinkPhase.RETRY) startScanOrConnect()
    }

    private fun scheduleReconnect(phase: LinkPhase, detail: LinkDetail) {
        val target = bikes.value.preferred ?: return
        mainHandler.removeCallbacks(reconnectRunnable)
        val delay = retry.next(phase, detail)
        val deadline = SystemClock.uptimeMillis() + delay
        _connectionState.value = BleConnectionState(LinkPhase.RETRY, target.name, target.address, detail, deadline)
        Log.i(TAG, "Retry in ${delay}ms")
        mainHandler.postAtTime(reconnectRunnable, deadline)
    }

    init {
        ContextCompat.registerReceiver(
            this.context, bluetoothStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun hasConnectPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.isGranted(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        context.isGranted(Manifest.permission.BLUETOOTH)
    }

    private fun hasScanPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.isGranted(Manifest.permission.BLUETOOTH_SCAN)
    } else {
        context.isGranted(Manifest.permission.BLUETOOTH_ADMIN) && context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun getDeviceName(device: BluetoothDevice): String? {
        if (!hasConnectPermission()) return null
        return try {
            device.name
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading device name: ${e.message}")
            null
        }
    }

    // Some clusters omit the service UUID from advertisements. Always verify GATT before linking.
    private fun hasClusterName(name: String?): Boolean = !name.isNullOrBlank() && CLUSTER_HINTS.any { name.contains(it, ignoreCase = true) }

    private fun getAdapter(): BluetoothAdapter? {
        if (bluetoothAdapter?.isEnabled != true) { context.getSystemService(BluetoothManager::class.java)?.let { bluetoothAdapter = it.adapter } }
        return bluetoothAdapter
    }

    fun isBluetoothEnabled(): Boolean = getAdapter()?.isEnabled == true

    private fun openBluetoothSettings(callingContext: Context) {
        try {
            callingContext.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch Bluetooth settings: ${e.message}")
        }
    }

    fun requestEnableBluetooth(callingContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !callingContext.isGranted(Manifest.permission.BLUETOOTH_CONNECT)) {
            openBluetoothSettings(callingContext)
            return
        }

        try {
            callingContext.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            openBluetoothSettings(callingContext)
        }
    }

    private fun pairedBikes(): List<Bike> = try {
        getAdapter()?.bondedDevices.orEmpty().mapNotNull { device ->
            if (bikes.value.saved.any { it.address == device.address }) return@mapNotNull null
            val name = getDeviceName(device)
            if (hasClusterName(name) || device.uuids?.any { it.uuid == SERVICE_UUID } == true) {
                Bike(device.address, name.orEmpty())
            } else null
        }.sortedBy { it.name }
    } catch (_: SecurityException) {
        emptyList()
    }

    // A normal startup or retry only ever targets the last completed handshake.
    fun startScanOrConnect() {
        if (!isBluetoothEnabled()) return disconnect()
        val current = connectionState.value
        if (current.busy || current.isConnected || picking) return
        mainHandler.removeCallbacks(reconnectRunnable)
        if (!hasConnectPermission()) {
            _connectionState.value = BleConnectionState(LinkPhase.PERMISSION)
            return
        }
        val target = bikes.value.preferred
        if (target == null) {
            _connectionState.value = BleConnectionState()
            return
        }
        if (retry.shouldScan(hasScanPermission())) startScan(target) else connect(target)
    }

    private fun locationOff() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
        !context.getSystemService(LocationManager::class.java).isLocationEnabled

    internal fun openPicker() {
        if (!isBluetoothEnabled() || picking) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && bikes.value.saved.isEmpty() && connectionState.value.phase == LinkPhase.STANDBY) {
            discoverBikes()
        } else if (hasConnectPermission()) {
            _bikes.value = bikes.value.copy(paired = pairedBikes())
        }
    }

    internal fun discoverBikes() {
        if (bikes.value.discovery == Discovery.SEARCHING || !isBluetoothEnabled()) return
        val blocked = when {
            !hasConnectPermission() || !hasScanPermission() -> Discovery.PERMISSION
            locationOff() -> Discovery.LOCATION_OFF
            else -> null
        }
        if (blocked != null) {
            _bikes.value = bikes.value.copy(discovery = blocked)
            return
        }
        if (!connectionState.value.isConnected) cancelAttempts()
        _bikes.value = bikes.value.copy(nearby = emptyList(), paired = pairedBikes())
        startScan(null)
    }

    internal fun stopDiscovery() {
        if (bikes.value.discovery == Discovery.SEARCHING) finishScan(Discovery.FINISHED)
    }

    internal fun closePicker() {
        val resume = picking && connectionState.value.phase == LinkPhase.STANDBY
        if (picking) stopScan()
        _bikes.value = bikes.value.endDiscovery()
        if (resume) startScanOrConnect()
    }

    internal fun selectBike(address: String) {
        val current = connectionState.value
        val bike = bikes.value.find(address) ?: if (current.address == address && current.phase == LinkPhase.FAILED) {
            Bike(address, current.deviceName)
        } else return
        if (!isBluetoothEnabled() || !hasConnectPermission()) return
        if (current.address == address && (current.isConnected || current.phase == LinkPhase.CONNECTING)) return
        cancelAttempts()
        _bikes.value = bikes.value.endDiscovery()
        connect(bike)
    }

    internal fun forgetBike(address: String) {
        if (bikes.value.saved.none { it.address == address }) return
        if (connectionState.value.address == address) {
            if (picking) cleanupGattConnection() else cancelAttempts()
        }
        val updated = bikes.value.forget(address)
        _bikes.value = updated
        prefs.edit {
            remove(BikeList.PREFIX + address)
            if (updated.preferred == null) remove(BikeList.LAST)
        }
    }

    private fun startScan(target: Bike?) {
        val scanner = getAdapter()?.bluetoothLeScanner
        if (target == null) _bikes.value = bikes.value.copy(discovery = Discovery.SEARCHING)
        else _connectionState.value = BleConnectionState(LinkPhase.SCANNING, target.name, target.address)
        if (scanner == null) return finishScan(Discovery.FAILED)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (scan !== this) return
                val device = result.device
                if (target != null && target.address != device.address) return
                val record = result.scanRecord
                val name = record?.deviceName?.takeIf { it.isNotBlank() } ?: getDeviceName(device).orEmpty()
                if (target != null) {
                    stopScan()
                    connect(target.copy(name = name.ifBlank { target.name }))
                } else if (hasClusterName(name) || record?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true) {
                    _bikes.value = bikes.value.discover(Bike(device.address, name))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (scan !== this) return
                Log.w(TAG, "BLE scan failed with errorCode=$errorCode")
                finishScan(Discovery.FAILED)
            }
        }
        scan = callback
        try {
            val mode = when {
                target != null && retry.atLimit -> ScanSettings.SCAN_MODE_LOW_POWER
                target != null && retry.isBackingOff -> ScanSettings.SCAN_MODE_BALANCED
                else -> ScanSettings.SCAN_MODE_LOW_LATENCY
            }
            val filters = if (target == null) emptyList() else listOf(ScanFilter.Builder().setDeviceAddress(target.address).build())
            scanner.startScan(filters, ScanSettings.Builder().setScanMode(mode).build(), callback)
            mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
        } catch (_: SecurityException) {
            finishScan(Discovery.PERMISSION)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not start scan: ${e.message}")
            finishScan(Discovery.FAILED)
        }
    }

    private fun finishScan(result: Discovery) {
        stopScan()
        if (picking) _bikes.value = bikes.value.copy(discovery = result)
        else scheduleReconnect(LinkPhase.SCANNING, when (result) {
            Discovery.FINISHED -> LinkDetail.NOT_FOUND
            Discovery.PERMISSION -> LinkDetail.SCAN_PERMISSION
            else -> LinkDetail.SCAN_FAILED
        })
    }

    private fun stopScan() {
        val callback = scan ?: return
        scan = null
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        try {
            if (hasScanPermission()) getAdapter()?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: SecurityException) {
            Log.w(TAG, "Bluetooth scan permission revoked")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not stop BLE scan", e)
        }
    }

    private fun connect(bike: Bike) {
        val adapter = getAdapter() ?: return
        if (session != null || !hasConnectPermission()) return
        val device = adapter.getRemoteDevice(bike.address)
        val name = getDeviceName(device)?.takeIf { it.isNotBlank() } ?: bike.name
        _connectionState.value = BleConnectionState(LinkPhase.CONNECTING, name, bike.address)
        session = GattSession(
            start = { step -> startStep(device, step) },
            write = ::writeFrame,
            setTimeout = { delay ->
                mainHandler.removeCallbacks(operationTimeout)
                if (delay != null) mainHandler.postDelayed(operationTimeout, delay)
            },
            onReady = {
                if (session?.polling == true) mainHandler.post(pollControls)
                Log.i(TAG, "Cluster ready, polling=${session?.polling}")
                retry.reset()
                val verified = bikes.value.verified(Bike(bike.address, name))
                _bikes.value = verified
                prefs.edit {
                    putString(BikeList.LAST, bike.address)
                    verified.saved.forEach { putString(BikeList.PREFIX + it.address, it.name) }
                }
                _connectionState.value = BleConnectionState(LinkPhase.LINKED, name, bike.address)
            },
            onFailure = ::recover,
            onPollStarted = { mainHandler.postDelayed(pollControls, CONTROL_INTERVAL_MS) },
            monitor = monitor,
            onAck = { onControlAck?.invoke() }
        )
        session?.connect(retry.shortConnect)
    }

    private fun startStep(device: BluetoothDevice, step: Step): Boolean {
        return hasConnectPermission() && try {
            val gatt = bluetoothGatt
            when (step) {
                Step.CONNECT -> {
                    bluetoothGatt = connectGattCompat(device)
                    bluetoothGatt != null
                }
                Step.MTU -> gatt?.requestMtu(247) == true
                Step.DISCOVER -> gatt?.discoverServices() == true
                Step.SUBSCRIBE -> {
                    val controls = controlChannel ?: return false
                    val cccd = controls.getDescriptor(CCCD_UUID) ?: return false
                    gatt != null && gatt.setCharacteristicNotification(controls, true) && enableCccdNotification(gatt, cccd)
                }
                Step.BASELINE -> {
                    val controls = controlChannel ?: return false
                    gatt?.readCharacteristic(controls) == true
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Bluetooth permission revoked during GATT $step", e)
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "GATT $step failed: ${e.message}")
            false
        }
    }

    @Throws(SecurityException::class)
    @Suppress("DEPRECATION")
    private fun connectGattCompat(device: BluetoothDevice): BluetoothGatt? {
        return if (Build.VERSION.SDK_INT >= 37) {
            val settings = android.bluetooth.BluetoothGattConnectionSettings.Builder()
                .setAutoConnectEnabled(false).setTransport(BluetoothDevice.TRANSPORT_LE).build()
            device.connectGatt(settings, ContextCompat.getMainExecutor(context), gattCallback)
        } else {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, mainHandler)
        }
    }

    private fun recover(failure: GattSession.Failure) {
        Log.w(TAG, failure.message)
        val current = connectionState.value
        cleanupGattConnection()
        when {
            !hasConnectPermission() -> _connectionState.value = BleConnectionState(LinkPhase.PERMISSION)
            bikes.value.retryAfterLoss(current.address) -> scheduleReconnect(current.phase, failure.detail)
            !picking -> _connectionState.value = current.copy(phase = LinkPhase.FAILED, detail = failure.detail)
        }
    }

    private fun cleanupGattConnection() {
        mainHandler.removeCallbacks(pollControls)
        session?.close()
        session = null
        controlChannel = null
        val gatt = bluetoothGatt
        bluetoothGatt = null
        _connectionState.value = BleConnectionState()
        if (gatt != null && hasConnectPermission()) {
            try {
                gatt.disconnect()
            } catch (e: SecurityException) {
                Log.w(TAG, "Bluetooth permission revoked during GATT disconnect", e)
            } catch (e: RuntimeException) {
                Log.w(TAG, "GATT disconnect failed", e)
            }
            try {
                gatt.close()
            } catch (e: SecurityException) {
                Log.w(TAG, "Bluetooth permission revoked during GATT close", e)
            } catch (e: RuntimeException) {
                Log.w(TAG, "GATT close failed", e)
            }
        }
    }

    private fun cancelAttempts() {
        retry.reset()
        mainHandler.removeCallbacks(reconnectRunnable)
        stopScan()
        cleanupGattConnection()
    }

    private fun disconnect() {
        cancelAttempts()
        _bikes.value = bikes.value.endDiscovery()
        _connectionState.value = BleConnectionState(LinkPhase.OFF)
    }

    internal fun syncVolume(level: Int) { session?.controls?.syncAuthoritativeVolume(level) }

    fun sendTelemetry(batteryPercent: Int, volumeLevel: Int, isHeadset: Boolean) {
        val link = session?.takeIf { it.ready } ?: return
        telemetrySeq++
        link.enqueue(CHAR_TELEMETRY_UUID, PulsarProtocol.buildCompactTelemetryFrame(batteryPercent, volumeLevel, isHeadset, telemetrySeq, link.acks))
    }

    internal fun sendMedia(frame: ByteArray) { session?.enqueue(CHAR_MEDIA_UUID, frame) }

    @Suppress("DEPRECATION")
    private fun writeFrame(uuid: UUID, data: ByteArray): Boolean {
        val gatt = bluetoothGatt ?: return false
        return hasConnectPermission() && try {
            val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(uuid) ?: return false
            val writeType = gattWriteType(characteristic.properties, uuid == CHAR_MEDIA_UUID) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = gatt.writeCharacteristic(characteristic, data, writeType)
                status == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.value = data
                characteristic.writeType = writeType
                gatt.writeCharacteristic(characteristic)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Bluetooth permission revoked during writing characteristic", e)
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "Error writing characteristic: ${e.message}")
            false
        }
    }

    @Throws(SecurityException::class)
    @Suppress("DEPRECATION")
    private fun enableCccdNotification(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(descriptor)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        private fun current(gatt: BluetoothGatt): GattSession? = session?.takeIf { gatt === bluetoothGatt }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val link = current(gatt) ?: return
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                val detail = if (link.ready) LinkDetail.LINK_LOST else LinkDetail.CONNECT_FAILED
                recover(GattSession.Failure(detail, "Disconnected (status=$status)"))
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (connectionState.value.phase == LinkPhase.CONNECTING) {
                    _connectionState.value = connectionState.value.copy(detail = LinkDetail.CHECKING)
                }
                link.complete(Step.CONNECT, true)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            current(gatt)?.mtuChanged(status == BluetoothGatt.GATT_SUCCESS, mtu)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val link = current(gatt) ?: return
            val service = gatt.getService(SERVICE_UUID)
            val controls = service?.getCharacteristic(CHAR_CONTROLS_UUID)
            val flags = controls?.properties ?: 0
            val readable = flags and BluetoothGattCharacteristic.PROPERTY_READ != 0
            val notify = flags and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
            val telemetry = service?.getCharacteristic(CHAR_TELEMETRY_UUID)?.properties ?: 0
            val media = service?.getCharacteristic(CHAR_MEDIA_UUID)?.properties ?: 0
            val compatible = readable &&
                gattWriteType(telemetry, preferNoResponse = false) != null && gattWriteType(media, preferNoResponse = true) != null
            val success = status == BluetoothGatt.GATT_SUCCESS
            Log.i(TAG, "OTC discovery status=$status compatible=$compatible controlFlags=$flags")
            if (success && compatible) controlChannel = controls
            link.discovered(success, poll = !notify, compatible = compatible)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CCCD_UUID && descriptor.characteristic.uuid == CHAR_CONTROLS_UUID) {
                current(gatt)?.complete(Step.SUBSCRIBE, status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) = readControls(gatt, characteristic, value, status)

        private fun readControls(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
            if (characteristic.uuid == CHAR_CONTROLS_UUID) {
                val link = current(gatt) ?: return
                val success = status == BluetoothGatt.GATT_SUCCESS
                if (link.ready) {
                    link.polled(value, success)?.let { handlebarListener?.invoke(it) }
                } else {
                    Log.i(TAG, "Controls baseline status=$status bytes=${value?.size}")
                    link.baseline(value, success)
                }
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) { readControls(gatt, characteristic, characteristic.value, status) }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            current(gatt)?.written(characteristic.uuid, status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) = handleControls(gatt, characteristic, value)

        private fun handleControls(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == CHAR_CONTROLS_UUID) { current(gatt)?.notification(value)?.let { handlebarListener?.invoke(it) } }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) { characteristic.value?.let { handleControls(gatt, characteristic, it) } }
        }
    }

    fun destroy() {
        monitor?.close()
        try {
            context.unregisterReceiver(bluetoothStateReceiver)
        } catch (_: Exception) {
        }
        disconnect()
        mainHandler.removeCallbacksAndMessages(null)
        handlebarListener = null
        onControlAck = null
    }

    companion object {
        private const val TAG = "PulsarBleManager"
        private val CLUSTER_HINTS = listOf("PULSAR", "DOMINAR", "BAJAJ", "OTC", "CLUSTER")
        private const val SCAN_TIMEOUT_MS = 20_000L
        private const val CONTROL_INTERVAL_MS = 120L

        private val SERVICE_UUID: UUID = UUID.fromString(PulsarProtocol.SERVICE_UUID)
        private val CHAR_TELEMETRY_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_TELEMETRY_UUID)
        private val CHAR_MEDIA_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_MEDIA_UUID)
        private val CHAR_CONTROLS_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_CONTROLS_UUID)
        private val CCCD_UUID: UUID = UUID.fromString(PulsarProtocol.CCCD_DESCRIPTOR_UUID)
    }
}

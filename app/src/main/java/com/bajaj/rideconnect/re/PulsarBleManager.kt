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
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.bajaj.rideconnect.re.GattSession.Step
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class LinkPhase(val label: Int) {
    OFF(R.string.status_off),
    STANDBY(R.string.status_standby),
    PERMISSION(R.string.status_permission),
    SCANNING(R.string.status_scanning),
    CONNECTING(R.string.status_connecting),
    RETRY(R.string.status_retry),
    LINKED(R.string.status_linked)
}

data class BleConnectionState(
    val phase: LinkPhase = LinkPhase.STANDBY,
    val deviceName: String = "",
    val deviceAddress: String = ""
) {
    val isConnected: Boolean get() = phase == LinkPhase.LINKED
    val busy: Boolean get() = phase == LinkPhase.CONNECTING || phase == LinkPhase.SCANNING
}

class PulsarBleManager(context: Context) {

    private val context: Context = context.applicationContext
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null

    internal val monitor = controlMonitorFactory(this.context)
    private var session: GattSession? = null
    private val operationTimeout = Runnable { session?.timeout() }
    private var scanBeforeDirectRetry = false

    private val _connectionState = MutableStateFlow(BleConnectionState())
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    internal var onControlAck: (() -> Unit)? = null
    internal var onBondChanged: (() -> Unit)? = null
    var handlebarListener: ((PulsarProtocol.HandlebarEvent) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val isScanning get() = connectionState.value.phase == LinkPhase.SCANNING
    private val retry = ReconnectDelay()
    private var autoReconnect = true
    private var telemetrySeq: Byte = 0

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED && session?.ready == true) {
                onBondChanged?.invoke()
            } else if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        Log.i(TAG, "Bluetooth turned ON. Triggering auto-scan/connect...")
                        startScanOrConnect()
                    }

                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        Log.i(TAG, "Bluetooth turned OFF. Resetting connection state...")
                        disconnect()
                    }
                }
            }
        }
    }

    private val scanTimeoutRunnable = Runnable {
        if (isScanning) {
            Log.i(TAG, "BLE scan timed out after ${SCAN_TIMEOUT_MS}ms; scheduling retry...")
            scanBeforeDirectRetry = false
            stopScan()
            scheduleReconnect()
        }
    }

    private val reconnectRunnable = Runnable {
        val current = _connectionState.value
        if (current.phase == LinkPhase.RETRY && autoReconnect) {
            Log.i(TAG, "Triggering automatic cluster reconnect...")
            startScanOrConnect()
        }
    }

    private fun scheduleReconnect() {
        if (!autoReconnect) return
        mainHandler.removeCallbacks(reconnectRunnable)
        _connectionState.value = BleConnectionState(LinkPhase.RETRY)
        val delay = retry.next()
        Log.i(TAG, "Retry in ${delay}ms")
        mainHandler.postDelayed(reconnectRunnable, delay)
    }

    private val prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        val manager = this.context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.let { this.bluetoothAdapter = it.adapter }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this.context, bluetoothStateReceiver, filter, ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_ADMIN
            ) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun getDeviceName(device: BluetoothDevice?): String? {
        device ?: return null
        if (!hasConnectPermission()) return null
        return try {
            device.name
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading device name: ${e.message}")
            null
        }
    }

    private fun isMatchingCluster(name: String?, address: String?): Boolean {
        if (address.isNullOrEmpty()) return false
        val savedMac = prefs.getString(KEY_LAST_MAC, null)
        if (!savedMac.isNullOrEmpty() && address.equals(savedMac, ignoreCase = true)) return true
        name ?: return false
        val upper = name.uppercase()
        return upper.contains("PULSAR") || upper.contains("NS400") || upper.contains("DOMINAR") || upper.contains(
            "BAJAJ"
        ) || upper.contains("OTC") || upper.contains("CLUSTER")
    }

    private fun getAdapter(): BluetoothAdapter? {
        if (bluetoothAdapter == null || bluetoothAdapter?.isEnabled != true) {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            manager?.let { this.bluetoothAdapter = it.adapter }
        }
        return bluetoothAdapter
    }

    fun isBluetoothEnabled(): Boolean = getAdapter()?.isEnabled == true

    private fun openBluetoothSettings(callingContext: Context) {
        try {
            callingContext.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch Bluetooth settings: ${e.message}")
        }
    }

    fun requestEnableBluetooth(callingContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ContextCompat.checkSelfPermission(
                callingContext, Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            openBluetoothSettings(callingContext)
            return
        }

        try {
            callingContext.startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            openBluetoothSettings(callingContext)
        }
    }

    fun retryNow() {
        if (connectionState.value.busy || connectionState.value.isConnected) return
        retry.reset()
        scanBeforeDirectRetry = false
        startScanOrConnect()
    }

    fun startScanOrConnect() {
        autoReconnect = true
        val adapter = getAdapter()
        if (adapter == null || !adapter.isEnabled) {
            Log.i(TAG, "Bluetooth not available or disabled.")
            disconnect()
            return
        }

        val current = _connectionState.value
        if (current.isConnected || current.busy) {
            Log.d(TAG, "Already connected or connecting. Skipping scan/connect.")
            return
        }

        if (!hasConnectPermission()) {
            _connectionState.value = BleConnectionState(LinkPhase.PERMISSION)
            return
        }

        mainHandler.removeCallbacks(reconnectRunnable)
        val canScan = hasScanPermission()
        val savedMac = prefs.getString(KEY_LAST_MAC, null)
        // Skip direct connections for one scan after a failed handshake.
        val paired = if (canScan && scanBeforeDirectRetry) null else try {
            adapter.bondedDevices
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading bonded devices: ${e.message}")
            null
        }

        if (paired != null) {
            val savedDevice = savedMac?.takeIf { it.isNotEmpty() }?.let { mac ->
                paired.firstOrNull { it.address.equals(mac, ignoreCase = true) }
            }
            val targetDevice = savedDevice ?: paired.firstOrNull {
                isMatchingCluster(getDeviceName(it), it.address)
            }
            if (targetDevice != null) {
                val name = getDeviceName(targetDevice)
                Log.i(TAG, "Connecting to paired NS400Z cluster: $name [${targetDevice.address}]")
                connect(targetDevice.address, name)
                return
            }
        }

        if (!canScan) {
            Log.w(TAG, "BLE scan permission not granted")
            if (!savedMac.isNullOrEmpty()) {
                Log.i(TAG, "Falling back to direct GATT connect for saved MAC [$savedMac]")
                connect(savedMac)
            } else {
                _connectionState.value = BleConnectionState(LinkPhase.PERMISSION)
            }
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            scheduleReconnect()
            return
        }
        try {
            _connectionState.value = BleConnectionState(LinkPhase.SCANNING)
            Log.i(TAG, "Starting BLE scan for NS400Z peripheral...")
            val mode = if (retry.isBackingOff) {
                ScanSettings.SCAN_MODE_BALANCED
            } else {
                ScanSettings.SCAN_MODE_LOW_LATENCY
            }
            val scanSettings = ScanSettings.Builder().setScanMode(mode).build()
            scanner.startScan(emptyList<ScanFilter>(), scanSettings, scanCallback)
            mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
        } catch (e: SecurityException) {
            Log.w(TAG, "Scan permission revoked", e)
            _connectionState.value = BleConnectionState(LinkPhase.PERMISSION)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not start scan: ${e.message}")
            scheduleReconnect()
        }
    }

    private fun stopScan() {
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        val adapter = getAdapter()
        if (isScanning && adapter != null && hasScanPermission()) {
            try {
                adapter.bluetoothLeScanner?.stopScan(scanCallback)
            } catch (e: SecurityException) {
                Log.w(TAG, "Bluetooth permission revoked during stopping BLE scan", e)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Error stopping BLE scan: ${e.message}")
            }
        }
        if (isScanning) _connectionState.value = BleConnectionState()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!isScanning) return
            val device = result.device
            var name = getDeviceName(device)
            if (name.isNullOrEmpty() && result.scanRecord != null) {
                name = result.scanRecord?.deviceName
            }
            val advertisesOtcService =
                result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
            if (advertisesOtcService || isMatchingCluster(name, device.address)) {
                Log.i(TAG, "Discovered Pulsar cluster in BLE scan: $name [${device.address}]")
                stopScan()
                connect(device.address, name)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            if (!isScanning) return
            scanBeforeDirectRetry = false
            Log.w(TAG, "BLE scan failed with errorCode=$errorCode")
            mainHandler.removeCallbacks(scanTimeoutRunnable)
            scheduleReconnect()
        }
    }

    private fun connect(deviceAddress: String, deviceName: String? = null) {
        val adapter = getAdapter() ?: return
        if (session != null || !hasConnectPermission()) return
        val device = adapter.getRemoteDevice(deviceAddress)
        _connectionState.value = BleConnectionState(
            phase = LinkPhase.CONNECTING,
            deviceName = deviceName ?: getDeviceName(device).orEmpty(),
            deviceAddress = deviceAddress
        )
        session = GattSession(
            start = { step -> startStep(device, step) },
            write = ::writeFrame,
            setTimeout = { delay ->
                mainHandler.removeCallbacks(operationTimeout)
                if (delay != null) mainHandler.postDelayed(operationTimeout, delay)
            },
            onReady = {
                scanBeforeDirectRetry = false
                retry.reset()
                prefs.edit { putString(KEY_LAST_MAC, deviceAddress) }
                _connectionState.value = _connectionState.value.copy(phase = LinkPhase.LINKED)
            },
            onFailure = ::recover,
            monitor = monitor,
            onAck = { onControlAck?.invoke() }
        )
        session?.connect()
    }

    private fun startStep(device: BluetoothDevice, step: Step): Boolean {
        if (!hasConnectPermission()) return false
        return try {
            val gatt = bluetoothGatt
            when (step) {
                Step.CONNECT -> {
                    bluetoothGatt = connectGattCompat(device)
                    bluetoothGatt != null
                }
                Step.MTU -> gatt?.requestMtu(247) == true
                Step.DISCOVER -> gatt?.discoverServices() == true
                Step.SUBSCRIBE -> {
                    val service = gatt?.getService(SERVICE_UUID) ?: return false
                    if (service.getCharacteristic(CHAR_TELEMETRY_UUID) == null ||
                        service.getCharacteristic(CHAR_MEDIA_UUID) == null
                    ) return false
                    val controls = service.getCharacteristic(CHAR_CONTROLS_UUID) ?: return false
                    val cccd = controls.getDescriptor(CCCD_UUID) ?: return false
                    gatt.setCharacteristicNotification(controls, true) &&
                        enableCccdNotification(gatt, cccd)
                }
                Step.BASELINE -> {
                    val controls = gatt?.getService(SERVICE_UUID)
                        ?.getCharacteristic(CHAR_CONTROLS_UUID) ?: return false
                    gatt.readCharacteristic(controls)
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
            device.connectGatt(
                context, false, gattCallback, BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, mainHandler
            )
        }
    }

    private fun recover(reason: String) {
        Log.w(TAG, reason)
        val state = _connectionState.value
        scanBeforeDirectRetry = state.phase == LinkPhase.CONNECTING
        cleanupGattConnection()
        scheduleReconnect()
    }

    private fun cleanupGattConnection() {
        mainHandler.removeCallbacks(operationTimeout)
        session = null
        val gatt = bluetoothGatt
        bluetoothGatt = null
        _connectionState.value = BleConnectionState()
        if (gatt != null && hasConnectPermission()) {
            try {
                gatt.disconnect()
            } catch (e: SecurityException) {
                Log.w(TAG, "GATT disconnect failed: ${e.message}")
            }
            try {
                gatt.close()
            } catch (e: SecurityException) {
                Log.w(TAG, "GATT close failed: ${e.message}")
            }
        }
    }

    private fun disconnect() {
        autoReconnect = false
        retry.reset()
        scanBeforeDirectRetry = false
        mainHandler.removeCallbacks(reconnectRunnable)
        stopScan()
        cleanupGattConnection()
        _connectionState.value = BleConnectionState(LinkPhase.OFF)
    }

    internal fun pairedAddress(): String? {
        if (!hasConnectPermission() || session?.ready != true) return null
        return try {
            bluetoothGatt?.device?.takeIf { it.bondState == BluetoothDevice.BOND_BONDED }?.address
        } catch (_: SecurityException) {
            null
        }
    }

    internal fun sendTurn(turn: Turn?) {
        sendOptional(CHAR_NAV_UUID, PulsarProtocol.buildTurnFrame(turn))
    }

    internal fun sendAlert(type: PulsarProtocol.AlertType, sender: String) {
        val uuid = if (type == PulsarProtocol.AlertType.MISSED_CALL) CHAR_MISSED_UUID else CHAR_ALERT_UUID
        sendOptional(uuid, PulsarProtocol.buildAlertFrame(type, sender))
    }

    internal fun cancelAlert(missed: Boolean) {
        session?.cancel(if (missed) CHAR_MISSED_UUID else CHAR_ALERT_UUID)
    }

    private fun sendOptional(uuid: UUID, data: ByteArray) {
        val characteristic = bluetoothGatt?.getService(SERVICE_UUID)?.getCharacteristic(uuid) ?: return
        val writable = BluetoothGattCharacteristic.PROPERTY_WRITE or
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        if (characteristic.properties and writable != 0) session?.enqueue(uuid, data)
    }

    internal fun syncVolume(level: Int) {
        session?.controls?.syncAuthoritativeVolume(level)
    }

    fun sendTelemetry(
        batteryPercent: Int, signalBars: Int, volumeLevel: Int, isHeadset: Boolean,
        alerts: PulsarProtocol.Alerts
    ) {
        val link = session?.takeIf { it.ready } ?: return
        telemetrySeq++
        link.enqueue(
            CHAR_TELEMETRY_UUID, PulsarProtocol.buildCompactTelemetryFrame(
                batteryPercent, signalBars, volumeLevel, isHeadset, telemetrySeq, alerts, link.acks
            )
        )
    }

    fun sendMedia(
        title: String?, artist: String?, album: String?, posSec: Int, durSec: Int, state: Int
    ) {
        val link = session?.takeIf { it.ready } ?: return
        link.enqueue(
            CHAR_MEDIA_UUID, PulsarProtocol.buildMediaFrame(title, artist, album, posSec, durSec, state)
        )
    }

    @Suppress("DEPRECATION")
    private fun writeFrame(uuid: UUID, data: ByteArray): Boolean {
        val gatt = bluetoothGatt ?: return false
        if (!hasConnectPermission()) return false
        return try {
            val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(uuid) ?: return false
            val properties = characteristic.properties
            val noResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            val acknowledged = properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
            val writeType = if (noResponse && (uuid == CHAR_MEDIA_UUID || !acknowledged)) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = gatt.writeCharacteristic(
                    characteristic, data, writeType
                )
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
    private fun enableCccdNotification(
        gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(
                descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(descriptor)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        private fun current(gatt: BluetoothGatt): GattSession? =
            session?.takeIf { gatt === bluetoothGatt }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val link = current(gatt) ?: return
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                recover("Disconnected (status=$status)")
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                link.complete(Step.CONNECT, true)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            // The largest frame must fit in one write without response, including the ATT header.
            current(gatt)?.complete(
                Step.MTU, status == BluetoothGatt.GATT_SUCCESS && mtu >= PulsarProtocol.MEDIA_BYTES + 3
            )
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            current(gatt)?.complete(Step.DISCOVER, status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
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

        private fun readControls(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int
        ) {
            if (characteristic.uuid == CHAR_CONTROLS_UUID) {
                current(gatt)?.baseline(value, status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                readControls(gatt, characteristic, characteristic.value, status)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            current(gatt)?.written(characteristic.uuid, status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) = handleControls(gatt, characteristic, value)

        private fun handleControls(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (characteristic.uuid == CHAR_CONTROLS_UUID) {
                current(gatt)?.notification(value)?.let { handlebarListener?.invoke(it) }
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                characteristic.value?.let { handleControls(gatt, characteristic, it) }
            }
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
    }

    companion object {
        private const val TAG = "PulsarBleManager"
        private const val PREFS_NAME = "pulsar_ble_prefs"
        private const val KEY_LAST_MAC = "last_cluster_mac"
        private const val SCAN_TIMEOUT_MS = 20000L

        private val SERVICE_UUID: UUID = UUID.fromString(PulsarProtocol.SERVICE_UUID)
        private val CHAR_NAV_UUID = UUID.fromString(PulsarProtocol.CHAR_NAV_UUID)
        private val CHAR_MISSED_UUID = UUID.fromString(PulsarProtocol.CHAR_MISSED_UUID)
        private val CHAR_ALERT_UUID = UUID.fromString(PulsarProtocol.CHAR_ALERT_UUID)
        private val CHAR_TELEMETRY_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_TELEMETRY_UUID)
        private val CHAR_MEDIA_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_MEDIA_UUID)
        private val CHAR_CONTROLS_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_CONTROLS_UUID)
        private val CCCD_UUID: UUID = UUID.fromString(PulsarProtocol.CCCD_DESCRIPTOR_UUID)
    }
}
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedList
import java.util.Queue
import java.util.UUID

data class BleConnectionState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val deviceName: String = "",
    val deviceAddress: String = ""
)

class PulsarBleManager(context: Context) {

    private val context: Context = context.applicationContext
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null

    private var charTelemetry: BluetoothGattCharacteristic? = null
    private var charMedia: BluetoothGattCharacteristic? = null
    private var charControls: BluetoothGattCharacteristic? = null

    private val _connectionState = MutableStateFlow(BleConnectionState())
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    var handlebarListener: ((PulsarProtocol.HandlebarEvent) -> Unit)? = null
    var onConnectedListener: (() -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isScanning = false

    @Volatile
    private var autoReconnect = true
    private var telemetrySeq: Byte = 0

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        Log.i(TAG, "Bluetooth turned ON. Triggering auto-scan/connect...")
                        startScanOrConnect()
                    }

                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        Log.i(TAG, "Bluetooth turned OFF. Resetting connection state...")
                        stopScan()
                        disconnect()
                        _connectionState.value = BleConnectionState()
                    }
                }
            }
        }
    }

    private class GattWriteTask(
        val characteristic: BluetoothGattCharacteristic,
        val data: ByteArray,
        val writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
    )

    private val writeQueue: Queue<GattWriteTask> = LinkedList()
    private var isWriting = false
    private var currentTask: GattWriteTask? = null

    @Volatile
    private var isConnectionPrimed = false

    private val writeTimeoutRunnable = Runnable {
        synchronized(writeQueue) {
            if (isWriting) {
                Log.w(
                    TAG,
                    "GATT write watchdog timed out after ${WRITE_TIMEOUT_MS}ms! Recovering queue..."
                )
                isWriting = false
                currentTask = null
                processNextWrite()
            }
        }
    }

    private val scanTimeoutRunnable = Runnable {
        if (isScanning) {
            Log.i(TAG, "BLE scan timed out after ${SCAN_TIMEOUT_MS}ms; scheduling retry...")
            stopScan()
            scheduleReconnect()
        }
    }

    private val connectPrimingTimeoutRunnable = Runnable {
        if (_connectionState.value.isConnected && !isConnectionPrimed) {
            Log.w(TAG, "Cluster priming timeout elapsed; invoking fallback onConnected")
            notifyConnectedIfPrimed()
        }
    }

    @Synchronized
    private fun notifyConnectedIfPrimed() {
        mainHandler.removeCallbacks(connectPrimingTimeoutRunnable)
        if (!isConnectionPrimed && _connectionState.value.isConnected) {
            isConnectionPrimed = true
            Log.i(TAG, "GATT link primed -> triggering onConnectedListener")
            mainHandler.post { onConnectedListener?.invoke() }
        }
    }

    private val reconnectRunnable = Runnable {
        val current = _connectionState.value
        if (!current.isConnected && !current.isConnecting && autoReconnect) {
            Log.i(TAG, "Triggering automatic cluster reconnect...")
            startScanOrConnect()
        }
    }

    private fun scheduleReconnect(delayMs: Long = RECONNECT_DELAY_MS) {
        if (!autoReconnect) return
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }


    private val prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        val manager = this.context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.let { this.bluetoothAdapter = it.adapter }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(
            this.context, bluetoothStateReceiver, filter, ContextCompat.RECEIVER_EXPORTED
        )
    }

    fun hasConnectPermission(): Boolean {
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

    fun hasScanPermission(): Boolean {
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

    fun isBluetoothEnabled(): Boolean {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: bluetoothAdapter
        return adapter != null && adapter.isEnabled
    }

    fun requestEnableBluetooth(callingContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ContextCompat.checkSelfPermission(
                callingContext, Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val settingsIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                callingContext.startActivity(settingsIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Could not launch Bluetooth settings: ${e.message}")
            }
            return
        }

        try {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            callingContext.startActivity(enableBtIntent)
        } catch (_: Exception) {
            try {
                val settingsIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                callingContext.startActivity(settingsIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Could not launch Bluetooth settings: ${e.message}")
            }
        }
    }

    fun startScanOrConnect() {
        autoReconnect = true
        val adapter = getAdapter()
        if (adapter == null || !adapter.isEnabled) {
            Log.e(TAG, "Bluetooth not available or disabled.")
            if (_connectionState.value.isConnecting || _connectionState.value.isConnected) {
                _connectionState.value = BleConnectionState()
            }
            return
        }

        val current = _connectionState.value
        if (current.isConnected || current.isConnecting) {
            Log.d(TAG, "Already connected or connecting. Skipping scan/connect.")
            return
        }

        if (!hasConnectPermission()) {
            Log.w(TAG, "BLUETOOTH_CONNECT permission not granted")
            return
        }

        val paired = try {
            adapter.bondedDevices
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading bonded devices: ${e.message}")
            null
        }

        if (paired != null) {
            val savedMac = prefs.getString(KEY_LAST_MAC, null)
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

        if (!hasScanPermission()) {
            Log.w(TAG, "BLE scan permission not granted")
            val savedMac = prefs.getString(KEY_LAST_MAC, null)
            if (!savedMac.isNullOrEmpty()) {
                Log.i(TAG, "Falling back to direct GATT connect for saved MAC [$savedMac]")
                connect(savedMac)
            }
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner != null && !isScanning) {
            isScanning = true
            Log.i(TAG, "Starting BLE scan for NS400Z peripheral...")
            try {
                val scanSettings =
                    ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner.startScan(emptyList<ScanFilter>(), scanSettings, scanCallback)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException starting BLE scan: ${e.message}")
                isScanning = false
                return
            }
            mainHandler.removeCallbacks(scanTimeoutRunnable)
            mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
        }
    }

    fun stopScan() {
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        val adapter = getAdapter()
        if (isScanning && adapter != null && hasScanPermission()) {
            try {
                adapter.bluetoothLeScanner?.stopScan(scanCallback)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException stopping BLE scan: ${e.message}")
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping BLE scan: ${e.message}")
            }
        }
        isScanning = false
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
            Log.w(TAG, "BLE scan failed with errorCode=$errorCode")
            mainHandler.removeCallbacks(scanTimeoutRunnable)
            isScanning = false
            if (!_connectionState.value.isConnected && !_connectionState.value.isConnecting) {
                scheduleReconnect()
            }
        }
    }

    fun connect(deviceAddress: String, deviceName: String? = null) {
        val adapter = getAdapter() ?: return
        val current = _connectionState.value
        if (current.isConnected || current.isConnecting) {
            Log.d(TAG, "Already connected or connecting. Skipping duplicate connect request.")
            return
        }

        if (!hasConnectPermission()) {
            Log.w(TAG, "BLUETOOTH_CONNECT permission not granted for connect()")
            return
        }

        try {
            val device = adapter.getRemoteDevice(deviceAddress)
            val devName = getDeviceName(device)
            val finalName = when {
                !deviceName.isNullOrEmpty() -> deviceName
                !devName.isNullOrEmpty() -> devName
                else -> ""
            }

            _connectionState.value = BleConnectionState(
                isConnecting = true, deviceName = finalName, deviceAddress = deviceAddress
            )

            Log.i(TAG, "Initiating direct GATT connection to $deviceAddress ($finalName)")

            bluetoothGatt?.let {
                try {
                    it.disconnect()
                    it.close()
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException closing previous GATT: ${e.message}")
                } catch (_: Exception) {
                }
                bluetoothGatt = null
            }

            val gatt = connectGattCompat(device)
            if (gatt == null) {
                _connectionState.value = BleConnectionState()
                scheduleReconnect()
            } else {
                bluetoothGatt = gatt
            }
        } catch (e: SecurityException) {
            _connectionState.value = BleConnectionState()
            Log.e(TAG, "SecurityException connecting to GATT: ${e.message}")
        } catch (e: Exception) {
            _connectionState.value = BleConnectionState()
            Log.e(TAG, "Error connecting to GATT: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun connectGattCompat(device: BluetoothDevice): BluetoothGatt? {
        if (!hasConnectPermission()) return null
        return try {
            if (Build.VERSION.SDK_INT >= 37) {
                val settings = android.bluetooth.BluetoothGattConnectionSettings.Builder()
                    .setAutoConnectEnabled(false).setTransport(BluetoothDevice.TRANSPORT_LE).build()
                device.connectGatt(settings, ContextCompat.getMainExecutor(context), gattCallback)
            } else {
                device.connectGatt(
                    context,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M_MASK
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException connecting GATT: ${e.message}")
            null
        }
    }

    private fun cleanupGattConnection(disconnectFirst: Boolean) {
        mainHandler.removeCallbacks(writeTimeoutRunnable)
        mainHandler.removeCallbacks(connectPrimingTimeoutRunnable)
        isConnectionPrimed = false
        charTelemetry = null
        charMedia = null
        charControls = null
        synchronized(writeQueue) {
            writeQueue.clear()
            isWriting = false
            currentTask = null
        }
        bluetoothGatt?.let {
            if (hasConnectPermission()) {
                if (disconnectFirst) {
                    try {
                        it.disconnect()
                    } catch (e: SecurityException) {
                        Log.w(TAG, "SecurityException disconnecting GATT: ${e.message}")
                    } catch (_: Exception) {
                    }
                }
                try {
                    it.close()
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException closing GATT: ${e.message}")
                } catch (_: Exception) {
                }
            }
            bluetoothGatt = null
        }
        _connectionState.value = BleConnectionState()
        PulsarProtocol.resetHandlebarCounters()
    }

    fun disconnect() {
        autoReconnect = false
        mainHandler.removeCallbacks(reconnectRunnable)
        if (isScanning) {
            stopScan()
        } else {
            mainHandler.removeCallbacks(scanTimeoutRunnable)
        }
        cleanupGattConnection(disconnectFirst = true)
    }

    fun sendTelemetry(
        batteryPercent: Int, signalBars: Int, volumeLevel: Int = 5, isHeadset: Boolean = false
    ): Boolean {
        val targetChar = charTelemetry ?: return false
        if (!_connectionState.value.isConnected) return false
        telemetrySeq++
        val frame = PulsarProtocol.buildCompactTelemetryFrame(
            batteryPercent = batteryPercent,
            signalBars = signalBars,
            volumeLevel = volumeLevel,
            isHeadset = isHeadset,
            seqCounter = telemetrySeq
        )
        enqueueWrite(targetChar, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        return true
    }

    fun sendMedia(
        title: String?, artist: String?, album: String?, posSec: Int, durSec: Int, state: Int
    ): Boolean {
        val targetChar = charMedia ?: return false
        if (!_connectionState.value.isConnected) return false
        val frame = PulsarProtocol.buildMediaFrame(title, artist, album, posSec, durSec, state)
        enqueueWrite(targetChar, frame, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        return true
    }

    private fun enqueueWrite(
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
    ) {
        synchronized(writeQueue) {
            writeQueue.removeIf { it.characteristic == characteristic }
            writeQueue.add(GattWriteTask(characteristic, data, writeType))
            if (!isWriting) {
                processNextWrite()
            }
        }
    }

    private fun processNextWrite() {
        synchronized(writeQueue) {
            val gatt = bluetoothGatt
            if (writeQueue.isEmpty() || gatt == null) {
                isWriting = false
                currentTask = null
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                return
            }

            if (!hasConnectPermission()) {
                isWriting = false
                currentTask = null
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                return
            }

            val task = writeQueue.poll() ?: run {
                isWriting = false
                currentTask = null
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                return
            }

            isWriting = true
            currentTask = task

            val result = try {
                writeCharacteristicCompat(gatt, task.characteristic, task.data, task.writeType)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException writing characteristic: ${e.message}")
                false
            } catch (e: Exception) {
                Log.w(TAG, "Error writing characteristic: ${e.message}")
                false
            }

            if (result) {
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                mainHandler.postDelayed(writeTimeoutRunnable, WRITE_TIMEOUT_MS)
            } else {
                isWriting = false
                currentTask = null
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                mainHandler.post { processNextWrite() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int
    ): Boolean {
        return try {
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
            Log.w(TAG, "SecurityException writing characteristic: ${e.message}")
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun enableCccdNotification(
        gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor
    ): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val status = gatt.writeDescriptor(
                    descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                )
                status == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(descriptor)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException writing descriptor: ${e.message}")
            false
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        private fun isActiveGatt(gatt: BluetoothGatt): Boolean =
            bluetoothGatt == null || gatt === bluetoothGatt

        private fun requestMtuOrDiscover(gatt: BluetoothGatt): Boolean =
            hasConnectPermission() && try {
                gatt.requestMtu(247) || run {
                    Log.i(TAG, "MTU request declined; discovering services directly...")
                    gatt.discoverServices()
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException requesting MTU: ${e.message}")
                false
            }

        private fun discoverServicesSafely(gatt: BluetoothGatt): Boolean =
            hasConnectPermission() && try {
                gatt.discoverServices()
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException discovering services: ${e.message}")
                false
            }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isActiveGatt(gatt)) return
            Log.i(TAG, "onConnectionStateChange: status=$status, newState=$newState")

            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Connected to NS400Z GATT Server. Negotiating MTU 247...")
                mainHandler.removeCallbacks(reconnectRunnable)
                isConnectionPrimed = false

                val devName = getDeviceName(gatt.device) ?: _connectionState.value.deviceName
                _connectionState.value = BleConnectionState(
                    isConnected = true,
                    isConnecting = false,
                    deviceName = devName,
                    deviceAddress = gatt.device.address
                )

                if (!requestMtuOrDiscover(gatt)) {
                    cleanupGattConnection(disconnectFirst = true)
                    scheduleReconnect()
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Disconnected from NS400Z (status=$status).")
                cleanupGattConnection(disconnectFirst = false)
                scheduleReconnect()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!isActiveGatt(gatt)) return
            Log.i(TAG, "MTU changed: mtu=$mtu, status=$status -> Discovering services...")
            if (!discoverServicesSafely(gatt)) {
                cleanupGattConnection(disconnectFirst = true)
                scheduleReconnect()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isActiveGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Service discovery failed (status=$status); resetting connection...")
                cleanupGattConnection(disconnectFirst = true)
                scheduleReconnect()
                return
            }

            if (!hasConnectPermission()) {
                cleanupGattConnection(disconnectFirst = false)
                return
            }
            Log.i(TAG, "GATT Services discovered for ${_connectionState.value.deviceName}")

            try {
                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            } catch (e: SecurityException) {
                Log.w(
                    TAG, "SecurityException requesting high connection priority: ${e.message}"
                )
            }

            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                Log.e(TAG, "Primary Service $SERVICE_UUID not found! Disconnecting...")
                cleanupGattConnection(disconnectFirst = true)
                scheduleReconnect()
                return
            }

            prefs.edit { putString(KEY_LAST_MAC, gatt.device.address) }
            charTelemetry = service.getCharacteristic(CHAR_TELEMETRY_UUID)
            charMedia = service.getCharacteristic(CHAR_MEDIA_UUID)
            charControls = service.getCharacteristic(CHAR_CONTROLS_UUID)

            Log.i(
                TAG,
                "Characteristics bound: Telemetry=${charTelemetry != null}, Media=${charMedia != null}, Controls=${charControls != null}"
            )

            var cccdWriteInitiated = false
            charControls?.let { controls ->
                try {
                    gatt.setCharacteristicNotification(controls, true)
                    val cccd = controls.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        cccdWriteInitiated = enableCccdNotification(gatt, cccd)
                        Log.i(
                            TAG,
                            "Subscribed to Handlebar Controls CCCD (0a10), initiated=$cccdWriteInitiated"
                        )
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException setting notification: ${e.message}")
                }
            }

            if (!cccdWriteInitiated) {
                notifyConnectedIfPrimed()
            } else {
                mainHandler.postDelayed(connectPrimingTimeoutRunnable, PRIMING_TIMEOUT_MS)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            if (!isActiveGatt(gatt)) return
            Log.i(TAG, "onDescriptorWrite: ${descriptor.uuid} | status=$status")
            if (status == BluetoothGatt.GATT_SUCCESS && descriptor.characteristic.uuid == CHAR_CONTROLS_UUID) {
                var readInitiated = false
                if (hasConnectPermission()) {
                    try {
                        readInitiated = gatt.readCharacteristic(descriptor.characteristic)
                        Log.i(
                            TAG,
                            "Priming baseline handlebar controls via initial read (initiated=$readInitiated)"
                        )
                    } catch (e: SecurityException) {
                        Log.w(TAG, "SecurityException reading initial controls: ${e.message}")
                    }
                }
                if (!readInitiated) {
                    notifyConnectedIfPrimed()
                }
            } else {
                notifyConnectedIfPrimed()
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (!isActiveGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handleCharacteristicData(characteristic, value)
            }
            if (characteristic.uuid == CHAR_CONTROLS_UUID) {
                notifyConnectedIfPrimed()
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            if (!isActiveGatt(gatt)) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && status == BluetoothGatt.GATT_SUCCESS) {
                characteristic.value?.let { handleCharacteristicData(characteristic, it) }
            }
            if (characteristic.uuid == CHAR_CONTROLS_UUID) {
                notifyConnectedIfPrimed()
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            if (!isActiveGatt(gatt)) return
            synchronized(writeQueue) {
                val active = currentTask
                if (active == null || active.characteristic.uuid != characteristic.uuid) {
                    Log.d(
                        TAG,
                        "Ignoring stale/unmatched onCharacteristicWrite for ${characteristic.uuid}"
                    )
                    return
                }
                mainHandler.removeCallbacks(writeTimeoutRunnable)
                isWriting = false
                currentTask = null
                processNextWrite()
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (!isActiveGatt(gatt)) return
            handleCharacteristicData(characteristic, value)
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (!isActiveGatt(gatt)) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                characteristic.value?.let { handleCharacteristicData(characteristic, it) }
            }
        }

        private fun handleCharacteristicData(
            characteristic: BluetoothGattCharacteristic?, value: ByteArray?
        ) {
            if (characteristic == null || value == null) return

            if (CHAR_CONTROLS_UUID == characteristic.uuid) {
                val event = PulsarProtocol.parseHandlebarPacket(value)
                if (event != null && event.hasAction()) {
                    Log.i(TAG, ">>> [HANDLEBAR ACTION] $event")
                    mainHandler.post {
                        handlebarListener?.invoke(event)
                    }
                }
            }
        }
    }

    fun destroy() {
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
        private const val WRITE_TIMEOUT_MS = 1000L
        private const val SCAN_TIMEOUT_MS = 20000L
        private const val RECONNECT_DELAY_MS = 3500L
        private const val PRIMING_TIMEOUT_MS = 2000L

        val SERVICE_UUID: UUID = UUID.fromString(PulsarProtocol.SERVICE_UUID)
        val CHAR_TELEMETRY_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_TELEMETRY_UUID)
        val CHAR_MEDIA_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_MEDIA_UUID)
        val CHAR_CONTROLS_UUID: UUID = UUID.fromString(PulsarProtocol.CHAR_CONTROLS_UUID)
        val CCCD_UUID: UUID = UUID.fromString(PulsarProtocol.CCCD_DESCRIPTOR_UUID)
    }
}
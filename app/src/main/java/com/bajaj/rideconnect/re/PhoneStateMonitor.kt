package com.bajaj.rideconnect.re

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

class PhoneStateMonitor(
    context: Context,
    private val bleManager: PulsarBleManager,
    private val mediaStateListener: MediaStateListener
) {

    private val context: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private var battery = BatteryReading()
    private var isRunning = false
    private var alerts = PulsarProtocol.Alerts()
    private var liveSignal = false

    internal fun updateRideState(newAlerts: PulsarProtocol.Alerts, useLiveSignal: Boolean) {
        if (alerts == newAlerts && liveSignal == useLiveSignal) return
        mediaStateListener.updateVolumeStream(newAlerts.call)
        alerts = newAlerts
        liveSignal = useLiveSignal
        if (isRunning) dispatchTelemetry()
    }

    private fun signalBars(): Int {
        if (!liveSignal) return DUMMY_SIGNAL_BARS
        return try {
            context.getSystemService(TelephonyManager::class.java)?.signalStrength?.level ?: 0
        } catch (_: SecurityException) {
            0
        } catch (_: UnsupportedOperationException) {
            0
        }
    }

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (isRunning) mediaStateListener.onSystemVolumeChanged()
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isRunning && intent.action == Intent.ACTION_BATTERY_CHANGED && readBattery(intent)) {
                triggerImmediateUpdate()
            }
        }
    }

    private fun readBattery(intent: Intent): Boolean = battery.update(
        intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
        intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    )

    private fun isHeadsetConnected(): Boolean {
        try {
            val am =
                context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return devices.any { it.type in HEADSET_TYPES }
        } catch (_: Exception) {
            return false
        }
    }

    fun dispatchTelemetry(volumeLevel: Int = mediaStateListener.activeVolumeLevel) {
        if (!isRunning || !bleManager.connectionState.value.isConnected) return
        if (battery.percent == null) {
            val manager = context.getSystemService(BatteryManager::class.java)
            val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: return
            battery.update(capacity, 100)
        }
        bleManager.sendTelemetry(
            batteryPercent = battery.percent ?: return,
            signalBars = signalBars(),
            volumeLevel = volumeLevel,
            isHeadset = isHeadsetConnected(),
            alerts = alerts
        )
    }

    private val heartbeatRunnable: Runnable = object : Runnable {
        override fun run() {
            if (isRunning) {
                dispatchTelemetry()
                handler.postDelayed(this, 4000L)
            }
        }
    }

    internal fun triggerImmediateUpdate() {
        if (!isRunning) return
        handler.removeCallbacks(heartbeatRunnable)
        handler.post(heartbeatRunnable)
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        val sticky = ContextCompat.registerReceiver(
            context, stateReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (sticky != null) readBattery(sticky)
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        triggerImmediateUpdate()
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacks(heartbeatRunnable)
        context.unregisterReceiver(stateReceiver)
        context.contentResolver.unregisterContentObserver(volumeObserver)
        battery = BatteryReading()
    }

    companion object {
        private const val DUMMY_SIGNAL_BARS = 4

        private const val TYPE_BLE_HEADSET = 26
        private const val TYPE_BLE_SPEAKER = 27

        private val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            TYPE_BLE_HEADSET,
            TYPE_BLE_SPEAKER
        )
    }
}
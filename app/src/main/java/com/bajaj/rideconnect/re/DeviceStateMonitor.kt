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
import androidx.core.content.ContextCompat

class DeviceStateMonitor(
    context: Context,
    private val bleManager: PulsarBleManager,
    private val mediaStateListener: MediaStateListener,
    private val onLowBattery: (Int) -> Unit
) {

    private val context: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val battery = BatteryReading()
    private var isRunning = false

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

    private fun readBattery(intent: Intent): Boolean {
        val changed = battery.update(
            intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        )
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        battery.lowBatteryAlert(plugged)?.let(onLowBattery)
        return changed
    }

    private fun isHeadsetConnected(): Boolean {
        try {
            val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return false
            return devices.any { it.type in HEADSET_TYPES }
        } catch (_: Exception) {
            return false
        }
    }

    private val linked: Boolean get() = isRunning && bleManager.connectionState.value.isConnected

    private fun dispatchTelemetry() {
        if (battery.percent == null) {
            val manager = context.getSystemService(BatteryManager::class.java)
            val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: return
            battery.update(capacity, 100)
        }
        bleManager.sendTelemetry(
            batteryPercent = battery.percent ?: return,
            volumeLevel = mediaStateListener.activeVolumeLevel,
            isHeadset = isHeadsetConnected()
        )
    }

    private val heartbeatRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!linked) return
            handler.postDelayed(this, 4_000L)
            dispatchTelemetry()
        }
    }

    internal fun triggerImmediateUpdate() {
        handler.removeCallbacks(heartbeatRunnable)
        if (linked) handler.post(heartbeatRunnable)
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
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacks(heartbeatRunnable)
        context.unregisterReceiver(stateReceiver)
        context.contentResolver.unregisterContentObserver(volumeObserver)
    }

    companion object {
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
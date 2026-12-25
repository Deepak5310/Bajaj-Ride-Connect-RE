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

class PhoneStateMonitor(
    context: Context,
    private val bleManager: PulsarBleManager,
    private val mediaStateListener: MediaStateListener,
    private val onLowBattery: (Int) -> Unit
) {

    private val context: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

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
            volumeLevel = volumeLevel,
            isHeadset = isHeadsetConnected()
        )
    }

    private val heartbeatRunnable: Runnable = object : Runnable {
        override fun run() {
            if (isRunning && bleManager.connectionState.value.isConnected) {
                dispatchTelemetry()
                handler.postDelayed(this, 4000L)
            }
        }
    }

    internal fun triggerImmediateUpdate() {
        handler.removeCallbacks(heartbeatRunnable)
        if (isRunning && bleManager.connectionState.value.isConnected) handler.post(heartbeatRunnable)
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
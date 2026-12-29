package com.bajaj.rideconnect.re

import android.app.KeyguardManager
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
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

class DeviceStateMonitor(
    context: Context,
    private val bleManager: PulsarBleManager,
    private val mediaStateListener: MediaStateListener,
    private val onDisplayChanged: (Boolean) -> Unit
) {

    private val context: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val battery = BatteryReading()
    private var isRunning = false

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { if (isRunning) mediaStateListener.onSystemVolumeChanged() }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isRunning) return
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> if (readBattery(intent)) triggerImmediateUpdate()
                Intent.ACTION_SCREEN_OFF -> onDisplayChanged(false)
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> updateDisplay()
            }
        }
    }

    private fun updateDisplay() {
        val interactive = context.getSystemService(PowerManager::class.java).isInteractive
        onDisplayChanged(interactive && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
    }

    private fun readBattery(intent: Intent) =
        battery.update(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1))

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
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val sticky = ContextCompat.registerReceiver(context, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (sticky != null) readBattery(sticky)
        updateDisplay()
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        try {
            context.unregisterReceiver(stateReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "State receiver already unregistered", e)
        }
        try {
            context.contentResolver.unregisterContentObserver(volumeObserver)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to unregister volume observer", e)
        }
    }

    companion object {
        private const val TAG = "DeviceStateMonitor"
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

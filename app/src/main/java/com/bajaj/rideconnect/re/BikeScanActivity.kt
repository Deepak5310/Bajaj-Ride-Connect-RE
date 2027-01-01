package com.bajaj.rideconnect.re

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Some devices reject overlay-only scans even with a running foreground service.
class BikeScanActivity : ComponentActivity(), ServiceConnection {
    private var bound = false
    private lateinit var manager: PulsarBleManager
    private var enabling = false
    private val enable = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        enabling = false
        if (isFinishing) return@registerForActivityResult
        if (it.resultCode == RESULT_OK) scan(afterEnable = true) else finish()
    }
    private val location = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted || !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)) bindHud() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when {
            savedInstanceState != null -> finish()
            intent.action == BluetoothAdapter.ACTION_REQUEST_ENABLE || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> bindHud()
            else -> location.launch(ACCESS_FINE_LOCATION)
        }
    }

    private fun bindHud() {
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        bound = bindService(Intent(this, FloatingHudService::class.java), this, 0)
        if (!bound) finish()
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        manager = (service as FloatingHudService.ScanBinder).manager
        if (intent.action != BluetoothAdapter.ACTION_REQUEST_ENABLE) return scan()

        // Keep the same activity in front across the system prompt and discovery.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || isGranted(BLUETOOTH_CONNECT)) {
            enabling = true
            try {
                enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            } catch (_: RuntimeException) {
                enabling = false
            }
        }
        runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .onFailure { Log.w("BikeScanActivity", "Cannot open Bluetooth settings", it) }
        finish()
    }

    private fun scan(afterEnable: Boolean = false) {
        lifecycleScope.launch {
            lifecycle.withResumed {
                if (afterEnable) manager.openPicker(manager::discoverBikes) else manager.discoverBikes()
            }
            try {
                manager.bikes.first { it.discovery != Discovery.SEARCHING }
            } finally {
                manager.stopDiscovery()
            }
            finish()
        }
    }

    override fun onServiceDisconnected(name: ComponentName) = finish()

    override fun onStop() {
        super.onStop()
        if (bound && !enabling && !isFinishing) finish()
    }

    override fun onDestroy() {
        if (bound) unbindService(this)
        super.onDestroy()
    }
}

package com.bajaj.rideconnect.re

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Android 10–11 need a visible activity to scan with while-in-use Location access over Maps.
class BikeScanActivity : ComponentActivity(), ServiceConnection {
    private var bound = false
    private val location = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted || !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)) bindHud() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) location.launch(ACCESS_FINE_LOCATION) else finish()
    }

    private fun bindHud() {
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        bound = bindService(Intent(this, FloatingHudService::class.java), this, 0)
        if (!bound) finish()
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        val manager = (service as FloatingHudService.ScanBinder).manager
        lifecycleScope.launch {
            manager.discoverBikes()
            try {
                manager.bikes.first { it.discovery != Discovery.SEARCHING }
            } finally {
                manager.stopDiscovery()
            }
            finish()
        }
    }

    override fun onServiceDisconnected(name: ComponentName) = finish()

    override fun onDestroy() {
        if (bound) unbindService(this)
        super.onDestroy()
    }
}

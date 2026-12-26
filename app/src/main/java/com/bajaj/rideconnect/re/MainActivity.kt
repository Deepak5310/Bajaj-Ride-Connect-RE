package com.bajaj.rideconnect.re

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

class MainActivity : ComponentActivity() {

    private var hudStarted = false
    private var hasRequestedPermissions = false
    private var isRequestingPermissions = false
    private var hasRequestedOverlay = false
    private var isRequestingOverlay = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        isRequestingPermissions = false
        checkPermissionsAndProceed()
    }

    private val overlayPermissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isRequestingOverlay = false
        checkPermissionsAndProceed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkPermissionsAndProceed()
    }

    override fun onResume() {
        super.onResume()
        PulsarNotificationService.requestRebindIfGranted(this)

        if (isRequestingOverlay && Settings.canDrawOverlays(this)) { isRequestingOverlay = false }
        checkPermissionsAndProceed()
    }

    private fun hasBluetoothPermissions(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (isGranted(Manifest.permission.BLUETOOTH_CONNECT) && isGranted(Manifest.permission.BLUETOOTH_SCAN))

    private fun getMissingPermissions(): List<String> = buildList {
        fun addIfMissing(permission: String) { if (!isGranted(permission)) add(permission) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            addIfMissing(Manifest.permission.BLUETOOTH_CONNECT)
            addIfMissing(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            addIfMissing(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { addIfMissing(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun checkPermissionsAndProceed() {
        if (isFinishing || hudStarted || isRequestingPermissions || isRequestingOverlay) return

        if (!hasRequestedPermissions) {
            val missing = getMissingPermissions()
            hasRequestedPermissions = true
            if (missing.isNotEmpty()) {
                isRequestingPermissions = true
                permissionLauncher.launch(missing.toTypedArray())
                return
            }
        }

        if (!hasBluetoothPermissions()) {
            Toast.makeText(this, R.string.permission_bluetooth_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            if (hasRequestedOverlay) {
                Toast.makeText(this, R.string.permission_overlay_required, Toast.LENGTH_LONG).show()
                finish()
                return
            }
            requestOverlayPermission()
            return
        }

        launchHudAndMaps()
    }

    private fun launchHudAndMaps() {
        hudStarted = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            Toast.makeText(this, R.string.location_scan_hint, Toast.LENGTH_LONG).show()
        }
        FloatingHudService.start(this)
        launchGoogleMaps()
        finish()
    }

    private fun requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) return
        isRequestingOverlay = true
        hasRequestedOverlay = true
        try {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri())
            overlayPermissionLauncher.launch(intent)
        } catch (_: Exception) {
            try {
                overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                isRequestingOverlay = false
            }
        }
    }

    private fun launchGoogleMaps() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, "google.navigation:q=".toUri()).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                val genericIntent = Intent(Intent.ACTION_VIEW, "geo:0,0?q=".toUri()).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                startActivity(genericIntent)
            } catch (_: Exception) {
                Toast.makeText(this, R.string.maps_not_installed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

internal fun Context.isGranted(permission: String): Boolean = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

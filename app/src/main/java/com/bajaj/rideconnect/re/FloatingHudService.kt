package com.bajaj.rideconnect.re

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.bajaj.rideconnect.re.ui.cockpit.BikePanel
import com.bajaj.rideconnect.re.ui.cockpit.CockpitHud
import com.bajaj.rideconnect.re.ui.cockpit.HudState
import com.bajaj.rideconnect.re.ui.cockpit.PillNotice
import com.bajaj.rideconnect.re.ui.theme.MyPulsarTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class FloatingHudService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val overlayContext by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
    }
    private val windowManager by lazy { overlayContext.getSystemService(WindowManager::class.java) }
    private var composeView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private val rideSettings by lazy { RideSettings(this) }
    private val hudPrefs by lazy { getSharedPreferences("hud", MODE_PRIVATE) }
    private val pill by lazy { PillPosition(hudPrefs.getFloat(PILL_POSITION, 0.5f)) }
    private val hud by lazy { HudState(hudPrefs) }
    private var isExpanded = true
    private var timelineRequested = false

    private lateinit var mediaStateListener: MediaStateListener
    private lateinit var bleManager: PulsarBleManager
    private lateinit var deviceStateMonitor: DeviceStateMonitor

    internal inner class ScanBinder : Binder() {
        val manager get() = bleManager
    }

    override fun onBind(intent: Intent): Binder = ScanBinder()

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performAttach()
        savedStateRegistryController.performRestore(null)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        bleManager = PulsarBleManager(this)
        startInForeground()
        mediaStateListener = MediaStateListener(this, rideSettings)
        isExpanded = !hud.collapsed && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        deviceStateMonitor = DeviceStateMonitor(this, bleManager, mediaStateListener, ::onDisplayChanged)

        bleManager.onControlAck = deviceStateMonitor::triggerImmediateUpdate
        bleManager.handlebarListener = { ev ->
            if (ev.dismissHud) {
                if (isExpanded) hud.collapse(true)
            } else {
                mediaStateListener.handleHandlebarEvent(ev)
            }
        }

        mediaStateListener.onVolumeSync = { level, changed ->
            bleManager.syncVolume(level)
            if (changed) {
                hud.notice = PillNotice.Volume(level)
                deviceStateMonitor.triggerImmediateUpdate()
            }
        }

        deviceStateMonitor.start()
        lifecycleScope.launch {
            bleManager.connectionState.collect { state ->
                val linked = state.isConnected
                val sender = if (linked) ClusterMedia(bleManager::sendMedia) else null
                if (!mediaStateListener.setCluster(sender)) return@collect
                hud.notice = PillNotice.Link(linked)
                deviceStateMonitor.triggerImmediateUpdate()
                if (rideSettings[RideOption.VIBRATION]) signalLink(linked)
            }
        }
    }

    private fun onDisplayChanged(active: Boolean) {
        // Pause Compose frames while locked. The linked cluster still needs playback updates.
        lifecycle.currentState = if (active) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
        mediaStateListener.setTimelineVisible(active && timelineRequested)
    }

    private fun onTimelineVisible(visible: Boolean) {
        timelineRequested = visible
        mediaStateListener.setTimelineVisible(visible && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    private fun signalLink(connected: Boolean) {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        val effect = if (connected) {
            VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE)
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 35, 90, 35), -1)
        }
        vibrator.vibrate(effect)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopHud()
            return START_NOT_STICKY
        }
        if (!ensureOverlay()) return START_NOT_STICKY
        mediaStateListener.refreshMediaSessions()
        if (bleManager.connectionState.value.phase != LinkPhase.RETRY) { bleManager.startScanOrConnect() }
        return START_STICKY
    }

    private fun stopHud() {
        bleManager.stopDiscovery()
        Toast.makeText(this, R.string.toast_service_stopped, Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    private fun startInForeground() {
        val channelId = "pulsar_cockpit_channel"
        val nm = getSystemService(NotificationManager::class.java)

        val channel = NotificationChannel(channelId, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val launchIntent = Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        val pendingIntent = PendingIntent.getActivity(this, 0, launchIntent, pendingFlags)

        val stopIntent = Intent(this, FloatingHudService::class.java).apply { action = ACTION_STOP_SERVICE }
        val stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, pendingFlags)

        val notification = NotificationCompat.Builder(this, channelId).setContentTitle(getString(R.string.notification_cockpit_title))
            .setOnlyAlertOnce(true).setSmallIcon(R.drawable.ic_stat_pulsar).setContentIntent(pendingIntent)
            .addAction(0, getString(R.string.action_exit), stopPendingIntent).setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        lifecycleScope.launch {
            bleManager.connectionState.collect { state ->
                val status = getString(state.label)
                val text = if (state.deviceName.isBlank()) status else getString(R.string.bike_connection, state.deviceName, status)
                ServiceCompat.startForeground(
                    this@FloatingHudService, NOTIFICATION_ID,
                    notification.setContentText(text).build(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            }
        }
    }

    private fun overlayUnavailable(): Boolean {
        Toast.makeText(this, R.string.overlay_unavailable, Toast.LENGTH_LONG).show()
        stopSelf()
        return false
    }

    private fun ensureOverlay(): Boolean {
        if (!Settings.canDrawOverlays(this)) return overlayUnavailable()
        if (composeView != null) return true
        val wm = windowManager ?: return overlayUnavailable()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsSides = WindowInsets.Side.LEFT or WindowInsets.Side.RIGHT
            gravity = Gravity.START or Gravity.TOP
        }
        applyOverlayDimensions(params)
        layoutParams = params

        val view = ComposeView(overlayContext).apply {
            setViewTreeLifecycleOwner(this@FloatingHudService)
            setViewTreeViewModelStoreOwner(this@FloatingHudService)
            setViewTreeSavedStateRegistryOwner(this@FloatingHudService)
            setContent { MyPulsarTheme { HudContent() } }
        }

        return try {
            wm.addView(view, params)
            composeView = view
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "Cannot attach HUD", e)
            view.disposeComposition()
            overlayUnavailable()
        }
    }

    @Composable
    private fun HudContent() {
        val mediaInfo by mediaStateListener.mediaTrackInfo.collectAsState()
        val bleState by bleManager.connectionState.collectAsState()

        CockpitHud(
            connection = bleState,
            monitor = bleManager.monitor,
            optionEnabled = rideSettings::get,
            onRideOptionChange = mediaStateListener::changeRideOption,
            hud = hud,
            mediaInfo = mediaInfo,
            positionSeconds = { mediaStateListener.positionSeconds },
            onTimelineVisible = ::onTimelineVisible,
            onPillDrag = ::movePill,
            onPillDragEnd = { hudPrefs.edit { putFloat(PILL_POSITION, pill.fraction) } },
            onExpandedChanged = ::onExpandedChanged,
            onPlayPauseToggle = mediaStateListener::togglePlayPause,
            onSkipNext = mediaStateListener::skipNext,
            onSkipPrevious = mediaStateListener::skipPrevious,
            onSeek = mediaStateListener::seekToRatio,
            onRequestNotificationPermission = ::openNotificationListenerSettings,
            bikePanel = { BikePanel(bleManager, bleState, ::searchBikes) },
            onExitApp = ::stopHud
        )
    }

    private fun onExpandedChanged(expanded: Boolean) {
        if (isExpanded != expanded) {
            isExpanded = expanded
            updateOverlayDimensions()
        }
        if (expanded && !mediaStateListener.mediaTrackInfo.value.hasPermission) { mediaStateListener.refreshMediaSessions() }
    }

    private fun searchBikes() {
        if (!bleManager.isBluetoothEnabled()) return bleManager.requestEnableBluetooth(this)
        val discovery = bleManager.bikes.value.discovery
        val intent = when {
            discovery == Discovery.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            discovery == Discovery.PERMISSION -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
            bleManager.connectionState.value.phase == LinkPhase.PERMISSION -> Intent(this, MainActivity::class.java)
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> Intent(this, BikeScanActivity::class.java)
            else -> return bleManager.discoverBikes()
        }
        if (discovery == Discovery.LOCATION_OFF || discovery == Discovery.PERMISSION) hud.collapse(true)
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open bike discovery", e)
            Toast.makeText(this, R.string.bikes_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeOverlay() {
        val view = composeView ?: return
        composeView = null
        layoutParams = null
        view.disposeComposition()
        try {
            windowManager?.removeView(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "HUD already detached", e)
        }
    }

    private fun applyOverlayDimensions(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape && isExpanded) {
            val screenWidth = maxOf(metrics.widthPixels, metrics.heightPixels)
            // Keep the three playback targets and their padding visible on narrow screens.
            val minimumWidth = (192 * metrics.density).toInt()
            params.width = (screenWidth * 0.30f).toInt().coerceAtLeast(minimumWidth)
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            params.y = 0
        } else {
            val frame = pillFrame()
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.height = (PillPosition.HEIGHT_DP * metrics.density).roundToInt()
            pill.setBounds(frame.top, frame.bottom, params.height, (8 * metrics.density).roundToInt())
            params.y = pill.y
        }
    }

    private fun pillFrame(): Rect {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(metrics.bounds).apply {
                top += insets.top
                bottom -= insets.bottom
            }
        }
        val frame = Rect()
        composeView?.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) {
            val metrics = resources.displayMetrics
            frame.set(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
        return frame
    }

    private fun movePill(delta: Float) {
        if (isExpanded) return
        val params = layoutParams ?: return
        pill.moveBy(delta)
        if (params.y == pill.y) return
        params.y = pill.y
        updateOverlayLayout(params)
    }

    private fun updateOverlayDimensions() {
        val params = layoutParams ?: return
        applyOverlayDimensions(params)
        updateOverlayLayout(params)
    }

    private fun updateOverlayLayout(params: WindowManager.LayoutParams) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        try {
            wm.updateViewLayout(view, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Reattaching HUD after layout failure", e)
            removeOverlay()
            ensureOverlay()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        composeView?.dispatchConfigurationChanged(newConfig)
        composeView?.post { updateOverlayDimensions() }
    }

    private fun openNotificationListenerSettings() {
        if (PulsarNotificationService.isNotificationListenerGranted(this)) {
            mediaStateListener.refreshMediaSessions()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.notification_settings_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        lifecycle.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()

        if (::deviceStateMonitor.isInitialized) deviceStateMonitor.stop()
        if (::bleManager.isInitialized) bleManager.destroy()
        if (::mediaStateListener.isInitialized) mediaStateListener.destroy()
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FloatingHudService"
        private const val PILL_POSITION = "pill_position"
        private const val NOTIFICATION_ID = 4001
        private const val ACTION_STOP_SERVICE = "com.bajaj.rideconnect.re.ACTION_STOP_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, FloatingHudService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

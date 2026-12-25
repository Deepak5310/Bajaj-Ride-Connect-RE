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
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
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
    private var isExpanded: Boolean = true
    private lateinit var mediaStateListener: MediaStateListener
    private lateinit var bleManager: PulsarBleManager
    private lateinit var deviceStateMonitor: DeviceStateMonitor

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performAttach()
        savedStateRegistryController.performRestore(null)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        bleManager = PulsarBleManager(this)
        startInForeground()
        mediaStateListener = MediaStateListener(this, rideSettings)
        isExpanded = !hud.collapsed && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        deviceStateMonitor = DeviceStateMonitor(this, bleManager, mediaStateListener) {
            hud.notice = PillNotice.Battery(it)
        }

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

        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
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
            Toast.makeText(
                this, getString(R.string.toast_service_stopped), Toast.LENGTH_SHORT
            ).show()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!ensureOverlay()) return START_NOT_STICKY
        mediaStateListener.refreshMediaSessions()
        if (bleManager.connectionState.value.phase != LinkPhase.RETRY) {
            bleManager.startScanOrConnect()
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val channelId = "pulsar_cockpit_channel"
        val nm = getSystemService(NotificationManager::class.java)

        val channel = NotificationChannel(
            channelId,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingHudService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.notification_cockpit_title))
            .setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_stat_pulsar).setContentIntent(pendingIntent)
            .addAction(0, getString(R.string.action_exit), stopPendingIntent).setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        lifecycleScope.launch {
            bleManager.connectionState.collect { state ->
                val status = getString(state.phase.label)
                val text = if (state.deviceName.isBlank()) status else
                    getString(R.string.bike_connection, state.deviceName, status)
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
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            gravity = Gravity.START or Gravity.TOP
        }
        applyOverlayDimensions(params, expanded = isExpanded)
        this.layoutParams = params

        val view = ComposeView(overlayContext).apply {
            setViewTreeLifecycleOwner(this@FloatingHudService)
            setViewTreeViewModelStoreOwner(this@FloatingHudService)
            setViewTreeSavedStateRegistryOwner(this@FloatingHudService)
            setContent {
                MyPulsarTheme {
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
                        onTimelineVisible = mediaStateListener::setTimelineVisible,
                        onPillDrag = ::movePill,
                        onPillDragEnd = { hudPrefs.edit { putFloat(PILL_POSITION, pill.fraction) } },
                        onExpandedChanged = { expanded ->
                            if (isExpanded != expanded) {
                                isExpanded = expanded
                                updateOverlayDimensions(expanded)
                            }
                            if (expanded && !mediaStateListener.mediaTrackInfo.value.hasPermission) {
                                mediaStateListener.refreshMediaSessions()
                            }
                        },
                        onPlayPauseToggle = { mediaStateListener.togglePlayPause() },
                        onSkipNext = { mediaStateListener.skipNext() },
                        onSkipPrevious = { mediaStateListener.skipPrevious() },
                        onSeek = { fraction -> mediaStateListener.seekToRatio(fraction) },
                        onRequestNotificationPermission = { openNotificationListenerSettings() },
                        onBikeClick = {
                            if (bleState.isConnected) {
                                Toast.makeText(
                                    this@FloatingHudService,
                                    getString(
                                        R.string.toast_connected,
                                        bleState.deviceName.ifBlank { getString(R.string.cluster_label) }
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (bleState.phase == LinkPhase.PERMISSION) {
                                startActivity(
                                    Intent(this@FloatingHudService, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } else if (bleState.busy) {
                                Toast.makeText(this@FloatingHudService, bleState.phase.label, Toast.LENGTH_SHORT).show()
                            } else if (!bleManager.isBluetoothEnabled()) {
                                bleManager.requestEnableBluetooth(this@FloatingHudService)
                            } else {
                                Toast.makeText(
                                    this@FloatingHudService,
                                    getString(R.string.toast_connecting),
                                    Toast.LENGTH_SHORT
                                ).show()
                                bleManager.retryNow()
                            }
                        },
                        onExitApp = {
                            Toast.makeText(
                                this@FloatingHudService,
                                getString(R.string.toast_service_stopped),
                                Toast.LENGTH_SHORT
                            ).show()
                            stopSelf()
                        })
                }
            }
        }
        return try {
            wm.addView(view, params)
            composeView = view
            true
        } catch (e: RuntimeException) {
            android.util.Log.e("FloatingHudService", "Cannot attach HUD", e)
            view.disposeComposition()
            overlayUnavailable()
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
            android.util.Log.w("FloatingHudService", "HUD already detached", e)
        }
    }

    private fun applyOverlayDimensions(params: WindowManager.LayoutParams, expanded: Boolean) {
        val metrics = resources.displayMetrics
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape && expanded) {
            val screenWidth = maxOf(metrics.widthPixels, metrics.heightPixels)
            // Two 48dp skip targets, a 56dp play target and 40dp of compact padding.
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
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return Rect(metrics.bounds).apply {
                top += insets.top
                bottom -= insets.bottom
            }
        }
        val frame = Rect()
        composeView?.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) frame.set(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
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

    private fun updateOverlayDimensions(expanded: Boolean) {
        val params = layoutParams ?: return
        applyOverlayDimensions(params, expanded)
        updateOverlayLayout(params)
    }

    private fun updateOverlayLayout(params: WindowManager.LayoutParams) {
        val wm = windowManager ?: return
        val view = composeView ?: return
        try {
            wm.updateViewLayout(view, params)
        } catch (e: RuntimeException) {
            android.util.Log.w("FloatingHudService", "Reattaching HUD after layout failure", e)
            removeOverlay()
            ensureOverlay()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        composeView?.dispatchConfigurationChanged(newConfig)
        composeView?.post { updateOverlayDimensions(isExpanded) }
    }

    private fun openNotificationListenerSettings() {
        if (PulsarNotificationService.isNotificationListenerGranted(this)) {
            mediaStateListener.refreshMediaSessions()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this, getString(R.string.notification_settings_not_found), Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()

        if (::deviceStateMonitor.isInitialized) {
            deviceStateMonitor.stop()
        }

        if (::bleManager.isInitialized) {
            bleManager.destroy()
        }

        if (::mediaStateListener.isInitialized) {
            mediaStateListener.destroy()
        }

        removeOverlay()

        super.onDestroy()
    }

    companion object {
        private const val PILL_POSITION = "pill_position"
        private const val NOTIFICATION_ID = 4001
        private const val ACTION_STOP_SERVICE = "com.bajaj.rideconnect.re.ACTION_STOP_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, FloatingHudService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

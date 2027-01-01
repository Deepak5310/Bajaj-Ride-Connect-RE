package com.bajaj.rideconnect.re

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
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

    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val hudDisplay get() = displays.getDisplay(Display.DEFAULT_DISPLAY)
    private var rotation: Int? = null
    private val rotationListener = object : DisplayManager.DisplayListener {

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            // A 180° flip swaps the camera side without a configuration change.
            if (hudDisplay?.rotation != rotation) scheduleLayout()
        }

        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    private val overlayContext by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            createDisplayContext(hudDisplay).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
    }
    private val windowManager by lazy { overlayContext.getSystemService(WindowManager::class.java) }
    private var composeView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private val rideSettings by lazy { RideSettings(this) }
    private val hudPrefs by lazy { getSharedPreferences("hud", MODE_PRIVATE) }
    private val pill by lazy { PillPosition(hudPrefs.getFloat(PILL_POSITION, 0.5f)) }
    private var cameraOnRight by mutableStateOf<Boolean?>(null)
    private var cameraWidthPx by mutableIntStateOf(0)
    private var edge by mutableStateOf<HudEdge?>(null)
    private var separateDockFailed by mutableStateOf(false)
    private val separateDock get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && cameraOnRight == true && !separateDockFailed
    private val hud by lazy { HudState(hudPrefs) }
    private var isExpanded = true
    private var timelineRequested = false

    // Keep the HUD responsive at 0x without changing the device's animation settings.
    private val hudMotion = object : ContentObserver(Handler(Looper.getMainLooper())), MotionDurationScale {
        override var scaleFactor = 1f
        override fun onChange(selfChange: Boolean) {
            val scale = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            scaleFactor = if (scale > 0f) scale else 1f
        }
    }

    private lateinit var mediaStateListener: MediaStateListener
    private lateinit var bleManager: PulsarBleManager
    private lateinit var deviceStateMonitor: DeviceStateMonitor

    internal inner class ScanBinder : Binder() {
        val manager get() = bleManager
    }

    // The bound activity handles Bluetooth enable and discovery as one flow.
    private var scanBound = false

    override fun onBind(intent: Intent): Binder {
        scanBound = true
        return ScanBinder()
    }

    override fun onRebind(intent: Intent) {
        scanBound = true
    }

    override fun onUnbind(intent: Intent): Boolean {
        scanBound = false
        return true
    }

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performAttach()
        savedStateRegistryController.performRestore(null)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, hudMotion)
        hudMotion.onChange(false)

        bleManager = PulsarBleManager(this)
        if (!tryStartHud(this, ::startInForeground)) {
            stopSelf()
            return
        }
        mediaStateListener = MediaStateListener(this, rideSettings) { hud.notice = PillNotice.Volume(it) }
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
            if (changed) deviceStateMonitor.triggerImmediateUpdate()
        }

        deviceStateMonitor.start()
        displays.registerDisplayListener(rotationListener, null)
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
        if (!::mediaStateListener.isInitialized) return START_NOT_STICKY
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

        val initialText = getString(bleManager.connectionState.value.label)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification.setContentText(initialText).build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )

        lifecycleScope.launch {
            var lastText = initialText
            bleManager.connectionState.collect { state ->
                val status = getString(state.label)
                val text = if (state.deviceName.isBlank()) status else getString(R.string.bike_connection, state.deviceName, status)
                if (text == lastText) return@collect
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isGranted(Manifest.permission.POST_NOTIFICATIONS)) return@collect
                try {
                    nm.notify(NOTIFICATION_ID, notification.setContentText(text).build())
                    lastText = text
                } catch (e: SecurityException) {
                    Log.w(TAG, "Notification update denied", e)
                }
            }
        }
    }

    private fun overlayUnavailable(): Boolean {
        Toast.makeText(this, R.string.overlay_unavailable, Toast.LENGTH_LONG).show()
        stopSelf()
        return false
    }

    private fun overlayParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setCanPlayMoveAnimation(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsSides = WindowInsets.Side.LEFT or WindowInsets.Side.RIGHT
    }

    private fun overlayView(content: @Composable () -> Unit) = ComposeView(overlayContext).apply {
        setViewTreeLifecycleOwner(this@FloatingHudService)
        setViewTreeViewModelStoreOwner(this@FloatingHudService)
        setViewTreeSavedStateRegistryOwner(this@FloatingHudService)
        setParentCompositionContext(createLifecycleAwareWindowRecomposer(hudMotion))
        setContent { MyPulsarTheme { content() } }
    }

    private fun ensureOverlay(): Boolean {
        if (!Settings.canDrawOverlays(this)) return overlayUnavailable()
        if (composeView != null) return true
        val wm = windowManager ?: return overlayUnavailable()
        val params = overlayParams()
        applyOverlayDimensions(params)
        layoutParams = params
        val view = overlayView { HudContent() }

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
            edge = edge,
            cameraOnRight = cameraOnRight,
            cameraWidthPx = cameraWidthPx,
            dockHost = { DockHost(it) },
            monitor = bleManager.monitor,
            optionEnabled = rideSettings::get,
            onRideOptionChange = { option, enabled ->
                mediaStateListener.changeRideOption(option, enabled)
                if (option == RideOption.SMART_EDGE) updateOverlayDimensions()
            },
            hud = hud,
            mediaInfo = mediaInfo,
            positionSeconds = { mediaStateListener.positionSeconds },
            onTimelineVisible = ::onTimelineVisible,
            onPillDrag = ::movePill,
            onPillDragEnd = {
                pill.settle()
                updatePillPosition()
                hudPrefs.edit { putFloat(PILL_POSITION, pill.fraction) }
            },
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

    // Older Android versions animate the window origin as a right-aligned window grows.
    // Keep the strip stationary and mount the sliding dock only while it is visible.
    @Composable
    private fun DockHost(content: @Composable () -> Unit) {
        val wm = windowManager
        if (!separateDock || wm == null) {
            content()
            return
        }
        val current = rememberUpdatedState(content)
        val width = dockWidth()
        DisposableEffect(width) {
            val params = overlayParams().apply {
                gravity = overlayGravity()
                this.width = width
                height = WindowManager.LayoutParams.MATCH_PARENT
            }
            val view = overlayView { current.value() }
            try {
                wm.addView(view, params)
                onDispose { detachOverlay(view) }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Falling back to the shared HUD window", e)
                separateDockFailed = true
                scheduleLayout()
                onDispose { view.disposeComposition() }
            }
        }
    }

    private fun onExpandedChanged(expanded: Boolean) {
        if (isExpanded != expanded) {
            isExpanded = expanded
            if (!separateDock) updateOverlayDimensions()
        }
        if (expanded && !mediaStateListener.mediaTrackInfo.value.hasPermission) { mediaStateListener.refreshMediaSessions() }
    }

    private fun searchBikes() {
        if (scanBound) return
        val discovery = bleManager.bikes.value.discovery
        val intent = when {
            !bleManager.isBluetoothEnabled() -> Intent(this, BikeScanActivity::class.java).setAction(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            discovery == Discovery.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            discovery == Discovery.PERMISSION -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
            bleManager.connectionState.value.phase == LinkPhase.PERMISSION -> Intent(this, MainActivity::class.java)
            else -> Intent(this, BikeScanActivity::class.java)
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
        view.removeCallbacks(layoutUpdate)
        composeView = null
        layoutParams = null
        detachOverlay(view)
    }

    private fun detachOverlay(view: ComposeView) {
        view.disposeComposition()
        try {
            windowManager?.removeView(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "HUD already detached", e)
        }
    }

    private fun dockWidth(): Int {
        val metrics = resources.displayMetrics
        // Keep the three playback targets and their padding visible on narrow screens.
        return maxOf((maxOf(metrics.widthPixels, metrics.heightPixels) * 0.30f).toInt(), (192 * metrics.density).toInt() + cameraWidthPx)
    }

    private fun overlayGravity(): Int {
        val right = cameraOnRight ?: return Gravity.TOP or Gravity.START
        // Cutout bounds use physical screen coordinates, with the origin on the left in every locale.
        val side = if (right) Gravity.END else Gravity.START
        return Gravity.getAbsoluteGravity(Gravity.TOP or side, View.LAYOUT_DIRECTION_LTR)
    }

    private fun applyOverlayDimensions(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val display = hudDisplay
        rotation = display?.rotation
        val cutout = if (isLandscape) display?.cutout else null
        val right = cutout?.let {
            HudEdge.cameraOnRight(it.safeInsetLeft, it.safeInsetRight, !it.boundingRectLeft.isEmpty, !it.boundingRectRight.isEmpty)
        }
        cameraOnRight = right
        val camera = if (cutout != null && right != null) {
            cameraWidthPx = if (right) cutout.safeInsetRight else cutout.safeInsetLeft
            val bounds = if (right) cutout.boundingRectRight else cutout.boundingRectLeft
            bounds.top until bounds.bottom
        } else {
            cameraWidthPx = 0
            IntRange.EMPTY
        }
        val [frame, height] = overlayBounds(display)
        val tab = if (right != null && rideSettings[RideOption.SMART_EDGE]) {
            HudEdge.fit(cameraWidthPx, right, camera, frame.top until frame.bottom, metrics.density, height)
        } else null
        edge = tab
        params.gravity = overlayGravity()
        params.y = 0
        if (isLandscape && isExpanded && !separateDock) {
            params.width = dockWidth()
            params.height = WindowManager.LayoutParams.MATCH_PARENT
        } else if (tab != null) {
            params.width = maxOf(tab.widthPx, (HudEdge.MIN_TOUCH_DP * metrics.density).roundToInt())
            params.height = height
        } else {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.height = (PillPosition.HEIGHT_DP * metrics.density).roundToInt()
            pill.setBounds(frame.top, frame.bottom, params.height, (8 * metrics.density).roundToInt(), camera)
            params.y = pill.y
        }
    }

    private fun overlayBounds(display: Display?): Pair<Rect, Int> {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(metrics.bounds).apply {
                top += insets.top
                bottom -= insets.bottom
            } to metrics.bounds.height()
        }
        val frame = Rect()
        composeView?.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) {
            val metrics = resources.displayMetrics
            frame.set(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
        val mode = display?.mode
        val height = if (mode != null) minOf(mode.physicalWidth, mode.physicalHeight) else frame.bottom
        return frame to height
    }

    private fun movePill(delta: Float) {
        if (isExpanded || edge != null) return
        pill.moveBy(delta)
        updatePillPosition()
    }

    private fun updatePillPosition() {
        if (isExpanded || edge != null) return
        val params = layoutParams ?: return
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

    private val layoutUpdate = Runnable { updateOverlayDimensions() }

    private fun scheduleLayout() {
        composeView?.apply {
            removeCallbacks(layoutUpdate)
            post(layoutUpdate)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        composeView?.dispatchConfigurationChanged(newConfig)
        scheduleLayout()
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
        contentResolver.unregisterContentObserver(hudMotion)
        displays.unregisterDisplayListener(rotationListener)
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

        fun start(context: Context) = tryStartHud(context) {
            val intent = Intent(context, FloatingHudService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        private inline fun tryStartHud(context: Context, start: () -> Unit): Boolean {
            try {
                start()
                return true
            } catch (e: SecurityException) {
                Log.w(TAG, "HUD permission denied", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "HUD start blocked", e)
            }
            Toast.makeText(context, R.string.hud_start_blocked, Toast.LENGTH_LONG).show()
            return false
        }
    }
}

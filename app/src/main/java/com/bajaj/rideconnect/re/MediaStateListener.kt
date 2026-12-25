package com.bajaj.rideconnect.re

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MediaStateListener internal constructor(context: Context, private val settings: RideSettings) {

    private val context: Context = context.applicationContext
    private val audioManager = this.context.getSystemService(AudioManager::class.java)
    private val mediaSessionManager = this.context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(this.context, PulsarNotificationService::class.java)
    private var activeController: MediaController? = null
    private var listening = false
    private var destroyed = false
    private var retryDelay = 1_000L
    private val metadataRefresh = Runnable { syncMetadata() }
    private val refresh = Runnable { updateActiveController() }
    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener {
        refreshMediaSessions()
    }
    private val handler = Handler(Looper.getMainLooper())

    private var totalDurationSec: Int = 0
    private var currentAlbum: String = ""

    private val _mediaTrackInfo = MutableStateFlow(MediaTrackInfo(hasPermission = false))
    val mediaTrackInfo: StateFlow<MediaTrackInfo> = _mediaTrackInfo.asStateFlow()
    var positionSeconds by mutableIntStateOf(0)
        private set
    private var timelineVisible = false
    private var cluster: ClusterMedia? = null
    var onVolumeSync: ((level: Int, changed: Boolean) -> Unit)? = null
    private val volume = VolumeSync(getCurrentVolumeTenths())
    private val volumeRecheck = Runnable { onSystemVolumeChanged() }
    private val skips = TrackSkips(::skipNext, ::skipPrevious) { seekTo(0L) }

    val activeVolumeLevel: Int get() = volume.level

    private val ridePlayback = RidePlayback(
        playing = { activeController?.takeIf { it.playbackState?.state == PlaybackState.STATE_PLAYING } },
        pause = { controller -> controlRideSession(controller) { pause() } },
        paused = { activeController?.takeIf { it.playbackState?.state == PlaybackState.STATE_PAUSED } },
        resume = { controller -> controlRideSession(controller) { play() } }
    )

    private val sessionUpdateListener = PulsarNotificationService.SessionUpdateListener {
        refreshMediaSessions()
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            syncMetadata()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.state != PlaybackState.STATE_PAUSED) ridePlayback.cancelResume()
            updatePlayback(state)
        }

        override fun onSessionDestroyed() {
            updateActiveController()
        }
    }

    private val progressTicker = Runnable {
        val controller = activeController ?: return@Runnable
        updatePlayback(controller.playbackState)
    }

    private fun scheduleProgress() {
        val needed = _mediaTrackInfo.value.isPlaying && (timelineVisible || cluster != null)
        if (!needed) {
            handler.removeCallbacks(progressTicker)
        } else if (!handler.hasCallbacks(progressTicker)) {
            handler.postDelayed(progressTicker, 1_000L)
        }
    }

    internal fun setTimelineVisible(visible: Boolean) {
        if (timelineVisible == visible || destroyed) return
        timelineVisible = visible
        if (visible) {
            positionSeconds = clampedSeconds(calculateCurrentPositionMs(activeController?.playbackState))
        }
        scheduleProgress()
    }

    private val settingsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            refreshMediaSessions()
        }
    }

    init {
        PulsarNotificationService.setSessionUpdateListener(sessionUpdateListener)
        try {
            val uri = Settings.Secure.getUriFor("enabled_notification_listeners")
            context.contentResolver.registerContentObserver(uri, false, settingsObserver)
        } catch (_: Exception) {
        }
        updateActiveController()
    }

    private fun detachController() {
        ridePlayback.cancelResume()
        handler.removeCallbacks(metadataRefresh)
        handler.removeCallbacks(progressTicker)
        val controller = activeController ?: return
        activeController = null
        try {
            controller.unregisterCallback(controllerCallback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not detach media controller", e)
        }
    }

    private fun clearController(hasPermission: Boolean) {
        val hadController = activeController != null
        detachController()
        if (hadController) cluster?.send("", "", "", 0, 0, 0)
        totalDurationSec = 0
        positionSeconds = 0
        currentAlbum = ""
        _mediaTrackInfo.value = MediaTrackInfo(hasPermission = hasPermission)
    }

    private fun releaseSessions() {
        handler.removeCallbacks(refresh)
        clearController(hasPermission = false)
        if (listening) {
            listening = false
            try {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not detach session listener", e)
            }
        }
    }

    fun refreshMediaSessions() {
        if (destroyed) return
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    private fun updateActiveController() {
        if (destroyed) return
        handler.removeCallbacks(refresh)
        if (!PulsarNotificationService.isNotificationListenerGranted(context)) {
            releaseSessions()
            retryDelay = 1_000L
            return
        }
        val msm = mediaSessionManager ?: return
        try {
            if (!listening) {
                msm.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, handler)
                listening = true
            }
            val controllers = msm.getActiveSessions(listenerComponent)
            retryDelay = 1_000L
            if (controllers.isEmpty()) {
                clearController(hasPermission = true)
                return
            }

            val chosen = controllers.choosePlayer(
                playing = { it.playbackState?.state == PlaybackState.STATE_PLAYING },
                current = { it.sessionToken == activeController?.sessionToken },
                remembered = { it.packageName == settings.lastPlayer }
            )
            if (activeController?.sessionToken != chosen.sessionToken) {
                detachController()
                chosen.registerCallback(controllerCallback, handler)
                activeController = chosen
            }
            syncMetadata()
        } catch (_: SecurityException) {
            releaseSessions()
            if (PulsarNotificationService.isNotificationListenerGranted(context)) {
                PulsarNotificationService.requestRebindIfGranted(context)
                handler.postDelayed(refresh, retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(30_000L)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not refresh media sessions", e)
        }
    }

    private fun calculateCurrentPositionMs(state: PlaybackState?): Long {
        state ?: return 0L
        return playbackPositionMs(
            state.position, state.lastPositionUpdateTime, SystemClock.elapsedRealtime(),
            state.playbackSpeed, state.state == PlaybackState.STATE_PLAYING
        )
    }

    private fun clampedSeconds(positionMs: Long): Int {
        val limit = if (totalDurationSec > 0) totalDurationSec else Int.MAX_VALUE
        return (positionMs / 1_000L).coerceIn(0L, limit.toLong()).toInt()
    }

    private fun syncMetadata() {
        val controller = activeController ?: return
        val metadata = controller.metadata
        val pbState = controller.playbackState

        var title = ""
        var artist = ""
        var album = ""
        var artwork: Bitmap? = null
        var durMs = 0L

        if (metadata != null) {
            title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: metadata.getString(
                MediaMetadata.METADATA_KEY_DISPLAY_TITLE
            ) ?: ""

            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: metadata.getString(
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST
            ) ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""

            album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""

            durMs = try {
                metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
            } catch (_: Exception) {
                0L
            }

            artwork = try {
                metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: metadata.getBitmap(
                    MediaMetadata.METADATA_KEY_ART
                ) ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load album artwork: ${e.message}")
                null
            }
        }

        val previous = _mediaTrackInfo.value
        if (previous.title != title || previous.artist != artist) ridePlayback.cancelResume()
        currentAlbum = album
        totalDurationSec = if (durMs > 0L) (durMs / 1000L).toInt() else 0

        val isPlaying = pbState?.state == PlaybackState.STATE_PLAYING
        val sourceLabel = formatSourceLabel(context, controller.packageName)

        _mediaTrackInfo.value = MediaTrackInfo(
            title = title,
            artist = artist,
            isPlaying = isPlaying,
            totalDuration = if (totalDurationSec > 0) formatSeconds(totalDurationSec) else context.getString(
                R.string.media_time_unknown
            ),
            durationSec = totalDurationSec,
            source = sourceLabel,
            albumArt = artwork,
            hasPermission = true
        )

        updatePlayback(pbState)
    }

    private fun updatePlayback(state: PlaybackState?) {
        val controller = activeController ?: return
        val info = _mediaTrackInfo.value
        val playing = state?.state == PlaybackState.STATE_PLAYING
        if (playing) settings.rememberPlayer(controller.packageName)
        if (playing != info.isPlaying) _mediaTrackInfo.value = info.copy(isPlaying = playing)
        positionSeconds = clampedSeconds(calculateCurrentPositionMs(state))
        val playback = when {
            playing -> 2
            state?.state == PlaybackState.STATE_PAUSED -> 1
            else -> 0
        }
        cluster?.send(info.title, info.artist, currentAlbum, positionSeconds, totalDurationSec, playback)
        scheduleProgress()
    }

    private fun scheduleMetadataRefresh() {
        handler.removeCallbacks(metadataRefresh)
        handler.postDelayed(metadataRefresh, 300L)
    }

    private fun resolveActiveController(): MediaController? = activeController ?: run {
        updateActiveController()
        activeController
    }

    private fun executeTransportCommand(
        controller: MediaController?,
        controllerKeyCode: Int,
        globalKeyCode: Int = controllerKeyCode,
        action: MediaController.TransportControls.() -> Unit
    ) {
        ridePlayback.cancelResume()
        if (controller != null) {
            try {
                controller.transportControls.action()
                return
            } catch (e: Exception) {
                Log.w(TAG, "TransportControls failed (${e.message}), falling back to media key")
                try {
                    controller.dispatchMediaButtonEvent(
                        KeyEvent(KeyEvent.ACTION_DOWN, controllerKeyCode)
                    )
                    controller.dispatchMediaButtonEvent(
                        KeyEvent(KeyEvent.ACTION_UP, controllerKeyCode)
                    )
                    return
                } catch (_: Exception) {
                }
            }
        }
        sendGlobalMediaKey(globalKeyCode)
    }

    // Automatic actions must never fall back to a global key or wake another player.
    private fun controlRideSession(
        controller: MediaController, action: MediaController.TransportControls.() -> Unit
    ): Boolean = try {
        controller.transportControls.action()
        scheduleMetadataRefresh()
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "Ride playback command failed", e)
        false
    }

    internal fun changeRideOption(option: RideOption, enabled: Boolean) {
        settings[option] = enabled
        if (option == RideOption.RESUME && !enabled) ridePlayback.cancelResume()
        if (option == RideOption.REMEMBER_PLAYER) refreshMediaSessions()
    }

    fun togglePlayPause() {
        val controller = resolveActiveController()
        val isPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        val key = if (isPlaying) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
        executeTransportCommand(controller, key, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (isPlaying) pause() else play()
        }
        scheduleMetadataRefresh()
    }

    fun skipNext() = dispatchTransportAction(KeyEvent.KEYCODE_MEDIA_NEXT) { skipToNext() }

    private fun MediaController.seekablePositionMs(): Long? {
        val state = playbackState ?: return null
        if (state.actions and PlaybackState.ACTION_SEEK_TO == 0L) return null
        return calculateCurrentPositionMs(state)
    }

    fun skipPrevious() = dispatchTransportAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
        // YouTube Music otherwise interprets Previous mid-track as restart.
        val controller = activeController
        if (controller != null && controller.packageName.endsWith(".youtube.music") &&
            (controller.seekablePositionMs() ?: 0L) >= 3_000L
        ) seekTo(0L)
        skipToPrevious()
    }

    private fun seekTo(positionMs: Long) {
        ridePlayback.cancelResume()
        val controller = resolveActiveController()
        if (controller != null) {
            try {
                controller.transportControls.seekTo(positionMs)
                positionSeconds = clampedSeconds(positionMs)
            } catch (e: Exception) {
                Log.w(TAG, "TransportControls seekTo failed: ${e.message}")
            }
        }
        scheduleMetadataRefresh()
    }

    fun seekToRatio(fraction: Float) {
        if (totalDurationSec > 0) {
            val targetMs = (fraction.coerceIn(0f, 1f) * (totalDurationSec * 1000L)).toLong()
            seekTo(targetMs)
        }
    }

    private fun sendGlobalMediaKey(keyCode: Int) {
        val am = audioManager ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun dispatchTransportAction(
        keyCode: Int, action: MediaController.TransportControls.() -> Unit
    ) {
        executeTransportCommand(resolveActiveController(), keyCode, action = action)
        scheduleMetadataRefresh()
    }

    internal fun setCluster(sender: ClusterMedia?): Boolean {
        if (!ridePlayback.update(sender != null, settings[RideOption.RESUME])) return false
        cluster = sender
        skips.reset()
        if (sender != null) {
            onSystemVolumeChanged()
            refreshMediaSessions()
        }
        scheduleProgress()
        return true
    }

    fun handleHandlebarEvent(ev: PulsarProtocol.HandlebarEvent) {
        if (ev.volumeChanged) {
            val changed = volume.fromCluster(
                ev.volumeLevel, SystemClock.uptimeMillis(), ::setVolumeFromCluster
            )
            onVolumeSync?.invoke(volume.level, changed)
            if (changed) onSystemVolumeChanged()
        }

        when {
            ev.musicNext || ev.musicPrev -> skips.dispatch(
                ev.musicNext, SystemClock.uptimeMillis(),
                if (ev.musicPrev) resolveActiveController()?.seekablePositionMs() else null
            )
            ev.musicPlay -> dispatchTransportAction(KeyEvent.KEYCODE_MEDIA_PLAY) { play() }
            ev.musicPause -> dispatchTransportAction(KeyEvent.KEYCODE_MEDIA_PAUSE) { pause() }
            ev.musicStop -> dispatchTransportAction(KeyEvent.KEYCODE_MEDIA_STOP) { stop() }
        }
    }

    private fun AudioManager.volumeScale() = VolumeScale(
        getStreamMinVolume(AudioManager.STREAM_MUSIC), getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    )

    private fun setVolumeFromCluster(level: Int): Boolean {
        val audio = audioManager ?: return false
        return try {
            val target = audio.volumeScale().step(level, volume.level)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not change volume: ${e.message}")
            false
        }
    }

    private fun getCurrentVolumeTenths(): Int {
        try {
            val am = audioManager ?: return 5
            return am.volumeScale().tenths(am.getStreamVolume(AudioManager.STREAM_MUSIC))
        } catch (_: Exception) {
        }
        return 5
    }

    fun onSystemVolumeChanged() {
        handler.removeCallbacks(volumeRecheck)
        val delay = volume.remainingDelay(SystemClock.uptimeMillis())
        if (delay > 0L) {
            handler.postDelayed(volumeRecheck, delay)
        } else if (volume.fromPhone(getCurrentVolumeTenths())) {
            onVolumeSync?.invoke(volume.level, true)
        }
    }

    fun destroy() {
        destroyed = true
        PulsarNotificationService.setSessionUpdateListener(null)
        handler.removeCallbacksAndMessages(null)
        cluster = null
        onVolumeSync = null
        releaseSessions()
        try {
            context.contentResolver.unregisterContentObserver(settingsObserver)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not unregister settings observer", e)
        }
    }

    companion object {
        private const val TAG = "MediaStateListener"

        private fun formatSourceLabel(context: Context, packageName: String?): String {
            if (packageName.isNullOrEmpty()) return ""
            return when {
                packageName.contains(
                    "youtube.music", ignoreCase = true
                ) -> context.getString(R.string.media_source_yt_music)

                packageName.contains(
                    "metrolist", ignoreCase = true
                ) -> context.getString(R.string.media_source_metrolist)

                else -> context.getString(R.string.media_source_generic)
            }
        }
    }
}
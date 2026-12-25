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
import com.bajaj.rideconnect.re.ui.cockpit.MediaTrackInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

fun interface BleMediaSender {
    fun sendMedia(
        title: String, artist: String, album: String, posSec: Int, durSec: Int, state: Int
    )
}

class MediaStateListener(context: Context) {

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
    var bleMediaSender: BleMediaSender? = null
    var onVolumeSync: ((level: Int, changed: Boolean) -> Unit)? = null
    private val volume = VolumeSync(getCurrentVolumeTenths())
    private val volumeRecheck = Runnable { onSystemVolumeChanged() }
    private val skips = TrackSkips(::skipNext, ::skipPrevious) { seekTo(0L) }

    val activeVolumeLevel: Int get() = volume.level

    private val sessionUpdateListener = PulsarNotificationService.SessionUpdateListener {
        refreshMediaSessions()
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            syncMetadata()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            syncMetadata()
        }

        override fun onSessionDestroyed() {
            updateActiveController()
        }
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            val controller = activeController
            val isPlaying = _mediaTrackInfo.value.isPlaying
            if (controller != null && isPlaying) {
                updateProgressOnly(controller)
                handler.postDelayed(this, 1000L)
            }
        }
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
        if (hadController) bleMediaSender?.sendMedia("", "", "", 0, 0, 0)
        totalDurationSec = 0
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

            var playing: MediaController? = null
            var existing: MediaController? = null
            for (c in controllers) {
                val state = c.playbackState?.state ?: PlaybackState.STATE_NONE
                if (playing == null && state == PlaybackState.STATE_PLAYING) {
                    playing = c
                }
                if (existing == null && activeController?.sessionToken == c.sessionToken) {
                    existing = c
                }
            }

            val chosen = playing ?: existing ?: controllers.first()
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

    private class Progress(val seconds: Int, val fraction: Float)

    private fun calculateClampedProgress(positionMs: Long): Progress {
        val currentPosSec = (positionMs / 1000L).toInt().coerceAtLeast(0)
        val clampedPosSec =
            if (totalDurationSec > 0) currentPosSec.coerceAtMost(totalDurationSec) else currentPosSec
        val fraction = if (totalDurationSec > 0) clampedPosSec.toFloat() / totalDurationSec else 0f
        return Progress(clampedPosSec, fraction)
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

        currentAlbum = album
        totalDurationSec = if (durMs > 0L) (durMs / 1000L).toInt() else 0

        val isPlaying = pbState?.state == PlaybackState.STATE_PLAYING
        val currentMs = calculateCurrentPositionMs(pbState)
        val progress = calculateClampedProgress(currentMs)
        val sourceLabel = formatSourceLabel(context, controller.packageName)

        _mediaTrackInfo.value = MediaTrackInfo(
            title = title,
            artist = artist,
            isPlaying = isPlaying,
            progress = progress.fraction,
            currentPosition = formatSeconds(progress.seconds),
            totalDuration = if (totalDurationSec > 0) formatSeconds(totalDurationSec) else context.getString(
                R.string.media_time_unknown
            ),
            durationSec = totalDurationSec,
            source = sourceLabel,
            albumArt = artwork,
            hasPermission = true
        )

        val pbStateInt = when {
            isPlaying -> 2
            pbState?.state == PlaybackState.STATE_PAUSED -> 1
            else -> 0
        }
        bleMediaSender?.sendMedia(
            title, artist, currentAlbum, progress.seconds, totalDurationSec, pbStateInt
        )

        handler.removeCallbacks(progressTicker)
        if (isPlaying) {
            handler.postDelayed(progressTicker, 1000L)
        }
    }

    private fun publishProgress(progress: Progress) {
        _mediaTrackInfo.value = _mediaTrackInfo.value.copy(
            progress = progress.fraction, currentPosition = formatSeconds(progress.seconds)
        )
    }

    private fun updateProgressOnly(controller: MediaController) {
        val pbState = controller.playbackState ?: return
        if (pbState.state != PlaybackState.STATE_PLAYING) return

        val currentMs = calculateCurrentPositionMs(pbState)
        val progress = calculateClampedProgress(currentMs)

        val currentInfo = _mediaTrackInfo.value
        publishProgress(progress)
        bleMediaSender?.sendMedia(
            currentInfo.title, currentInfo.artist, currentAlbum, progress.seconds, totalDurationSec, 2
        )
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

    internal fun playingController(): MediaController? = activeController?.takeIf {
        it.playbackState?.state == PlaybackState.STATE_PLAYING
    }

    internal fun pauseAfterDisconnect(controller: MediaController) {
        // Never fall back to a global toggle that could start another player.
        try {
            controller.transportControls.pause()
            scheduleMetadataRefresh()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not pause after disconnect", e)
        }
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
        val controller = resolveActiveController()
        if (controller != null) {
            try {
                controller.transportControls.seekTo(positionMs)
                publishProgress(calculateClampedProgress(positionMs))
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

    fun onClusterConnected() {
        skips.reset()
        onSystemVolumeChanged()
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
        bleMediaSender = null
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
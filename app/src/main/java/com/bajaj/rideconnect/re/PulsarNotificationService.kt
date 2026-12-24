package com.bajaj.rideconnect.re

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.lang.ref.WeakReference

class PulsarNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = WeakReference(this)
        refreshRide()
        Log.i(TAG, "Pulsar Notification Listener connected.")
        notifyUpdate()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (connected?.get() === this) {
            connected = null
            refreshRide()
        }
        Log.i(TAG, "Pulsar Notification Listener disconnected.")
        requestRebindIfGranted(this)
        notifyUpdate()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        handleNotification(sbn, posted = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        handleNotification(sbn, posted = false)
    }

    private fun handleNotification(sbn: StatusBarNotification?, posted: Boolean) {
        val notification = sbn?.notification ?: return
        if (ride?.get()?.observes(sbn.packageName) == true) refreshRide(if (posted) sbn.key else null)
        if (notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) {
            notifyUpdate()
        }
    }

    private fun notifyUpdate() {
        sessionListenerRef?.get()?.onMediaSessionUpdate()
    }

    fun interface SessionUpdateListener {
        fun onMediaSessionUpdate()
    }

    companion object {
        private const val TAG = "PulsarNotificationSvc"

        private var connected: WeakReference<PulsarNotificationService>? = null
        private var ride: WeakReference<RideBridge>? = null

        internal fun watch(bridge: RideBridge?) {
            ride = bridge?.let { WeakReference(it) }
            refreshRide()
        }

        internal fun refreshRide(postedKey: String? = null) {
            val bridge = ride?.get() ?: return
            val notifications = try {
                connected?.get()?.activeNotifications
            } catch (_: SecurityException) {
                null
            }
            bridge.refresh(notifications.orEmpty().filter { bridge.observes(it.packageName) }, postedKey)
        }

        @Volatile
        private var sessionListenerRef: WeakReference<SessionUpdateListener>? = null

        fun setSessionUpdateListener(listener: SessionUpdateListener?) {
            sessionListenerRef = listener?.let { WeakReference(it) }
        }

        fun requestRebindIfGranted(context: Context) {
            if (isNotificationListenerGranted(context)) {
                try {
                    requestRebind(ComponentName(context, PulsarNotificationService::class.java))
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to request rebind: ${e.message}")
                }
            }
        }

        fun isNotificationListenerGranted(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.isNotificationListenerAccessGranted(
                ComponentName(context, PulsarNotificationService::class.java)
            )
        }
    }
}

package com.bajaj.rideconnect.re

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.lang.ref.WeakReference

class PulsarNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        listener = WeakReference(this)
        Log.i(TAG, "Pulsar Notification Listener connected.")
        notifyUpdate()
    }

    override fun onListenerDisconnected() {
        if (listener?.get() === this) listener = null
        super.onListenerDisconnected()
        Log.i(TAG, "Pulsar Notification Listener disconnected.")
        requestRebindIfGranted(this)
        notifyUpdate()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = refreshIfMedia(sbn)

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refreshIfMedia(sbn)

    private fun refreshIfMedia(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        if (notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) { notifyUpdate() }
    }

    private fun notifyUpdate() { sessionListenerRef?.get()?.onMediaSessionUpdate() }

    private fun navigationStopAction(): PendingIntent? {
        for (entry in activeNotifications.orEmpty()) {
            if (entry.packageName != MapsNavigation.PACKAGE_NAME || entry.user != Process.myUserHandle()) continue
            val notification = entry.notification
            val navigation = notification.category == Notification.CATEGORY_NAVIGATION
            for (action in notification.actions.orEmpty()) {
                val intent = action.actionIntent ?: continue
                if (intent.creatorPackage != MapsNavigation.PACKAGE_NAME) continue
                val stop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
                    action.semanticAction == Notification.Action.SEMANTIC_ACTION_STOP
                if (MapsNavigation.isStopAction(action.title, navigation, entry.isOngoing, stop)) return intent
            }
        }
        return null
    }

    fun interface SessionUpdateListener { fun onMediaSessionUpdate() }

    companion object {
        private const val TAG = "PulsarNotificationSvc"
        private var listener: WeakReference<PulsarNotificationService>? = null

        internal fun stopMapsNavigation() {
            try {
                listener?.get()?.navigationStopAction()?.send()
            } catch (_: PendingIntent.CanceledException) {
                Log.d(TAG, "Maps navigation action expired")
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not request navigation stop", e)
            }
        }

        @Volatile
        private var sessionListenerRef: WeakReference<SessionUpdateListener>? = null

        fun setSessionUpdateListener(listener: SessionUpdateListener?) { sessionListenerRef = listener?.let { WeakReference(it) } }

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
            return manager.isNotificationListenerAccessGranted(ComponentName(context, PulsarNotificationService::class.java))
        }
    }
}

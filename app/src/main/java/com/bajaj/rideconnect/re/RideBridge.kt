package com.bajaj.rideconnect.re

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Telephony
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.os.BundleCompat
import com.bajaj.rideconnect.re.PulsarProtocol.AlertType
import com.bajaj.rideconnect.re.PulsarProtocol.Alerts
import com.bajaj.rideconnect.re.PulsarProtocol.Call

internal enum class RideFeature(val label: Int) {
    DIRECTIONS(R.string.share_turns),
    CALLS(R.string.share_calls),
    END_CALL(R.string.share_end_call),
    MISSED(R.string.share_missed),
    MESSAGES(R.string.share_senders),
    SIGNAL(R.string.share_signal)
}

internal class RideBridge(
    private val context: Context,
    private val ble: PulsarBleManager,
    private val phone: PhoneStateMonitor
) {
    private val prefs = context.getSharedPreferences("ride_sharing", Context.MODE_PRIVATE)
    private var dialer: String? = null
    private var sms: String? = null
    private var turn: Turn? = null
    private var callNotification: Notification? = null
    private val controls = CallControls()
    private val banners = mutableMapOf<RideFeature, Pair<String, Long>>()
    private val StatusBarNotification.identity get() = key to postTime

    var paired by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(emptySet<RideFeature>())
        private set
    var hasSelection by mutableStateOf(prefs.contains(BIKE))
        private set

    fun toggle(feature: RideFeature) {
        val address = ble.pairedAddress() ?: return
        val next = when {
            feature == RideFeature.END_CALL && RideFeature.CALLS !in enabled -> return
            feature == RideFeature.CALLS && feature in enabled -> enabled - feature - RideFeature.END_CALL
            feature in enabled -> enabled - feature
            else -> enabled + feature
        }
        prefs.edit {
            clear()
            if (next.isNotEmpty()) {
                putString(BIKE, address)
                putStringSet(FEATURES, next.map { it.name }.toSet())
            }
        }
        bind()
    }

    fun forget() {
        prefs.edit { clear() }
        bind()
    }

    fun bind() {
        val address = ble.pairedAddress()
        paired = address != null
        hasSelection = prefs.contains(BIKE)
        enabled = if (address != null && address == prefs.getString(BIKE, null)) {
            val selected = prefs.getStringSet(FEATURES, null).orEmpty()
            RideFeature.entries.filterTo(mutableSetOf()) { it.name in selected }
        } else {
            emptySet()
        }
        dialer = if (RideFeature.CALLS in enabled || RideFeature.MISSED in enabled) {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        } else null
        sms = if (RideFeature.MESSAGES in enabled) Telephony.Sms.getDefaultSmsPackage(context) else null
        val watch = enabled.any { it != RideFeature.SIGNAL }
        PulsarNotificationService.watch(if (watch) this else null)
        if (!watch) refresh(emptyList(), null)
    }

    fun close() {
        PulsarNotificationService.watch(null)
        banners.keys.forEach { ble.cancelAlert(it == RideFeature.MISSED) }
        if (turn != null) ble.sendTurn(null)
    }

    fun observes(source: String): Boolean =
        (source == MAPS && RideFeature.DIRECTIONS in enabled) ||
            source == dialer || (RideFeature.MESSAGES in enabled && (source == sms || source in WHATSAPP))

    fun refresh(active: List<StatusBarNotification>, postedKey: String?) {
        val notifications = active.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        val navigation = notifications.firstOrNull {
            it.packageName == MAPS && it.isOngoing && it.notification.category == Notification.CATEGORY_NAVIGATION
        }
        val current = navigation?.notification?.directions()
        if (turn != current) {
            turn = current
            ble.sendTurn(current)
        }

        val calls = notifications.filter { it.packageName == dialer }
        val target = calls.singleOrNull {
            RideFeature.CALLS in enabled && it.user == Process.myUserHandle() &&
                it.notification.category == Notification.CATEGORY_CALL && !it.notification.isMissed()
        }
        val state = target?.notification?.callState() ?: Call.IDLE
        callNotification = target?.notification?.takeUnless { state == Call.IDLE }
        controls.observe(target?.let { CallSnapshot(it.key, it.postTime, state) }, SystemClock.elapsedRealtime())

        val missed = calls.filter { RideFeature.MISSED in enabled && it.notification.isMissed() }
        val messages = notifications.filter {
            RideFeature.MESSAGES in enabled && (it.packageName == sms || it.packageName in WHATSAPP) &&
                it.notification.category == Notification.CATEGORY_MESSAGE
        }
        phone.updateRideState(
            Alerts(state, callNotification?.title(), missed.size, messages.size),
            RideFeature.SIGNAL in enabled
        )

        // Counts follow active notifications. Banners only follow a fresh post.
        updateBanner(RideFeature.MISSED, missed, postedKey)
        updateBanner(RideFeature.MESSAGES, messages, postedKey)
    }

    private fun updateBanner(feature: RideFeature, active: List<StatusBarNotification>, postedKey: String?) {
        val last = banners[feature]
        if (last != null && active.none { it.identity == last }) {
            ble.cancelAlert(feature == RideFeature.MISSED)
            banners.remove(feature)
        }
        val posted = active.firstOrNull { it.key == postedKey } ?: return
        if (last == posted.identity) return
        val type = when {
            feature == RideFeature.MISSED -> AlertType.MISSED_CALL
            posted.packageName == sms -> AlertType.SMS
            else -> AlertType.WHATSAPP
        }
        val sender = if (feature == RideFeature.MISSED) {
            posted.notification.title()
        } else {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted.notification)
                ?.messages?.lastOrNull()?.person?.name?.toString() ?: posted.notification.title()
        }
        if (sender.isBlank()) return
        banners[feature] = posted.identity
        ble.sendAlert(type, sender)
    }

    fun handleButton(accept: Boolean): Boolean {
        if (RideFeature.CALLS !in enabled) return false
        val displayed = controls.current
        PulsarNotificationService.refreshRide()
        val target = callNotification ?: return displayed != null || controls.current != null
        val command = controls.action(
            displayed, accept,
            allowEnd = RideFeature.END_CALL in enabled && target.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER),
            now = SystemClock.elapsedRealtime()
        ) ?: return true
        val action = target.callAction(command) ?: return true
        if (action.creatorUserHandle != Process.myUserHandle()) return true
        val allowed = controls.claim(
            ble.pairedAddress(), prefs.getString(BIKE, null),
            action.creatorPackage, context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        )
        if (!allowed) return true
        try {
            action.send()
        } catch (_: PendingIntent.CanceledException) {
            PulsarNotificationService.refreshRide()
        }
        return true
    }

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)
        ?.toString()?.filterNot { it.isISOControl() }?.trim().orEmpty()

    private fun Notification.isMissed(): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && category == Notification.CATEGORY_MISSED_CALL) ||
            title().contains("missed call", ignoreCase = true) ||
            extras.getCharSequence(Notification.EXTRA_TEXT)?.contains("missed call", ignoreCase = true) == true

    private fun Notification.callState(): Call {
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
        if (text?.startsWith("Dialing", true) == true || text?.startsWith("Calling", true) == true) {
            return Call.OUTGOING
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            when (extras.getInt(Notification.EXTRA_CALL_TYPE)) {
                Notification.CallStyle.CALL_TYPE_INCOMING -> return Call.INCOMING
                Notification.CallStyle.CALL_TYPE_ONGOING -> return Call.ACTIVE
                Notification.CallStyle.CALL_TYPE_SCREENING -> return Call.IDLE
            }
        }
        return callFromActions(
            answer = callAction(CallAction.ANSWER) != null,
            decline = callAction(CallAction.DECLINE) != null,
            end = callAction(CallAction.END) != null,
            ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0
        )
    }

    private fun Notification.callAction(command: CallAction): PendingIntent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val key = when (command) {
                CallAction.ANSWER -> Notification.EXTRA_ANSWER_INTENT
                CallAction.DECLINE -> Notification.EXTRA_DECLINE_INTENT
                CallAction.END -> Notification.EXTRA_HANG_UP_INTENT
            }
            if (extras.containsKey(key)) return BundleCompat.getParcelable(extras, key, PendingIntent::class.java)
        }
        return actions?.singleOrNull { command.matches(it.title) }?.actionIntent
    }

    private fun Notification.directions(): Turn? {
        fun text(key: String) = extras.getCharSequence(key)?.toString().orEmpty()
        val title = text(Notification.EXTRA_TITLE)
        val body = text(Notification.EXTRA_TEXT)
        val summary = text(Notification.EXTRA_SUB_TEXT)
        return MapsDirections.parse(title, "$body $summary")
            ?: MapsDirections.parse("$title $body", summary)
    }

    private companion object {
        const val MAPS = "com.google.android.apps.maps"
        const val BIKE = "bike"
        const val FEATURES = "features"
        val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}

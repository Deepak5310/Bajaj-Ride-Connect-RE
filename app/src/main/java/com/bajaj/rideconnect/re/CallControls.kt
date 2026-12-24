package com.bajaj.rideconnect.re

import com.bajaj.rideconnect.re.PulsarProtocol.Call

internal enum class CallAction(vararg labels: String) {
    ANSWER("answer", "accept", "answer call", "accept call"),
    DECLINE("decline", "reject", "decline call", "reject call"),
    END("end", "end call", "hang up", "hang up call");

    private val titles = labels.toSet()

    fun matches(label: CharSequence?) = label?.toString()?.trim()?.lowercase() in titles
}

internal fun callFromActions(answer: Boolean, decline: Boolean, end: Boolean, ongoing: Boolean): Call =
    when {
        end && (answer || decline) -> Call.IDLE
        answer || decline -> Call.INCOMING
        end && ongoing -> Call.ACTIVE
        else -> Call.IDLE
    }

internal data class CallSnapshot(val key: String, val posted: Long, val state: Call)

/** A repost may update the timestamp without starting a new call. */
internal class CallControls {
    var current: CallSnapshot? = null
        private set
    private var handled = false
    private var since = 0L

    fun observe(snapshot: CallSnapshot?, now: Long) {
        if (current?.key != snapshot?.key || current?.state != snapshot?.state) {
            handled = false
            since = now
        }
        current = snapshot
    }

    fun action(displayed: CallSnapshot?, accept: Boolean, allowEnd: Boolean, now: Long): CallAction? {
        if (displayed == null || displayed != current || handled) return null
        return when (displayed.state) {
            Call.INCOMING -> if (accept) CallAction.ANSWER else CallAction.DECLINE
            // Ignore a delayed decline or second press just after answering.
            Call.ACTIVE -> if (!accept && allowEnd && now - since >= 2_000L) CallAction.END else null
            Call.OUTGOING, Call.IDLE -> null
        }
    }

    fun claim(pairedAddress: String?, selectedAddress: String?, creator: String?, dialer: String?): Boolean {
        if (current == null || handled || pairedAddress == null || pairedAddress != selectedAddress) return false
        if (creator == null || creator != dialer) return false
        handled = true
        return true
    }
}

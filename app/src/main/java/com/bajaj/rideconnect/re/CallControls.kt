package com.bajaj.rideconnect.re

/** Only act on the same incoming notification the rider was shown. */
internal class CallControls {
    private var handled: String? = null

    fun observe(incomingKey: String?) {
        if (incomingKey != handled) handled = null
    }

    fun claim(
        displayed: Pair<String, Long>?,
        current: Pair<String, Long>,
        pairedAddress: String?,
        selectedAddress: String?,
        creator: String?,
        dialer: String?
    ): Boolean {
        if (displayed != current || current.first == handled) return false
        if (pairedAddress == null || pairedAddress != selectedAddress) return false
        if (creator == null || creator != dialer) return false
        handled = current.first
        return true
    }

    companion object {
        private val answer = setOf("answer", "accept", "answer call")
        private val decline = setOf("decline", "reject", "decline call", "reject call")

        fun matches(label: CharSequence?, accept: Boolean): Boolean {
            val actions = if (accept) answer else decline
            return label?.toString()?.trim()?.lowercase() in actions
        }
    }
}

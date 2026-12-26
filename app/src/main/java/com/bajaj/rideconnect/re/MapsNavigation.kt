package com.bajaj.rideconnect.re

internal object MapsNavigation {
    const val PACKAGE_NAME = "com.google.android.apps.maps"

    // Older Maps versions expose only a localized action label.
    fun isStopAction(title: CharSequence?, navigation: Boolean, ongoing: Boolean, stop: Boolean): Boolean {
        if (!navigation && !ongoing) return false
        if (navigation && stop) return true
        return when (title?.toString()?.trim()?.lowercase()) {
            "exit navigation", "stop navigation", "end navigation", "नेविगेशन से बाहर निकलें", "नेविगेशन बंद करें" -> true
            "exit", "stop", "end", "बाहर निकलें", "बंद करें" -> navigation
            else -> false
        }
    }
}

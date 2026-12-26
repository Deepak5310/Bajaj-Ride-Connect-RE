package com.bajaj.rideconnect.re.ui.cockpit

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal const val HUD_COLLAPSE_SECONDS = 12

internal sealed class PillNotice {
    class Volume(val level: Int) : PillNotice()
    class Track(val title: String) : PillNotice()
    class Battery(val percent: Int) : PillNotice()
    class Link(val connected: Boolean) : PillNotice()

    val duration get() = if (this is Volume) 1_500.milliseconds else 3.seconds
}

internal class HudState(private val prefs: SharedPreferences? = null) {
    var collapsed by mutableStateOf(prefs?.getBoolean(COLLAPSED, false) == true)
        private set
    var pinned by mutableStateOf(prefs?.getBoolean(PINNED, false) == true)
        private set
    var notice by mutableStateOf<PillNotice?>(null)
        private set

    fun showNotice(value: PillNotice?) {
        if (notice is PillNotice.Battery && value != null && value !is PillNotice.Battery) return
        notice = value
    }

    fun collapse(value: Boolean) {
        if (value == collapsed) return
        collapsed = value
        prefs?.edit { putBoolean(COLLAPSED, value) }
    }

    fun pin(value: Boolean) {
        if (value == pinned) return
        pinned = value
        prefs?.edit { putBoolean(PINNED, value) }
    }

    private companion object {
        const val COLLAPSED = "collapsed"
        const val PINNED = "pinned"
    }
}

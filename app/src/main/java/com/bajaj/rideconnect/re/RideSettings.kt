package com.bajaj.rideconnect.re

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit

internal enum class RideOption(val label: Int, val hint: Int, val default: Boolean) {
    SMART_EDGE(R.string.ride_smart_edge, R.string.ride_smart_edge_hint, false),
    RESUME(R.string.ride_resume, R.string.ride_resume_hint, false),
    VIBRATION(R.string.ride_vibration, R.string.ride_vibration_hint, true)
}

private val rideOptionKeys: Set<String> = RideOption.entries.mapTo(mutableSetOf()) { it.name }

internal class RideSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ride", Context.MODE_PRIVATE)
    private val values = mutableStateMapOf<RideOption, Boolean>().apply {
        for (option in RideOption.entries) put(option, prefs.getBoolean(option.name, option.default))
    }

    init {
        // This preferences file is reserved for ride options.
        val obsolete = prefs.all.keys - rideOptionKeys
        if (obsolete.isNotEmpty()) prefs.edit { obsolete.forEach { remove(it) } }
    }

    operator fun get(option: RideOption): Boolean = values.getValue(option)

    operator fun set(option: RideOption, enabled: Boolean) {
        values[option] = enabled
        prefs.edit { putBoolean(option.name, enabled) }
    }
}

package com.bajaj.rideconnect.re

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit

internal enum class RideOption(val label: Int, val hint: Int, val default: Boolean) {
    RESUME(R.string.ride_resume, R.string.ride_resume_hint, false),
    VIBRATION(R.string.ride_vibration, R.string.ride_vibration_hint, true),
    REMEMBER_PLAYER(R.string.ride_player, R.string.ride_player_hint, true)
}

internal class RideSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ride", Context.MODE_PRIVATE)
    private val values = mutableStateMapOf<RideOption, Boolean>().apply {
        for (option in RideOption.entries) put(option, prefs.getBoolean(option.name, option.default))
    }

    operator fun get(option: RideOption): Boolean = values.getValue(option)

    operator fun set(option: RideOption, enabled: Boolean) {
        values[option] = enabled
        prefs.edit { putBoolean(option.name, enabled) }
        if (option == RideOption.REMEMBER_PLAYER && !enabled) lastPlayer = null
    }

    var lastPlayer: String? = prefs.getString(LAST_PLAYER, null)
        private set(value) {
            field = value
            prefs.edit { putString(LAST_PLAYER, value) }
        }

    fun rememberPlayer(packageName: String) {
        if (packageName != lastPlayer && this[RideOption.REMEMBER_PLAYER]) lastPlayer = packageName
    }

    private companion object {
        const val LAST_PLAYER = "last_player"
    }
}

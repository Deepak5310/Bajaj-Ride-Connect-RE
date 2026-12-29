package com.bajaj.rideconnect.re.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration

// Use the short side so rotating or collapsing the HUD keeps the same text scale.
internal val spaciousHud: Boolean
    @Composable @ReadOnlyComposable get() = LocalConfiguration.current.smallestScreenWidthDp >= 390

@Composable
fun MyPulsarTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PulsarColors, typography = if (spaciousHud) SpaciousTypography else Typography, content = content)
}

package com.bajaj.rideconnect.re.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

@Composable
fun MyPulsarTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PulsarColors, typography = Typography, content = content
    )
}
package com.bajaj.rideconnect.re.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

private val Graphite = Color(0xFF07080B)
private val Ice = Color(0xFF65D6FF)
private val Snow = Color(0xFFF5F8FC)
private val Slate = Color(0xFFADB9C9)

internal val PulsarColors = darkColorScheme(
    background = Graphite,
    onBackground = Snow,
    surface = Color(0xFF12161D),
    onSurface = Snow,
    surfaceVariant = Color(0xFF202731),
    onSurfaceVariant = Slate,
    primary = Ice,
    onPrimary = Graphite,
    primaryContainer = Color(0xFF153242),
    onPrimaryContainer = Ice,
    secondary = Color(0xFF65E5B4),
    onSecondary = Graphite,
    tertiary = Color(0xFF38BDF8),
    onTertiary = Graphite,
    error = Color(0xFFFF8A89),
    errorContainer = Color(0xFF401D24),
    onErrorContainer = Color(0xFFFFDAD9),
    outline = Color(0xFF485364),
    outlineVariant = Color(0xFF29313C)
)

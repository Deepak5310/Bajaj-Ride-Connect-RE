package com.bajaj.rideconnect.re.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Label = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp)

internal val Typography = Typography(
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = (-0.35).sp),
    titleSmall = Label,
    labelLarge = Label,
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum"),
    labelSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 0.75.sp),
    bodyMedium = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.1.sp)
)

internal val SpaciousTypography = Typography.copy(
    titleMedium = Typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 22.sp),
    titleSmall = Label.copy(fontSize = 15.sp, lineHeight = 19.sp),
    labelLarge = Label.copy(fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = Typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
    bodyMedium = Typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
    bodySmall = Typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp)
)

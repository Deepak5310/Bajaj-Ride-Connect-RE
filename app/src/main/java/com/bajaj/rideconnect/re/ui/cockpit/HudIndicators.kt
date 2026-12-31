package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.LinkPhase
import compose.icons.FeatherIcons
import compose.icons.feathericons.Bluetooth
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun LinkPhase.indicatorColor(): Color {
    val colors = MaterialTheme.colorScheme
    return when (this) {
        LinkPhase.OFF, LinkPhase.PERMISSION -> colors.onSurfaceVariant
        LinkPhase.STANDBY, LinkPhase.SCANNING, LinkPhase.CONNECTING -> colors.primary
        LinkPhase.RETRY -> Color(0xFFFFC266)
        LinkPhase.FAILED -> colors.error
        LinkPhase.LINKED -> colors.secondary
    }
}

@Composable
internal fun BluetoothIndicator(connection: BleConnectionState, modifier: Modifier, iconSize: Dp, description: String? = null) {
    val tint by animateColorAsState(connection.phase.indicatorColor(), tween(180), label = "Bluetooth status")
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(FeatherIcons.Bluetooth, description, Modifier.size(iconSize), tint = tint)
        if (connection.busy) ConnectionSpinner(tint)
    }
}

@Composable
internal fun Modifier.fadingMarquee(scroll: ScrollState): Modifier {
    val distance = scroll.maxValue
    if (distance !in 1 until Int.MAX_VALUE) return horizontalScroll(scroll, enabled = false)

    val speed = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(scroll, distance, speed) {
        while (isActive) {
            if (scroll.value == 0) delay(900.milliseconds)
            val duration = ((distance - scroll.value).coerceAtLeast(0) * 1000f / speed).roundToInt()
            scroll.animateScrollTo(distance, tween(duration, easing = LinearEasing))
            delay(1_100.milliseconds)
            scroll.scrollTo(0)
        }
    }
    return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val start = if (scroll.canScrollBackward) Color.Transparent else Color.Black
        val end = if (scroll.canScrollForward) Color.Transparent else Color.Black
        val fade = Brush.horizontalGradient(
            0f to start, 0.12f to Color.Black, 0.88f to Color.Black, 1f to end,
            startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width
        )
        onDrawWithContent {
            drawContent()
            drawRect(fade, blendMode = BlendMode.DstIn)
        }
    }.horizontalScroll(scroll, enabled = false)
}

// Live status must stay visible even when Android's animator duration scale is zero.
@Composable
private fun IndicatorCanvas(modifier: Modifier, periodMillis: Int, draw: DrawScope.(Float) -> Unit) {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(periodMillis) {
        while (isActive) {
            withInfiniteAnimationFrameMillis { phase = (it % periodMillis) / periodMillis.toFloat() }
        }
    }
    Canvas(modifier) { draw(phase) }
}

@Composable
internal fun PlaybackBars(color: Color = MaterialTheme.colorScheme.primary, large: Boolean = false) {
    val bars = if (large) Modifier.size(19.dp, 17.dp) else Modifier.size(13.dp, 11.dp)
    IndicatorCanvas(bars, periodMillis = 1_040) { phase ->
        val beat = FastOutSlowInEasing.transform(1f - abs(2f * phase - 1f))
        fun bar(index: Int, height: Float) {
            val x = (index + 0.5f) * size.width / 4f
            val half = height * size.height * 0.4f
            drawLine(color, Offset(x, center.y - half), Offset(x, center.y + half), size.width * 0.14f, StrokeCap.Round)
        }
        bar(0, 0.25f + 0.48f * beat)
        bar(1, 1f - 0.65f * beat)
        bar(2, 0.5f + 0.5f * beat)
        bar(3, 0.65f - 0.4f * beat)
    }
}

@Composable
internal fun ConnectionSpinner(color: Color) {
    IndicatorCanvas(Modifier.fillMaxSize().progressSemantics().padding(1.dp), periodMillis = 1_200) { phase ->
        drawArc(color, phase * 360f, 105f, useCenter = false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.LinkPhase
import compose.icons.FeatherIcons
import compose.icons.feathericons.Bluetooth
import kotlinx.coroutines.isActive
import kotlin.math.abs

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

private val titleGap = MarqueeSpacing(24.dp)

@Composable
internal fun SongTitle(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        key(text) {
            var overflow by remember(width) { mutableStateOf(false) }
            Text(
                text.trim(), style = style, color = color, maxLines = 1, softWrap = false,
                autoSize = TitleSize(style.fontSize, width), onTextLayout = { overflow = it.size.width > width },
                modifier = (if (overflow) titleFade else Modifier).basicMarquee(
                    iterations = Int.MAX_VALUE, initialDelayMillis = 900, repeatDelayMillis = 0, spacing = titleGap, velocity = 24.dp
                )
            )
        }
    }
}

private val titleFade = Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
    val mask = Brush.horizontalGradient(
        0f to Color.Transparent, 0.08f to Color.Black, 0.92f to Color.Black, 1f to Color.Transparent
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}

// Horizontal scrolling measures text without a width limit. Fit against the visible width instead.
private data class TitleSize(val preferred: TextUnit, val width: Int) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        titleFontSize(preferred) { performLayout(constraints, text, it).size.width <= width }
}

internal inline fun titleFontSize(preferred: TextUnit, fits: (TextUnit) -> Boolean): TextUnit {
    if (fits(preferred)) return preferred
    val smallest = (preferred.value - 1f).sp
    if (!fits(smallest)) return preferred
    val middle = (preferred.value - 0.5f).sp
    return if (fits(middle)) middle else smallest
}

// Live status must stay visible even when Android's animator duration scale is zero.
@Composable
internal fun IndicatorCanvas(modifier: Modifier, periodMillis: Int, running: Boolean = true, draw: DrawScope.(Float) -> Unit) {
    var phase by remember { mutableFloatStateOf(0f) }
    if (running) LaunchedEffect(periodMillis) {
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

package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import kotlin.math.abs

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

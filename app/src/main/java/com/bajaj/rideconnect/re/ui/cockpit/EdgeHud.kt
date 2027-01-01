package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.HudEdge
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.formatSeconds
import compose.icons.FeatherIcons
import compose.icons.feathericons.Music
import compose.icons.feathericons.Volume2
import compose.icons.feathericons.VolumeX
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
private fun ColumnScope.VolumeBar(accent: Color, level: Int) {
    val outline = MaterialTheme.colorScheme.outline
    val fill = animateFloatAsState(level.coerceIn(0, 10) / 10f, tween(120), label = "Edge volume level")
    Canvas(Modifier.width(5.dp).weight(1f).padding(vertical = 2.dp)) {
        val top = Offset(center.x, 0f)
        val bottom = Offset(center.x, size.height)
        val marker = Offset(center.x, size.height * (1f - fill.value))
        val stroke = 2.dp.toPx()
        drawLine(outline, top, bottom, stroke, StrokeCap.Round)
        drawLine(accent, bottom, marker, stroke, StrokeCap.Round)
        drawCircle(accent, size.width / 2, marker)
    }
}

@Composable
internal fun SmartEdge(
    edge: HudEdge, track: MediaTrackInfo, coverTint: Color?, positionSeconds: () -> Int,
    connection: BleConnectionState, volumeLevel: Int?, onClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val artwork = coverTint?.let { lerp(it, Color.White, 0.42f) } ?: primary
    val target = if (track.isPlaying) artwork else lerp(primary, artwork, 0.28f)
    val accent = animateColorAsState(target, tween(500), label = "Edge artwork").value
    val outer = accent.copy(alpha = 0.32f).compositeOver(Color.Black)
    val density = LocalDensity.current
    val width = with(density) { edge.widthPx.toDp() }
    val padding = with(density) { edge.cameraPaddingPx.toDp() }
    val endPadding = 20.dp
    val side = if (edge.onRight) AbsoluteAlignment.Right else AbsoluteAlignment.Left
    val spacing = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)

    // Keep the hit area wider than the painted strip on narrow cutouts.
    val strip = Modifier.widthIn(min = HudEdge.MIN_TOUCH_DP.dp)
        .clickable(onClickLabel = stringResource(R.string.cd_expand_hud), onClick = onClick)
        .wrapContentWidth(side).width(width)
    val music = strip.height(with(density) { edge.musicHeightPx.toDp() })
        .background(remember(outer) { Brush.verticalGradient(listOf(outer, Color.Black)) })
        .padding(top = endPadding - 0.75.dp, bottom = padding)
    val controls = strip.height(with(density) { edge.controlsHeightPx.toDp() })
        .background(remember(outer) { Brush.verticalGradient(listOf(Color.Black, outer)) })
        // The Bluetooth icon has a 3dp inset inside its spinner.
        .padding(top = padding, bottom = endPadding - 3.dp)

    Column(Modifier.fillMaxHeight(), horizontalAlignment = side) {
        Column(music, spacing, Alignment.CenterHorizontally) {
            EdgeMusic(track, positionSeconds, accent, edge.onRight)
        }
        Spacer(Modifier.weight(1f).width(width).background(Color.Black))
        Column(controls, spacing, Alignment.CenterHorizontally) {
            EdgeControls(track, volumeLevel, connection, accent, edge.onRight)
        }
    }
}

@Composable
private fun EdgeMusic(track: MediaTrackInfo, positionSeconds: () -> Int, accent: Color, onRight: Boolean) {
    if (track.durationSec <= 0) {
        when {
            track.isPlaying -> PlaybackBars(accent, large = true)
            track.hasTrack -> Icon(painterResource(R.drawable.ic_hud_pause), null, Modifier.size(16.dp), tint = accent)
            else -> Icon(FeatherIcons.Music, null, Modifier.size(16.dp), tint = accent)
        }
        return
    }

    val elapsed = positionSeconds()
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr)
    val sizes = remember { TextAutoSize.StepBased(7.sp, 15.sp) }
    BoxWithConstraints(Modifier.fillMaxSize().faceInward(onRight), contentAlignment = Alignment.Center) {
        val gap = minOf(8.dp, maxWidth * 0.06f)
        val labelWidth = maxWidth * 0.3f
        val waveHeight = minOf(16.dp, maxHeight * 0.65f)
        Row(Modifier.fillMaxWidth(), Arrangement.Absolute.spacedBy(gap)) {
            val label = Modifier.widthIn(max = labelWidth).alignByBaseline()
            Text(formatSeconds(elapsed), label, colors.onSurface, style = style, fontWeight = FontWeight.Bold, maxLines = 1, autoSize = sizes)
            key(track.trackKey, track.durationSec) {
                val wave = Modifier.weight(1f).height(waveHeight).alignBy { it.measuredHeight }
                EdgeWaveform(wave, elapsed, track.durationSec, track.isPlaying, accent)
            }
            Text(track.totalDuration, label, colors.onSurfaceVariant, style = style, textAlign = TextAlign.Right, maxLines = 1, autoSize = sizes)
        }
    }
}

// A fixed silhouette keeps the timeline still outside the playback cursor.
private val waveform = floatArrayOf(.32f, .56f, .4f, .75f, .92f, .52f, .28f, .46f, .68f, .38f, .6f, .86f, .64f, .34f, .48f, .26f)

@Composable
private fun EdgeWaveform(modifier: Modifier, elapsed: Int, duration: Int, playing: Boolean, accent: Color) {
    val seconds = updateTransition(elapsed, label = "Edge playback")
    val progress = seconds.animateFloat(
        transitionSpec = { if (playing && targetState == initialState + 1) tween(800, easing = LinearEasing) else snap() },
        label = "Waveform progress"
    ) { it / duration.toFloat() }
    val played = accent.copy(alpha = 0.32f)
    IndicatorCanvas(modifier.progressSemantics(elapsed / duration.toFloat()), periodMillis = 960, running = playing) { phase ->
        val count = (size.width / 4.dp.toPx()).roundToInt().coerceAtLeast(1)
        val step = size.width / count
        val stroke = step * 0.55f
        val cursor = progress.value * (count - 1)
        // Clip the lower caps at the baseline and keep the moving tips rounded.
        clipRect {
            repeat(count) { i ->
                val distance = abs(i - cursor)
                val pulse = if (distance < 3f) (1f - distance / 3f) * sin(2 * PI * phase + i * 1.7).toFloat() else 0f
                val height = (waveform[i % waveform.size] + pulse * 0.28f).coerceIn(0.15f, 1f)
                val tip = size.height * (1f - height) + stroke / 2
                val x = step * (i + 0.5f)
                val tint = if (i < cursor) played else accent
                val color = if (distance < 1f) lerp(Color.White, tint, distance) else tint
                drawLine(color, Offset(x, size.height), Offset(x, tip), stroke, StrokeCap.Round)
            }
        }
    }
}

private fun Modifier.faceInward(onRight: Boolean) = layout { measurable, bounds ->
    val child = measurable.measure(Constraints.fixed(bounds.maxHeight, bounds.maxWidth))
    layout(child.height, child.width) {
        val offset = (child.height - child.width) / 2
        child.placeWithLayer(offset, -offset) { rotationZ = if (onRight) 90f else -90f }
    }
}

@Composable
private fun ColumnScope.EdgeControls(track: MediaTrackInfo, volumeLevel: Int?, connection: BleConnectionState, accent: Color, onRight: Boolean) {
    // Keep the marquee mounted so a volume change doesn't restart the title.
    val titleAlpha = animateFloatAsState(if (volumeLevel == null) 1f else 0f, tween(150), label = "Edge title")
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = titleAlpha.value }.faceInward(onRight), contentAlignment = Alignment.Center) {
            SongTitle(
                track.displayTitle.ifEmpty { stringResource(track.statusLabel) }, MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                lerp(accent, Color.White, 0.35f), Modifier.padding(horizontal = 2.dp)
            )
        }
        AnimatedContent(
            targetState = volumeLevel, contentKey = { it != null }, modifier = Modifier.fillMaxSize(),
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) using null },
            label = "Edge volume"
        ) { volume ->
            if (volume != null) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (volume == 0) FeatherIcons.VolumeX else FeatherIcons.Volume2, stringResource(R.string.pill_volume, volume), Modifier.size(16.dp), tint = accent)
                    VolumeBar(accent, volume)
                    Text(volume.toString(), style = MaterialTheme.typography.labelMedium, color = accent, maxLines = 1)
                }
            }
        }
    }
    BluetoothIndicator(connection, Modifier.size(24.dp), 18.dp, stringResource(connection.label))
}

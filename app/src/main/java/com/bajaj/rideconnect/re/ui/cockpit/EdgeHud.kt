package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.HudEdge
import com.bajaj.rideconnect.re.LinkPhase
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.formatSeconds
import compose.icons.FeatherIcons
import compose.icons.feathericons.Bluetooth
import compose.icons.feathericons.Music
import compose.icons.feathericons.Volume2
import compose.icons.feathericons.VolumeX
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@Composable
private fun ColumnScope.VolumeBar(accent: Color, level: Int) {
    val outline = MaterialTheme.colorScheme.outline
    Canvas(Modifier.width(5.dp).weight(1f).padding(vertical = 2.dp)) {
        val top = Offset(center.x, 0f)
        val bottom = Offset(center.x, size.height)
        val marker = Offset(center.x, size.height * (1f - level.coerceIn(0, 10) / 10f))
        val stroke = 2.dp.toPx()
        drawLine(outline, top, bottom, stroke, StrokeCap.Round)
        drawLine(accent, bottom, marker, stroke, StrokeCap.Round)
        drawCircle(accent, size.width / 2, marker)
    }
}

@Composable
internal fun SmartEdge(
    edge: HudEdge, track: MediaTrackInfo, positionSeconds: () -> Int, connection: BleConnectionState, volumeLevel: Int?, onClick: () -> Unit
) {
    val tint = if (track.isPlaying) track.coverTint else null
    val target = tint?.let { lerp(it, Color.White, 0.42f) } ?: MaterialTheme.colorScheme.primary
    val accent = animateColorAsState(target, tween(500), label = "Edge artwork").value
    val outer = accent.copy(alpha = 0.32f).compositeOver(Color.Black)
    val density = LocalDensity.current
    val width = with(density) { edge.widthPx.toDp() }
    val padding = with(density) { edge.cameraPaddingPx.toDp() }
    val side = if (edge.onRight) AbsoluteAlignment.Right else AbsoluteAlignment.Left
    val spacing = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)

    // Keep the hit area wider than the painted strip on narrow cutouts.
    val strip = Modifier.widthIn(min = HudEdge.MIN_TOUCH_DP.dp)
        .clickable(onClickLabel = stringResource(R.string.cd_expand_hud), onClick = onClick)
        .wrapContentWidth(side).width(width)
    val music = strip.height(with(density) { edge.musicHeightPx.toDp() })
        .background(remember(outer) { Brush.verticalGradient(listOf(outer, Color.Black)) })
        .statusBarsPadding().padding(top = 9.dp, bottom = padding)
    val controls = strip.height(with(density) { edge.controlsHeightPx.toDp() })
        .background(remember(outer) { Brush.verticalGradient(listOf(Color.Black, outer)) })
        .navigationBarsPadding().padding(top = padding, bottom = 9.dp)

    Column(Modifier.fillMaxHeight(), horizontalAlignment = side) {
        Column(music, spacing, Alignment.CenterHorizontally) {
            EdgeMusic(track, positionSeconds, accent, edge.onRight)
        }
        Spacer(Modifier.weight(1f).width(width).background(Color.Black))
        Column(controls, spacing, Alignment.CenterHorizontally) {
            EdgeControls(track.title, volumeLevel, connection, accent, edge.onRight)
        }
    }
}

@Composable
private fun ColumnScope.EdgeMusic(track: MediaTrackInfo, positionSeconds: () -> Int, accent: Color, onRight: Boolean) {
    val timed = track.durationSec > 0
    Box(contentAlignment = Alignment.Center) {
        if (timed) {
            CircularProgressIndicator(
                progress = { positionSeconds() / track.durationSec.toFloat() },
                modifier = Modifier.width(24.dp).aspectRatio(1f), color = accent,
                strokeWidth = 2.dp, trackColor = MaterialTheme.colorScheme.outline, gapSize = 0.dp
            )
        }
        when {
            track.isPlaying -> PlaybackBars(accent, large = !timed)
            track.title.isNotBlank() -> Icon(painterResource(R.drawable.ic_hud_pause), null, Modifier.size(16.dp), tint = accent)
            else -> Icon(FeatherIcons.Music, null, Modifier.size(16.dp), tint = accent)
        }
    }
    if (timed) {
        Box(Modifier.weight(1f).fillMaxWidth().faceInward(onRight), contentAlignment = Alignment.Center) {
            EdgeTime(positionSeconds, track.totalDuration)
        }
    }
}

@Composable
private fun EdgeTime(positionSeconds: () -> Int, total: String) {
    val colors = MaterialTheme.colorScheme
    val time = buildAnnotatedString {
        append(formatSeconds(positionSeconds()))
        withStyle(SpanStyle(color = colors.onSurfaceVariant, fontWeight = FontWeight.Medium)) { append(" / $total") }
    }
    Text(
        time, color = colors.onSurface, style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
        fontWeight = FontWeight.Bold, maxLines = 1, autoSize = TextAutoSize.StepBased(8.sp, 14.sp)
    )
}

private fun Modifier.faceInward(onRight: Boolean) = layout { measurable, bounds ->
    val child = measurable.measure(Constraints.fixed(bounds.maxHeight, bounds.maxWidth))
    layout(child.height, child.width) {
        val offset = (child.height - child.width) / 2
        child.placeWithLayer(offset, -offset) { rotationZ = if (onRight) 90f else -90f }
    }
}

@Composable
private fun EdgeTitle(title: String, accent: Color, onRight: Boolean, scroll: ScrollState) {
    val speed = with(LocalDensity.current) { 24.dp.toPx() }
    val distance = scroll.maxValue
    val overflows = distance in 1 until Int.MAX_VALUE
    if (overflows) LaunchedEffect(scroll, distance, speed) {
        while (isActive) {
            if (scroll.value == 0) delay(900.milliseconds)
            val duration = ((distance - scroll.value).coerceAtLeast(0) * 1000f / speed).roundToInt()
            scroll.animateScrollTo(distance, tween(duration, easing = LinearEasing))
            delay(1_100.milliseconds)
            scroll.scrollTo(0)
        }
    }
    val mask = if (overflows) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
        val start = if (scroll.canScrollBackward) Color.Transparent else Color.Black
        val end = if (scroll.canScrollForward) Color.Transparent else Color.Black
        val fade = Brush.horizontalGradient(0f to start, 0.12f to Color.Black, 0.88f to Color.Black, 1f to end)
        onDrawWithContent {
            drawContent()
            drawRect(fade, blendMode = BlendMode.DstIn)
        }
    } else Modifier
    Box(Modifier.fillMaxSize().faceInward(onRight).then(mask), contentAlignment = Alignment.Center) {
        Text(
            title, color = lerp(accent, Color.White, 0.35f), style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            modifier = Modifier.horizontalScroll(scroll, enabled = false).padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun ColumnScope.EdgeControls(title: String, volumeLevel: Int?, connection: BleConnectionState, accent: Color, onRight: Boolean) {
    val colors = MaterialTheme.colorScheme
    val link = when (connection.phase) {
        LinkPhase.LINKED -> colors.secondary
        LinkPhase.RETRY -> Color(0xFFFFC266)
        LinkPhase.SCANNING, LinkPhase.CONNECTING -> colors.primary
        LinkPhase.FAILED -> colors.error
        else -> colors.onSurfaceVariant
    }
    // Retain the title position while volume feedback temporarily replaces it.
    val scroll = remember(title) { ScrollState(0) }
    AnimatedContent(
        targetState = volumeLevel,
        contentKey = { it != null },
        modifier = Modifier.weight(1f).fillMaxWidth(),
        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) using null },
        label = "Edge volume"
    ) { volume ->
        if (volume == null) {
            EdgeTitle(title.ifBlank { stringResource(R.string.media_no_track) }, accent, onRight, scroll)
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(if (volume == 0) FeatherIcons.VolumeX else FeatherIcons.Volume2, stringResource(R.string.pill_volume, volume), Modifier.size(16.dp), tint = accent)
                VolumeBar(accent, volume)
                Text(volume.toString(), style = MaterialTheme.typography.labelMedium, color = accent, maxLines = 1)
            }
        }
    }
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Icon(FeatherIcons.Bluetooth, stringResource(connection.label), Modifier.size(16.dp), tint = link)
        if (connection.busy) ConnectionSpinner(link)
    }
}

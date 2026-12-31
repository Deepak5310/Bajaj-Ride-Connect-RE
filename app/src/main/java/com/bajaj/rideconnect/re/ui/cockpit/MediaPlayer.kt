package com.bajaj.rideconnect.re.ui.cockpit

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.formatSeconds
import com.bajaj.rideconnect.re.ui.theme.spaciousHud
import compose.icons.FeatherIcons
import compose.icons.feathericons.Lock
import compose.icons.feathericons.Music
import compose.icons.feathericons.Pause
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// Sample a small grid once per cover. Hardware bitmaps do not support CPU pixel reads.
internal fun Bitmap.coverTint(): Color? {
    if (isRecycled || config == Bitmap.Config.HARDWARE) return null
    var tint: Color? = null
    var best = 0.15f
    for (y in 1..5) for (x in 1..5) {
        val pixel = Color(this[width * x / 6, height * y / 6])
        val [r, g, b, alpha] = pixel
        val chroma = (maxOf(r, g, b) - minOf(r, g, b)) * alpha
        if (chroma > best) {
            best = chroma
            tint = pixel
        }
    }
    return tint
}

@Composable
internal fun MediaPlayer(
    track: MediaTrackInfo,
    coverTint: Color?,
    positionSeconds: () -> Int,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onRequestAccess: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val target = coverTint?.copy(alpha = 0.22f)?.compositeOver(colors.surface) ?: colors.primaryContainer
    val tint by animateColorAsState(target, tween(250), label = "Cover tint")
    val background = Modifier.fillMaxSize().drawWithCache {
        val wash = Brush.linearGradient(listOf(tint, colors.surface))
        onDrawBehind { drawRect(wash) }
    }
    BoxWithConstraints(background) {
        val compact = maxHeight < 190.dp || maxWidth < 188.dp
        val spacious = spaciousHud && maxHeight >= 232.dp && maxWidth >= 220.dp
        val inset = if (compact) 10.dp else 14.dp
        val content = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(inset)
        if (track.hasPermission) {
            val artSize = when {
                compact -> 48.dp
                spacious -> 68.dp
                else -> 56.dp
            }
            val gap = when {
                !track.hasTrack -> if (spacious) 28.dp else 16.dp
                spacious -> 12.dp
                else -> 0.dp
            }
            Column(content, verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)) {
                TrackDetails(track, artSize)
                if (track.hasTrack) Timeline(track, positionSeconds, onSeek, spacious)
                TransportControls(track, onPlayPause, onPrevious, onNext, spacious)
            }
        } else {
            Column(
                content,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
            ) {
                Icon(FeatherIcons.Lock, null, tint = colors.primary)
                Text(stringResource(R.string.media_access_required), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                Text(
                    stringResource(R.string.media_grant_access_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center
                )
                Button(onClick = onRequestAccess, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.media_enable_access)) }
            }
        }
    }
}

@Composable
private fun TrackDetails(track: MediaTrackInfo, artSize: Dp) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val empty = !track.hasTrack
    val status = stringResource(track.statusLabel)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
        updateTransition(track, label = "Album art").Crossfade(
            contentKey = { it.trackKey }, animationSpec = tween(250),
            modifier = Modifier.size(artSize).clip(RoundedCornerShape(13.dp)).background(colors.primary.copy(alpha = 0.12f))
        ) { item ->
            val artwork = item.albumArt
            if (artwork != null && !artwork.isRecycled) {
                Image(
                    remember(artwork) { artwork.asImageBitmap() }, stringResource(R.string.cd_album_art),
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(FeatherIcons.Music, null, tint = colors.primary) }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!empty) {
                Row(
                    Modifier.semantics { stateDescription = status },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (track.isPlaying) {
                        PlaybackBars()
                    } else {
                        Icon(FeatherIcons.Pause, null, Modifier.size(12.dp), tint = colors.onSurfaceVariant)
                    }
                    Text(
                        track.source.ifEmpty { stringResource(R.string.media_source_default) },
                        style = type.labelSmall,
                        color = if (track.isPlaying) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                track.title.ifBlank { status },
                style = type.titleMedium,
                color = colors.onSurface, maxLines = 1, softWrap = false,
                modifier = Modifier.fadingMarquee(remember(track.trackKey) { ScrollState(0) })
            )
            if (empty || track.artist.isNotBlank()) {
                Text(
                    if (empty) stringResource(R.string.media_open_player) else track.artist,
                    style = type.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = if (empty) 2 else 1, overflow = TextOverflow.Ellipsis,
                    autoSize = if (empty) null else TextAutoSize.StepBased(type.bodySmall.fontSize, type.bodyMedium.fontSize, 0.5.sp)
                )
            }
        }
    }
}

@Composable
private fun TransportControls(track: MediaTrackInfo, onPlayPause: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit, spacious: Boolean) {
    val colors = MaterialTheme.colorScheme
    val skipTint = if (track.hasTrack) colors.onSurface else colors.onSurfaceVariant
    val action = stringResource(if (track.isPlaying) R.string.media_pause else R.string.media_play)
    val skipSize = if (spacious) 28.dp else 24.dp
    val playSize = if (spacious) 64.dp else 56.dp
    val interaction = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interaction) {
        // Finish the press even on a one-frame tap, but let the next tap interrupt the rebound.
        var rebound: Job? = null
        interaction.interactions.collect {
            when (it) {
                is PressInteraction.Press -> {
                    rebound?.cancel()
                    scale.animateTo(0.9f, tween(90))
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> rebound = launch { scale.animateTo(1f, tween(130)) }
            }
        }
    }

    @Composable
    fun SkipButton(previous: Boolean, onClick: () -> Unit) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(
                interactionSource = null, indication = ripple(color = colors.primary), role = Role.Button, onClick = onClick
            ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.ic_hud_skip), stringResource(if (previous) R.string.media_action_prev else R.string.media_action_next),
                Modifier.size(skipSize).scale(if (previous) -1f else 1f, 1f), tint = skipTint
            )
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        SkipButton(true, onPrevious)
        IconButton(
            onClick = onPlayPause, interactionSource = interaction,
            modifier = Modifier.size(playSize).drawBehind { drawCircle(colors.primary, size.minDimension * scale.value / 2) }
                .semantics { contentDescription = action }
        ) {
            AnimatedContent(
                targetState = track.isPlaying, contentAlignment = Alignment.Center, label = "Play or pause",
                transitionSpec = {
                    val enter = fadeIn(tween(160, 60)) + scaleIn(tween(180, 40), initialScale = 0.55f)
                    val exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.55f)
                    enter togetherWith exit using null
                }
            ) { playing ->
                Icon(painterResource(if (playing) R.drawable.ic_hud_pause else R.drawable.ic_hud_play), null, Modifier.size(playSize / 2), tint = colors.onPrimary)
            }
        }
        SkipButton(false, onNext)
    }
}

@Composable
private fun Timeline(track: MediaTrackInfo, positionSeconds: () -> Int, onSeek: (Float) -> Unit, spacious: Boolean) {
    val colors = MaterialTheme.colorScheme
    val timerStyle = MaterialTheme.typography.labelMedium
    val canSeek = track.canSeek
    var isDragging by remember(canSeek) { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    // Read the one-second clock only here. The dock, artwork and pill depend on metadata.
    val seconds = if (isDragging) (dragProgress * track.durationSec).roundToInt() else positionSeconds()
    val position = when {
        isDragging -> dragProgress
        track.durationSec > 0 -> (seconds.toFloat() / track.durationSec).coerceIn(0f, 1f)
        else -> 0f
    }
    val seek = if (canSeek) {
        val label = stringResource(R.string.media_seek)
        Modifier.semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
            setProgress { target ->
                onSeek(target.coerceIn(0f, 1f))
                true
            }
        }.pointerInput(track.trackKey, track.durationSec) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val width = size.width.toFloat()
                if (width <= 0f) return@awaitEachGesture
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = change.position - down.position
                        if (!isDragging && delta.getDistance() > viewConfiguration.touchSlop) {
                            // Leave vertical gestures for the compact card to scroll.
                            if (abs(delta.y) >= abs(delta.x)) break
                            isDragging = true
                        }
                        if (isDragging || !change.pressed) {
                            change.consume()
                            dragProgress = (change.position.x / width).coerceIn(0f, 1f)
                            if (!change.pressed) {
                                onSeek(dragProgress)
                                break
                            }
                        }
                    }
                } finally {
                    isDragging = false
                }
            }
        }
    } else Modifier

    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(seek), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val stroke = (if (spacious) 4.dp else 3.dp).toPx()
            val start = Offset(stroke / 2, center.y)
            val end = Offset(size.width - stroke / 2, center.y)
            drawLine(colors.outline, start, end, stroke, StrokeCap.Round)
            if (track.durationSec > 0) {
                val thumb = Offset(start.x + (end.x - start.x) * position, center.y)
                drawLine(if (canSeek) colors.primary else colors.onSurfaceVariant, start, thumb, stroke, StrokeCap.Round)
                if (canSeek) drawCircle(colors.primary, (if (isDragging) 6.dp else 4.dp).toPx(), thumb)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatSeconds(seconds), style = timerStyle, color = if (isDragging) colors.primary else colors.onSurface)
            Text(track.totalDuration, style = timerStyle, color = colors.onSurfaceVariant)
        }
    }
}

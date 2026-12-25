package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.formatSeconds
import compose.icons.FeatherIcons
import compose.icons.feathericons.Lock
import compose.icons.feathericons.Music
import compose.icons.feathericons.Pause
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun MediaPlayer(
    track: MediaTrackInfo,
    positionSeconds: () -> Int,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onRequestAccess: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxSize().drawWithCache {
            val wash = Brush.radialGradient(
                colors = listOf(colors.primaryContainer, colors.surface),
                center = Offset.Zero,
                radius = size.maxDimension * 0.92f
            )
            onDrawBehind { drawRect(wash) }
        }
    ) {
        val compact = maxHeight < 190.dp || maxWidth < 188.dp
        val inset = if (compact) 10.dp else 14.dp
        val content = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .heightIn(min = maxHeight).padding(inset)
        if (track.hasPermission) {
            Column(content, verticalArrangement = Arrangement.SpaceBetween) {
                TrackDetails(track, artSize = if (compact) 48.dp else 56.dp)
                Timeline(track, positionSeconds, onSeek)
                TransportControls(track.isPlaying, onPlayPause, onPrevious, onNext)
            }
        } else {
            Column(
                content,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
            ) {
                Icon(FeatherIcons.Lock, null, tint = colors.primary)
                Text(
                    stringResource(R.string.media_access_required),
                    style = MaterialTheme.typography.titleMedium, color = colors.onSurface
                )
                Text(
                    stringResource(R.string.media_grant_access_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center
                )
                Button(onClick = onRequestAccess, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.media_enable_access))
                }
            }
        }
    }
}

@Composable
private fun TrackDetails(track: MediaTrackInfo, artSize: Dp) {
    val colors = MaterialTheme.colorScheme
    val artwork = track.albumArt
    val empty = track.title.isBlank() && track.artist.isBlank()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(artSize).clip(RoundedCornerShape(13.dp)).background(colors.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null && !artwork.isRecycled) {
                Image(
                    remember(artwork) { artwork.asImageBitmap() }, stringResource(R.string.cd_album_art),
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                )
            } else {
                Icon(FeatherIcons.Music, null, tint = colors.primary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!empty) {
                val status = stringResource(
                    if (track.isPlaying) R.string.media_status_playing else R.string.media_status_paused
                )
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
                        style = MaterialTheme.typography.labelSmall,
                        color = if (track.isPlaying) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                track.title.ifEmpty { stringResource(R.string.media_no_track) },
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface, maxLines = 1, modifier = Modifier.basicMarquee()
            )
            if (empty || track.artist.isNotBlank()) {
                Text(
                    if (empty) stringResource(R.string.media_open_player) else track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = if (empty) 2 else 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun PlaybackBars() {
    val color = MaterialTheme.colorScheme.primary
    // Keep the playback cue, then let the overlay stop drawing while the map is in use.
    val animation = remember { Animatable(0f) }
    LaunchedEffect(animation) {
        animation.animateTo(1f, repeatable(5, tween(520), RepeatMode.Reverse))
    }
    Canvas(Modifier.size(13.dp, 11.dp)) {
        val beat = animation.value
        fun bar(index: Int, height: Float) {
            val x = (index + 0.5f) * size.width / 4f
            val half = height * size.height * 0.4f
            drawLine(color, Offset(x, center.y - half), Offset(x, center.y + half), 1.8.dp.toPx(), StrokeCap.Round)
        }
        bar(0, 0.25f + 0.48f * beat)
        bar(1, 1f - 0.65f * beat)
        bar(2, 0.5f + 0.5f * beat)
        bar(3, 0.65f - 0.4f * beat)
    }
}

@Composable
private fun TransportControls(playing: Boolean, onPlayPause: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.ic_hud_skip), stringResource(R.string.media_action_prev),
                Modifier.size(24.dp).scale(-1f, 1f), tint = colors.onSurface
            )
        }
        IconButton(
            onClick = onPlayPause,
            modifier = Modifier.size(56.dp).background(colors.primary, CircleShape)
        ) {
            Icon(
                painterResource(if (playing) R.drawable.ic_hud_pause else R.drawable.ic_hud_play),
                stringResource(if (playing) R.string.media_pause else R.string.media_play),
                Modifier.size(28.dp), tint = colors.onPrimary
            )
        }
        IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.ic_hud_skip), stringResource(R.string.media_action_next),
                Modifier.size(24.dp), tint = colors.onSurface
            )
        }
    }
}

@Composable
private fun Timeline(track: MediaTrackInfo, positionSeconds: () -> Int, onSeek: (Float) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val canSeek = track.durationSec > 0
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    // Read the one-second clock only here. The dock, artwork and pill depend on metadata.
    val seconds = if (isDragging) (dragProgress * track.durationSec).roundToInt() else positionSeconds()
    val position = when {
        isDragging -> dragProgress
        canSeek -> (seconds.toFloat() / track.durationSec).coerceIn(0f, 1f)
        else -> 0f
    }
    val label = stringResource(R.string.media_seek)
    val seek = if (canSeek) {
        Modifier.semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
            setProgress { target ->
                onSeek(target.coerceIn(0f, 1f))
                true
            }
        }.pointerInput(track.title, track.artist, track.durationSec) {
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

    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(seek),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
    ) {
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val stroke = 3.dp.toPx()
            val start = Offset(stroke / 2, center.y)
            val end = Offset(size.width - stroke / 2, center.y)
            drawLine(colors.outline, start, end, stroke, StrokeCap.Round)
            if (canSeek) {
                val thumb = Offset(start.x + (end.x - start.x) * position, center.y)
                drawLine(colors.primary, start, thumb, stroke, StrokeCap.Round)
                drawCircle(colors.primary, (if (isDragging) 6.dp else 4.dp).toPx(), thumb)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formatSeconds(seconds), style = MaterialTheme.typography.labelMedium,
                color = if (isDragging) colors.primary else colors.onSurface
            )
            Text(track.totalDuration, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

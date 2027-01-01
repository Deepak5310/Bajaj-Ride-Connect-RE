package com.bajaj.rideconnect.re.ui.cockpit

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.ControlMonitor
import com.bajaj.rideconnect.re.HudEdge
import com.bajaj.rideconnect.re.LinkPhase
import com.bajaj.rideconnect.re.PillPosition
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideOption
import com.bajaj.rideconnect.re.retrySeconds
import com.bajaj.rideconnect.re.ui.theme.MyPulsarTheme
import com.bajaj.rideconnect.re.ui.theme.spaciousHud
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Music
import compose.icons.feathericons.Power
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Volume2
import compose.icons.feathericons.VolumeX
import compose.icons.feathericons.X
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Immutable
data class MediaTrackInfo(
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val totalDuration: String = "0:00",
    val durationSec: Int = 0,
    val seekSupported: Boolean = false,
    val source: String = "",
    val albumArt: Bitmap? = null,
    val hasPermission: Boolean = true
) {
    // Playback flags and reissued bitmaps can change without a track change.
    internal val displayTitle = title.trim().replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
    internal val trackKey = Triple(source, displayTitle, artist)
    internal val hasPlayingTitle get() = isPlaying && displayTitle.isNotEmpty()
    val hasTrack = isPlaying || durationSec > 0 || title.isNotBlank() || artist.isNotBlank() || albumArt != null
    val statusLabel: Int get() = when {
        isPlaying -> R.string.media_status_playing
        hasTrack -> R.string.media_status_paused
        else -> R.string.media_no_track
    }
    val canSeek: Boolean get() = seekSupported && durationSec > 0
}

private enum class DockPage { MUSIC, SETTINGS, DIAGNOSTICS, BIKES }

@Composable
internal fun CockpitHud(
    modifier: Modifier = Modifier,
    edge: HudEdge? = null,
    cameraOnRight: Boolean? = edge?.onRight,
    cameraWidthPx: Int = 0,
    dockHost: @Composable (@Composable () -> Unit) -> Unit = { it() },
    connection: BleConnectionState = BleConnectionState(),
    hud: HudState = remember { HudState() },
    monitor: ControlMonitor? = null,
    optionEnabled: (RideOption) -> Boolean = { it.default },
    onRideOptionChange: (RideOption, Boolean) -> Unit = { _, _ -> },
    mediaInfo: MediaTrackInfo = MediaTrackInfo(),
    positionSeconds: () -> Int = { 0 },
    onTimelineVisible: (Boolean) -> Unit = {},
    onExpandedChanged: (Boolean) -> Unit = {},
    onPillDrag: (Float) -> Unit = {},
    onPillDragEnd: () -> Unit = {},
    onPlayPauseToggle: () -> Unit = {},
    onSkipNext: () -> Unit = {},
    onSkipPrevious: () -> Unit = {},
    onSeek: (Float) -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    bikePanel: @Composable () -> Unit = {},
    onExitApp: () -> Unit = {}
) {
    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val rotateToastText = stringResource(R.string.toast_rotate_landscape)
    val coverTint = remember(mediaInfo.albumArt) { mediaInfo.albumArt?.coverTint() }
    val showDock = isLandscape && !hud.collapsed
    val slide = remember { Animatable(if (showDock) 1f else 0f) }
    var dockWindow by remember { mutableStateOf(showDock) }
    val fullyOpen by remember { derivedStateOf { slide.value == 1f } }
    var page by remember(dockWindow) { mutableStateOf(DockPage.MUSIC) }

    val notice = hud.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(notice.duration)
            if (hud.notice === notice) hud.notice = null
        }
    }

    if (!showDock && edge == null) {
        val current = mediaInfo.trackKey.takeIf { mediaInfo.hasPlayingTitle }
        var previous by remember { mutableStateOf(current) }
        LaunchedEffect(current) {
            if (current != null) {
                if (previous != null && previous != current && hud.notice == null) hud.notice = PillNotice.Track(mediaInfo.displayTitle)
                previous = current
            }
        }
    }

    LaunchedEffect(showDock, isLandscape) {
        if (showDock) {
            onExpandedChanged(true)
            dockWindow = true
        } else {
            if (!isLandscape) slide.snapTo(0f)
            else if (dockWindow) slide.animateTo(0f, tween((210 * slide.value).toInt()))
            dockWindow = false
            onExpandedChanged(false)
        }
    }
    val timelineVisible = if (showDock) {
        page == DockPage.MUSIC && mediaInfo.hasPermission && mediaInfo.hasTrack
    } else isLandscape && edge != null && mediaInfo.durationSec > 0
    if (timelineVisible) DisposableEffect(onTimelineVisible) {
        onTimelineVisible(true)
        onDispose { onTimelineVisible(false) }
    }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fromRight = cameraOnRight ?: rtl
    val atEnd = fromRight != rtl
    Box(modifier, contentAlignment = if (atEnd) Alignment.CenterEnd else Alignment.CenterStart) {
        if (isLandscape && edge != null) {
            if (!showDock || !fullyOpen) {
                SmartEdge(edge, mediaInfo, coverTint, positionSeconds, connection, (notice as? PillNotice.Volume)?.level) { hud.collapse(false) }
            }
        } else if (!dockWindow) {
            val visibleNotice = notice.takeUnless { it is PillNotice.Track && it.title != mediaInfo.displayTitle }
            EdgeTab(isLandscape, fromRight, atEnd, connection, mediaInfo, coverTint, visibleNotice, onPillDrag, onPillDragEnd) {
                if (isLandscape) hud.collapse(false)
                else Toast.makeText(context, rotateToastText, Toast.LENGTH_SHORT).show()
            }
        }
        if (isLandscape && dockWindow) dockHost {
            // Start on the dock's own frame clock after its first layout.
            if (showDock) LaunchedEffect(Unit) {
                if (fullyOpen) return@LaunchedEffect
                withFrameNanos {}
                slide.animateTo(1f, tween((240 * (1f - slide.value)).toInt()))
            }
            var touching by remember { mutableStateOf(false) }
            var interactions by remember { mutableIntStateOf(0) }

            if (showDock && !hud.pinned && page == DockPage.MUSIC && !touching) {
                LaunchedEffect(interactions) {
                    delay(HUD_COLLAPSE_SECONDS.seconds)
                    hud.collapse(true)
                }
            }

            val sideInset = with(LocalDensity.current) { maxOf(10.dp, cameraWidthPx.toDp() + 4.dp) }
            Column(
                Modifier.fillMaxSize().graphicsLayer { translationX = (if (fromRight) size.width else -size.width) * (1f - slide.value) }
                    .pointerInput(Unit) {
                        // Reset the timer even when a child consumes the gesture.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            touching = true
                            try {
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                } while (event.changes.any { it.pressed })
                            } finally {
                                touching = false
                                interactions++
                            }
                        }
                    }
                    .clip(edgeShape(atEnd, 22.dp)).background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding().padding(start = if (atEnd) 10.dp else sideInset, end = if (atEnd) sideInset else 10.dp)
            ) {
                DockHeader(hud, page, monitor, fromRight) {
                    page = if (page == DockPage.MUSIC || page == DockPage.DIAGNOSTICS) DockPage.SETTINGS else DockPage.MUSIC
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
                    when (page) {
                        DockPage.BIKES -> bikePanel()
                        DockPage.DIAGNOSTICS if monitor != null -> monitor.Panel()
                        DockPage.SETTINGS -> RideSettingsPanel(
                            hud, optionEnabled, onRideOptionChange,
                            onDiagnostics = monitor?.let { { page = DockPage.DIAGNOSTICS } }
                        )
                        else -> MediaPlayer(mediaInfo, coverTint, positionSeconds, onPlayPauseToggle, onSkipPrevious, onSkipNext, onSeek, onRequestNotificationPermission)
                    }
                }
                if (page != DockPage.BIKES) BikeControls(connection, { page = DockPage.BIKES }, onExitApp)
            }
        }
    }
}

@Composable
private fun DockHeader(hud: HudState, page: DockPage, monitor: ControlMonitor?, fromRight: Boolean, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val monitorOnly = monitor?.monitorOnly == true
    val music = page == DockPage.MUSIC
    val title = when {
        page == DockPage.BIKES -> R.string.bikes_title
        monitorOnly -> R.string.monitor_only
        page == DockPage.SETTINGS -> R.string.ride_settings
        page == DockPage.DIAGNOSTICS -> R.string.controls_title
        else -> R.string.app_name
    }
    Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).padding(start = 4.dp)) {
            val compact = maxWidth < 100.dp
            val showMark = music && !monitorOnly
            val fitName = showMark && !compact && spaciousHud
            val titleStyle = when {
                !compact -> type.titleMedium
                showMark -> type.labelMedium
                else -> type.labelLarge
            }
            Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showMark) {
                    Icon(painterResource(R.drawable.ic_hud_mark), null, Modifier.size(if (compact) 16.dp else 22.dp), tint = Color.Unspecified)
                }
                Text(
                    stringResource(title), style = titleStyle, color = if (monitorOnly) colors.primary else colors.onBackground,
                    maxLines = if (fitName) 1 else 2,
                    autoSize = if (fitName) TextAutoSize.StepBased(type.labelMedium.fontSize, titleStyle.fontSize, 1.sp) else null
                )
            }
        }
        IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            val label = if (music || page == DockPage.DIAGNOSTICS) R.string.ride_settings else R.string.show_media
            Icon(
                when (page) {
                    DockPage.MUSIC -> FeatherIcons.Settings
                    DockPage.SETTINGS, DockPage.BIKES -> FeatherIcons.X
                    DockPage.DIAGNOSTICS -> FeatherIcons.ArrowLeft
                },
                stringResource(label),
                Modifier.size(if (spaciousHud) 22.dp else 20.dp),
                tint = if (music) colors.onSurfaceVariant else colors.primary
            )
        }
        IconButton(onClick = { hud.collapse(true) }, modifier = Modifier.size(48.dp)) {
            Icon(if (fromRight) FeatherIcons.ChevronRight else FeatherIcons.ChevronLeft, stringResource(R.string.cd_collapse_hud), tint = colors.onSurface)
        }
    }
}

@Composable
internal fun BleConnectionState.statusText(): String {
    val deadline = retryAtMs ?: return stringResource(label)
    var remaining by remember(deadline) { mutableLongStateOf(deadline - SystemClock.uptimeMillis()) }
    LaunchedEffect(deadline) {
        while (remaining > 0) {
            // Align with the handler deadline even after a late frame or reopening the HUD.
            delay(((remaining - 1) % 1_000 + 1).milliseconds)
            remaining = deadline - SystemClock.uptimeMillis()
        }
    }
    return if (remaining > 0) stringResource(R.string.retry_countdown, retrySeconds(remaining))
    else stringResource(R.string.pill_reconnecting)
}

@Composable
private fun BleConnectionState.title(): String = if (phase == LinkPhase.RETRY) stringResource(label) else deviceName.ifBlank {
    stringResource(
        when {
            isConnected -> R.string.cluster_label
            busy -> R.string.bike_search
            else -> R.string.action_connect_bike
        }
    )
}

@Composable
private fun BikeControls(connection: BleConnectionState, onBikeClick: () -> Unit, onExitApp: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val spacious = spaciousHud
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) {
        if (confirm) {
            delay(2_500.milliseconds)
            confirm = false
        }
    }

    val controls = Modifier.fillMaxWidth().heightIn(min = 62.dp).navigationBarsPadding().height(56.dp)
    AnimatedContent(
        targetState = confirm, modifier = controls.wrapContentHeight(), contentAlignment = Alignment.Center,
        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) using null },
        label = "Exit confirmation"
    ) { confirming ->
        if (confirming) {
            Surface(
                onClick = onExitApp, enabled = confirm,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.errorContainer,
                contentColor = colors.onErrorContainer
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    Icon(FeatherIcons.Power, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.action_confirm_exit), style = MaterialTheme.typography.labelLarge)
                }
            }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val accent = connection.phase.indicatorColor()
            val retrying = connection.phase == LinkPhase.RETRY
            val feedback = retrying || connection.phase == LinkPhase.FAILED
            Row(
                Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !confirm, onClick = onBikeClick).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (feedback) 6.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BluetoothIndicator(
                    connection, Modifier.size(if (feedback) 28.dp else 34.dp).background(accent.copy(alpha = 0.12f), CircleShape),
                    if (spacious) 22.dp else 18.dp
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        connection.title(), style = if (retrying) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                        color = colors.onSurface, maxLines = 1, modifier = Modifier.basicMarquee()
                    )
                    Text(
                        connection.statusText(),
                        style = MaterialTheme.typography.bodySmall,
                        color = accent,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                }
                if (!feedback) Icon(FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            }
            IconButton(onClick = { confirm = true }, enabled = !confirm, modifier = Modifier.size(48.dp)) {
                Icon(FeatherIcons.Power, stringResource(R.string.action_exit), Modifier.size(if (spacious) 24.dp else 20.dp), colors.onSurfaceVariant)
            }
        }
    }
}

internal fun PillNotice.Link.labelFor(connection: BleConnectionState): Int =
    if (!connected && (connection.busy || connection.phase == LinkPhase.RETRY)) R.string.pill_reconnecting else connection.label

private fun edgeShape(atEnd: Boolean, radius: Dp) = if (atEnd) RoundedCornerShape(topStart = radius, bottomStart = radius)
else RoundedCornerShape(topEnd = radius, bottomEnd = radius)

@Composable
private fun EdgeTab(
    landscape: Boolean,
    fromRight: Boolean,
    atEnd: Boolean,
    connection: BleConnectionState,
    track: MediaTrackInfo,
    coverTint: Color?,
    notice: PillNotice?,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(if (landscape) R.string.cd_expand_hud else R.string.cd_rotate_screen)
    val anchor = if (atEnd) Alignment.CenterEnd else Alignment.CenterStart
    val playing = track.hasPlayingTitle
    val label = when (notice) {
        is PillNotice.Volume -> stringResource(R.string.pill_volume, notice.level)
        is PillNotice.Track -> notice.title
        is PillNotice.Link -> stringResource(notice.labelFor(connection))
        null -> when {
            playing -> track.displayTitle
            connection.isConnected -> connection.title()
            else -> connection.statusText()
        }
    }
    val drag = remember { MutableInteractionSource() }
    val dragging by drag.collectIsDraggedAsState()
    val background by animateColorAsState(if (dragging) colors.surfaceVariant else colors.background, tween(120), label = "Capsule drag")
    val tint by animateColorAsState(
        if (playing && (notice == null || notice is PillNotice.Track)) coverTint ?: Color.Transparent else Color.Transparent,
        tween(400), label = "Pill artwork"
    )
    Surface(
        onClick = onClick,
        shape = edgeShape(atEnd, 24.dp),
        color = background,
        modifier = Modifier.height(PillPosition.HEIGHT_DP.dp)
            .semantics {
                contentDescription = description
                stateDescription = label
            }
            .draggable(rememberDraggableState(onDrag), Orientation.Vertical, interactionSource = drag, onDragStopped = { onDragEnd() })
    ) {
        Row(
            modifier = Modifier.drawWithCache {
                val color = tint
                if (color.alpha == 0f) return@drawWithCache onDrawBehind {}
                val fade = color.copy(alpha = 0f)
                val wash = Brush.horizontalGradient(if (fromRight) listOf(fade, color) else listOf(color, fade))
                onDrawBehind { drawRect(wash, alpha = 0.16f) }
            }.padding(start = if (atEnd) 8.dp else 12.dp, end = if (atEnd) 12.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            @Composable
            fun ExpandArrow() {
                Icon(if (fromRight) FeatherIcons.ChevronLeft else FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            }
            if (atEnd) ExpandArrow()
            AnimatedContent(
                targetState = TabContent(label, notice, connection, music = playing && notice == null),
                // Animating WRAP_CONTENT on a right-anchored overlay moves frame.left every frame and flickers.
                modifier = if (fromRight) Modifier else Modifier.animateContentSize(tween(180), anchor),
                contentKey = { it.key },
                transitionSpec = { fadeIn(tween(110, 20)) togetherWith fadeOut(tween(80)) using null },
                contentAlignment = anchor, label = "Capsule content"
            ) { content -> TabDetails(content, landscape) }
            if (!atEnd) ExpandArrow()
        }
    }
}

private data class TabContent(val label: String, val notice: PillNotice?, val connection: BleConnectionState, val music: Boolean) {
    // The temporary track notice and the playing state show the same title.
    val key: Any get() = if (music || notice is PillNotice.Track) label else notice?.javaClass ?: connection.phase
}

@Composable
private fun TabDetails(content: TabContent, landscape: Boolean) {
    val colors = MaterialTheme.colorScheme
    val notice = content.notice
    val connection = content.connection
    val accent = if (notice is PillNotice.Link) connection.phase.indicatorColor() else colors.primary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        when {
            content.music -> PlaybackBars()
            notice is PillNotice.Volume -> {
                Icon(if (notice.level == 0) FeatherIcons.VolumeX else FeatherIcons.Volume2, null, Modifier.size(17.dp), tint = accent)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(10) { index ->
                        val color = if (index < notice.level) accent else colors.outline
                        Box(Modifier.size(width = 4.dp, height = 14.dp).background(color, CircleShape))
                    }
                }
            }
            notice is PillNotice.Track -> Icon(FeatherIcons.Music, null, Modifier.size(17.dp), tint = accent)
            else -> BluetoothIndicator(connection, Modifier.size(if (connection.busy) 20.dp else 17.dp), 17.dp)
        }
        val width = Modifier.widthIn(max = if (landscape) 96.dp else 76.dp)
        val color = if (notice == null) colors.onSurface else accent
        val style = MaterialTheme.typography.labelMedium
        if (content.music || notice is PillNotice.Track) {
            SongTitle(content.label, style, color, width)
        } else {
            val label = if (notice is PillNotice.Volume) notice.level.toString() else content.label
            Text(label, color = color, style = style, maxLines = 1, modifier = width.basicMarquee())
        }
        if (content.music && (connection.isConnected || connection.busy)) {
            Box(Modifier.size(6.dp).background(connection.phase.indicatorColor(), CircleShape))
        }
    }
}

@Preview(name = "Landscape dock", widthDp = 780, heightDp = 360, showBackground = true)
@Composable
private fun CockpitHudLandscapePreview() {
    MyPulsarTheme {
        CockpitHud(
            modifier = Modifier.fillMaxWidth(0.30f),
            connection = BleConnectionState(LinkPhase.LINKED),
            mediaInfo = MediaTrackInfo(title = "Night drive", artist = "City radio", isPlaying = true, totalDuration = "3:20", durationSec = 200, seekSupported = true),
            positionSeconds = { 90 }
        )
    }
}

@Preview(name = "Portrait tab", widthDp = 360, heightDp = 780)
@Composable
private fun CockpitHudPortraitPreview() { MyPulsarTheme { CockpitHud(connection = BleConnectionState(LinkPhase.LINKED)) } }

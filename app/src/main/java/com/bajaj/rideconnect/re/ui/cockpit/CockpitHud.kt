package com.bajaj.rideconnect.re.ui.cockpit

import android.content.res.Configuration
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.ControlMonitor
import com.bajaj.rideconnect.re.LinkPhase
import com.bajaj.rideconnect.re.PillPosition
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideOption
import com.bajaj.rideconnect.re.ui.theme.MyPulsarTheme
import compose.icons.FeatherIcons
import compose.icons.feathericons.Anchor
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.Battery
import compose.icons.feathericons.Bluetooth
import compose.icons.feathericons.Clock
import compose.icons.feathericons.Music
import compose.icons.feathericons.Volume2
import compose.icons.feathericons.VolumeX
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Power
import compose.icons.feathericons.Settings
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
    val source: String = "",
    val albumArt: Bitmap? = null,
    val hasPermission: Boolean = true
)

private enum class DockPage { MUSIC, SETTINGS, DIAGNOSTICS }

@Composable
internal fun CockpitHud(
    modifier: Modifier = Modifier,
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
    onBikeClick: () -> Unit = {},
    onExitApp: () -> Unit = {}
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val rotateToastText = stringResource(R.string.toast_rotate_landscape)
    val showDock = isLandscape && !hud.collapsed
    val notice = hud.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(notice.duration)
            if (hud.notice === notice) hud.notice = null
        }
    }
    var previousTrack by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(mediaInfo.title, mediaInfo.artist, mediaInfo.isPlaying) {
        if (mediaInfo.isPlaying && mediaInfo.title.isNotBlank()) {
            val current = mediaInfo.title to mediaInfo.artist
            if (!showDock && previousTrack != null && previousTrack != current) {
                hud.notice = PillNotice.Track(current.first)
            }
            previousTrack = current
        }
    }

    LaunchedEffect(showDock) {
        onExpandedChanged(showDock)
    }
    AnimatedContent(
        targetState = showDock,
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
        transitionSpec = { fadeIn(tween(150)) togetherWith ExitTransition.None using null },
        label = "Cockpit"
    ) { expanded ->
        if (expanded) {
            var page by remember { mutableStateOf(DockPage.MUSIC) }
            var touching by remember { mutableStateOf(false) }
            var interactions by remember { mutableIntStateOf(0) }
            if (showDock && !hud.pinned && page == DockPage.MUSIC && !touching) {
                LaunchedEffect(interactions) {
                    delay(12.seconds)
                    hud.collapse(true)
                }
            }
            Column(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        // Observe before children consume taps, scrubbing or scrolls.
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
                    .clip(RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp)
            ) {
                DockHeader(
                    hud = hud,
                    page = page,
                    monitor = monitor,
                    onSettings = {
                        page = if (page == DockPage.SETTINGS) DockPage.MUSIC else DockPage.SETTINGS
                    }
                )
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
                    if (page == DockPage.DIAGNOSTICS && monitor != null) {
                        monitor.Panel()
                    } else if (page == DockPage.SETTINGS) {
                        RideSettingsPanel(
                            optionEnabled, onRideOptionChange,
                            onDiagnostics = monitor?.let { { page = DockPage.DIAGNOSTICS } }
                        )
                    } else {
                        DisposableEffect(onTimelineVisible) {
                            onTimelineVisible(true)
                            onDispose { onTimelineVisible(false) }
                        }
                        MediaPlayer(
                            mediaInfo, positionSeconds, onPlayPauseToggle, onSkipPrevious, onSkipNext, onSeek,
                            onRequestNotificationPermission
                        )
                    }
                }
                BikeControls(connection, onBikeClick, onExitApp)
            }
        } else {
            EdgeTab(isLandscape, connection, mediaInfo, notice, onPillDrag, onPillDragEnd) {
                if (isLandscape) {
                    hud.collapse(false)
                } else {
                    Toast.makeText(context, rotateToastText, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
private fun DockHeader(
    hud: HudState, page: DockPage, monitor: ControlMonitor?, onSettings: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val monitorOnly = monitor?.monitorOnly == true
    val music = page == DockPage.MUSIC
    Row(
        Modifier.fillMaxWidth().height(54.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoxWithConstraints(Modifier.weight(1f).padding(start = 4.dp)) {
            val compact = maxWidth < 100.dp
            val showMark = music && !monitorOnly && !compact
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showMark) {
                    Icon(painterResource(R.drawable.ic_hud_mark), null, Modifier.size(22.dp), tint = Color.Unspecified)
                }
                Text(
                    stringResource(
                        when {
                            monitorOnly -> R.string.monitor_only
                            page == DockPage.SETTINGS -> R.string.ride_settings
                            page == DockPage.DIAGNOSTICS -> R.string.controls_title
                            else -> R.string.app_name
                        }
                    ),
                    style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    color = if (monitorOnly) colors.primary else colors.onBackground,
                    maxLines = 2
                )
            }
        }
        if (music) {
            val context = LocalContext.current
            IconButton(
                onClick = {
                    hud.togglePin()
                    val message = if (hud.pinned) R.string.hud_pinned else R.string.hud_auto
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    if (hud.pinned) FeatherIcons.Anchor else FeatherIcons.Clock,
                    stringResource(if (hud.pinned) R.string.cd_enable_auto else R.string.cd_pin_hud),
                    Modifier.size(19.dp),
                    tint = if (hud.pinned) colors.primary else colors.onSurfaceVariant
                )
            }
        }
        IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            Icon(
                when (page) {
                    DockPage.MUSIC -> FeatherIcons.Settings
                    DockPage.SETTINGS -> FeatherIcons.X
                    DockPage.DIAGNOSTICS -> FeatherIcons.ArrowLeft
                },
                stringResource(if (page == DockPage.SETTINGS) R.string.show_media else R.string.ride_settings),
                Modifier.size(20.dp),
                tint = if (music) colors.onSurfaceVariant else colors.primary
            )
        }
        IconButton(onClick = { hud.collapse(true) }, modifier = Modifier.size(48.dp)) {
            Icon(FeatherIcons.ChevronLeft, stringResource(R.string.cd_collapse_hud), tint = colors.onSurface)
        }
    }
}

@Composable
private fun BleConnectionState.title(): String = deviceName.ifBlank {
    stringResource(
        when {
            isConnected -> R.string.bike_name
            busy -> R.string.bike_search
            else -> R.string.action_connect_bike
        }
    )
}

@Composable
private fun BikeControls(connection: BleConnectionState, onBikeClick: () -> Unit, onExitApp: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) {
        if (confirm) {
            delay(2_500.milliseconds)
            confirm = false
        }
    }
    Row(Modifier.fillMaxWidth().height(62.dp), verticalAlignment = Alignment.CenterVertically) {
        if (confirm) {
            Surface(
                onClick = onExitApp,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.errorContainer,
                contentColor = colors.onErrorContainer
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(FeatherIcons.Power, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.action_confirm_exit), style = MaterialTheme.typography.labelLarge)
                }
            }
        } else {
            val accent = if (connection.isConnected) colors.secondary else colors.primary
            Row(
                Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onBikeClick).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(34.dp).background(accent.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(FeatherIcons.Bluetooth, null, Modifier.size(18.dp), tint = accent)
                    if (connection.busy) {
                        CircularProgressIndicator(Modifier.fillMaxSize(), color = accent, strokeWidth = 2.dp)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        connection.title(), style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface, maxLines = 1, modifier = Modifier.basicMarquee()
                    )
                    Text(
                        stringResource(connection.phase.label),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (connection.isConnected || connection.busy) accent else colors.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                }
                if (connection.phase == LinkPhase.OFF || connection.phase == LinkPhase.STANDBY) {
                    Icon(FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                }
            }
            IconButton(onClick = { confirm = true }, modifier = Modifier.size(48.dp)) {
                Icon(FeatherIcons.Power, stringResource(R.string.action_exit), Modifier.size(20.dp), colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EdgeTab(
    landscape: Boolean,
    connection: BleConnectionState,
    track: MediaTrackInfo,
    notice: PillNotice?,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(if (landscape) R.string.cd_expand_hud else R.string.cd_rotate_screen)
    val playing = track.isPlaying && track.title.isNotBlank()
    val label = when (notice) {
        is PillNotice.Volume -> stringResource(R.string.pill_volume, notice.level)
        is PillNotice.Track -> notice.title
        is PillNotice.Battery -> stringResource(R.string.pill_battery, notice.percent)
        is PillNotice.Link -> stringResource(
            if (notice.connected) R.string.status_linked else if (connection.phase == LinkPhase.OFF)
                R.string.status_off else R.string.pill_reconnecting
        )
        null -> when {
            playing -> track.title
            connection.isConnected -> connection.title()
            else -> stringResource(connection.phase.label)
        }
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
        color = colors.background,
        modifier = Modifier.height(PillPosition.HEIGHT_DP.dp)
            .draggable(
                state = rememberDraggableState(onDrag),
                orientation = Orientation.Vertical,
                onDragStopped = { onDragEnd() }
            )
            .semantics {
                contentDescription = description
                stateDescription = label
            }
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val accent = when (notice) {
                is PillNotice.Battery -> colors.error
                is PillNotice.Link -> if (notice.connected) colors.secondary else colors.error
                null -> if (connection.isConnected) colors.secondary else colors.primary
                else -> colors.primary
            }
            if (notice == null && playing) {
                PlaybackBars()
            } else {
                val icon = when (notice) {
                    is PillNotice.Volume -> if (notice.level == 0) FeatherIcons.VolumeX else FeatherIcons.Volume2
                    is PillNotice.Track -> FeatherIcons.Music
                    is PillNotice.Battery -> FeatherIcons.Battery
                    else -> FeatherIcons.Bluetooth
                }
                Icon(icon, null, Modifier.size(17.dp), tint = accent)
            }
            if (notice is PillNotice.Volume) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(10) { index ->
                        Box(
                            Modifier.size(width = 4.dp, height = 14.dp)
                                .background(if (index < notice.level) accent else colors.outline, CircleShape)
                        )
                    }
                }
            }
            Text(
                if (notice is PillNotice.Volume) notice.level.toString() else label,
                color = if (notice == null) colors.onSurface else accent,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                modifier = Modifier.widthIn(max = if (landscape) 96.dp else 76.dp).basicMarquee()
            )
            if (notice == null && playing && (connection.isConnected || connection.busy)) {
                val color = if (connection.isConnected) colors.secondary else colors.primary
                Box(Modifier.size(6.dp).background(color, CircleShape))
            }
            Icon(FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Preview(name = "Landscape dock", widthDp = 780, heightDp = 360, showBackground = true)
@Composable
private fun CockpitHudLandscapePreview() {
    MyPulsarTheme {
        CockpitHud(
            modifier = Modifier.fillMaxWidth(0.30f),
            connection = BleConnectionState(LinkPhase.LINKED, "PULSAR6741"),
            mediaInfo = MediaTrackInfo(
                title = "Night drive", artist = "City radio", isPlaying = true,
                totalDuration = "3:20", durationSec = 200
            ),
            positionSeconds = { 90 }
        )
    }
}

@Preview(name = "Portrait tab", widthDp = 360, heightDp = 780)
@Composable
private fun CockpitHudPortraitPreview() {
    MyPulsarTheme { CockpitHud(connection = BleConnectionState(LinkPhase.LINKED, "PULSAR6741")) }
}

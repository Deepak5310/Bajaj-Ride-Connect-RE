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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.bajaj.rideconnect.re.ui.theme.MyPulsarTheme
import compose.icons.FeatherIcons
import compose.icons.feathericons.Bluetooth
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Power
import compose.icons.feathericons.Settings
import compose.icons.feathericons.X
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class MediaTrackInfo(
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val currentPosition: String = "0:00",
    val totalDuration: String = "0:00",
    val durationSec: Int = 0,
    val source: String = "",
    val albumArt: Bitmap? = null,
    val hasPermission: Boolean = true
)

@Composable
internal fun CockpitHud(
    modifier: Modifier = Modifier,
    connection: BleConnectionState = BleConnectionState(),
    dismissCount: Int = 0,
    monitor: ControlMonitor? = null,
    mediaInfo: MediaTrackInfo = MediaTrackInfo(),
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
    var isManuallyCollapsed by remember(dismissCount) { mutableStateOf(dismissCount > 0) }
    val rotateToastText = stringResource(R.string.toast_rotate_landscape)

    val showDock = isLandscape && !isManuallyCollapsed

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
            var diagnostics by remember { mutableStateOf(false) }
            Column(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp)
            ) {
                DockHeader(
                    diagnostics = diagnostics,
                    monitor = monitor,
                    onSettings = { diagnostics = !diagnostics },
                    onCollapse = { isManuallyCollapsed = true }
                )
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
                    if (diagnostics && monitor != null) {
                        monitor.Panel()
                    } else {
                        MediaPlayer(
                            mediaInfo, onPlayPauseToggle, onSkipPrevious, onSkipNext, onSeek,
                            onRequestNotificationPermission
                        )
                    }
                }
                BikeControls(connection, onBikeClick, onExitApp)
            }
        } else {
            EdgeTab(isLandscape, connection, mediaInfo, onPillDrag, onPillDragEnd) {
                if (isLandscape) {
                    isManuallyCollapsed = false
                } else {
                    Toast.makeText(context, rotateToastText, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
private fun DockHeader(
    diagnostics: Boolean, monitor: ControlMonitor?, onSettings: () -> Unit, onCollapse: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val monitorOnly = monitor?.monitorOnly == true
    Row(
        Modifier.fillMaxWidth().height(54.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoxWithConstraints(Modifier.weight(1f).padding(start = 4.dp)) {
            val showMark = !diagnostics && !monitorOnly && maxWidth >= 100.dp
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
                            diagnostics -> R.string.controls_title
                            else -> R.string.app_name
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onBackground,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee()
                )
            }
        }
        if (monitor != null) {
            IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Icon(
                    if (diagnostics) FeatherIcons.X else FeatherIcons.Settings,
                    stringResource(if (diagnostics) R.string.show_media else R.string.controls_title),
                    Modifier.size(20.dp),
                    tint = if (diagnostics) colors.primary else colors.onSurfaceVariant
                )
            }
        }
        IconButton(onClick = onCollapse, modifier = Modifier.size(48.dp)) {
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
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(if (landscape) R.string.cd_expand_hud else R.string.cd_rotate_screen)
    val playing = track.isPlaying && track.title.isNotBlank()
    val status = stringResource(connection.phase.label)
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
                stateDescription = status
            }
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (playing) {
                PlaybackBars()
            } else {
                Icon(
                    FeatherIcons.Bluetooth, null, Modifier.size(16.dp),
                    tint = if (connection.isConnected) colors.secondary else colors.primary
                )
            }
            Text(
                when {
                    playing -> track.title
                    connection.isConnected -> connection.title()
                    else -> status
                },
                color = colors.onSurface, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, modifier = Modifier.widthIn(max = if (landscape) 96.dp else 76.dp).basicMarquee()
            )
            if (playing && (connection.isConnected || connection.busy)) {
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
                progress = 0.45f, currentPosition = "1:30", totalDuration = "3:20", durationSec = 200
            )
        )
    }
}

@Preview(name = "Portrait tab", widthDp = 360, heightDp = 780)
@Composable
private fun CockpitHudPortraitPreview() {
    MyPulsarTheme { CockpitHud(connection = BleConnectionState(LinkPhase.LINKED, "PULSAR6741")) }
}

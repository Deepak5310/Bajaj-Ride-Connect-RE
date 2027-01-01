package com.bajaj.rideconnect.re.ui.cockpit

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.Bike
import com.bajaj.rideconnect.re.BleConnectionState
import com.bajaj.rideconnect.re.Discovery
import com.bajaj.rideconnect.re.LinkPhase
import com.bajaj.rideconnect.re.PulsarBleManager
import com.bajaj.rideconnect.re.R
import compose.icons.FeatherIcons
import compose.icons.feathericons.Bluetooth
import compose.icons.feathericons.Plus
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X

@Composable
internal fun BikePanel(manager: PulsarBleManager, connection: BleConnectionState, searchBikes: () -> Unit) {
    val bikes by manager.bikes.collectAsState()
    val off = connection.phase == LinkPhase.OFF
    val searching = bikes.discovery == Discovery.SEARCHING
    var removing by remember { mutableStateOf<Bike?>(null) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography

    DisposableEffect(manager) { onDispose { manager.closePicker() } }
    LaunchedEffect(off) { if (!off) manager.openPicker(searchBikes) }

    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        removing?.let { bike ->
            Column(
                Modifier.fillMaxSize().background(colors.surface).verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(stringResource(R.string.bike_forget, bike.label()), style = type.titleMedium, maxLines = 2, color = colors.onSurface)
                Text(bike.address.takeLast(5), style = type.labelLarge, color = colors.primary)
                Text(stringResource(R.string.bike_forget_hint), style = type.bodySmall, color = colors.onSurfaceVariant)
                Surface(onClick = { manager.forgetBike(bike.address); removing = null }, color = colors.errorContainer, shape = RoundedCornerShape(14.dp)) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.bike_remove), color = colors.onErrorContainer, style = type.labelLarge)
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { removing = null }, contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.bike_cancel), color = colors.primary, style = type.labelLarge)
                }
            }
            return@Column
        }
        val access = when {
            off -> R.string.bikes_enable
            bikes.discovery == Discovery.PERMISSION -> R.string.app_settings
            connection.phase == LinkPhase.PERMISSION -> R.string.bikes_allow
            bikes.discovery == Discovery.LOCATION_OFF -> R.string.bikes_location
            else -> null
        }
        val pending = bikes.pendingBike(connection)
        val message = when {
            off -> R.string.status_off
            searching -> R.string.status_scanning
            bikes.discovery == Discovery.LOCATION_OFF -> R.string.status_location
            bikes.discovery == Discovery.PERMISSION && Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> R.string.bikes_location_denied
            access != null -> R.string.status_permission
            bikes.discovery == Discovery.FAILED -> R.string.bikes_failed
            bikes.discovery == Discovery.FINISHED && bikes.nearby.isEmpty() -> R.string.bikes_empty
            else -> null
        }
        val sections = listOf(R.string.bikes_nearby to bikes.nearby, R.string.bikes_paired to bikes.paired, R.string.bikes_saved to bikes.saved)
        val empty = pending == null && sections.all { it.second.isEmpty() }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().background(colors.surface, RoundedCornerShape(20.dp)),
            verticalArrangement = if (empty) Arrangement.Center else Arrangement.Top
        ) {
            if (message != null) item {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, if (empty) Alignment.CenterHorizontally else Alignment.Start)
                ) {
                    if (searching) Box(Modifier.size(20.dp)) { ConnectionSpinner(colors.primary) }
                    else if (off) Icon(FeatherIcons.Bluetooth, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                    val accent = when {
                        access != null -> colors.onSurfaceVariant
                        bikes.discovery == Discovery.FAILED -> colors.error
                        else -> colors.primary
                    }
                    Text(stringResource(message), style = type.labelLarge, color = accent)
                }
            }
            if (pending != null) item { BikeRow(pending, connection, false, manager::selectBike) }
            if (access == null && empty) item {
                Text(
                    stringResource(R.string.bikes_hint), Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    style = type.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
            for ([title, group] in sections) {
                if (group.isEmpty()) continue
                item { Text(stringResource(title), Modifier.padding(start = 12.dp, top = 10.dp), color = colors.onSurfaceVariant, style = type.labelSmall) }
                items(group, key = { it.address }) { bike ->
                    BikeRow(
                        bike, connection, bike == bikes.preferred, manager::selectBike,
                        forget = if (title == R.string.bikes_saved) ({ removing = bike }) else null
                    )
                }
            }
        }
        val action = access ?: when {
            searching -> R.string.bikes_stop
            bikes.discovery == Discovery.IDLE -> R.string.bikes_add
            else -> R.string.bikes_scan_again
        }
        Surface(
            onClick = { if (searching) manager.stopDiscovery() else searchBikes() },
            shape = RoundedCornerShape(16.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                val icon = when {
                    access != null -> FeatherIcons.Bluetooth
                    searching -> FeatherIcons.X
                    bikes.discovery == Discovery.IDLE -> FeatherIcons.Plus
                    else -> FeatherIcons.RefreshCw
                }
                Icon(icon, null, Modifier.size(20.dp))
                Text(stringResource(action), style = type.labelLarge)
            }
        }
    }
}

@Composable
private fun Bike.label() = name.ifBlank { stringResource(R.string.cluster_label) }

@Composable
private fun BikeRow(
    bike: Bike, connection: BleConnectionState, preferred: Boolean,
    connect: (String) -> Unit, forget: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val active = connection.address == bike.address
    val failed = active && connection.phase == LinkPhase.FAILED
    val linked = active && connection.isConnected
    val enabled = connection.phase != LinkPhase.OFF && connection.phase != LinkPhase.PERMISSION &&
        !linked && !(active && connection.phase == LinkPhase.CONNECTING)
    val status = when {
        active -> connection.label
        preferred -> R.string.bike_auto
        else -> R.string.bike_connect
    }
    val accent = when {
        active -> connection.phase.indicatorColor()
        enabled -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button) {
                connect(bike.address)
            }.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center
        ) {
            Text(bike.label(), Modifier.basicMarquee(), style = type.titleSmall, color = colors.onSurface, maxLines = 1)
            Text(stringResource(R.string.bike_connection, stringResource(status), bike.address.takeLast(5)),
                Modifier.basicMarquee(), style = type.bodySmall, color = accent, maxLines = 1)
            if (failed || (active && connection.phase == LinkPhase.RETRY)) {
                val action = if (failed) stringResource(R.string.bike_retry) else connection.statusText()
                Text(action, style = type.labelMedium, color = if (failed) colors.primary else accent)
            }
        }
        if (forget != null) IconButton(onClick = forget, modifier = Modifier.size(48.dp)) {
            Icon(FeatherIcons.Trash2, stringResource(R.string.bike_forget, bike.label()), Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
    }
}

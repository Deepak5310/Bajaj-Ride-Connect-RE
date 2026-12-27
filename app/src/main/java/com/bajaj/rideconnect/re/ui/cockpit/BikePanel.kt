package com.bajaj.rideconnect.re.ui.cockpit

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
internal fun BikePanel(manager: PulsarBleManager, connection: BleConnectionState, requestAccess: () -> Unit) {
    val bikes by manager.bikes.collectAsState()
    val off = connection.phase == LinkPhase.OFF
    val searching = bikes.discovery == Discovery.SEARCHING
    var removing by remember { mutableStateOf<Bike?>(null) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography

    DisposableEffect(manager) { onDispose { manager.closePicker() } }
    LaunchedEffect(off) {
        if (bikes.saved.isEmpty() && connection.phase == LinkPhase.STANDBY) manager.discoverBikes()
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            connection.phase == LinkPhase.PERMISSION || bikes.discovery == Discovery.PERMISSION -> R.string.bikes_allow
            bikes.discovery == Discovery.LOCATION_OFF -> R.string.bikes_location
            else -> null
        }
        val pending = (connection.phase == LinkPhase.CONNECTING || connection.phase == LinkPhase.FAILED) &&
            bikes.saved.none { it.address == connection.address }
        val message = when {
            off -> R.string.status_off
            searching -> R.string.status_scanning
            bikes.discovery == Discovery.LOCATION_OFF -> R.string.status_location
            access != null -> R.string.status_permission
            bikes.discovery == Discovery.FAILED -> R.string.bikes_failed
            bikes.discovery == Discovery.FINISHED && bikes.nearby.isEmpty() -> R.string.bikes_empty
            else -> null
        }
        val sections = listOf(R.string.bikes_nearby to bikes.nearby, R.string.bikes_paired to bikes.paired, R.string.bikes_saved to bikes.saved)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(colors.surface, RoundedCornerShape(18.dp))) {
            if (message != null) item {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (searching) Box(Modifier.size(18.dp)) { ConnectionSpinner(colors.primary) }
                    Text(stringResource(message), style = type.labelLarge, color = colors.primary)
                }
            }
            if (pending) item {
                BikeRow(Bike(connection.address, connection.deviceName), connection, false, manager::selectBike)
            }
            if (!pending && sections.all { it.second.isEmpty() }) item {
                Text(stringResource(R.string.bikes_hint), Modifier.padding(12.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
            }
            for ((title, group) in sections) {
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
            onClick = {
                when {
                    access != null -> { requestAccess(); manager.closePicker() }
                    searching -> manager.stopDiscovery()
                    else -> manager.discoverBikes()
                }
            },
            shape = RoundedCornerShape(16.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
            ) {
                val icon = when {
                    access != null -> FeatherIcons.Bluetooth
                    searching -> FeatherIcons.X
                    bikes.discovery == Discovery.IDLE -> FeatherIcons.Plus
                    else -> FeatherIcons.RefreshCw
                }
                Icon(icon, null, Modifier.size(18.dp))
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
        failed -> colors.error
        linked -> colors.secondary
        enabled -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button) {
                connect(bike.address)
            }.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center
        ) {
            Text(bike.label(), Modifier.basicMarquee(), style = type.labelLarge, color = colors.onSurface, maxLines = 1)
            Text(stringResource(R.string.bike_connection, stringResource(status), bike.address.takeLast(5)),
                Modifier.basicMarquee(), style = type.bodySmall, color = accent, maxLines = 1)
            if (failed || (active && connection.phase == LinkPhase.RETRY)) {
                val action = if (failed) stringResource(R.string.bike_retry) else connection.statusText()
                Text(action, style = type.labelMedium, color = colors.primary)
            }
        }
        if (forget != null) IconButton(onClick = forget, modifier = Modifier.size(48.dp)) {
            Icon(FeatherIcons.Trash2, stringResource(R.string.bike_forget, bike.label()), Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
    }
}

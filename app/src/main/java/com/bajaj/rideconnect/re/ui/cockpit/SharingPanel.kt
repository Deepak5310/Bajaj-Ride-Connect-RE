package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideBridge
import com.bajaj.rideconnect.re.RideFeature
import com.bajaj.rideconnect.re.ui.theme.CockpitAccent
import com.bajaj.rideconnect.re.ui.theme.CockpitSurface
import com.bajaj.rideconnect.re.ui.theme.TextPrimary
import com.bajaj.rideconnect.re.ui.theme.TextSecondary

@Composable
internal fun SharingPanel(bridge: RideBridge, hasAccess: Boolean, onRequestAccess: () -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(CockpitSurface, RoundedCornerShape(12.dp))
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        Text(stringResource(R.string.sharing), color = CockpitAccent, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(if (bridge.paired) R.string.sharing_active else R.string.sharing_hint),
            color = TextSecondary, style = MaterialTheme.typography.bodySmall
        )
        if (!hasAccess) {
            TextButton(onClick = onRequestAccess) { Text(stringResource(R.string.media_enable_access)) }
        }
        if (bridge.hasSelection) {
            TextButton(onClick = bridge::forget) { Text(stringResource(R.string.clear_sharing)) }
        }
        RideFeature.entries.forEach { feature ->
            val checked = feature in bridge.enabled
            val allowed = bridge.paired && (checked || hasAccess || feature == RideFeature.SIGNAL)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(checked, enabled = allowed, role = Role.Switch) { bridge.toggle(feature) },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(feature.label), modifier = Modifier.weight(1f),
                    color = if (allowed) TextPrimary else TextSecondary, style = MaterialTheme.typography.bodyMedium
                )
                Switch(checked = checked, onCheckedChange = null, enabled = allowed)
            }
        }
    }
}

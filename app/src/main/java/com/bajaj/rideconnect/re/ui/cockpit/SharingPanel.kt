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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.ControlMonitor
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideBridge
import com.bajaj.rideconnect.re.RideFeature

@Composable
internal fun SharingPanel(
    bridge: RideBridge, hasAccess: Boolean, monitor: ControlMonitor?, onRequestAccess: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize()
            .background(colors.surface)
            .drawWithContent {
                drawContent()
                val range = scroll.maxValue
                if (range > 0) {
                    val inset = 16.dp.toPx()
                    val track = size.height - 2 * inset
                    val length = track * size.height / (size.height + range)
                    val y = inset + (track - length) * scroll.value / range
                    val x = size.width - 4.dp.toPx()
                    drawLine(colors.outline, Offset(x, y), Offset(x, y + length), 2.dp.toPx(), StrokeCap.Round)
                }
            }
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            stringResource(if (bridge.paired) R.string.sharing_active else R.string.sharing_hint),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 6.dp)
        )
        if (!hasAccess) {
            TextButton(onClick = onRequestAccess) { Text(stringResource(R.string.media_enable_access)) }
        }
        if (bridge.hasSelection) {
            TextButton(onClick = bridge::forget) { Text(stringResource(R.string.clear_sharing)) }
        }
        RideFeature.entries.forEach { feature ->
            if (feature == RideFeature.END_CALL && RideFeature.CALLS !in bridge.enabled) return@forEach
            val checked = feature in bridge.enabled
            val allowed = bridge.paired && (checked || hasAccess || feature == RideFeature.SIGNAL)
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(checked, enabled = allowed, role = Role.Switch) { bridge.toggle(feature) },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(feature.label), modifier = Modifier.weight(1f),
                    color = if (allowed) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                Switch(
                    checked = checked, onCheckedChange = null, enabled = allowed,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = colors.primary,
                        checkedThumbColor = colors.onPrimary,
                        uncheckedTrackColor = colors.surfaceVariant,
                        uncheckedThumbColor = colors.onSurfaceVariant,
                        uncheckedBorderColor = colors.outline,
                        disabledUncheckedTrackColor = colors.surfaceVariant,
                        disabledUncheckedThumbColor = colors.outline,
                        disabledUncheckedBorderColor = colors.outlineVariant
                    )
                )
            }
        }
        monitor?.Panel()
    }
}

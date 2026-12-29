package com.bajaj.rideconnect.re.ui.cockpit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bajaj.rideconnect.re.BuildConfig
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideOption
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight

@Composable
internal fun RideSettingsPanel(hud: HudState, enabled: (RideOption) -> Boolean, onChange: (RideOption, Boolean) -> Unit, onDiagnostics: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize().background(colors.surface).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        val hint = if (hud.pinned) stringResource(R.string.hud_pinned) else stringResource(R.string.hud_auto, HUD_COLLAPSE_SECONDS)
        SettingSwitch(R.string.ride_keep_open, hint, hud.pinned, hud::pin)
        for (option in RideOption.entries) {
            SettingSwitch(option.label, stringResource(option.hint), enabled(option)) { onChange(option, it) }
        }
        if (onDiagnostics != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onDiagnostics).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.controls_title), Modifier.weight(1f), style = type.labelLarge, color = colors.primary)
                Icon(FeatherIcons.ChevronRight, null, tint = colors.primary)
            }
        }
        Text(
            stringResource(R.string.app_version, stringResource(R.string.app_name), BuildConfig.VERSION_NAME),
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp),
            style = type.bodySmall, color = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingSwitch(label: Int, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = type.labelLarge, color = colors.onSurface)
            Text(hint, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

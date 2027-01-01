package com.bajaj.rideconnect.re.ui.cockpit

import android.app.ActivityManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.bajaj.rideconnect.re.BuildConfig
import com.bajaj.rideconnect.re.R
import com.bajaj.rideconnect.re.RideOption
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight

private const val LATEST_RELEASE_URL = "https://github.com/Deepak5310/Bajaj-Ride-Connect-RE/releases/latest"
private val rowHeight = 48.dp

@Composable
internal fun RideSettingsPanel(hud: HudState, enabled: (RideOption) -> Boolean, onChange: (RideOption, Boolean) -> Unit, onDiagnostics: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val scroll = rememberScrollState()
    val restricted = remember(context) { context.getSystemService(ActivityManager::class.java).isBackgroundRestricted }
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onSuccess { hud.collapse(true) }
    }
    val scrollbar = Modifier.drawWithContent {
        drawContent()
        if (scroll.maxValue in 1 until Int.MAX_VALUE) {
            val inset = minOf(18.dp.toPx(), size.height / 4)
            val scale = (size.height - 2 * inset) / (size.height + scroll.maxValue)
            val x = if (layoutDirection == LayoutDirection.Rtl) 3.dp.toPx() else size.width - 3.dp.toPx()
            val start = Offset(x, inset + scroll.value * scale)
            drawLine(colors.outline, start, start.copy(y = start.y + size.height * scale), 2.dp.toPx(), StrokeCap.Round)
        }
    }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        Column(Modifier.weight(1f).then(scrollbar).verticalScroll(scroll).padding(vertical = 4.dp)) {
            if (restricted) {
                SettingsLink(R.string.background_restricted, colors.error) {
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
                }
            }
            val hint = if (hud.pinned) stringResource(R.string.hud_pinned) else stringResource(R.string.hud_auto, HUD_COLLAPSE_SECONDS)
            SettingSwitch(R.string.ride_keep_open, hint, hud.pinned, hud::pin)
            for (option in RideOption.entries) {
                SettingSwitch(option.label, stringResource(option.hint), enabled(option)) { onChange(option, it) }
            }
            if (onDiagnostics != null) SettingsLink(R.string.controls_title, colors.primary, onDiagnostics)
        }
        Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = type.bodySmall, color = colors.onSurfaceVariant)
            Text(
                stringResource(R.string.app_version, BuildConfig.VERSION_NAME), style = type.bodySmall, color = colors.primary,
                modifier = Modifier.clickable(role = Role.Button) {
                    open(Intent(Intent.ACTION_VIEW, LATEST_RELEASE_URL.toUri()))
                }.sizeIn(minWidth = 48.dp, minHeight = 48.dp).wrapContentSize(Alignment.CenterStart).padding(start = 4.dp)
            )
        }
    }
}

@Composable
private fun SettingsLink(label: Int, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = rowHeight).clickable(onClick = onClick, role = Role.Button).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = color)
        Icon(FeatherIcons.ChevronRight, null, Modifier.size(20.dp), tint = color)
    }
}

@Composable
private fun SettingSwitch(label: Int, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().heightIn(min = rowHeight).toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = type.labelLarge, color = colors.onSurface)
            Text(hint, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

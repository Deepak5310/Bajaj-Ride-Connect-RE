package com.bajaj.rideconnect.re

import android.content.Context
import android.os.SystemClock
import android.util.Log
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

internal val controlMonitorFactory: (Context) -> ControlMonitor? = ::DebugMonitor

private class DebugMonitor(context: Context) : ControlMonitor {
    private val prefs = context.getSharedPreferences("handlebar", Context.MODE_PRIVATE)
    private val capture = ControlCapture()
    private var live by mutableStateOf<ControlReading?>(null)
    private var saved by mutableStateOf(prefs.getString("capture", null).orEmpty())
    override var monitorOnly by mutableStateOf(prefs.getBoolean("monitor", false))
        private set

    override fun observe(packet: ByteArray, baseline: Boolean, event: PulsarProtocol.HandlebarEvent?) {
        val active = capture.recording
        live = capture.observe(SystemClock.elapsedRealtime(), packet, baseline, event)
        Log.d("Handlebar", "${live?.action} ${live?.changes}")
        if (active && !capture.recording) save(capture.stop())
    }

    override fun close() {
        if (!capture.recording) return
        val text = capture.stop()
        if (text.isNotEmpty()) save(text)
    }

    private fun save(text: String) {
        saved = text
        prefs.edit { putString("capture", text) }
    }

    @Composable
    override fun Panel() {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxSize().background(colors.surface)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Controls()
        }
    }

    @Composable
    private fun Controls() {
        val colors = MaterialTheme.colorScheme
        var replay by remember { mutableStateOf(emptyList<ControlReading>()) }
        var index by remember { mutableIntStateOf(0) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(monitorOnly, role = Role.Switch) {
                    monitorOnly = it
                    prefs.edit { putBoolean("monitor", it) }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.monitor_only), Modifier.weight(1f), color = colors.onSurface, style = MaterialTheme.typography.labelLarge)
            Switch(checked = monitorOnly, onCheckedChange = null)
        }
        Text(
            stringResource(if (monitorOnly) R.string.controls_blocked else R.string.controls_enabled),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
        val recording = capture.recording
        val reading = replay.getOrNull(index) ?: live
        val heading = when {
            replay.isNotEmpty() -> stringResource(R.string.controls_step, index + 1, replay.size)
            recording -> stringResource(R.string.controls_count, capture.count, ControlCapture.LIMIT)
            else -> stringResource(R.string.controls_live)
        }
        Text(heading, style = MaterialTheme.typography.labelLarge, color = colors.primary)
        if (reading != null) {
            Text(reading.action, color = colors.onSurface, style = MaterialTheme.typography.labelLarge)
            val time = if (replay.isEmpty() && !recording) "" else "+${reading.sample.ms} ms\n"
            Text(
                time + reading.changes + "\n" + reading.sample.hex.chunked(2).chunked(5)
                    .joinToString("\n") { it.joinToString(" ") },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant
            )
        } else {
            Text(stringResource(R.string.controls_wait), color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (replay.isEmpty()) {
                TextButton(onClick = {
                    if (recording) close() else {
                        capture.start(SystemClock.elapsedRealtime())
                    }
                }) { Text(stringResource(if (recording) R.string.controls_stop else R.string.controls_record)) }
                TextButton(
                    enabled = !recording,
                    onClick = {
                        index = 0
                        replay = ControlCapture.replay(saved.ifEmpty { ControlCapture.demo() })
                    }
                ) { Text(stringResource(if (saved.isEmpty()) R.string.controls_demo else R.string.controls_replay)) }
            } else {
                TextButton(onClick = { index-- }, modifier = Modifier.weight(1f), enabled = index > 0) {
                    Text(stringResource(R.string.controls_prev))
                }
                TextButton(onClick = { replay = emptyList() }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.controls_return))
                }
                TextButton(onClick = { index++ }, modifier = Modifier.weight(1f), enabled = index < replay.lastIndex) {
                    Text(stringResource(R.string.controls_next))
                }
            }
        }
        if (replay.isEmpty() && saved.isNotEmpty() && !recording) {
            TextButton(onClick = { save("") }) { Text(stringResource(R.string.controls_clear)) }
        }
    }
}

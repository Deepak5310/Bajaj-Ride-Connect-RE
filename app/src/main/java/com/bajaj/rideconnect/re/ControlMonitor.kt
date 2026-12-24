package com.bajaj.rideconnect.re

import androidx.compose.runtime.Composable

internal interface ControlMonitor {
    val monitorOnly: Boolean
    fun observe(packet: ByteArray, baseline: Boolean, event: PulsarProtocol.HandlebarEvent?)
    fun close()

    @Composable
    fun Panel()
}

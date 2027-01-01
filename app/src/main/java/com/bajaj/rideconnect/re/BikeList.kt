package com.bajaj.rideconnect.re

internal data class Bike(val address: String, val name: String = "")

internal enum class Discovery(val pausesReconnect: Boolean = false) {
    IDLE, SEARCHING(true), FINISHED(true), PERMISSION, LOCATION_OFF, FAILED(true)
}

internal data class BikeList(
    val saved: List<Bike> = emptyList(),
    val preferred: Bike? = null,
    val nearby: List<Bike> = emptyList(),
    val paired: List<Bike> = emptyList(),
    val discovery: Discovery = Discovery.IDLE
) {
    fun find(address: String): Bike? = saved.find { it.address == address } ?: nearby.find { it.address == address }
        ?: paired.find { it.address == address }

    fun pendingBike(connection: BleConnectionState): Bike? {
        if (connection.phase != LinkPhase.CONNECTING && connection.phase != LinkPhase.FAILED) return null
        return if (find(connection.address) == null) Bike(connection.address, connection.deviceName) else null
    }

    fun discover(bike: Bike): BikeList {
        if (saved.any { it.address == bike.address } || nearby.any { it.address == bike.address }) return this
        return copy(nearby = nearby + bike, paired = paired.filterNot { it.address == bike.address })
    }

    fun endDiscovery() = copy(nearby = emptyList(), paired = emptyList(), discovery = Discovery.IDLE)

    fun verified(bike: Bike) = BikeList(listOf(bike) + saved.filterNot { it.address == bike.address }, bike)

    fun retryAfterLoss(address: String): Boolean = !discovery.pausesReconnect && preferred?.address == address

    // A blocked scan can leave the saved bike idle after discovery cancelled its retry.
    fun shouldResumeOnClose(phase: LinkPhase) = preferred != null && discovery != Discovery.IDLE && phase == LinkPhase.STANDBY

    fun forget(address: String) = copy(
        saved = saved.filterNot { it.address == address },
        preferred = preferred?.takeUnless { it.address == address }
    )

    companion object {
        const val LAST = "last_cluster_mac"
        const val PREFIX = "bike_"
        private val addressPattern = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

        fun restore(prefs: Map<String, *>): BikeList {
            val last = (prefs[LAST] as? String)?.takeIf { addressPattern.matches(it) }
            val bikes = prefs.mapNotNull { (key, value) ->
                val address = key.removePrefix(PREFIX)
                if (key.startsWith(PREFIX) && addressPattern.matches(address) && value is String) Bike(address, value) else null
            }.sortedBy { it.name }
            // Earlier versions stored only the last verified address.
            val list = BikeList(bikes)
            return if (last == null) list else list.verified(list.find(last) ?: Bike(last))
        }
    }
}

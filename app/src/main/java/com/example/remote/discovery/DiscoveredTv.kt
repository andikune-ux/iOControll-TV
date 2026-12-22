package dev.andikuneiocontroll.remote.discovery

data class DiscoveredTv(
    val deviceId: String,
    val name: String,
    val ip: String,
    val port: Int = 0,
    val brand: String = "UNKNOWN",
    val protocol: String = "UNKNOWN",
    val modelName: String = "",
    val macAddress: String = "",
    val hasChromecast: Boolean = false,
    val discoveredAt: Long = System.currentTimeMillis(),
    val pairingPort: Int = 0,
    val tlsPort: Int = port
) {
    val displayName: String get() = name.ifBlank { ip }
    val stableKey: String get() = if (macAddress.isNotBlank()) "mac:$macAddress" else "id:$brand:${name.lowercase().trim()}"
    /** Devices are listed when either pairing or an established TLS endpoint is discoverable. */
    val isConnectable: Boolean get() = ip.isNotBlank() && !ip.contains(":") &&
        (pairingPort in 1..65535 || tlsPort in 1..65535)
}

data class DiscoveryState(
    val isScanning: Boolean = false,
    val scanStartedAt: Long = 0L,
    val scanDurationMs: Long = 5000L,
    val foundCount: Int = 0,
    val error: String = ""
)

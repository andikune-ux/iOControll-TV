package dev.andikuneiocontroll.remote.protocol

import dev.andikuneiocontroll.remote.discovery.DiscoveredTv

/** Protocol selection retained for compatibility with existing UI state. */
object ProtocolDetector {
    fun detect(tv: DiscoveredTv): String =
        if (tv.brand.equals("ANDROID_TV", true) && (tv.pairingPort > 0 || tv.tlsPort > 0)) "ADB_WIFI"
        else "UNKNOWN"

    fun needsPairing(protocol: String): Boolean = protocol.equals("ADB_WIFI", true)
    fun defaultPort(protocol: String): Int = 0
    fun protocolLabel(protocol: String): String =
        if (protocol.equals("ADB_WIFI", true)) "ADB Wireless" else "Tidak didukung"

    fun isSupported(protocol: String): Boolean = protocol.equals("ADB_WIFI", true)
}

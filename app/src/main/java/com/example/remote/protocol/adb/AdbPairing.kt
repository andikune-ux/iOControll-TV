package dev.andikuneiocontroll.remote.protocol.adb

import android.content.Context

/** Compatibility facade; the real ADB identity and pairing are managed by AdbClient/libadb. */
object AdbPairing {
    suspend fun pair(
        context: Context,
        host: String,
        pairingPort: Int,
        pairingCode: String
    ): Pair<Boolean, String> = AdbClient(context).pair(host, pairingPort, pairingCode)

    fun isPaired(context: Context, host: String): Boolean = false

    fun clearPairing(context: Context, host: String? = null) {
        // Wireless-debugging trust is stored by the TV against the client certificate.
        // Deleting the app's certificate intentionally revokes this app identity on next pairing.
        if (host == null) {
            context.filesDir.resolve("adb.key").delete()
            context.filesDir.resolve("adb.crt").delete()
        }
    }

    fun getPublicKeyString(context: Context): String = ""
}

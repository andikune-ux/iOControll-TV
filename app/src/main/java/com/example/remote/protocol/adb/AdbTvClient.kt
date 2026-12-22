package dev.andikuneiocontroll.remote.protocol.adb

import android.content.Context
import dev.andikuneiocontroll.remote.discovery.DiscoveredTv
import dev.andikuneiocontroll.remote.protocol.TvCommand
import dev.andikuneiocontroll.remote.protocol.TvProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AdbTvClient(private val context: Context) : TvProtocol {
    override val protocolName = "ADB Wireless"
    override val brand = "ANDROID_TV"
    private val adbClient = AdbClient(context.applicationContext)

    @Volatile var needsPairing = false
        private set
    @Volatile var pairingHost = ""
        private set
    @Volatile var pairingPort = 0
        private set

    override fun canHandle(tv: DiscoveredTv): Boolean =
        tv.brand.uppercase() in setOf("ANDROID_TV", "GOOGLE_TV", "FIRE_TV")

    override suspend fun connect(
        tv: DiscoveredTv,
        pairingCode: String,
        onResult: (Boolean, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        needsPairing = false
        if (!canHandle(tv)) {
            onResult(false, "Perangkat ini bukan Android TV/Google TV/Fire TV yang mendukung ADB Wireless.")
            return@withContext
        }
        pairingHost = tv.ip
        pairingPort = tv.pairingPort
        if (tv.tlsPort <= 0) {
            needsPairing = true
            onResult(false, "PAIRING_NEEDED: Aktifkan Wireless Debugging, pilih Pair device with pairing code, lalu masukkan port dan kode yang tampil di TV.")
            return@withContext
        }
        val (ok, message) = adbClient.connect(tv.ip, tv.tlsPort)
        if (ok) onResult(true, message)
        else {
            needsPairing = true
            onResult(false, "PAIRING_NEEDED: $message")
        }
    }

    override suspend fun pair(host: String, pairingPort: Int, pairingCode: String) =
        adbClient.pair(host, pairingPort, pairingCode)

    override suspend fun disconnect() = adbClient.disconnect()
    override fun isConnected(): Boolean = adbClient.isConnected

    fun clearPairing(host: String? = null) = AdbPairing.clearPairing(context, host)

    override suspend fun sendCommand(command: String, payload: String) {
        if (!adbClient.isConnected) return
        val keyCode = keyCode(command)
        if (keyCode != null) {
            adbClient.sendShell("input keyevent $keyCode")
            return
        }
        when (command) {
            TvCommand.INPUT_TEXT -> if (payload.isNotBlank()) {
                adbClient.sendShell("input text '${payload.replace(" ", "%s").replace("'", "'\\''")}'")
            }
            TvCommand.LAUNCH_APP -> if (payload.matches(Regex("[A-Za-z0-9_.]+"))) {
                adbClient.sendShell("monkey -p $payload -c android.intent.category.LAUNCHER 1")
            }
        }
    }

    private fun keyCode(command: String): Int? = when (command) {
        TvCommand.DPAD_UP -> 19
        TvCommand.DPAD_DOWN -> 20
        TvCommand.DPAD_LEFT -> 21
        TvCommand.DPAD_RIGHT -> 22
        TvCommand.DPAD_OK, TvCommand.DPAD_CENTER -> 23
        TvCommand.HOME -> 3
        TvCommand.BACK -> 4
        TvCommand.RECENTS -> 187
        TvCommand.NOTIFICATIONS -> 83
        TvCommand.POWER, TvCommand.POWER_OFF, TvCommand.POWER_ON -> 26
        TvCommand.SLEEP -> 223
        TvCommand.WAKE -> 224
        TvCommand.PLAY -> 126
        TvCommand.PAUSE -> 127
        TvCommand.PLAY_PAUSE -> 85
        TvCommand.STOP -> 86
        TvCommand.REWIND -> 89
        TvCommand.FORWARD -> 90
        TvCommand.NEXT -> 87
        TvCommand.PREVIOUS -> 88
        TvCommand.VOLUME_UP -> 24
        TvCommand.VOLUME_DOWN -> 25
        TvCommand.VOLUME_MUTE -> 164
        TvCommand.CHANNEL_UP -> 166
        TvCommand.CHANNEL_DOWN -> 167
        TvCommand.KEY_DELETE -> 67
        TvCommand.KEY_ENTER -> 66
        TvCommand.NUM_0 -> 7
        TvCommand.NUM_1 -> 8
        TvCommand.NUM_2 -> 9
        TvCommand.NUM_3 -> 10
        TvCommand.NUM_4 -> 11
        TvCommand.NUM_5 -> 12
        TvCommand.NUM_6 -> 13
        TvCommand.NUM_7 -> 14
        TvCommand.NUM_8 -> 15
        TvCommand.NUM_9 -> 16
        TvCommand.COLOR_RED -> 183
        TvCommand.COLOR_GREEN -> 184
        TvCommand.COLOR_YELLOW -> 185
        TvCommand.COLOR_BLUE -> 186
        TvCommand.INPUT_HDMI1 -> 243
        TvCommand.INPUT_HDMI2 -> 244
        TvCommand.INPUT_HDMI3 -> 245
        TvCommand.INPUT_HDMI4 -> 246
        TvCommand.INPUT_AV1 -> 247
        TvCommand.INPUT_AV2 -> 248
        TvCommand.INPUT_TV -> 170
        TvCommand.VOICE_START -> 219
        TvCommand.VOICE_STOP -> 4
        else -> null
    }
}

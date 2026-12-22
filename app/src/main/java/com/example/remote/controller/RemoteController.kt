package dev.andikuneiocontroll.remote.controller

import android.content.Context
import dev.andikuneiocontroll.remote.discovery.DiscoveredTv
import dev.andikuneiocontroll.remote.protocol.TvCommand
import dev.andikuneiocontroll.remote.protocol.TvProtocol
import dev.andikuneiocontroll.remote.protocol.adb.AdbTvClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Remote universal kini menggunakan satu transport: Android Debug Bridge Wireless. */
class RemoteController(context: Context) {
    private val adbClient: TvProtocol = AdbTvClient(context.applicationContext)
    private var activeProtocol: TvProtocol? = null
    private val _connectionState = MutableStateFlow(RemoteConnectionState())
    val connectionState: StateFlow<RemoteConnectionState> = _connectionState.asStateFlow()

    suspend fun connect(tv: DiscoveredTv, pairingCode: String = "", onResult: (Boolean, String) -> Unit) {
        disconnect()
        _connectionState.value = RemoteConnectionState(isConnecting = true, tv = tv, protocolName = adbClient.protocolName)
        adbClient.connect(tv, pairingCode) { ok, message ->
            if (ok) {
                activeProtocol = adbClient
                _connectionState.value = RemoteConnectionState(
                    isConnected = true, tv = tv, protocolName = adbClient.protocolName,
                    connectedAt = System.currentTimeMillis()
                )
            } else {
                activeProtocol = null
                _connectionState.value = RemoteConnectionState(tv = tv, protocolName = adbClient.protocolName, error = message)
            }
            onResult(ok, message)
        }
    }

    suspend fun pair(host: String, pairingPort: Int, pairingCode: String): Pair<Boolean, String> =
        adbClient.pair(host, pairingPort, pairingCode) ?: (false to "ADB Wireless tidak tersedia.")

    fun getPairingInfo(): Triple<Boolean, String, Int>? {
        val adb = adbClient as? AdbTvClient ?: return null
        return Triple(adb.needsPairing, adb.pairingHost, adb.pairingPort)
    }

    fun clearPairing(host: String? = null) {
        (adbClient as? AdbTvClient)?.clearPairing(host)
    }

    suspend fun disconnect() {
        runCatching { activeProtocol?.disconnect() }
        activeProtocol = null
        _connectionState.value = RemoteConnectionState()
    }

    suspend fun sendCommand(command: String, payload: String = ""): Boolean {
        val protocol = activeProtocol ?: return false
        if (!protocol.isConnected()) return false
        return runCatching { protocol.sendCommand(command, payload); true }.getOrDefault(false)
    }

    fun isConnected(): Boolean = activeProtocol?.isConnected() ?: false
    fun getActiveProtocolName(): String = activeProtocol?.protocolName ?: ""
    fun getConnectedTv(): DiscoveredTv? = _connectionState.value.takeIf { it.isConnected }?.tv
    fun clearError() { _connectionState.value = _connectionState.value.copy(error = "") }

    suspend fun dpadUp() = sendCommand(TvCommand.DPAD_UP)
    suspend fun dpadDown() = sendCommand(TvCommand.DPAD_DOWN)
    suspend fun dpadLeft() = sendCommand(TvCommand.DPAD_LEFT)
    suspend fun dpadRight() = sendCommand(TvCommand.DPAD_RIGHT)
    suspend fun dpadOk() = sendCommand(TvCommand.DPAD_OK)
    suspend fun home() = sendCommand(TvCommand.HOME)
    suspend fun back() = sendCommand(TvCommand.BACK)
    suspend fun power() = sendCommand(TvCommand.POWER)
    suspend fun volumeUp() = sendCommand(TvCommand.VOLUME_UP)
    suspend fun volumeDown() = sendCommand(TvCommand.VOLUME_DOWN)
    suspend fun volumeMute() = sendCommand(TvCommand.VOLUME_MUTE)
    suspend fun inputText(text: String) = sendCommand(TvCommand.INPUT_TEXT, text)
}

data class RemoteConnectionState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val tv: DiscoveredTv? = null,
    val protocolName: String = "",
    val connectedAt: Long = 0L,
    val error: String = ""
)

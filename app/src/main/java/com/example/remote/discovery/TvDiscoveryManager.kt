package dev.andikuneiocontroll.remote.discovery

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Discovery manager for Android TV Wireless Debugging mDNS services only. */
class TvDiscoveryManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    val mdnsDiscovery = MdnsDiscovery(context, scope)
    private val _discoveredTvs = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discoveredTvs: StateFlow<List<DiscoveredTv>> = _discoveredTvs.asStateFlow()
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()
    private val _lastScanAt = MutableStateFlow(0L)
    val lastScanAt: StateFlow<Long> = _lastScanAt.asStateFlow()
    private var collectJob: Job? = null
    private var timeoutJob: Job? = null

    init {
        collectJob = scope.launch {
            mdnsDiscovery.discoveredTvs.collect { list ->
                _discoveredTvs.value = TvFilter.filterOutSelf(context, list)
                    .filter { it.brand == "ANDROID_TV" && it.isConnectable }
            }
        }
    }

    fun startScan(durationMs: Long = 7000L) {
        if (_isScanning.value) return
        _isScanning.value = true
        _lastScanAt.value = System.currentTimeMillis()
        _discoveredTvs.value = emptyList()
        mdnsDiscovery.startScan(durationMs)
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(durationMs + 500)
            _isScanning.value = false
        }
    }

    fun stopScan() {
        mdnsDiscovery.stopScan()
        timeoutJob?.cancel()
        timeoutJob = null
        _isScanning.value = false
    }

    fun clearResults() { _discoveredTvs.value = emptyList() }
    fun findTvByIp(ip: String): DiscoveredTv? = _discoveredTvs.value.firstOrNull { it.ip == ip }
    fun findTvByDeviceId(deviceId: String): DiscoveredTv? = _discoveredTvs.value.firstOrNull { it.deviceId == deviceId }

    fun destroy() {
        stopScan()
        collectJob?.cancel()
        mdnsDiscovery.destroy()
    }
}

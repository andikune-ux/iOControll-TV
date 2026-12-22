package dev.andikuneiocontroll.remote.discovery

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/**
 * Discovery khusus ADB Wireless: layanan Android TV, ADB pairing, dan ADB TLS connect.
 * Pairing port tidak pernah dipakai sebagai port koneksi. Keduanya disimpan terpisah.
 */
class MdnsDiscovery(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _discoveredTvs = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discoveredTvs: StateFlow<List<DiscoveredTv>> = _discoveredTvs
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning
    private var jmDNS: JmDNS? = null
    private var scanJob: Job? = null
    private val foundMap = linkedMapOf<String, DiscoveredTv>()

    private val serviceTypes = listOf(
        "_androidtvremote2._tcp.local.",
        "_adb-tls-pairing._tcp.local.",
        "_adb-tls-connect._tcp.local."
    )

    fun startScan(durationMs: Long = 7000L) {
        if (_isScanning.value) return
        foundMap.clear()
        _discoveredTvs.value = emptyList()
        scanJob = scope.launch(Dispatchers.IO) {
            _isScanning.value = true
            try {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val lock = wifi.createMulticastLock("iocontroll_adb_mdns").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                try {
                    val localIp = getLocalIpAddress() ?: return@launch
                    jmDNS = JmDNS.create(InetAddress.getByName(localIp), "iOControll-${System.currentTimeMillis()}")
                    serviceTypes.forEach { type ->
                        jmDNS?.addServiceListener(type, object : ServiceListener {
                            override fun serviceAdded(event: ServiceEvent) {
                                jmDNS?.requestServiceInfo(event.type, event.name, 3000)
                            }
                            override fun serviceRemoved(event: ServiceEvent) = Unit
                            override fun serviceResolved(event: ServiceEvent) = handleServiceResolved(event)
                        })
                    }
                    delay(durationMs)
                } finally {
                    runCatching { if (lock.isHeld) lock.release() }
                    runCatching { jmDNS?.close() }
                    jmDNS = null
                }
            } catch (e: Exception) {
                android.util.Log.w("MdnsDiscovery", "ADB mDNS scan failed", e)
            } finally {
                withContext(Dispatchers.Main) { _isScanning.value = false }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanning.value = false
        runCatching { jmDNS?.close() }
        jmDNS = null
    }

    private fun handleServiceResolved(event: ServiceEvent) {
        try {
            val info: ServiceInfo = event.info ?: return
            val ip = info.inetAddresses.filterIsInstance<Inet4Address>()
                .firstOrNull()?.hostAddress ?: return
            if (ip.isBlank() || ip == "0.0.0.0") return
            val type = event.type.lowercase()
            val isRemote = type.contains("androidtvremote2")
            val isPair = type.contains("adb-tls-pairing")
            val isTls = type.contains("adb-tls-connect")
            if (!isRemote && !isPair && !isTls) return
            val old = foundMap[ip]
            val serviceName = info.name.orEmpty()
            val friendlyName = if (isRemote) serviceName else old?.name
                ?.takeUnless { it.startsWith("ADB TV (") || it.startsWith("adb-") }
                ?: "Android TV ($ip)"
            val pairPort = if (isPair) info.port else old?.pairingPort ?: 0
            val tlsPort = if (isTls) info.port else old?.tlsPort ?: 0
            val mac = info.getPropertyString("mac") ?: old?.macAddress.orEmpty()
            val model = info.getPropertyString("model") ?: old?.modelName.orEmpty()
            if (isThisDevice(friendlyName, ip)) return
            val tv = DiscoveredTv(
                deviceId = "adb:$ip",
                name = friendlyName,
                ip = ip,
                port = tlsPort,
                brand = "ANDROID_TV",
                protocol = "ADB_WIFI",
                modelName = model,
                macAddress = mac,
                hasChromecast = old?.hasChromecast ?: false,
                pairingPort = pairPort,
                tlsPort = tlsPort
            )
            foundMap[ip] = tv
            _discoveredTvs.value = foundMap.values.toList()
        } catch (e: Exception) {
            android.util.Log.w("MdnsDiscovery", "Failed to resolve ADB service", e)
        }
    }

    private fun isThisDevice(name: String, ip: String): Boolean {
        return try {
            val myIp = getLocalIpAddress() ?: return false
            val myName = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            ip == myIp || name.contains(myName, ignoreCase = true)
        } catch (_: Exception) { false }
    }

    private fun getLocalIpAddress(): String? {
        return try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val ip = wifi.connectionInfo.ipAddress
            if (ip != 0) {
                @Suppress("DEPRECATION")
                android.text.format.Formatter.formatIpAddress(ip)
            } else null
        } catch (_: Exception) { null }
    }

    fun destroy() = stopScan()
}

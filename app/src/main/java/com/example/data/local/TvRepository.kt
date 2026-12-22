package dev.andikuneiocontroll.data.local

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Small local JSON store for remembered ADB TVs, following Aura's Store pattern.
 * No Room database or destructive schema migration is used.
 */
class TvRepository(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "adb_tvs.json")
    private val mutex = Mutex()
    private val state = MutableStateFlow(readFromDisk())

    init {
        // Remove the retired Room database from older app versions; TV records now live in adb_tvs.json.
        runCatching { appContext.deleteDatabase("iocontroll_tv.db") }
    }
    private val logTag = "TvRepository"

    fun getAllTvs(): Flow<List<TvEntity>> = state.asStateFlow()
    fun getFavoriteTvs(): Flow<List<TvEntity>> =
        state.map { list -> list.filter { it.isFavorite } }

    suspend fun getTvById(id: String): TvEntity? = mutex.withLock { state.value.firstOrNull { it.id == id } }
    suspend fun getTvByDeviceId(deviceId: String): TvEntity? = mutex.withLock { state.value.firstOrNull { it.deviceId == deviceId } }
    suspend fun getLastConnectedTv(): TvEntity? = mutex.withLock { state.value.filter { it.lastConnected > 0 }.maxByOrNull { it.lastConnected } }
    suspend fun getAutoConnectTv(): TvEntity? = getLastConnectedTv()
    suspend fun count(): Int = mutex.withLock { state.value.size }

    suspend fun insertTv(tv: TvEntity) = mutate { list -> list.filterNot { it.id == tv.id } + tv }
    suspend fun insertAll(tvs: List<TvEntity>) = mutate { old -> (old.filterNot { item -> tvs.any { it.id == item.id } } + tvs) }
    suspend fun updateTv(tv: TvEntity) = mutate { list -> list.map { if (it.id == tv.id) tv else it } }
    suspend fun deleteTv(tv: TvEntity) = deleteTvById(tv.id)
    suspend fun deleteTvById(id: String) = mutate { list -> list.filterNot { it.id == id } }
    suspend fun deleteAll() = mutate { emptyList() }
    suspend fun updateLastConnected(id: String) = mutate { list -> list.map { if (it.id == id) it.copy(lastConnected = System.currentTimeMillis()) else it } }
    suspend fun updatePairingData(id: String, data: String) = mutate { list -> list.map { if (it.id == id) it.copy(pairingData = data, isPaired = true) else it } }
    suspend fun updateCustomName(id: String, name: String) = mutate { list -> list.map { if (it.id == id) it.copy(customName = name) else it } }
    suspend fun toggleFavorite(id: String) = mutate { list -> list.map { if (it.id == id) it.copy(isFavorite = !it.isFavorite) else it } }

    suspend fun saveOrUpdateFromDiscovery(
        deviceId: String,
        originalName: String,
        ipAddress: String,
        port: Int,
        brand: String,
        protocol: String,
        modelName: String = "",
        hasChromecast: Boolean = false
    ): TvEntity? {
        var saved: TvEntity? = null
        mutate { list ->
            val old = list.firstOrNull { it.deviceId == deviceId }
            saved = if (old != null) old.copy(
                originalName = originalName.ifBlank { old.originalName },
                ipAddress = ipAddress,
                port = port,
                brand = brand,
                protocol = protocol,
                modelName = modelName.ifBlank { old.modelName },
                hasChromecast = hasChromecast || old.hasChromecast
            ) else TvEntity(
                id = "tv_${deviceId.hashCode().toString(16)}",
                deviceId = deviceId,
                originalName = originalName,
                ipAddress = ipAddress,
                port = port,
                brand = brand,
                protocol = protocol,
                modelName = modelName,
                hasChromecast = hasChromecast
            )
            list.filterNot { it.deviceId == deviceId } + saved!!
        }
        return saved
    }

    private suspend fun mutate(transform: (List<TvEntity>) -> List<TvEntity>) {
        mutex.withLock {
            val updated = transform(state.value)
            runCatching { writeToDisk(updated) }
                .onFailure { Log.e(logTag, "Could not persist ADB TV list", it) }
            state.value = updated
        }
    }

    private fun readFromDisk(): List<TvEntity> = try {
        if (!file.exists()) emptyList() else {
            val array = JSONArray(file.readText())
            List(array.length()) { i -> array.getJSONObject(i).toEntity() }
        }
    } catch (e: Exception) {
        Log.e(logTag, "Could not read ADB TV list", e)
        emptyList()
    }

    private fun writeToDisk(list: List<TvEntity>) {
        val array = JSONArray()
        list.forEach { tv ->
            array.put(JSONObject().apply {
                put("id", tv.id); put("deviceId", tv.deviceId)
                put("customName", tv.customName); put("originalName", tv.originalName)
                put("brand", tv.brand); put("protocol", tv.protocol)
                put("ipAddress", tv.ipAddress); put("port", tv.port)
                put("modelName", tv.modelName); put("pairingData", tv.pairingData)
                put("isPaired", tv.isPaired); put("isFavorite", tv.isFavorite)
                put("hasChromecast", tv.hasChromecast); put("firmwareVersion", tv.firmwareVersion)
                put("lastConnected", tv.lastConnected); put("createdAt", tv.createdAt)
            })
        }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file)) {
            file.writeText(array.toString())
            temp.delete()
        }
    }

    private fun JSONObject.toEntity() = TvEntity(
        id = optString("id"), deviceId = optString("deviceId"),
        customName = optString("customName"), originalName = optString("originalName"),
        brand = optString("brand", "ANDROID_TV"), protocol = optString("protocol", "ADB_WIFI"),
        ipAddress = optString("ipAddress"), port = optInt("port"),
        modelName = optString("modelName"), pairingData = optString("pairingData"),
        isPaired = optBoolean("isPaired"), isFavorite = optBoolean("isFavorite"),
        hasChromecast = optBoolean("hasChromecast"), firmwareVersion = optString("firmwareVersion"),
        lastConnected = optLong("lastConnected"), createdAt = optLong("createdAt", System.currentTimeMillis())
    )
}

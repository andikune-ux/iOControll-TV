package dev.andikuneiocontroll.data.local

/** Persisted Android TV record compatible with Aura-style local JSON storage. */
data class TvEntity(
    val id: String,
    val deviceId: String,
    val customName: String = "",
    val originalName: String = "",
    val brand: String = "ANDROID_TV",
    val protocol: String = "ADB_WIFI",
    val ipAddress: String,
    val port: Int = 0,
    val modelName: String = "",
    val pairingData: String = "",
    val isPaired: Boolean = false,
    val isFavorite: Boolean = false,
    val hasChromecast: Boolean = false,
    val firmwareVersion: String = "",
    val lastConnected: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
) {
    val displayName: String
        get() = customName.ifBlank { originalName.ifBlank { ipAddress } }
}

enum class TvBrandEnum {
    ANDROID_TV, GOOGLE_TV, FIRE_TV, UNKNOWN;
    companion object {
        fun fromString(value: String): TvBrandEnum =
            runCatching { valueOf(value.uppercase()) }.getOrDefault(UNKNOWN)
    }
}

enum class TvProtocolEnum {
    ADB_WIFI, UNKNOWN;
    companion object {
        fun fromString(value: String): TvProtocolEnum =
            runCatching { valueOf(value.uppercase()) }.getOrDefault(UNKNOWN)
    }
}

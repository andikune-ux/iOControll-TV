package io.konnecttv.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal data class ApkCompatibility(
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val minSdk: Int,
    val maxSdk: Int?,
    val abis: List<String>,
    val certificateSha256: String,
    val apkSha256: String,
 ) {
    companion object {
        fun fromJson(json: JSONObject): ApkCompatibility {
            val packageName = json.getString("packageName")
            val versionCode = json.getInt("versionCode")
            val minSdk = json.getInt("minSdk")
            val maxSdk = if (json.isNull("maxSdk")) null else json.getInt("maxSdk")
            val abiJson = json.optJSONArray("abis") ?: JSONArray()
            val abis = (0 until abiJson.length()).map { abiJson.getString(it) }
            val cert = json.getString("certificateSha256").lowercase()
            val apkDigest = json.getString("apkSha256").lowercase()
            require(packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))
            require(versionCode > 0 && minSdk in 1..100 && (maxSdk == null || maxSdk >= minSdk))
            require(cert.matches(Regex("[a-f0-9]{64}")) && apkDigest.matches(Regex("[a-f0-9]{64}")))
            require(abis.all { it == "universal" || it in setOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86", "x86_64") })
            return ApkCompatibility(packageName, versionCode, json.optString("versionName"), minSdk, maxSdk, abis, cert, apkDigest)
        }
    }
}

internal fun installedCertificateSha256(context: Context): String {
    val packageInfo = if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
    }
    val signatures = if (Build.VERSION.SDK_INT >= 28) packageInfo.signingInfo?.apkContentsSigners else {
        @Suppress("DEPRECATION")
        packageInfo.signatures
    }
    val certificate = signatures?.firstOrNull()?.toByteArray() ?: error("Sertifikat aplikasi terpasang tidak dapat dibaca.")
    return MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

internal suspend fun readVerifiedText(rawUrl: String, expectedSha256: String): String = retryNetworkRequest {
    var verifiedText: String? = null
    var current = rawUrl
    var redirects = 0
    while (verifiedText == null) {
        val url = URL(current)
        require(url.protocol.equals("https", true) && (url.port == -1 || url.port == 443) && url.userInfo.isNullOrEmpty())
        require(url.host.lowercase() in setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"))
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/octet-stream")
            setRequestProperty("User-Agent", "iOControll-TV-Android")
        }
        try {
            val status = connection.responseCode
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location") ?: error("Pengalihan metadata tidak valid.")
                require(redirects++ < 5) { "Terlalu banyak pengalihan metadata." }
                current = URL(url, location).toString()
                continue
            }
            check(status == HttpURLConnection.HTTP_OK) { "Metadata APK gagal diunduh: HTTP $status." }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 64 * 1024) { "Metadata APK terlalu besar." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(digest.equals(expectedSha256, true)) { "Verifikasi metadata APK gagal." }
            verifiedText = bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
    verifiedText ?: error("Metadata APK tidak berhasil diverifikasi.")
}

internal data class DownloadedApk(val file: File, val label: String, val versionName: String, val minSdk: Int, val maxSdk: Int?, val abi: String, val sizeBytes: Long)

@Suppress("DEPRECATION")
internal fun scanDownloadedApks(context: Context): List<DownloadedApk> {
    val directory = File(context.filesDir, "updates")
    return directory.listFiles().orEmpty().filter { it.isFile && it.extension.equals("apk", true) }.mapNotNull { file ->
        val metadataFile = File(file.parentFile, file.name + ".metadata.json")
        val metadata = runCatching { ApkCompatibility.fromJson(JSONObject(metadataFile.readText())) }.getOrNull()
        val packageInfo = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return@mapNotNull null
        val appInfo = packageInfo.applicationInfo ?: return@mapNotNull null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val label = runCatching { context.packageManager.getApplicationLabel(appInfo).toString() }.getOrDefault(packageInfo.packageName)
        val minSdk = metadata?.minSdk ?: if (Build.VERSION.SDK_INT >= 24) appInfo.minSdkVersion else 0
        DownloadedApk(file, label, packageInfo.versionName.orEmpty(), minSdk, metadata?.maxSdk, metadata?.abis?.joinToString().orEmpty().ifBlank { "Metadata tidak tersedia" }, file.length())
    }.sortedByDescending { it.file.lastModified() }
}

@Suppress("DEPRECATION")
internal fun validateDownloadedApk(context: Context, file: File) {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Berkas bukan APK yang valid.")
    require(archive.packageName == context.packageName) { "Package ID APK berbeda dari aplikasi ini." }
    val signatures = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo?.apkContentsSigners else archive.signatures
    val archiveCert = signatures?.firstOrNull()?.toByteArray() ?: error("Sertifikat APK tidak dapat dibaca.")
    val archiveDigest = MessageDigest.getInstance("SHA-256").digest(archiveCert).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    require(archiveDigest.equals(installedCertificateSha256(context), true)) { "Tanda tangan APK berbeda. Pemasangan dibatalkan." }
    val metadata = runCatching { ApkCompatibility.fromJson(JSONObject(File(file.parentFile, file.name + ".metadata.json").readText())) }.getOrNull()
    if (metadata != null) {
        require(metadata.minSdk <= Build.VERSION.SDK_INT && (metadata.maxSdk == null || Build.VERSION.SDK_INT <= metadata.maxSdk)) { "APK tidak kompatibel dengan versi Android perangkat ini." }
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull()
        require(metadata.abis.isEmpty() || metadata.abis.any { it == "universal" } || (primaryAbi != null && primaryAbi in metadata.abis)) { "Arsitektur APK tidak cocok dengan perangkat ini." }
    }
}
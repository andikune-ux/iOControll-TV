package io.konnecttv.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.andikuneiocontroll.BuildConfig
import io.konnecttv.ui.C
import io.konnecttv.ui.Card
import io.konnecttv.ui.PrimaryButton
import io.konnecttv.ui.SecondaryButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest

internal data class ReleaseAsset(
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val compatibility: ApkCompatibility,
    val metadataJson: String,
)

internal data class ReleaseUpdateInfo(
    val tag: String,
    val version: String,
    val buildNumber: Int,
    val notes: String,
    val asset: ReleaseAsset,
    val minSdk: Int,
    val maxSdk: Int?,
    val abi: String,
)

internal fun parseReleaseBuildNumber(tag: String): Int? =
    Regex("-build\\.(\\d+)$", RegexOption.IGNORE_CASE)
        .find(tag)?.groupValues?.getOrNull(1)?.toIntOrNull()

internal fun selectCompatibleAsset(assets: List<ReleaseAsset>, sdkInt: Int, supportedAbis: List<String>, packageName: String, certificateSha256: String): ReleaseAsset? {
    val compatible = assets.filter { asset ->
        val meta = asset.compatibility
        meta.packageName == packageName && meta.minSdk <= sdkInt &&
            (meta.maxSdk == null || sdkInt <= meta.maxSdk) &&
            meta.certificateSha256.equals(certificateSha256, ignoreCase = true) &&
            (meta.abis.isEmpty() || meta.abis.any { it.equals("universal", true) } ||
                supportedAbis.firstOrNull()?.let { primary -> primary in meta.abis } == true)
    }
    return compatible.minByOrNull { asset ->
        val abis = asset.compatibility.abis
        if (abis.isEmpty() || abis.any { it.equals("universal", true) }) Int.MAX_VALUE
        else supportedAbis.indexOfFirst { it in abis }.let { if (it < 0) Int.MAX_VALUE else it }
    }
}


/**
 * Mengulang permintaan jaringan yang gagal karena gangguan I/O sementara.
 * Kesalahan HTTP, validasi, dan kesalahan data tidak diulang.
 */
internal suspend fun <T> retryNetworkRequest(block: suspend () -> T): T {
    val backoffMs = longArrayOf(700L, 1_500L, 3_000L)
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            if (attempt >= backoffMs.size) throw error
            // Socket reset/timeout dan I/O sementara diberi kesempatan pulih.
            delay(backoffMs[attempt])
            attempt++
        }
    }
}

internal object ReleaseUpdateManager {
    private const val RELEASE_URL = "https://api.github.com/repos/andikune-ux/iOControll-TV/releases/latest"
    private const val TRUSTED_ASSET_PREFIX = "/andikune-ux/iOControll-TV/releases/download/"
    private const val MAX_APK_BYTES = 300L * 1024L * 1024L

    suspend fun checkForUpdate(context: Context): ReleaseUpdateInfo? = withContext(Dispatchers.IO) {
        val release = retryNetworkRequest {
            val connection = (URL(RELEASE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "iOControll-TV-Android")
            }
            try {
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException(
                        when (code) {
                            403 -> "GitHub membatasi permintaan sementara. Coba beberapa saat lagi."
                            404 -> "Rilis iOControll belum ditemukan."
                            else -> "GitHub mengembalikan HTTP $code."
                        }
                    )
                }
                JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            } finally {
                connection.disconnect()
            }
        }

        require(!release.optBoolean("draft") && !release.optBoolean("prerelease")) {
            "Rilis terbaru bukan rilis stabil."
        }
        val tag = release.optString("tag_name")
        val buildNumber = parseReleaseBuildNumber(tag)
            ?: throw IllegalStateException("Format tag rilis tidak dikenali: $tag")
        if (buildNumber <= BuildConfig.VERSION_CODE) return@withContext null

        val assetsJson = release.optJSONArray("assets")
            ?: throw IllegalStateException("Daftar APK pada rilis tidak tersedia.")
        val releaseAssets = (0 until assetsJson.length()).mapNotNull { index ->
            val item = assetsJson.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name")
            val digest = item.optString("digest").removePrefix("sha256:")
            val url = item.optString("browser_download_url")
            if (digest.matches(Regex("[a-fA-F0-9]{64}")) && url.startsWith("https://github.com$TRUSTED_ASSET_PREFIX"))
                name to Triple(url, digest.lowercase(), item.optLong("size", 0L)) else null
        }.toMap()
        val installedCertificate = installedCertificateSha256(context)
        val compatible = releaseAssets.keys.filter { it.endsWith(".apk", true) }.mapNotNull { apkName ->
            val apk = releaseAssets[apkName] ?: return@mapNotNull null
            val metaEntry = releaseAssets[apkName + ".metadata.json"] ?: return@mapNotNull null
            val metadataJson = readVerifiedText(metaEntry.first, metaEntry.second)
            val metadata = runCatching { ApkCompatibility.fromJson(JSONObject(metadataJson)) }.getOrNull() ?: return@mapNotNull null
            if (!metadata.apkSha256.equals(apk.second, true) || metadata.versionCode != buildNumber || metadata.versionCode <= BuildConfig.VERSION_CODE ||
                metadata.packageName != context.packageName || !metadata.certificateSha256.equals(installedCertificate, true)) return@mapNotNull null
            ReleaseAsset(apkName, apk.first, apk.third, apk.second, metadata, metadataJson)
        }
        val selectedAsset = selectCompatibleAsset(compatible, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList(), context.packageName, installedCertificate)
            ?: throw IllegalStateException("Tidak ada APK yang cocok. Android API ${Build.VERSION.SDK_INT}; ABI ${Build.SUPPORTED_ABIS.joinToString()}. Rilis tidak memiliki APK dengan metadata kompatibilitas yang valid.")
        val version = selectedAsset.compatibility.versionName.ifBlank { tag.removePrefix("v").substringBeforeLast("-build.", tag) }
        val notes = release.optString("body").trim().ifBlank { "Tidak ada rincian perubahan pada rilis ini." }
        ReleaseUpdateInfo(tag, version, buildNumber, notes, selectedAsset, selectedAsset.compatibility.minSdk, selectedAsset.compatibility.maxSdk,
            selectedAsset.compatibility.abis.firstOrNull { it in Build.SUPPORTED_ABIS } ?: "Universal")
    }

    suspend fun download(
        context: Context,
        info: ReleaseUpdateInfo,
        onProgress: suspend (Float) -> Unit,
    ): File = retryNetworkRequest { withContext(Dispatchers.IO) {
        require(isTrustedAssetUrl(info.asset.url)) { "Alamat unduhan tidak tepercaya." }
        val directory = File(context.filesDir, "updates")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Folder pembaruan tidak dapat dibuat.")
        }
        val safeName = info.asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(directory, "iOControll-${info.buildNumber}-$safeName")
        val part = File(directory, target.name + ".part")
        part.delete()

        var activeConnection: HttpURLConnection? = null
        try {
            var currentUrl = info.asset.url
            var redirects = 0
            while (true) {
                val url = URL(currentUrl)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 25_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "iOControll-TV-Android")
                    setRequestProperty("Accept", "application/octet-stream")
                }
                activeConnection = connection
                val code = connection.responseCode
                val redirect = code == 301 || code == 302 || code == 303 || code == 307 || code == 308
                if (!redirect) {
                    if (code != HttpURLConnection.HTTP_OK) throw IllegalStateException("Unduhan gagal: HTTP $code.")
                    break
                }
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                activeConnection = null
                if (location.isNullOrBlank() || redirects++ >= 7) {
                    throw IllegalStateException("Pengalihan unduhan tidak valid.")
                }
                val next = URL(url, location)
                require(isTrustedRedirectUrl(next.toString())) { "Server pengalihan unduhan tidak tepercaya." }
                currentUrl = next.toString()
            }

            val connection = activeConnection ?: throw IllegalStateException("Koneksi unduhan terputus.")
            val contentLength = (connection.getHeaderField("Content-Length")?.toLongOrNull() ?: connection.contentLength.toLong())
            if (contentLength > MAX_APK_BYTES || (info.asset.size > 0 && contentLength > 0 && contentLength != info.asset.size)) {
                throw IllegalStateException("Ukuran APK tidak sesuai dengan metadata rilis.")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(16_384)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_APK_BYTES) throw IllegalStateException("Ukuran APK melewati batas.")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (contentLength > 0) {
                            withContext(Dispatchers.Main) {
                                onProgress((total.toFloat() / contentLength).coerceIn(0f, 1f))
                            }
                        }
                    }
                    output.fd.sync()
                }
            }
            if (total <= 0L || (info.asset.size > 0 && total != info.asset.size)) {
                throw IllegalStateException("Ukuran file hasil unduhan tidak cocok.")
            }
            val actualDigest = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actualDigest.equals(info.asset.sha256, ignoreCase = true)) {
                throw IllegalStateException("Verifikasi SHA-256 gagal. APK ditolak.")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IllegalStateException("Gagal menyimpan APK hasil unduhan.")
            File(directory, target.name + ".metadata.json").writeText(info.asset.metadataJson)
            withContext(Dispatchers.Main) { onProgress(1f) }
            target
        } catch (error: Throwable) {
            part.delete()
            throw error
        } finally {
            activeConnection?.disconnect()
        }
    } }

    private fun isTrustedAssetUrl(raw: String): Boolean {
        val url = runCatching { URL(raw) }.getOrNull() ?: return false
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo.isNullOrEmpty() &&
            url.host.equals("github.com", true) &&
            url.path.startsWith(TRUSTED_ASSET_PREFIX)
    }

    private fun isTrustedRedirectUrl(raw: String): Boolean {
        val url = runCatching { URL(raw) }.getOrNull() ?: return false
        val allowedHost = url.host.equals("github.com", true) ||
            url.host.equals("release-assets.githubusercontent.com", true) ||
            url.host.equals("objects.githubusercontent.com", true)
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo.isNullOrEmpty() && allowedHost
    }
}

@Composable
fun ReleaseUpdaterCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember { context.getSharedPreferences("release_updater", Context.MODE_PRIVATE) }
    var isChecking by remember { mutableStateOf(false) }
    var checkMessage by remember { mutableStateOf<String?>(null) }
    var checkFailed by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
    var showDialog by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var isReady by remember { mutableStateOf(false) }
    var isError by remember { mutableStateOf(false) }
    var errorDetail by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadedApks by remember { mutableStateOf(emptyList<DownloadedApk>()) }
    LaunchedEffect(Unit) { downloadedApks = scanDownloadedApks(context) }

    fun startDownload(info: ReleaseUpdateInfo) {
        if (isDownloading) return
        isDownloading = true
        isReady = false
        isError = false
        errorDetail = null
        progress = 0f
        downloadJob = scope.launch {
            try {
                downloadedFile = ReleaseUpdateManager.download(context, info) { value -> progress = value }
                downloadedApks = scanDownloadedApks(context)
                isDownloading = false
                isReady = true
            } catch (cancelled: CancellationException) {
                isDownloading = false
                isReady = false
                progress = 0f
                throw cancelled
            } catch (error: Exception) {
                isDownloading = false
                isReady = false
                isError = true
                errorDetail = error.message ?: "Terjadi kesalahan saat mengunduh."
            }
        }
    }

    fun installFile(file: File) {
        if (!file.isFile || file.length() <= 0L) {
            isReady = false
            isError = true
            errorDetail = "File APK tidak ditemukan. Silakan unduh ulang."
            return
        }
        try {
            validateDownloadedApk(context, file)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                errorDetail = "Aktifkan izin memasang aplikasi dari sumber ini, lalu tekan INSTALL SEKARANG lagi."
                return
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (error: Exception) {
            isError = true
            errorDetail = error.message ?: "Gagal membuka pemasang Android."
        }
    }

    fun installDownloaded() {
        val file = downloadedFile ?: return
        installFile(file)
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.SystemUpdate, null, tint = C.Accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Pembaruan iOControll", style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.SemiBold))
                Text(
                    "Versi saat ini ${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}",
                    style = io.konnecttv.ui.Small,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = if (isChecking) "MEMERIKSA RILIS..." else "CEK PEMBARUAN APLIKASI",
            enabled = !isChecking,
        ) {
            isChecking = true
            checkMessage = null
            scope.launch {
                try {
                    val latest = ReleaseUpdateManager.checkForUpdate(context)
                    update = latest
                    if (latest == null) {
                        checkFailed = false
                        checkMessage = "Aplikasi sudah menggunakan rilis terbaru."
                    } else if (preferences.getString("skipped_tag", null) == latest.tag) {
                        checkFailed = false
                        checkMessage = "Pembaruan ${latest.version} dilewati. Pilih cek ulang untuk menampilkannya lagi."
                    } else {
                        checkFailed = false
                        checkMessage = "Pembaruan ${latest.version} tersedia."
                        isReady = false
                        isError = false
                        errorDetail = null
                        progress = 0f
                        downloadedFile = null
                        showDialog = true
                    }
                } catch (error: Exception) {
                    checkFailed = true
                    checkMessage = when (error) {
                        is SocketException -> "Koneksi ke GitHub terputus saat memeriksa pembaruan. Periksa internet lalu coba lagi."
                        is SocketTimeoutException -> "Koneksi ke GitHub terlalu lambat atau terputus. Periksa internet lalu coba lagi."
                        is IOException -> "Gangguan jaringan saat menghubungi GitHub. Periksa internet lalu coba lagi."
                        else -> error.message ?: "Gagal memeriksa rilis GitHub."
                    }
                } finally {
                    isChecking = false
                }
            }
        }
        checkMessage?.let {
            Text(
                it,
                style = io.konnecttv.ui.Small.copy(color = if (checkFailed) C.Danger else C.Accent),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    if (downloadedApks.isNotEmpty()) {
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("APK yang sudah diunduh", style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                Text("${downloadedApks.size}", style = io.konnecttv.ui.Small.copy(color = C.Accent))
            }
            downloadedApks.forEach { apk ->
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth().background(C.Bg, RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(apk.label, style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("${apk.versionName} · ${apk.file.name}", style = io.konnecttv.ui.Small)
                    val sdkLabel = if (apk.minSdk > 0) "Android API ${apk.minSdk}–${apk.maxSdk?.toString() ?: "terbaru"}" else "Versi Android belum diketahui"
                    Text("$sdkLabel · ${apk.abi} · ${"%.1f".format(apk.sizeBytes / 1048576f)} MB", style = io.konnecttv.ui.Small.copy(color = C.Muted))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("PASANG", Modifier.weight(1f)) { installFile(apk.file) }
                        SecondaryButton("HAPUS", Modifier.weight(1f), color = C.Danger) {
                            apk.file.delete()
                            File(apk.file.parentFile, apk.file.name + ".metadata.json").delete()
                            downloadedApks = scanDownloadedApks(context)
                        }
                    }
                }
            }
        }
    } else {
        Card {
            Text("APK yang sudah diunduh", style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.SemiBold))
            Text("Belum ada APK tersimpan.", style = io.konnecttv.ui.Small.copy(color = C.Muted), modifier = Modifier.padding(top = 6.dp))
        }
    }

    if (showDialog && update != null) {
        ReleaseUpdateDialog(
            info = update!!,
            progress = progress,
            isDownloading = isDownloading,
            isReady = isReady,
            isError = isError,
            errorDetail = errorDetail,
            onUpdate = {
                val info = update
                if (info != null) {
                    if (isReady) installDownloaded() else startDownload(info)
                }
            },
            onLater = { if (!isDownloading) showDialog = false },
            onSkip = {
                update?.let { preferences.edit().putString("skipped_tag", it.tag).apply() }
                showDialog = false
            },
            onCancel = {
                downloadJob?.cancel()
                downloadJob = null
                isDownloading = false
                isReady = false
                progress = 0f
            },
        )
    }
}

@Composable
private fun ReleaseUpdateDialog(
    info: ReleaseUpdateInfo,
    progress: Float,
    isDownloading: Boolean,
    isReady: Boolean,
    isError: Boolean,
    errorDetail: String?,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onCancel: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Dialog(
        onDismissRequest = { if (!isDownloading) onLater() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .background(C.Card, shape)
                .border(1.dp, C.Border, shape)
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.SystemUpdate, null, tint = C.Accent, modifier = Modifier.size(34.dp))
            Text("PEMBARUAN TERSEDIA", style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.Bold))
            Text(
                "Versi ${info.version} · build #${info.buildNumber}",
                style = io.konnecttv.ui.Small.copy(color = C.Accent),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .background(C.Bg, RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text("Rincian perubahan", style = io.konnecttv.ui.Body.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                    Text(info.notes, style = io.konnecttv.ui.Small.copy(color = C.Text))
                }
            }
            if (isDownloading || isReady || isError) {
                val label = when {
                    isError -> "Unduhan gagal"
                    isReady -> "APK siap dipasang"
                    else -> "Mengunduh ${(progress * 100).toInt()}%"
                }
                Text(
                    label,
                    style = io.konnecttv.ui.Small.copy(
                        color = if (isError) C.Danger else if (isReady) C.Accent else C.Text,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Box(
                    Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)).background(C.Raised),
                ) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(7.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isError) C.Danger else C.Accent),
                    )
                }
                if (!errorDetail.isNullOrBlank()) {
                    Text(errorDetail, style = io.konnecttv.ui.Small.copy(color = C.Danger), textAlign = TextAlign.Center)
                }
            }
            when {
                isDownloading -> SecondaryButton("BATALKAN DOWNLOAD", color = C.Danger, onClick = onCancel)
                isReady -> PrimaryButton("INSTALL SEKARANG", onClick = onUpdate)
                isError -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("TUTUP", Modifier.weight(1f), onClick = onLater)
                    PrimaryButton("COBA LAGI", Modifier.weight(1f), onClick = onUpdate)
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("SKIP", Modifier.weight(1f), onClick = onSkip)
                    SecondaryButton("NANTI", Modifier.weight(1f), onClick = onLater)
                    PrimaryButton("UPDATE", Modifier.weight(1f), onClick = onUpdate)
                }
            }
        }
    }
}

package io.konnecttv

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.konnecttv.adb.Adb
import io.konnecttv.adb.FoundTv
import io.konnecttv.adb.discoverTvs
import io.konnecttv.data.Change
import io.konnecttv.data.DebloatList
import io.konnecttv.data.SavedTv
import io.konnecttv.data.Store
import io.konnecttv.data.TvApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

sealed interface Conn {
    data object Off : Conn
    data object Browse : Conn
    data class Busy(val text: String) : Conn
    data class On(val tv: SavedTv) : Conn
}

data class Memory(val totalKb: Long, val freeKb: Long, val storageTotalKb: Long = 0, val storageFreeKb: Long = 0)

data class TvLauncher(val pkg: String, val component: String, val label: String, val system: Boolean, val isDefault: Boolean)

data class Tweaks(val animationsOff: Boolean, val screensaverOff: Boolean, val sleepMinutes: Int?)

private const val ICON_HELPER = "/data/local/tmp/konnecttv-icons.jar"

private val ANIMATION_KEYS = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")

class TvViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        @Volatile
        var activeAdb: Adb? = null
            private set
    }

    private val store = Store(app)
    val debloat = DebloatList.load(app)
    private var adb: Adb? = null
    // libadb streams are thread-safe, but connect/disconnect and history writes must not interleave.
    private val lock = Mutex()

    private val _conn = MutableStateFlow<Conn>(Conn.Off)
    val conn = _conn.asStateFlow()
    val saved = MutableStateFlow(store.tvs())
    val apps = MutableStateFlow<List<TvApp>>(emptyList())
    val memory = MutableStateFlow<Memory?>(null)
    val tweaks = MutableStateFlow<Tweaks?>(null)
    val launchers = MutableStateFlow<List<TvLauncher>>(emptyList())
    val history = MutableStateFlow<List<Change>>(emptyList())
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    val found: StateFlow<List<FoundTv>> = discoverTvs(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val tv get() = (conn.value as? Conn.On)?.tv

    init {
        // Reconnect to the last TV quietly; the connect screen stays up if it isn't there.
        saved.value.firstOrNull()?.let { connect(it.host, it.port, it.name, quiet = true) }
    }

    fun say(text: String) { message.value = text }

    /** Open the app menus without requiring a TV connection. */
    fun browseWithoutTv() {
        cancelConnect()
        _conn.value = Conn.Browse
        say("Mode jelajah aktif. Hubungkan TV untuk menggunakan kontrol.")
    }

    // ---------- connection ----------

    /** The connection being opened, so Cancel or the watchdog can close it and unblock connect(). */
    @Volatile private var pending: Adb? = null
    private var keepAliveJob: kotlinx.coroutines.Job? = null

    fun cancelConnect() {
        pending?.runCatching { close() }
    }

    private fun startKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                kotlinx.coroutines.delay(15_000)
                val targetTv = tv ?: continue
                val currentAdb = adb
                if (currentAdb == null || !currentAdb.isConnected) {
                    reconnectQuietly(targetTv)
                } else {
                    runCatching {
                        currentAdb.sh("echo 1")
                    }.onFailure {
                        reconnectQuietly(targetTv)
                    }
                }
            }
        }
    }

    internal suspend fun reconnectQuietly(targetTv: SavedTv): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                if (adb?.isConnected == true) {
                    val alive = runCatching { adb?.sh("echo 1")?.contains("1") == true }.getOrDefault(false)
                    if (alive) return@withContext true
                }
                adb?.runCatching { close() }
                val newA = Adb(getApplication())
                if (newA.connect(targetTv.host, targetTv.port)) {
                    adb = newA
                    activeAdb = newA
                    _conn.value = Conn.On(targetTv)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
    }

    fun resumeConnection() = viewModelScope.launch(Dispatchers.IO) {
        val currentTv = tv ?: saved.value.firstOrNull() ?: return@launch
        if (adb == null || adb?.isConnected != true) {
            reconnectQuietly(currentTv)
        }
    }

    fun connect(host: String, port: Int, name: String? = null, quiet: Boolean = false) = viewModelScope.launch {
        cancelConnect()
        _conn.value = Conn.Busy(if (quiet) "Menghubungkan ulang…" else "Menghubungkan… Jika TV menampilkan \"Izinkan debugging?\", centang Selalu izinkan dan pilih Izinkan.")
        // adbd waits for the Allow tap with no timeout of its own.
        val watchdog = launch { kotlinx.coroutines.delay(if (quiet) 6_000 else 30_000); cancelConnect() }
        val result = withContext(Dispatchers.IO) {
            lock.withLock {
                runCatching {
                    adb?.runCatching { close() }
                    val a = Adb(getApplication()).also { pending = it }
                    if (!a.connect(host, port)) error("Koneksi ditolak oleh TV.")
                    android.util.Log.i("KonnectTV", "adb connected $host:$port")
                    adb = a
                    val id = a.sh("getprop ro.serialno").ifBlank { a.sh("settings get secure android_id") }.ifBlank { host }
                    val model = name ?: a.sh("getprop ro.product.model").ifBlank { host }
                    val old = store.tvs().firstOrNull { it.id == id }
                    SavedTv(id, old?.name ?: model, host, port, old?.ramBefore ?: readMemory(a).freeKb).also(store::saveTv)
                }
            }
        }
        watchdog.cancel()
        pending = null
        result.onSuccess { savedTv ->
            activeAdb = adb
            saved.value = store.tvs()
            history.value = store.history(savedTv.id)
            _conn.value = Conn.On(savedTv)
            refreshAll()
            startKeepAlive()
        }.onFailure { e ->
            activeAdb = null
            android.util.Log.w("KonnectTV", "connect $host:$port failed", e)
            _conn.value = Conn.Off
            if (!quiet) say(
                when (e) {
                    is AdbPairingRequiredException -> "TV ini menggunakan Debugging Nirkabel. Silakan pairing dengan kode terlebih dahulu."
                    else -> "Tidak dapat menjangkau $host:$port. Pastikan TV menyala, di Wi-Fi yang sama, dan USB debugging aktif."
                }
            )
        }
    }

    /** Wireless debugging: pair with the 6-digit code, then connect on the TLS port. */
    fun pair(host: String, pairPort: Int, code: String, name: String?) = viewModelScope.launch {
        _conn.value = Conn.Busy("Memproses pairing…")
        val ok = withContext(Dispatchers.IO) {
            runCatching { Adb(getApplication()).use { it.pair(host, pairPort, code) } }.getOrDefault(false)
        }
        if (!ok) {
            _conn.value = Conn.Off
            say("Pairing gagal. Periksa kembali kode pada TV dan coba lagi.")
            return@launch
        }
        // The TLS connect port is announced over mDNS; give it a few seconds to show up.
        repeat(20) {
            found.value.firstOrNull { it.host == host }?.tlsPort?.let { return@launch connect(host, it, name).let {} }
            kotlinx.coroutines.delay(500)
        }
        _conn.value = Conn.Off
        say("Pairing berhasil. Silakan ketuk TV lagi untuk menghubungkan.")
    }

    fun disconnect() = viewModelScope.launch(Dispatchers.IO) {
        keepAliveJob?.cancel()
        keepAliveJob = null
        lock.withLock { adb?.runCatching { close() }; adb = null; activeAdb = null }
        _conn.value = Conn.Off
    }

    fun forget(id: String) {
        store.forgetTv(id)
        saved.value = store.tvs()
        if (tv?.id == id) disconnect()
    }

    // ---------- helpers ----------

    /** Runs TV work off the main thread; any failure becomes a message, a dropped link goes back to Connect. */
    private fun work(block: suspend (Adb) -> Unit) = viewModelScope.launch {
        var a = adb
        val currentTv = tv
        if (a == null || !a.isConnected) {
            if (currentTv != null) {
                reconnectQuietly(currentTv)
                a = adb
            }
        }
        if (a == null || !a.isConnected) return@launch say("Belum terhubung ke TV.")
        busy.value = true
        try {
            withContext(Dispatchers.IO) { block(a) }
        } catch (e: Exception) {
            if (!a.isConnected && currentTv != null) {
                val ok = reconnectQuietly(currentTv)
                val retryAdb = adb
                if (ok && retryAdb != null && retryAdb.isConnected) {
                    try {
                        withContext(Dispatchers.IO) { block(retryAdb) }
                        return@launch
                    } catch (retryEx: Exception) {
                        say(retryEx.message ?: "Terjadi kesalahan.")
                        return@launch
                    }
                }
                _conn.value = Conn.Off
                activeAdb = null
                say("Koneksi ke TV terputus.")
            } else {
                say(e.message ?: "Terjadi kesalahan.")
            }
        } finally {
            busy.value = false
        }
    }

    private suspend fun record(change: Change) = lock.withLock {
        val id = tv?.id ?: return@withLock
        history.value = listOf(change) + history.value
        store.setHistory(id, history.value)
    }

    private suspend fun forgetChange(change: Change) = lock.withLock {
        val id = tv?.id ?: return@withLock
        history.value = history.value - change
        store.setHistory(id, history.value)
    }

    fun refreshAll() = work { a ->
        runCatching { a.sh("pm enable com.android.tv.settings; pm enable com.android.settings") }
        apps.value = readApps(a)
        loadIcons(a)
        memory.value = readMemory(a)
        tweaks.value = readTweaks(a)
        launchers.value = readLaunchers(a)
    }

    // ---------- icons ----------

    private val iconDir = File(app.filesDir, "icons").apply {
        mkdirs()
        // After an app update, retry the apps that came back without an icon last time.
        val stamp = File(this, ".version")
        val version = File(app.applicationInfo.sourceDir).lastModified().toString()
        if (stamp.takeIf { it.exists() }?.readText() != version) {
            listFiles()?.filter { it.length() == 0L }?.forEach { it.delete() }
            stamp.writeText(version)
        }
    }
    val icons = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())

    /** Fetches icons we haven't cached yet, in the background, without holding up the screen. */
    private fun loadIcons(a: Adb) = viewModelScope.launch(Dispatchers.IO) {
        // One fetch at a time, so two refreshes never push the helper over each other.
        iconLock.withLock { runCatching { fetchIcons(a) }.onFailure { android.util.Log.w("KonnectTV", "icons failed", it) } }
    }
    private val iconLock = Mutex()

    /**
     * ADB has no "get icon" command, so the TV draws them: our own APK goes to /data/local/tmp for a
     * moment and [io.konnecttv.adb.IconDump] runs from it under app_process. Nothing is installed.
     * Icons are cached per package forever; an empty file means "this app has none".
     */
    private fun fetchIcons(a: Adb) {
        val pkgs = apps.value.map { it.pkg }
        val decoded = pkgs.filter { it !in icons.value && png(it).length() > 0 }
            .mapNotNull { p -> BitmapFactory.decodeFile(png(p).path)?.let { p to it.asImageBitmap() } }
        icons.value += decoded
        // Your own apps first so the Installed list fills in fast, then the system ones in one run.
        val missing = apps.value.filter { !labelFile(it.pkg).exists() }.partition { !it.system }.toList()
            .map { group -> group.map { it.pkg } }.filter { it.isNotEmpty() }
        if (missing.isEmpty()) return
        a.push(helperJar(), ICON_HELPER)
        try {
            for (batch in missing) {
                // One "package<TAB>label<TAB>base64-png" line per app.
                val got = a.sh("CLASSPATH=$ICON_HELPER app_process /system/bin io.konnecttv.adb.IconDump ${batch.joinToString(" ")} 2>/dev/null")
                    .lines().map { it.trimEnd('\r').split('\t') }.filter { it.size == 3 }.associateBy { it[0] }
                // Nothing at all back means the helper didn't run; leave the batch to retry next time.
                if (got.isEmpty()) continue
                for (p in batch) {
                    // Only cache packages that the TV helper actually returned. A missing record
                    // is a transient failure, not proof that the app has no icon.
                    val record = got[p] ?: continue
                    val label = record[1]
                    val b64 = record[2]
                    val image = if (b64.isBlank()) ByteArray(0) else
                        runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
                    // Do not permanently cache malformed/truncated PNG data. An explicitly empty
                    // icon is valid and is represented by the label cache without a PNG.
                    if (b64.isNotBlank() && image.isEmpty()) continue
                    if (image.isNotEmpty()) png(p).writeBytes(image) else png(p).delete()
                    labelFile(p).writeText(label)
                }
                icons.value += batch.mapNotNull { p -> png(p).takeIf { it.length() > 0 }?.let { BitmapFactory.decodeFile(it.path) }?.let { p to it.asImageBitmap() } }
                apps.value = apps.value.map { it.copy(label = label(it.pkg)) }.sortedBy { it.label.lowercase() }
            }
        } finally {
            a.sh("rm -f $ICON_HELPER")
        }
    }

    private fun png(pkg: String) = File(iconDir, "$pkg.png")
    private fun labelFile(pkg: String) = File(iconDir, "$pkg.txt")

    /** The app's real name from the TV once we have it, else our best guess from the package name. */
    private fun label(pkg: String) = labelFile(pkg).takeIf { it.length() > 0 }?.readText() ?: debloat.label(pkg)

    /** Just our code, compressed: ~1 MB to send instead of the whole 7.6 MB APK with native libraries. */
    private fun helperJar(): File {
        val ctx = getApplication<Application>()
        val apk = File(ctx.applicationInfo.sourceDir)
        val jar = File(ctx.cacheDir, "icon-helper-${apk.lastModified()}.jar")
        if (!jar.exists()) {
            val tmp = File(ctx.cacheDir, "icon-helper.tmp")
            ZipOutputStream(tmp.outputStream()).use { out ->
                ZipFile(apk).use { zip ->
                    zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }.forEach { entry ->
                        out.putNextEntry(ZipEntry(entry.name))
                        zip.getInputStream(entry).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
            }
            tmp.renameTo(jar)
        }
        return jar
    }

    private fun readApps(a: Adb): List<TvApp> {
        val out = a.sh("pm list packages; echo ---; pm list packages -s; echo ---; pm list packages -d").split("---")
        fun pkgs(i: Int) = out.getOrElse(i) { "" }.lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }.toSet()
        val system = pkgs(1)
        val disabled = pkgs(2)
        return pkgs(0).map { TvApp(it, label(it), it in system, it in disabled) }.sortedBy { it.label.lowercase() }
    }

    /** Lists installed, enabled activities registered for MAIN + HOME. */
    private fun readLaunchers(a: Adb): List<TvLauncher> {
        val args = "-a android.intent.action.MAIN -c android.intent.category.HOME"
        val pattern = Regex("([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)")
        val query = listOf(
            "cmd package query-activities --brief --user 0 $args",
            "pm query-activities --brief $args",
            "cmd package query-activities --brief $args",
        ).asSequence().mapNotNull { runCatching { a.sh(it) }.getOrNull() }
            .firstOrNull { pattern.containsMatchIn(it) }.orEmpty()
        val components = pattern.findAll(query).map { it.groupValues[1] }.toMutableSet()
        // Android 6 devices may not expose query-activities; inspect HOME intent filters as a fallback.
        if (components.isEmpty()) {
            val dump = runCatching { a.sh("dumpsys package") }.getOrDefault("")
            val lines = dump.lines()
            lines.forEachIndexed { index, line ->
                if ("android.intent.category.HOME" in line && index > 0) {
                    val start = (index - 12).coerceAtLeast(0)
                    val block = lines.subList(start, index + 1).joinToString("\n")
                    if ("android.intent.action.MAIN" in block) {
                        pattern.findAll(block).lastOrNull()?.groupValues?.get(1)?.let(components::add)
                    }
                }
            }
        }
        val resolved = listOf(
            "cmd package resolve-activity --brief --user 0 $args",
            "cmd package resolve-activity --brief $args",
            "pm resolve-activity --brief $args",
        ).asSequence().mapNotNull { runCatching { a.sh(it) }.getOrNull() }
            .firstOrNull { pattern.containsMatchIn(it) }.orEmpty()
        val active = pattern.find(resolved)?.groupValues?.get(1)
        if (components.isEmpty() && active != null) components += active
        val installed = apps.value.associateBy { it.pkg }
        return components.mapNotNull { component ->
            val pkg = component.substringBefore('/')
            val app = installed[pkg] ?: return@mapNotNull null
            TvLauncher(pkg, component, app.label, app.system, component == active)
        }.distinctBy { it.component }
            .sortedWith(compareByDescending<TvLauncher> { it.isDefault }.thenBy { it.label.lowercase() })
    }

    private fun readMemory(a: Adb): Memory {

        val info = a.sh("cat /proc/meminfo").lines().associate { line ->
            line.substringBefore(':') to (line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L)
        }
        // Internal storage, where apps live: "Filesystem 1K-blocks Used Available Use% Mounted".
        val df = a.sh("df -k /data | tail -1").split(Regex("\\s+"))
        return Memory(
            info["MemTotal"] ?: 0, info["MemAvailable"] ?: info["MemFree"] ?: 0,
            df.getOrNull(1)?.toLongOrNull() ?: 0, df.getOrNull(3)?.toLongOrNull() ?: 0,
        )
    }

    private fun readTweaks(a: Adb): Tweaks {
        val v = a.sh(
            "settings get global window_animation_scale; settings get secure screensaver_enabled; " +
                "settings get system screen_off_timeout"
        ).lines()
        return Tweaks(
            animationsOff = v.getOrNull(0)?.toFloatOrNull() == 0f,
            screensaverOff = v.getOrNull(1) == "0",
            sleepMinutes = v.getOrNull(2)?.toLongOrNull()?.let { (it / 60_000).toInt() },
        )
    }


    /** Changes a setting and keeps its original value once, so undo restores what the TV had. */
    private suspend fun putSetting(a: Adb, namespace: String, key: String, value: String, label: String) {
        val target = "$namespace:$key"
        if (history.value.none { it.kind == "setting" && it.target == target }) {
            val old = a.sh("settings get $namespace $key").takeUnless { it == "null" || it.isBlank() }
            record(Change(System.currentTimeMillis(), "setting", target, label, old))
        }
        a.sh("settings put $namespace $key $value")
    }

    /** Switching a tweak back on: undo our change if we made one, otherwise set [fallback]. */
    private suspend fun restoreSetting(a: Adb, namespace: String, key: String, fallback: String) {
        val change = history.value.firstOrNull { it.kind == "setting" && it.target == "$namespace:$key" }
        if (change != null) undoOne(a, change) else a.sh("settings put $namespace $key $fallback")
    }

    // ---------- remote ----------

    fun key(code: Int) = work { it.keyevent(code) }
    fun openLauncher() = work { a ->
        a.keyevent(io.konnecttv.adb.Key.HOME)
    }
    fun type(text: String) = work { it.type(text) }

    // ---------- apps ----------

    fun launch(pkg: String) = work { a ->
        val out = a.sh("monkey -p $pkg -c android.intent.category.LEANBACK_LAUNCHER 1 2>&1")
        if ("aborted" in out) a.sh("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
    }

    fun forceStop(pkg: String) = work { it.sh("am force-stop $pkg"); say("Stopped.") }

    fun clearData(pkg: String) = work { a -> say(if (a.sh("pm clear $pkg").contains("Success")) "Data cleared." else "TV refused to clear data.") }

    fun setDisabled(app: TvApp, off: Boolean) = work { a ->
        if (off) {
            if (debloat.isProtected(app.pkg)) return@work say("${app.label} is needed by the TV and stays on.")
            disable(a, app.pkg, app.label)
        } else {
            a.sh("pm enable ${app.pkg}")
            history.value.filter { it.kind == "disable" && it.target == app.pkg }.forEach { forgetChange(it) }
        }
        apps.value = readApps(a)
        launchers.value = readLaunchers(a)
    }

    private suspend fun disable(a: Adb, pkg: String, label: String) {
        val out = a.sh("pm disable-user --user 0 $pkg")
        if ("disabled" !in out) error("Couldn't turn off $label: $out")
        record(Change(System.currentTimeMillis(), "disable", pkg, label))
    }

    fun uninstall(app: TvApp) = work { a ->
        // System apps are only ever disabled, never removed.
        if (app.system) return@work say("System apps can only be turned off.")
        say(if (a.sh("pm uninstall ${app.pkg}").contains("Success")) "${app.label} uninstalled." else "Uninstall failed.")
        apps.value = readApps(a)
        launchers.value = readLaunchers(a)
    }

    fun installApk(uri: Uri) = work { a ->
        val resolver = getApplication<Application>().contentResolver
        val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } ?: error("Can't read that file.")
        say("Installing… If the TV shows a Play Protect message, allow it on the TV.")
        val result = resolver.openInputStream(uri)!!.use { a.install(it, size) }
        say(if (result.startsWith("Success")) "Installed." else "Install failed: $result")
        apps.value = readApps(a)
        launchers.value = readLaunchers(a)
        loadIcons(a)
    }

    // ---------- detox ----------

    fun turnOff(pkgs: List<String>) = work { a ->
        var done = 0
        for (pkg in pkgs) {
            if (debloat.isProtected(pkg)) continue
            runCatching { disable(a, pkg, debloat.label(pkg)) }.onSuccess { done++ }
        }
        apps.value = readApps(a)
        launchers.value = readLaunchers(a)
        memory.value = readMemory(a)
        say("Turned off $done apps. Undo anytime from history.")
    }

    fun undo(change: Change) = work { a -> undoOne(a, change); apps.value = readApps(a); tweaks.value = readTweaks(a) }

    fun undoAll() = work { a ->
        history.value.forEach { undoOne(a, it) }
        apps.value = readApps(a)
        tweaks.value = readTweaks(a)
        launchers.value = readLaunchers(a)
        say("Everything is back the way it was.")
    }

    private suspend fun undoOne(a: Adb, change: Change) {
        when (change.kind) {
            "disable", "home" -> a.sh("pm enable ${change.target}")
            "install" -> a.sh("pm uninstall ${change.target}")
            "setting" -> {
                val (ns, key) = change.target.split(':', limit = 2)
                a.sh(if (change.old == null) "settings delete $ns $key" else "settings put $ns $key ${change.old}")
            }
        }
        forgetChange(change)
    }

    // ---------- boost ----------

    fun setAnimationsOff(off: Boolean) = work { a ->
        ANIMATION_KEYS.forEach {
            if (off) putSetting(a, "global", it, "0", "Animations off") else restoreSetting(a, "global", it, "1.0")
        }
        tweaks.value = readTweaks(a)
    }

    fun setScreensaverOff(off: Boolean) = work { a ->
        if (off) putSetting(a, "secure", "screensaver_enabled", "0", "Screensaver off")
        else restoreSetting(a, "secure", "screensaver_enabled", "1")
        tweaks.value = readTweaks(a)
    }

    fun setSleep(minutes: Int) = work { a ->
        val ms = (minutes * 60_000L).toString()
        // Android TV reads both, depending on brand and version.
        putSetting(a, "system", "screen_off_timeout", ms, "Sleep after $minutes min")
        putSetting(a, "secure", "sleep_timeout", ms, "Sleep after $minutes min")
        tweaks.value = readTweaks(a)
    }

    fun killBackground() = work { a ->
        val before = readMemory(a).freeKb
        a.sh("am kill-all; pm trim-caches 999G")
        memory.value = readMemory(a)
        say("Berhasil melegakan ${((memory.value!!.freeKb - before).coerceAtLeast(0)) / 1024} MB RAM.")
    }

    fun refreshLaunchers() = work { a ->
        apps.value = readApps(a)
        loadIcons(a)
        launchers.value = readLaunchers(a)
        if (launchers.value.isEmpty()) say("Tidak ditemukan aplikasi yang terdaftar sebagai launcher HOME.")
    }

    fun setDefaultLauncher(launcher: TvLauncher) = work { a ->
        val candidate = launchers.value.firstOrNull { it.component == launcher.component }
            ?: error("Daftar launcher sudah berubah. Pindai ulang sebelum memilih.")
        if (!a.sh("pm path ${candidate.pkg}").contains("package:")) {
            error("Aplikasi ${candidate.label} sudah tidak terpasang di TV.")
        }
        val args = "-a android.intent.action.MAIN -c android.intent.category.HOME"
        val componentPattern = Regex("([A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+)")
        fun resolveHome(): String = listOf(
            "cmd package resolve-activity --brief --user 0 $args",
            "cmd package resolve-activity --brief $args",
            "pm resolve-activity --brief $args",
        ).asSequence().mapNotNull { command -> runCatching { a.sh(command) }.getOrNull() }
            .firstOrNull { componentPattern.containsMatchIn(it) }.orEmpty()

        runCatching { a.sh("cmd role add-role-holder --user 0 android.app.role.HOME ${candidate.pkg}") }
        runCatching { a.sh("cmd package set-home-activity --user 0 ${candidate.component}") }
        var active = resolveHome()
        if (!active.contains(candidate.pkg)) {
            runCatching { a.sh("pm set-home-activity ${candidate.component}") }
            active = resolveHome()
        }
        if (!active.contains(candidate.pkg)) {
            error("TV tidak mengonfirmasi perubahan launcher. Perangkat mungkin membatasi pengaturan HOME melalui ADB.")
        }
        a.keyevent(io.konnecttv.adb.Key.HOME)
        launchers.value = readLaunchers(a)
        say("${candidate.label} berhasil dijadikan launcher utama.")
    }

    private val prefs = app.getSharedPreferences("konnecttv", 0)

    fun toggleLight() {
        io.konnecttv.ui.C.light = !io.konnecttv.ui.C.light
        prefs.edit().putBoolean("light", io.konnecttv.ui.C.light).apply()
    }

    override fun onCleared() {
        keepAliveJob?.cancel()
        adb?.runCatching { close() }
    }
}

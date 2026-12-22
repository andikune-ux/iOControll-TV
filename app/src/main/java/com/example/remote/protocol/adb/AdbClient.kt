package dev.andikuneiocontroll.remote.protocol.adb

import android.content.Context
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Implementasi koneksi ADB Wireless untuk iOControll TV.
 * Pairing port dan TLS connect port adalah dua port berbeda yang ditemukan lewat mDNS.
 * Kunci RSA + sertifikat disimpan di filesDir agar otorisasi bertahan setelah aplikasi dibuka ulang.
 */
class AdbClient(context: Context) {
    private val appContext = context.applicationContext
    private val keyFile = File(appContext.filesDir, "adb.key")
    private val certFile = File(appContext.filesDir, "adb.crt")
    private var manager = createManager()
    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var lastError: String = ""
        private set

    private fun createManager(): IoControlAdbManager {
        val pair = loadOrCreateIdentity()
        return IoControlAdbManager(pair.first, pair.second)
    }

    private fun loadOrCreateIdentity(): Pair<PrivateKey, Certificate> {
        if (keyFile.exists() && certFile.exists()) {
            return KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) to
                certFile.inputStream().use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it)
                }
        }
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = Date()
        val name = X500Name("CN=iOControllTV")
        val holder = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now.time), now,
            Date(now.time + 20L * 365 * 86_400_000), name, pair.public
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
        val certificate = JcaX509CertificateConverter().getCertificate(holder)
        keyFile.writeBytes(pair.private.encoded)
        certFile.writeBytes(certificate.encoded)
        return pair.private to certificate
    }

    suspend fun pair(host: String, pairingPort: Int, pairingCode: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (host.isBlank()) return@withContext false to "IP TV tidak boleh kosong."
            if (pairingPort !in 1..65535) return@withContext false to "Port pairing tidak valid."
            if (pairingCode.length != 6 || !pairingCode.all(Char::isDigit)) {
                return@withContext false to "Kode pairing harus 6 digit."
            }
            try {
                val ok = manager.pair(host, pairingPort, pairingCode)
                if (ok) true to "Pairing berhasil. Jalankan pemindaian ulang agar port TLS ditemukan."
                else false to "Pairing ditolak TV. Periksa kode dan coba lagi."
            } catch (e: Exception) {
                lastError = e.message ?: "Pairing gagal."
                false to lastError
            }
        }

    suspend fun connect(host: String, tlsPort: Int): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        try {
            if (tlsPort !in 1..65535) return@withContext false to "Port TLS tidak valid."
            disconnectInternal()
            manager = createManager()
            if (!manager.connect(host, tlsPort)) {
                lastError = "Koneksi ADB Wireless ditolak TV."
                return@withContext false to lastError
            }
            isConnected = true
            lastError = ""
            true to "Terhubung melalui ADB Wireless ($host:$tlsPort)."
        } catch (e: Exception) {
            disconnectInternal()
            lastError = e.message ?: "Koneksi ADB gagal."
            false to lastError
        }
    }

    suspend fun sendShell(command: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext false to "Belum terhubung ke TV."
        try {
            val output = manager.sh(command)
            true to output
        } catch (e: Exception) {
            isConnected = false
            lastError = e.message ?: "Perintah ADB gagal."
            false to lastError
        }
    }

    suspend fun ping(): Boolean = sendShell("echo iocontroll_ping").first

    suspend fun disconnect() = withContext(Dispatchers.IO) { disconnectInternal() }

    private fun disconnectInternal() {
        runCatching { manager.close() }
        isConnected = false
    }

    private class IoControlAdbManager(
        private val key: PrivateKey,
        private val cert: Certificate
    ) : AbsAdbConnectionManager() {
        init {
            setApi(30)
            setTimeout(8, TimeUnit.SECONDS)
        }
        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "iOControllTV"
        fun sh(command: String): String =
            openStream("shell:$command; echo $END").use { it.readUntil { END in it } }
                .substringBefore(END).trim()
    }

    companion object { private const val END = "__IOCONTROLL_END__" }
}

private fun AdbStream.readUntil(done: (String) -> Boolean): String {
    val input = openInputStream()
    val output = StringBuilder()
    val buffer = ByteArray(8192)
    while (!done(output.toString())) {
        val count = try { input.read(buffer) } catch (_: Exception) { -1 }
        if (count < 0) break
        if (count > 0) output.append(String(buffer, 0, count))
    }
    return output.toString()
}

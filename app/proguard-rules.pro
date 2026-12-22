# libadb menggunakan nama kelas tertentu untuk integrasi internal/JNI.
-keep class io.github.muntashirakon.** { *; }

# Pertahankan entry point Android yang dipanggil melalui refleksi oleh server Ktor.
-keep class io.ktor.server.netty.EngineMain { *; }
-keep class io.ktor.server.netty.NettyApplicationEngine { *; }

# BouncyCastle dipakai oleh jalur kriptografi ADB.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn org.slf4j.**

# Kelas berikut adalah integrasi opsional Netty/Ktor untuk JVM/server,
# bukan dependensi runtime wajib pada Android.
-dontwarn io.netty.internal.tcnative.**
-dontwarn java.lang.management.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.eclipse.jetty.npn.**
-dontwarn reactor.blockhound.**

# Conscrypt menyediakan provider TLS native untuk jalur ADB Wireless.
-keep class org.conscrypt.** { *; }

# Dipanggil melalui app_process di TV; harus dipertahankan oleh R8 seperti Aura TV Tools.
-keep class io.konnecttv.adb.IconDump { public static void main(java.lang.String[]); }

# libadb menggunakan nama kelas tertentu untuk integrasi internal/JNI.
-keep class io.github.muntashirakon.** { *; }

# Pertahankan entry point Android yang dipanggil melalui refleksi oleh server Ktor.
-keep class io.ktor.server.netty.EngineMain { *; }
-keep class io.ktor.server.netty.NettyApplicationEngine { *; }

# BouncyCastle dipakai oleh jalur kriptografi ADB; jangan keluarkan peringatan
# untuk kelas opsional yang tidak tersedia pada seluruh varian runtime.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn org.slf4j.**

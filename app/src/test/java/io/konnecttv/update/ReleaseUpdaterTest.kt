package io.konnecttv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseUpdaterTest {
    private fun asset(name: String, minSdk: Int, maxSdk: Int? = null, abis: List<String> = listOf("arm64-v8a"), packageName: String = "dev.andikuneiocontroll", cert: String = "a".repeat(64)): ReleaseAsset {
        val metadata = ApkCompatibility(packageName, 100, "V1.00.100", minSdk, maxSdk, abis, cert, "b".repeat(64))
        return ReleaseAsset(name, "https://github.com/example.apk", 100L, "b".repeat(64), metadata, "{}")
    }

    @Test
    fun androidSixSelectsOnlyApkWhoseMinimumSdkIsSupported() {
        val selected = selectCompatibleAsset(listOf(asset("android-new.apk", 24), asset("android-6.apk", 23)), 23, listOf("arm64-v8a"), "dev.andikuneiocontroll", "a".repeat(64))
        assertEquals("android-6.apk", selected?.name)
    }

    @Test
    fun newerAndroidRejectsApkWithLowerMaximumSdk() {
        val selected = selectCompatibleAsset(listOf(asset("old-os.apk", 23, 28)), 35, listOf("arm64-v8a"), "dev.andikuneiocontroll", "a".repeat(64))
        assertNull(selected)
    }

    @Test
    fun arm64DeviceDoesNotFallBackToArm32Split() {
        val selected = selectCompatibleAsset(listOf(asset("arm32.apk", 23, abis = listOf("armeabi-v7a")), asset("arm64.apk", 23, abis = listOf("arm64-v8a"))), 35, listOf("arm64-v8a", "armeabi-v7a"), "dev.andikuneiocontroll", "a".repeat(64))
        assertEquals("arm64.apk", selected?.name)
    }

    @Test
    fun rejectsWrongPackageAndSigningCertificate() {
        val wrongPackage = asset("wrong-package.apk", 23, packageName = "other.package")
        val wrongCert = asset("wrong-cert.apk", 23, cert = "c".repeat(64))
        val selected = selectCompatibleAsset(listOf(wrongPackage, wrongCert), 35, listOf("arm64-v8a"), "dev.andikuneiocontroll", "a".repeat(64))
        assertNull(selected)
    }
}
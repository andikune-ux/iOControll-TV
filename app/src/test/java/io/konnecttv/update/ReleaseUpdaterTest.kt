package io.konnecttv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseUpdaterTest {
    @Test
    fun parsesBuildNumberFromReleaseTag() {
        assertEquals(96, parseReleaseBuildNumber("vV1.00.004-build.96"))
        assertNull(parseReleaseBuildNumber("vV1.00.004"))
        assertNull(parseReleaseBuildNumber("vV1.00.004-build.x"))
    }

    @Test
    fun selectsMatchingAbiApk() {
        val assets = listOf("app-arm64-v8a-release.apk", "app-armeabi-v7a-release.apk")
        assertEquals("app-arm64-v8a-release.apk", selectReleaseAssetName(assets, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("app-armeabi-v7a-release.apk", selectReleaseAssetName(assets, listOf("armeabi-v7a")))
    }

    @Test
    fun acceptsUniversalApkWhenReleaseHasOnlyOneUnsplitApk() {
        assertEquals("app-release.apk", selectReleaseAssetName(listOf("app-release.apk"), listOf("arm64-v8a")))
    }

    @Test
    fun rejectsSplitReleaseWithoutMatchingAbi() {
        assertNull(selectReleaseAssetName(listOf("app-arm64-v8a-release.apk"), listOf("x86_64")))
    }
}

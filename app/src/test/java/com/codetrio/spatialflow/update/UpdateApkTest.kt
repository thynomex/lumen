package com.codetrio.spatialflow.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateApkTest {
    @Test
    fun prefersSupportedSplitThenUniversalAndNeverAnIncompatibleBuild() {
        val assets = mapOf(
            "app-x86_64-release.apk" to "64",
            "app-arm64-v8a-debug.apk" to "debug",
            "app-armeabi-v7a-release.apk" to "32",
            "app-universal-release.apk" to "all"
        )
        assertEquals("32", UpdateApk.select(assets, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("all", UpdateApk.select(assets, listOf("x86")))
        assertNull(UpdateApk.select(assets - "app-universal-release.apk", listOf("x86", "arm64-v8a")))
    }

    @Test
    fun onlyAcceptsTheSelectedReleaseFromTheLumenRepository() {
        val url = "https://github.com/thynomex/lumen/releases/download/v2.0.2/app-arm64-v8a-release.apk"
        val supported = listOf("arm64-v8a")
        assertTrue(UpdateApk.matchesRelease("v2.0.2", url, supported))
        assertFalse(UpdateApk.matchesRelease("v2.0.3", url, supported))
        assertFalse(UpdateApk.matchesRelease("v2.0.2", url.replace("thynomex", "other"), supported))
        assertFalse(UpdateApk.matchesRelease("v2.0.2", url, listOf("x86_64")))
    }
}

package com.lumen.audio.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleaseClientTest {
    @Test
    fun choosesCompatibleApkAndFallsBackToAnUnclassifiedApk() {
        val assets = linkedMapOf(
            "app-x86_64-release.apk" to "https://example.test/x86.apk",
            "misc-release.apk" to "https://example.test/misc.apk"
        )

        assertEquals("https://example.test/x86.apk", compatibleApk(assets, listOf("x86_64")))
        assertEquals("https://example.test/x86.apk", compatibleApk(assets, listOf("arm64-v8a")))
    }

    @Test
    fun ignoresNonApkAssetsWhenNoCompatibleAssetExists() {
        assertNull(compatibleApk(mapOf("checksums.txt" to "https://example.test/checksums.txt"), listOf("x86_64")))
    }
}

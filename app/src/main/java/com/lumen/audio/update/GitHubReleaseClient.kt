package com.lumen.audio.update

import android.os.Build
import com.lumen.audio.data.innertube.SharedHttpClients
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

class GitHubReleaseClient(private val owner: String, private val repo: String) {
    data class ReleaseInfo(val tagName: String, val changelog: String, val apkUrl: String?, val checksumUrl: String?)

    private val api = "https://api.github.com/repos/$owner/$repo/releases"
    private val web = "https://github.com/$owner/$repo/releases"
    private val abis get() = Build.SUPPORTED_ABIS.orEmpty().toList()

    val latestRelease: ReleaseInfo?
        get() {
            val json = runCatching { requestJson("$api/latest")?.asJsonObject }.getOrNull()
            if (json != null) return release(json)?.takeIf { it.apkUrl != null }
            // The public release redirect continues to work when GitHub rate-limits anonymous API reads.
            val request = Request.Builder().url("$web/latest").head().build()
            return runCatching {
                SharedHttpClients.api.newCall(request).execute().use { response ->
                    val url = response.request.url
                    val tag = url.pathSegments.lastOrNull() ?: return null
                    if (!response.isSuccessful || url.host != "github.com" || url.pathSegments.dropLast(1) != listOf(owner, repo, "releases", "tag")) return null
                    tag
                }
            }.getOrNull()?.let { tag ->
                val names = abis.flatMap { listOf("lumen-$it-release.apk", "app-$it-release.apk") } +
                    listOf("lumen-universal-release.apk", "lumen-release.apk", "app-universal-release.apk", "app-release.apk")
                names.firstNotNullOfOrNull { name ->
                    val apk = "$web/download/".toHttpUrl().newBuilder().addPathSegment(tag).addPathSegment(name).build()
                    val available = runCatching {
                        SharedHttpClients.api.newCall(Request.Builder().url(apk).head().build()).execute().use { it.isSuccessful }
                    }.getOrDefault(false)
                    if (available) ReleaseInfo(tag, "", apk.toString(), null) else null
                }
            }
        }

    fun getAllReleases(): List<ReleaseInfo> = runCatching {
        requestJson(api)?.asJsonArray?.mapNotNull { release(it.asJsonObject) }.orEmpty()
    }.getOrDefault(emptyList())

    private fun requestJson(url: String) = SharedHttpClients.api.newCall(
        Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()
    ).execute().use { response ->
        if (response.isSuccessful) response.body.charStream().use(JsonParser::parseReader) else null
    }

    private fun release(json: JsonObject): ReleaseInfo? {
        val tag = json.get("tag_name")?.asString ?: return null
        val assets = json.getAsJsonArray("assets")?.mapNotNull {
            val asset = it.asJsonObject
            val name = asset.get("name")?.asString ?: return@mapNotNull null
            val url = asset.get("browser_download_url")?.asString ?: return@mapNotNull null
            name to url
        }.orEmpty().toMap()
        return ReleaseInfo(tag, json.get("body")?.takeUnless { it.isJsonNull }?.asString.orEmpty(),
            compatibleApk(assets, abis), assets["checksum.txt"])
    }
}

internal fun compatibleApk(assets: Map<String, String>, abis: List<String>): String? {
    val apks = assets.filterKeys { it.endsWith(".apk", ignoreCase = true) }
    for (abi in abis) {
        apks["lumen-$abi-release.apk"]?.let { return it }
        apks["app-$abi-release.apk"]?.let { return it }
        apks.entries.firstOrNull { entry ->
            Regex("(?:^|[-_.])" + Regex.escape(abi) + "(?=[-.]|$)", RegexOption.IGNORE_CASE).containsMatchIn(entry.key)
        }?.let { return it.value }
    }
    return apks["lumen-universal-release.apk"]
        ?: apks["app-universal-release.apk"]
        ?: apks.entries.firstOrNull { it.key.contains("universal", ignoreCase = true) }?.value
        ?: apks["lumen-release.apk"]
        ?: apks["app-release.apk"]
        ?: apks.entries.firstOrNull()?.value
}

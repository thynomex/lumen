package com.codetrio.spatialflow.update

internal object UpdateApk {
    private val tagPattern = Regex("""[vV]?[0-9]+(?:[.][0-9]+){1,3}""")
    private val abiPattern = Regex("""(?i)(?:^|[-_.])(arm64-v8a|armeabi-v7a|x86_64|x86|universal)(?=[-_.])""")
    private val testBuild = Regex("""(?i)(?:^|[-_.])(debug|perf|unsigned|androidtest)(?=[-_.])""")

    fun select(assets: Map<String, String>, supported: List<String>): String? {
        val candidates = assets.filterKeys {
            it.endsWith(".apk", ignoreCase = true) && !testBuild.containsMatchIn(it)
        }
        for (abi in supported + "universal") {
            candidates["app-$abi-release.apk"]?.let { return it }
            candidates.entries.firstOrNull { (name, _) ->
                abiPattern.find(name)?.groupValues?.get(1).equals(abi, ignoreCase = true)
            }?.let { return it.value }
        }
        return candidates["app-release.apk"]
    }

    fun matchesRelease(tag: String, url: String, supported: List<String>): Boolean {
        if (!tagPattern.matches(tag)) return false
        val name = url.substringAfterLast('/')
        return name.matches(Regex("""[a-zA-Z0-9_.-]+[.]apk""")) &&
            url == "https://github.com/thynomex/lumen/releases/download/$tag/$name" &&
            select(mapOf(name to url), supported) != null
    }
}

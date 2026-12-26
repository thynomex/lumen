package com.lumen.audio.data.sourcepool

import java.net.URI
import java.util.Locale

/** Shared across signed URLs for a host, using elapsed time so clock changes do not extend a ban. */
internal class PlaybackHostCooldown(private val elapsedMs: () -> Long) {
    private val deadlines = object : LinkedHashMap<String, Long>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 64
    }

    private fun key(url: String): String = runCatching {
        val uri = URI(url)
        if (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) {
            uri.host?.trimEnd('.')?.lowercase(Locale.ROOT)
        } else null
    }.getOrNull() ?: url

    @Synchronized fun reject(url: String) {
        deadlines[key(url)] = elapsedMs() + 15 * 60_000L
    }

    @Synchronized fun usable(url: String): Boolean {
        val host = key(url)
        val until = deadlines[host] ?: return true
        if (elapsedMs() < until) return false
        deadlines.remove(host)
        return true
    }
}

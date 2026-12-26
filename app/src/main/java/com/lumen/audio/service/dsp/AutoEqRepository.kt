package com.lumen.audio.service.dsp

import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlin.math.ln
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8

/** Parameter data adapted from SpatialFlow 1.8.4 by Shubham Karande, Apache 2.0.
 * The local catalog stores only model names, form factors and filter parameters.
 * Online measurements and filter text come from jaakkopasanen/AutoEq.
 */
internal data class AutoEqEntry(val name: String, val category: String, val path: String = "", val preset: CustomEqPreset? = null)
internal data class AutoEqIndex(val entries: List<AutoEqEntry>, val stale: Boolean = false)
internal data class AutoEqResponse(val status: Int, val body: String, val etag: String? = null)

/** All IO entry points are called from Dispatchers.IO. A stale valid index survives failed refreshes. */
internal class AutoEqRepository(
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val request: (String, String?) -> AutoEqResponse = { url, etag -> fetch(url, etag) }
) {
    fun index(offline: Boolean): AutoEqIndex = synchronized(lock) {
        val cache = File(directory, "index.txt")
        val saved = if (cache.length() in 1L..MAX_INDEX.toLong()) try { cache.readText() } catch (_: IOException) { null } else null
        val previous = saved?.let { parseIndex(it.substringAfter('\n', "")) }.orEmpty()
        val fresh = clock() - cache.lastModified() in 0 until TTL
        if (offline || (fresh && previous.isNotEmpty())) return@synchronized AutoEqIndex(previous, !fresh && previous.isNotEmpty())
        val etag = saved?.substringBefore('\n')?.takeIf { previous.isNotEmpty() && it.isNotBlank() && it.length < 512 }
        try {
            val response = request(BASE + "INDEX.md", etag)
            if (response.status == 304 && previous.isNotEmpty()) {
                cache.setLastModified(clock())
                return@synchronized AutoEqIndex(previous)
            }
            if (response.status == 200 && response.body.length <= MAX_INDEX) {
                val entries = parseIndex(response.body)
                if (entries.isNotEmpty()) {
                    val validator = response.etag.orEmpty().substringBefore('\n').trim().take(511)
                    persist(cache, validator + "\n" + response.body)
                    return@synchronized AutoEqIndex(entries)
                }
            }
        } catch (_: IOException) { /* Keep the last usable catalog. */ }
        AutoEqIndex(previous, previous.isNotEmpty())
    }

    fun profile(entry: AutoEqEntry, offline: Boolean): CustomEqPreset? {
        entry.preset?.let { return it }
        val segments = entry.path.split('/')
        if (segments.any { !validSegment(it) }) return null
        val url = BASE.toHttpUrl().newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            addPathSegment(segments.last() + " ParametricEQ.txt")
        }.build().toString()
        val key = url.encodeUtf8().sha256().hex()
        val file = File(directory, key + ".txt")
        if (file.length() in 1L..MAX_TEXT.toLong()) {
            try { parseText(file.readText(), entry.name)?.let { return it } } catch (_: IOException) { }
        }
        if (offline) return null
        val response = request(url, null)
        if (response.status != 200) return null
        val preset = parseText(response.body, entry.name) ?: return null
        persist(file, response.body)
        return preset
    }

    private fun persist(file: File, data: String) {
        try {
            directory.mkdirs()
            val temporary = File.createTempFile("eq-", ".tmp", directory)
            try {
                temporary.writeText(data)
                if (temporary.renameTo(file)) file.setLastModified(clock())
            } finally { temporary.delete() }
        } catch (_: IOException) { /* A full cache must not stop the current selection. */ }
    }

    companion object {
        private val lock = Any()
        private const val BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
        const val TTL = 24L * 60 * 60 * 1000
        const val MAX_TEXT = 256 * 1024
        private const val MAX_INDEX = 8 * 1024 * 1024
        private val client by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() }
        private fun fetch(url: String, etag: String?): AutoEqResponse {
            val req = Request.Builder().url(url).apply { if (etag != null) header("If-None-Match", etag) }.build()
            return client.newCall(req).execute().use { response ->
                if (response.code != 200) return@use AutoEqResponse(response.code, "")
                val source = response.body?.source() ?: throw IOException("Missing AutoEQ data")
                val limit = if (url.endsWith("INDEX.md")) MAX_INDEX else MAX_TEXT
                if (source.request(limit.toLong() + 1)) throw IOException("AutoEQ data too large")
                AutoEqResponse(200, source.readUtf8(), response.header("ETag"))
            }
        }

        private val link = Regex("""\[([^]]+)]\((?:\./)?([^)]*)\)""")
        private fun validSegment(s: String) = s.isNotBlank() && s != "." && s != ".." &&
            s.none { it.isISOControl() || it == '/' || it == '\\' || it == ':' }

        fun parseIndex(text: String): List<AutoEqEntry> = text.lineSequence().mapNotNull { line ->
            val match = link.find(line) ?: return@mapNotNull null
            val name = match.groupValues[1].trim()
            val parts = try {
                match.groupValues[2].trimEnd('/').split('/').map { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
            } catch (_: IllegalArgumentException) { return@mapNotNull null }
            if (name.isEmpty() || parts.size < 3 || parts.any { !validSegment(it) }) return@mapNotNull null
            val category = when (parts[parts.lastIndex - 1].lowercase()) {
                "over-ear" -> "Over-Ear"
                "in-ear" -> "In-Ear"
                "earbud", "earbuds" -> "Earbuds"
                else -> "Other"
            }
            AutoEqEntry(name, category, parts.joinToString("/"))
        }.distinctBy { it.path }.toList()

        private data class Band(val type: EqFilter, val hz: Float, val db: Float, val q: Float)
        private fun filter(code: String): EqFilter? = when (code.uppercase()) {
            "PK" -> EqFilter.PEAK
            "LS", "LSC" -> EqFilter.LOW_SHELF
            "HS", "HSC" -> EqFilter.HIGH_SHELF
            else -> null
        }

        private fun preset(name: String, preamp: Float?, bands: List<Band>): CustomEqPreset? {
            if (bands.size !in 1..DspBands.COUNT || bands.any {
                    it.hz !in 20f..20000f || it.db !in -24f..24f || it.q !in 0.1f..20f
                } || preamp != null && preamp !in -24f..24f) return null
            val trim = (preamp ?: -bands.maxOf { it.db }.coerceAtLeast(0f)).coerceIn(-12f, 12f)
            val bank = DspBands(bands.map { it.db }.toFloatArray(), bands.map { it.q }.toFloatArray(),
                EqMode.PARAMETRIC, bands.map { it.hz }.toFloatArray(), bands.map { it.type })
            return CustomEqPreset.from(name.trim().ifEmpty { "Imported EQ" }, DspConfig(true, trim, bank))
        }

        fun bundled(json: String): List<AutoEqEntry> = try {
            JsonParser.parseString(json).asJsonArray.mapNotNull { element ->
                try {
                    val profile = element.asJsonObject
                    val name = profile.get("name").asString
                    val bands = profile.getAsJsonArray("bands").map {
                        val band = it.asJsonObject
                        Band(filter(band.get("type").asString) ?: return@mapNotNull null, band.get("freq").asFloat,
                            band.get("gain").asFloat, band.get("q").asFloat)
                    }
                    val preset = preset(name, profile.get("preampDb").asFloat, bands) ?: return@mapNotNull null
                    AutoEqEntry(name, profile.get("formFactor").asString, preset = preset)
                } catch (_: RuntimeException) { null }
            }
        } catch (_: RuntimeException) { emptyList() }

        private val preampLine = Regex("""Preamp:\s*([+-]?[0-9.]+)\s*dB""", RegexOption.IGNORE_CASE)
        private val bandLine = Regex("""Filter\s+\d+:\s*ON\s+(PK|LSC?|HSC?)\s+Fc\s+([0-9.]+)\s*Hz\s+Gain\s+([+-]?[0-9.]+)\s*dB(?:\s+Q\s+([0-9.]+))?""", RegexOption.IGNORE_CASE)
        private val disabledLine = Regex("""Filter\s+\d+:\s*OFF(?:\s+.*)?""", RegexOption.IGNORE_CASE)
        private val space = Regex("""\s+""")

        fun parseText(text: String, name: String): CustomEqPreset? {
            if (text.length > MAX_TEXT) return null
            var preamp: Float? = null
            val bands = mutableListOf<Band>()
            var graphic: String? = null
            for (raw in text.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty() || disabledLine.matches(line)) continue
                if (line.startsWith("GraphicEQ:", true)) {
                    if (graphic != null) return null
                    graphic = line.substringAfter(':')
                } else if (preampLine.matches(line)) {
                    if (preamp != null) return null
                    preamp = preampLine.matchEntire(line)!!.groupValues[1].toFloatOrNull() ?: return null
                    if (preamp !in -24f..24f) return null
                } else {
                    val values = bandLine.matchEntire(line)?.groupValues ?: return null
                    if (bands.size == DspBands.COUNT) return null
                    bands += Band(filter(values[1]) ?: return null, values[2].toFloatOrNull() ?: return null,
                        values[3].toFloatOrNull() ?: return null, values[4].ifEmpty { "0.707" }.toFloatOrNull() ?: return null)
                }
            }
            if (graphic == null) return preset(name, preamp, bands)
            if (bands.isNotEmpty()) return null
            val points = graphic.trim().trimEnd(';').split(';').map {
                val pair = it.trim().split(space)
                if (pair.size != 2) return null
                val hz = pair[0].toFloatOrNull() ?: return null
                val db = pair[1].toFloatOrNull() ?: return null
                if (hz !in 1f..96000f || db !in -24f..24f) return null
                hz to db
            }
            if (points.size < 2 || points.zipWithNext().any { it.first.first >= it.second.first }) return null
            val target = DspBands(mode = EqMode.GRAPHIC_20)
            val gains = FloatArray(target.size) { i ->
                val hz = target.frequency(i)
                val right = points.indexOfFirst { it.first >= hz }
                if (right < 0) points.last().second else if (right == 0) points.first().second else {
                    val (f0, g0) = points[right - 1]
                    val (f1, g1) = points[right]
                    g0 + (g1 - g0) * ln(hz / f0) / ln(f1 / f0)
                }
            }
            val trim = (preamp ?: -gains.maxOrNull()!!.coerceAtLeast(0f)).coerceIn(-12f, 12f)
            return CustomEqPreset.from(name.trim().ifEmpty { "Imported EQ" }, DspConfig(true, trim,
                DspBands(gains, FloatArray(target.size) { 2f }, EqMode.GRAPHIC_20)))
        }
    }
}

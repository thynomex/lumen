package com.lumen.audio.util

/** Compiled once, shared by publication and the one-time legacy download migration. */
internal object DownloadFileNames {
    private val titlePatterns = listOf(
        "(?i)\\[official music video\\]", "(?i)\\(official music video\\)",
        "(?i)\\[official video\\]", "(?i)\\(official video\\)",
        "(?i)\\[lyrics\\]", "(?i)\\(lyrics\\)",
        "(?i)\\[lyric video\\]", "(?i)\\(lyric video\\)",
        "(?i)\\[official audio\\]", "(?i)\\(official audio\\)",
        "(?i)official music video", "(?i)official video", "(?i)lyric video",
        "(?i)\\[video\\]", "(?i)\\(video\\)",
        "(?i)\\[official release\\]", "(?i)\\(official release\\)"
    ).map(::Regex)
    private val albumPatterns = listOf(
        "(?i)\\s*\\((slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\)",
        "(?i)\\s*\\[(slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\]"
    ).map(::Regex)
    private val whitespace = Regex("\\s+")
    private val topic = Regex("(?i)\\s*-\\s*Topic\\s*$")
    private val oldUnsafeFilename = Regex("[^a-zA-Z0-9._\\s()\\[\\]-]")
    private val invalidFilenameCharacters = Regex("""[/\\:*?"<>|\p{Cntrl}]""")
    private val videoSuffix = Regex(""" \[([A-Za-z0-9_-]+)]\.(m4a|webm|ogg|opus|aac|mp3|flac)$""", RegexOption.IGNORE_CASE)
    private val extensions = listOf("m4a", "webm", "ogg", "opus", "aac", "mp3", "flac")

    fun cleanTitle(title: String): String = titlePatterns.fold(title) { clean, pattern -> clean.replace(pattern, "") }
        .trim().replace(whitespace, " ").removeSuffix("-").removeSuffix("/").trim()

    fun cleanArtist(artist: String): String = artist.replace(topic, "").trim().replace(whitespace, " ")

    fun cleanAlbum(title: String): String = albumPatterns.fold(cleanTitle(title)) { clean, pattern -> clean.replace(pattern, "") }
        .trim().replace(whitespace, " ")

    @JvmStatic
    fun storageName(filename: String): String {
        val safe = filename.replace(invalidFilenameCharacters, "_")
        val bytes = safe.toByteArray()
        if (bytes.size <= 255) return safe
        val extension = "." + safe.substringAfterLast('.', "")
        val idSuffix = videoSuffix.find(safe)?.value?.takeIf { it.toByteArray().size < 255 } ?: extension
        val separator = safe.removeSuffix(idSuffix).lastIndexOf(" - ")
        val ending = if (separator > 0) safe.substring(separator).takeIf { it.toByteArray().size < 255 } ?: idSuffix else idSuffix
        var end = (255 - ending.toByteArray().size).coerceAtLeast(0)
        // Keep full characters, the artist credit and the ID used for offline lookup.
        while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8) + ending
    }

    fun legacyNames(title: String, artist: String, videoId: String): List<String> {
        val base = "${cleanTitle(title)} - ${cleanArtist(artist)}"
        return (extensions.map { "$base [$videoId].$it" } + extensions.map { "$base.$it" })
            .flatMap { listOf(storageName(it), it.replace(oldUnsafeFilename, "_"), it) }.distinct()
    }

    fun videoId(filename: String): String? = videoSuffix.find(filename)?.groupValues?.get(1)
    fun isAudio(filename: String): Boolean = filename.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in extensions
}

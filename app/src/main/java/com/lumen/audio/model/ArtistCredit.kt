package com.lumen.audio.model

import java.util.Locale

object ArtistCredit {
    private val placeholders = setOf("", "<unknown>", "unknown", "unknown artist", "<unknown artist>", "n/a", "null", "external source")

    @JvmStatic
    fun known(value: String?): String? = value?.trim()?.takeUnless { it.lowercase(Locale.ROOT) in placeholders }

    @JvmStatic
    fun display(value: String?): String = known(value) ?: "Unknown Artist"

    fun canNavigate(id: String?, name: String?): Boolean = !id.isNullOrBlank() || known(name) != null
}

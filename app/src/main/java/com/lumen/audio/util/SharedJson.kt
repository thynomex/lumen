package com.lumen.audio.util

import com.google.gson.Gson

/**
 * Process-wide thread-safe [Gson] instance so hot caches and repositories share a single
 * TypeAdapter reflection cache instead of instantiating duplicate engines.
 */
object SharedJson {
    @JvmField
    val gson: Gson = Gson()
}

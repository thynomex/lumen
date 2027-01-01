package com.codetrio.spatialflow.data.backup

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.JsonObject

// Validate even on a clean install, where there is no existing value to infer a type from.
private fun settingType(key: String): Class<*>? = when (key) {
    "artwork_display_style", "audio_quality", "auto_backup_freq", "canvas_provider_order",
    "crossfade_mode", "crossmix_length", "crossmix_mode", "crossmix_style",
    "crossmix_tempo_match", "disconnect_action", "download_audio_format",
    "download_audio_quality", "download_folder", "haptic_audio_mode", "hidden_folders",
    "lg_shader_style", "library_paths", "mini_player_theme", "nav_bar_blur_option",
    "nav_style", "player_theme", "seekbar_style", "theme_mode", "transport_effect",
    "yt_cookies", "yt_page_id" -> String::class.javaObjectType
    "all_in_one_liquid_glass", "amoled_black", "audio_focus", "auto_backup_enabled",
    "auto_download_favorites", "automix_enabled", "autoplay_enabled", "crossfade_enabled",
    "crossfade_gapless", "crossmix_always_mix", "crossmix_stunts", "dac_connection_banner",
    "dark_mode", "data_saver", "dismissed_restore_prompt", "dynamic_album_theme",
    "dynamic_nav_style", "force_high_refresh_rate", "force_opus", "haptic_battery_saver",
    "haptic_favorite", "haptic_pause_background", "haptic_play_pause", "haptic_punch_boost",
    "haptic_queue", "haptic_slider_ticks", "haptic_ui_feedback", "haptics_enabled",
    "has_restored_backup", "hide_nav_labels", "ignore_short_audio", "lg_chromatic_aberration",
    "lg_depth_effect", "lg_ios27_material_face", "lg_vibrancy", "navigation_blur",
    "offline_lyrics", "offline_only_mode", "pause_history", "resume_on_connect",
    "show_animated_art", "slide_nav_on_scroll", "tab_switch_blur",
    "volume_normalization_enabled", "wifi_only_download" -> Boolean::class.javaObjectType
    "animation_speed", "crossfade_duration", "crossmix_start_latency",
    "ignore_short_audio_duration", "lg_backdrop_scale", "lg_blur_radius_dp",
    "lg_border_opacity", "lg_brightness", "lg_contrast", "lg_dispersion", "lg_fps_limit",
    "lg_ios27_body_shade", "lg_ios27_edge_absorption", "lg_ios27_frost_opacity",
    "lg_ios27_frost_radius", "lg_ios27_refractive_index", "lg_ios27_rim_light",
    "lg_ios27_rim_shade", "lg_ios27_thickness", "lg_refraction_amount_dp",
    "lg_refraction_height_dp", "lg_saturation", "lg_surface_opacity", "target_lufs",
    "vibration_strength" -> Float::class.javaObjectType
    "image_cache_max_size", "smart_preload_depth", "song_cache_max_size" -> Int::class.javaObjectType
    "lg_throttle_ms" -> Long::class.javaObjectType
    else -> null
}

internal fun JsonObject.addBackupSettings(prefs: SharedPreferences) {
    val settings = JsonObject()
    val types = JsonObject()
    for ((key, value) in prefs.all) {
        when (value) {
            is Boolean -> settings.addProperty(key, value)
            is String -> settings.addProperty(key, value)
            is Number -> {
                settings.addProperty(key, value)
                if (value is Long) types.addProperty(key, "long")
                if (value is Float) types.addProperty(key, "float")
            }
        }
    }
    add("settings", settings)
    add("number_types", types)
}

internal fun JsonObject.decodeSettings(current: Map<String, *>): Map<String, Any> {
    val types = getAsJsonObject("number_types")
    return getAsJsonObject("settings").entrySet().associate { (key, element) ->
        require(element.isJsonPrimitive) { "Invalid setting $key" }
        val value = element.asJsonPrimitive
        val expected = settingType(key) ?: current[key]?.javaClass
        val decoded: Any = when {
            value.isBoolean -> value.asBoolean
            value.isString -> value.asString
            else -> {
                val hint = types?.get(key)?.asString
                require(hint == null || hint == "long" || hint == "float") { "Invalid number type for $key" }
                val number = value.asString
                when {
                    expected == Float::class.javaObjectType || hint == "float" -> value.asFloat
                    expected == Long::class.javaObjectType || hint == "long" -> number.toLong()
                    else -> number.toIntOrNull() ?: number.toLongOrNull() ?: number.toFloat()
                }
            }
        }
        require(expected == null || expected.isInstance(decoded)) { "Wrong type for setting $key" }
        require(decoded !is Float || decoded.isFinite()) { "Invalid number for $key" }
        key to decoded
    }
}

internal fun SharedPreferences.writeSettings(values: Map<String, Any?>): Boolean {
    val editor = edit()
    for ((key, value) in values) {
        when (value) {
            null -> editor.remove(key)
            is Boolean -> editor.putBoolean(key, value)
            is String -> editor.putString(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Int -> editor.putInt(key, value)
            else -> error("Unsupported setting $key")
        }
    }
    return editor.commit()
}

internal fun SharedPreferences.restoreBackupSettings(backup: JsonObject) {
    check(writeSettings(backup.decodeSettings(all)))
}

// Repair values written by the old importer before startup code reads them.
internal fun SharedPreferences.repairRestoredNumbers() {
    if (!getBoolean("has_restored_backup", false)) return
    val values = all
    edit {
        for ((key, value) in values) {
            if (value !is Int) continue
            when {
                key == "lg_throttle_ms" -> putLong(key, value.toLong())
                settingType(key) == Float::class.javaObjectType -> putFloat(key, value.toFloat())
            }
        }
    }
}

package com.lumen.audio.util

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.LumenApplication
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class PortDefaultsTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LumenApplication

    @Test fun explicitSettingsSurviveBothSeedAndRestart() {
        val name = "defaults-test-" + UUID.randomUUID()
        val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            prefs.edit().putBoolean("auto_backup_enabled", false).putString("download_audio_format", "OPUS")
                .putFloat("target_lufs", -16f).putBoolean("force_high_refresh_rate", false).apply()
            app.applyPortDefaults(prefs)
            assertFalse(prefs.getBoolean("auto_backup_enabled", true))
            assertEquals("OPUS", prefs.getString("download_audio_format", null))
            assertEquals(-16f, prefs.getFloat("target_lufs", 0f), 0f)
            assertFalse(prefs.getBoolean("force_high_refresh_rate", true))
            assertEquals("always_immersive", prefs.getString("artwork_display_style", null))
            assertFalse(prefs.getBoolean("dolby_atmos_enabled", true))
            assertEquals("WEEKLY", prefs.getString("auto_backup_freq", null))
            prefs.edit().remove("download_audio_quality").apply()
            app.applyPortDefaults(prefs)
            assertFalse(prefs.contains("download_audio_quality"))
            assertFalse(AutoBackupManager.portableSetting("lumen_defaults_184"))
        } finally { app.deleteSharedPreferences(name) }
    }
}

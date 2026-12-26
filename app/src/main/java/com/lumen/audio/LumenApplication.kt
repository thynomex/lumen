package com.lumen.audio

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.NewPipeStreamExtractor
import com.lumen.audio.data.innertube.InnerTubeBase
import com.lumen.audio.data.innertube.InnerTubeXResolver
import com.lumen.audio.data.innertube.YtmRegionManager
import com.lumen.audio.data.innertube.potoken.PoTokenGenerator
import com.lumen.audio.data.innertube.potoken.PoTokenWebView
import com.lumen.audio.data.cache.CacheAutoTrimWorker
import com.lumen.audio.data.lyrics.providers.UnifiedLyricsAccess
import com.lumen.audio.data.sourcepool.SourcePoolAccounts
import com.lumen.audio.data.sourcepool.SourcePoolRefreshWorker
import com.lumen.audio.service.cast.CastManager
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class LumenApplication : Application(), ImageLoaderFactory, Configuration.Provider {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var postFrameStartupStarted = false

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(Log.INFO)
            .build()

    companion object {
        lateinit var instance: LumenApplication
            private set
    }


    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(com.lumen.audio.util.LocalArtworkKeyer())
                add(com.lumen.audio.util.LocalArtworkFetcher.Factory())
            }
            .okHttpClient { SharedHttpClients.images }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25) // Dedicated high-speed memory cache (25% of available application heap)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                val maxMb = getSharedPreferences("AppSettings", MODE_PRIVATE).getInt("image_cache_max_size", 128)
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(if (maxMb > 0) maxMb.toLong() * 1024 * 1024 else Long.MAX_VALUE)
                    .build()
            }
            .crossfade(false)
            .allowHardware(true) // Offload rendering directly to GPU hardware buffers for zero UI thread lag
            .allowRgb565(true) // Halve bitmap memory for opaque thumbnails; hero views opt into ARGB_8888 explicitly
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    private val backupChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == null || key == "auto_backup_enabled" || key == "auto_backup_freq") scheduleBackup(prefs)
    }

    private fun scheduleBackup(prefs: android.content.SharedPreferences) {
        com.lumen.audio.util.AutoBackupWorker.reconcile(this, prefs.getBoolean("auto_backup_enabled", false),
            prefs.getString("auto_backup_freq", "WEEKLY").orEmpty())
    }

    internal fun applyPortDefaults(prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean("lumen_defaults_184", false)) return
        prefs.edit().apply {
            if (!prefs.contains("volume_normalization_enabled")) putBoolean("volume_normalization_enabled", true)
            if (!prefs.contains("target_lufs")) putFloat("target_lufs", -11f)
            if (!prefs.contains("download_audio_format")) putString("download_audio_format", "FLAC")
            if (!prefs.contains("download_audio_quality")) putString("download_audio_quality", "High")
            if (!prefs.contains("auto_backup_enabled")) putBoolean("auto_backup_enabled", true)
            if (!prefs.contains("auto_backup_freq")) putString("auto_backup_freq", "WEEKLY")
            if (!prefs.contains("force_high_refresh_rate")) {
                val display = getSystemService(android.hardware.display.DisplayManager::class.java)
                    ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                if (display?.supportedModes?.any { it.refreshRate > 60.5f } == true) putBoolean("force_high_refresh_rate", true)
            }
            if (!prefs.contains("dolby_atmos_enabled")) putBoolean("dolby_atmos_enabled", false)
            if (!prefs.contains("artwork_display_style")) putString("artwork_display_style", "always_immersive")
            putBoolean("lumen_defaults_184", true)
        }.apply()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val settings = getSharedPreferences("AppSettings", MODE_PRIVATE)
        applyPortDefaults(settings)
        settings.registerOnSharedPreferenceChangeListener(backupChanges)
        com.lumen.audio.util.CrashHandler.init(this)
        CastManager.initializeApp(this)
        com.lumen.audio.data.innertube.AccountManager.configure(this)
        
        // Bind preferences without initializing network clients or the extractor.
        InnerTubeClient.initialize(this)
        NewPipeStreamExtractor.configure(this)
        val poTokenGenerator = PoTokenGenerator(
            createMinter = { PoTokenWebView.getNewPoTokenGenerator(this@LumenApplication) }
        )
        YtmRegionManager.init(this)
        InnerTubeBase.init(this, poTokenGenerator.asTokenProvider())
        startupScope.launch {
            InnerTubeBase.sessionGeneration.collect { InnerTubeXResolver.onSessionChanged() }
        }
        com.lumen.audio.util.SongDownloader.initialize(this)

        // Initialize global theme mode
        val prefs = getSharedPreferences("AppSettings", MODE_PRIVATE)
        val isDarkMode = prefs.getBoolean("dark_mode", true)
        AppCompatDelegate.setDefaultNightMode(
            if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        // Restore YouTube Music cookies before the initial Home feed runs (InnerTubeClient.cookie
        // skips eager cache clearing on initial null -> savedCookie transition).
        prefs.getString("yt_cookies", null)?.let { InnerTubeClient.cookie = it }

        // Coil and FFmpeg initialize on the first image request or actual conversion.
        // Disk-backed migrations and provider refreshes start after MainActivity's first frame.
    }

    /** Defers Keystore, package-manager and account work until the first UI frame is visible. */
    fun onFirstFrameDrawn() {
        synchronized(this) {
            if (postFrameStartupStarted) return
            postFrameStartupStarted = true
        }
        startupScope.launch {
            val prefs = getSharedPreferences("AppSettings", MODE_PRIVATE)
            UnifiedLyricsAccess.migrate(this@LumenApplication)
            CacheAutoTrimWorker.schedulePeriodicTrim(this@LumenApplication)
            SourcePoolRefreshWorker.schedulePeriodicRefresh(this@LumenApplication)
            scheduleBackup(prefs)
            if (prefs.getBoolean("smart_trim_on_startup", true)) {
                CacheAutoTrimWorker.trimNow(this@LumenApplication)
            }
            if (!prefs.getBoolean("offline_only_mode", false)) {
                SourcePoolAccounts.refresh(this@LumenApplication)
            }
        }
    }
}

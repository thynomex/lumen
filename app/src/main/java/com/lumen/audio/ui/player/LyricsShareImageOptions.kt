// Adapted for Lumen from SpatialFlow v1.8.4 by Shubham Karande, copyright 2026, Apache-2.0.
// Modified for Lumen playback, lyric timing and sharing. See LICENSE and NOTICE.
package com.lumen.audio.ui.player

enum class LyricsShareFormat(val displayName: String) {
    IMAGE("Image"),
    VIDEO("Video")
}

enum class LyricsVideoQuality(val label: String, val shortSide: Int) {
    FHD_1080P("1080p", 1080),
    UHD_4K("4K", 2160)
}

enum class LyricsShareAspectRatio(val displayName: String, val width: Int, val height: Int, val ratioAspect: Float) {
    SQUARE_1_1("1:1 Square", 1080, 1080, 1.0f),
    PORTRAIT_4_5("4:5 Portrait", 1024, 1280, 0.8f),
    STORY_9_16("9:16 Story", 1080, 1920, 0.5625f)
}

enum class LyricsShareTheme(val displayName: String) {
    FLUID("Fluid Theme"),
    STATIC("Static Theme")
}

data class LyricsShareImageOptions(
    val format: LyricsShareFormat = LyricsShareFormat.IMAGE,
    val videoQuality: LyricsVideoQuality = LyricsVideoQuality.FHD_1080P,
    val aspectRatio: LyricsShareAspectRatio = LyricsShareAspectRatio.SQUARE_1_1,
    val theme: LyricsShareTheme = LyricsShareTheme.FLUID,
    val fontKey: String = "google_sans_flex",
    val blurRadius: Float = 24f,
    val backgroundDim: Float = 1.0f,
    val showArtwork: Boolean = true,
    val seasonalThemeId: String = "none",
    val greetingText: String = "",
    val videoBlur: Float = 0f,
    val videoBrightness: Float = 0.64f,
)

/** Use Media3 presentation timestamps directly so frame rounding never accumulates. */
internal object LyricsExportTiming {
    const val FPS = 60

    fun frameCount(durationMs: Long): Long =
        ((durationMs.coerceAtLeast(0L) * FPS + 999L) / 1_000L).coerceAtLeast(1L)

    fun positionMs(clipStartMs: Long, presentationTimeUs: Long): Long =
        clipStartMs + presentationTimeUs.coerceAtLeast(0L) / 1_000L
}

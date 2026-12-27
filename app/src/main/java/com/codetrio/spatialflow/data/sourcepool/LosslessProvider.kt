package com.codetrio.spatialflow.data.sourcepool

import androidx.annotation.DrawableRes
import com.codetrio.spatialflow.R

/**
 * Supported lossless & high-fidelity audio stream providers in SpatialFlow.
 */
enum class LosslessProvider(
    val id: String,
    val displayName: String,
    val description: String,
    val qualityTag: String,
    @DrawableRes val logoDrawableRes: Int
) {
    MONOCHROME(
        id = "monochrome",
        displayName = "Monochrome",
        description = "Hi-Fi & Studio Lossless FLAC via Monochrome",
        qualityTag = "Up to 24-bit / 192kHz FLAC",
        logoDrawableRes = R.drawable.ic_monochrome
    ),
    DEEZER(
        id = "deezer",
        displayName = "Deezer",
        description = "Lossless CD FLAC via Deezer catalog",
        qualityTag = "16-bit 44.1kHz FLAC",
        logoDrawableRes = R.drawable.ic_deezer
    ),
    TIDAL(
        id = "tidal",
        displayName = "Tidal",
        description = "Hi-Fi & Lossless FLAC via Tidal source pool",
        qualityTag = "Hi-Fi / Master FLAC",
        logoDrawableRes = R.drawable.ic_tidal
    ),
    QOBUZ(
        id = "qobuz",
        displayName = "Qobuz",
        description = "Studio FLAC via Source Pool catalog search",
        qualityTag = "Up to 24-bit 192kHz FLAC",
        logoDrawableRes = R.drawable.ic_qobuz
    ),
    SAAVN(
        id = "saavn",
        displayName = "JioSaavn",
        description = "Direct 320 kbps high-fidelity stream via JioSaavn CDN",
        qualityTag = "320 kbps AAC Hi-Fi",
        logoDrawableRes = R.drawable.ic_music_note
    ),
    YOUTUBE(
        id = "youtube",
        displayName = "YouTube Music",
        description = "Native InnerTube direct stream (Opus / AAC)",
        qualityTag = "Standard Audio (256k / 160k)",
        logoDrawableRes = R.drawable.ic_youtube_music
    );

    companion object {
        private fun fromId(id: String): LosslessProvider? {
            return when (id.trim().lowercase()) {
                "monochrome", "mono", "monochrome.tf" -> MONOCHROME
                "deezer" -> DEEZER
                "tidal" -> TIDAL
                "qobuz" -> QOBUZ
                "saavn", "jiosaavn" -> SAAVN
                "youtube", "ytm", "innertube" -> YOUTUBE
                else -> null
            }
        }

        val DEFAULT_PRIORITY_ORDER: List<LosslessProvider> =
            listOf(MONOCHROME, QOBUZ, TIDAL, DEEZER, SAAVN)

        // Older backups can contain providers that are no longer available.
        internal fun priorityOrder(saved: String?, disabled: Set<String> = emptySet()): List<LosslessProvider> {
            val known = saved.orEmpty().split(',').mapNotNull(::fromId)
            return (known + DEFAULT_PRIORITY_ORDER).distinct().filterNot { it.id in disabled }
        }
    }
}

package com.lumen.audio.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import coil.request.ImageRequest
import com.lumen.audio.model.SongItem

/**
 * Downsizes remote CDN URLs (whether passed as [String] or [Uri]) to the smallest crisp bucket
 * for [maxSizePx], leaving local artwork models and non-CDN sources untouched.
 */
internal fun sizeArtworkModel(model: Any?, maxSizePx: Int): Any? {
    if (model == null || maxSizePx <= 0) return model
    return when (model) {
        is String -> SongItem.sizedThumbnailUrl(model, maxSizePx)
        is Uri -> {
            val scheme = model.scheme
            if (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)) {
                val raw = model.toString()
                val resized = SongItem.sizedThumbnailUrl(raw, maxSizePx)
                if (resized === raw) model else resized.toUri()
            } else {
                model
            }
        }
        else -> model
    }
}

internal fun buildArtworkRequest(
    context: Context,
    model: Any?,
    sizePx: Int,
    crossfade: Boolean = false,
    allowRgb565: Boolean = true,
    allowHardware: Boolean = true
): ImageRequest {
    val appContext = context.applicationContext ?: context
    val sizedModel = sizeArtworkModel(model, sizePx)
    return ImageRequest.Builder(appContext)
        .data(sizedModel)
        .apply {
            if (sizePx > 0) size(sizePx)
        }
        .allowHardware(allowHardware)
        .allowRgb565(allowRgb565)
        .crossfade(crossfade)
        .build()
}

/**
 * Shared memoized Coil [ImageRequest] builder for list rows, grid cards, avatars and headers.
 * Keeps `crossfade = false` and `allowRgb565 = true` by default to prevent scroll jank and
 * halve bitmap memory for opaque thumbnails.
 */
@Composable
internal fun rememberArtworkRequest(
    model: Any?,
    sizePx: Int,
    cacheKey: Any? = model,
    crossfade: Boolean = false,
    allowRgb565: Boolean = true
): ImageRequest {
    val appContext = LocalContext.current.applicationContext
    return remember(appContext, cacheKey, sizePx, crossfade, allowRgb565) {
        buildArtworkRequest(
            context = appContext,
            model = model,
            sizePx = sizePx,
            crossfade = crossfade,
            allowRgb565 = allowRgb565
        )
    }
}

package com.lumen.audio.util

import com.lumen.audio.model.ArtistCredit

internal data class LocalTrackMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0
) {
    /** Resolve each field independently. A partial ID3 tag can coexist with a useful MediaStore row. */
    fun withFallback(other: LocalTrackMetadata) = LocalTrackMetadata(
        knownTitle(title) ?: knownTitle(other.title),
        ArtistCredit.known(artist) ?: ArtistCredit.known(other.artist),
        knownAlbum(album) ?: knownAlbum(other.album),
        durationMs.takeIf { it > 0 } ?: other.durationMs.coerceAtLeast(0)
    )

    companion object {
        private val separator = Regex("""\s+[-–—]\s+""")
        private val videoSuffix = Regex("""\s+\[([A-Za-z0-9_-]+)]$""")
        private val extension = Regex("""\.[A-Za-z0-9]{1,10}$""")

        @JvmStatic
        fun knownTitle(value: String?): String? = value?.trim()?.takeUnless {
            it.isEmpty() || it.equals("<unknown>", true) || it.equals("Unknown Title", true)
        }

        /**
         * Detects Android/Samsung Stagefright UTF-8 corruption where 4-byte non-BMP characters
         * (emoji, Mathematical Bold, CJK ext.) are decoded into four ASCII '?' bytes each.
         */
        @JvmStatic
        fun looksQuestionMarkCorrupted(value: String?): Boolean =
            value != null && "????" in value

        private fun knownAlbum(value: String?): String? = value?.trim()?.takeUnless {
            it.isEmpty() || it.equals("<unknown>", true) || it.equals("Unknown Album", true)
        }

        fun resolve(
            embedded: LocalTrackMetadata, stored: LocalTrackMetadata,
            path: String?, displayName: String?, lumenDownload: Boolean = false
        ): LocalTrackMetadata {
            val metadata = embedded.withFallback(stored)
            val indexedWithoutTags = knownTitle(embedded.title) == null && ArtistCredit.known(stored.artist) == null
            if (metadata.title != null && metadata.artist != null && !indexedWithoutTags) return metadata
            val filename = fromFileName(path, displayName, lumenDownload)
            val name = displayName ?: path?.replace('\\', '/')?.substringAfterLast('/')
            // MediaStore can synthesize TITLE from the entire filename when it cannot read any tags.
            if (indexedWithoutTags && name != null && filename.title != null &&
                (metadata.title.equals(name, true) || metadata.title.equals(name.replace(extension, ""), true))) {
                return metadata.copy(title = filename.title).withFallback(filename)
            }
            return metadata.withFallback(filename)
        }

        fun forPublication(supplied: LocalTrackMetadata?, path: String, embedded: () -> LocalTrackMetadata): LocalTrackMetadata {
            val fields = supplied?.withFallback(LocalTrackMetadata())
            if (fields?.title != null && fields.artist != null) return fields
            return (fields ?: LocalTrackMetadata())
                .withFallback(embedded())
                .withFallback(fromFileName(path, lumenDownload = true))
        }

        fun fromFileName(path: String?, displayName: String? = null, lumenDownload: Boolean = false): LocalTrackMetadata {
            val localPath = path?.takeUnless { "://" in it && !it.startsWith("file://", true) }
                ?.replace('\\', '/')
            val name = displayName?.takeIf { it.isNotBlank() } ?: localPath?.substringAfterLast('/')
                ?: return LocalTrackMetadata()
            val stem = name.trim().replace(extension, "")
            val directory = localPath?.substringBeforeLast('/', "")
            val ownedFolder = directory?.split('/')?.any {
                it.equals("Lumen", true) || it.equals("SpatialFlow", true)
            } == true
            val suffix = videoSuffix.find(stem)?.takeIf {
                lumenDownload || ownedFolder || it.groupValues[1].length == 11
            }
            val base = suffix?.let { stem.substring(0, it.range.first) } ?: stem
            val titleFirst = lumenDownload || ownedFolder || (directory.isNullOrEmpty() && suffix != null)
            val split = if (titleFirst) separator.findAll(base).lastOrNull() else separator.find(base)
            if (split == null) return LocalTrackMetadata(title = knownTitle(base))
            val first = base.substring(0, split.range.first).trim()
            val second = base.substring(split.range.last + 1).trim()
            return if (titleFirst) LocalTrackMetadata(knownTitle(first), ArtistCredit.known(second))
            else LocalTrackMetadata(knownTitle(second), ArtistCredit.known(first))
        }

        fun tagEdits(originalTitle: String?, originalArtist: String?, title: String?, artist: String?) =
            LocalTrackMetadata(
                knownTitle(title)?.takeIf { it != knownTitle(originalTitle) },
                ArtistCredit.known(artist)?.takeIf { it != ArtistCredit.known(originalArtist) }
            )
    }
}

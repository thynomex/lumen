package com.lumen.audio.util

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import java.io.File
import java.util.UUID

internal object LocalSongResolver {
    // MainActivity also accepts external intents. Only our popup supplies trusted resolved metadata.
    private val handoffKey = "com.lumen.audio.external." + UUID.randomUUID()

    @WorkerThread
    fun resolve(context: Context, uri: Uri, displayName: String? = null, lumenDownload: Boolean = false): SongItem {
        val direct = if (uri.scheme == "content") query(context, uri) else null
        val path = when {
            uri.scheme == "file" -> uri.path
            uri.authority == MediaStore.AUTHORITY -> direct?.path
            else -> null
        }
        val indexed = when {
            uri.authority == MediaStore.AUTHORITY -> direct
            path != null -> query(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, path)
            else -> documentMediaUri(context, uri)?.let { query(context, it) }
        }
        val filePath = path ?: indexed?.path
        val name = displayName ?: direct?.displayName ?: indexed?.displayName ?: uri.lastPathSegment?.takeIf { '.' in it }
        val stored = (indexed?.metadata ?: LocalTrackMetadata()).withFallback(direct?.metadata ?: LocalTrackMetadata())
        val metadata = LocalTrackMetadata.resolve(readEmbedded(context, uri, name), stored,
            filePath ?: indexed?.relativePath ?: direct?.relativePath, name, lumenDownload)
        return song(uri, filePath, metadata, indexed?.id)
    }

    @WorkerThread
    fun libraryMetadata(context: Context, uri: Uri, title: String?, artist: String?, path: String?, displayName: String?): LocalTrackMetadata {
        val knownTitle = LocalTrackMetadata.knownTitle(title)
        val knownArtist = ArtistCredit.known(artist)
        val usableTitle = knownTitle?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted)
        val usableArtist = knownArtist?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted)
        if (usableTitle != null && usableArtist != null) {
            return LocalTrackMetadata(usableTitle, usableArtist)
        }
        val embedded = readEmbedded(context, uri, displayName)
        return LocalTrackMetadata.resolve(embedded, LocalTrackMetadata(knownTitle, knownArtist), path, displayName)
    }

    @WorkerThread
    private fun readEmbedded(context: Context, uri: Uri, displayName: String? = null): LocalTrackMetadata {
        val retriever = MediaMetadataRetriever()
        val hint = (displayName ?: uri.lastPathSegment).orEmpty()
        var mp3 = hint.endsWith(".mp3", ignoreCase = true)
        var oggOrFlac = hint.endsWith(".opus", ignoreCase = true) ||
            hint.endsWith(".ogg", ignoreCase = true) ||
            hint.endsWith(".oga", ignoreCase = true) ||
            hint.endsWith(".flac", ignoreCase = true)
        val native = try {
            retriever.setDataSource(context, uri)
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            mp3 = mp3 || mime == "audio/mpeg"
            oggOrFlac = oggOrFlac || mime == "audio/ogg" || mime == "audio/opus" ||
                mime == "audio/flac" || mime == "application/ogg"
            LocalTrackMetadata(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            )
        } catch (_: Exception) {
            LocalTrackMetadata()
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        val hasCorruption = LocalTrackMetadata.looksQuestionMarkCorrupted(native.title) ||
            LocalTrackMetadata.looksQuestionMarkCorrupted(native.artist) ||
            LocalTrackMetadata.looksQuestionMarkCorrupted(native.album)
        if (oggOrFlac) {
            val missingCore = LocalTrackMetadata.knownTitle(native.title) == null || ArtistCredit.known(native.artist) == null
            if (hasCorruption || missingCore) {
                val direct = try {
                    context.contentResolver.openInputStream(uri)?.use(OggOpusTags::read)
                } catch (_: Exception) { null }
                if (direct != null) {
                    val sanitizedNative = LocalTrackMetadata(
                        native.title?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted),
                        native.artist?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted),
                        native.album?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted),
                        native.durationMs
                    )
                    return direct.withFallback(sanitizedNative).withFallback(native)
                }
            }
            return native
        }
        val credit = ArtistCredit.known(native.artist)
        if (!mp3 || (!hasCorruption && credit != null && credit.all { it.code < 128 })) return native
        return try {
            context.contentResolver.openInputStream(uri)?.use(Id3TrackMetadata::read)?.withFallback(native) ?: native
        } catch (_: Exception) { native }
    }

    @WorkerThread
    @JvmStatic
    fun publicationMetadata(context: Context, file: File, supplied: LocalTrackMetadata?): LocalTrackMetadata =
        LocalTrackMetadata.forPublication(supplied, file.path) { readEmbedded(context, Uri.fromFile(file)) }

    fun putHandoff(intent: Intent, track: SongItem) {
        intent.putExtra(handoffKey, Bundle().apply {
            putString("uri", track.contentUri.toString())
            putLong("id", track.id)
            putString("path", track.path)
            putString("title", track.title)
            putString("artist", ArtistCredit.known(track.artist))
            putString("album", track.albumName)
            putLong("duration", track.duration)
        })
    }

    /** On process restart the recipient can still resolve the granted URI directly. */
    fun fromHandoff(intent: Intent, uri: Uri): SongItem? {
        val values = intent.getBundleExtra(handoffKey) ?: return null
        if (values.getString("uri") != uri.toString()) return null
        return song(uri, values.getString("path"), LocalTrackMetadata(
            values.getString("title"), values.getString("artist"), values.getString("album"), values.getLong("duration")
        ), values.getLong("id"))
    }

    private fun song(uri: Uri, path: String?, metadata: LocalTrackMetadata, knownId: Long?): SongItem {
        val mediaId = knownId ?: uri.lastPathSegment?.toLongOrNull()?.takeIf { uri.authority == MediaStore.AUTHORITY }
        val id = mediaId ?: (UUID.nameUUIDFromBytes(uri.toString().toByteArray()).mostSignificantBits or Long.MIN_VALUE)
        // The complete constructor keeps a content-provider ID or URL out of filename parsing.
        return SongItem(id, LocalTrackMetadata.knownTitle(metadata.title) ?: "Unknown Title",
            ArtistCredit.known(metadata.artist).orEmpty(), -1L, path, metadata.durationMs, 0L, path
        ).apply { contentUri = uri; albumName = metadata.album }
    }

    private data class MediaRow(val id: Long?, val metadata: LocalTrackMetadata, val displayName: String?, val path: String?, val relativePath: String?)

    private val MEDIASTORE_PROJECTION = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.DURATION,
        OpenableColumns.DISPLAY_NAME,
        MediaStore.Audio.Media.DATA,
        MediaStore.MediaColumns.RELATIVE_PATH
    )

    private fun query(context: Context, uri: Uri, filePath: String? = null): MediaRow? {
        fun read(projection: Array<String>?): MediaRow? = try {
            val selection = filePath?.let { MediaStore.Audio.Media.DATA + " = ?" }
            context.contentResolver.query(uri, projection, selection, filePath?.let { arrayOf(it) }, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                fun field(name: String) = cursor.getColumnIndex(name).takeIf { it >= 0 }?.let(cursor::getString)?.takeIf { it.isNotBlank() }
                MediaRow(
                    field(MediaStore.MediaColumns._ID)?.toLongOrNull(),
                    LocalTrackMetadata(field(MediaStore.Audio.Media.TITLE), field(MediaStore.Audio.Media.ARTIST),
                        field(MediaStore.Audio.Media.ALBUM), field(MediaStore.Audio.Media.DURATION)?.toLongOrNull() ?: 0),
                    field(OpenableColumns.DISPLAY_NAME), field(MediaStore.Audio.Media.DATA), field(MediaStore.MediaColumns.RELATIVE_PATH)
                )
            }
        } catch (_: Exception) { null }
        if (uri.authority == MediaStore.AUTHORITY) {
            read(MEDIASTORE_PROJECTION)?.let { return it }
        }
        // Some document providers only accept an explicit OpenableColumns projection.
        return read(null) ?: if (filePath == null) read(arrayOf(OpenableColumns.DISPLAY_NAME)) else null
    }

    private fun documentMediaUri(context: Context, uri: Uri): Uri? {
        if (uri.scheme != "content" || !DocumentsContract.isDocumentUri(context, uri)) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try { MediaStore.getMediaUri(context, uri)?.let { return it } } catch (_: Exception) {}
        }
        if (uri.authority != "com.android.providers.media.documents") return null
        val documentId = DocumentsContract.getDocumentId(uri)
        if (!documentId.startsWith("audio:")) return null
        return documentId.removePrefix("audio:").toLongOrNull()?.let {
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it)
        }
    }
}

package com.lumen.audio.util

import android.graphics.BitmapFactory
import android.os.Looper
import androidx.annotation.WorkerThread
import okio.ByteString.Companion.toByteString
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.AndroidArtwork
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** Downloaded Ogg files contain Opus, which jaudiotagger 3.0.1 cannot read or tag. */
object LocalAudioTagWriter {
    @WorkerThread
    fun write(
        file: File, title: String?, artist: String?, album: String? = null,
        artworkBytes: ByteArray? = null, artworkMimeType: String = "image/jpeg", lyrics: String? = null
    ) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Audio tags must be written off the main thread" }
        updateTags(file, LocalTrackMetadata(title, artist, album), artworkBytes, artworkMimeType, lyrics)
    }

    internal fun updateTags(
        file: File, metadata: LocalTrackMetadata, artworkBytes: ByteArray? = null,
        artworkMimeType: String = "image/jpeg", lyrics: String? = null
    ) {
        val (title, artist, album) = metadata.withFallback(LocalTrackMetadata())
        if (title == null && artist == null && album == null && artworkBytes == null && lyrics == null) return
        if (OggOpusTags.isOpus(file)) {
            val fields = linkedMapOf<String, String>()
            title?.let { fields["TITLE"] = it }
            artist?.let { fields["ARTIST"] = it }
            album?.let { fields["ALBUM"] = it }
            lyrics?.let { fields["LYRICS"] = it }
            artworkBytes?.let { fields["METADATA_BLOCK_PICTURE"] = pictureBlock(it, artworkMimeType).toByteString().base64() }
            OggOpusTags.write(file, fields)
            return
        }
        val audio = AudioFileIO.read(file)
        val tag = audio.tagOrCreateAndSetDefault
        title?.let { tag.setField(FieldKey.TITLE, it) }
        artist?.let { tag.setField(FieldKey.ARTIST, it) }
        album?.let { tag.setField(FieldKey.ALBUM, it) }
        lyrics?.let { tag.setField(FieldKey.LYRICS, it) }
        artworkBytes?.let {
            tag.deleteArtworkField()
            tag.setField(BitmapArtwork().apply { binaryData = it; mimeType = artworkMimeType; pictureType = 3 })
        }
        audio.commit()
    }

    /** The library's StandardArtwork uses desktop ImageIO, absent on Android. */
    private class BitmapArtwork : AndroidArtwork() {
        override fun setImageFromData(): Boolean {
            val bytes = binaryData ?: return false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            width = bounds.outWidth
            height = bounds.outHeight
            return true
        }
    }

    private fun pictureBlock(bytes: ByteArray, mime: String): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid artwork image" }
        return ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(3)
                val mimeBytes = mime.toByteArray(Charsets.UTF_8)
                data.writeInt(mimeBytes.size); data.write(mimeBytes); data.writeInt(0)
                data.writeInt(bounds.outWidth); data.writeInt(bounds.outHeight); data.writeInt(24); data.writeInt(0)
                data.writeInt(bytes.size); data.write(bytes)
            }
        }.toByteArray()
    }
}

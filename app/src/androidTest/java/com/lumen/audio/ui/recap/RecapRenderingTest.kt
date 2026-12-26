package com.lumen.audio.ui.recap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.data.db.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecapRenderingTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(): RecapCanvas {
        val cover = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val stats = RecapAggregates(
            HistoryTotals(3, 180000),
            listOf(HistorySongCount("song", "An exceptionally long song title for layout coverage", "Artist", "art", 3)),
            listOf(HistoryArtistCount("Artist", 3, "art", 180000)),
            21, 1, mapOf("song" to 180000L), 1,
            listOf(HistoryAlbumCount("album", "Record", "Artist", 3, 180000L, "art")), 1
        )
        return RecapCanvas(stats, "2026", mapOf("art" to cover), Color.DKGRAY)
    }

    @Test fun everySceneDrawsWithoutControlsOrMissingArtworkCrashes() {
        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            for (story in listOf(fixture(), RecapCanvas(RecapAggregates(), "2026", emptyMap(), Color.GRAY))) {
                for (scene in RecapScene.entries) {
                    bitmap.eraseColor(Color.TRANSPARENT)
                    story.draw(canvas, scene.startMs + scene.lengthMs / 2)
                    assertEquals(255, Color.alpha(bitmap.getPixel(540, 960)))
                    assertEquals(1, canvas.saveCount)
                }
            }
        } finally { bitmap.recycle() }
    }

    @Test fun galleryExportsEveryImageAndACompleteSilentVideo() = runBlocking {
        val resolver = app.contentResolver
        val prefix = "RecapTest" + java.util.UUID.randomUUID().toString()
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        fun owned(collection: Uri): Set<Uri> {
            val result = mutableSetOf<Uri>()
            resolver.query(collection, arrayOf("_id"), "_display_name LIKE ?", arrayOf(prefix + "%"), null)?.use { cursor ->
                while (cursor.moveToNext()) result += android.content.ContentUris.withAppendedId(collection,cursor.getLong(0))
            }
            return result
        }
        val initial = owned(images) + owned(videos)
        // Keep tests isolated from existing images and remove only the new fixture outputs.
        val created = mutableSetOf<Uri>()
        try {
            val source = fixture()
            RecapMediaExporter.export(app,source,false,prefix) { }
            val pngs = owned(images) - initial
            created.addAll(pngs)
            assertEquals(13,pngs.size)
            for (uri in pngs) {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it,null,bounds) }
                assertEquals(1080,bounds.outWidth)
                assertEquals(1920,bounds.outHeight)
                assertEquals("image/png",bounds.outMimeType)
            }
            RecapMediaExporter.export(app,source,true,prefix) { }
            val video = (owned(videos) - initial).single()
            created.add(video)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(app,video,null)
                assertEquals(1,extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals("video/avc",format.getString(MediaFormat.KEY_MIME))
                assertEquals(1080,format.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(1920,format.getInteger(MediaFormat.KEY_HEIGHT))
                extractor.selectTrack(0)
                var frames = 0
                var maxUs = 0L
                while (extractor.sampleTime >= 0L) {
                    frames++
                    maxUs = maxOf(maxUs,extractor.sampleTime)
                    if (!extractor.advance()) break
                }
                assertEquals(3330,frames)
                assertEquals(55_483_333.0,maxUs.toDouble(),100.0)
            } finally { extractor.release() }
        } finally {
            created.addAll((owned(images) + owned(videos)) - initial)
            created.forEach { resolver.delete(it,null,null) }
        }
    }
}

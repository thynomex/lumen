package com.lumen.audio.util

import android.content.Intent
import android.content.ContentValues
import android.net.Uri
import android.os.Parcel
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalSongResolverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val directory = File(context.cacheDir, "artist-test-" + UUID.randomUUID())

    @Before fun setup() { assertTrue(directory.mkdir()) }
    @After fun cleanup() { directory.deleteRecursively() }

    @Test fun directPopupAndDownloadsUseEmbeddedCreditsAndFullPlayerKeepsThemAcrossParceling() {
        val file = fixture("red.mp3", "Filename - Wrong Artist [zRi_8QbTLpA].mp3")
        LocalAudioTagWriter.write(file, "Act I - Finale", "Björk feat. MØ", "Real album")
        val uri = contentUri(file)
        val popup = LocalSongResolver.resolve(context, uri)
        val download = LocalSongResolver.resolve(context, uri, file.name, lumenDownload = true)
        val incompleteLibraryRow = LocalSongResolver.libraryMetadata(context, uri, "Indexed title", " unknown ARTIST ", null, file.name)
        assertEquals("Björk feat. MØ", incompleteLibraryRow.artist)
        assertEquals("Act I - Finale", incompleteLibraryRow.title)
        assertEquals(popup.title, download.title)
        assertEquals(popup.artist, download.artist)
        assertEquals("Act I - Finale", popup.title)
        assertEquals("Björk feat. MØ", popup.artist)
        assertTrue(popup.duration > 0L)

        val outgoing = Intent(Intent.ACTION_VIEW, uri)
        LocalSongResolver.putHandoff(outgoing, popup)
        val parcel = Parcel.obtain()
        val incoming = try {
            outgoing.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Intent.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
        val fullPlayer = requireNotNull(LocalSongResolver.fromHandoff(incoming, uri))
        assertEquals(popup.id, fullPlayer.id)
        assertEquals(popup.contentUri, fullPlayer.contentUri)
        assertEquals(popup.title, fullPlayer.title)
        assertEquals(popup.artist, fullPlayer.artist)
        assertEquals("Real album", fullPlayer.albumName)
        assertEquals(popup.duration, fullPlayer.duration)
        assertNull(LocalSongResolver.fromHandoff(incoming, Uri.fromFile(file)))
        assertNull(LocalSongResolver.fromHandoff(Intent(Intent.ACTION_VIEW, uri), uri))
    }

    @Test fun externalDocumentAndDownloadsRenderTheirOwnFilenameConventionWhenTagsAreAbsent() {
        val external = File(directory, "A-Ha - Song.aiff").apply { writeText("unreadable tags") }
        val managed = File(directory, "Offline song - A-Ha.ogg").apply { writeText("unreadable tags") }
        val direct = LocalSongResolver.resolve(context, contentUri(external))
        val download = LocalSongResolver.resolve(context, contentUri(managed), managed.name, lumenDownload = true)
        assertEquals("Song", direct.title)
        assertEquals("A-Ha", direct.artist)
        assertEquals("Offline song", download.title)
        assertEquals("A-Ha", download.artist)
        assertNotEquals(direct.id, download.id)
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    fun mediaStoreRowSuppliesStructuredFieldsWhenTheFileHasNoReadableTags() {
        val name = "Wrong title - Wrong credit [" + UUID.randomUUID() + "].mp3"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Lumen/Songs")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
            put(MediaStore.Audio.Media.TITLE, "Indexed song")
            put(MediaStore.Audio.Media.ARTIST, "Indexed artist")
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values))
        try {
            val song = LocalSongResolver.resolve(context, uri, name, lumenDownload = true)
            assertEquals("Indexed song", song.title)
            assertEquals("Indexed artist", song.artist)
            assertEquals(uri.lastPathSegment!!.toLong(), song.id)
            // Pending rows can only be opened by their item URI. Exercise the file alias after publication.
            instrumentation.context.assets.open("artwork/red.mp3").use { input ->
                requireNotNull(resolver.openOutputStream(uri)).use(input::copyTo)
            }
            val published = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            assertEquals(1, resolver.update(uri, published, null, null))
            val fileUri = Uri.fromFile(File(requireNotNull(LocalSongResolver.resolve(context, uri).path)))
            assertEquals(song.id, LocalSongResolver.resolve(context, fileUri).id)
        } finally { resolver.delete(uri, null, null) }
    }

    @Test fun artworkOnlyUpdatesLeaveExistingMp3AndOpusCreditsIntact() {
        val png = instrumentation.context.assets.open("artwork/blue.png").use { it.readBytes() }
        for (name in listOf("red.mp3", "untagged.ogg")) {
            val file = fixture(name, name)
            LocalAudioTagWriter.write(file, "Tagged title", "Artist feat. Guest")
            val edits = LocalTrackMetadata.tagEdits("Unknown Title", " Unknown Artist ", "", " <UNKNOWN> ")
            LocalAudioTagWriter.write(file, edits.title, edits.artist, artworkBytes = png, artworkMimeType = "image/png")
            if (name.endsWith(".ogg")) {
                val contents = String(file.readBytes(), Charsets.UTF_8)
                assertTrue("ARTIST=Artist feat. Guest" in contents)
                assertTrue("TITLE=Tagged title" in contents)
            } else {
                val tag = AudioFileIO.read(file).tag
                assertEquals("Artist feat. Guest", tag.getFirst(FieldKey.ARTIST))
                assertEquals("Tagged title", tag.getFirst(FieldKey.TITLE))
            }
        }
    }

    private fun fixture(asset: String, filename: String) = File(directory, filename).also { file ->
        instrumentation.context.assets.open("artwork/$asset").use { input -> file.outputStream().use(input::copyTo) }
    }

    private fun contentUri(file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
}

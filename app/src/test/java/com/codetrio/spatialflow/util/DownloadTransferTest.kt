package com.codetrio.spatialflow.util

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class DownloadTransferTest {
    @get:Rule val folder = TemporaryFolder()

    private val transfer = DownloadTransfer()
    private val file by lazy { folder.newFile() }
    private val url = "https://audio.googlevideo.com/videoplayback?itag=251&clen=6"

    private class Response(
        url: String,
        val body: ByteArray,
        val range: String? = null,
        val size: Long = body.size.toLong()
    ) : HttpURLConnection(URL(url)) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = if (range == null) HTTP_OK else HTTP_PARTIAL
        override fun getHeaderField(name: String?) = if (name == "Content-Range") range else null
        override fun getContentLengthLong() = size
        override fun getInputStream() = body.inputStream()
    }

    private fun download(first: Response, vararg rest: Response): List<Int> = runBlocking {
        val progress = mutableListOf<Int>()
        val remaining = rest.iterator()
        transfer.download(file, first, { remaining.next() }, mapOf("Origin" to "https://example.org")) {
            progress.add(it)
        }
        progress
    }

    @Test fun firstRequestIsBoundedAndProgressUsesTheFullLengthFromContentRange() {
        val media = "https://audio.googlevideo.com/play?c=ANDROID_VR"
        val bytes = ByteArray(524_288) { it.toByte() }
        val first = Response(media, bytes, "bytes 0-524287/524291")
        val last = Response(media, byteArrayOf(1, 2, 3), "bytes 524288-524290/524291")
        val progress = download(first, last)
        assertEquals("bytes=0-524287", first.getRequestProperty("Range"))
        assertEquals("bytes=524288-524290", last.getRequestProperty("Range"))
        assertEquals("https://example.org", last.getRequestProperty("Origin"))
        assertEquals(listOf(99, 100), progress.takeLast(2))
        assertArrayEquals(bytes + last.body, file.readBytes())
    }

    @Test fun aRenewedUrlResumesTheSameRenditionAndRejectsInconsistentResponses() {
        val prefix = Response(url, byteArrayOf(1, 2, 3), "bytes 0-5/6", size = 6)
        assertThrows(IOException::class.java) { download(prefix) }
        assertEquals("bytes=0-5", prefix.getRequestProperty("Range"))
        val renewed = "$url&expire=1234"
        for (bad in listOf(
            Response(renewed, byteArrayOf(1, 2, 3), "bytes 0-2/6"),
            Response(renewed, byteArrayOf(4, 5, 6), "bytes 3-5/7"),
            Response(renewed, byteArrayOf(4, 5), "bytes 3-5/6"),
            Response(renewed, byteArrayOf(4, 5, 6))
        )) {
            assertThrows(IOException::class.java) { download(bad) }
            assertEquals("bytes=3-5", bad.getRequestProperty("Range"))
            assertArrayEquals(prefix.body, file.readBytes())
        }
        val resumed = Response(renewed, byteArrayOf(4, 5, 6), "bytes 3-5/6")
        assertEquals(listOf(100), download(resumed))
        assertArrayEquals(prefix.body + resumed.body, file.readBytes())
    }

    @Test fun anIgnoredRangeReplacesThePartialFileAndOtherHostsUsePlainRequests() {
        val full = Response(url, byteArrayOf(1, 2, 3, 4, 5, 6))
        download(Response(url, byteArrayOf(1, 2), "bytes 0-1/6"), full)
        assertEquals("bytes=2-5", full.getRequestProperty("Range"))
        assertArrayEquals(full.body, file.readBytes())
        val other = Response("https://googlevideo.com.example.org/song", byteArrayOf(7, 8))
        download(other)
        assertNull(other.getRequestProperty("Range"))
        assertArrayEquals(other.body, file.readBytes())
    }
}

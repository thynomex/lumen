package com.lumen.audio.data.innertube

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.EOFException

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class ContinuousStreamTest {
    private class MemorySource(private val available: Int) : DataSource {
        val opens = mutableListOf<DataSpec>()
        var closes = 0
        private var left = 0
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun getUri(): Uri? = opens.lastOrNull()?.uri
        override fun open(dataSpec: DataSpec): Long {
            opens += dataSpec
            left = if (dataSpec.length < 0) available else minOf(available, dataSpec.length.toInt())
            return dataSpec.length
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (left == 0) return C.RESULT_END_OF_INPUT
            val count = minOf(left, length)
            left -= count
            return count
        }
        override fun close() { closes++ }
    }

    @Test fun directReadsKeepOffsetsLengthsAndHeadersWithoutProbes() {
        for (length in listOf(-1L, 8L)) {
            val upstream = MemorySource(8)
            val source = ChunkedRangeDataSource(upstream, 2L)
            val request = DataSpec.Builder().setUri("https://mirror.example/audio.flac")
                .setPosition(24L).setLength(length).setHttpRequestHeaders(mapOf("Accept" to "audio/flac")).build()
            try {
                assertEquals(length, source.open(request))
                assertEquals(8, source.read(ByteArray(8), 0, 8))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(8), 0, 8))
                val spec = upstream.opens.single()
                assertEquals(24L, spec.position)
                assertEquals(length, spec.length)
                assertEquals("audio/flac", spec.httpRequestHeaders["Accept"])
            } finally { source.close() }
            assertEquals(1, upstream.closes)
        }
    }

    @Test fun truncatedDirectSourceReportsFailureInsteadOfCachingAShortFile() {
        val upstream = MemorySource(4)
        val source = ChunkedRangeDataSource(upstream, 2L)
        var failed = false
        try {
            source.open(DataSpec.Builder().setUri("https://mirror.example/audio.flac").setLength(8L).build())
            assertEquals(4, source.read(ByteArray(8), 0, 8))
            try { source.read(ByteArray(8), 0, 8) } catch (_: EOFException) { failed = true }
            assertTrue(failed)
            assertEquals(1, upstream.opens.size)
        } finally { source.close() }
    }

    @Test fun googleVideoRequestsRetainTheirBoundedOffsets() {
        val upstream = MemorySource(10)
        val source = ChunkedRangeDataSource(upstream, 3L)
        try {
            source.open(DataSpec.Builder().setUri("https://example.googlevideo.com/test?clen=10")
                .setPosition(2L).setLength(7L).build())
            val bytes = ByteArray(10)
            while (source.read(bytes, 0, 10) != C.RESULT_END_OF_INPUT) { }
            assertEquals(listOf(2L, 5L, 8L), upstream.opens.map { it.position })
            assertEquals(listOf(3L, 3L, 1L), upstream.opens.map { it.length })
        } finally { source.close() }
    }
}

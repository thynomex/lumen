package com.lumen.audio.util

import com.lumen.audio.model.ArtistCredit
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lossless OpusTags updates and direct UTF-8 comment reading for Ogg/Opus, Ogg/Vorbis, and FLAC. */
internal object OggOpusTags {
    private const val MAX_COMMENTS = 16 * 1024 * 1024
    private val opusHead = "OpusHead".toByteArray(Charsets.US_ASCII)
    private val opusTags = "OpusTags".toByteArray(Charsets.US_ASCII)
    private val vorbisId = byteArrayOf(1) + "vorbis".toByteArray(Charsets.US_ASCII)
    private val vorbisComment = byteArrayOf(3) + "vorbis".toByteArray(Charsets.US_ASCII)

    /**
     * Reads UTF-8 TITLE, ARTIST, and ALBUM tags directly from Ogg (Opus/Vorbis) or FLAC headers.
     * Bypasses Android Stagefright's Ogg metadata parser, which corrupts 4-byte UTF-8 into '?'.
     */
    fun read(input: InputStream): LocalTrackMetadata? = try {
        val stream = DataInputStream(input.buffered())
        val magic = ByteArray(4)
        stream.readFully(magic)
        when {
            magic[0] == 'O'.code.toByte() && magic[1] == 'g'.code.toByte() &&
                magic[2] == 'g'.code.toByte() && magic[3] == 'S'.code.toByte() -> readOggMetadata(stream)
            magic[0] == 'f'.code.toByte() && magic[1] == 'L'.code.toByte() &&
                magic[2] == 'a'.code.toByte() && magic[3] == 'C'.code.toByte() -> readFlacMetadata(stream)
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    private fun readOggMetadata(stream: DataInputStream): LocalTrackMetadata? {
        val packet = ByteArrayOutputStream(4096)
        val header = ByteArray(23)
        val lacing = ByteArray(255)
        val segment = ByteArray(255)
        val magic = ByteArray(4)
        var consumed = 4
        while (consumed < MAX_COMMENTS) {
            stream.readFully(header)
            val segmentCount = header[22].toInt() and 255
            stream.readFully(lacing, 0, segmentCount)
            consumed += 23 + segmentCount
            for (i in 0 until segmentCount) {
                val length = lacing[i].toInt() and 255
                consumed += length
                if (consumed > MAX_COMMENTS) return null
                if (length > 0) {
                    stream.readFully(segment, 0, length)
                    packet.write(segment, 0, length)
                }
                if (length < 255) {
                    val bytes = packet.toByteArray()
                    packet.reset()
                    val offset = when {
                        bytes.startsWith(opusTags) -> 8
                        bytes.startsWith(vorbisComment) -> 7
                        else -> -1
                    }
                    if (offset >= 0) return parseCommentBlock(bytes, offset)
                    if (!bytes.startsWith(opusHead) && !bytes.startsWith(vorbisId)) return null
                }
            }
            stream.readFully(magic)
            if (magic[0] != 'O'.code.toByte() || magic[1] != 'g'.code.toByte() ||
                magic[2] != 'g'.code.toByte() || magic[3] != 'S'.code.toByte()) return null
            consumed += 4
        }
        return null
    }

    private fun readFlacMetadata(stream: DataInputStream): LocalTrackMetadata? {
        var consumed = 4
        do {
            val type = stream.readUnsignedByte()
            val blockType = type and 127
            val length = (stream.readUnsignedByte() shl 16) or (stream.readUnsignedByte() shl 8) or stream.readUnsignedByte()
            consumed += 4 + length
            if (consumed > MAX_COMMENTS) return null
            if (blockType == 4) {
                val block = ByteArray(length).also(stream::readFully)
                return parseCommentBlock(block, 0)
            } else {
                var remaining = length
                while (remaining > 0) {
                    val skipped = stream.skipBytes(remaining)
                    if (skipped <= 0) return null
                    remaining -= skipped
                }
            }
        } while (type and 128 == 0)
        return null
    }

    private fun parseCommentBlock(bytes: ByteArray, offset: Int): LocalTrackMetadata? {
        val comments = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply { position(offset) }
        if (comments.remaining() < 4) return null
        val vendorLen = comments.int
        if (vendorLen < 0 || vendorLen > comments.remaining()) return null
        comments.position(comments.position() + vendorLen)
        if (comments.remaining() < 4) return null
        val count = comments.int
        if (count !in 0..100_000) return null

        var title: String? = null
        var album: String? = null
        val artists = mutableListOf<String>()
        var albumArtist: String? = null

        repeat(count) {
            if (comments.remaining() < 4) return null
            val len = comments.int
            if (len < 0 || len > comments.remaining()) return null
            val start = comments.position()
            comments.position(start + len)
            // Skip oversized binary/base64 picture tags without decoding UTF-8.
            if (len > 32 * 1024) return@repeat
            val sep = findEquals(bytes, start, len)
            if (sep <= 0) return@repeat
            val key = String(bytes, start, sep, Charsets.US_ASCII)
            when {
                key.equals("TITLE", ignoreCase = true) && title == null -> {
                    title = LocalTrackMetadata.knownTitle(String(bytes, start + sep + 1, len - sep - 1, Charsets.UTF_8))
                }
                key.equals("ARTIST", ignoreCase = true) -> {
                    ArtistCredit.known(String(bytes, start + sep + 1, len - sep - 1, Charsets.UTF_8))
                        ?.takeIf { it !in artists }
                        ?.let(artists::add)
                }
                key.equals("ALBUMARTIST", ignoreCase = true) && albumArtist == null -> {
                    albumArtist = ArtistCredit.known(String(bytes, start + sep + 1, len - sep - 1, Charsets.UTF_8))
                }
                key.equals("ALBUM", ignoreCase = true) && album == null -> {
                    album = String(bytes, start + sep + 1, len - sep - 1, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
                }
            }
        }
        val artist = artists.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: albumArtist
        if (title == null && artist == null && album == null) return null
        return LocalTrackMetadata(title = title, artist = artist, album = album)
    }

    private fun findEquals(bytes: ByteArray, offset: Int, length: Int): Int {
        val limit = minOf(length, 32)
        for (i in 0 until limit) {
            if (bytes[offset + i] == '='.code.toByte()) return i
        }
        return -1
    }

    fun isOpus(file: File): Boolean = file.inputStream().use { input ->
        val magic = ByteArray(4)
        if (input.read(magic) != 4 || String(magic, Charsets.US_ASCII) != "OggS") return@use false
        input.channel.position(0)
        val page = readPage(DataInputStream(input)) ?: return@use false
        page.payload.startsWith(opusHead)
    }

    fun write(file: File, fields: Map<String, String>) {
        val output = File.createTempFile("opus-tags-", ".ogg", file.parentFile)
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                output.outputStream().buffered().use { target ->
                    val first = readPage(input) ?: throw IOException("Missing Opus identification header")
                    require(first.payload.startsWith(opusHead)) { "Not an Ogg/Opus file" }
                    target.write(first.bytes())
                    var commentPage = readPage(input) ?: throw IOException("Missing OpusTags")
                    val template = commentPage
                    val packet = ByteArrayOutputStream()
                    var oldPages = 0
                    while (true) {
                        if (!commentPage.header.copyOfRange(14, 18).contentEquals(first.header.copyOfRange(14, 18)))
                            throw IOException("Multiplexed Opus metadata is unsupported")
                        packet.write(commentPage.payload)
                        if (packet.size() > MAX_COMMENTS) throw IOException("Opus metadata exceeds size limit")
                        oldPages++
                        val ends = commentPage.lacing.indices.filter { (commentPage.lacing[it].toInt() and 255) < 255 }
                        if (ends.isNotEmpty()) {
                            if (ends.size != 1 || ends[0] != commentPage.lacing.lastIndex)
                                throw IOException("OpusTags must end on its own header page")
                            break
                        }
                        commentPage = readPage(input) ?: throw IOException("Truncated OpusTags")
                    }
                    val updated = replaceComments(packet.toByteArray(), fields)
                    val newPages = writeComments(target, template, updated)
                    val delta = newPages - oldPages
                    while (true) {
                        val page = readPage(input) ?: break
                        val shifted = delta != 0 && page.header.copyOfRange(14, 18).contentEquals(first.header.copyOfRange(14, 18))
                        if (shifted) page.sequence += delta
                        target.write(page.bytes(recalculate = shifted))
                    }
                }
            }
            // Write and validate the replacement before touching a download or an existing song.
            val backup = File.createTempFile("opus-original-", ".ogg", file.parentFile)
            if (!backup.delete() || !file.renameTo(backup)) throw IOException("Unable to replace Opus tags")
            if (!output.renameTo(file)) {
                if (!backup.renameTo(file)) throw IOException("Unable to restore original Opus file: $backup")
                throw IOException("Unable to save Opus tags")
            }
            backup.delete()
        } finally { output.delete() }
    }

    private fun replaceComments(packet: ByteArray, fields: Map<String, String>): ByteArray {
        if (!packet.startsWith(opusTags)) throw IOException("Missing OpusTags packet")
        val bytes = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN).apply { position(8) }
        fun readString(): ByteArray {
            if (bytes.remaining() < 4) throw IOException("Truncated Opus comment")
            val length = bytes.int
            if (length < 0 || length > bytes.remaining()) throw IOException("Invalid Opus comment length")
            return ByteArray(length).also(bytes::get)
        }
        val vendor = readString()
        if (bytes.remaining() < 4) throw IOException("Missing Opus comment count")
        val count = bytes.int
        if (count !in 0..100_000) throw IOException("Invalid Opus comment count")
        val comments = ArrayList<ByteArray>(count + fields.size)
        repeat(count) {
            val comment = readString()
            val key = String(comment, Charsets.UTF_8).substringBefore('=')
            if (fields.keys.none { it.equals(key, true) }) comments.add(comment)
        }
        fields.forEach { (key, value) -> comments.add("$key=$value".toByteArray(Charsets.UTF_8)) }
        return ByteArrayOutputStream().also { output ->
            output.write(opusTags)
            output.writeIntLe(vendor.size); output.write(vendor)
            output.writeIntLe(comments.size)
            comments.forEach { output.writeIntLe(it.size); output.write(it) }
        }.toByteArray().also { if (it.size > MAX_COMMENTS) throw IOException("Opus metadata exceeds size limit") }
    }

    private fun writeComments(target: OutputStream, template: Page, packet: ByteArray): Int {
        val lengths = ByteArray(packet.size / 255 + 1) {
            if (it < packet.size / 255) 255.toByte() else (packet.size % 255).toByte()
        }
        var lace = 0
        var offset = 0
        var pages = 0
        while (lace < lengths.size) {
            val lacing = lengths.copyOfRange(lace, minOf(lace + 255, lengths.size))
            val size = lacing.sumOf { it.toInt() and 255 }
            val header = template.header.copyOf()
            header[5] = if (pages > 0) 1 else 0
            val incomplete = lace + lacing.size < lengths.size
            for (i in 6..13) header[i] = if (incomplete) 255.toByte() else 0
            val page = Page(header, lacing, packet.copyOfRange(offset, offset + size))
            page.sequence = template.sequence + pages
            target.write(page.bytes(recalculate = true))
            lace += lacing.size
            offset += size
            pages++
        }
        return pages
    }

    private class Page(val header: ByteArray, val lacing: ByteArray, val payload: ByteArray) {
        var sequence: Int
            get() = ByteBuffer.wrap(header, 18, 4).order(ByteOrder.LITTLE_ENDIAN).int
            set(value) { ByteBuffer.wrap(header, 18, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value) }
        fun bytes(recalculate: Boolean = false): ByteArray {
            header[26] = lacing.size.toByte()
            val result = header + lacing + payload
            if (recalculate) {
                for (i in 22..25) result[i] = 0
                var crc = 0
                result.forEach { byte ->
                    crc = crc xor ((byte.toInt() and 255) shl 24)
                    repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04c11db7 else crc shl 1 }
                }
                ByteBuffer.wrap(result, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
            }
            return result
        }
    }

    private fun readPage(input: DataInputStream): Page? {
        val first = input.read()
        if (first < 0) return null
        val header = ByteArray(27).apply { this[0] = first.toByte() }
        input.readFully(header, 1, 26)
        if (String(header, 0, 4, Charsets.US_ASCII) != "OggS" || header[4].toInt() != 0)
            throw IOException("Invalid Ogg page")
        val lacing = ByteArray(header[26].toInt() and 255).also(input::readFully)
        val payload = ByteArray(lacing.sumOf { it.toInt() and 255 }).also(input::readFully)
        return Page(header, lacing, payload)
    }

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
    private fun OutputStream.writeIntLe(value: Int) { write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
}

@file:Suppress("DEPRECATION")

package com.codetrio.spatialflow.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object AudioFileManager {

    private const val TAG = "AudioFileManager"

    @JvmStatic
    fun getRealPathFromURI(context: Context, uri: Uri?): String? {
        if (uri == null) return null

        try {
            val fileName = getFileName(context, uri)
            val tempFile = File(
                context.cacheDir,
                "temp_${System.currentTimeMillis()}_$fileName"
            )

            context.contentResolver.openInputStream(uri).use { inputStream ->
                if (inputStream == null) {
                    Log.e(TAG, "Cannot open input stream from URI")
                    return null
                }
                FileOutputStream(tempFile).use { outputStream ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (inputStream.read(buffer).also { read = it } != -1) {
                        outputStream.write(buffer, 0, read)
                    }
                }
            }

            return tempFile.absolutePath

        } catch (e: IOException) {
            Log.e(TAG, "Error extracting file from URI: ${e.message}", e)
            return null
        }
    }

    @JvmStatic
    @JvmOverloads
    fun createOutputFile(context: Context, fileName: String, subFolder: String = DownloadFiles.SONGS): File {
        var finalFileName = fileName
        if (!finalFileName.endsWith(".m4a", ignoreCase = true) &&
            !finalFileName.endsWith(".mp3", ignoreCase = true) &&
            !finalFileName.endsWith(".opus", ignoreCase = true) &&
            !finalFileName.endsWith(".flac", ignoreCase = true)
        ) {
            finalFileName += ".m4a"
        }

        val cleanName = DownloadFiles.storageName(finalFileName)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ - Create temp file in cache for FFmpeg processing
            val tempDir = File(context.cacheDir, "SpatialFlow_output")
            if (!tempDir.exists()) tempDir.mkdirs()

            val tempFile = File(tempDir, cleanName)
            Log.d(TAG, "Temp output file for processing: ${tempFile.absolutePath}")
            tempFile
        } else {
            // Android 9 and below - Direct file access to Downloads/subFolder
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                DownloadFiles.outputFolder(subFolder)
            )
            if (!downloadsDir.exists()) downloadsDir.mkdirs()

            val outputFile = File(downloadsDir, cleanName)
            Log.d(TAG, "Output file (legacy): ${outputFile.absolutePath}")
            outputFile
        }
    }

    @JvmStatic
    @JvmOverloads
    fun scanFile(context: Context, file: File, subFolder: String = DownloadFiles.SONGS): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return copyToMediaStore(context, file, DownloadFiles.outputFolder(subFolder))
            } finally {
                if (file.parentFile == File(context.cacheDir, "SpatialFlow_output")) file.delete()
            }
        } else {
            // Trigger media scanner for older versions
            try {
                context.sendBroadcast(
                    android.content.Intent(
                        android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE,
                        Uri.fromFile(file)
                    )
                )
                Log.d(TAG, "Media scan requested: ${file.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "scanFile failed: ${e.message}")
            }
            return Uri.fromFile(file)
        }
    }

    @JvmStatic
    fun scanDeletedFile(context: Context, file: File) {
        try {
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                null,
                null
            )
        } catch (e: Exception) {
            Log.e(TAG, "scanDeletedFile failed: ${e.message}")
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun copyToMediaStore(context: Context, sourceFile: File, subFolder: String): Uri {
        if (!sourceFile.isFile || sourceFile.length() == 0L || !DownloadFiles.isAudio(sourceFile.name)) {
            throw IOException("Missing or empty downloaded audio")
        }

        val nameWithoutExtension = DownloadFiles.withoutSuffix(sourceFile.name)
        // Split by " - " to get Title and Artist
        var title = nameWithoutExtension
        var artist = "Unknown Artist"
        if (nameWithoutExtension.contains(" - ")) {
            val parts = nameWithoutExtension.split(" - ".toRegex(), 2).toTypedArray()
            title = parts[0].trim { it <= ' ' }
            artist = parts[1].trim { it <= ' ' }
        }

        val mimeType = when {
            sourceFile.name.endsWith(".flac", ignoreCase = true) -> "audio/flac"
            sourceFile.name.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
            sourceFile.name.endsWith(".opus", ignoreCase = true) -> "audio/opus"
            else -> "audio/mp4"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
            put(MediaStore.MediaColumns.TITLE, title)
            put(MediaStore.MediaColumns.ARTIST, artist)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)

            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/$subFolder/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Couldn't create downloaded track")
        try {
            val stream = resolver.openOutputStream(itemUri) ?: throw IOException("Couldn't open downloaded track")
            stream.use { out -> sourceFile.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            if (resolver.update(itemUri, values, null, null) != 1) throw IOException("Couldn't publish downloaded track")
            return itemUri
        } catch (error: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw error
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        var name: String? = null

        if ("content" == uri.scheme) {
            try {
                context.contentResolver.query(uri, null, null, null, null).use { cursor ->
                    if (cursor != null && cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
                        name = cursor.getString(nameIndex)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error getting filename: ${e.message}")
            }
        }

        if (name == null) {
            name = uri.lastPathSegment
        }

        return name ?: "audio.m4a"
    }
}

/** Public storage layouts used by Lumen 1.x and SpatialFlow. Paths are relative to a volume root. */
internal object DownloadFiles {
    const val SONGS = "Lumen/Songs"
    val folders = listOf("Download/Lumen", "Music/Lumen", "Download/SpatialFlow", "Music/SpatialFlow")
    private val extensions = listOf("flac", "opus", "mp3", "m4a", "webm", "ogg", "aac")
    private val unsafe = Regex("""[/\\:*?"<>|\p{Cntrl}]""")
    private val legacyUnsafe = Regex("""[^a-zA-Z0-9._\s()\[\]-]""")
    private val idPattern = Regex("[A-Za-z0-9_-]{1,128}")
    private val idSuffix = Regex(""" \[([A-Za-z0-9_-]+)](?: \(\d+\))?$""")

    fun outputFolder(requested: String?): String {
        val playlist = requested?.substringAfter("/Playlists/", "")?.trim().orEmpty()
        return if (validSegment(playlist)) "Lumen/Playlists/$playlist" else SONGS
    }

    private fun validSegment(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !unsafe.containsMatchIn(name)

    fun isFolder(path: String): Boolean {
        val directory = path.removeSuffix("/")
        return folders.any { root ->
            directory == root || directory == "$root/Songs" ||
                (directory.startsWith("$root/Playlists/") && validSegment(directory.removePrefix("$root/Playlists/")))
        }
    }

    fun isAudio(name: String): Boolean = validSegment(name) && name.substringAfterLast('.', "").lowercase() in extensions

    fun videoId(name: String) = idSuffix.find(name.substringBeforeLast('.'))?.groupValues?.get(1)

    fun withoutSuffix(name: String) = name.substringBeforeLast('.').replace(idSuffix, "")

    fun storageName(fileName: String): String {
        val safe = fileName.replace(unsafe, "_")
        val bytes = safe.toByteArray()
        if (bytes.size <= 255) return safe
        val base = withoutSuffix(safe)
        val suffix = safe.removePrefix(base)
        require(suffix.toByteArray().size < 255)
        var end = 255 - suffix.toByteArray().size
        while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8) + suffix
    }

    class Track(title: String, artist: String, videoId: String?) {
        val id = videoId?.takeIf { idPattern.matches(it) }
        private val stem = "$title - $artist"
        private val legacyStems = setOf(stem, stem.replace(legacyUnsafe, "_"), stem.replace(unsafe, "_"))
        val legacyNames = legacyStems.flatMap { stem -> extensions.map { "$stem.$it" } }.filter(::isAudio)

        fun filename(extension: String): String = storageName(if (id == null) "$stem.$extension" else "$stem [$id].$extension")

        fun matches(name: String): Boolean {
            if (!isAudio(name)) return false
            val base = name.substringBeforeLast('.')
            if (base in legacyStems) return true
            return id != null && DownloadFiles.videoId(name) == id
        }
    }

    fun managedFile(root: File, file: File): Boolean {
        if (!isAudio(file.name)) return false
        val parent = file.parentFile ?: return false
        val relative = parent.relativeToOrNull(root)?.invariantSeparatorsPath ?: return false
        return isFolder(relative) && runCatching { file.canonicalFile == File(root.canonicalFile, "$relative/${file.name}") }.getOrDefault(false)
    }

    fun find(root: File, track: Track): File? {
        var legacy: File? = null
        for (file in files(root, track)) {
            if (track.id == null || videoId(file.name) == track.id) return file
            if (legacy == null) legacy = file
        }
        return legacy
    }

    fun files(root: File, track: Track? = null): Sequence<File> = sequence {
        for (folder in folders) {
            val base = File(root, folder)
            if (!base.isDirectory) continue
            val playlists = File(base, "Playlists").listFiles()?.filter { it.isDirectory }.orEmpty()
            for (dir in listOf(File(base, "Songs"), base) + playlists) {
                val candidates = dir.listFiles { _, name -> track?.matches(name) ?: isAudio(name) } ?: continue
                for (file in candidates) {
                    if (managedFile(root, file) && file.isFile && file.length() > 0) yield(file)
                }
            }
        }
    }
}

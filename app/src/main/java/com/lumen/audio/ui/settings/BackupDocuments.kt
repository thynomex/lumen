package com.lumen.audio.ui.settings

import android.content.ClipData
import android.content.Intent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.FileProvider
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.Reader
import java.text.DateFormat
import java.util.Date
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lumen.audio.model.SongItem
import com.lumen.audio.util.BackupPart
import com.lumen.audio.util.PortableBackup
import com.lumen.audio.util.SongDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val backupDirectory = Environment.DIRECTORY_DOWNLOADS + "/Lumen/Backups/"

@Composable
internal fun BackupDocuments(localFile: Uri?, clearLocal: () -> Unit, flushSettings: () -> Unit, reloadSettings: () -> Unit, reloadFavorites: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember { mutableStateOf<PortableBackup.Document?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(BackupPart.entries.toSet()) }
    var replace by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf(emptyList<SongItem>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var dismissed by rememberSaveable { mutableStateOf<String?>(null) }
    val recent by produceState(emptyList<BackupEntry>(), refresh) {
        value = withContext(Dispatchers.IO) { findPublicBackups(context) }
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        result = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { result = e.localizedMessage ?: "Backup could not be processed" }
            finally { busy = false }
        }
    }
    fun inspect(uri: Uri) = run {
        val backup = PortableBackup.inspect(context, uri)
        selected = backup.counts.keys
        replace = false
        document = backup
    }
    fun export(uri: Uri?) = run {
        flushSettings()
        val json = PortableBackup.snapshot(context, selected)
        withContext(Dispatchers.IO) {
            if (uri != null) requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json.toString()) }
            else writePublicBackup(context, json.toString())
        }
        result = "Backup saved"
        refresh++
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) export(uri) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::inspect) }
    LaunchedEffect(localFile) { if (localFile != null) { inspect(localFile); clearLocal() } }

    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        recent.firstOrNull()?.let { newest ->
            val key = "${newest.uri}/${newest.timestamp}"
            if (dismissed != key) {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Latest available backup", style = MaterialTheme.typography.titleMedium)
                        Text(newest.name, style = MaterialTheme.typography.bodyMedium)
                        Text(DateFormat.getDateTimeInstance().format(Date(newest.timestamp)),
                            style = MaterialTheme.typography.bodySmall)
                        Text(newest.summary, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { dismissed = key }) { Text("Dismiss") }
                            Button(enabled = !busy, onClick = { inspect(newest.uri) }) { Text("Review backup") }
                        }
                    }
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { exporting = true; selected = BackupPart.entries.toSet() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Create Local Backup", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Save to $backupDirectory", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Import External File", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Restore playlists, favorites & settings from a backup JSON", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Available Local Backups (${recent.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (recent.isEmpty()) {
                    Text(
                        text = "No accessible backups in Downloads or Documents. Use Import External File to select another backup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    recent.forEachIndexed { idx, (name, uri) ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) { inspect(uri) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(recent[idx].directory, style = MaterialTheme.typography.bodySmall)
                            }
                            BackupFileActions(name, uri) { refresh++ }
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
    if (exporting || document != null) {
        val active = document
        AlertDialog(onDismissRequest = { exporting = false; document = null },
            title = { Text(if (active == null) "Create backup" else "Review backup") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                val device = active?.json?.get("device")?.takeUnless { it.isJsonNull }?.asString
                if (!device.isNullOrBlank()) Text(device, style = MaterialTheme.typography.bodySmall)
                for (part in active?.counts?.keys ?: BackupPart.entries) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = part in selected, onCheckedChange = {
                            selected = if (it) selected + part else selected - part
                        })
                        Text(part.label + (active?.counts?.get(part)?.let { " ($it)" } ?: ""))
                    }
                }
                if (active != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = replace, onCheckedChange = { replace = it })
                        Text("Replace selected data", Modifier.padding(start = 10.dp))
                    }
                    Text(if (replace) "Existing entries in the selected sections will be removed." else "Merge with the current library.", style = MaterialTheme.typography.bodySmall)
                }
            } },
            confirmButton = {
                Column {
                    TextButton(enabled = selected.isNotEmpty(), onClick = {
                        exporting = false
                        document = null
                        if (active == null) create.launch("lumen_backup_${System.currentTimeMillis()}.json")
                        else run {
                            flushSettings()
                            missing = PortableBackup.restore(context, active, selected, replace)
                            if (BackupPart.FAVORITES in selected) reloadFavorites()
                            if (BackupPart.SETTINGS in selected) reloadSettings()
                            result = "Backup restored"
                        }
                    }) { Text(if (active == null) "Choose file location" else "Restore") }
                    if (active == null && Build.VERSION.SDK_INT >= 29) TextButton(enabled = selected.isNotEmpty(), onClick = {
                        exporting = false
                        export(null)
                    }) { Text("Save to Downloads") }
                }
            },
            dismissButton = { TextButton(onClick = { exporting = false; document = null }) { Text("Cancel") } })
    }
    if (missing.isNotEmpty()) AlertDialog(onDismissRequest = { missing = emptyList() }, title = { Text("Restore offline downloads") },
        text = { Text("${missing.size} tracks in this backup are missing from this device.") },
        confirmButton = { TextButton(onClick = {
            val songs = missing
            missing = emptyList()
            songs.forEach { SongDownloader.downloadSong(context, it) }
        }) { Text("Download tracks") } },
        dismissButton = { TextButton(onClick = { missing = emptyList() }) { Text("Skip") } })
}

internal val backupFolders = listOf("Download", "Documents").flatMap { root ->
    listOf("$root/", "$root/Lumen/", "$root/Lumen/Backups/", "$root/SpatialFlow/", "$root/SpatialFlow/Backups/")
}

private val appBackupPattern = Regex("""(?:lumen|spatialflow)[_ -]backup(?:[_ -].+)?\.json""", RegexOption.IGNORE_CASE)

internal fun isBackupCandidate(folder: String, name: String): Boolean {
    if (folder !in backupFolders || '/' in name || '\\' in name) return false
    if (appBackupPattern.matches(name) || name.equals("backup.json", ignoreCase = true)) return true
    return folder.endsWith("/Backups/") && name.endsWith(".json", ignoreCase = true)
}

private data class BackupEntry(
    val name: String, val uri: Uri, val directory: String, val timestamp: Long, val summary: String
)

internal data class BackupOverview(val timestamp: Long, val sections: Map<BackupPart, Int>)

/** Index rows without retaining every playlist, history event and setting in memory. */
internal fun backupOverview(reader: Reader, modified: Long, requireAppMetadata: Boolean): BackupOverview? {
    var version = 1
    var timestamp = 0L
    var appVersion = false
    val counts = linkedMapOf<BackupPart, Int>()
    val json = JsonReader(reader)
    json.beginObject()
    while (json.hasNext()) {
        when (val key = json.nextName()) {
            "version" -> version = json.nextInt()
            "timestamp" -> timestamp = json.nextLong()
            "app_version" -> appVersion = json.nextString().isNotBlank()
            else -> {
                val section = BackupPart.entries.find { it.key == key }
                if (section == null) {
                    json.skipValue()
                    continue
                }
                val settings = section == BackupPart.SETTINGS
                if (settings) json.beginObject() else json.beginArray()
                var count = 0
                while (json.hasNext()) {
                    if (settings) json.nextName()
                    json.skipValue()
                    count++
                }
                if (settings) json.endObject() else json.endArray()
                counts[section] = count
            }
        }
    }
    json.endObject()
    if (version !in 1..2 || counts.isEmpty() || json.peek() != JsonToken.END_DOCUMENT) return null
    if (requireAppMetadata && (!appVersion || timestamp <= 0L)) return null
    return BackupOverview(timestamp.takeIf { it > 0 } ?: modified, counts)
}

@Suppress("DEPRECATION")
private fun publicFolder(folder: String) =
    File(Environment.getExternalStorageDirectory(), folder)

private fun findPublicBackups(context: Context): List<BackupEntry> {
    val entries = mutableMapOf<String, BackupEntry>()
    fun index(folder: String, name: String, uri: Uri, modified: Long) {
        if (!isBackupCandidate(folder, name) || folder + name in entries) return
        val info = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                backupOverview(it, modified, !appBackupPattern.matches(name) && !folder.endsWith("/Backups/"))
            }
        }.getOrNull() ?: return
        entries[folder + name] = BackupEntry(name, uri, folder, info.timestamp,
            info.sections.entries.joinToString("  •  ") { "${it.key.label} (${it.value})" })
    }
    if (Build.VERSION.SDK_INT >= 29) {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        runCatching {
            val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_MODIFIED)
            val paths = backupFolders.joinToString(",") { "?" }
            context.contentResolver.query(files, columns,
                "${columns[2]} IN ($paths) AND ${columns[1]} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                (backupFolders + "%.json").toTypedArray(), null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val folder = cursor.getString(2) ?: continue
                    val name = cursor.getString(1) ?: continue
                    index(folder, name, ContentUris.withAppendedId(files, cursor.getLong(0)), cursor.getLong(3) * 1000L)
                }
            }
        }
    }
    // Include readable legacy exports which have no MediaStore row. Do not recurse or request broader access.
    for (folder in backupFolders) {
        runCatching {
            val directory = publicFolder(folder)
            if (directory.canonicalFile != directory.absoluteFile) return@runCatching
            directory.listFiles { _, name -> isBackupCandidate(folder, name) }?.forEach { file ->
                if (file.isFile && file.canonicalFile == file.absoluteFile)
                    index(folder, file.name, Uri.fromFile(file), file.lastModified())
            }
        }
    }
    return entries.values.sortedByDescending { it.timestamp }
}

private fun checkedBackupFile(context: Context, name: String, uri: Uri): File? {
    if (uri.scheme == "content") {
        require(uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT >= 29)
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME)
        val found = context.contentResolver.query(uri, columns, null, null, null)?.use {
            it.moveToFirst() && it.getString(1) == name && isBackupCandidate(it.getString(0), name)
        }
        require(found == true) { "Backup no longer available" }
        return null
    }
    require(uri.scheme == "file")
    val file = File(requireNotNull(uri.path))
    require(file.isFile && file.name == name && file.canonicalFile == file.absoluteFile) { "Backup no longer available" }
    val privateFolder = File(context.filesDir, "auto_backups")
    require(file.parentFile == privateFolder && appBackupPattern.matches(name) ||
        backupFolders.any { folder -> file.parentFile == publicFolder(folder) && isBackupCandidate(folder, name) })
    return file
}

@Composable
internal fun BackupFileActions(name: String, uri: Uri, refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember(uri) { mutableStateOf(false) }
    var busy by remember(uri) { mutableStateOf(false) }
    fun act(delete: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val shared = withContext(Dispatchers.IO) {
                    val file = checkedBackupFile(context, name, uri)
                    when {
                        delete -> {
                            val deleted = file?.delete() ?: (context.contentResolver.delete(uri, null, null) == 1)
                            check(deleted) { "The system could not delete this backup" }
                            null
                        }
                        file == null -> uri
                        else -> {
                            // Legacy public files outside FileProvider's roots need a narrowly granted copy.
                            val source = if (file.parentFile == File(context.filesDir, "auto_backups")) file else {
                                val cache = File(context.cacheDir, "shared_backups")
                                check(cache.isDirectory || cache.mkdirs())
                                cache.listFiles()?.filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }
                                    ?.forEach { it.delete() }
                                file.copyTo(File(cache, name), overwrite = true)
                            }
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", source)
                        }
                    }
                }
                if (shared == null) refresh()
                else {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, shared)
                        clipData = ClipData.newUri(context.contentResolver, name, shared)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "Share backup"))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val message = if (delete) "Could not delete this backup. Check file permissions." else "Could not share this backup."
                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
    Row {
        IconButton(enabled = !busy, onClick = { act(false) }) { Icon(Icons.Rounded.Share, "Share $name") }
        IconButton(enabled = !busy, onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, "Delete $name") }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete backup?") },
        text = { Text("$name will be permanently deleted from this device.") },
        confirmButton = { TextButton(onClick = { confirm = false; act(true) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}

private fun writePublicBackup(context: Context, json: String) {
    check(Build.VERSION.SDK_INT >= 29)
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "lumen_backup_${System.currentTimeMillis()}.json")
        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
        put(MediaStore.MediaColumns.RELATIVE_PATH, backupDirectory)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    try {
        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
    } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
}

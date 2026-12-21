package com.lumen.audio.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
        if (id < 0) return
        val app = context.applicationContext
        val completion = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = app.getSharedPreferences(UpdateManager.PREFS, Context.MODE_PRIVATE)
                if (id != prefs.getLong(UpdateManager.DOWNLOAD_ID, -1)) return@launch
                val manager = app.getSystemService(DownloadManager::class.java) ?: return@launch
                manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                    if (!cursor.moveToFirst() || cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) return@use
                    val url = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))
                    val tag = UpdateManager.tagForDownload(url) ?: return@use
                    prefs.edit().putString(UpdateManager.DOWNLOAD_URL, url).apply()
                    val apkUri = manager.getUriForDownloadedFile(id)
                    val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                        app.packageManager.canRequestPackageInstalls()
                    val opened = if (apkUri != null && canInstall) {
                        runCatching {
                            app.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(apkUri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }.onFailure { error ->
                            Log.i("UpdateReceiver", "Direct installer launch was unavailable", error)
                        }.isSuccess
                    } else false
                    if (!opened) UpdateManager(app).showUpdateNotification(tag, downloaded = true)
                }
            } catch (error: RuntimeException) {
                Log.w("UpdateReceiver", "Could not announce the downloaded update", error)
            } finally {
                completion.finish()
            }
        }
    }
}

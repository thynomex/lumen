package com.codetrio.spatialflow.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
        val updates = UpdateManager(context)
        val release = updates.savedRelease() ?: return
        if (id <= 0 || updates.downloadId(release.apkUrl.orEmpty()) != id) return
        try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                if (cursor.moveToFirst() &&
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) ==
                    DownloadManager.STATUS_SUCCESSFUL
                ) {
                    updates.showUpdateNotification(release.tagName, downloaded = true)
                }
            }
        } catch (e: Exception) {
            Log.w("UpdateReceiver", "Could not check update download", e)
        }
    }
}

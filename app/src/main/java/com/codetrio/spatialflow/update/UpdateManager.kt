package com.codetrio.spatialflow.update

import androidx.core.content.edit
import androidx.core.net.toUri
import com.codetrio.spatialflow.BuildConfig
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import android.os.Environment
import android.util.Log
import android.view.View
import androidx.fragment.app.FragmentActivity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.android.material.snackbar.Snackbar

class UpdateManager(private val context: Context) {

    companion object {
        private const val TAG = "UpdateManager"
        private const val GITHUB_OWNER = "thynomex"
        private const val GITHUB_REPO = "lumen"
        const val PREFS_NAME = "update_prefs"
        const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_URL = "download_url"
        private const val KEY_TAG = "download_tag"
        private const val FILENAME = "Lumen-update.apk"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    internal fun savedRelease(): GitHubReleaseClient.ReleaseInfo? {
        val tag = prefs.getString(KEY_TAG, null) ?: return null
        val url = prefs.getString(KEY_URL, null) ?: return null
        if (prefs.getLong(KEY_DOWNLOAD_ID, -1) <= 0 ||
            !VersionUtils.isNewer(tag, BuildConfig.VERSION_NAME) ||
            !UpdateApk.matchesRelease(tag, url, Build.SUPPORTED_ABIS.toList())
        ) return null
        return GitHubReleaseClient.ReleaseInfo(tag, null, url, null)
    }

    internal fun downloadId(url: String): Long =
        if (savedRelease()?.apkUrl == url) prefs.getLong(KEY_DOWNLOAD_ID, -1) else -1

    internal fun forgetDownload(id: Long) {
        if (prefs.getLong(KEY_DOWNLOAD_ID, -1) == id) {
            prefs.edit { remove(KEY_DOWNLOAD_ID).remove(KEY_URL).remove(KEY_TAG) }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(999)
        }
    }

    private val client: GitHubReleaseClient = GitHubReleaseClient(GITHUB_OWNER, GITHUB_REPO)

    // -----------------------------------------------------
    // CHECK FOR UPDATE
    // -----------------------------------------------------
    fun checkForUpdate(rootView: View, currentVersion: String) {
        if (BuildConfig.BUILD_TYPE != "release") {
            showSnackbarAnchored(rootView, "Updates are disabled for test builds", Snackbar.LENGTH_LONG)
            return
        }
        savedRelease()?.let {
            promptUpdate(rootView, it)
            return
        }
        showSnackbarAnchored(rootView, "Checking for updates...", Snackbar.LENGTH_SHORT)

        Thread {
            val release: GitHubReleaseClient.ReleaseInfo? = client.latestRelease

            if (release == null) {
                runOnUi {
                    showSnackbarAnchored(rootView, "Failed to check for updates", Snackbar.LENGTH_LONG)
                }
                return@Thread
            }

            val isNewer = VersionUtils.isNewer(release.tagName, currentVersion)

            runOnUi {
                if (isNewer) {
                    promptUpdate(rootView, release)
                } else {
                    showSnackbarAnchored(rootView, "You're on the latest version! 🎉", Snackbar.LENGTH_LONG)
                }
            }
        }.start()
    }

    // -----------------------------------------------------
    // UPDATE PROMPT
    // -----------------------------------------------------
    internal fun promptUpdate(rootView: View, release: GitHubReleaseClient.ReleaseInfo) {
        val activity = getFragmentActivity(context) ?: getFragmentActivity(rootView.context)
        if (activity != null) {
            val fm = activity.supportFragmentManager
            if (activity.isFinishing || activity.isDestroyed || fm.isStateSaved || fm.findFragmentByTag("UpdateBottomSheet") != null) return
            val sheet = UpdateBottomSheet.newInstance(
                tagName = release.tagName,
                changelog = release.changelog ?: "",
                apkUrl = release.apkUrl ?: ""
            )
            sheet.show(fm, "UpdateBottomSheet")
        } else {
            Log.e(TAG, "Cannot show bottom sheet - context is not a FragmentActivity")
        }
    }

    // -----------------------------------------------------
    // START APK DOWNLOAD
    // -----------------------------------------------------
    internal fun startDownload(tag: String, url: String): Long {
        if (BuildConfig.BUILD_TYPE != "release" || !VersionUtils.isNewer(tag, BuildConfig.VERSION_NAME) ||
            !UpdateApk.matchesRelease(tag, url, Build.SUPPORTED_ABIS.toList())
        ) return -1
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val previous = prefs.getLong(KEY_DOWNLOAD_ID, -1)
            if (previous > 0) {
                dm.remove(previous)
                forgetDownload(previous)
            }
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return -1
            val file = File(dir, FILENAME)
            if (file.exists() && !file.delete()) return -1
            val request = DownloadManager.Request(url.toUri()).apply {
                setTitle("Lumen $tag")
                setDescription("Downloading update")
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, FILENAME)
            }
            val id = dm.enqueue(request)
            prefs.edit {
                putLong(KEY_DOWNLOAD_ID, id)
                putString(KEY_TAG, tag)
                putString(KEY_URL, url)
            }
            id
        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            -1
        }
    }

    @Suppress("DEPRECATION")
    internal fun verifiedFile(id: Long, url: String): File? {
        val release = savedRelease() ?: return null
        if (id <= 0 || downloadId(url) != id) return null
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
        val file = File(dir, FILENAME)
        val pm = context.packageManager
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        val apk = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES) ?: return null
        val signers = installed.signatures?.toSet().orEmpty()
        return file.takeIf {
            apk.packageName == installed.packageName &&
                apk.versionName == release.tagName.removePrefix("v").removePrefix("V") &&
                PackageInfoCompat.getLongVersionCode(apk) > PackageInfoCompat.getLongVersionCode(installed) &&
                signers.isNotEmpty() && signers == apk.signatures?.toSet()
        }
    }

    private fun createUpdateNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "spatialflow_updates",
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when a new app update is available"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun showUpdateNotification(tagName: String, downloaded: Boolean = false) {
        createUpdateNotificationChannel()
        
        val intent = Intent(context, com.codetrio.spatialflow.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = "com.lumen.audio.SHOW_UPDATE"
            putExtra("show_update_sheet", true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val color = androidx.core.content.ContextCompat.getColor(context, com.codetrio.spatialflow.R.color.md_theme_primary)

        val builder = NotificationCompat.Builder(context, "spatialflow_updates")
            .setSmallIcon(com.codetrio.spatialflow.R.drawable.ic_applogo)
            .setContentTitle(if (downloaded) "Update downloaded" else "Update available")
            .setContentText(if (downloaded) "Review Lumen $tagName in the app." else "Lumen $tagName is available to download.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setColor(color)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .addAction(
                com.codetrio.spatialflow.R.drawable.ic_download,
                if (downloaded) "Install" else "Update now",
                pendingIntent
            )

        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(999, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission missing for update notification", e)
        }
    }

    // -----------------------------------------------------
    // UI HELPERS
    // -----------------------------------------------------
    private fun runOnUi(r: Runnable) {
        val a = getActivityIfPossible()
        if (a != null) {
            a.runOnUiThread(r)
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post(r)
        }
    }

    private fun showSnackbarAnchored(rootView: View, msg: String, duration: Int) {
        runOnUi {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage(msg)
        }
    }

    private fun getActivityIfPossible(): Activity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    private fun getFragmentActivity(context: Context): FragmentActivity? {
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is FragmentActivity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}

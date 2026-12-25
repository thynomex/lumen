package com.lumen.audio.update

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class UpdateManager(private val context: Context) {

    companion object {
        private const val TAG = "UpdateManager"
        internal const val GITHUB_OWNER = "thynomex"
        internal const val GITHUB_REPO = "lumen"
        const val SHOW_UPDATE = "com.lumen.audio.action.CHECK_UPDATE"
        internal const val PREFS = "update_prefs"
        internal const val DOWNLOAD_ID = "download_id"
        internal const val DOWNLOAD_URL = "download_url"

        internal fun tagForDownload(url: String?): String? {
            val asset = url?.toHttpUrlOrNull() ?: return null
            val parts = asset.pathSegments
            if (!asset.isHttps || asset.host != "github.com" || parts.size != 6 ||
                parts.take(4) != listOf(GITHUB_OWNER, GITHUB_REPO, "releases", "download") ||
                !parts.last().endsWith(".apk", true)) return null
            return parts[4].takeIf(String::isNotBlank)
        }
    }

    private val client: GitHubReleaseClient = GitHubReleaseClient(GITHUB_OWNER, GITHUB_REPO)

    // -----------------------------------------------------
    // CHECK FOR UPDATE
    // -----------------------------------------------------
    fun isInstalledFromFdroid(): Boolean {
        return try {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
            installer in listOf(
                "org.fdroid.fdroid",
                "org.fdroid.fdroid.privileged",
                "com.looker.droidify",
                "com.machiav3lli.fdroid",
                "org.neo.store"
            )
        } catch (e: Exception) {
            false
        }
    }

    fun checkForUpdate(rootView: View, currentVersion: String) {
        if (isInstalledFromFdroid()) {
            showSnackbarAnchored(rootView, "Updates are handled by F-Droid", Snackbar.LENGTH_LONG)
            return
        }

        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedUrl = saved.getString(DOWNLOAD_URL, null)
        val savedTag = tagForDownload(savedUrl)
        if (saved.getLong(DOWNLOAD_ID, -1L) >= 0 && savedTag != null && VersionUtils.isNewer(savedTag, currentVersion)) {
            promptUpdate(rootView, GitHubReleaseClient.ReleaseInfo(savedTag, "", savedUrl, null))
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
    fun promptUpdate(rootView: View, release: GitHubReleaseClient.ReleaseInfo) {
        val activity = getFragmentActivity(rootView.context)
        if (activity != null && !activity.isFinishing && !activity.isDestroyed && !activity.supportFragmentManager.isStateSaved &&
            activity.supportFragmentManager.findFragmentByTag("UpdateBottomSheet") == null) {
            val sheet = UpdateBottomSheet.newInstance(
                tagName = release.tagName,
                changelog = release.changelog,
                apkUrl = release.apkUrl ?: ""
            )
            sheet.setOnUpdateClickListener(object : UpdateBottomSheet.OnUpdateClickListener {
                override fun onUpdateClick(apkUrl: String): Long {
                    return startDownload(rootView, apkUrl)
                }

                override fun onLaterClick() {}
            })
            sheet.show(activity.supportFragmentManager, "UpdateBottomSheet")
        } else {
            Log.e(TAG, "Cannot show bottom sheet - context is not a FragmentActivity")
        }
    }

    // -----------------------------------------------------
    // START APK DOWNLOAD
    // -----------------------------------------------------
    fun startDownload(rootView: View, apkUrl: String): Long {
        try {
            requireNotNull(tagForDownload(apkUrl)) { "Invalid release asset" }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager?
            if (dm == null) {
                runOnUi {
                    showSnackbarAnchored(rootView, "Download Manager not available", Snackbar.LENGTH_LONG)
                }
                return -1L
            }

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val oldId = prefs.getLong(DOWNLOAD_ID, -1)
            if (oldId >= 0) dm.remove(oldId)
            val filename = "Lumen-update-${System.currentTimeMillis()}.apk"

            val uri = Uri.parse(apkUrl)
            val request = DownloadManager.Request(uri).apply {
                setTitle("Lumen Update")
                setDescription("Downloading latest version...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, filename)
            }

            val downloadId = dm.enqueue(request)

            prefs.edit()
                .putLong(DOWNLOAD_ID, downloadId)
                .putString(DOWNLOAD_URL, apkUrl)
                .putString("download_filename", filename)
                .apply()

            runOnUi {
                val sb = Snackbar.make(rootView, "Downloading update...", Snackbar.LENGTH_LONG)
                sb.setAction("View") {
                    val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
                sb.show()
            }
            return downloadId
        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            runOnUi {
                showSnackbarAnchored(rootView, "Download failed. Try again.", Snackbar.LENGTH_LONG)
            }
            return -1L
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

    @JvmOverloads
    fun showUpdateNotification(tagName: String, downloaded: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        createUpdateNotificationChannel()
        
        val intent = Intent(context, com.lumen.audio.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = SHOW_UPDATE
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val color = androidx.core.content.ContextCompat.getColor(context, com.lumen.audio.R.color.md_theme_primary)

        val builder = NotificationCompat.Builder(context, "spatialflow_updates")
            .setSmallIcon(com.lumen.audio.R.drawable.ic_applogo)
            .setContentTitle(if (downloaded) "Update ready to install" else "Update available")
            .setContentText(if (downloaded) "Tap to install version $tagName." else "Version $tagName is available to download.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setColor(color)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .addAction(
                com.lumen.audio.R.drawable.ic_download,
                if (downloaded) "Install" else "Update now",
                pendingIntent
            )

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(999, builder.build())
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
            com.lumen.audio.ui.SnackbarController.showMessage(msg)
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

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.codetrio.spatialflow.update

import com.codetrio.spatialflow.ui.explore.ImageSemanticSize
import com.codetrio.spatialflow.ui.explore.SpatialImage
import androidx.compose.ui.graphics.StrokeCap

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.core.content.FileProvider
import com.codetrio.spatialflow.ui.theme.SpatialFlowTheme
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.io.File
import androidx.core.net.toUri
import kotlin.time.Duration.Companion.milliseconds

class UpdateBottomSheet : BottomSheetDialogFragment() {

    private var pendingApkPath: String? = null

    companion object {
        private const val ARG_TAG_NAME = "tag_name"
        private const val ARG_CHANGELOG = "changelog"
        private const val ARG_APK_URL = "apk_url"
        private const val ARG_GIF_URL = "gif_url"

        @JvmStatic
        fun newInstance(
            tagName: String,
            changelog: String,
            apkUrl: String,
            gifUrl: String? = null
        ): UpdateBottomSheet {
            val fragment = UpdateBottomSheet()
            val args = Bundle().apply {
                putString(ARG_TAG_NAME, tagName)
                putString(ARG_CHANGELOG, changelog)
                putString(ARG_APK_URL, apkUrl)
                putString(ARG_GIF_URL, gifUrl)
            }
            fragment.arguments = args
            return fragment
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? com.google.android.material.bottomsheet.BottomSheetDialog
        val bottomSheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (bottomSheet != null) {
            bottomSheet.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(bottomSheet)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val tagName = arguments?.getString(ARG_TAG_NAME) ?: ""
        val changelog = arguments?.getString(ARG_CHANGELOG) ?: ""
        val apkUrl = arguments?.getString(ARG_APK_URL) ?: ""
        val explicitGifUrl = arguments?.getString(ARG_GIF_URL)
        val parsedGifUrl = explicitGifUrl?.takeIf { it.isNotBlank() } ?: parseGifUrl(changelog)

        return ComposeView(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                val darkTheme = when (prefs.getString("theme_mode", "system")) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
                SpatialFlowTheme(darkTheme = darkTheme) {
                    UpdateBottomSheetContent(
                        tagName = tagName,
                        changelog = changelog,
                        apkUrl = apkUrl,
                        gifUrl = parsedGifUrl.orEmpty(),
                        onLaterClick = { dismiss() },
                        onInstallApk = { path ->
                            installApk(requireContext(), path)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val path = pendingApkPath
        if (path != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (requireContext().packageManager.canRequestPackageInstalls()) {
                    pendingApkPath = null
                    installApk(requireContext(), path)
                }
            }
        }
    }

    private fun installApk(context: Context, path: String) {
        try {
            val apkFile = File(path)
            if (!apkFile.exists() || apkFile.length() <= 0L) {
                Log.w("UpdateBottomSheet", "Downloaded APK missing or empty: $path")
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    pendingApkPath = path
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                    startActivity(intent)
                    return
                }
            }

            val apkUri: Uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            dismiss()
        } catch (e: Exception) {
            Log.e("UpdateBottomSheet", "Failed to install APK", e)
            android.widget.Toast.makeText(context, "Could not open installer", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

enum class UpdateState {
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    FAILED
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateBottomSheetContent(
    tagName: String,
    changelog: String,
    apkUrl: String,
    gifUrl: String,
    onLaterClick: () -> Unit,
    onInstallApk: (String) -> Unit
) {
    val context = LocalContext.current
    val currentVersionName = remember(context) {
        try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            packageInfo.versionName ?: "Unknown"
        } catch (e: Exception) {
            "Unknown"
        }
    }
    val manager = remember(context) { UpdateManager(context) }
    var downloadId by remember(apkUrl) { mutableLongStateOf(manager.downloadId(apkUrl)) }
    var updateState by remember(apkUrl) {
        mutableStateOf(if (downloadId > 0) UpdateState.DOWNLOADING else UpdateState.AVAILABLE)
    }
    var failure by remember { mutableStateOf("Download failed") }
    var progress by remember { mutableFloatStateOf(0f) }
    var bytesDownloaded by remember { mutableLongStateOf(0L) }
    var bytesTotal by remember { mutableLongStateOf(0L) }
    var apkPath by remember { mutableStateOf<String?>(null) }

    val changelogLines = remember(changelog) {
        val result = mutableListOf<String>()
        for (line in changelog.split("\n")) {
            val trimmed = line.trim()
            if (trimmed.isBlank()) continue
            if (trimmed.startsWith("## ") && (
                    trimmed.contains("Credits", ignoreCase = true) ||
                        trimmed.contains("Previous Release", ignoreCase = true) ||
                        trimmed.contains("Previous Highlights", ignoreCase = true)
                    )
            ) {
                break
            }
            if (trimmed.startsWith("![") ||
                trimmed.startsWith("<img", ignoreCase = true) ||
                trimmed.matches(Regex("""^https?://\S+\.(gif|png|jpe?g|webp)(\?.*)?$""", RegexOption.IGNORE_CASE)) ||
                trimmed.matches(Regex("""^[-*_]{3,}$""")) ||
                trimmed.startsWith("|")
            ) {
                continue
            }
            // Skip top-level title/main section wrappers (# SpatialFlow..., ## What's Fixed...) but keep ### subheadings
            if (trimmed.startsWith("# ") || trimmed.startsWith("## ")) {
                continue
            }
            result.add(trimmed)
        }
        result
    }

    fun download() {
        if (updateState == UpdateState.DOWNLOADING || apkUrl.isBlank()) return
        failure = "Download failed"
        bytesDownloaded = 0
        bytesTotal = 0
        progress = 0f
        downloadId = manager.startDownload(tagName, apkUrl)
        updateState = if (downloadId > 0) UpdateState.DOWNLOADING else UpdateState.FAILED
    }

    LaunchedEffect(updateState, downloadId) {
        if (updateState != UpdateState.DOWNLOADING) return@LaunchedEffect
        val id = downloadId
        try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(id)
            while (true) {
                val (status, downloaded, total) = withContext(Dispatchers.IO) {
                    dm.query(query)?.use { cursor ->
                        check(cursor.moveToFirst())
                        Triple(
                            cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                            cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                            cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        )
                    } ?: error("Download unavailable")
                }
                bytesDownloaded = downloaded
                bytesTotal = total
                progress = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    failure = "Could not verify this update"
                    apkPath = withContext(Dispatchers.IO) { manager.verifiedFile(id, apkUrl)?.path }
                    checkNotNull(apkPath)
                    updateState = UpdateState.READY_TO_INSTALL
                    break
                }
                check(status != DownloadManager.STATUS_FAILED)
                kotlinx.coroutines.delay(350.milliseconds)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("UpdateBottomSheet", failure, e)
            manager.forgetDownload(id)
            updateState = UpdateState.FAILED
        }
    }

    UpdateSheetLayout(
        tagName = tagName,
        currentVersionName = currentVersionName,
        changelogLines = changelogLines,
        gifUrl = gifUrl,
        updateState = updateState,
        failure = failure,
        progress = progress,
        bytesDownloaded = bytesDownloaded,
        bytesTotal = bytesTotal,
        onLaterClick = onLaterClick,
        onDownload = if (apkUrl.isNotBlank()) ::download else null,
        onInstall = { apkPath?.let(onInstallApk) },
        onCancel = {
            try {
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.remove(downloadId)
                manager.forgetDownload(downloadId)
                downloadId = -1L
                progress = 0f
                updateState = UpdateState.AVAILABLE
            } catch (e: Exception) {
                Log.w("UpdateBottomSheet", "Cannot cancel download", e)
            }
        }
    )
}

@Composable
internal fun UpdateSheetLayout(
    tagName: String,
    currentVersionName: String,
    changelogLines: List<String>,
    gifUrl: String,
    updateState: UpdateState,
    failure: String,
    progress: Float,
    bytesDownloaded: Long,
    bytesTotal: Long,
    onLaterClick: () -> Unit,
    onDownload: (() -> Unit)?,
    onInstall: () -> Unit,
    onCancel: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val compact = configuration.screenHeightDp < 500
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = (configuration.screenHeightDp * 0.88f).dp),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(44.dp, 5.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            // Measure the actions first. Only the release details may scroll, even with large fonts.
            key(updateState) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .nestedScroll(rememberNestedScrollInteropConnection())
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp)
                ) {
                    if (updateState == UpdateState.AVAILABLE) {
                        if (!compact && gifUrl.isNotBlank()) {
                            var failed by remember(gifUrl) { mutableStateOf(false) }
                            if (!failed) {
                                SpatialImage(
                                    model = gifUrl,
                                    contentDescription = null,
                                    size = ImageSemanticSize.Hero,
                                    shape = RoundedCornerShape(22.dp),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(156.dp),
                                    onError = { failed = true }
                                )
                            }
                        }
                        UpdateVersionHeader(tagName, currentVersionName)
                        if (changelogLines.isNotEmpty()) {
                            HorizontalDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                UpdateReleaseNotes(changelogLines)
                            }
                        }
                    } else {
                        Text(
                            text = "Lumen $tagName",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(12.dp))
                        when (updateState) {
                            UpdateState.DOWNLOADING -> UpdateProgress(progress, bytesDownloaded, bytesTotal)
                            UpdateState.READY_TO_INSTALL -> Text("Download complete. Ready to install.")
                            UpdateState.FAILED -> Text(failure, color = MaterialTheme.colorScheme.error)
                            UpdateState.AVAILABLE -> Unit
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onLaterClick) {
                    Text("Later", fontWeight = FontWeight.Bold)
                }
                val (label, action) = when (updateState) {
                    UpdateState.AVAILABLE -> "Update Now" to onDownload
                    UpdateState.DOWNLOADING -> "Cancel" to onCancel
                    UpdateState.READY_TO_INSTALL -> "Install Now" to onInstall
                    UpdateState.FAILED -> "Try Again" to onDownload
                }
                Button(
                    onClick = { action?.invoke() },
                    enabled = action != null,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    Text(label, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun UpdateVersionHeader(tagName: String, currentVersionName: String) {
    Row(
        modifier = Modifier.padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Lumen",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
        Text(
            text = " • ",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Text(
            text = tagName,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }

    Text(
        text = "New Update Available",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 8.dp)
    )

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "Current",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
            Text(
                text = currentVersionName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "Update",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
            Text(
                text = tagName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
}

@Composable
private fun UpdateReleaseNotes(changelogLines: List<String>) {
    changelogLines.forEach { line ->
        val trimmed = line.trim()
        val primaryColor = MaterialTheme.colorScheme.primary
        if (trimmed.startsWith("###")) {
            Text(
                text = trimmed.removePrefix("###").trim(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = primaryColor,
                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
            )
            return@forEach
        }
        val isBlockquote = trimmed.startsWith(">")
        val cleanText = if (isBlockquote) trimmed.removePrefix(">").trim() else trimmed
        val isImportant = cleanText.startsWith("Important:", ignoreCase = true) ||
                cleanText.startsWith("Note:", ignoreCase = true) ||
                cleanText.startsWith("Warning:", ignoreCase = true) ||
                isBlockquote

        if (isImportant) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(primaryColor.copy(alpha = 0.08f))
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            color = primaryColor,
                            topLeft = Offset.Zero,
                            size = size.copy(width = 4.dp.toPx())
                        )
                    }
                    .padding(start = 16.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = cleanText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 20.sp
                )
            }
        } else {
            val rawBullet = if (cleanText.startsWith("•") || cleanText.startsWith("-") || cleanText.startsWith("*")) {
                cleanText.substring(1).trim()
            } else {
                cleanText
            }

            val annotatedBullet = buildAnnotatedString {
                val parts = rawBullet.split("**")
                parts.forEachIndexed { index, part ->
                    if (index % 2 == 1) {
                        pushStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        append(part)
                        pop()
                    } else {
                        append(part)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    color = primaryColor,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = annotatedBullet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 20.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun UpdateProgress(progress: Float, bytesDownloaded: Long, bytesTotal: Long) {
    Text(
        text = "Downloading update...",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(modifier = Modifier.height(16.dp))

    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "smooth_progress"
    )

    val density = LocalDensity.current
    val thickStroke = remember(density) {
        androidx.compose.ui.graphics.drawscope.Stroke(
            width = with(density) { 6.dp.toPx() },
            cap = StrokeCap.Round
        )
    }

    LinearWavyProgressIndicator(
        progress = { animatedProgress },
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
        stroke = thickStroke,
        trackStroke = thickStroke,
        wavelength = WavyProgressIndicatorDefaults.LinearDeterminateWavelength,
        amplitude = { p -> WavyProgressIndicatorDefaults.indicatorAmplitude(p) * 2.5f }
    )

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val downloadedMb = bytesDownloaded.toFloat() / (1024 * 1024)
        val totalMb = bytesTotal.toFloat() / (1024 * 1024)
        val locale = androidx.core.os.ConfigurationCompat.getLocales(androidx.compose.ui.platform.LocalConfiguration.current).get(0) ?: java.util.Locale.US
        val sizeText = if (bytesTotal > 0) {
            String.format(locale, "%.1f MB / %.1f MB", downloadedMb, totalMb)
        } else {
            String.format(locale, "%.1f MB", downloadedMb)
        }
        Text(
            text = sizeText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = if (bytesTotal > 0) "${(progress * 100).toInt()}%" else "",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

private fun parseGifUrl(changelog: String): String? {
    // Look for markdown image syntax: ![alt](url)
    val markdownRegex = """!\[.*?\]\((.*?)\)""".toRegex()
    val match = markdownRegex.find(changelog)
    if (match != null) {
        val url = match.groupValues[1]
        if (url.contains(".gif", ignoreCase = true) || url.contains("giphy.com", ignoreCase = true)) {
            return url
        }
    }

    // Look for html img src syntax: <img src="url" ...>
    val htmlRegex = """<img\s+[^>]*src=["']([^"']+)["']""".toRegex()
    val htmlMatch = htmlRegex.find(changelog)
    if (htmlMatch != null) {
        val url = htmlMatch.groupValues[1]
        if (url.contains(".gif", ignoreCase = true) || url.contains("giphy.com", ignoreCase = true)) {
            return url
        }
    }

    // Look for a raw http/https URL that ends with .gif or matches giphy patterns
    val urlRegex = """https?://\S+""".toRegex()
    val urlMatches = urlRegex.findAll(changelog)
    for (urlMatch in urlMatches) {
        val url = urlMatch.value.trim(')', ']', '>', '"', '\'')
        if (url.contains(".gif", ignoreCase = true) || url.contains("giphy.com", ignoreCase = true)) {
            return url
        }
    }

    return null
}

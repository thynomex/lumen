@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.lumen.audio.update

import android.app.Dialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.lumen.audio.ui.explore.shimmerEffect
import com.lumen.audio.ui.theme.LumenTheme
import com.lumen.audio.ui.theme.observeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

class UpdateBottomSheet : BottomSheetDialogFragment() {

    interface OnUpdateClickListener {
        fun onUpdateClick(apkUrl: String): Long
        fun onLaterClick()
    }

    private var listener: OnUpdateClickListener? = null
    private var pendingInstallId = -1L
    private val installPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) {
        val id = pendingInstallId
        pendingInstallId = -1L
        if (id >= 0 && (Build.VERSION.SDK_INT < 26 || requireContext().packageManager.canRequestPackageInstalls())) {
            installApk(requireContext(), id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingInstallId = savedInstanceState?.getLong("pending_install", -1L) ?: -1L
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("pending_install", pendingInstallId)
        super.onSaveInstanceState(outState)
    }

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

    fun setOnUpdateClickListener(listener: OnUpdateClickListener) {
        this.listener = listener
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).also { dialog ->
            configureDialogWindow(dialog)
        }
    }

    override fun onStart() {
        super.onStart()
        val sheetDialog = dialog as? BottomSheetDialog ?: return
        configureDialogWindow(sheetDialog)
        sheetDialog.findViewById<View>(com.google.android.material.R.id.container)?.fitsSystemWindows = false
        sheetDialog.findViewById<View>(com.google.android.material.R.id.coordinator)?.fitsSystemWindows = false
        sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { bottomSheet ->
            // Strip Material's default opaque sheet surface & inset padding so the Compose Surface
            // owns the rounded top corners and extends edge-to-edge behind the navigation bar.
            bottomSheet.fitsSystemWindows = false
            bottomSheet.background = ColorDrawable(AndroidColor.TRANSPARENT)
            ViewCompat.setBackgroundTintList(bottomSheet, ColorStateList.valueOf(AndroidColor.TRANSPARENT))
            bottomSheet.setPadding(0, 0, 0, 0)
            ViewCompat.setOnApplyWindowInsetsListener(bottomSheet) { v, insets ->
                v.setPadding(0, 0, 0, 0)
                insets
            }
            val behavior = BottomSheetBehavior.from(bottomSheet)
            behavior.isFitToContents = true
            behavior.skipCollapsed = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun configureDialogWindow(dialog: Dialog) {
        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            window.statusBarColor = AndroidColor.TRANSPARENT
            window.navigationBarColor = AndroidColor.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.navigationBarDividerColor = AndroidColor.TRANSPARENT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            val dark = isDarkTheme()
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightNavigationBars = !dark
                isAppearanceLightStatusBars = !dark
            }
        }
    }

    private fun isDarkTheme(): Boolean {
        val prefs = requireContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        return when (prefs.getString("theme_mode", "system")) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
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
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                val prefs = remember { requireContext().getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
                val themeMode by prefs.observeKey("theme_mode", "system")
                val systemDark = isSystemInDarkTheme()
                val darkTheme = when (themeMode) {
                    "dark" -> true
                    "light" -> false
                    else -> systemDark
                }
                LumenTheme(darkTheme = darkTheme) {
                    UpdateBottomSheetContent(
                        tagName = tagName,
                        changelog = changelog,
                        apkUrl = apkUrl,
                        gifUrl = parsedGifUrl ?: DEFAULT_GIF_URL,
                        onUpdateClick = { url ->
                            listener?.onUpdateClick(url) ?: UpdateManager(requireContext()).startDownload(requireView(), url)
                        },
                        onLaterClick = {
                            listener?.onLaterClick()
                            dismiss()
                        },
                        onInstallApk = { id ->
                            installApk(requireContext(), id)
                        }
                    )
                }
            }
        }
    }

    private fun installApk(context: Context, id: Long) {
        try {
            val manager = requireNotNull(context.getSystemService(DownloadManager::class.java))
            val apkUri = requireNotNull(manager.getUriForDownloadedFile(id))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    pendingInstallId = id
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    installPermission.launch(intent)
                    return
                }
            }

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            dismiss()
        } catch (e: Exception) {
            Log.e("UpdateBottomSheet", "Failed to install APK", e)
            android.widget.Toast.makeText(
                context,
                "Could not open the installer for this download.",
                android.widget.Toast.LENGTH_LONG
            ).show()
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
    onUpdateClick: (String) -> Long,
    onLaterClick: () -> Unit,
    onInstallApk: (Long) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isCompactHeight = configuration.screenHeightDp < 500
    val maxSheetHeight = (configuration.screenHeightDp * 0.88f).dp
    val bannerHeight = if (isCompactHeight) 0.dp else 156.dp
    val nestedScrollInterop = rememberNestedScrollInteropConnection()

    val currentVersionName = remember(context) {
        try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            packageInfo.versionName ?: "Unknown"
        } catch (_: Exception) {
            "Unknown"
        }
    }
    val localImageLoader = remember(context) {
        coil.ImageLoader.Builder(context.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(coil.decode.ImageDecoderDecoder.Factory())
                } else {
                    add(coil.decode.GifDecoder.Factory())
                }
            }
            .crossfade(true)
            .build()
    }
    DisposableEffect(localImageLoader) {
        onDispose { localImageLoader.shutdown() }
    }

    val prefs = remember(context) { context.getSharedPreferences(UpdateManager.PREFS, Context.MODE_PRIVATE) }
    var downloadId by remember(apkUrl) {
        mutableLongStateOf(
            if (prefs.getString(UpdateManager.DOWNLOAD_URL, null) == apkUrl) {
                prefs.getLong(UpdateManager.DOWNLOAD_ID, -1L)
            } else -1L
        )
    }
    var updateState by remember(apkUrl) {
        mutableStateOf(if (downloadId >= 0) UpdateState.DOWNLOADING else UpdateState.AVAILABLE)
    }
    var progress by remember { mutableFloatStateOf(0f) }
    var bytesDownloaded by remember { mutableLongStateOf(0L) }
    var bytesTotal by remember { mutableLongStateOf(0L) }

    val changelogLines = remember(changelog) {
        changelog.split("\n").filter { line ->
            val trimmed = line.trim()
            trimmed.isNotBlank()
                && !trimmed.startsWith("![")
                && !trimmed.startsWith("<img", ignoreCase = true)
                && !trimmed.startsWith("#")
                && !trimmed.matches(Regex("""^https?://\S+\.(gif|png|jpe?g|webp)(\?.*)?$""", RegexOption.IGNORE_CASE))
                && !trimmed.matches(Regex("""^[-*_]{3,}$"""))
                && !trimmed.startsWith("|")
        }
    }

    // Download Polling Logic
    LaunchedEffect(updateState, downloadId) {
        if (updateState == UpdateState.DOWNLOADING && downloadId != -1L) {
            val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(downloadId)
            var polling = true

            while (polling) {
                val info = withContext(Dispatchers.IO) {
                    try {
                        downloadManager.query(query)?.use { cursor ->
                            if (!cursor.moveToFirst()) null else Triple(
                                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            )
                        }
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                if (info != null) {
                    val (status, downloaded, total) = info
                    bytesDownloaded = downloaded
                    bytesTotal = total
                    progress = if (total > 0) downloaded.toFloat() / total else 0f

                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            updateState = UpdateState.READY_TO_INSTALL
                            polling = false
                        }
                        DownloadManager.STATUS_FAILED -> {
                            updateState = UpdateState.FAILED
                            polling = false
                        }
                        DownloadManager.STATUS_RUNNING,
                        DownloadManager.STATUS_PENDING,
                        DownloadManager.STATUS_PAUSED -> Unit
                    }
                } else {
                    updateState = UpdateState.FAILED
                    polling = false
                }
                if (updateState == UpdateState.FAILED && prefs.getLong(UpdateManager.DOWNLOAD_ID, -1) == downloadId) {
                    prefs.edit().remove(UpdateManager.DOWNLOAD_ID).remove(UpdateManager.DOWNLOAD_URL).apply()
                }
                if (polling) {
                    kotlinx.coroutines.delay(350.milliseconds)
                }
            }
        }
    }

    // Surface extends seamlessly to the bottom edge behind the system navigation bar;
    // navigationBarsPadding() is applied INSIDE the Column so there is never an exposed gap below.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxSheetHeight),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (bannerHeight > 0.dp) {
                var currentGifUrl by remember(gifUrl) { mutableStateOf(gifUrl) }
                var isGifLoading by remember(currentGifUrl) { mutableStateOf(true) }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bannerHeight)
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    AsyncImage(
                        model = currentGifUrl.trim(),
                        contentDescription = "Update Animation",
                        imageLoader = localImageLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onState = { state ->
                            isGifLoading = state !is coil.compose.AsyncImagePainter.State.Success
                            if (state is coil.compose.AsyncImagePainter.State.Error && currentGifUrl != DEFAULT_GIF_URL) {
                                currentGifUrl = DEFAULT_GIF_URL
                            }
                        }
                    )

                    if (isGifLoading) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .shimmerEffect()
                        )
                    }
                }
            }

            // Metadata Row
            Row(
                modifier = Modifier.padding(top = 14.dp),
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
                modifier = Modifier.padding(top = 4.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Version Check Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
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

            Spacer(modifier = Modifier.height(10.dp))

            // Dynamic Content Area: weight(1f, fill = false) guarantees action buttons stay visible and clickable
            when (updateState) {
                UpdateState.AVAILABLE -> {
                    val density = LocalDensity.current
                    val dividerStroke = remember(density) {
                        androidx.compose.ui.graphics.drawscope.Stroke(
                            width = with(density) { 3.dp.toPx() },
                            cap = StrokeCap.Round
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        LinearWavyProgressIndicator(
                            progress = { 1f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            trackColor = Color.Transparent,
                            stroke = dividerStroke,
                            trackStroke = dividerStroke,
                            wavelength = WavyProgressIndicatorDefaults.LinearDeterminateWavelength,
                            amplitude = { _ -> with(density) { 3.dp.toPx() } }
                        )
                    }

                    if (changelogLines.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .nestedScroll(nestedScrollInterop)
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            changelogLines.forEach { line ->
                                val trimmed = line.trim()
                                val primaryColor = MaterialTheme.colorScheme.primary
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
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onLaterClick) {
                            Text(
                                text = "Later",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = {
                                val id = onUpdateClick(apkUrl)
                                downloadId = id
                                updateState = if (id >= 0) UpdateState.DOWNLOADING else UpdateState.FAILED
                            },
                            enabled = apkUrl.isNotBlank(),
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "Update Now",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                UpdateState.DOWNLOADING -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Downloading update...",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.Start)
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
                            val sizeText = if (bytesTotal > 0) {
                                String.format("%.1f MB / %.1f MB", downloadedMb, totalMb)
                            } else {
                                String.format("%.1f MB", downloadedMb)
                            }
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text(
                                text = "${(progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        TextButton(
                            onClick = {
                                if (downloadId != -1L) {
                                    val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                    downloadManager.remove(downloadId)
                                    prefs.edit().remove(UpdateManager.DOWNLOAD_ID).remove(UpdateManager.DOWNLOAD_URL).apply()
                                }
                                updateState = UpdateState.AVAILABLE
                                downloadId = -1L
                                progress = 0f
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(
                                text = "Cancel",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                UpdateState.READY_TO_INSTALL -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "Download Complete!",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(
                                onClick = { onInstallApk(downloadId) },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "Install Now",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                UpdateState.FAILED -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "Download Failed",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(
                                onClick = { updateState = UpdateState.AVAILABLE },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "Try Again",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val DEFAULT_GIF_URL = "https://media4.giphy.com/media/v1.Y2lkPTc5MGI3NjExMmdjaDhpeGd4aHhpc280cHFuajBxa3hoenZiOG5sczUybDB2bDh0MCZlcD12MV9pbnRlcm5hbF9naWZfYnlfaWQmY3Q9Zw/TyCVCdmXJHnK3yHjqy/giphy.gif"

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

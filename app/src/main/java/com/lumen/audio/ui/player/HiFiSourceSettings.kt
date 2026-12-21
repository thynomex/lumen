package com.lumen.audio.ui.player

import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.deezer.DeezerAudioProvider
import com.lumen.audio.data.sourcepool.AudioProviderAccounts
import com.lumen.audio.data.sourcepool.HiFiProvider
import com.lumen.audio.data.sourcepool.SourcePoolAccounts
import com.lumen.audio.data.sourcepool.TidalDeviceAuth
import com.lumen.audio.ui.theme.observeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun HiFiSourceSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("source_pool_lossless_streaming", true)) }
    var showSources by remember { mutableStateOf(false) }
    val prioritySummary = remember(showSources) {
        HiFiProvider.ordered(prefs.getString("lossless_priority_order", null)).joinToString(" → ") { it.label }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            enabled = !enabled
                            prefs.edit().putBoolean("source_pool_lossless_streaming", enabled).apply()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Lossless Audio Streaming",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    "FLAC",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            "Try enabled lossless providers in order before falling back to YouTube Music",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = {
                            enabled = it
                            prefs.edit().putBoolean("source_pool_lossless_streaming", it).apply()
                        }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showSources = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lossless Provider Priority & Accounts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            prioritySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        SourcePoolStatus()
        val offline by prefs.observeKey("offline_only_mode", false)
        SourcePoolAccessCard(offline)
    }
    if (showSources) SourcePicker { showSources = false }
}

@Composable
private fun SourcePoolAccessCard(offline: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasPersonalToken by remember(context) { mutableStateOf<Boolean?>(null) }
    var openPoolTokenDialog by remember { mutableStateOf(false) }
    var savingPoolToken by remember { mutableStateOf(false) }
    var tokenRevision by remember { mutableIntStateOf(0) }
    val counts by SourcePoolAccounts.counts.collectAsState()
    LaunchedEffect(context, tokenRevision) {
        hasPersonalToken = withContext(Dispatchers.IO) { SourcePoolAccounts.hasPersonalToken(context) }
    }
    LaunchedEffect(context, offline, tokenRevision) {
        if (!offline) SourcePoolAccounts.refresh(context)
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text("Source Pool Access", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    when (hasPersonalToken) {
                        true -> "Personal token active"
                        false -> "Community Gateway · Default"
                        null -> "Loading account…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val (tidal, qobuz, deezer) = counts
                if (!offline && tidal + qobuz + deezer > 0) {
                    Text("$tidal TIDAL · $qobuz Qobuz · $deezer Deezer leased",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(enabled = hasPersonalToken != null, onClick = { openPoolTokenDialog = true }) {
                Text(if (hasPersonalToken == true) "Update" else "Connect")
            }
        }
    }
    if (openPoolTokenDialog) {
        var token by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!savingPoolToken) openPoolTokenDialog = false },
            title = { Text("SourcePool Access Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(token, { token = it.trim().take(8192) }, singleLine = true, enabled = !savingPoolToken,
                        label = { Text("API Token") }, placeholder = { Text("atp_...") },
                        visualTransformation = PasswordVisualTransformation())
                    Text("Leave blank to use the Community Gateway.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !savingPoolToken, onClick = {
                    savingPoolToken = true
                    scope.launch {
                        try {
                            SourcePoolAccounts.replacePersonalToken(context, token)
                            hasPersonalToken = token.isNotBlank()
                            tokenRevision++
                            openPoolTokenDialog = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            error = e.localizedMessage ?: "Could not save token"
                        } finally { savingPoolToken = false }
                    }
                }) { Text("Update Token") }
            },
            dismissButton = { TextButton(enabled = !savingPoolToken, onClick = { openPoolTokenDialog = false }) { Text("Close") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcePicker(dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var order by remember { mutableStateOf(HiFiProvider.ordered(prefs.getString("lossless_priority_order", null))) }
    var disabled by remember { mutableStateOf(prefs.getStringSet("lossless_disabled_providers", emptySet()).orEmpty().toSet()) }
    var account by remember { mutableStateOf<HiFiProvider?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun move(index: Int, offset: Int) {
        order = order.toMutableList().apply { add(index + offset, removeAt(index)) }
        prefs.edit().putString("lossless_priority_order", order.joinToString(",") { it.id }).apply()
    }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        contentWindowInsets = { WindowInsets.navigationBars },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Lossless Stream Sources",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Choose provider fallback order and configure linked Hi-Fi accounts",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    order.forEachIndexed { index, source ->
                        val isEnabled = source.id !in disabled
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isEnabled,
                                onCheckedChange = {
                                    disabled = if (it) disabled - source.id else disabled + source.id
                                    prefs.edit().putStringSet("lossless_disabled_providers", disabled).apply()
                                }
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest
                            ) {
                                Text(
                                    text = "#${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = source.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(enabled = index > 0, onClick = { move(index, -1) }) {
                                Icon(Icons.Rounded.ArrowUpward, "Raise ${source.label} priority")
                            }
                            IconButton(enabled = index < order.lastIndex, onClick = { move(index, 1) }) {
                                Icon(Icons.Rounded.ArrowDownward, "Lower ${source.label} priority")
                            }
                        }
                        if (index < order.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        text = "Provider Accounts",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    val accountProviders = listOf(HiFiProvider.DEEZER, HiFiProvider.TIDAL, HiFiProvider.QOBUZ)
                    accountProviders.forEachIndexed { idx, provider ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { account = provider }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudQueue,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = provider.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (idx < accountProviders.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            )
                        }
                    }
                }
            }
        }
    }
    account?.let { source -> SourceAccountDialog(source) { account = null } }
}

@Composable
private fun SourceAccountDialog(provider: HiFiProvider, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var name by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<TidalDeviceAuth.Code?>(null) }
    var membership by remember(provider) { mutableStateOf<String?>(null) }
    var showDeezerBrowser by remember(provider) { mutableStateOf(false) }
    var arlCandidate by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(provider) {
        val account = withContext(Dispatchers.IO) { runCatching { AudioProviderAccounts.read(context, provider.id) }.getOrNull() }
            ?: return@LaunchedEffect
        name = account.optString("name", provider.label)
        val offline = com.lumen.audio.service.PlaybackQolPreferences(context).offlineOnlyMode
        membership = when {
            provider == HiFiProvider.DEEZER && account.has("lossless") ->
                if (account.optBoolean("lossless")) "HiFi · Lossless" else "Standard"
            provider == HiFiProvider.TIDAL && !offline -> try {
                TidalDeviceAuth.membership(context)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            else -> null
        }
    }
    fun action(block: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                status = "The account could not be connected. Check the credentials and try again."
            } finally { busy = false }
        }
    }
    LaunchedEffect(arlCandidate) {
        val arl = arlCandidate ?: return@LaunchedEffect
        if (provider != HiFiProvider.DEEZER || busy) return@LaunchedEffect
        busy = true
        status = null
        try {
            val info = withContext(Dispatchers.IO) { DeezerAudioProvider.verifyArlSuspend(arl) }
            if (info == null) {
                status = "Deezer could not validate this browser session. Keep the sign-in open and try again."
                arlCandidate = null
            } else {
                withContext(Dispatchers.IO) {
                    AudioProviderAccounts.save(context, "deezer", JSONObject()
                        .put("token", arl).put("name", info.name).put("lossless", info.lossless))
                    DeezerAudioProvider.setManualArl(arl, info.lossless)
                }
                name = info.name
                membership = if (info.lossless) "HiFi · Lossless" else "Standard"
                showDeezerBrowser = false
                dismiss()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Deezer could not validate this browser session. Keep the sign-in open and try again."
            arlCandidate = null
        } finally {
            busy = false
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(provider.label) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            name?.let { Text("Connected · $it") }
            membership?.let { Text("Membership · $it", style = MaterialTheme.typography.bodyMedium) }
            if (provider == HiFiProvider.QOBUZ && (BuildConfig.QOBUZ_APP_ID.isBlank() || BuildConfig.QOBUZ_APP_SECRET.isBlank())) {
                Text("This build needs a registered Qobuz application ID and secret to stream with your account.")
            }
            OutlinedTextField(value = token, onValueChange = { token = it.trim().take(8192) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), enabled = !busy,
                label = { Text(if (provider == HiFiProvider.DEEZER) "Account ARL" else "Account access token") })
            if (provider == HiFiProvider.DEEZER) {
                TextButton(enabled = !busy, onClick = { showDeezerBrowser = true }) { Text("Sign in with Deezer") }
            }
            if (provider == HiFiProvider.TIDAL && BuildConfig.TIDAL_CLIENT_ID.isNotBlank()) {
                TextButton(enabled = !busy, onClick = { action {
                    val pending = TidalDeviceAuth.begin()
                    code = pending
                    context.startActivity(Intent(Intent.ACTION_VIEW, pending.verificationUrl.toUri()))
                    TidalDeviceAuth.finish(context, pending)
                    dismiss()
                } }) { Text("Sign in with TIDAL") }
                code?.let { Text("Device code · ${it.userCode}") }
            }
            name?.let {
                TextButton(enabled = !busy, onClick = { action {
                    withContext(Dispatchers.IO) {
                        if (provider == HiFiProvider.TIDAL) TidalDeviceAuth.disconnect(context)
                        else {
                            AudioProviderAccounts.save(context, provider.id, null)
                            if (provider == HiFiProvider.DEEZER) DeezerAudioProvider.setManualArl(null)
                        }
                    }
                    dismiss()
                } }) { Text("Disconnect") }
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(enabled = token.isNotBlank() && !busy, onClick = { action {
        withContext(Dispatchers.IO) {
            when (provider) {
                HiFiProvider.TIDAL -> TidalDeviceAuth.useBearer(context, token)
                HiFiProvider.DEEZER -> {
                    val info = requireNotNull(DeezerAudioProvider.verifyArlSuspend(token))
                    AudioProviderAccounts.save(context, "deezer", JSONObject().put("token", token).put("name", info.name).put("lossless", info.lossless))
                    DeezerAudioProvider.setManualArl(token, info.lossless)
                }
                HiFiProvider.QOBUZ -> AudioProviderAccounts.save(context, "qobuz", JSONObject().put("token", token).put("name", "Qobuz account"))
                else -> error("Unsupported account")
            }
        }
        dismiss()
    } }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Close") } })

    if (showDeezerBrowser && provider == HiFiProvider.DEEZER) {
        Dialog(onDismissRequest = { showDeezerBrowser = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.86f),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(if (busy) "Checking Deezer account" else "Sign in with Deezer", style = MaterialTheme.typography.titleMedium)
                        TextButton(enabled = !busy, onClick = { showDeezerBrowser = false }) { Text("Close") }
                    }
                    status?.let { Text(it, modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
                    AndroidView(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        factory = { webContext ->
                            WebView(webContext).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                CookieManager.getInstance().setAcceptCookie(true)
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        val domains = listOf("https://www.deezer.com", "https://deezer.com", "https://connect.deezer.com")
                                        val arl = domains.asSequence()
                                            .mapNotNull { CookieManager.getInstance().getCookie(it) }
                                            .flatMap { it.split(';').asSequence() }
                                            .map(String::trim)
                                            .firstOrNull { it.startsWith("arl=") }
                                            ?.substringAfter("arl=")
                                            ?.takeIf { it.length >= 20 }
                                        if (arl != null && arlCandidate == null) arlCandidate = arl
                                    }
                                }
                                loadUrl("https://www.deezer.com/login")
                            }
                        }
                    )
                }
            }
        }
    }
}

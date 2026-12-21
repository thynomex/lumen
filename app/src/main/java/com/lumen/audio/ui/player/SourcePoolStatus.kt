package com.lumen.audio.ui.player

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.sourcepool.PREFER_HIGH_FIDELITY
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.awaitResponseText
import com.lumen.audio.ui.theme.observeKey
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

private data class SourceHealth(
    val label: String, val detail: String, val healthy: Boolean, val premium: Int?, val uptime: Double?
)

private fun sourceMetrics(premium: Int?, uptime: Double?) = listOfNotNull(
    premium?.let { "$it premium" },
    uptime?.let { "%.1f%% uptime".format(it) }
).joinToString(" • ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourcePoolStatus() {
    var open by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text("Source Pool", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Inspect live community gateway & lossless source health",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    val context = LocalContext.current
    val settings = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val preferFidelity by settings.observeKey(PREFER_HIGH_FIDELITY, true)
    SettingSwitch("Prefer higher fidelity",
        "With High quality, USB or bit-perfect playback, try hi-res providers first and use lossy tracks only as a fallback.",
        preferFidelity) { settings.edit().putBoolean(PREFER_HIGH_FIDELITY, it).apply() }
    if (!open) return

    val offline by settings.observeKey("offline_only_mode", false)
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var generatedAt by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(emptyList<SourceHealth>()) }
    val endpoint = remember {
        BuildConfig.COMMUNITY_GATEWAY_URL.toHttpUrlOrNull()?.takeIf { it.isHttps }?.newBuilder()
            ?.addPathSegments("api/status")?.build()
    }

    LaunchedEffect(offline, refresh) {
        rows = emptyList()
        errorMessage = null
        generatedAt = null
        when {
            offline -> errorMessage = "Unavailable in offline mode"
            endpoint == null -> errorMessage = "This build has no community gateway configured."
            else -> {
                loading = true
                try {
                    val request = Request.Builder().url(endpoint).header("Accept", "application/json").build()
                    val json = JSONObject(SharedHttpClients.api.newCall(request).awaitResponseText())
                    val categories = json.getJSONArray("categories")
                    rows = (0 until categories.length()).mapNotNull { index ->
                        val row = categories.optJSONObject(index) ?: return@mapNotNull null
                        val alive = row.optInt("alive")
                        val total = row.optInt("total")
                        val health = row.optString("health", "unknown")
                        SourceHealth(
                            label = row.optString("label").ifBlank { row.optString("service") },
                            detail = "$alive of $total available • $health",
                            healthy = alive > 0,
                            premium = row.optInt("premium", -1).takeIf { it >= 0 },
                            uptime = row.optDouble("uptimePct", Double.NaN).takeIf { it in 0.0..100.0 }
                        )
                    }
                    generatedAt = json.optString("generatedAt").takeIf { it.isNotBlank() }
                    if (rows.isEmpty()) errorMessage = "The gateway returned no source categories."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    errorMessage = e.localizedMessage ?: "Could not load source pool status"
                } finally {
                    loading = false
                }
            }
        }
    }

    // Dedicated Full-Screen Source Pool view (matching official 1.8.2)
    Dialog(
        onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            topBar = {
                TopAppBar(
                    title = { Text("Source Pool", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = { open = false }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (endpoint != null && !offline) {
                            IconButton(enabled = !loading, onClick = { refresh++ }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator()
                                Text("Checking source pool status…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    errorMessage != null -> {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Rounded.CloudQueue, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
                                Text("Gateway Status Unavailable", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(errorMessage.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (endpoint != null && !offline) {
                                    Button(onClick = { refresh++ }, shape = CircleShape) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        generatedAt?.let { ts ->
                            Text("Updated: $ts", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val summary = sourceMetrics(
                            rows.mapNotNull { it.premium }.takeIf { it.isNotEmpty() }?.sum(),
                            rows.mapNotNull { it.uptime }.takeIf { it.isNotEmpty() }?.average()
                        )
                        if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.titleMedium)
                        rows.forEach { row ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(2.dp))
                                        Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        val metrics = sourceMetrics(row.premium, row.uptime)
                                        if (metrics.isNotBlank()) Text(metrics, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = if (row.healthy) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
                                    ) {
                                        Text(
                                            text = if (row.healthy) "Online" else "Degraded",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (row.healthy) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.lumen.audio.ui.lastfm

import com.lumen.audio.model.ArtistCredit
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.foundation.clickable
import com.lumen.audio.data.lastfm.browserUrl
import com.lumen.audio.data.lastfm.sameRecording
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lumen.audio.data.lastfm.LastFmPeriod
import com.lumen.audio.data.lastfm.LastFmTrack
import com.lumen.audio.viewmodel.LastFmViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LastFmScreen(viewModel: LastFmViewModel = viewModel(), onBack: () -> Unit = {}) {
    val connected by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val username by viewModel.username.collectAsStateWithLifecycle()
    val avatar by viewModel.avatarUrl.collectAsStateWithLifecycle()
    val count by viewModel.scrobbleCount.collectAsStateWithLifecycle()
    val pending by viewModel.pendingScrobblesCount.collectAsStateWithLifecycle()
    val hasCredentials by viewModel.hasApiCredentials.collectAsStateWithLifecycle()
    val loading by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.errorMessage.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val period by viewModel.topTracksPeriod.collectAsStateWithLifecycle()
    val recent by viewModel.recentTracks.collectAsStateWithLifecycle()
    val loved by viewModel.lovedTracks.collectAsStateWithLifecycle()
    val top by viewModel.topTracks.collectAsStateWithLifecycle()
    var setup by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    val tracks = when (selectedTab) { 1 -> top; 2 -> loved; else -> recent }
    val accent = Color(0xFFE44852)

    Scaffold(topBar = {
        TopAppBar(title = { Text("Last.fm", fontWeight = FontWeight.Bold) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }, actions = {
            if (connected) IconButton(onClick = { viewModel.refreshAll() }, enabled = !loading) { Icon(Icons.Default.Refresh, "Refresh Last.fm") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (loading) item(key = "loading", contentType = "status") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { message -> item(key = "error", contentType = "status") {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = viewModel::clearError) { Icon(Icons.Default.Close, "Dismiss error") }
                    }
                }
            } }
            item(key = "profile", contentType = "hero") {
                Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("YOUR LISTENING, REMEMBERED", style = MaterialTheme.typography.labelMedium, color = accent)
                        if (connected) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.MusicNote, null, tint = accent)
                                    AsyncImage(model = avatar, contentDescription = "$username profile picture", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
                                Column {
                                    Text(username, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("%,d scrobbles".format(count), style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                AssistChip(onClick = { viewModel.flushPendingScrobbles() }, label = { Text("$pending queued") })
                                OutlinedButton(onClick = { viewModel.flushPendingScrobbles() }, enabled = pending > 0 && !loading) { Text("Flush now") }
                            }
                            TextButton(onClick = { confirmLogout = true }) { Text("Disconnect Last.fm") }
                        } else {
                            Text("Make every listen count.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            Text("Save your listening history to your own Last.fm account. Offline plays wait safely on this device.")
                            Button(onClick = { if (hasCredentials) login = true else setup = true }, enabled = !loading) { Text(if (hasCredentials) "Sign in" else "Set up Last.fm") }
                        }
                    }
                }
            }
            item(key = "credentials", contentType = "setup") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (hasCredentials) "Last.fm API configured" else "Bring your own API credentials", style = MaterialTheme.typography.titleMedium)
                    Text("To use a personal API account, create one at Last.fm and enter its API key and shared secret.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { setup = true }, enabled = !loading) { Text(if (hasCredentials) "Replace API credentials" else "API setup instructions") }
                }
            }
            if (connected) {
                item(key = "settings", contentType = "settings") { ScrobblerSettings(viewModel) }
                item(key = "tabs", contentType = "tabs") {
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        listOf("Recent", "Top", "Loved").forEachIndexed { index, label ->
                            Tab(selected = selectedTab == index, onClick = { viewModel.setSelectedTab(index) }, text = { Text(label) })
                        }
                    }
                }
                if (selectedTab == 1) item(key = "periods", contentType = "filters") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LastFmPeriod.entries.forEach { option -> FilterChip(selected = period == option, onClick = { viewModel.setTopTracksPeriod(option) }, label = { Text(option.label) }) }
                    }
                }
                if (tracks.isEmpty()) item(key = "empty", contentType = "status") {
                    Text(if (loading) "Loading your listening history..." else "No tracks to show yet. Play something you love.", Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                itemsIndexed(tracks, key = { index, track -> "$selectedTab:${period.wireValue}:${track.artist}:${track.name}:${track.playedAtSec}:$index" }, contentType = { _, _ -> "track" }) { index, track ->
                    val isLoved = selectedTab == 2 || track.isLoved || loved.any { it.sameRecording(track) }
                    LastFmTrackRow(track, if (selectedTab == 1) index + 1 else null, isLoved, !loading) {
                        viewModel.setLoved(track, !isLoved)
                    }
                }
            }
            item(key = "bottom", contentType = "spacer") { Spacer(Modifier.height(24.dp)) }
        }
    }
    if (setup) ApiSetupDialog(onDismiss = { setup = false }, onSave = { apiKey, secret -> viewModel.saveCustomApiCredentials(apiKey, secret); setup = false })
    if (login && hasCredentials) LoginDialog(viewModel, onDismiss = { login = false })
    if (confirmLogout) AlertDialog(onDismissRequest = { confirmLogout = false }, title = { Text("Disconnect Last.fm?") },
        text = { Text("Pending scrobbles and cached profile data will be removed from this device. Your API credentials stay encrypted for next time.") },
        confirmButton = { TextButton(onClick = { confirmLogout = false; viewModel.logout() }) { Text("Disconnect") } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancel") } })
}

@Composable
private fun ScrobblerSettings(viewModel: LastFmViewModel) {
    val scrobbling by viewModel.isScrobblingEnabled.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.isNowPlayingEnabled.collectAsStateWithLifecycle()
    val syncLoved by viewModel.isSyncLovedTracks.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.isWifiOnly.collectAsStateWithLifecycle()
    val threshold by viewModel.thresholdPercent.collectAsStateWithLifecycle()
    var slider by remember(threshold) { mutableFloatStateOf(threshold.toFloat()) }
    Card(shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Scrobbler settings", style = MaterialTheme.typography.titleLarge)
            SettingRow("Enable scrobbling", "Send completed listens to Last.fm", scrobbling, viewModel::setScrobblingEnabled)
            SettingRow("Now Playing", "Show the track you are listening to", nowPlaying, viewModel::setNowPlayingEnabled)
            SettingRow("Sync loved tracks", "Send love and unlove changes", syncLoved, viewModel::setSyncLovedTracks)
            SettingRow("Wi-Fi only", "Keep queued plays off mobile data", wifiOnly, viewModel::setWifiOnly)
            HorizontalDivider()
            Text("Scrobble after ${slider.roundToInt()}%", style = MaterialTheme.typography.titleSmall)
            Slider(value = slider, onValueChange = { slider = it }, valueRange = 30f..100f, steps = 13,
                onValueChangeFinished = { viewModel.setThresholdPercent(slider.roundToInt()) })
            Text("Tracks must be at least 30 seconds long. The listening threshold never exceeds 4 minutes.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LastFmTrackRow(track: LastFmTrack, rank: Int?, loved: Boolean, enabled: Boolean, toggle: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val url = remember(track.url) { track.browserUrl() }
    val open = if (url != null) Modifier.clickable {
        runCatching { uriHandler.openUri(url) }.onFailure {
            com.lumen.audio.ui.SnackbarController.showMessage("Couldn’t open this Last.fm track")
        }
    } else Modifier
    Row(Modifier.fillMaxWidth().then(open), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (rank != null) Text(rank.toString(), style = MaterialTheme.typography.titleMedium)
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MusicNote, null)
            val context = androidx.compose.ui.platform.LocalContext.current
            val artwork by androidx.compose.runtime.produceState(track.artworkUrl, track) {
                if ((track.artworkUrl.isNullOrBlank() || track.artworkUrl.contains("2a96cbd8b46e442fc41c2b86b821562f")) &&
                    !com.lumen.audio.data.personalization.ContentFilterStore.getInstance(context).state.value.offlineOnlyMode) {
                    value = com.lumen.audio.data.lastfm.LastFmArtwork.resolve(track)
                }
            }
            AsyncImage(model = artwork, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(track.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ArtistCredit.display(track.artist), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (track.isNowPlaying) Text("Playing now", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            else if (rank != null) Text("${track.playCount} plays", style = MaterialTheme.typography.labelSmall)
            else track.playedAtSec?.takeIf { it > 0 }?.let { timestamp ->
                Text(android.text.format.DateUtils.getRelativeTimeSpanString(timestamp * 1000L,
                    System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        IconButton(enabled = enabled && track.artist.isNotBlank(), onClick = toggle) {
            Icon(if (loved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                if (loved) "Unlove ${track.name}" else "Love ${track.name}",
                tint = if (loved) Color(0xFFE44852) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SecretField(value: String, onValueChange: (String) -> Unit, label: String, hidden: Boolean = true) {
    OutlinedTextField(value = value, onValueChange = onValueChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (hidden) KeyboardType.Password else KeyboardType.Text))
}

@Composable
private fun ApiSetupDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var apiKey by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    AlertDialog(onDismissRequest = onDismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn), title = { Text("Your Last.fm API account") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("1. Open Last.fm's API account page and sign in.\n2. Create an application for your personal use.\n3. Copy its API key and shared secret here.")
            TextButton(onClick = { runCatching { uriHandler.openUri("https://www.last.fm/api/account/create") } }) { Text("Open Last.fm API setup") }
            SecretField(apiKey, { apiKey = it }, "API key")
            SecretField(secret, { secret = it }, "Shared secret")
            Text("Both values are encrypted with Android Keystore. Replacing them disconnects the current session and clears its pending queue.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = apiKey.isNotBlank() && secret.isNotBlank(), onClick = { onSave(apiKey, secret); apiKey = ""; secret = "" }) { Text("Save securely") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun LoginDialog(viewModel: LastFmViewModel, onDismiss: () -> Unit) {
    var mode by remember { mutableIntStateOf(0) }
    var username by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    var webLogin by remember { mutableStateOf(false) }
    if (webLogin) {
        LastFmWebLogin(viewModel.getAuthUrl(), onCancel = { webLogin = false }, onToken = {
            viewModel.loginWithToken(it)
            onDismiss()
        })
        return
    }
    AlertDialog(onDismissRequest = onDismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn), title = { Text("Connect to Last.fm") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Password", "Web token", "Session key").forEachIndexed { index, title ->
                    FilterChip(selected = mode == index, onClick = { mode = index; value = "" }, label = { Text(title) })
                }
            }
            when (mode) {
                0 -> { SecretField(username, { username = it }, "Username", hidden = false); Text("Your password is sent only to Last.fm over HTTPS and is never stored.", style = MaterialTheme.typography.bodySmall) }
                1 -> { TextButton(onClick = { webLogin = true }) { Text("Sign in with Last.fm") }
                    TextButton(onClick = { runCatching { uriHandler.openUri(viewModel.getAuthUrl()) } }) { Text("Use external browser and paste token") } }
                else -> Text("Paste an existing session key issued to your API application. Last.fm will verify the account before connecting.")
            }
            SecretField(value, { value = it }, when (mode) { 0 -> "Password"; 1 -> "Web auth token"; else -> "Session key" })
        }
    }, confirmButton = { TextButton(enabled = value.isNotBlank() && (mode != 0 || username.isNotBlank()), onClick = {
        when (mode) { 0 -> viewModel.loginWithCredentials(username, value); 1 -> viewModel.loginWithToken(value); else -> viewModel.loginWithSessionKey(value) }
        value = ""; username = ""; onDismiss()
    }) { Text("Connect") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

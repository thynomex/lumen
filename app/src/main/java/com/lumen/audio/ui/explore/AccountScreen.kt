package com.lumen.audio.ui.explore

import com.lumen.audio.model.ArtistCredit
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import com.lumen.audio.data.spotify.SpotifyAuthState
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.viewmodel.SpotifyViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.UserProfile
import com.lumen.audio.viewmodel.AccountViewModel

/**
 * Dedicated account portal presenting library details and core auth instrumentation 
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    viewModel: AccountViewModel,
    onBack: () -> Unit,
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit = { _, _, _ -> },
    onNavigateToSignIn: () -> Unit = {}
) {
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val context = LocalContext.current
    var showAccountSwitcher by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (AccountManager.isLoggedIn(context)) {
            viewModel.refreshAll()
        }
    }
    
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text("Account Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    if (AccountManager.isLoggedIn(context)) {
                        IconButton(onClick = { showAccountSwitcher = true }) {
                            Icon(Icons.Default.SwitchAccount, contentDescription = "Switch account or channel")
                        }
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        Box(modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .background(MaterialTheme.colorScheme.surface)) {
            AccountSettingsSection(
                viewModel = viewModel,
                userProfile = userProfile,
                history = history,
                onSongClick = onSongClick,
                onClose = onBack,
                onNavigateToSignIn = onNavigateToSignIn
            )
            if (showAccountSwitcher) {
                AccountSwitcherBottomSheet(
                    viewModel = viewModel,
                    onDismissRequest = { showAccountSwitcher = false },
                    onAddAccount = {
                        showAccountSwitcher = false
                        onNavigateToSignIn()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AccountSettingsSection(
    viewModel: AccountViewModel,
    userProfile: UserProfile?,
    history: List<OnlineSong> = emptyList(),
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit = { _, _, _ -> },
    onClose: () -> Unit,
    onNavigateToSignIn: () -> Unit = {}
) {
    val context = LocalContext.current
    val isLoggedIn = remember(userProfile) { AccountManager.isLoggedIn(context) }
    val accountName = userProfile?.name ?: AccountManager.getAccountName(context)
    val token = remember { AccountManager.getAuthCookie(context) ?: "No persistent credentials detected" }
    
    var syncEnabled by remember { mutableStateOf(AccountManager.isSyncEnabled(context)) }
    var showTokenAlert by remember { mutableStateOf(false) }

    androidx.compose.foundation.lazy.LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLoggedIn && !userProfile?.avatarUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = userProfile!!.avatarUrl,
                            contentDescription = "Profile Picture",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Default.PersonOutline,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = accountName,
                    style = MaterialTheme.typography.headlineMedium.copy(letterSpacing = (-0.5).sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val spotifyVm: SpotifyViewModel = viewModel()
                val spotifyAuth by spotifyVm.authState.collectAsStateWithLifecycle()
                val spotifyName by spotifyVm.accountName.collectAsStateWithLifecycle()
                val isSpotifyConnected = spotifyAuth == SpotifyAuthState.Connected
                val statusSubtitle = when {
                    isLoggedIn && isSpotifyConnected -> "YouTube Music & Spotify Connected"
                    isLoggedIn -> userProfile?.email ?: "YouTube Music Connected"
                    isSpotifyConnected -> "Spotify Connected"
                    else -> null
                }
                if (statusSubtitle != null) {
                    Text(
                        text = statusSubtitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        // Connected Accounts dual cards (YouTube Music + Spotify) matching official 1.8.2
        item(key = "connected_accounts_cards") {
            val spotifyVm: SpotifyViewModel = viewModel()
            val spotifyAuth by spotifyVm.authState.collectAsStateWithLifecycle()
            val spotifyName by spotifyVm.accountName.collectAsStateWithLifecycle()
            val isSpotifyConnected = spotifyAuth == SpotifyAuthState.Connected
            fun copySecret(label: String, value: String?) {
                if (value.isNullOrBlank()) {
                    SnackbarController.showMessage("No $label available")
                    return
                }
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                SnackbarController.showMessage("Copied $label")
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Connected Accounts",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                // YouTube Music card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF3A1C1E).copy(alpha = if (isLoggedIn) 0.55f else 0.25f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("YouTube Music", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Surface(
                                    shape = CircleShape,
                                    color = if (isLoggedIn) Color(0xFFFF4E45).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = if (isLoggedIn) "Connected" else "Disconnected",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLoggedIn) Color(0xFFFF8A84) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isLoggedIn) (userProfile?.name ?: userProfile?.email ?: "Signed in") else "Tap Sign In below to connect",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isLoggedIn) {
                            IconButton(onClick = { copySecret("YouTube cookie", AccountManager.getAuthCookie(context)) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy YouTube Cookie")
                            }
                            IconButton(onClick = { viewModel.logout() }) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = "Disconnect YouTube", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                // Spotify card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF143622).copy(alpha = if (isSpotifyConnected) 0.55f else 0.25f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Spotify", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Surface(
                                    shape = CircleShape,
                                    color = if (isSpotifyConnected) Color(0xFF1DB954).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = if (isSpotifyConnected) "Connected" else "Disconnected",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSpotifyConnected) Color(0xFF69F0AE) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isSpotifyConnected) (spotifyName ?: "Spotify session active") else "Connect in Settings → Account & Sync",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isSpotifyConnected) {
                            IconButton(onClick = {
                                val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                                copySecret("Spotify token", prefs.getString("spotify_sp_dc", null) ?: spotifyName)
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Spotify Token")
                            }
                            IconButton(onClick = { spotifyVm.logout() }) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = "Disconnect Spotify", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item {
                Column {
                    Text(
                        text = "Recent Listening History", 
                        style = MaterialTheme.typography.titleLarge, 
                        fontWeight = FontWeight.Bold, 
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        this.itemsIndexed(
                            items = history,
                            key = { index, song -> "acct-hist-${song.videoId}-$index" },
                            contentType = { _, _ -> "history_card" }
                        ) { index, song ->
                            Column(
                                modifier = Modifier
                                    .width(140.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSongClick(song, history, index) }
                            ) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    if (!song.thumbnailUrl.isNullOrEmpty()) {
                                        AsyncImage(
                                            model = song.thumbnailUrl,
                                            contentDescription = song.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.MusicNote, null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = ArtistCredit.display(song.artist),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                ListItem(
                    onClick = {
                        val next = !syncEnabled
                        syncEnabled = next
                        viewModel.toggleSync(next)
                    },
                    leadingContent = { Icon(Icons.Default.CloudSync, null) },
                    trailingContent = {
                        Switch(checked = syncEnabled, onCheckedChange = null)
                    },
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    content = {
                        Column {
                            Text("Sync Playlists", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleMedium)
                            Text("Auto-update library states with remote servers", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                )

                ListItem(
                    onClick = { showTokenAlert = true },
                    leadingContent = { Icon(Icons.Default.VpnKey, null) },
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    content = {
                        Column {
                            Text("Diagnostics Tool", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleMedium)
                            Text("Inspect background security context", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
            
            if (isLoggedIn) {
                Button(
                    onClick = { viewModel.logout(); onClose() },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Icon(Icons.Default.PowerSettingsNew, null)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Disconnect Account", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onNavigateToSignIn,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.AutoMirrored.Filled.Login, null)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Sign In to YouTube Music", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showTokenAlert) {
        AlertDialog(
            onDismissRequest = { showTokenAlert = false },
            title = { Text("Authentication Signature") },
            text = { Text(token, fontSize = 11.sp, style = MaterialTheme.typography.labelSmall) },
            confirmButton = {
                TextButton(onClick = { showTokenAlert = false }) { Text("Done") }
            }
        )
    }
}


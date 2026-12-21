package com.lumen.audio.ui.explore

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.viewmodel.AccountViewModel
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleSignInScreen(
    accountViewModel: AccountViewModel,
    onSignInSuccess: () -> Unit,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    isOnboarding: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }
    var showManualCookieSheet by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign In with Google", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        if (Build.VERSION.SDK_INT in 31..32) {
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                        
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                val cookieManager = CookieManager.getInstance()
                                val cookies = cookieManager.getCookie("https://music.youtube.com")
                                if (cookies != null && cookies.contains("SAPISID") && cookies.contains("HSID") && !isLoading) {
                                    isLoading = true
                                    scope.launch {
                                        // Save credentials and set cookie
                                        accountViewModel.onLoggedIn(cookies)
                                        
                                        // Fetch user profile to get username
                                        val result = YouTubeMusic.accountProfile()
                                        val username = result.getOrNull()?.name ?: "Connected User"
                                        
                                        if (!isOnboarding) {
                                            com.lumen.audio.ui.SnackbarController.showMessage("Login Successful: $username")
                                        }
                                        onSignInSuccess()
                                    }
                                }
                            }
                        }
                        loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=https://music.youtube.com/")
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            if (!isLoading) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
                    tonalElevation = 4.dp
                ) {
                    TextButton(onClick = { showManualCookieSheet = true }) {
                        Text("Manual cookie sign-in")
                    }
                }
            }
        }
    }

    if (showManualCookieSheet) {
        YouTubeManualCookieSheet(
            accountViewModel = accountViewModel,
            onDismissRequest = { showManualCookieSheet = false },
            onLoginSuccess = { profileName ->
                showManualCookieSheet = false
                if (!isOnboarding) com.lumen.audio.ui.SnackbarController.showMessage("Login successful: $profileName")
                onSignInSuccess()
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YouTubeManualCookieSheet(
    accountViewModel: AccountViewModel,
    onDismissRequest: () -> Unit,
    onLoginSuccess: (String) -> Unit
) {
    val context = LocalContext.current
    var cookie by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val normalized = remember(cookie) { com.lumen.audio.data.innertube.AccountManager.parseAndNormalizeCookie(cookie) }
    val valid = remember(normalized) { com.lumen.audio.data.innertube.AccountManager.hasEssentialCookies(normalized) }

    ModalBottomSheet(onDismissRequest = onDismissRequest) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Manual YouTube Music login", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Paste a Cookie header or SAPISID from a browser session. Lumen checks the session before saving it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = cookie,
                onValueChange = { cookie = it.take(16_384); error = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Cookie header or SAPISID") },
                placeholder = { Text("SAPISID=…; HSID=…") },
                visualTransformation = PasswordVisualTransformation(),
                minLines = 2,
                maxLines = 4,
                enabled = !busy
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                    if (pasted.isNotBlank()) cookie = pasted else error = "The clipboard is empty."
                }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Paste")
                }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = onDismissRequest) { Text("Cancel") }
                Button(enabled = valid && !busy, onClick = {
                    busy = true
                    error = null
                    accountViewModel.loginWithManualCookie(cookie) { result ->
                        busy = false
                        result.onSuccess { onLoginSuccess(it.name.ifBlank { "Connected User" }) }
                            .onFailure { error = it.message?.take(220) ?: "The cookie could not be validated." }
                    }
                }) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (busy) "Checking" else "Connect")
                }
            }
        }
    }
}

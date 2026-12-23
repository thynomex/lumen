@file:Suppress("DEPRECATION")

package com.lumen.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.View
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.onGloballyPositioned
import com.lumen.audio.ui.components.navigationEnter
import com.lumen.audio.ui.components.navigationExit
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.util.LocalSongResolver
import com.lumen.audio.service.AudioPlaybackService
import com.lumen.audio.ui.EffectsScreenEntryPoint
import com.lumen.audio.ui.PlayerBottomSheetCompose
import com.lumen.audio.ui.SettingsScreenContent
import com.lumen.audio.ui.TagEditorScreenEntryPoint
import com.lumen.audio.ui.explore.ExploreScreen
import com.lumen.audio.ui.explore.GoogleSignInScreen
import com.lumen.audio.ui.library.LibraryScreen
import com.lumen.audio.ui.theme.LumenTheme
import com.lumen.audio.ui.theme.observeKey
import com.lumen.audio.ui.animation.AppMotion
import com.lumen.audio.ui.onboarding.OnboardingScreen
import android.content.Context
import com.lumen.audio.update.GitHubReleaseClient
import com.lumen.audio.update.UpdateManager
import com.lumen.audio.update.VersionUtils
import com.lumen.audio.viewmodel.ExploreViewModel
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private val playerViewModel: PlayerSharedViewModel by viewModels()
    private val exploreViewModel: ExploreViewModel by viewModels()

    private var navController: NavController? = null
    private var popFrom = -1

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            popFrom = if (event.x > window.decorView.width / 2f) 1 else -1
        }
        return super.dispatchTouchEvent(event)
    }

    private var previousDestination = "explore"
    private var isNavigating = false

    var audioService: AudioPlaybackService? = null
    var isServiceBound = false
    private var serviceBindingRequested = false
    private var externalPlaybackJob: Job? = null
    private var firstFrameDrawn = false
    private var deferredStartupDone = false
    private var motionScaleObserver: android.database.ContentObserver? = null
    @Volatile private var systemBarsConfigured = false
    private var configuredDarkTheme: Boolean? = null
    lateinit var updateManager: UpdateManager

    var isBottomNavVisible by mutableStateOf(true)
        private set

    fun hideBottomNavWithAnimation() {
        isBottomNavVisible = false
    }

    fun showBottomNavWithAnimation() {
        isBottomNavVisible = true
    }

    private val serviceConnection = object : ServiceConnection {
        @RequiresApi(Build.VERSION_CODES.Q)
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            Log.d(TAG, "Service connected")
            val binder = service as? AudioPlaybackService.LocalBinder
            audioService = binder?.getService()
            isServiceBound = true
            audioService?.let {
                playerViewModel.audioService = it
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.d(TAG, "Service disconnected")
            isServiceBound = false
            audioService = null
            playerViewModel.audioService = null
            // Android retains the registered binding and reconnects it automatically.
        }

        override fun onBindingDied(name: ComponentName?) {
            releaseServiceBinding()
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) ensureServiceRunning()
        }

        override fun onNullBinding(name: ComponentName?) {
            releaseServiceBinding()
        }
    }

    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        updateManager = UpdateManager(this)
        val appSettings = getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        AppMotion.syncFromPrefs(appSettings)
        motionScaleObserver = AppMotion.followSystemScale(this)
        val motionRecomposer = window.decorView.createLifecycleAwareWindowRecomposer(
            AppMotion.durationScale,
            lifecycle
        )
        playerViewModel.onRequestAudioServiceBind = {
            if (firstFrameDrawn || isExternalPlaybackIntent(intent)) startAudioService()
        }

        // The ViewModel restores playback once in its own initialization.
        // Permissions are now handled in Onboarding Screen

        setContent(parent = motionRecomposer) {
            val prefs = remember { getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
            val animationsEnabled by prefs.observeKey(AppMotion.KEY_ANIMATIONS_ENABLED, true)
            val animationSpeed by prefs.observeKey(AppMotion.KEY_ANIMATION_SPEED, 1f)
            val elementBlurEnabled by prefs.observeKey(AppMotion.KEY_ELEMENT_BLUR, true)
            LaunchedEffect(animationsEnabled, animationSpeed, elementBlurEnabled) {
                AppMotion.enabled = animationsEnabled
                AppMotion.speed = animationSpeed.coerceIn(0.5f, 2f)
                AppMotion.elementBlur = elementBlurEnabled
            }
            val themeMode by prefs.observeKey("theme_mode", "system")
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val isDarkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            LaunchedEffect(isDarkTheme) {
                setupSystemBars(isDarkTheme)
            }

            val albumArtThemeEnabled by prefs.observeKey("dynamic_album_theme", true)
            val dynamicAlbumColor = if (albumArtThemeEnabled) {
                val currentSongMetadata by playerViewModel.currentSongSnapshot.collectAsStateWithLifecycle()
                val dynamicThemeSeed by playerViewModel.dynamicThemeSeed.collectAsStateWithLifecycle()
                val playerBackgroundColor by playerViewModel.playerBackgroundColor.collectAsStateWithLifecycle()
                val candidate = dynamicThemeSeed ?: playerBackgroundColor.takeIf { it != 0xFF0F0F0F.toInt() && it != 0xFF0A0B0E.toInt() }
                candidate.takeIf { currentSongMetadata.value != null }
            } else null

            LumenTheme(darkTheme = isDarkTheme, dynamicAlbumColor = dynamicAlbumColor) {
                com.lumen.audio.ui.settings.PreviousCrashReport()
                val hideNavLabels by prefs.observeKey("hide_nav_labels", false)
                val dynamicNavStyle by prefs.observeKey("dynamic_nav_style", false)
                val legacyOptics by prefs.observeKey("nav_bar_blur_option", "blur")
                val glassQualityPref by prefs.observeKey("glass_quality", com.lumen.audio.ui.player.PlayerAppearancePrefs.legacyGlassQuality(legacyOptics))
                val navStyle by prefs.observeKey("nav_style", "")
                val slideOnScroll by prefs.observeKey("slide_nav_on_scroll", true)
                val tabBlur by prefs.observeKey("tab_switch_blur", false)
                val routeBlur by prefs.observeKey("navigation_blur", false)
                val glassQuality = when (glassQualityPref) {
                    "off" -> com.lumen.audio.ui.theme.GlassQuality.Off
                    "liquid" -> com.lumen.audio.ui.theme.GlassQuality.LiquidGlass
                    else -> com.lumen.audio.ui.theme.GlassQuality.Balanced
                }
                val adaptiveInfo = com.lumen.audio.ui.components.rememberSpatialAdaptiveInfo()
                val floating = com.lumen.audio.ui.components.GlassNavigationDefaults.isFloating(navStyle, glassQualityPref)
                val glass = com.lumen.audio.ui.components.rememberNavigationGlass(glassQuality, floating)
                val hasSeenOnboarding by prefs.observeKey("has_seen_onboarding_1_8", false)

                val navDestinations = com.lumen.audio.ui.components.GlassNavigationDefaults.destinations
                val topLevelRoutes = remember { setOf("explore", "spotify", "library", "effects", "settings") }

                val currentNavController = rememberNavController()
                var showSpatialSplash by rememberSaveable { mutableStateOf(true) }
                com.lumen.audio.ui.settings.ReleaseStartupPrompts(hasSeenOnboarding,
                    onSpotify = { currentNavController.navigate("spotify_login") },
                    onAccount = {
                        currentNavController.navigate("settings") { launchSingleTop = true }
                        currentNavController.currentBackStackEntry?.savedStateHandle?.set("open_account_settings", true)
                    })
                LaunchedEffect(currentNavController) {
                    navController = currentNavController
                    handleIntent(intent)
                }

                val navigateTopLevel: (String) -> Unit = remember(currentNavController, exploreViewModel) {
                    { route ->
                        if (route == "explore") {
                            exploreViewModel.resetToHome()
                        }
                        if (currentNavController.currentDestination?.route != route) {
                            currentNavController.navigate(route) {
                                popUpTo(currentNavController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                }

                var editingSong by remember { mutableStateOf<SongItem?>(null) }
                var isInSettingsSubScreen by remember { mutableStateOf(false) }
                val navBackStackEntry by currentNavController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route
                LaunchedEffect(currentRoute) {
                    if (currentRoute != "settings") isInSettingsSubScreen = false
                }
                val showTopLevelNav = currentRoute in topLevelRoutes && !isInSettingsSubScreen
                val webViewRoutes = remember { setOf("spotify_login", "google_signin") }
                val density = LocalDensity.current
                val transitionBlur = remember { androidx.compose.animation.core.Animatable(0f) }
                val transitionBlurRadius = remember { mutableStateOf<Float?>(null) }
                val playerExpansionFractionState = playerViewModel.playerExpansionFraction.collectAsStateWithLifecycle()
                val isPlayerCollapsed by remember(playerExpansionFractionState) {
                    derivedStateOf { playerExpansionFractionState.value < 0.1f }
                }
                val reducedMotion = com.lumen.audio.ui.components.rememberReducedMotion() || !AppMotion.enabled
                LaunchedEffect(currentRoute, tabBlur, routeBlur, reducedMotion) {
                    if (Build.VERSION.SDK_INT < 31 || currentRoute in webViewRoutes) {
                        transitionBlur.snapTo(0f)
                        transitionBlurRadius.value = null
                        return@LaunchedEffect
                    }
                    if (!reducedMotion && currentRoute != null && currentRoute !in webViewRoutes && (if (showTopLevelNav) tabBlur else routeBlur)) {
                        transitionBlur.snapTo(9f)
                        transitionBlur.animateTo(0f, tween(220))
                    } else transitionBlur.snapTo(0f)
                }
                LaunchedEffect(transitionBlur, currentRoute, webViewRoutes) {
                    snapshotFlow { transitionBlur.value }.collect { blur ->
                        transitionBlurRadius.value = blur.takeIf {
                            Build.VERSION.SDK_INT >= 31 && currentRoute !in webViewRoutes && it >= 0.5f
                        }
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    com.lumen.audio.ui.theme.LocalAppHazeState provides glass.hazeState,
                    com.lumen.audio.ui.theme.LocalAppBackdrop provides glass.backdrop
                ) {
                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (adaptiveInfo.useNavigationRail) {
                            playerViewModel.setBottomNavHeight(0f)
                        } else {
                            val density = LocalDensity.current
                            val navigationBarsHeightPx = WindowInsets.navigationBars.getBottom(density).toFloat()
                            val connection by com.lumen.audio.util.rememberConnectionStatus()
                            val bannerHeight by animateDpAsState(
                                if (showTopLevelNav && connection != com.lumen.audio.util.ConnectionStatus.Hidden) 26.dp else 0.dp,
                                label = "Network status height"
                            )
                            val bottomNavHeight = (if (floating) 72.dp else 80.dp) + bannerHeight
                            val bottomNavHeightPx = with(density) { bottomNavHeight.toPx() }
                            val totalSlideDistPx = bottomNavHeightPx + navigationBarsHeightPx

                            val bottomNavTranslationY = remember { mutableFloatStateOf(0f) }
                            val baseTargetTranslation = if (showTopLevelNav && (isBottomNavVisible || !slideOnScroll)) 0f else totalSlideDistPx

                            val animatedBaseTranslationState = animateFloatAsState(
                                targetValue = baseTargetTranslation,
                                animationSpec = spring(
                                    dampingRatio = 0.85f,
                                    stiffness = Spring.StiffnessLow
                                ),
                                label = "BottomNavTranslationY"
                            )
                            LaunchedEffect(animatedBaseTranslationState, playerExpansionFractionState, totalSlideDistPx) {
                                snapshotFlow {
                                    (animatedBaseTranslationState.value + totalSlideDistPx * playerExpansionFractionState.value)
                                        .coerceIn(0f, totalSlideDistPx.coerceAtLeast(0f))
                                }.collect { translation ->
                                    bottomNavTranslationY.floatValue = translation
                                    // The player sheet still consumes this ViewModel value for its
                                    // content offset. Keep it synchronized while nav rendering uses
                                    // the local state directly without recomposing the activity.
                                    playerViewModel.setBottomNavTranslationY(translation)
                                }
                            }

                            Box {
                                if (floating) {
                                    val scrolled by exploreViewModel.isExploreScrolledDown.collectAsStateWithLifecycle()
                                    val returnToTop = currentRoute == "explore" && scrolled
                                    com.lumen.audio.ui.components.GlassFloatingNavBar(
                                        selectedRoute = currentRoute,
                                        onNavigate = navigateTopLevel,
                                        destinations = navDestinations,
                                        quality = glassQuality,
                                        optics = glass.bar,
                                        reduceMotionPref = reducedMotion,
                                        isDark = isDarkTheme,
                                        translationY = { bottomNavTranslationY.floatValue },
                                        playerExpansionFraction = { 0f },
                                        slideDistancePx = totalSlideDistPx,
                                        scrollToTop = returnToTop,
                                        onSearchClick = {
                                            if (returnToTop) exploreViewModel.requestScrollToTop()
                                            else {
                                                exploreViewModel.resetToHome()
                                                exploreViewModel.requestOpenSearch()
                                                navigateTopLevel("explore")
                                            }
                                        },
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            playerViewModel.setBottomNavHeight(coordinates.size.height.toFloat())
                                        }.padding(bottom = bannerHeight)
                                    )
                                } else {
                                    val navBarHeight by animateDpAsState(if (dynamicNavStyle) 64.dp else 80.dp, label = "navBarHeight")
                                    val navIconSize by animateDpAsState(if (dynamicNavStyle) 34.dp else 26.dp, label = "navIconSize")
                                    val navElevation by animateDpAsState(if (dynamicNavStyle) 8.dp else 3.dp, label = "navElevation")
                                    val bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

                                    NavigationBar(
                                        modifier = Modifier.padding(bottom = bannerHeight)
                                            .graphicsLayer {
                                                translationY = bottomNavTranslationY.floatValue
                                                alpha = if (translationY >= totalSlideDistPx - 1f) 0f else 1f
                                            }
                                            .height(navBarHeight + bottomPadding)
                                            .then(glass.bar).onGloballyPositioned { coordinates ->
                                                val height = coordinates.size.height.toFloat()
                                                playerViewModel.setBottomNavHeight(height + with(density) { bannerHeight.toPx() })
                                            },
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(
                                            alpha = if (glassQuality == com.lumen.audio.ui.theme.GlassQuality.Off) 1f else 0.7f
                                        ),
                                        tonalElevation = navElevation
                                    ) {
                                        navDestinations.forEach { dest ->
                                            val selected = currentRoute == dest.route
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = { navigateTopLevel(dest.route) },
                                                icon = { Icon(painter = painterResource(id = dest.iconResId), contentDescription = dest.label, modifier = Modifier.size(navIconSize)) },
                                                label = if (hideNavLabels) null else { { Text(dest.label) } }
                                            )
                                        }
                                    }
                                }
                                if (showTopLevelNav && (isBottomNavVisible || !slideOnScroll) && isPlayerCollapsed) {
                                    com.lumen.audio.ui.components.YoutubeConnectionBanner(
                                        connection, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                                    )
                                }
                            }
                        }
                    }
                ) { _ ->
                    Box(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val contentStartPadding = if (adaptiveInfo.useNavigationRail && showTopLevelNav) {
                            com.lumen.audio.ui.theme.GlassTokens.NavigationRailWidth
                        } else {
                            0.dp
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = contentStartPadding)
                                .then(glass.source)
                        ) {
                            NavHost(
                                navController = currentNavController,
                                startDestination = if (hasSeenOnboarding) "explore" else "onboarding",
                                modifier = Modifier.fillMaxSize().graphicsLayer {
                                    val blurDp = transitionBlurRadius.value
                                    renderEffect = if (blurDp != null) {
                                        val radius = with(density) { blurDp.dp.toPx() }
                                        androidx.compose.ui.graphics.BlurEffect(
                                            radius, radius, androidx.compose.ui.graphics.TileMode.Clamp
                                        )
                                    } else null
                                },
                                enterTransition = {
                                    if (reducedMotion) EnterTransition.None
                                    else navigationEnter(initialState.destination.route, targetState.destination.route)
                                },
                                exitTransition = {
                                    if (reducedMotion) ExitTransition.None
                                    else navigationExit(initialState.destination.route, targetState.destination.route)
                                },
                                popEnterTransition = {
                                    if (reducedMotion) EnterTransition.None
                                    else navigationEnter(initialState.destination.route, targetState.destination.route, popFrom)
                                },
                                popExitTransition = {
                                    if (reducedMotion) ExitTransition.None
                                    else navigationExit(initialState.destination.route, targetState.destination.route, popFrom)
                                }
                            ) {
                                composable("onboarding") {
                                    OnboardingScreen(
                                        onComplete = {
                                            currentNavController.navigate("explore") {
                                                popUpTo("onboarding") { inclusive = true }
                                            }
                                        }
                                    )
                                }
                                composable("explore") {
                                    ExploreScreen(
                                        viewModel = exploreViewModel,
                                        playerSharedViewModel = playerViewModel,
                                        onOpenSpotify = { currentNavController.navigate("spotify") { launchSingleTop = true } },
                                        onOpenSpotifyPlaylist = { currentNavController.navigate("spotify_playlist/${Uri.encode(it)}") },
                                        onNavigateToLibrary = {
                                            currentNavController.navigate("library") {
                                                popUpTo(currentNavController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    )
                                }
                                composable("library") {
                                    LibraryScreen(
                                        viewModel = playerViewModel,
                                        onOpenSpotifyPlaylist = { currentNavController.navigate("spotify_playlist/${Uri.encode(it)}") },
                                        onSpotifySignIn = { currentNavController.navigate("spotify_login") },
                                        onEditSong = { song ->
                                            editingSong = song
                                            currentNavController.navigate("tag_editor")
                                        },
                                        onNavigateToExplore = {
                                            currentNavController.navigate("explore") {
                                                popUpTo(currentNavController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    )
                                }
                                composable("effects") {
                                    EffectsScreenEntryPoint(viewmodel = playerViewModel)
                                }
                                composable("settings") { entry ->
                                    val openAccount by entry.savedStateHandle.getStateFlow("open_account_settings", false)
                                        .collectAsStateWithLifecycle()
                                    SettingsScreenContent(
                                        openAccount = openAccount,
                                        onAccountOpened = {
                                            entry.savedStateHandle["open_account_settings"] = false
                                        },
                                        onSubScreenChanged = { isInSettingsSubScreen = it }
                                    )
                                }
                                composable("tag_editor") {
                                    editingSong?.let { song ->
                                        TagEditorScreenEntryPoint(
                                            song = song,
                                            onNavigateUp = {
                                                currentNavController.navigateUp()
                                            }
                                        )
                                    }
                                }
                                composable(
                                    route = "google_signin",
                                    enterTransition = { EnterTransition.None },
                                    exitTransition = { ExitTransition.None },
                                    popEnterTransition = { EnterTransition.None },
                                    popExitTransition = { ExitTransition.None }
                                ) {
                                    val accountViewModel: com.lumen.audio.viewmodel.AccountViewModel =
                                        androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = this@MainActivity)
                                    androidx.compose.ui.window.Dialog(
                                        onDismissRequest = { currentNavController.navigateUp() },
                                        properties = androidx.compose.ui.window.DialogProperties(
                                            usePlatformDefaultWidth = false,
                                            decorFitsSystemWindows = false
                                        )
                                    ) {
                                        GoogleSignInScreen(
                                            accountViewModel = accountViewModel,
                                            onSignInSuccess = {
                                                currentNavController.navigate("explore") {
                                                    popUpTo("explore") { inclusive = true }
                                                }
                                            },
                                            onNavigateUp = {
                                                currentNavController.navigateUp()
                                            }
                                        )
                                    }
                                }
                                composable("spotify") {
                                    com.lumen.audio.ui.spotify.SpotifyExploreScreen(
                                        onPlaySong = { song -> playerViewModel.playQueue(listOf(song), 0) },
                                        onPlayQueue = playerViewModel::playQueue,
                                        queueRevision = { playerViewModel.queueRevision },
                                        onAppend = { rev, songs -> playerViewModel.appendToQueueIfCurrent(rev, songs) },
                                        onOpenPlaylist = { playlistId ->
                                            currentNavController.navigate("spotify_playlist/${Uri.encode(playlistId)}")
                                        },
                                        onSignIn = {
                                            currentNavController.navigate("spotify_login")
                                        }
                                    )
                                }
                                composable(
                                    route = "spotify_login",
                                    enterTransition = { EnterTransition.None },
                                    exitTransition = { ExitTransition.None },
                                    popEnterTransition = { EnterTransition.None },
                                    popExitTransition = { ExitTransition.None }
                                ) {
                                    androidx.compose.ui.window.Dialog(
                                        onDismissRequest = { currentNavController.navigateUp() },
                                        properties = androidx.compose.ui.window.DialogProperties(
                                            usePlatformDefaultWidth = false,
                                            decorFitsSystemWindows = false
                                        )
                                    ) {
                                        com.lumen.audio.ui.spotify.SpotifyLoginWebViewScreen(
                                            onBack = { currentNavController.navigateUp() }
                                        )
                                    }
                                }
                                composable("spotify_playlist/{playlistId}") { backStackEntry ->
                                    val playlistId = Uri.decode(backStackEntry.arguments?.getString("playlistId").orEmpty())
                                    com.lumen.audio.ui.spotify.SpotifyPlaylistDetailScreen(
                                        playlistId = playlistId,
                                        onPlaySong = { song -> playerViewModel.playQueue(listOf(song), 0) },
                                        onPlayQueue = playerViewModel::playQueue,
                                        queueRevision = { playerViewModel.queueRevision },
                                        onAppend = { rev, songs -> playerViewModel.appendToQueueIfCurrent(rev, songs) },
                                        onEnqueue = { song, next -> playerViewModel.enqueueTracks(listOf(song), next) },
                                        onBack = { currentNavController.navigateUp() }
                                    )
                                }
                                composable("lastfm") {
                                    com.lumen.audio.ui.lastfm.LastFmScreen(
                                        onBack = { currentNavController.navigateUp() }
                                    )
                                }
                                composable("recap_stories") {
                                    val recap by playerViewModel.listeningRecapFlow.collectAsStateWithLifecycle()
                                    if (recap != null) {
                                        com.lumen.audio.ui.library.recap.RecapStoryDialog(
                                            recap = recap!!,
                                            timeRangeLabel = "Listening Recap",
                                            viewModel = playerViewModel,
                                            onDismissRequest = { currentNavController.navigateUp() }
                                        )
                                    } else {
                                        androidx.compose.foundation.layout.Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "No listening recap is available yet.",
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (adaptiveInfo.useNavigationRail && showTopLevelNav) {
                            com.lumen.audio.ui.components.GlassNavigationRail(
                                selectedRoute = currentRoute,
                                onNavigate = navigateTopLevel,
                                destinations = navDestinations,
                                quality = glassQuality,
                                isDark = isDarkTheme,
                                showLabels = !hideNavLabels
                            )
                        }

                        if (currentRoute !in setOf("spotify_login", "google_signin", "recap_stories")) {
                            com.lumen.audio.ui.player.DacConnectionBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding())
                            PlayerBottomSheetCompose(
                                activity = this@MainActivity,
                                viewModel = playerViewModel
                            )
                        }
                        if (showSpatialSplash) {
                            com.lumen.audio.ui.components.SpatialSplashScreen(
                                onFinish = { showSpatialSplash = false },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                }
            }
        }

        window.decorView.doOnPreDraw { view ->
            view.post {
                if (!firstFrameDrawn) {
                    firstFrameDrawn = true
                    reportFullyDrawn()
                    (application as? LumenApplication)?.onFirstFrameDrawn()
                    scheduleUpdateWorkAfterFirstFrame()
                    ensureServiceRunning()
                }
            }
        }
    }

    fun navigateToEffects() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "effects") {
            controller.navigate("effects") {
                popUpTo(controller.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            previousDestination = "effects"
        }
    }

    fun navigateToSettings() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "settings") {
            controller.navigate("settings") {
                popUpTo(controller.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            previousDestination = "settings"
        }
    }

    fun navigateToGoogleSignIn() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "google_signin") {
            controller.navigate("google_signin")
        }
    }

    fun navigateToSpotify() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "spotify") {
            controller.navigate("spotify") {
                popUpTo(controller.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            previousDestination = "spotify"
        }
    }

    fun navigateToSpotifyLogin() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "spotify_login") {
            controller.navigate("spotify_login")
        }
    }

    fun navigateToLastFm() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "lastfm") {
            controller.navigate("lastfm")
        }
    }

    fun navigateToRecapStories() {
        val controller = navController ?: return
        if (controller.currentDestination?.route != "recap_stories") {
            controller.navigate("recap_stories")
        }
    }

    private fun shareRecapPng(pngBytes: ByteArray) {
        if (pngBytes.isEmpty()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val outFile = java.io.File(cacheDir, "lumen_recap_story.png")
                outFile.writeBytes(pngBytes)
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this@MainActivity,
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    outFile
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    startActivity(Intent.createChooser(intent, "Share Recap Story"))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share recap PNG", e)
            }
        }
    }

    fun showExplore() {
        val controller = navController ?: return
        if (controller.currentDestination?.route == "explore") return
        isNavigating = true
        controller.navigate("explore") {
            popUpTo(controller.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
        previousDestination = "explore"
        isNavigating = false
    }

    fun showArtistPage(artistId: String?, artistName: String?) {
        if (!ArtistCredit.canNavigate(artistId, artistName)) return
        val controller = navController ?: return
        if (controller.currentDestination?.route != "explore") {
            exploreViewModel.cameFromLibrary = true
            showExplore()
        }
        if (!artistId.isNullOrBlank()) {
            exploreViewModel.loadArtist(artistId)
        } else {
            ArtistCredit.known(artistName)?.let(exploreViewModel::loadArtistByName)
        }
    }

    fun showAlbumForSong(song: com.lumen.audio.model.SongItem) {
        if (navController?.currentDestination?.route != "explore") {
            exploreViewModel.cameFromLibrary = true
            showExplore()
        }
        exploreViewModel.loadAlbumForSong(song.title, song.artist, song.albumName, song.videoId)
    }

    private fun checkForUpdateOnLaunch() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!shouldCheckForUpdate()) {
                    Log.d(TAG, "Update check skipped (checked recently)")
                    return@launch
                }
                val client = GitHubReleaseClient(UpdateManager.GITHUB_OWNER, UpdateManager.GITHUB_REPO)
                val release = client.latestRelease ?: return@launch

                val currentVersion = BuildConfig.VERSION_NAME
                if (VersionUtils.isNewer(release.tagName, currentVersion)) {
                    withContext(Dispatchers.Main) {
                        updateManager.promptUpdate(findViewById(android.R.id.content), release)
                    }
                } else {
                    Log.d(TAG, "App is up to date (current: $currentVersion, latest: ${release.tagName})")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Update check failed", e)
            }
        }
    }

    private fun shouldCheckForUpdate(): Boolean {
        val prefs = getSharedPreferences("update_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("update_check_disabled", false)) return false
        if (updateManager.isInstalledFromFdroid() || isOfflineOnlyMode()) return false

        val lastCheck = prefs.getLong("last_update_check", 0)
        val currentTime = System.currentTimeMillis()
        val oneDayMillis = 24 * 60 * 60 * 1000L

        return if (currentTime - lastCheck > oneDayMillis) {
            prefs.edit { putLong("last_update_check", currentTime) }
            true
        } else false
    }

    private fun isOfflineOnlyMode(): Boolean =
        getSharedPreferences("AppSettings", MODE_PRIVATE).getBoolean("offline_only_mode", false)

    private fun startAudioService() {
        if (isServiceBound || serviceBindingRequested) return
        if (!firstFrameDrawn && !isExternalPlaybackIntent(intent)) return
        val serviceIntent = Intent(this, AudioPlaybackService::class.java)
        try {
            startService(serviceIntent)
        } catch (e: Exception) {
            Log.w(TAG, "startService failed, relying on bind: ${e.message}")
        }
        serviceBindingRequested = try {
            bindService(serviceIntent, serviceConnection, BIND_AUTO_CREATE)
        } catch (_: Exception) {
            false
        }
        if (!serviceBindingRequested) isServiceBound = false
        Log.d(TAG, "Audio service started and bound")
    }

    private fun scheduleUpdateWorkAfterFirstFrame() {
        lifecycleScope.launch(Dispatchers.IO) {
            com.lumen.audio.update.UpdateCheckWorker.schedulePeriodicCheck(applicationContext)
        }
    }

    private fun ensureServiceRunning() {
        if (isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        if (!firstFrameDrawn && !isExternalPlaybackIntent(intent)) return
        startAudioService()
        if (firstFrameDrawn && !deferredStartupDone) {
            deferredStartupDone = true
            checkForUpdateOnLaunch()
            lifecycleScope.launch(Dispatchers.IO) {
                com.lumen.audio.util.CacheManager.clearOldCache(applicationContext)
                com.lumen.audio.util.AutoBackupManager.runIfDue(applicationContext)
            }
        }
    }

    private fun releaseServiceBinding() {
        if (serviceBindingRequested) {
            try { unbindService(serviceConnection) } catch (_: IllegalArgumentException) { }
        }
        serviceBindingRequested = false
        isServiceBound = false
        audioService = null
        playerViewModel.audioService = null
    }

    private fun isExternalPlaybackIntent(intent: Intent?): Boolean = intent?.let {
        (it.action == Intent.ACTION_VIEW || it.action == "android.intent.action.MUSIC_PLAYER") &&
            it.data?.scheme in setOf("content", "file")
    } == true

    private fun checkAudioPermission() {
        val requiredPermissions = getRequiredRuntimePermissions()
        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingPermissions.toTypedArray(), AUDIO_PERMISSION_REQUEST)
        }
    }

    private fun getRequiredRuntimePermissions(): Array<String> {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.RECORD_AUDIO
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.RECORD_AUDIO
            )
            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.RECORD_AUDIO
            )
        }
    }

    override fun onResume() {
        super.onResume()
        setupSystemBars()
        applyHighRefreshRatePreference()
        ensureServiceRunning()
    }

    fun applyHighRefreshRatePreference() {
        try {
            val prefs = getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            val forceHigh = prefs.getBoolean(
                com.lumen.audio.ui.player.PlayerAppearancePrefs.FORCE_HIGH_REFRESH_RATE,
                false
            )
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
            val currentMode = activeDisplay?.mode ?: return
            val targetModeId = if (!forceHigh) {
                0
            } else {
                activeDisplay.supportedModes
                    .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                    .maxByOrNull { it.refreshRate }
                    ?.modeId ?: 0
            }
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != targetModeId) {
                attrs.preferredDisplayModeId = targetModeId
                window.attributes = attrs
            }
        } catch (e: Exception) {
            Log.d(TAG, "Unable to apply high refresh rate mode: ${e.message}")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) setupSystemBars()
    }

    fun setupSystemBars(darkThemeOverride: Boolean? = null) {
        val requestedTheme = darkThemeOverride ?: configuredDarkTheme
        if (systemBarsConfigured && requestedTheme == configuredDarkTheme) return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }

        val isDarkMode = darkThemeOverride ?: run {
            val themeMode = getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                .getString("theme_mode", "system")
            when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDarkMode
            isAppearanceLightNavigationBars = !isDarkMode
        }
        configuredDarkTheme = isDarkMode
        systemBarsConfigured = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PREVIOUS_DESTINATION, previousDestination)
    }

    override fun onSupportNavigateUp(): Boolean {
        return navController?.navigateUp() == true || super.onSupportNavigateUp()
    }

    override fun onStart() {
        super.onStart()
        ensureServiceRunning()
    }

    override fun onDestroy() {
        motionScaleObserver?.let { observer ->
            contentResolver.unregisterContentObserver(observer)
            motionScaleObserver = null
        }
        super.onDestroy()
        releaseServiceBinding()
    }
    fun showSnackbar(message: String, duration: Int) {
        com.lumen.audio.ui.SnackbarController.showMessage(message)
    }

    @Deprecated("This method has been deprecated in favor of using the\n      {@link OnBackPressedDispatcher} via {@link #getOnBackPressedDispatcher()}.\n      The OnBackPressedDispatcher controls how back button events are dispatched\n      to one or more {@link OnBackPressedCallback} objects.")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        super.onBackPressed()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        externalPlaybackJob?.cancel()
        setIntent(intent)
        handleIntent(intent)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == UpdateManager.SHOW_UPDATE) {
            intent.action = null
            updateManager.checkForUpdate(findViewById(android.R.id.content), BuildConfig.VERSION_NAME)
            return
        }

        if (handleReleaseLink(intent)) return
        if (Intent.ACTION_VIEW == intent.action || "android.intent.action.MUSIC_PLAYER" == intent.action) {
            intent.data?.takeIf { it.scheme in setOf("content", "file") }?.let {
                playExternalUri(intent, it)
                return
            }
        }

        if (navController != null && intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            try {
                navController?.navigate("library")
            } catch (e: Exception) {
                Log.e(TAG, "Navigation request failed in handleIntent", e)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun handleReleaseLink(intent: Intent): Boolean {
        if (intent.action !in setOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) return false
        val target = com.lumen.audio.util.IncomingMusicLink.from(intent) ?: return false
        if (navController == null) return true
        if (intent.getBooleanExtra("spatialflow.link.handled", false)) return true
        intent.putExtra("spatialflow.link.handled", true)
        when (target) {
            is com.lumen.audio.util.IncomingMusicLink.Supporter -> {
                val prefs = getSharedPreferences("AppSettings", MODE_PRIVATE)
                if (prefs.getBoolean("awaiting_supporter_reward", false)) {
                    prefs.edit { putBoolean("is_supporter", true); remove("awaiting_supporter_reward") }
                }
            }
            is com.lumen.audio.util.IncomingMusicLink.SpotifyPlaylist ->
                navController?.navigate("spotify_playlist/${Uri.encode(target.id)}")
            is com.lumen.audio.util.IncomingMusicLink.Search -> {
                navController?.navigate("explore") { launchSingleTop = true }
                exploreViewModel.setSearchQuery(target.query)
            }
            is com.lumen.audio.util.IncomingMusicLink.Playlist -> {
                navController?.navigate("explore") { launchSingleTop = true }
                exploreViewModel.loadPlaylist(target.id)
            }
            is com.lumen.audio.util.IncomingMusicLink.Artist -> showArtistPage(target.id, null)
            is com.lumen.audio.util.IncomingMusicLink.Album -> {
                navController?.navigate("explore") { launchSingleTop = true }
                exploreViewModel.loadAlbum(target.id)
            }
            else -> lifecycleScope.launch {
                val song = com.lumen.audio.util.IncomingMusicLink.resolve(this@MainActivity, target)
                if (song == null) {
                    com.lumen.audio.ui.SnackbarController.showMessage("Could not open this shared track")
                } else {
                    playerViewModel.playSong(song)
                    playerViewModel.setPlayerExpanded(true)
                }
            }
        }
        return true
    }

    private fun playExternalUri(intent: Intent, uri: Uri) {
        externalPlaybackJob?.cancel()
        externalPlaybackJob = lifecycleScope.launch {
            val handoff = LocalSongResolver.fromHandoff(intent, uri)
            val song = handoff ?: withContext(Dispatchers.IO) { LocalSongResolver.resolve(this@MainActivity, uri) }
            val service = playerViewModel.audioServiceState.filterNotNull().first()
            if (handoff == null || !playerViewModel.adoptServiceSelection(service, handoff)) {
                playerViewModel.playSong(song)
            }
            navController?.navigate("library") { launchSingleTop = true }
            if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) playerViewModel.setPlayerExpanded(true)
        }
    }

    companion object {
        private const val TAG = "MainActivity"
        private const val AUDIO_PERMISSION_REQUEST = 100
        private const val KEY_PREVIOUS_DESTINATION = "key_previous_destination"
        const val EXTRA_OPEN_PLAYER = "open_player"
    }
}

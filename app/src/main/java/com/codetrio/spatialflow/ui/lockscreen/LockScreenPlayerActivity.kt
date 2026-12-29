package com.codetrio.spatialflow.ui.lockscreen

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.mediarouter.app.SystemOutputSwitcherDialogController
import com.codetrio.spatialflow.MainActivity
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.ui.animation.AppMotion
import com.codetrio.spatialflow.ui.theme.SpatialFlowTheme
import com.codetrio.spatialflow.viewmodel.LockScreenPlayerEvent
import com.codetrio.spatialflow.viewmodel.LockScreenPlayerViewModel
import kotlinx.coroutines.launch

object LockScreenPlayerPrefs {
    const val KEY_ENABLED = "lock_screen_player_enabled"
    private const val PREFS_NAME = "AppSettings"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
}

/**
 * Full-screen Liquid Glass player that may stay above the keyguard.
 *
 * Android has no API for drawing a custom player on the system lock screen. The supported route is
 * an activity marked show-when-locked: when it is the top activity as the device locks, Android
 * shows it above the keyguard on the next wake without unlocking. It never dismisses the keyguard
 * by itself; leaving it while locked reveals the system lock screen, and opening the app goes
 * through [KeyguardManager.requestDismissKeyguard] so the user authenticates as usual.
 */
class LockScreenPlayerActivity : ComponentActivity() {

    private val viewModel: LockScreenPlayerViewModel by viewModels()
    private var systemScaleObserver: ContentObserver? = null
    private var exitRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (!LockScreenPlayerPrefs.isEnabled(this)) {
            finish()
            return
        }
        setShowWhenLockedCompat(true)

        systemScaleObserver = AppMotion.followSystemScale(this)
        AppMotion.syncFromPrefs(getSharedPreferences("AppSettings", MODE_PRIVATE))
        val motionRecomposer = window.decorView.createLifecycleAwareWindowRecomposer(
            AppMotion.durationScale,
            lifecycle,
        )

        setContent(parent = motionRecomposer) {
            SpatialFlowTheme(darkTheme = true) {
                LockScreenPlayerScreen(
                    viewModel = viewModel,
                    exitRequested = exitRequested,
                    onExitFinished = { finish() },
                    onOpenApp = ::openNowPlaying,
                    onOutputClick = ::showOutputSwitcher,
                )
            }
        }

        onBackPressedDispatcher.addCallback(this) { requestExit() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                viewModel.events.collect { event ->
                    when (event) {
                        LockScreenPlayerEvent.SessionUnavailable -> finish()
                        LockScreenPlayerEvent.FavoriteNeedsSignIn -> Toast.makeText(
                            this@LockScreenPlayerActivity,
                            R.string.lock_screen_player_sign_in_to_favorite,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // The setting can be turned off while this activity sits in the back stack.
        if (!LockScreenPlayerPrefs.isEnabled(this)) {
            setShowWhenLockedCompat(false)
            finish()
        }
    }

    override fun onDestroy() {
        systemScaleObserver?.let { contentResolver.unregisterContentObserver(it) }
        systemScaleObserver = null
        super.onDestroy()
    }

    private fun requestExit() {
        if (exitRequested) return
        exitRequested = true
    }

    private fun setShowWhenLockedCompat(show: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(show)
        } else {
            @Suppress("DEPRECATION")
            if (show) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
            }
        }
    }

    /** Opens the full Now Playing screen, asking the system to authenticate first when locked. */
    private fun openNowPlaying() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = launchNowPlaying()
            })
        } else {
            // Below API 26, MainActivity cannot show when locked, so Android asks for unlock first.
            launchNowPlaying()
        }
    }

    private fun launchNowPlaying() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private fun showOutputSwitcher() {
        val shown = runCatching { SystemOutputSwitcherDialogController.showDialog(this) }.getOrDefault(false)
        if (!shown) {
            Toast.makeText(this, R.string.lock_screen_player_output_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, LockScreenPlayerActivity::class.java)
    }
}

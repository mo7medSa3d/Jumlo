package com.jumlo.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.ThemeMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.os.LocaleListCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.diagnostics.AppDiagnostics
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.intake.IntakeController
import com.jumlo.app.ui.navigation.JumloNavHost
import com.jumlo.app.ui.theme.JumloTheme
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.rememberSystemReducedMotion
import com.jumlo.app.ui.util.*
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val appViewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val startedAt = SystemClock.elapsedRealtime()
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Slow storage never holds the operating-system splash indefinitely.
        // The application owns its loading states after this short launch.
        splash.setKeepOnScreenCondition {
            SystemClock.elapsedRealtime() - startedAt < 900L &&
                (!appViewModel.settings.value.isLoaded || !appViewModel.workspaceReady.value)
        }
        splash.setOnExitAnimationListener { provider ->
            provider.view.animate().alpha(0f).setDuration(240L)
                .scaleX(1.04f).scaleY(1.04f)
                .setInterpolator(android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .withEndAction { provider.remove() }.start()
        }
        if (savedInstanceState == null) receiveIntent(intent)
        setContent {
            val settings by appViewModel.settings.collectAsStateWithLifecycle()
            val proEntitlement by appViewModel.proEntitlement.collectAsStateWithLifecycle()
            val isDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.AMOLED -> true
            }
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }
            LaunchedEffect(settings.isLoaded, settings.themeMode) {
                if (settings.isLoaded) {
                    val nightMode = when (settings.themeMode) {
                        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                        ThemeMode.DARK, ThemeMode.AMOLED -> AppCompatDelegate.MODE_NIGHT_YES
                        ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    }
                    if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
                        AppCompatDelegate.setDefaultNightMode(nightMode)
                    }
                }
            }
            LaunchedEffect(settings.isLoaded, settings.language) {
                if (settings.isLoaded) {
                    val target = if (settings.language == AppLanguage.SYSTEM) LocaleListCompat.getEmptyLocaleList()
                        else LocaleListCompat.forLanguageTags(settings.language.code)
                    if (AppCompatDelegate.getApplicationLocales() != target) {
                        AppCompatDelegate.setApplicationLocales(target)
                    }
                }
            }
            val systemReduced = rememberSystemReducedMotion()
            val sound = remember { UiSoundPlayer(applicationContext) }
            DisposableEffect(sound) { onDispose { sound.release() } }
            JumloTheme(
                themeMode = settings.themeMode,
                language = settings.language,
                colorSystem = settings.colorSystem,
                fontScale = settings.fontScale,
                isProGold = proEntitlement.isPro && settings.proGoldThemeEnabled,
                dynamicColor = settings.dynamicColorEnabled
            ) {
                CompositionLocalProvider(
                    LocalAppHapticsEnabled provides settings.hapticFeedbackOnCommit,
                    LocalHapticIntensity provides settings.hapticIntensity,
                    LocalAppSoundsEnabled provides settings.soundsEnabled,
                    LocalUiSoundPlayer provides sound,
                    LocalReducedMotion provides (systemReduced || settings.respectReducedMotion)
                ) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        JumloNavHost(appViewModel)
                    }
                }
            }
        }
    }

    private fun receiveIntent(incoming: Intent?) {
        if (incoming == null || (incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        // A third-party share can carry a malformed Parcelable or revoked URI.
        // Keep the Activity alive and present the failure through the normal UI.
        try {
            if (incoming.action == "${packageName}.OPEN_JOB") {
                appViewModel.openNotificationJob(incoming.getStringExtra("job_id"))
            }
            if (incoming.action == Intent.ACTION_SEND || incoming.action == Intent.ACTION_SEND_MULTIPLE) {
                appViewModel.intake(IntakeController.collect(incoming), externalShare = true)
            }
        } catch (error: RuntimeException) {
            AppDiagnostics.report("intent_intake", error)
            appViewModel.notifyMessage("INVALID_SHARED_CONTENT")
        }
    }

    override fun onResume() {
        super.onResume()
        appViewModel.refreshBillingOnResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveIntent(intent)
    }
}

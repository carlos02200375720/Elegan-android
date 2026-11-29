package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.example.startup.CoordinadorInicioDiferido
import com.example.ui.theme.EleganTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val isAppReady = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        splashScreen.setKeepOnScreenCondition { !isAppReady.get() }
        splashScreen.setOnExitAnimationListener { splashScreenViewProvider ->
            runCatching {
                val splashView = splashScreenViewProvider.view
                if (splashView.isAttachedToWindow) {
                    splashView.animate()
                        .alpha(0f)
                        .setDuration(SPLASH_EXIT_ANIMATION_MS)
                        .withEndAction {
                            runCatching { splashScreenViewProvider.remove() }
                        }
                        .start()
                } else {
                    splashScreenViewProvider.remove()
                }
            }.onFailure {
                runCatching { splashScreenViewProvider.remove() }
            }
        }

        lifecycleScope.launch {
            delay(SPLASH_SAFETY_TIMEOUT_MS)
            isAppReady.set(true)
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.WHITE)
        )
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = true
        insetsController.isAppearanceLightNavigationBars = true

        setContent {
            EleganTheme(darkTheme = false) {
                MainApp(
                    onAppReady = { isAppReady.set(true) }
                )
            }
        }

        CoordinadorInicioDiferido.programarTrasPrimerFrame(
            decorView = window.decorView,
            context = applicationContext
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private companion object {
        const val SPLASH_EXIT_ANIMATION_MS = 220L
        const val SPLASH_SAFETY_TIMEOUT_MS = 15_000L
    }
}

package com.mangashaduston.vaultgallery

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keeps the vault out of screenshots, screen recordings and the recent-apps preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            VaultTheme {
                Crossfade(targetState = model.phase, label = "lock") { phase ->
                    when (phase) {
                        Phase.Setup -> PasscodeSetupScreen(model, changing = false, onDone = {})
                        Phase.Locked -> LockScreen(model)
                        Phase.Unlocked -> MainScreen(model)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.onForeground()
        model.phone.refresh()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.onBackground()
    }
}

val VaultPurple = Color(0xFF6B4FD8)
val VaultDeep = Color(0xFF2A1F6E)

@Composable
fun VaultTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFFB9A6FF), secondary = Color(0xFFB9A6FF))
    } else {
        lightColorScheme(primary = VaultPurple, secondary = VaultPurple)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

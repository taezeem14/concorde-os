package com.concorde.os.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.settings.ipc.ConcordeSocketClient
import com.concorde.os.settings.model.SettingsPage
import com.concorde.os.settings.model.SettingsUiState
import com.concorde.os.settings.ui.ConcordeSettingsRoot

class MainActivity : ComponentActivity() {
    private var requestedPageState by mutableStateOf(SettingsPage.HOME)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        requestedPageState = resolvePageFromIntent(intent)
        val socketClient = ConcordeSocketClient()

        setContent {
            var uiState by remember { mutableStateOf(SettingsUiState()) }

            LaunchedEffect(uiState.darkTheme) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !uiState.darkTheme
                controller.isAppearanceLightNavigationBars = !uiState.darkTheme
            }

            ConcordeOxygenTheme(
                darkTheme = uiState.darkTheme,
                fluxClockFont = uiState.clockFontStyle,
            ) {
                ConcordeSettingsRoot(
                    state = uiState,
                    onStateChange = { uiState = it },
                    initialPage = requestedPageState,
                    socketClient = socketClient,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedPageState = resolvePageFromIntent(intent)
    }

    private fun resolvePageFromIntent(intent: Intent?): SettingsPage {
        return when (intent?.getStringExtra("concorde_action")) {
            "about" -> SettingsPage.ABOUT_CONCORDE
            "trinity" -> SettingsPage.TRINITY_ENGINE
            "spoofer" -> SettingsPage.PRIVACY_SPOOFER
            "host_bridge" -> SettingsPage.HOST_BRIDGE
            "wallpaper" -> SettingsPage.WALLPAPER_STYLE
            else -> SettingsPage.HOME
        }
    }
}

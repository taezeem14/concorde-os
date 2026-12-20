package com.concorde.os.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.settings.ipc.ConcordeSocketClient
import com.concorde.os.settings.model.SettingsPage
import com.concorde.os.settings.model.SettingsUiState
import com.concorde.os.settings.ui.ConcordeSettingsRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val actionHint = intent?.getStringExtra("concorde_action")
        val initialPage = if (actionHint == "about") SettingsPage.ABOUT_CONCORDE else SettingsPage.HOME
        val socketClient = ConcordeSocketClient()

        setContent {
            var uiState by remember { mutableStateOf(SettingsUiState()) }
            ConcordeOxygenTheme(
                darkTheme = uiState.darkTheme,
                fluxClockFont = uiState.clockFontStyle,
            ) {
                ConcordeSettingsRoot(
                    state = uiState,
                    onStateChange = { uiState = it },
                    initialPage = initialPage,
                    socketClient = socketClient,
                )
            }
        }
    }
}

package com.concorde.os.terminal

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.terminal.ipc.ConcordeSocketClient
import com.concorde.os.terminal.ui.ConcordeTerminalScreen

class MainActivity : ComponentActivity() {
    private var autoSuRequested by mutableStateOf(false)
    private var autoSuSeq by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        if (intent?.getStringExtra("concorde_action") == "su") {
            autoSuRequested = true
            autoSuSeq += 1
        }
        val socketClient = ConcordeSocketClient()

        setContent {
            var darkTheme by remember { mutableStateOf(true) }

            LaunchedEffect(darkTheme) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            ConcordeOxygenTheme(darkTheme = darkTheme) {
                ConcordeTerminalScreen(
                    socketClient = socketClient,
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme },
                    autoSuOnStart = autoSuRequested,
                    autoSuTriggerSeq = autoSuSeq,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("concorde_action") == "su") {
            autoSuRequested = true
            autoSuSeq += 1
        }
    }
}

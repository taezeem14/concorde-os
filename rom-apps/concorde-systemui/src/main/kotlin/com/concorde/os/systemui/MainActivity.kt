package com.concorde.os.systemui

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
import com.concorde.os.systemui.ipc.ConcordeSocketClient
import com.concorde.os.systemui.ui.ConcordeSystemUiScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        val socketClient = ConcordeSocketClient()
        setContent {
            var darkTheme by remember { mutableStateOf(true) }

            LaunchedEffect(darkTheme) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            ConcordeOxygenTheme(darkTheme = darkTheme) {
                ConcordeSystemUiScreen(
                    socketClient = socketClient,
                    darkTheme = darkTheme,
                    onDarkThemeChange = { darkTheme = it },
                )
            }
        }
    }
}

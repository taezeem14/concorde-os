package com.concorde.os.superuser

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.superuser.ipc.ConcordeSudSocketClient
import com.concorde.os.superuser.ui.ConcordeSuperuserScreen

class MainActivity : ComponentActivity() {
    private var stealthTriggerState by mutableStateOf(false)
    private var stealthTriggerSeq by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        if (intent?.getStringExtra("concorde_action") == "stealth_unmount") {
            stealthTriggerState = true
            stealthTriggerSeq += 1
        }
        val socketClient = ConcordeSudSocketClient()

        setContent {
            ConcordeOxygenTheme(darkTheme = true) {
                ConcordeSuperuserScreen(
                    socketClient = socketClient,
                    initialStealthMode = stealthTriggerState,
                    stealthTriggerSeq = stealthTriggerSeq,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("concorde_action") == "stealth_unmount") {
            stealthTriggerState = true
            stealthTriggerSeq += 1
        }
    }
}

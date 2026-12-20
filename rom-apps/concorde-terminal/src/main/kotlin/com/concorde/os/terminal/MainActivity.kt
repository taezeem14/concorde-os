package com.concorde.os.terminal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.terminal.ipc.ConcordeSocketClient
import com.concorde.os.terminal.ui.ConcordeTerminalScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val autoSu = intent?.getStringExtra("concorde_action") == "su"
        val socketClient = ConcordeSocketClient()

        setContent {
            var darkTheme by remember { mutableStateOf(true) }
            ConcordeOxygenTheme(darkTheme = darkTheme) {
                ConcordeTerminalScreen(
                    socketClient = socketClient,
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme },
                    autoSuOnStart = autoSu,
                )
            }
        }
    }
}

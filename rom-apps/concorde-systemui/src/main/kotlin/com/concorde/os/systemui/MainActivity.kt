package com.concorde.os.systemui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.systemui.ipc.ConcordeSocketClient
import com.concorde.os.systemui.ui.ConcordeSystemUiScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val socketClient = ConcordeSocketClient()
        setContent {
            ConcordeOxygenTheme(darkTheme = true) {
                ConcordeSystemUiScreen(socketClient = socketClient)
            }
        }
    }
}

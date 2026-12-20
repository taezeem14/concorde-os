package com.concorde.os.superuser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.superuser.ipc.ConcordeSudSocketClient
import com.concorde.os.superuser.ui.ConcordeSuperuserScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val initialStealth = intent?.getStringExtra("concorde_action") == "stealth_unmount"
        val socketClient = ConcordeSudSocketClient()

        setContent {
            ConcordeOxygenTheme(darkTheme = true) {
                ConcordeSuperuserScreen(
                    socketClient = socketClient,
                    initialStealthMode = initialStealth,
                )
            }
        }
    }
}

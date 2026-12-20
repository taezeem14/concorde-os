package com.concorde.os.host

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.host.ui.ConcordeHostViewModel
import com.concorde.os.host.ui.HostRootScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        val repository = (application as ConcordeHostApp).container.vmRepository

        setContent {
            val viewModel: ConcordeHostViewModel = viewModel(
                factory = ConcordeHostViewModel.Factory(repository),
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            // Dynamically switch system bar icon luminance when toggling OLED Dark <-> Ceramic Light
            // AND always use light system bar icons while the pure-black VM Viewport is active.
            val useDarkSystemBars = uiState.darkTheme || uiState.activeTab == com.concorde.os.host.ui.HostTab.VIEWPORT
            DisposableEffect(useDarkSystemBars) {
                if (useDarkSystemBars) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    )
                }
                onDispose {}
            }

            // Optional, non-blocking POST_NOTIFICATIONS request for foreground VM / Fluid Cloud alerts on Android 13+.
            val context = LocalContext.current
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { /* Gracefully ignored if declined; in-app Fluid Cloud remains fully functional. */ }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            ConcordeOxygenTheme(
                darkTheme = uiState.darkTheme,
                fluxClockFont = uiState.fluxClockFont,
            ) {
                HostRootScreen(viewModel = viewModel)
            }
        }
    }
}

package com.concorde.os.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.concorde.os.design.theme.ConcordeOxygenTheme
import com.concorde.os.launcher.ipc.ConcordeSocketClient
import com.concorde.os.launcher.model.FluxConfiguration
import com.concorde.os.launcher.model.LauncherAppItem
import com.concorde.os.launcher.model.LauncherCatalog
import com.concorde.os.launcher.ui.ConcordeLauncherRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val mergedApps = queryLaunchableAppsMergedWithSuite()
        val socketClient = ConcordeSocketClient()

        setContent {
            var fluxConfig by remember { mutableStateOf(FluxConfiguration()) }
            ConcordeOxygenTheme(
                darkTheme = fluxConfig.darkTheme,
                fluxClockFont = fluxConfig.clockFontStyle,
            ) {
                ConcordeLauncherRoot(
                    installedApps = mergedApps,
                    fluxConfig = fluxConfig,
                    onFluxConfigChange = { fluxConfig = it },
                    socketClient = socketClient,
                )
            }
        }
    }

    private fun queryLaunchableAppsMergedWithSuite(): List<LauncherAppItem> {
        val suite = LauncherCatalog.defaultSuiteApps.toMutableList()
        val existingPkgs = suite.mapTo(HashSet()) { it.packageName }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            packageManager.queryIntentActivities(mainIntent, 0)
        }.getOrDefault(emptyList())

        val accentPalette = longArrayOf(
            0xFF1A73E8,
            0xFFEB0028,
            0xFF1DB954,
            0xFFF5A623,
            0xFF5E6AD2,
            0xFF00B4D8,
        )

        for ((index, info) in resolved.withIndex()) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == packageName || pkg in existingPkgs) continue
            val label = info.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            existingPkgs.add(pkg)
            suite.add(
                LauncherAppItem(
                    id = pkg,
                    label = label,
                    packageName = pkg,
                    accentHex = accentPalette[index % accentPalette.size],
                    category = "Installed",
                ),
            )
        }
        return suite
    }
}

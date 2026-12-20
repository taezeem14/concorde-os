package com.concorde.os.launcher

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
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.launcher.ipc.ConcordeSocketClient
import com.concorde.os.launcher.model.FluxClockLayout
import com.concorde.os.launcher.model.FluxConfiguration
import com.concorde.os.launcher.model.FluxThemePreset
import com.concorde.os.launcher.model.LauncherAppItem
import com.concorde.os.launcher.model.LauncherCatalog
import com.concorde.os.launcher.ui.ConcordeLauncherRoot

class MainActivity : ComponentActivity() {
    private var installedAppsState by mutableStateOf<List<LauncherAppItem>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        installedAppsState = queryLaunchableAppsMergedWithSuite()
        val socketClient = ConcordeSocketClient()
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        setContent {
            var fluxConfig by remember { mutableStateOf(loadFluxConfig(prefs)) }

            LaunchedEffect(fluxConfig.darkTheme) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !fluxConfig.darkTheme
                controller.isAppearanceLightNavigationBars = !fluxConfig.darkTheme
            }

            ConcordeOxygenTheme(
                darkTheme = fluxConfig.darkTheme,
                fluxClockFont = fluxConfig.clockFontStyle,
            ) {
                ConcordeLauncherRoot(
                    installedApps = installedAppsState,
                    fluxConfig = fluxConfig,
                    onFluxConfigChange = { updated ->
                        fluxConfig = updated
                        saveFluxConfig(prefs, updated)
                    },
                    socketClient = socketClient,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        installedAppsState = queryLaunchableAppsMergedWithSuite()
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

    private fun loadFluxConfig(prefs: android.content.SharedPreferences): FluxConfiguration {
        val presetName = prefs.getString(KEY_PRESET, FluxThemePreset.SUPERSONIC_CRIMSON.name)
        val layoutName = prefs.getString(KEY_LAYOUT, FluxClockLayout.STRETCHED.name)
        val fontName = prefs.getString(KEY_FONT, FluxClockFontStyle.ONE_SANS.name)
        val preset = FluxThemePreset.entries.firstOrNull { it.name == presetName }
            ?: FluxThemePreset.SUPERSONIC_CRIMSON
        val layout = FluxClockLayout.entries.firstOrNull { it.name == layoutName }
            ?: FluxClockLayout.STRETCHED
        val font = FluxClockFontStyle.entries.firstOrNull { it.name == fontName }
            ?: FluxClockFontStyle.ONE_SANS
        return FluxConfiguration(
            preset = preset,
            clockLayout = layout,
            clockFontStyle = font,
            darkTheme = prefs.getBoolean(KEY_DARK_THEME, preset != FluxThemePreset.CERAMIC_DAWN),
            autoDarkIcons = prefs.getBoolean(KEY_AUTO_DARK_ICONS, true),
        )
    }

    private fun saveFluxConfig(prefs: android.content.SharedPreferences, config: FluxConfiguration) {
        prefs.edit()
            .putString(KEY_PRESET, config.preset.name)
            .putString(KEY_LAYOUT, config.clockLayout.name)
            .putString(KEY_FONT, config.clockFontStyle.name)
            .putBoolean(KEY_DARK_THEME, config.darkTheme)
            .putBoolean(KEY_AUTO_DARK_ICONS, config.autoDarkIcons)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "concorde_launcher_prefs"
        private const val KEY_PRESET = "flux_preset"
        private const val KEY_LAYOUT = "flux_layout"
        private const val KEY_FONT = "flux_font"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_AUTO_DARK_ICONS = "auto_dark_icons"
    }
}

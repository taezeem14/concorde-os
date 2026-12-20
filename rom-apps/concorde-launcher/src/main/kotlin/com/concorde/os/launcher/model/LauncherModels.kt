package com.concorde.os.launcher.model

import androidx.compose.ui.graphics.Color
import com.concorde.os.design.theme.FluxClockFontStyle

enum class FluxThemePreset(
    val displayName: String,
    val subtitle: String,
    val primaryColor: Color,
    val midColor: Color,
    val baseColor: Color,
    val accentColor: Color,
) {
    SUPERSONIC_CRIMSON(
        displayName = "Supersonic Crimson",
        subtitle = "Mach glow • Obsidian depth",
        primaryColor = Color(0xFF4F0916),
        midColor = Color(0xFF1A070C),
        baseColor = Color(0xFF050507),
        accentColor = Color(0xFFEB0028),
    ),
    OBSIDIAN_GLASS(
        displayName = "Obsidian Glass",
        subtitle = "Refractive slate • Pure OLED",
        primaryColor = Color(0xFF1C2738),
        midColor = Color(0xFF0E1117),
        baseColor = Color(0xFF000000),
        accentColor = Color(0xFF1A73E8),
    ),
    CERAMIC_DAWN(
        displayName = "Ceramic Dawn",
        subtitle = "Alabaster mist • Warm horizon",
        primaryColor = Color(0xFFEAEEF5),
        midColor = Color(0xFFF6E7EA),
        baseColor = Color(0xFFFFFFFF),
        accentColor = Color(0xFFEB0028),
    ),
}

enum class FluxClockLayout(val displayName: String) {
    STRETCHED("Stretched"),
    ASYMMETRIC("Asymmetric"),
    MINIMALIST("Minimalist"),
}

enum class AppTileSize(val spanCols: Int, val spanRows: Int, val label: String) {
    ONE_BY_ONE(1, 1, "1×1"),
    ONE_BY_TWO(2, 1, "1×2"),
    TWO_BY_TWO(2, 2, "2×2"),
    ;

    fun nextSize(): AppTileSize = when (this) {
        ONE_BY_ONE -> ONE_BY_TWO
        ONE_BY_TWO -> TWO_BY_TWO
        TWO_BY_TWO -> ONE_BY_ONE
    }
}

enum class InlineAppShortcut(
    val id: String,
    val label: String,
    val targetPackage: String,
    val actionHint: String,
) {
    NEW_ROOT_SHELL(
        id = "new_root_shell",
        label = "New Root Shell",
        targetPackage = "com.concorde.os.terminal",
        actionHint = "su",
    ),
    ABOUT_CONCORDE(
        id = "about_concorde",
        label = "About ConcordeOS",
        targetPackage = "com.concorde.os.settings",
        actionHint = "about",
    ),
    STEALTH_UNMOUNT(
        id = "stealth_unmount",
        label = "Stealth Unmount",
        targetPackage = "com.concorde.os.superuser",
        actionHint = "stealth_unmount",
    ),
    SPLIT_CONTROL_CENTER(
        id = "split_control_center",
        label = "Split Control Center",
        targetPackage = "com.concorde.os.systemui",
        actionHint = "control_center",
    ),
}

data class LauncherAppItem(
    val id: String,
    val label: String,
    val packageName: String,
    val accentHex: Long,
    val category: String = "System",
    val tileSize: AppTileSize = AppTileSize.ONE_BY_ONE,
    val pinnedShortcuts: List<InlineAppShortcut> = emptyList(),
    val isBuiltInSuite: Boolean = false,
) {
    val accentColor: Color
        get() = Color(accentHex)

    val sortLetter: Char
        get() = label.trim().firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'
}

data class FluxConfiguration(
    val preset: FluxThemePreset = FluxThemePreset.SUPERSONIC_CRIMSON,
    val clockLayout: FluxClockLayout = FluxClockLayout.STRETCHED,
    val clockFontStyle: FluxClockFontStyle = FluxClockFontStyle.ONE_SANS,
    val darkTheme: Boolean = true,
    val autoDarkIcons: Boolean = true,
)

object LauncherCatalog {
    val defaultSuiteApps: List<LauncherAppItem> = listOf(
        LauncherAppItem(
            id = "com.concorde.os.settings",
            label = "Settings",
            packageName = "com.concorde.os.settings",
            accentHex = 0xFF1A73E8,
            category = "Concorde Suite",
            tileSize = AppTileSize.ONE_BY_TWO,
            pinnedShortcuts = listOf(InlineAppShortcut.ABOUT_CONCORDE),
            isBuiltInSuite = true,
        ),
        LauncherAppItem(
            id = "com.concorde.os.superuser",
            label = "Superuser",
            packageName = "com.concorde.os.superuser",
            accentHex = 0xFFEB0028,
            category = "Concorde Suite",
            tileSize = AppTileSize.ONE_BY_TWO,
            pinnedShortcuts = listOf(InlineAppShortcut.STEALTH_UNMOUNT),
            isBuiltInSuite = true,
        ),
        LauncherAppItem(
            id = "com.concorde.os.terminal",
            label = "Terminal",
            packageName = "com.concorde.os.terminal",
            accentHex = 0xFF1DB954,
            category = "Concorde Suite",
            tileSize = AppTileSize.ONE_BY_ONE,
            isBuiltInSuite = true,
        ),
        LauncherAppItem(
            id = "com.concorde.os.systemui",
            label = "Control Center",
            packageName = "com.concorde.os.systemui",
            accentHex = 0xFF5E6AD2,
            category = "Concorde Suite",
            tileSize = AppTileSize.ONE_BY_ONE,
            isBuiltInSuite = true,
        ),
        LauncherAppItem(
            id = "builtin.files",
            label = "Files",
            packageName = "com.android.documentsui",
            accentHex = 0xFFF5A623,
            category = "Utilities",
        ),
        LauncherAppItem(
            id = "builtin.browser",
            label = "Browser",
            packageName = "org.chromium.chrome",
            accentHex = 0xFF00B4D8,
            category = "Internet",
        ),
        LauncherAppItem(
            id = "builtin.camera",
            label = "Camera",
            packageName = "com.android.camera2",
            accentHex = 0xFF9B5DE5,
            category = "Media",
        ),
        LauncherAppItem(
            id = "builtin.gallery",
            label = "Photos",
            packageName = "com.android.gallery3d",
            accentHex = 0xFFFF595E,
            category = "Media",
        ),
        LauncherAppItem(
            id = "builtin.music",
            label = "Music",
            packageName = "com.android.music",
            accentHex = 0xFFFF006E,
            category = "Media",
        ),
        LauncherAppItem(
            id = "builtin.notes",
            label = "Notes",
            packageName = "com.concorde.notes",
            accentHex = 0xFFFFBE0B,
            category = "Productivity",
        ),
    )

    val alphabetRail: List<Char> = ('A'..'Z').toList() + '#'

    /**
     * Fuzzy subsequence + substring matcher used by the bottom-anchored Fluid App Drawer search bar.
     */
    fun fuzzyMatchApps(apps: List<LauncherAppItem>, query: String): List<LauncherAppItem> {
        val normalized = query.trim().lowercase()
        if (normalized.isEmpty()) {
            return apps.sortedWith(
                compareBy(
                    { it.sortLetter == '#' },
                    { it.sortLetter },
                    { it.label.lowercase() },
                ),
            )
        }
        return apps
            .mapNotNull { app ->
                val score = scoreFuzzy(app.label.lowercase(), normalized)
                    .coerceAtLeast(scoreFuzzy(app.packageName.lowercase(), normalized) - 5)
                if (score > 0) app to score else null
            }
            .sortedWith(compareByDescending<Pair<LauncherAppItem, Int>> { it.second }.thenBy { it.first.label.lowercase() })
            .map { it.first }
    }

    private fun scoreFuzzy(candidate: String, query: String): Int {
        if (candidate.startsWith(query)) return 100 + query.length
        val idx = candidate.indexOf(query)
        if (idx >= 0) return 75 - idx.coerceAtMost(40) + query.length
        var qi = 0
        var consecutive = 0
        var bonus = 0
        for (ch in candidate) {
            if (qi < query.length && ch == query[qi]) {
                qi++
                consecutive++
                bonus += consecutive * 3
            } else {
                consecutive = 0
            }
        }
        return if (qi == query.length) 20 + bonus else 0
    }
}

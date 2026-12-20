package com.concorde.os.settings.model

import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.HardwareSpoofProfile
import com.concorde.os.protocol.TrinityMode

enum class SettingsPage(val title: String) {
    HOME("Settings"),
    WALLPAPER_STYLE("Wallpaper & Style"),
    TRINITY_ENGINE("Trinity Engine"),
    PRIVACY_SPOOFER("Privacy & Identity Spoofer"),
    HOST_BRIDGE("Host Bridge (O+ Connect)"),
    ABOUT_CONCORDE("About ConcordeOS"),
}

data class SettingsMenuItem(
    val id: String,
    val page: SettingsPage,
    val section: String,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val badgeColorHex: Long,
)

data class SharedFileEntry(
    val name: String,
    val sizeLabel: String,
    val isDirectory: Boolean,
)

data class SettingsUiState(
    val darkTheme: Boolean = true,
    val autoDarkIcons: Boolean = true,
    val fluxPresetName: String = "Supersonic Crimson",
    val clockFontStyle: FluxClockFontStyle = FluxClockFontStyle.ONE_SANS,
    val cpuVitalization: Boolean = true,
    val ramVitalization: Boolean = true,
    val romVitalization: Boolean = true,
    val virtualRamEnabled: Boolean = true,
    val virtualRamGb: Int = 8,
    val trinityMode: TrinityMode = TrinityMode.BALANCED,
    val activeSpoofProfile: HardwareSpoofProfile = HardwareSpoofPresets.ONEPLUS_15,
    val clipboardSyncEnabled: Boolean = true,
    val deviceName: String = "ConcordeOS One",
)

object SettingsCatalog {
    val fluxPresets: List<String> = listOf(
        "Supersonic Crimson",
        "Obsidian Glass",
        "Ceramic Dawn",
    )

    val allMenuItems: List<SettingsMenuItem> = listOf(
        SettingsMenuItem(
            id = "host_bridge",
            page = SettingsPage.HOST_BRIDGE,
            section = "Connectivity",
            title = "Host Bridge (O+ Connect)",
            subtitle = "Clipboard sync & /sdcard/ConcordeShare",
            keywords = "host bridge o+ connect clipboard share files transfer wifi",
            badgeColorHex = 0xFF1A73E8,
        ),
        SettingsMenuItem(
            id = "wallpaper_style",
            page = SettingsPage.WALLPAPER_STYLE,
            section = "Personalization",
            title = "Wallpaper & Style",
            subtitle = "Flux Themes 2.0, Auto Dark Icon, clock fonts",
            keywords = "wallpaper style flux theme dark light icon font one sans serif",
            badgeColorHex = 0xFFEB0028,
        ),
        SettingsMenuItem(
            id = "trinity_engine",
            page = SettingsPage.TRINITY_ENGINE,
            section = "System & Performance",
            title = "Trinity Engine",
            subtitle = "CPU/RAM/ROM Vitalization & Virtual RAM",
            keywords = "trinity engine cpu ram rom vitalization expansion zram performance balanced battery",
            badgeColorHex = 0xFF1DB954,
        ),
        SettingsMenuItem(
            id = "privacy_spoofer",
            page = SettingsPage.PRIVACY_SPOOFER,
            section = "Security & Privacy",
            title = "Privacy & Identity Spoofer",
            subtitle = "Guest ro.product.* identity presets",
            keywords = "privacy spoof identity build.prop oneplus pixel randomized model serial",
            badgeColorHex = 0xFFF5A623,
        ),
        SettingsMenuItem(
            id = "about_concorde",
            page = SettingsPage.ABOUT_CONCORDE,
            section = "Device",
            title = "About ConcordeOS",
            subtitle = "OS 16.0.0 • Official • Bento Specs",
            keywords = "about device version storage processor ram android gsi root concorde",
            badgeColorHex = 0xFFEB0028,
        ),
    )

    fun filterMenuItems(query: String): List<SettingsMenuItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return allMenuItems
        return allMenuItems.filter { item ->
            item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.keywords.contains(q) ||
                item.section.lowercase().contains(q)
        }
    }

    val fallbackSharedFiles: List<SharedFileEntry> = listOf(
        SharedFileEntry("O+_Welcome_Note.txt", "1.4 KB", false),
        SharedFileEntry("Captures", "Folder", true),
        SharedFileEntry("Concorde_Bench_16.json", "12.8 KB", false),
    )
}

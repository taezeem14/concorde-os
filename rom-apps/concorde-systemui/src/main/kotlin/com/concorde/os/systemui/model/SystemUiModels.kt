package com.concorde.os.systemui.model

import androidx.compose.ui.graphics.Color
import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import com.concorde.os.protocol.FluidAlertCategory

data class QuickSettingTile(
    val id: String,
    val label: String,
    val enabled: Boolean,
    val activeAccentHex: Long = 0xFF1A73E8,
) {
    val activeAccent: Color
        get() = Color(activeAccentHex)
}

data class FloatingWindowTarget(
    val label: String,
    val packageName: String,
    val description: String,
)

object SystemUiCatalog {
    val defaultQuickTiles: List<QuickSettingTile> = listOf(
        QuickSettingTile("bluetooth", "Bluetooth", true, 0xFF1A73E8),
        QuickSettingTile("dnd", "Do Not Disturb", false, 0xFFEB0028),
        QuickSettingTile("rotate", "Auto-rotate", true, 0xFF1A73E8),
        QuickSettingTile("flashlight", "Flashlight", false, 0xFFF5A623),
        QuickSettingTile("dark_mode", "OLED Dark", true, 0xFF5E6AD2),
        QuickSettingTile("screen_record", "Screen Record", false, 0xFFEB0028),
        QuickSettingTile("clipboard_sync", "O+ Clipboard", true, 0xFF1DB954),
        QuickSettingTile("hotspot", "Guest Hotspot", false, 0xFF1A73E8),
        QuickSettingTile("airplane", "Airplane", false, 0xFFF5A623),
        QuickSettingTile("auto_dark_icons", "Auto Dark Icons", true, 0xFF1A73E8),
        QuickSettingTile("stealth_root", "Stealth Root", false, 0xFFEB0028),
        QuickSettingTile("trinity_perf", "Trinity Boost", true, 0xFF1DB954),
    )

    val floatingTargets: List<FloatingWindowTarget> = listOf(
        FloatingWindowTarget("Terminal", "com.concorde.os.terminal", "Open Root Shell beside current app"),
        FloatingWindowTarget("Settings", "com.concorde.os.settings", "Split About ConcordeOS / Trinity"),
        FloatingWindowTarget("Superuser", "com.concorde.os.superuser", "Monitor concorde-sud live logs"),
        FloatingWindowTarget("Launcher", "com.concorde.os.launcher", "Jump to Flux Home canvas"),
    )

    val sampleMediaAlert = FluidCloudEvent(
        alertId = "media_now",
        category = FluidAlertCategory.MEDIA_PLAYBACK,
        title = "Mach One",
        subtitle = "Concorde Audio • Spatial On",
        accentHex = "#1DB954",
        progress = 0.42f,
        actions = listOf("Pause", "Next"),
    )

    val sampleTimerAlert = FluidCloudEvent(
        alertId = "timer_focus",
        category = FluidAlertCategory.TIMER,
        title = "04:19",
        subtitle = "Focus Timer running",
        accentHex = "#F5A623",
        progress = 0.65f,
        actions = listOf("Pause", "Reset"),
    )

    val sampleRootAlert = FluidCloudEvent(
        alertId = "root_prompt_demo",
        category = FluidAlertCategory.ROOT_PROMPT,
        title = "Root Request",
        subtitle = "ConcordeTerminal • uid=10142",
        accentHex = "#EB0028",
        actions = listOf("Allow", "Deny"),
    )

    val sampleRecordAlert = FluidCloudEvent(
        alertId = "screen_rec",
        category = FluidAlertCategory.SCREEN_RECORD,
        title = "01:12 REC",
        subtitle = "120 FPS H.265 • Internal Audio",
        accentHex = "#EB0028",
        actions = listOf("Stop", "Pause"),
    )

    val sampleFileDropAlert = FluidCloudEvent(
        alertId = "file_drop_1",
        category = FluidAlertCategory.FILE_DROP,
        title = "O+ Drop",
        subtitle = "concorde-rootfs-16.tar.zst → Share",
        accentHex = "#1A73E8",
        progress = 0.78f,
        actions = listOf("Open", "Cancel"),
    )

    fun swapTiles(tiles: List<QuickSettingTile>, fromIndex: Int, toIndex: Int): List<QuickSettingTile> {
        if (fromIndex !in tiles.indices || toIndex !in tiles.indices || fromIndex == toIndex) {
            return tiles
        }
        val mutable = tiles.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }
}

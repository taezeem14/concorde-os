package com.concorde.os.terminal.model

enum class TerminalLineKind {
    COMMAND,
    STDOUT,
    STDERR,
    SYSTEM,
}

data class TerminalLine(
    val text: String,
    val kind: TerminalLineKind,
    val isRoot: Boolean = false,
)

data class TerminalSession(
    val id: String,
    val title: String,
    val isRoot: Boolean = false,
    val lines: List<TerminalLine> = listOf(
        TerminalLine(
            "ConcordeOS 16.0.0 (OxygenOS 16 Edition • BreakMach) [ARM64]",
            TerminalLineKind.SYSTEM,
        ),
        TerminalLine(
            "Type a shell command, tap 'su' for root, or run concorde-info / concorde-bridge-ping.",
            TerminalLineKind.SYSTEM,
        ),
    ),
    val history: List<String> = emptyList(),
    val historyCursor: Int = -1,
)

object TerminalExtras {
    val extraKeys: List<String> = listOf(
        "ESC", "TAB", "CTRL", "ALT", "-", "/", "|", "↑", "↓", "←", "→",
    )

    fun buildFallbackInfo(): List<String> = listOf(
        "ConcordeOS Version : 16.0.0 (OS16.0.0.1948_261220 • OFFICIAL)",
        "Android GSI Base   : Android 16 (AOSP Treble ARM64)",
        "Root Provider      : concorde-sud (UID 0 Isolated)",
        "Spoof Profile      : OnePlus 15 (CPH2723 / SM8850)",
        "Trinity Engine     : Balanced • 12.0 GB + 8.0 GB Virtual RAM",
        "Note               : Built-in telemetry (concorde-info binary not on PATH)",
    )

    fun buildFallbackBridgePing(socketAvailable: Boolean): List<String> = if (socketAvailable) {
        listOf(
            "PING /dev/socket/concorde_ctrl.sock ... REACHABLE",
            "Protocol : v1 uint32_be length-prefixed JSON",
            "Clipboard: Sync enabled (Host <-> Guest)",
            "ShareDir : /sdcard/ConcordeShare",
        )
    } else {
        listOf(
            "PING /dev/socket/concorde_ctrl.sock ... NOT BOUND (standalone mode)",
            "Protocol : v1 uint32_be length-prefixed JSON (ready)",
            "ShareDir : /sdcard/ConcordeShare (fallback preview)",
            "Tip      : Boot inside ConcordeOS container for live Host O+ Connect RTT.",
        )
    }

    fun applyKeyToInput(
        currentInput: String,
        key: String,
        ctrlActive: Boolean,
        altActive: Boolean,
    ): String = when (key) {
        "ESC" -> ""
        "TAB" -> "$currentInput  "
        "CTRL", "ALT", "↑", "↓", "←", "→" -> currentInput
        else -> {
            val prefix = buildString {
                if (ctrlActive) append("^")
                if (altActive) append("M-")
            }
            currentInput + prefix + key
        }
    }

    fun navigateHistory(
        history: List<String>,
        currentCursor: Int,
        directionUp: Boolean,
    ): Pair<Int, String?> {
        if (history.isEmpty()) return -1 to null
        val nextCursor = if (directionUp) {
            if (currentCursor == -1) history.lastIndex else (currentCursor - 1).coerceAtLeast(0)
        } else {
            if (currentCursor == -1 || currentCursor >= history.lastIndex) -1 else currentCursor + 1
        }
        return if (nextCursor == -1) -1 to "" else nextCursor to history[nextCursor]
    }
}

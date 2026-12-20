package com.concorde.os.terminal

import com.concorde.os.terminal.model.TerminalExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalModelsTest {
    @Test
    fun extraKeyBarContainsAllRequiredKeys() {
        val expected = listOf("ESC", "TAB", "CTRL", "ALT", "-", "/", "|", "↑", "↓", "←", "→")
        assertEquals(expected, TerminalExtras.extraKeys)
    }

    @Test
    fun applyKeyAndHistoryNavigationWork() {
        assertEquals("ls -", TerminalExtras.applyKeyToInput("ls ", "-", ctrlActive = false, altActive = false))
        assertEquals("", TerminalExtras.applyKeyToInput("ls", "ESC", ctrlActive = false, altActive = false))

        val history = listOf("id", "uname -a", "concorde-info")
        val (c1, h1) = TerminalExtras.navigateHistory(history, -1, directionUp = true)
        assertEquals(2, c1)
        assertEquals("concorde-info", h1)

        val (c2, h2) = TerminalExtras.navigateHistory(history, c1, directionUp = true)
        assertEquals(1, c2)
        assertEquals("uname -a", h2)
    }

    @Test
    fun fallbackDiagnosticsContainTelemetry() {
        assertTrue(TerminalExtras.buildFallbackInfo().any { it.contains("16.0.0") })
        assertTrue(TerminalExtras.buildFallbackBridgePing(false).any { it.contains("concorde_ctrl.sock") })
    }
}

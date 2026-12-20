package com.concorde.os.systemui

import com.concorde.os.systemui.model.SystemUiCatalog
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemUiModelsTest {
    @Test
    fun swapTilesReordersExpectedPositions() {
        val original = SystemUiCatalog.defaultQuickTiles
        val firstId = original[0].id
        val secondId = original[1].id
        val swapped = SystemUiCatalog.swapTiles(original, 0, 1)
        assertEquals(secondId, swapped[0].id)
        assertEquals(firstId, swapped[1].id)
    }
}

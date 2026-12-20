package com.concorde.os.launcher

import com.concorde.os.launcher.model.AppTileSize
import com.concorde.os.launcher.model.LauncherCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherModelsTest {
    @Test
    fun tileResizeCyclesCorrectly() {
        assertEquals(AppTileSize.ONE_BY_TWO, AppTileSize.ONE_BY_ONE.nextSize())
        assertEquals(AppTileSize.TWO_BY_TWO, AppTileSize.ONE_BY_TWO.nextSize())
        assertEquals(AppTileSize.ONE_BY_ONE, AppTileSize.TWO_BY_TWO.nextSize())
    }

    @Test
    fun fuzzySearchMatchesSubsequenceAndPrefix() {
        val apps = LauncherCatalog.defaultSuiteApps
        val exact = LauncherCatalog.fuzzyMatchApps(apps, "sup")
        assertTrue(exact.isNotEmpty())
        assertEquals("Superuser", exact.first().label)

        val subseq = LauncherCatalog.fuzzyMatchApps(apps, "tml")
        assertTrue(subseq.any { it.label == "Terminal" })
    }

    @Test
    fun symbolSortBucketAppearsAfterLetters() {
        val symbolApp = LauncherCatalog.defaultSuiteApps.first().copy(id = "sym", label = "7-Zip")
        val alphaApp = LauncherCatalog.defaultSuiteApps.first().copy(id = "alp", label = "Alpha")
        val sorted = LauncherCatalog.fuzzyMatchApps(listOf(symbolApp, alphaApp), "")
        assertEquals("Alpha", sorted.first().label)
        assertEquals("7-Zip", sorted.last().label)
    }
}

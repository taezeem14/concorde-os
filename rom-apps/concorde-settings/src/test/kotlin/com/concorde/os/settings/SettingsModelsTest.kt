package com.concorde.os.settings

import com.concorde.os.settings.model.SettingsCatalog
import com.concorde.os.settings.model.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsModelsTest {
    @Test
    fun searchFilterMatchesKeywordsAndTitle() {
        val trinity = SettingsCatalog.filterMenuItems("zram")
        assertTrue(trinity.any { it.page == SettingsPage.TRINITY_ENGINE })

        val spoof = SettingsCatalog.filterMenuItems("build.prop")
        assertEquals(1, spoof.size)
        assertEquals(SettingsPage.PRIVACY_SPOOFER, spoof.first().page)

        val about = SettingsCatalog.filterMenuItems("concorde")
        assertTrue(about.any { it.page == SettingsPage.ABOUT_CONCORDE })
    }
}

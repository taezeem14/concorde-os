package com.concorde.os.host

import com.concorde.os.host.data.IdentitySpooferManager
import com.concorde.os.host.data.OtaRomDownloader
import com.concorde.os.protocol.HardwareSpoofPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class OtaAndSpoofTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val downloader = OtaRomDownloader()
    private val spoofer = IdentitySpooferManager()

    @Test
    fun `sha256 verification passes for matching digest and fails on mismatch`() {
        val file = tempFolder.newFile("rom.bin")
        file.writeBytes("concorde-os-16.0.0-mach1".toByteArray(StandardCharsets.UTF_8))

        val expected = downloader.computeSha256(file)
        assertEquals(64, expected.length)
        assertTrue(downloader.verifySha256(file, expected))
        assertTrue(downloader.verifySha256(file, expected.uppercase()))

        val wrong = "a".repeat(64)
        assertFalse(downloader.verifySha256(file, wrong))
        assertFalse(downloader.verifySha256(file, "0".repeat(64)))
        assertFalse(downloader.verifySha256(file, "not-a-valid-hex-digest"))
        assertFalse(downloader.verifySha256(File(tempFolder.root, "missing.bin"), expected))
    }

    @Test
    fun `fallback manifest is marked fallback and rejects all-zero placeholder sha256`() {
        val manifest = OtaRomDownloader.builtInFallbackManifest()
        assertTrue(manifest.isFallbackCatalog)
        assertEquals("16.0.0-mach1", manifest.latestVersion)
        val latest = manifest.resolveLatestRelease()
        assertEquals("16.0.0-mach1", latest?.version)
        assertEquals("arm64-v8a", latest?.architecture)
        assertFalse(latest!!.hasValidSha256Format())
    }

    @Test
    fun `identity spoofer writes build prop overlays atomically and generates unique profiles`() {
        val vmDir = tempFolder.newFolder("vm-test")
        val rootfsDir = tempFolder.newFolder("rootfs-test")
        val profile = HardwareSpoofPresets.ONEPLUS_15

        spoofer.applyProfile("vm-test", vmDir, rootfsDir, profile)

        val overlayProp = File(vmDir, "overlays/spoof.prop")
        val guestProp = File(rootfsDir, "system/etc/concorde.spoof.prop")
        assertTrue(overlayProp.isFile)
        assertTrue(guestProp.isFile)

        val content = overlayProp.readText()
        assertTrue(content.contains("ro.product.model=CPH2723"))
        assertTrue(content.contains("ro.soc.model=SM8850"))
        assertTrue(content.contains("ro.build.tags=release-keys"))
        assertEquals(content, guestProp.readText())

        val json = spoofer.serializeProfile(profile)
        assertEquals(profile, spoofer.parseProfile(json))

        val r1 = spoofer.generateRandomizedProfile(seed = 42L)
        val r2 = spoofer.generateRandomizedProfile(seed = 42L)
        val r3 = spoofer.generateRandomizedProfile(seed = 99L)
        assertEquals(r1, r2)
        assertNotEquals(r1.bootloaderSerial, r3.bootloaderSerial)
    }
}

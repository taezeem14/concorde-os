package com.concorde.os.host

import com.concorde.os.host.data.ArchiveSecurityException
import com.concorde.os.host.data.TarZstArchiveExtractor
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

class TarSlipSanitizerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val extractor = TarZstArchiveExtractor()

    @Test
    fun `allows valid relative paths within root`() {
        val root = tempFolder.newFolder("rootfs")
        val target = extractor.resolveSafeEntryTarget(root, "system/etc/concorde.spoof.prop")
        assertTrue(target.canonicalPath.startsWith(root.canonicalPath + File.separator))
        assertEquals(File(root, "system/etc/concorde.spoof.prop").canonicalPath, target.canonicalPath)
    }

    @Test
    fun `allows valid relative symlink inside root`() {
        val root = tempFolder.newFolder("rootfs")
        val target = extractor.resolveSafeEntryTarget(
            destinationRoot = root,
            entryName = "system/bin/mytool",
            linkTarget = "../lib/tool_impl",
        )
        assertEquals(File(root, "system/bin/mytool").canonicalPath, target.canonicalPath)
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects parent directory traversal`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "../../etc/passwd")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects nested backslash traversal`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "system\\..\\..\\outside.txt")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects absolute unix path`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "/etc/shadow")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects windows drive path`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "C:/Windows/System32/cmd.exe")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects null byte injection`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "system/bin/sh\u0000.txt")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects blank entry name`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(root, "   ")
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects symlink escaping destination root`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(
            destinationRoot = root,
            entryName = "system/bin/evil",
            linkTarget = "../../../etc/passwd",
        )
    }

    @Test(expected = ArchiveSecurityException::class)
    fun `rejects absolute symlink target`() {
        val root = tempFolder.newFolder("rootfs")
        extractor.resolveSafeEntryTarget(
            destinationRoot = root,
            entryName = "system/bin/evil",
            linkTarget = "/system/bin/sh",
        )
    }

    @Test
    fun `extract rejects malicious tar-slip archive without writing outside root`() {
        val parent = tempFolder.newFolder("sandbox")
        val dest = File(parent, "rootfs").apply { mkdirs() }
        val escapedFile = File(parent, "pwned.txt")
        val maliciousArchive = File(parent, "malicious.tar.zst")

        val payload = "pwned".toByteArray(StandardCharsets.UTF_8)
        val tarBytes = ByteArrayOutputStream().use { baos ->
            TarArchiveOutputStream(baos).use { tarOut ->
                val entry = TarArchiveEntry("../pwned.txt")
                entry.size = payload.size.toLong()
                tarOut.putArchiveEntry(entry)
                tarOut.write(payload)
                tarOut.closeArchiveEntry()
                tarOut.finish()
            }
            baos.toByteArray()
        }

        FileOutputStream(maliciousArchive).use { fos ->
            extractor.openZstdOutputStream(fos).use { zstdOut ->
                zstdOut.write(tarBytes)
            }
        }

        try {
            extractor.extract(maliciousArchive, dest)
            fail("Expected ArchiveSecurityException for Tar-Slip entry")
        } catch (_: ArchiveSecurityException) {
            assertFalse("Escaped file must never be created", escapedFile.exists())
        }
    }
}

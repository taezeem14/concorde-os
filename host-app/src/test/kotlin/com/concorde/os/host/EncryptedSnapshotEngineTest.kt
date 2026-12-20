package com.concorde.os.host

import com.concorde.os.host.data.EncryptedSnapshotEngine
import com.concorde.os.host.data.TarZstArchiveExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EncryptedSnapshotEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // Reduced Argon2id cost solely for fast unit-test execution; exercises the full Argon2id+AES-256-GCM path.
    private val engine = EncryptedSnapshotEngine(
        archiveExtractor = TarZstArchiveExtractor(),
        memoryKiB = 8_192,
        iterations = 1,
        parallelism = 1,
    )

    private fun createSampleRootfs(): File {
        val rootfs = tempFolder.newFolder("rootfs_src")
        File(rootfs, "system/etc").mkdirs()
        File(rootfs, "system/etc/concorde.spoof.prop").writeText("ro.product.model=CPH2723\n")
        File(rootfs, "sdcard/ConcordeShare").mkdirs()
        File(rootfs, "sdcard/ConcordeShare/hello.txt").writeText("Never Settle — ConcordeOS 16\n")
        return rootfs
    }

    @Test
    fun `plain tar zst snapshot packs and restores atomically`() {
        val src = createSampleRootfs()
        val archive = File(tempFolder.root, "plain.tar.zst")
        val restored = File(tempFolder.root, "restored_plain")

        val artifact = engine.createSnapshot(src, archive, passphrase = null)
        assertFalse(artifact.encrypted)
        assertFalse(engine.isEncryptedArchive(archive))
        assertTrue(artifact.sizeBytes > 0L)
        assertEquals(64, artifact.sha256.length)

        engine.restoreSnapshot(archive, restored, passphrase = null, expectedSha256 = artifact.sha256)
        assertEquals(
            "ro.product.model=CPH2723\n",
            File(restored, "system/etc/concorde.spoof.prop").readText(),
        )
        assertEquals(
            "Never Settle — ConcordeOS 16\n",
            File(restored, "sdcard/ConcordeShare/hello.txt").readText(),
        )
    }

    @Test
    fun `encrypted snapshot roundtrips with Argon2id and AES-256-GCM`() {
        val src = createSampleRootfs()
        val archive = File(tempFolder.root, "secure.tar.zst.enc")
        val restored = File(tempFolder.root, "restored_secure")
        val passphrase = "Concorde-Mach2-CorrectPass!".toCharArray()

        val artifact = engine.createSnapshot(src, archive, passphrase = passphrase)
        assertTrue(artifact.encrypted)
        assertTrue(engine.isEncryptedArchive(archive))
        assertTrue(artifact.sizeBytes > EncryptedSnapshotEngine.MAGIC_BYTES.size)

        engine.restoreSnapshot(
            snapshotArchive = archive,
            targetRootfsDir = restored,
            passphrase = passphrase,
            expectedSha256 = artifact.sha256,
        )
        assertEquals(
            "ro.product.model=CPH2723\n",
            File(restored, "system/etc/concorde.spoof.prop").readText(),
        )
    }

    @Test
    fun `encrypted snapshot rejects wrong passphrase`() {
        val src = createSampleRootfs()
        val archive = File(tempFolder.root, "wrong_pass.tar.zst.enc")
        val restored = File(tempFolder.root, "restored_wrong")

        engine.createSnapshot(src, archive, passphrase = "CorrectHorseBatteryStaple".toCharArray())

        try {
            engine.restoreSnapshot(archive, restored, passphrase = "WrongPassword!".toCharArray())
            fail("Expected SecurityException when decrypting with wrong passphrase")
        } catch (_: SecurityException) {
            assertFalse("Target rootfs must not be populated on failed auth", restored.exists())
        }
    }

    @Test
    fun `encrypted snapshot rejects tampered ciphertext byte via GCM auth tag`() {
        val src = createSampleRootfs()
        val archive = File(tempFolder.root, "tampered.tar.zst.enc")
        val restored = File(tempFolder.root, "restored_tampered")
        val pass = "IntegrityKey-16!".toCharArray()

        engine.createSnapshot(src, archive, passphrase = pass)

        // Flip one bit near the end inside ciphertext / GCM tag.
        val bytes = archive.readBytes()
        val tamperIndex = bytes.lastIndex - 3
        bytes[tamperIndex] = (bytes[tamperIndex].toInt() xor 0xFF).toByte()
        archive.writeBytes(bytes)

        try {
            engine.restoreSnapshot(archive, restored, passphrase = pass)
            fail("Expected SecurityException on tampered ciphertext")
        } catch (_: SecurityException) {
            assertFalse("Target rootfs must not be populated on tampered archive", restored.exists())
        }
    }

    @Test
    fun `encrypted snapshot rejects tampered header byte via GCM AAD`() {
        val src = createSampleRootfs()
        val archive = File(tempFolder.root, "tampered_aad.tar.zst.enc")
        val restored = File(tempFolder.root, "restored_aad")
        val pass = "AadKey-16!".toCharArray()

        engine.createSnapshot(src, archive, passphrase = pass)

        // Flip one bit in the salt region (authenticated as GCM AAD).
        val bytes = archive.readBytes()
        val saltByteIndex = EncryptedSnapshotEngine.MAGIC_BYTES.size + 14
        bytes[saltByteIndex] = (bytes[saltByteIndex].toInt() xor 0x01).toByte()
        archive.writeBytes(bytes)

        try {
            engine.restoreSnapshot(archive, restored, passphrase = pass)
            fail("Expected SecurityException on tampered header AAD")
        } catch (_: SecurityException) {
            assertFalse(restored.exists())
        }
    }
}

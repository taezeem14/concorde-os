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

    @Test
    fun `chunked V2 snapshot roundtrips across multiple chunks and rejects truncation or trailing data`() {
        val chunkedEngine = EncryptedSnapshotEngine(
            archiveExtractor = TarZstArchiveExtractor(),
            memoryKiB = 8_192,
            iterations = 1,
            parallelism = 1,
            chunkSizeBytes = 4_096,
        )
        val plain = File(tempFolder.root, "multi_chunk.bin")
        val payload = ByteArray(11_500) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
        plain.writeBytes(payload)

        val enc = File(tempFolder.root, "multi_chunk.enc")
        val dec = File(tempFolder.root, "multi_chunk.dec")
        val pass = "ChunkedV2-Pass!".toCharArray()

        chunkedEngine.encryptFile(plain, enc, pass)
        assertTrue(chunkedEngine.isEncryptedArchive(enc))
        assertEquals(
            EncryptedSnapshotEngine.SNAPSHOT_MAGIC_V2,
            String(enc.readBytes().copyOfRange(0, EncryptedSnapshotEngine.MAGIC_BYTES_V2.size)),
        )

        chunkedEngine.decryptFile(enc, dec, pass)
        assertTrue(payload.contentEquals(dec.readBytes()))

        // Truncated final chunk must fail
        val truncated = File(tempFolder.root, "multi_chunk_trunc.enc")
        val fullBytes = enc.readBytes()
        truncated.writeBytes(fullBytes.copyOfRange(0, fullBytes.size - 10))
        try {
            chunkedEngine.decryptFile(truncated, File(tempFolder.root, "out_trunc.bin"), pass)
            fail("Expected SecurityException on truncated V2 archive")
        } catch (_: SecurityException) {
            assertFalse(File(tempFolder.root, "out_trunc.bin").exists())
        }

        // Trailing bytes after final chunk must fail
        val trailing = File(tempFolder.root, "multi_chunk_trail.enc")
        trailing.writeBytes(fullBytes + byteArrayOf(0x00, 0x01, 0x02))
        try {
            chunkedEngine.decryptFile(trailing, File(tempFolder.root, "out_trail.bin"), pass)
            fail("Expected SecurityException on trailing bytes after V2 final chunk")
        } catch (_: SecurityException) {
            assertFalse(File(tempFolder.root, "out_trail.bin").exists())
        }
    }

    @Test
    fun `legacy V1 encrypted snapshot remains backward compatible`() {
        val plain = File(tempFolder.root, "legacy_v1.bin")
        val payload = "ConcordeOS Legacy V1 Snapshot Payload".toByteArray()
        plain.writeBytes(payload)

        val encV1 = File(tempFolder.root, "legacy_v1.enc")
        val decV1 = File(tempFolder.root, "legacy_v1.dec")
        val pass = "LegacyV1-Key!".toCharArray()

        engine.encryptFileV1ForCompatTest(plain, encV1, pass)
        assertTrue(engine.isEncryptedArchive(encV1))
        assertEquals(
            EncryptedSnapshotEngine.SNAPSHOT_MAGIC,
            String(encV1.readBytes().copyOfRange(0, EncryptedSnapshotEngine.MAGIC_BYTES.size)),
        )

        engine.decryptFile(encV1, decV1, pass)
        assertTrue(payload.contentEquals(decV1.readBytes()))
    }
}

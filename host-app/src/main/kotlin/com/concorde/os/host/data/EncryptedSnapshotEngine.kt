package com.concorde.os.host.data

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Metadata returned after atomically creating a VM rootfs snapshot archive.
 */
data class SnapshotArtifact(
    val archiveFile: File,
    val sizeBytes: Long,
    val sha256: String,
    val encrypted: Boolean,
)

/**
 * Atomic, optionally zero-knowledge encrypted `.tar.zst` snapshot engine.
 *
 * When a passphrase is supplied, the packed `.tar.zst` archive is encrypted using:
 * - **KDF:** Argon2id (`ARGON2_id`, 16-byte random salt, default 65536 KiB memory, 3 iterations, parallelism 1)
 * - **AEAD:** `AES/GCM/NoPadding` (256-bit key, 12-byte random IV, 128-bit authentication tag)
 * - **Header:** magic `"CONCORDE_SNAP_V1"` + KDF parameters + salt + IV authenticated as GCM AAD
 */
class EncryptedSnapshotEngine(
    private val archiveExtractor: TarZstArchiveExtractor = TarZstArchiveExtractor(),
    private val otaDownloader: OtaRomDownloader = OtaRomDownloader(),
    private val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val parallelism: Int = DEFAULT_PARALLELISM,
) {
    private val secureRandom = SecureRandom()

    /**
     * Atomically packs [sourceRootfsDir] into [destinationArchive], encrypting it with
     * Argon2id + AES-256-GCM if [passphrase] is non-null and non-empty.
     */
    fun createSnapshot(
        sourceRootfsDir: File,
        destinationArchive: File,
        passphrase: CharArray? = null,
    ): SnapshotArtifact {
        destinationArchive.parentFile?.mkdirs()
        val encrypted = passphrase != null && passphrase.isNotEmpty()
        val stagingPlain = File(destinationArchive.parentFile, ".snap-plain-${UUID.randomUUID()}.tar.zst")
        val stagingFinal = File(destinationArchive.parentFile, ".snap-out-${UUID.randomUUID()}.tmp")

        try {
            archiveExtractor.pack(sourceRootfsDir, stagingPlain)
            if (encrypted) {
                encryptFile(stagingPlain, stagingFinal, passphrase!!)
            } else {
                replaceFileAtomically(stagingPlain, stagingFinal)
            }
            replaceFileAtomically(stagingFinal, destinationArchive)
            val sha256 = otaDownloader.computeSha256(destinationArchive)
            return SnapshotArtifact(
                archiveFile = destinationArchive,
                sizeBytes = destinationArchive.length(),
                sha256 = sha256,
                encrypted = encrypted,
            )
        } catch (t: Throwable) {
            stagingFinal.delete()
            throw t
        } finally {
            stagingPlain.delete()
        }
    }

    /**
     * Atomically restores [snapshotArchive] into [targetRootfsDir].
     * Automatically detects `"CONCORDE_SNAP_V1"` encrypted headers and verifies the GCM tag
     * before swapping the extracted rootfs directory into place.
     */
    fun restoreSnapshot(
        snapshotArchive: File,
        targetRootfsDir: File,
        passphrase: CharArray? = null,
        expectedSha256: String? = null,
    ) {
        if (!snapshotArchive.isFile) {
            throw IOException("Snapshot archive not found: ${snapshotArchive.absolutePath}")
        }
        if (!expectedSha256.isNullOrBlank() && !otaDownloader.verifySha256(snapshotArchive, expectedSha256)) {
            throw SecurityException("Snapshot SHA-256 integrity check failed for ${snapshotArchive.name}")
        }

        val parentDir = targetRootfsDir.parentFile ?: snapshotArchive.parentFile
        parentDir?.mkdirs()
        val tempPlain = File(parentDir, ".restore-plain-${UUID.randomUUID()}.tar.zst")
        val tempExtractDir = File(parentDir, ".restore-rootfs-${UUID.randomUUID()}")
        val backupDir = File(parentDir, ".restore-backup-${UUID.randomUUID()}")

        try {
            val archiveToExtract = if (isEncryptedArchive(snapshotArchive)) {
                if (passphrase == null || passphrase.isEmpty()) {
                    throw SecurityException("Passphrase required to restore encrypted snapshot")
                }
                decryptFile(snapshotArchive, tempPlain, passphrase)
                tempPlain
            } else {
                snapshotArchive
            }

            archiveExtractor.extract(archiveToExtract, tempExtractDir)

            // Atomic directory swap with rollback on failure.
            val hadExisting = targetRootfsDir.exists()
            if (hadExisting) {
                moveDirectory(targetRootfsDir, backupDir)
            }
            try {
                moveDirectory(tempExtractDir, targetRootfsDir)
            } catch (t: Throwable) {
                if (hadExisting && backupDir.exists() && !targetRootfsDir.exists()) {
                    runCatching { moveDirectory(backupDir, targetRootfsDir) }
                }
                throw t
            }
            if (backupDir.exists()) {
                backupDir.deleteRecursively()
            }
        } finally {
            tempPlain.delete()
            if (tempExtractDir.exists()) {
                tempExtractDir.deleteRecursively()
            }
        }
    }

    /**
     * Checks whether [file] starts with the `"CONCORDE_SNAP_V1"` encrypted snapshot magic header.
     */
    fun isEncryptedArchive(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC_BYTES.size) return false
        val probe = ByteArray(MAGIC_BYTES.size)
        FileInputStream(file).use { input ->
            val read = input.read(probe)
            if (read != MAGIC_BYTES.size) return false
        }
        return probe.contentEquals(MAGIC_BYTES)
    }

    /**
     * Encrypts raw bytes into a `"CONCORDE_SNAP_V1"` Argon2id + AES-256-GCM envelope.
     */
    fun encryptFile(sourcePlain: File, destEncrypted: File, passphrase: CharArray) {
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt, memoryKiB, iterations, parallelism)

        try {
            val headerBytes = buildHeaderBytes(memoryKiB, iterations, parallelism, salt, iv)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            cipher.updateAAD(headerBytes)

            FileOutputStream(destEncrypted).use { fos ->
                fos.write(headerBytes)
                FileInputStream(sourcePlain).use { fis ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read < 0) break
                        val chunk = cipher.update(buffer, 0, read)
                        if (chunk != null && chunk.isNotEmpty()) {
                            fos.write(chunk)
                        }
                    }
                }
                val finalBlock = cipher.doFinal()
                if (finalBlock != null && finalBlock.isNotEmpty()) {
                    fos.write(finalBlock)
                }
                fos.flush()
                fos.fd.sync()
            }
        } finally {
            Arrays.fill(keyBytes, 0.toByte())
        }
    }

    /**
     * Decrypts a `"CONCORDE_SNAP_V1"` Argon2id + AES-256-GCM archive into [destPlain].
     *
     * Deletes [destPlain] and throws [SecurityException] if the passphrase is wrong or if any
     * header/ciphertext/tag byte has been tampered with.
     */
    fun decryptFile(sourceEncrypted: File, destPlain: File, passphrase: CharArray) {
        var keyBytes: ByteArray? = null
        try {
            FileInputStream(sourceEncrypted).use { fis ->
                val dataIn = DataInputStream(fis)
                val magic = ByteArray(MAGIC_BYTES.size)
                dataIn.readFully(magic)
                if (!magic.contentEquals(MAGIC_BYTES)) {
                    throw SecurityException("Invalid encrypted snapshot header magic")
                }

                val memKiB = dataIn.readInt()
                val iters = dataIn.readInt()
                val paral = dataIn.readInt()
                if (memKiB !in 1024..2_097_152 || iters !in 1..64 || paral !in 1..16) {
                    throw SecurityException("Invalid Argon2id parameters in snapshot header")
                }

                val saltLen = dataIn.readUnsignedByte()
                if (saltLen !in 8..64) {
                    throw SecurityException("Invalid salt length in snapshot header: $saltLen")
                }
                val salt = ByteArray(saltLen)
                dataIn.readFully(salt)

                val ivLen = dataIn.readUnsignedByte()
                if (ivLen != IV_LENGTH_BYTES) {
                    throw SecurityException("Invalid GCM IV length in snapshot header: $ivLen")
                }
                val iv = ByteArray(ivLen)
                dataIn.readFully(iv)

                val headerBytes = buildHeaderBytes(memKiB, iters, paral, salt, iv)
                keyBytes = deriveKey(passphrase, salt, memKiB, iters, paral)

                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(keyBytes, "AES"),
                    GCMParameterSpec(GCM_TAG_BITS, iv),
                )
                cipher.updateAAD(headerBytes)

                // Stream through Cipher directly so AEADBadTagException is never swallowed
                // by CipherInputStream on older Android/Conscrypt builds, and flush/sync before close.
                FileOutputStream(destPlain).use { fos ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read < 0) break
                        val chunk = cipher.update(buffer, 0, read)
                        if (chunk != null && chunk.isNotEmpty()) {
                            fos.write(chunk)
                        }
                    }
                    val finalBlock = cipher.doFinal()
                    if (finalBlock != null && finalBlock.isNotEmpty()) {
                        fos.write(finalBlock)
                    }
                    fos.flush()
                    fos.fd.sync()
                }
            }
        } catch (e: IOException) {
            destPlain.delete()
            if (isGcmAuthFailure(e)) {
                throw SecurityException("Snapshot decryption failed: wrong passphrase or tampered archive", e)
            }
            throw e
        } catch (e: GeneralSecurityException) {
            destPlain.delete()
            throw SecurityException("Snapshot decryption failed: wrong passphrase or tampered archive", e)
        } finally {
            keyBytes?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    private fun deriveKey(
        passphrase: CharArray,
        salt: ByteArray,
        memKiB: Int,
        iters: Int,
        paral: Int,
    ): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(memKiB)
            .withIterations(iters)
            .withParallelism(paral)
            .build()

        val generator = Argon2BytesGenerator()
        generator.init(params)
        val out = ByteArray(KEY_LENGTH_BYTES)
        val passCopy = passphrase.copyOf()
        try {
            generator.generateBytes(passCopy, out)
            return out
        } finally {
            Arrays.fill(passCopy, '\u0000')
        }
    }

    private fun buildHeaderBytes(
        memKiB: Int,
        iters: Int,
        paral: Int,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray {
        val baos = ByteArrayOutputStream(MAGIC_BYTES.size + 14 + salt.size + iv.size)
        DataOutputStream(baos).use { dos ->
            dos.write(MAGIC_BYTES)
            dos.writeInt(memKiB)
            dos.writeInt(iters)
            dos.writeInt(paral)
            dos.writeByte(salt.size)
            dos.write(salt)
            dos.writeByte(iv.size)
            dos.write(iv)
        }
        return baos.toByteArray()
    }

    private fun isGcmAuthFailure(t: Throwable?): Boolean {
        var cursor = t
        while (cursor != null) {
            if (cursor is GeneralSecurityException) return true
            val msg = cursor.message.orEmpty()
            if (msg.contains("AEADBadTag", ignoreCase = true) ||
                msg.contains("tag mismatch", ignoreCase = true) ||
                msg.contains("mac check", ignoreCase = true)
            ) {
                return true
            }
            cursor = cursor.cause
        }
        return false
    }

    private fun replaceFileAtomically(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun moveDirectory(source: File, destination: File) {
        if (!source.renameTo(destination)) {
            source.copyRecursively(destination, overwrite = true)
            source.deleteRecursively()
        }
    }

    companion object {
        const val SNAPSHOT_MAGIC: String = "CONCORDE_SNAP_V1"
        val MAGIC_BYTES: ByteArray = SNAPSHOT_MAGIC.toByteArray(StandardCharsets.US_ASCII)

        const val DEFAULT_MEMORY_KIB: Int = 65_536
        const val DEFAULT_ITERATIONS: Int = 3
        const val DEFAULT_PARALLELISM: Int = 1

        private const val SALT_LENGTH_BYTES: Int = 16
        private const val IV_LENGTH_BYTES: Int = 12
        private const val KEY_LENGTH_BYTES: Int = 32
        private const val GCM_TAG_BITS: Int = 128
        private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"
        private const val IO_BUFFER_SIZE: Int = 64 * 1024
    }
}

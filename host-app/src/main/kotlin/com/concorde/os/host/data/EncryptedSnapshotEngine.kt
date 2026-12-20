package com.concorde.os.host.data

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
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
 * When a passphrase is supplied, the packed `.tar.zst` archive is encrypted using the
 * chunked streaming **`CONCORDE_SNAP_V2`** envelope (constant memory for multi-GB rootfs images):
 * - **KDF:** Argon2id (`ARGON2_id`, 16-byte random salt, default 32 MiB memory, 3 iterations, parallelism 1)
 * - **AEAD:** `AES/GCM/NoPadding` per 256 KiB chunk (256-bit key, deterministic nonce `baseIv XOR chunkIndex`,
 *   128-bit auth tag, AAD = `headerBytes || chunkIndex || chunkLen || isLastChunk`)
 *
 * Backward-compatible decryption for legacy single-shot **`CONCORDE_SNAP_V1`** archives is retained.
 */
class EncryptedSnapshotEngine(
    private val archiveExtractor: TarZstArchiveExtractor = TarZstArchiveExtractor(),
    private val otaDownloader: OtaRomDownloader = OtaRomDownloader(),
    private val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val parallelism: Int = DEFAULT_PARALLELISM,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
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
            var swapSucceeded = false
            if (hadExisting) {
                moveDirectory(targetRootfsDir, backupDir)
            }
            try {
                moveDirectory(tempExtractDir, targetRootfsDir)
                swapSucceeded = true
            } catch (t: Throwable) {
                if (hadExisting && backupDir.exists()) {
                    if (targetRootfsDir.exists()) {
                        targetRootfsDir.deleteRecursively()
                    }
                    runCatching { moveDirectory(backupDir, targetRootfsDir) }
                }
                throw t
            } finally {
                if (swapSucceeded && backupDir.exists()) {
                    backupDir.deleteRecursively()
                }
            }
        } finally {
            tempPlain.delete()
            if (tempExtractDir.exists()) {
                tempExtractDir.deleteRecursively()
            }
        }
    }

    /**
     * Checks whether [file] starts with either `"CONCORDE_SNAP_V2"` or legacy `"CONCORDE_SNAP_V1"`.
     */
    fun isEncryptedArchive(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC_BYTES_V2.size) return false
        val probe = ByteArray(MAGIC_BYTES_V2.size)
        FileInputStream(file).use { input ->
            val read = input.read(probe)
            if (read != MAGIC_BYTES_V2.size) return false
        }
        return probe.contentEquals(MAGIC_BYTES_V2) || probe.contentEquals(MAGIC_BYTES)
    }

    /**
     * Encrypts [sourcePlain] into a chunked streaming `"CONCORDE_SNAP_V2"` Argon2id + AES-256-GCM envelope.
     */
    fun encryptFile(sourcePlain: File, destEncrypted: File, passphrase: CharArray) {
        require(chunkSizeBytes in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
            "chunkSizeBytes must be in $MIN_CHUNK_SIZE_BYTES..$MAX_CHUNK_SIZE_BYTES"
        }
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val baseIv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt, memoryKiB, iterations, parallelism)
        var succeeded = false

        try {
            val headerBytes = buildV2HeaderBytes(memoryKiB, iterations, parallelism, salt, baseIv, chunkSizeBytes)
            val secretKey = SecretKeySpec(keyBytes, "AES")
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            var currentBuf = ByteArray(chunkSizeBytes)
            var nextBuf = ByteArray(chunkSizeBytes)

            FileOutputStream(destEncrypted).use { fos ->
                val dataOut = DataOutputStream(fos)
                dataOut.write(headerBytes)

                FileInputStream(sourcePlain).use { fis ->
                    var chunkIndex = 0L
                    var currentLen = readUpTo(fis, currentBuf, chunkSizeBytes)
                    while (true) {
                        val nextLen = if (currentLen == chunkSizeBytes) {
                            readUpTo(fis, nextBuf, chunkSizeBytes)
                        } else {
                            0
                        }
                        val isLast = nextLen == 0
                        val isLastFlag: Byte = if (isLast) 1 else 0

                        val chunkIv = deriveChunkNonce(baseIv, chunkIndex)
                        val aad = buildV2ChunkAad(headerBytes, chunkIndex, currentLen, isLastFlag)
                        cipher.init(
                            Cipher.ENCRYPT_MODE,
                            secretKey,
                            GCMParameterSpec(GCM_TAG_BITS, chunkIv),
                        )
                        cipher.updateAAD(aad)
                        val sealedChunk = cipher.doFinal(currentBuf, 0, currentLen)

                        dataOut.writeByte(isLastFlag.toInt())
                        dataOut.writeInt(currentLen)
                        dataOut.write(sealedChunk)

                        if (isLast) break
                        val swap = currentBuf
                        currentBuf = nextBuf
                        nextBuf = swap
                        currentLen = nextLen
                        chunkIndex += 1L
                    }
                }
                dataOut.flush()
                fos.fd.sync()
            }
            succeeded = true
        } finally {
            Arrays.fill(keyBytes, 0.toByte())
            if (!succeeded) {
                destEncrypted.delete()
            }
        }
    }

    /**
     * Encrypts [sourcePlain] using the legacy single-shot `"CONCORDE_SNAP_V1"` format.
     * Exposed internally for V1 backward-compatibility verification in unit tests.
     */
    internal fun encryptFileV1ForCompatTest(sourcePlain: File, destEncrypted: File, passphrase: CharArray) {
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt, memoryKiB, iterations, parallelism)
        var succeeded = false
        try {
            val headerBytes = buildV1HeaderBytes(memoryKiB, iterations, parallelism, salt, iv)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(headerBytes)
            FileOutputStream(destEncrypted).use { fos ->
                fos.write(headerBytes)
                FileInputStream(sourcePlain).use { fis ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read < 0) break
                        val chunk = cipher.update(buffer, 0, read)
                        if (chunk != null && chunk.isNotEmpty()) fos.write(chunk)
                    }
                }
                val finalBlock = cipher.doFinal()
                if (finalBlock != null && finalBlock.isNotEmpty()) fos.write(finalBlock)
                fos.flush()
                fos.fd.sync()
            }
            succeeded = true
        } finally {
            Arrays.fill(keyBytes, 0.toByte())
            if (!succeeded) destEncrypted.delete()
        }
    }

    /**
     * Decrypts a `"CONCORDE_SNAP_V2"` or legacy `"CONCORDE_SNAP_V1"` Argon2id + AES-256-GCM archive
     * into [destPlain].
     *
     * Always deletes [destPlain] on any failure or authentication error.
     */
    fun decryptFile(sourceEncrypted: File, destPlain: File, passphrase: CharArray) {
        var keyBytes: ByteArray? = null
        var succeeded = false
        try {
            FileInputStream(sourceEncrypted).use { fis ->
                val dataIn = DataInputStream(fis)
                val magic = ByteArray(MAGIC_BYTES_V2.size)
                dataIn.readFully(magic)
                val isV2 = magic.contentEquals(MAGIC_BYTES_V2)
                val isV1 = magic.contentEquals(MAGIC_BYTES)
                if (!isV2 && !isV1) {
                    throw SecurityException("Invalid encrypted snapshot header magic")
                }

                val memKiB = dataIn.readInt()
                val iters = dataIn.readInt()
                val paral = dataIn.readInt()
                if (memKiB !in 1024..MAX_DECRYPT_MEMORY_KIB ||
                    iters !in 1..MAX_DECRYPT_ITERATIONS ||
                    paral !in 1..MAX_DECRYPT_PARALLELISM
                ) {
                    throw SecurityException("Argon2id parameters out of safe bounds in snapshot header")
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

                if (isV2) {
                    val chunkSize = dataIn.readInt()
                    if (chunkSize !in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
                        throw SecurityException("Invalid chunk size in V2 snapshot header: $chunkSize")
                    }
                    val headerBytes = buildV2HeaderBytes(memKiB, iters, paral, salt, iv, chunkSize)
                    keyBytes = deriveKey(passphrase, salt, memKiB, iters, paral)
                    decryptV2Stream(dataIn, destPlain, keyBytes!!, headerBytes, iv, chunkSize)
                } else {
                    val headerBytes = buildV1HeaderBytes(memKiB, iters, paral, salt, iv)
                    keyBytes = deriveKey(passphrase, salt, memKiB, iters, paral)
                    decryptV1Stream(fis, destPlain, keyBytes!!, headerBytes, iv)
                }
            }
            succeeded = true
        } catch (e: IOException) {
            if (isGcmAuthFailure(e) || e is EOFException) {
                throw SecurityException("Snapshot decryption failed: wrong passphrase, truncated, or tampered archive", e)
            }
            throw e
        } catch (e: GeneralSecurityException) {
            throw SecurityException("Snapshot decryption failed: wrong passphrase or tampered archive", e)
        } finally {
            keyBytes?.let { Arrays.fill(it, 0.toByte()) }
            if (!succeeded) {
                destPlain.delete()
            }
        }
    }

    private fun decryptV2Stream(
        dataIn: DataInputStream,
        destPlain: File,
        keyBytes: ByteArray,
        headerBytes: ByteArray,
        baseIv: ByteArray,
        chunkSize: Int,
    ) {
        val secretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        var chunkIndex = 0L
        var sawFinalChunk = false

        FileOutputStream(destPlain).use { fos ->
            while (true) {
                val isLastRaw = dataIn.read()
                if (isLastRaw < 0) {
                    if (!sawFinalChunk) {
                        throw SecurityException("Truncated V2 snapshot archive: missing final chunk marker")
                    }
                    break
                }
                if (sawFinalChunk) {
                    throw SecurityException("Tampered V2 snapshot archive: unexpected trailing data after final chunk")
                }
                if (isLastRaw != 0 && isLastRaw != 1) {
                    throw SecurityException("Corrupted V2 snapshot chunk flag: $isLastRaw")
                }
                val isLastFlag = isLastRaw.toByte()
                val plainLen = dataIn.readInt()
                if (plainLen !in 0..chunkSize) {
                    throw SecurityException("Invalid V2 snapshot chunk length: $plainLen")
                }
                val sealedLen = plainLen + GCM_TAG_BYTES
                val sealedChunk = ByteArray(sealedLen)
                dataIn.readFully(sealedChunk)

                val chunkIv = deriveChunkNonce(baseIv, chunkIndex)
                val aad = buildV2ChunkAad(headerBytes, chunkIndex, plainLen, isLastFlag)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    secretKey,
                    GCMParameterSpec(GCM_TAG_BITS, chunkIv),
                )
                cipher.updateAAD(aad)
                val plaintext = cipher.doFinal(sealedChunk)
                if (plaintext.isNotEmpty()) {
                    fos.write(plaintext)
                }
                if (isLastRaw == 1) {
                    sawFinalChunk = true
                }
                chunkIndex += 1L
            }
            fos.flush()
            fos.fd.sync()
        }
    }

    private fun decryptV1Stream(
        fis: FileInputStream,
        destPlain: File,
        keyBytes: ByteArray,
        headerBytes: ByteArray,
        iv: ByteArray,
    ) {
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

    private fun buildV1HeaderBytes(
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

    private fun buildV2HeaderBytes(
        memKiB: Int,
        iters: Int,
        paral: Int,
        salt: ByteArray,
        baseIv: ByteArray,
        chunkSize: Int,
    ): ByteArray {
        val baos = ByteArrayOutputStream(MAGIC_BYTES_V2.size + 18 + salt.size + baseIv.size)
        DataOutputStream(baos).use { dos ->
            dos.write(MAGIC_BYTES_V2)
            dos.writeInt(memKiB)
            dos.writeInt(iters)
            dos.writeInt(paral)
            dos.writeByte(salt.size)
            dos.write(salt)
            dos.writeByte(baseIv.size)
            dos.write(baseIv)
            dos.writeInt(chunkSize)
        }
        return baos.toByteArray()
    }

    private fun buildV2ChunkAad(
        headerBytes: ByteArray,
        chunkIndex: Long,
        plainLen: Int,
        isLastFlag: Byte,
    ): ByteArray {
        val out = ByteArray(headerBytes.size + 13)
        System.arraycopy(headerBytes, 0, out, 0, headerBytes.size)
        var pos = headerBytes.size
        for (shift in 56 downTo 0 step 8) {
            out[pos++] = ((chunkIndex ushr shift) and 0xFFL).toByte()
        }
        for (shift in 24 downTo 0 step 8) {
            out[pos++] = ((plainLen ushr shift) and 0xFF).toByte()
        }
        out[pos] = isLastFlag
        return out
    }

    private fun deriveChunkNonce(baseIv: ByteArray, chunkIndex: Long): ByteArray {
        val nonce = baseIv.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            nonce[4 + i] = (nonce[4 + i].toInt() xor ((chunkIndex ushr shift) and 0xFFL).toInt()).toByte()
        }
        return nonce
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray, maxLen: Int): Int {
        var total = 0
        while (total < maxLen) {
            val read = input.read(buffer, total, maxLen - total)
            if (read < 0) break
            total += read
        }
        return total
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

    internal fun moveDirectory(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
            )
            return
        } catch (_: Exception) {
            // Fall through to rename / cross-filesystem staged copy.
        }
        if (source.renameTo(destination)) {
            return
        }

        val parent = destination.parentFile
        parent?.mkdirs()
        val stagingCopy = File(parent, ".move-tmp-${UUID.randomUUID()}")
        try {
            copyDirectoryPreservingSymlinks(source, stagingCopy)
            if (destination.exists()) {
                destination.deleteRecursively()
            }
            if (!stagingCopy.renameTo(destination)) {
                throw IOException("Failed to move staged directory ${stagingCopy.absolutePath} to ${destination.absolutePath}")
            }
            source.deleteRecursively()
        } catch (t: Throwable) {
            if (stagingCopy.exists()) {
                stagingCopy.deleteRecursively()
            }
            throw t
        }
    }

    private fun copyDirectoryPreservingSymlinks(source: File, destination: File) {
        val sourcePath = source.toPath()
        val destPath = destination.toPath()
        if (Files.isSymbolicLink(sourcePath)) {
            val target = Files.readSymbolicLink(sourcePath)
            Files.createSymbolicLink(destPath, target)
            return
        }
        if (source.isDirectory) {
            if (!destination.exists() && !destination.mkdirs()) {
                throw IOException("Failed to create directory during copy: ${destination.absolutePath}")
            }
            val children = source.listFiles() ?: return
            for (child in children) {
                copyDirectoryPreservingSymlinks(child, File(destination, child.name))
            }
        } else if (Files.isRegularFile(sourcePath, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(sourcePath, destPath, LinkOption.NOFOLLOW_LINKS, StandardCopyOption.REPLACE_EXISTING)
            runCatching {
                destination.setExecutable(source.canExecute(), false)
            }
        }
    }

    companion object {
        const val SNAPSHOT_MAGIC: String = "CONCORDE_SNAP_V1"
        const val SNAPSHOT_MAGIC_V2: String = "CONCORDE_SNAP_V2"
        val MAGIC_BYTES: ByteArray = SNAPSHOT_MAGIC.toByteArray(StandardCharsets.US_ASCII)
        val MAGIC_BYTES_V2: ByteArray = SNAPSHOT_MAGIC_V2.toByteArray(StandardCharsets.US_ASCII)

        const val DEFAULT_MEMORY_KIB: Int = 32_768
        const val DEFAULT_ITERATIONS: Int = 3
        const val DEFAULT_PARALLELISM: Int = 1
        const val DEFAULT_CHUNK_SIZE_BYTES: Int = 256 * 1024

        const val MAX_DECRYPT_MEMORY_KIB: Int = 131_072
        const val MAX_DECRYPT_ITERATIONS: Int = 16
        const val MAX_DECRYPT_PARALLELISM: Int = 8
        const val MIN_CHUNK_SIZE_BYTES: Int = 4 * 1024
        const val MAX_CHUNK_SIZE_BYTES: Int = 4 * 1024 * 1024

        private const val SALT_LENGTH_BYTES: Int = 16
        private const val IV_LENGTH_BYTES: Int = 12
        private const val KEY_LENGTH_BYTES: Int = 32
        private const val GCM_TAG_BITS: Int = 128
        private const val GCM_TAG_BYTES: Int = GCM_TAG_BITS / 8
        private const val CIPHER_TRANSFORMATION: String = "AES/GCM/NoPadding"
        private const val IO_BUFFER_SIZE: Int = 64 * 1024
    }
}

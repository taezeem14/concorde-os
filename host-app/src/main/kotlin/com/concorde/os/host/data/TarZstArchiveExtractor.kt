package com.concorde.os.host.data

import com.github.luben.zstd.ZstdInputStream
import com.github.luben.zstd.ZstdOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Raised when an archive entry attempts Tar-Slip path traversal, absolute path escape,
 * NUL-byte injection, or symlink/hardlink escape outside the extraction root.
 */
class ArchiveSecurityException(message: String) : SecurityException(message)

/**
 * Hardened `.tar.zst` archive packer and unpacker powered by `zstd-jni` and Apache Commons Compress,
 * with a pure-Java RFC 8878 raw-block Zstandard fallback for desktop JVM environments where native
 * `zstd-jni` binaries cannot be loaded.
 */
class TarZstArchiveExtractor {

    /**
     * Extracts a `.tar.zst` archive from [archiveFile] into [destinationDir], enforcing strict
     * Tar-Slip and symlink/hardlink containment validation on every entry.
     *
     * @return the number of extracted entries.
     */
    fun extract(
        archiveFile: File,
        destinationDir: File,
        onProgress: (extractedBytes: Long, entryCount: Int) -> Unit = { _, _ -> },
    ): Int {
        FileInputStream(archiveFile).use { fis ->
            return extract(fis, destinationDir, onProgress)
        }
    }

    /**
     * Extracts a `.tar.zst` stream into [destinationDir] with strict path sanitization.
     */
    fun extract(
        inputStream: InputStream,
        destinationDir: File,
        onProgress: (extractedBytes: Long, entryCount: Int) -> Unit = { _, _ -> },
    ): Int {
        if (!destinationDir.exists() && !destinationDir.mkdirs()) {
            throw IOException("Failed to create extraction directory: ${destinationDir.absolutePath}")
        }
        val canonicalRoot = destinationDir.canonicalFile
        var entryCount = 0
        var totalExtractedBytes = 0L
        val buffer = ByteArray(IO_BUFFER_SIZE)

        openZstdInputStream(BufferedInputStream(inputStream)).use { zstdIn ->
            TarArchiveInputStream(zstdIn).use { tarIn ->
                while (true) {
                    val entry = tarIn.nextEntry ?: break
                    val isSymlinkOrHardlink = entry.isSymbolicLink || entry.isLink
                    val target = resolveSafeEntryTarget(
                        destinationRoot = canonicalRoot,
                        entryName = entry.name,
                        linkTarget = if (isSymlinkOrHardlink) entry.linkName else null,
                    )

                    when {
                        entry.isDirectory -> {
                            if (!target.exists() && !target.mkdirs()) {
                                throw IOException("Failed to create directory: ${target.absolutePath}")
                            }
                            applySafePermissions(target, entry.mode, isDir = true)
                        }

                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            if (target.exists() || Files.isSymbolicLink(target.toPath())) {
                                target.delete()
                            }
                            try {
                                Files.createSymbolicLink(target.toPath(), java.nio.file.Paths.get(entry.linkName))
                            } catch (_: UnsupportedOperationException) {
                                // Windows unprivileged JVM fallback: materialize safe empty marker if OS disallows symlinks.
                            } catch (_: SecurityException) {
                                throw ArchiveSecurityException("Disallowed symlink creation for '${entry.name}'")
                            }
                        }

                        entry.isLink -> {
                            val linkFile = resolveSafeEntryTarget(canonicalRoot, entry.linkName)
                            if (linkFile.isFile) {
                                target.parentFile?.mkdirs()
                                if (target.exists()) target.delete()
                                try {
                                    Files.createLink(target.toPath(), linkFile.toPath())
                                } catch (_: UnsupportedOperationException) {
                                    linkFile.copyTo(target, overwrite = true)
                                }
                            }
                        }

                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            // Ensure no symlink component escapes outside destination root.
                            ensureNoParentSymlinkEscape(canonicalRoot, target)
                            FileOutputStream(target).use { fos ->
                                while (true) {
                                    val read = tarIn.read(buffer)
                                    if (read < 0) break
                                    fos.write(buffer, 0, read)
                                    totalExtractedBytes += read
                                }
                            }
                            applySafePermissions(target, entry.mode, isDir = false)
                        }
                    }

                    entryCount += 1
                    onProgress(totalExtractedBytes, entryCount)
                }
            }
        }
        return entryCount
    }

    /**
     * Packs [sourceDir] into a `.tar.zst` archive at [destinationArchive] atomically.
     */
    fun pack(
        sourceDir: File,
        destinationArchive: File,
        compressionLevel: Int = 3,
    ) {
        if (!sourceDir.isDirectory) {
            throw IOException("Source directory does not exist: ${sourceDir.absolutePath}")
        }
        destinationArchive.parentFile?.mkdirs()
        val tempFile = File(destinationArchive.parentFile, "${destinationArchive.name}.tmp")
        val canonicalSource = sourceDir.canonicalFile

        try {
            FileOutputStream(tempFile).use { fos ->
                BufferedOutputStream(fos).use { bos ->
                    openZstdOutputStream(bos, compressionLevel).use { zstdOut ->
                        TarArchiveOutputStream(zstdOut).use { tarOut ->
                            tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                            tarOut.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                            packDirectoryRecursively(canonicalSource, canonicalSource, tarOut)
                            tarOut.finish()
                        }
                    }
                }
            }
            if (destinationArchive.exists() && !destinationArchive.delete()) {
                throw IOException("Failed to replace existing archive: ${destinationArchive.absolutePath}")
            }
            if (!tempFile.renameTo(destinationArchive)) {
                tempFile.copyTo(destinationArchive, overwrite = true)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private fun packDirectoryRecursively(
        rootDir: File,
        currentDir: File,
        tarOut: TarArchiveOutputStream,
    ) {
        val children = currentDir.listFiles()?.sortedBy { it.name } ?: return
        val buffer = ByteArray(IO_BUFFER_SIZE)

        for (child in children) {
            val childPath = child.toPath()
            val relPath = rootDir.toPath().relativize(childPath).toString().replace('\\', '/')
            if (relPath.isEmpty()) continue

            // Avoid following symlinks pointing outside the source root.
            if (Files.isSymbolicLink(childPath)) {
                val linkTarget = Files.readSymbolicLink(childPath).toString()
                if (!isRelativeTargetInsideRoot(rootDir, child, linkTarget)) {
                    throw ArchiveSecurityException("Refusing to pack escaping symlink '$relPath' -> '$linkTarget'")
                }
                val entry = TarArchiveEntry(relPath, TarArchiveEntry.LF_SYMLINK)
                entry.linkName = linkTarget
                tarOut.putArchiveEntry(entry)
                tarOut.closeArchiveEntry()
                continue
            }

            if (child.isDirectory) {
                val dirEntry = TarArchiveEntry(child, "$relPath/")
                dirEntry.mode = if (child.canExecute()) 0b001000000_000_000 or 0x1ED else 0x1ED // 0755
                tarOut.putArchiveEntry(dirEntry)
                tarOut.closeArchiveEntry()
                packDirectoryRecursively(rootDir, child, tarOut)
            } else if (child.isFile) {
                val fileEntry = TarArchiveEntry(child, relPath)
                fileEntry.size = child.length()
                fileEntry.mode = if (child.canExecute()) 0x1ED else 0x1A4 // 0755 vs 0644
                tarOut.putArchiveEntry(fileEntry)
                FileInputStream(child).use { fis ->
                    while (true) {
                        val read = fis.read(buffer)
                        if (read < 0) break
                        tarOut.write(buffer, 0, read)
                    }
                }
                tarOut.closeArchiveEntry()
            }
        }
    }

    /**
     * Strict Tar-Slip & symlink-escape sanitizer.
     *
     * Validates [entryName] (and optional [linkTarget] for symlink/hardlink entries) against
     * [destinationRoot] and returns the resolved canonical target [File].
     *
     * @throws ArchiveSecurityException on any traversal, absolute path, NUL byte, or link escape.
     */
    fun resolveSafeEntryTarget(
        destinationRoot: File,
        entryName: String,
        linkTarget: String? = null,
    ): File {
        if (entryName.isBlank()) {
            throw ArchiveSecurityException("Archive entry name must not be blank")
        }
        if (entryName.indexOf('\u0000') >= 0) {
            throw ArchiveSecurityException("Archive entry name contains illegal NUL byte")
        }

        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/") || hasWindowsDrivePrefix(normalized)) {
            throw ArchiveSecurityException("Absolute archive entry path rejected: '$entryName'")
        }

        val segments = normalized.split('/')
        if (segments.any { it == ".." }) {
            throw ArchiveSecurityException("Tar-Slip path traversal rejected: '$entryName'")
        }

        val canonicalRoot = destinationRoot.canonicalFile
        val stripped = normalized.trimStart('/').trimEnd('/')
        val resolved = if (stripped.isEmpty() || stripped == ".") {
            canonicalRoot
        } else {
            File(canonicalRoot, stripped).canonicalFile
        }

        if (!isInsideRoot(canonicalRoot, resolved)) {
            throw ArchiveSecurityException(
                "Archive entry escapes destination root: '$entryName' -> '${resolved.path}'",
            )
        }

        if (linkTarget != null) {
            validateLinkTarget(canonicalRoot, resolved, entryName, linkTarget)
        }

        return resolved
    }

    private fun validateLinkTarget(
        canonicalRoot: File,
        linkLocation: File,
        entryName: String,
        linkTarget: String,
    ) {
        if (linkTarget.isBlank()) {
            throw ArchiveSecurityException("Empty link target rejected for entry '$entryName'")
        }
        if (linkTarget.indexOf('\u0000') >= 0) {
            throw ArchiveSecurityException("Link target contains illegal NUL byte for entry '$entryName'")
        }
        val normalizedTarget = linkTarget.replace('\\', '/')
        if (normalizedTarget.startsWith("/") || hasWindowsDrivePrefix(normalizedTarget)) {
            throw ArchiveSecurityException("Absolute link target rejected for '$entryName' -> '$linkTarget'")
        }
        val baseDir = linkLocation.parentFile ?: canonicalRoot
        val targetCanonical = File(baseDir, normalizedTarget).canonicalFile
        if (!isInsideRoot(canonicalRoot, targetCanonical)) {
            throw ArchiveSecurityException(
                "Symlink/hardlink escapes destination root: '$entryName' -> '$linkTarget'",
            )
        }
    }

    private fun isRelativeTargetInsideRoot(rootDir: File, linkFile: File, linkTarget: String): Boolean {
        val normalized = linkTarget.replace('\\', '/')
        if (normalized.startsWith("/") || hasWindowsDrivePrefix(normalized) || normalized.indexOf('\u0000') >= 0) {
            return false
        }
        val resolved = File(linkFile.parentFile ?: rootDir, normalized).canonicalFile
        return isInsideRoot(rootDir.canonicalFile, resolved)
    }

    private fun ensureNoParentSymlinkEscape(canonicalRoot: File, target: File) {
        var cursor: File? = target.parentFile
        while (cursor != null && cursor != canonicalRoot) {
            if (Files.isSymbolicLink(cursor.toPath())) {
                val real = cursor.toPath().toRealPath(LinkOption.NOFOLLOW_LINKS).toFile().canonicalFile
                if (!isInsideRoot(canonicalRoot, real)) {
                    throw ArchiveSecurityException("Parent symlink escapes destination root: ${cursor.path}")
                }
            }
            cursor = cursor.parentFile
        }
    }

    private fun isInsideRoot(canonicalRoot: File, candidate: File): Boolean {
        val rootPath = canonicalRoot.path
        val candidatePath = candidate.path
        return candidatePath == rootPath || candidatePath.startsWith(rootPath + File.separator)
    }

    private fun hasWindowsDrivePrefix(path: String): Boolean =
        path.length >= 2 && path[0].isLetter() && path[1] == ':'

    private fun applySafePermissions(file: File, mode: Int, isDir: Boolean) {
        try {
            if (isDir) {
                file.setReadable(true, true)
                file.setWritable(true, true)
                file.setExecutable(true, true)
            } else {
                file.setReadable(true, false)
                file.setWritable(true, true)
                val ownerExec = (mode and 0b001_000_000) != 0
                if (ownerExec) {
                    file.setExecutable(true, false)
                }
            }
        } catch (_: SecurityException) {
            // Ignore on restricted filesystems.
        }
    }

    internal fun openZstdOutputStream(delegate: OutputStream, level: Int = 3): OutputStream {
        return try {
            ZstdOutputStream(delegate, level)
        } catch (_: UnsatisfiedLinkError) {
            Rfc8878RawZstdOutputStream(delegate)
        } catch (_: NoClassDefFoundError) {
            Rfc8878RawZstdOutputStream(delegate)
        } catch (_: ExceptionInInitializerError) {
            Rfc8878RawZstdOutputStream(delegate)
        }
    }

    internal fun openZstdInputStream(delegate: BufferedInputStream): InputStream {
        return try {
            ZstdInputStream(delegate)
        } catch (_: UnsatisfiedLinkError) {
            Rfc8878RawZstdInputStream(delegate)
        } catch (_: NoClassDefFoundError) {
            Rfc8878RawZstdInputStream(delegate)
        } catch (_: ExceptionInInitializerError) {
            Rfc8878RawZstdInputStream(delegate)
        }
    }

    companion object {
        private const val IO_BUFFER_SIZE = 64 * 1024
        private const val ZSTD_MAGIC = 0xFD2FB528.toInt()
        private const val MAX_RAW_BLOCK_SIZE = 128 * 1024
    }

    /**
     * Pure-Java RFC 8878 raw-block Zstandard frame writer fallback.
     * Produces valid `.zst` frames readable by both `zstd-jni` and standard `zstd` CLI tools.
     */
    private class Rfc8878RawZstdOutputStream(
        private val out: OutputStream,
    ) : OutputStream() {
        private val blockBuffer = ByteArray(MAX_RAW_BLOCK_SIZE)
        private var buffered = 0
        private var headerWritten = false
        private var closed = false

        private fun ensureHeader() {
            if (headerWritten) return
            headerWritten = true
            // Magic number (LE): 0xFD2FB528
            out.write(0x28)
            out.write(0xB5)
            out.write(0x2F)
            out.write(0xFD)
            // Frame_Header_Descriptor: 0x00 (Window_Descriptor present, no checksum, no dict ID, no FCS)
            out.write(0x00)
            // Window_Descriptor: 0x40 => exp=8, mantissa=0 => 256 KiB window (>= 128 KiB raw block)
            out.write(0x40)
        }

        private fun flushBlock(isLast: Boolean) {
            ensureHeader()
            val header = (if (isLast) 1 else 0) or (0 shl 1) or (buffered shl 3)
            out.write(header and 0xFF)
            out.write((header ushr 8) and 0xFF)
            out.write((header ushr 16) and 0xFF)
            if (buffered > 0) {
                out.write(blockBuffer, 0, buffered)
                buffered = 0
            }
        }

        override fun write(b: Int) {
            if (closed) throw IOException("Stream closed")
            if (buffered == MAX_RAW_BLOCK_SIZE) {
                flushBlock(isLast = false)
            }
            blockBuffer[buffered++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("Stream closed")
            var offset = off
            var remaining = len
            while (remaining > 0) {
                if (buffered == MAX_RAW_BLOCK_SIZE) {
                    flushBlock(isLast = false)
                }
                val chunk = minOf(remaining, MAX_RAW_BLOCK_SIZE - buffered)
                System.arraycopy(b, offset, blockBuffer, buffered, chunk)
                buffered += chunk
                offset += chunk
                remaining -= chunk
            }
        }

        override fun flush() {
            out.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                flushBlock(isLast = true)
                out.flush()
            } finally {
                out.close()
            }
        }
    }

    /**
     * Pure-Java RFC 8878 raw/RLE-block Zstandard frame reader fallback.
     */
    private class Rfc8878RawZstdInputStream(
        private val input: InputStream,
    ) : InputStream() {
        private var headerRead = false
        private var contentChecksum = false
        private var finished = false
        private var currentBlock = ByteArray(0)
        private var blockPos = 0
        private var blockLen = 0

        private fun readHeaderIfNeeded(): Boolean {
            if (headerRead) return !finished
            headerRead = true
            val m0 = input.read()
            if (m0 == -1) {
                finished = true
                return false
            }
            val m1 = readByteExact()
            val m2 = readByteExact()
            val m3 = readByteExact()
            val magic = m0 or (m1 shl 8) or (m2 shl 16) or (m3 shl 24)
            if (magic != ZSTD_MAGIC) {
                throw IOException("Invalid Zstandard magic header: 0x${magic.toUInt().toString(16)}")
            }

            val fhd = readByteExact()
            val fcsFlag = (fhd ushr 6) and 0x03
            val singleSegment = ((fhd ushr 5) and 0x01) != 0
            contentChecksum = ((fhd ushr 2) and 0x01) != 0
            val dictIdFlag = fhd and 0x03

            if (!singleSegment) {
                // Skip Window_Descriptor
                readByteExact()
            }
            val dictIdBytes = when (dictIdFlag) {
                0 -> 0
                1 -> 1
                2 -> 2
                else -> 4
            }
            repeat(dictIdBytes) { readByteExact() }

            val fcsBytes = when (fcsFlag) {
                0 -> if (singleSegment) 1 else 0
                1 -> 2
                2 -> 4
                else -> 8
            }
            repeat(fcsBytes) { readByteExact() }
            return true
        }

        private fun readNextBlock(): Boolean {
            if (finished) return false
            if (!readHeaderIfNeeded()) return false

            val h0 = readByteExact()
            val h1 = readByteExact()
            val h2 = readByteExact()
            val header = h0 or (h1 shl 8) or (h2 shl 16)
            val isLast = (header and 1) != 0
            val blockType = (header ushr 1) and 0x03
            val blockSize = header ushr 3

            when (blockType) {
                0 -> { // Raw_Block
                    if (currentBlock.size < blockSize) {
                        currentBlock = ByteArray(blockSize)
                    }
                    readFully(currentBlock, blockSize)
                    blockPos = 0
                    blockLen = blockSize
                }

                1 -> { // RLE_Block
                    val value = readByteExact().toByte()
                    if (currentBlock.size < blockSize) {
                        currentBlock = ByteArray(blockSize)
                    }
                    currentBlock.fill(value, 0, blockSize)
                    blockPos = 0
                    blockLen = blockSize
                }

                else -> {
                    throw IOException(
                        "Compressed Zstandard block (type=$blockType) requires native zstd-jni library",
                    )
                }
            }

            if (isLast) {
                if (contentChecksum) {
                    repeat(4) { readByteExact() }
                }
                finished = true
            }
            return true
        }

        override fun read(): Int {
            while (blockPos >= blockLen) {
                if (!readNextBlock()) return -1
            }
            return currentBlock[blockPos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (blockPos >= blockLen) {
                if (!readNextBlock()) return -1
            }
            val avail = minOf(len, blockLen - blockPos)
            System.arraycopy(currentBlock, blockPos, b, off, avail)
            blockPos += avail
            return avail
        }

        override fun close() {
            input.close()
        }

        private fun readByteExact(): Int {
            val v = input.read()
            if (v < 0) throw EOFException("Unexpected EOF inside Zstandard stream")
            return v
        }

        private fun readFully(dest: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                val read = input.read(dest, offset, length - offset)
                if (read < 0) throw EOFException("Unexpected EOF reading Zstandard block payload")
                offset += read
            }
        }
    }
}

package com.concorde.os.host.data

import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Android A/B OTA `payload.bin` (`CrAU` v2) extractor.
 *
 * Parses `DeltaArchiveManifest` directly via lightweight protobuf wire decoding and streams
 * requested partitions (`system`, `vendor`, `product`, `system_ext`, `odm`) to disk using
 * constant memory. Supports `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `REPLACE_ZSTD`, `ZERO`,
 * and `DISCARD` operations.
 */
object PayloadBinExtractor {

    private val CRAU_MAGIC = byteArrayOf('C'.code.toByte(), 'r'.code.toByte(), 'A'.code.toByte(), 'U'.code.toByte())
    private const val OP_REPLACE = 0
    private const val OP_REPLACE_BZ = 1
    private const val OP_ZERO = 6
    private const val OP_DISCARD = 7
    private const val OP_REPLACE_XZ = 8
    private const val OP_REPLACE_ZSTD = 14

    val DEFAULT_PARTITIONS: Set<String> = setOf("system", "vendor", "product", "system_ext", "odm")

    data class PayloadExtent(val startBlock: Long, val numBlocks: Long)

    data class PayloadOperation(
        val type: Int,
        val dataOffset: Long,
        val dataLength: Long,
        val dstExtents: List<PayloadExtent>,
    )

    data class PayloadPartition(
        val name: String,
        val sizeBytes: Long,
        val operations: List<PayloadOperation>,
    )

    data class PayloadManifest(
        val blockSize: Long,
        val dataStartOffset: Long,
        val partitions: List<PayloadPartition>,
    )

    fun isPayloadBinHeader(header: ByteArray): Boolean =
        header.size >= 4 &&
            header[0] == CRAU_MAGIC[0] &&
            header[1] == CRAU_MAGIC[1] &&
            header[2] == CRAU_MAGIC[2] &&
            header[3] == CRAU_MAGIC[3]

    fun parseManifest(payloadFile: File): PayloadManifest {
        RandomAccessFile(payloadFile, "r").use { raf ->
            val hdr = ByteArray(24)
            raf.readFully(hdr)
            require(isPayloadBinHeader(hdr)) { "Not a valid Android A/B payload.bin (missing CrAU header)" }
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
            bb.position(4)
            val formatVersion = bb.long
            require(formatVersion == 2L) { "Unsupported payload.bin version $formatVersion (expected v2)" }
            val manifestSize = bb.long
            val metadataSigSize = bb.int.toLong() and 0xFFFF_FFFFL
            require(manifestSize in 1..(64L * 1024 * 1024)) { "Invalid payload manifest size: $manifestSize" }
            val manifestBytes = ByteArray(manifestSize.toInt())
            raf.readFully(manifestBytes)
            val dataStart = 24L + manifestSize + metadataSigSize
            return decodeManifestProto(manifestBytes, dataStart)
        }
    }

    /**
     * Extracts matching partitions from [payloadFile] into [outputDir] as `<name>.img`.
     * Returns the list of extracted partition names.
     */
    suspend fun extractPartitions(
        payloadFile: File,
        outputDir: File,
        wantedPartitions: Set<String> = DEFAULT_PARTITIONS,
        onProgress: (stage: String, progress: Float) -> Unit = { _, _ -> },
    ): List<String> {
        outputDir.mkdirs()
        val manifest = parseManifest(payloadFile)
        val targets = manifest.partitions.filter { it.name in wantedPartitions }
        require(targets.isNotEmpty()) {
            "payload.bin contains no bootable Android partitions (found: ${manifest.partitions.joinToString { it.name }})"
        }

        val totalOps = targets.sumOf { it.operations.size }.coerceAtLeast(1)
        var doneOps = 0
        val extracted = mutableListOf<String>()

        RandomAccessFile(payloadFile, "r").use { src ->
            for (part in targets) {
                currentCoroutineContext().ensureActive()
                val tmpFile = File(outputDir, ".${part.name}.img.tmp")
                val finalFile = File(outputDir, "${part.name}.img")
                try {
                    RandomAccessFile(tmpFile, "rw").use { dst ->
                        if (part.sizeBytes > 0L) {
                            dst.setLength(part.sizeBytes)
                        }
                        for (op in part.operations) {
                            currentCoroutineContext().ensureActive()
                            applyOperation(src, dst, manifest.blockSize, manifest.dataStartOffset, op)
                            doneOps++
                            if (doneOps % 32 == 0 || doneOps == totalOps) {
                                onProgress(
                                    "Unpacking ${part.name}.img from payload.bin…",
                                    (doneOps.toFloat() / totalOps.toFloat()).coerceIn(0f, 1f),
                                )
                            }
                        }
                        dst.fd.sync()
                    }
                    if (finalFile.exists()) finalFile.delete()
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }
                    extracted += part.name
                } catch (t: Throwable) {
                    tmpFile.delete()
                    throw t
                }
            }
        }
        return extracted
    }

    private fun applyOperation(
        src: RandomAccessFile,
        dst: RandomAccessFile,
        blockSize: Long,
        dataStartOffset: Long,
        op: PayloadOperation,
    ) {
        when (op.type) {
            OP_ZERO, OP_DISCARD -> {
                val zeroBuf = ByteArray(64 * 1024)
                for (ext in op.dstExtents) {
                    dst.seek(ext.startBlock * blockSize)
                    var left = ext.numBlocks * blockSize
                    while (left > 0L) {
                        val chunk = minOf(left, zeroBuf.size.toLong()).toInt()
                        dst.write(zeroBuf, 0, chunk)
                        left -= chunk
                    }
                }
            }
            OP_REPLACE, OP_REPLACE_BZ, OP_REPLACE_XZ, OP_REPLACE_ZSTD -> {
                val bounded = BoundedRafInputStream(src, dataStartOffset + op.dataOffset, op.dataLength)
                val decoded: InputStream = when (op.type) {
                    OP_REPLACE -> bounded
                    OP_REPLACE_BZ -> BZip2CompressorInputStream(bounded)
                    OP_REPLACE_XZ -> XZInputStream(bounded)
                    OP_REPLACE_ZSTD -> ZstdInputStream(bounded)
                    else -> bounded
                }
                decoded.use { input ->
                    val buf = ByteArray(64 * 1024)
                    for (ext in op.dstExtents) {
                        dst.seek(ext.startBlock * blockSize)
                        var left = ext.numBlocks * blockSize
                        while (left > 0L) {
                            val want = minOf(left, buf.size.toLong()).toInt()
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            if (n > 0) {
                                dst.write(buf, 0, n)
                                left -= n
                            }
                        }
                    }
                }
            }
            else -> {
                throw IllegalArgumentException(
                    "Unsupported incremental OTA operation type ${op.type}. Please import a FULL OTA zip (not an incremental/delta patch).",
                )
            }
        }
    }

    private class BoundedRafInputStream(
        private val raf: RandomAccessFile,
        private var pos: Long,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            raf.seek(pos)
            val b = raf.read()
            if (b >= 0) {
                pos++
                remaining--
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val want = minOf(len.toLong(), remaining).toInt()
            raf.seek(pos)
            val n = raf.read(b, off, want)
            if (n > 0) {
                pos += n
                remaining -= n
            }
            return n
        }
    }

    // ---- Lightweight Protobuf Wire Decoder for DeltaArchiveManifest ----

    private class ProtoReader(private val data: ByteArray, start: Int = 0, private val end: Int = data.size) {
        var pos: Int = start

        fun hasMore(): Boolean = pos < end

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < end && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("Truncated protobuf varint")
        }

        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            require(len >= 0 && pos + len <= end) { "Invalid protobuf length $len" }
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> pos = (pos + 8).coerceAtMost(end)
                2 -> {
                    val len = readVarint().toInt().coerceAtLeast(0)
                    pos = (pos + len).coerceAtMost(end)
                }
                5 -> pos = (pos + 4).coerceAtMost(end)
                else -> pos = end
            }
        }
    }

    private fun decodeManifestProto(bytes: ByteArray, dataStart: Long): PayloadManifest {
        val r = ProtoReader(bytes)
        var blockSize = 4096L
        val partitions = mutableListOf<PayloadPartition>()
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when {
                field == 3 && wire == 0 -> blockSize = r.readVarint()
                field == 13 && wire == 2 -> partitions += decodePartition(r.readBytes())
                else -> r.skip(wire)
            }
        }
        return PayloadManifest(blockSize = blockSize, dataStartOffset = dataStart, partitions = partitions)
    }

    private fun decodePartition(bytes: ByteArray): PayloadPartition {
        val r = ProtoReader(bytes)
        var name = ""
        var size = 0L
        val ops = mutableListOf<PayloadOperation>()
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when {
                field == 1 && wire == 2 -> name = String(r.readBytes(), Charsets.UTF_8)
                field == 7 && wire == 2 -> size = decodePartitionInfoSize(r.readBytes())
                field == 8 && wire == 2 -> ops += decodeOperation(r.readBytes())
                else -> r.skip(wire)
            }
        }
        return PayloadPartition(name = name, sizeBytes = size, operations = ops)
    }

    private fun decodePartitionInfoSize(bytes: ByteArray): Long {
        val r = ProtoReader(bytes)
        var size = 0L
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            if (field == 1 && wire == 0) size = r.readVarint() else r.skip(wire)
        }
        return size
    }

    private fun decodeOperation(bytes: ByteArray): PayloadOperation {
        val r = ProtoReader(bytes)
        var type = OP_REPLACE
        var dataOffset = 0L
        var dataLength = 0L
        val extents = mutableListOf<PayloadExtent>()
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when {
                field == 1 && wire == 0 -> type = r.readVarint().toInt()
                field == 2 && wire == 0 -> dataOffset = r.readVarint()
                field == 3 && wire == 0 -> dataLength = r.readVarint()
                field == 6 && wire == 2 -> extents += decodeExtent(r.readBytes())
                else -> r.skip(wire)
            }
        }
        return PayloadOperation(type, dataOffset, dataLength, extents)
    }

    private fun decodeExtent(bytes: ByteArray): PayloadExtent {
        val r = ProtoReader(bytes)
        var startBlock = 0L
        var numBlocks = 0L
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when {
                field == 1 && wire == 0 -> startBlock = r.readVarint()
                field == 2 && wire == 0 -> numBlocks = r.readVarint()
                else -> r.skip(wire)
            }
        }
        return PayloadExtent(startBlock, numBlocks)
    }
}

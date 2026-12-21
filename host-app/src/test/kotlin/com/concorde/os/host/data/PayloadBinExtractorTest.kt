package com.concorde.os.host.data

import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PayloadBinExtractorTest {

    @Test
    fun `extracts synthetic CrAU v2 payload with REPLACE, XZ, BZ2, and ZERO ops`() = runTest {
        val tempDir = Files.createTempDirectory("concorde-payload-test").toFile()
        try {
            val blockSize = 4096
            val block0 = ByteArray(blockSize) { ((it * 7) and 0xFF).toByte() }
            val block1 = ByteArray(blockSize) { ((it * 13 + 5) and 0xFF).toByte() }
            val block2 = ByteArray(blockSize) // ZERO
            val vendorBlock0 = ByteArray(blockSize) { 0x5A }

            val xzBlock1 = ByteArrayOutputStream().apply {
                XZOutputStream(this, LZMA2Options(1)).use { it.write(block1) }
            }.toByteArray()
            val bzVendor0 = ByteArrayOutputStream().apply {
                BZip2CompressorOutputStream(this).use { it.write(vendorBlock0) }
            }.toByteArray()

            val dataBlob = ByteArrayOutputStream()
            val off0 = 0L
            dataBlob.write(block0)
            val off1 = dataBlob.size().toLong()
            dataBlob.write(xzBlock1)
            val offVendor = dataBlob.size().toLong()
            dataBlob.write(bzVendor0)

            val sysPart = encodePartition(
                name = "system",
                sizeBytes = (blockSize * 3).toLong(),
                ops = listOf(
                    encodeOp(type = 0, dataOff = off0, dataLen = block0.size.toLong(), startBlock = 0, numBlocks = 1),
                    encodeOp(type = 8, dataOff = off1, dataLen = xzBlock1.size.toLong(), startBlock = 1, numBlocks = 1),
                    encodeOp(type = 6, dataOff = 0, dataLen = 0, startBlock = 2, numBlocks = 1),
                ),
            )
            val venPart = encodePartition(
                name = "vendor",
                sizeBytes = blockSize.toLong(),
                ops = listOf(
                    encodeOp(type = 1, dataOff = offVendor, dataLen = bzVendor0.size.toLong(), startBlock = 0, numBlocks = 1),
                ),
            )
            val manifestBytes = ByteArrayOutputStream().apply {
                writeVarintField(3, blockSize.toLong())
                writeBytesField(13, sysPart)
                writeBytesField(13, venPart)
            }.toByteArray()

            val payloadFile = File(tempDir, "payload.bin")
            payloadFile.outputStream().use { out ->
                val hdr = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
                hdr.put("CrAU".toByteArray(Charsets.US_ASCII))
                hdr.putLong(2L)
                hdr.putLong(manifestBytes.size.toLong())
                hdr.putInt(0)
                out.write(hdr.array())
                out.write(manifestBytes)
                out.write(dataBlob.toByteArray())
            }

            val outDir = File(tempDir, "out")
            val extracted = PayloadBinExtractor.extractPartitions(payloadFile, outDir)
            assertEquals(listOf("system", "vendor"), extracted)
            assertArrayEquals(block0 + block1 + block2, File(outDir, "system.img").readBytes())
            assertArrayEquals(vendorBlock0, File(outDir, "vendor.img").readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `universal importer detects all ROM and GSI formats`() {
        val importer = UniversalRomImporter(WaydroidRomInstaller(), TarZstArchiveExtractor())
        assertEquals(RomInputFormat.ZIP_OR_VROM, importer.detectFormat("LineageOS-22-A15.zip"))
        assertEquals(RomInputFormat.ZIP_OR_VROM, importer.detectFormat("waydroid.vrom"))
        assertEquals(RomInputFormat.IMG_XZ, importer.detectFormat("aosp-arm64-a16-gsi.img.xz"))
        assertEquals(RomInputFormat.IMG_GZ, importer.detectFormat("lineage-21-arm64.img.gz"))
        assertEquals(RomInputFormat.IMG_ZST, importer.detectFormat("gsi-arm64.img.zst"))
        assertEquals(RomInputFormat.RAW_OR_SPARSE_IMG, importer.detectFormat("system.img"))
        assertEquals(RomInputFormat.PAYLOAD_BIN, importer.detectFormat("payload.bin"))
        assertEquals(RomInputFormat.TAR_ZST, importer.detectFormat("rootfs.tar.zst"))
        assertTrue(PayloadBinExtractor.isPayloadBinHeader("CrAU0000".toByteArray()))
    }

    private fun ByteArrayOutputStream.writeVarint(v: Long) {
        var value = v
        while (true) {
            if ((value and 0x7FL.inv()) == 0L) {
                write(value.toInt())
                return
            }
            write(((value and 0x7FL) or 0x80L).toInt())
            value = value ushr 7
        }
    }

    private fun ByteArrayOutputStream.writeVarintField(field: Int, value: Long) {
        writeVarint(((field shl 3) or 0).toLong())
        writeVarint(value)
    }

    private fun ByteArrayOutputStream.writeBytesField(field: Int, bytes: ByteArray) {
        writeVarint(((field shl 3) or 2).toLong())
        writeVarint(bytes.size.toLong())
        write(bytes)
    }

    private fun encodeOp(type: Int, dataOff: Long, dataLen: Long, startBlock: Long, numBlocks: Long): ByteArray {
        val extent = ByteArrayOutputStream().apply {
            writeVarintField(1, startBlock)
            writeVarintField(2, numBlocks)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeVarintField(1, type.toLong())
            if (dataLen > 0L) {
                writeVarintField(2, dataOff)
                writeVarintField(3, dataLen)
            }
            writeBytesField(6, extent)
        }.toByteArray()
    }

    private fun encodePartition(name: String, sizeBytes: Long, ops: List<ByteArray>): ByteArray {
        val info = ByteArrayOutputStream().apply { writeVarintField(1, sizeBytes) }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(1, name.toByteArray(Charsets.UTF_8))
            writeBytesField(7, info)
            ops.forEach { writeBytesField(8, it) }
        }.toByteArray()
    }
}

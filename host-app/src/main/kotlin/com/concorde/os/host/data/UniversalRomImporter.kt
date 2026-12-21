package com.concorde.os.host.data

import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class RomInputFormat {
    ZIP_OR_VROM,
    RAW_OR_SPARSE_IMG,
    IMG_XZ,
    IMG_GZ,
    IMG_ZST,
    TAR_ZST,
    PAYLOAD_BIN,
}

data class UniversalImportResult(
    val displayVersion: String,
    val extractedPartitions: List<String>,
    val pairedMainlineVendor: Boolean,
    val isRootlessContainer: Boolean,
)

/**
 * Universal ROM / GSI importer accepting any common Android ROM format:
 * - `.vrom` and Waydroid/custom `.zip` archives (`system.img`, `vendor.img`, `product.img`, `system_ext.img`, `odm.img`, or nested `.img.xz`/`.img.gz`)
 * - Full A/B OTA flashable `.zip` archives containing `payload.bin` (Android 13–16)
 * - Standalone `payload.bin` files
 * - Raw ext4 or Android sparse `.img` GSI images (unsparsed automatically by `rootless_prep.cpp`)
 * - Compressed `.img.xz`, `.img.gz`, `.img.zst` GSI images (Android 13–16 Treble/AOSP GSIs)
 * - `.tar.zst` rootfs archives
 */
class UniversalRomImporter(
    private val waydroidInstaller: WaydroidRomInstaller,
    private val tarZstExtractor: TarZstArchiveExtractor,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun detectFormat(displayName: String): RomInputFormat {
        val lower = displayName.lowercase(Locale.US).trim()
        return when {
            lower == "payload.bin" || lower.endsWith(".payload.bin") -> RomInputFormat.PAYLOAD_BIN
            lower.endsWith(".tar.zst") || lower.endsWith(".tzst") -> RomInputFormat.TAR_ZST
            lower.endsWith(".img.xz") || lower.endsWith(".xz") -> RomInputFormat.IMG_XZ
            lower.endsWith(".img.gz") || lower.endsWith(".gz") -> RomInputFormat.IMG_GZ
            lower.endsWith(".img.zst") || lower.endsWith(".zst") -> RomInputFormat.IMG_ZST
            lower.endsWith(".img") || lower.endsWith(".raw") -> RomInputFormat.RAW_OR_SPARSE_IMG
            else -> RomInputFormat.ZIP_OR_VROM
        }
    }

    suspend fun importRom(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        vmDir: File,
        rootfsDir: File,
        cacheDir: File,
        autoPairWaydroidVendor: Boolean = true,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): UniversalImportResult = withContext(Dispatchers.IO) {
        vmDir.mkdirs()
        cacheDir.mkdirs()

        val format = detectFormat(displayName)
        val baseLabel = inferLabelFromFilename(displayName)

        when (format) {
            RomInputFormat.TAR_ZST -> {
                onProgress("Extracting .tar.zst rootfs archive…", 0.35f)
                val tmp = File(cacheDir, "import-${System.currentTimeMillis()}.tar.zst")
                try {
                    inputStreamProvider().use { streamToFile(it, tmp) }
                    tarZstExtractor.extract(tmp, rootfsDir)
                    onProgress("Rootfs archive extracted", 1.0f)
                    UniversalImportResult(
                        displayVersion = baseLabel,
                        extractedPartitions = listOf("rootfs"),
                        pairedMainlineVendor = false,
                        isRootlessContainer = false,
                    )
                } finally {
                    tmp.delete()
                }
            }

            RomInputFormat.RAW_OR_SPARSE_IMG,
            RomInputFormat.IMG_XZ,
            RomInputFormat.IMG_GZ,
            RomInputFormat.IMG_ZST -> {
                val sysTmp = File(vmDir, ".system.img.tmp")
                try {
                    onProgress("Decompressing $displayName → system.img…", 0.25f)
                    inputStreamProvider().use { raw ->
                        val decoded: InputStream = when (format) {
                            RomInputFormat.IMG_XZ -> XZInputStream(raw.buffered(IO_BUF))
                            RomInputFormat.IMG_GZ -> GZIPInputStream(raw.buffered(IO_BUF))
                            RomInputFormat.IMG_ZST -> ZstdInputStream(raw.buffered(IO_BUF))
                            else -> raw.buffered(IO_BUF)
                        }
                        decoded.use { streamToFile(it, sysTmp) }
                    }
                    moveReplace(sysTmp, File(vmDir, "system.img"))
                    cleanupExtraPartitions(vmDir, keep = setOf("system", "vendor"))
                    var paired = false
                    if (autoPairWaydroidVendor && !File(vmDir, "vendor.img").isFile) {
                        waydroidInstaller.ensureMainlineVendor(vmDir, cacheDir, onProgress)
                        paired = true
                    }
                    File(vmDir, "rootless/rootfs.stamp").delete()
                    onProgress("$baseLabel ready to boot", 1.0f)
                    UniversalImportResult(
                        displayVersion = baseLabel,
                        extractedPartitions = if (paired) listOf("system", "vendor") else listOf("system"),
                        pairedMainlineVendor = paired,
                        isRootlessContainer = true,
                    )
                } catch (t: Throwable) {
                    sysTmp.delete()
                    throw t
                }
            }

            RomInputFormat.PAYLOAD_BIN -> {
                val tmpPayload = File(cacheDir, "import-payload-${System.currentTimeMillis()}.bin")
                try {
                    onProgress("Staging payload.bin…", 0.15f)
                    inputStreamProvider().use { streamToFile(it, tmpPayload) }
                    val parts = PayloadBinExtractor.extractPartitions(tmpPayload, vmDir) { st, p ->
                        onProgress(st, 0.20f + p * 0.50f)
                    }
                    if ("system" !in parts) {
                        throw IllegalArgumentException("payload.bin did not contain a system partition")
                    }
                    var paired = false
                    if (autoPairWaydroidVendor && "vendor" !in parts && !File(vmDir, "vendor.img").isFile) {
                        waydroidInstaller.ensureMainlineVendor(vmDir, cacheDir, onProgress)
                        paired = true
                    }
                    File(vmDir, "rootless/rootfs.stamp").delete()
                    onProgress("$baseLabel unpacked (${parts.joinToString()})", 1.0f)
                    UniversalImportResult(
                        displayVersion = baseLabel,
                        extractedPartitions = if (paired) parts + "vendor" else parts,
                        pairedMainlineVendor = paired,
                        isRootlessContainer = true,
                    )
                } finally {
                    tmpPayload.delete()
                }
            }

            RomInputFormat.ZIP_OR_VROM -> {
                importZipOrVrom(
                    displayName = displayName,
                    fallbackLabel = baseLabel,
                    inputStreamProvider = inputStreamProvider,
                    vmDir = vmDir,
                    cacheDir = cacheDir,
                    autoPairWaydroidVendor = autoPairWaydroidVendor,
                    onProgress = onProgress,
                )
            }
        }
    }

    private suspend fun importZipOrVrom(
        displayName: String,
        fallbackLabel: String,
        inputStreamProvider: () -> InputStream,
        vmDir: File,
        cacheDir: File,
        autoPairWaydroidVendor: Boolean,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): UniversalImportResult {
        var displayVersion = fallbackLabel
        val extracted = linkedSetOf<String>()
        val tempFiles = mutableMapOf<String, File>()
        var payloadTmp: File? = null
        var fallbackSingleImgTmp: File? = null

        try {
            onProgress("Inspecting $displayName…", 0.08f)
            inputStreamProvider().use { raw ->
                ZipInputStream(raw.buffered(IO_BUF)).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        if (entry.isDirectory) {
                            zis.closeEntry()
                            continue
                        }
                        val leaf = entry.name.substringAfterLast('/')
                        val lower = leaf.lowercase(Locale.US)
                        when {
                            lower == "manifest.json" -> {
                                val text = zis.readBytes().toString(Charsets.UTF_8)
                                runCatching {
                                    val obj = json.parseToJsonElement(text).jsonObject
                                    val ver = obj["androidVersion"]?.jsonPrimitive?.content.orEmpty()
                                    val disp = obj["displayName"]?.jsonPrimitive?.content.orEmpty()
                                    displayVersion = disp.ifBlank {
                                        if (ver.isNotBlank()) "Android $ver" else displayVersion
                                    }
                                }
                            }
                            lower == "payload.bin" -> {
                                onProgress("Extracting A/B OTA payload.bin from ZIP…", 0.22f)
                                val pf = File(cacheDir, "zip-payload-${System.currentTimeMillis()}.bin")
                                streamToFile(zis, pf)
                                payloadTmp = pf
                            }
                            else -> {
                                val part = matchPartitionEntry(lower)
                                if (part != null) {
                                    onProgress("Extracting ${part.first}.img from archive…", 0.45f)
                                    val tmp = File(vmDir, ".${part.first}.img.tmp")
                                    streamCompressedOrRaw(zis, part.second, tmp)
                                    tempFiles[part.first] = tmp
                                    extracted += part.first
                                } else if (lower.endsWith(".img") && fallbackSingleImgTmp == null && !extracted.contains("system")) {
                                    // Many GSIs ship a single named .img inside a zip (e.g. lineage-22.0-arm64-bvN.img).
                                    if (!lower.contains("boot") && !lower.contains("recovery") && !lower.contains("vbmeta") && !lower.contains("dtbo")) {
                                        onProgress("Extracting GSI image $leaf…", 0.45f)
                                        val tmp = File(vmDir, ".system.img.tmp")
                                        streamToFile(zis, tmp)
                                        fallbackSingleImgTmp = tmp
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }

            if (payloadTmp != null) {
                val pFile = payloadTmp!!
                val parts = PayloadBinExtractor.extractPartitions(pFile, vmDir) { st, p ->
                    onProgress(st, 0.35f + p * 0.38f)
                }
                extracted.addAll(parts)
            } else {
                if ("system" !in tempFiles && fallbackSingleImgTmp != null) {
                    tempFiles["system"] = fallbackSingleImgTmp!!
                    extracted += "system"
                }
                if ("system" !in tempFiles) {
                    throw IllegalArgumentException(
                        "No system.img, GSI .img, or A/B payload.bin found inside $displayName",
                    )
                }
                for ((partName, tmp) in tempFiles) {
                    moveReplace(tmp, File(vmDir, "$partName.img"))
                }
            }

            cleanupExtraPartitions(vmDir, keep = extracted + "vendor")

            var paired = false
            if (autoPairWaydroidVendor && "vendor" !in extracted && !File(vmDir, "vendor.img").isFile) {
                waydroidInstaller.ensureMainlineVendor(vmDir, cacheDir, onProgress)
                extracted += "vendor"
                paired = true
            }
            File(vmDir, "rootless/rootfs.stamp").delete()
            onProgress("$displayVersion ready to boot", 1.0f)
            return UniversalImportResult(
                displayVersion = displayVersion,
                extractedPartitions = extracted.toList(),
                pairedMainlineVendor = paired,
                isRootlessContainer = true,
            )
        } catch (t: Throwable) {
            tempFiles.values.forEach { it.delete() }
            fallbackSingleImgTmp?.delete()
            throw t
        } finally {
            payloadTmp?.delete()
        }
    }

    private fun matchPartitionEntry(lowerLeaf: String): Pair<String, String>? {
        for (part in PARTITION_NAMES) {
            when (lowerLeaf) {
                "$part.img" -> return part to "raw"
                "$part.img.xz" -> return part to "xz"
                "$part.img.gz" -> return part to "gz"
                "$part.img.zst" -> return part to "zst"
            }
        }
        return null
    }

    private suspend fun streamCompressedOrRaw(input: InputStream, codec: String, dst: File) {
        val shield = object : InputStream() {
            override fun read(): Int = input.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len)
            override fun close() = Unit // Keep outer ZipInputStream open for nextEntry()
        }
        val wrapped: InputStream = when (codec) {
            "xz" -> XZInputStream(shield)
            "gz" -> GZIPInputStream(shield)
            "zst" -> ZstdInputStream(shield)
            else -> shield
        }
        wrapped.use { streamToFile(it, dst) }
    }

    private fun cleanupExtraPartitions(vmDir: File, keep: Set<String>) {
        for (part in listOf("product", "system_ext", "odm")) {
            if (part !in keep) {
                File(vmDir, "$part.img").delete()
            }
        }
    }

    private fun inferLabelFromFilename(name: String): String {
        val clean = name.substringAfterLast('/')
            .removeSuffix(".tar.zst")
            .removeSuffix(".img.xz")
            .removeSuffix(".img.gz")
            .removeSuffix(".img.zst")
            .removeSuffix(".vrom")
            .removeSuffix(".zip")
            .removeSuffix(".img")
            .trim()
        val lower = clean.lowercase(Locale.US)
        val androidHint = when {
            "android16" in lower || "android-16" in lower || "a16" in lower || "lineage-23" in lower -> "Android 16 (Experimental)"
            "android15" in lower || "android-15" in lower || "a15" in lower || "lineage-22" in lower -> "Android 15 (Experimental)"
            "android14" in lower || "android-14" in lower || "a14" in lower || "lineage-21" in lower -> "Android 14 (Experimental)"
            "android13" in lower || "android-13" in lower || "a13" in lower || "lineage-20" in lower -> "Android 13"
            else -> null
        }
        return when {
            androidHint != null && clean.isNotBlank() -> "$androidHint · ${clean.take(28)}"
            androidHint != null -> androidHint
            clean.isNotBlank() -> clean.take(36)
            else -> "Custom Android ROM"
        }
    }

    private suspend fun streamToFile(input: InputStream, dst: File) {
        FileOutputStream(dst).use { fos ->
            val buf = ByteArray(IO_BUF)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                fos.write(buf, 0, n)
            }
            fos.fd.sync()
        }
    }

    private fun moveReplace(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private val PARTITION_NAMES = listOf("system", "vendor", "product", "system_ext", "odm")
        private const val IO_BUF = 256 * 1024
    }
}

package com.concorde.os.host.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

enum class WaydroidImageVariant(
    val id: String,
    val displayName: String,
    val otaUrl: String,
    val description: String,
) {
    LINEAGE20_VANILLA(
        id = "lineage20-vanilla",
        displayName = "Android 13 · LineageOS 20 (Vanilla)",
        otaUrl = "https://ota.waydro.id/system/lineage/waydroid_arm64_only/VANILLA.json",
        description = "Clean 64-bit Android 13 (API 33) container image — lightest RAM footprint.",
    ),
    LINEAGE20_GAPPS(
        id = "lineage20-gapps",
        displayName = "Android 13 · LineageOS 20 (Google Play)",
        otaUrl = "https://ota.waydro.id/system/lineage/waydroid_arm64_only/GAPPS.json",
        description = "64-bit Android 13 (API 33) with Google Play Services & Store.",
    ),
}

data class WaydroidRemoteArtifact(
    val url: String,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val version: String,
)

sealed interface WaydroidInstallState {
    data object Idle : WaydroidInstallState
    data class Installing(
        val label: String,
        val stage: String,
        val progress: Float?,
    ) : WaydroidInstallState
    data class Ready(val version: String, val vmId: String) : WaydroidInstallState
    data class Error(val reason: String, val retryVariant: WaydroidImageVariant? = null) : WaydroidInstallState
}

/**
 * Downloads official Waydroid `waydroid_arm64_only` LineageOS 20 (Android 13) images directly
 * from `https://ota.waydro.id/` OR extracts local `.vrom` packages (`system.img` + `vendor.img`)
 * into an instance root for booting via the vendored Wayondroid (`tawcroot` + `binderd`) engine.
 *
 * Notice: No copyrighted ROM images are bundled inside ConcordeOS APKs.
 */
class WaydroidRomInstaller(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun installVariant(
        variant: WaydroidImageVariant,
        vmDir: File,
        cacheDir: File,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        vmDir.mkdirs()
        cacheDir.mkdirs()

        onProgress("Fetching Waydroid OTA metadata…", 0.02f)
        val systemMeta = fetchLatestOtaEntry(variant.otaUrl)
        val vendorMeta = fetchLatestOtaEntry(WAYDROID_VENDOR_OTA_URL)

        val sysZip = File(cacheDir, "${variant.id}-system.zip")
        val venZip = File(cacheDir, "waydroid-vendor-mainline.zip")

        try {
            downloadAndVerify(
                artifact = systemMeta,
                target = sysZip,
                label = "Downloading Android 13 system.img",
                startFrac = 0.05f,
                endFrac = 0.62f,
                onProgress = onProgress,
            )
            downloadAndVerify(
                artifact = vendorMeta,
                target = venZip,
                label = "Downloading mainline vendor.img",
                startFrac = 0.62f,
                endFrac = 0.78f,
                onProgress = onProgress,
            )

            onProgress("Extracting system.img…", 0.80f)
            extractImageFromZip(sysZip, "system.img", File(vmDir, "system.img"))
            onProgress("Extracting vendor.img…", 0.92f)
            extractImageFromZip(venZip, "vendor.img", File(vmDir, "vendor.img"))

            // Force rootless_prep.cpp to re-extract the new ext4 images on next boot.
            File(vmDir, "rootless/rootfs.stamp").delete()
            onProgress("Android 13 (${systemMeta.version}) ready to boot", 1.0f)
            "Android 13 (${systemMeta.version})"
        } finally {
            sysZip.delete()
            venZip.delete()
        }
    }

    /**
     * Downloads and installs the official Waydroid `MAINLINE` `vendor.img` into [vmDir],
     * providing `hwcomposer.waydroid`, audio HAL, and gralloc HAL for standalone Android 13–16 GSIs
     * that only ship `system.img`.
     */
    suspend fun ensureMainlineVendor(
        vmDir: File,
        cacheDir: File,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        vmDir.mkdirs()
        cacheDir.mkdirs()
        val vendorDst = File(vmDir, "vendor.img")
        onProgress("Fetching Waydroid MAINLINE vendor metadata…", 0.72f)
        val vendorMeta = fetchLatestOtaEntry(WAYDROID_VENDOR_OTA_URL)
        val venZip = File(cacheDir, "waydroid-vendor-mainline.zip")
        try {
            downloadAndVerify(
                artifact = vendorMeta,
                target = venZip,
                label = "Downloading Waydroid MAINLINE vendor.img",
                startFrac = 0.74f,
                endFrac = 0.92f,
                onProgress = onProgress,
            )
            onProgress("Extracting vendor.img…", 0.94f)
            extractImageFromZip(venZip, "vendor.img", vendorDst)
            File(vmDir, "rootless/rootfs.stamp").delete()
        } finally {
            venZip.delete()
        }
    }

    suspend fun importVromStream(
        inputStreamProvider: () -> InputStream,
        vmDir: File,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        vmDir.mkdirs()
        val sysTmp = File(vmDir, ".system.img.tmp")
        val venTmp = File(vmDir, ".vendor.img.tmp")
        var gotSystem = false
        var gotVendor = false
        var displayVersion = "Waydroid .vrom"

        try {
            inputStreamProvider().use { raw ->
                ZipInputStream(raw.buffered(IO_BUF)).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val name = entry.name.substringAfterLast('/')
                        when (name) {
                            "manifest.json" -> {
                                val text = zis.readBytes().toString(Charsets.UTF_8)
                                runCatching {
                                    val obj = json.parseToJsonElement(text).jsonObject
                                    val ver = obj["androidVersion"]?.jsonPrimitive?.content.orEmpty()
                                    val disp = obj["displayName"]?.jsonPrimitive?.content.orEmpty()
                                    displayVersion = disp.ifBlank { if (ver.isNotBlank()) "Android $ver" else displayVersion }
                                }
                            }
                            "system.img" -> {
                                onProgress("Importing system.img from .vrom…", 0.35f)
                                streamToFile(zis, sysTmp)
                                gotSystem = true
                            }
                            "vendor.img" -> {
                                onProgress("Importing vendor.img from .vrom…", 0.80f)
                                streamToFile(zis, venTmp)
                                gotVendor = true
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }

            if (!gotSystem) {
                throw IllegalArgumentException(".vrom archive is missing system.img")
            }
            moveReplace(sysTmp, File(vmDir, "system.img"))
            if (gotVendor) {
                moveReplace(venTmp, File(vmDir, "vendor.img"))
            }
            File(vmDir, "rootless/rootfs.stamp").delete()
            onProgress("$displayVersion imported", 1.0f)
            displayVersion
        } catch (t: Throwable) {
            sysTmp.delete()
            venTmp.delete()
            throw t
        }
    }

    private fun fetchLatestOtaEntry(otaJsonUrl: String): WaydroidRemoteArtifact {
        val req = Request.Builder().url(otaJsonUrl).header("User-Agent", "ConcordeOS/16.3").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Waydroid OTA returned HTTP ${resp.code} for $otaJsonUrl")
            }
            val body = resp.body?.string().orEmpty()
            val arr = json.parseToJsonElement(body).jsonObject["response"]?.jsonArray
                ?: throw IllegalStateException("Invalid Waydroid OTA JSON format")
            val latest = arr.firstOrNull()?.jsonObject
                ?: throw IllegalStateException("No releases published at $otaJsonUrl")
            val url = latest["url"]?.jsonPrimitive?.content
                ?: throw IllegalStateException("Waydroid OTA entry missing url")
            val filename = latest["filename"]?.jsonPrimitive?.content ?: url.substringAfterLast('/')
            val size = latest["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: -1L
            val sha256 = latest["id"]?.jsonPrimitive?.content.orEmpty()
            val version = latest["version"]?.jsonPrimitive?.content ?: "20.0"
            if (!url.startsWith("https://")) {
                throw IllegalStateException("Refusing non-HTTPS Waydroid image URL")
            }
            return WaydroidRemoteArtifact(url, filename, size, sha256, version)
        }
    }

    private suspend fun downloadAndVerify(
        artifact: WaydroidRemoteArtifact,
        target: File,
        label: String,
        startFrac: Float,
        endFrac: Float,
        onProgress: (String, Float?) -> Unit,
    ) {
        val tmp = File(target.parentFile, ".${target.name}.part")
        try {
            val req = Request.Builder().url(artifact.url).header("User-Agent", "ConcordeOS/16.3").build()
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${resp.code}) for ${artifact.filename}")
                }
                val expectedTotal = resp.body?.contentLength()?.takeIf { it > 0L } ?: artifact.sizeBytes
                val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty download body")
                stream.use { input ->
                    FileOutputStream(tmp).use { fos ->
                        val buf = ByteArray(IO_BUF)
                        var lastUiUpdateMs = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            fos.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdateMs >= 250L) {
                                lastUiUpdateMs = now
                                val ratio = if (expectedTotal > 0L) (written.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f) else 0f
                                val mb = written / (1024 * 1024)
                                val totMb = if (expectedTotal > 0L) "${expectedTotal / (1024 * 1024)} MB" else "?"
                                onProgress("$label ($mb / $totMb)", startFrac + (endFrac - startFrac) * ratio)
                            }
                        }
                        fos.fd.sync()
                    }
                }
            }
            val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
            if (artifact.sha256.length == 64 && !actualHex.equals(artifact.sha256, ignoreCase = true)) {
                throw SecurityException("SHA-256 mismatch for ${artifact.filename}")
            }
            moveReplace(tmp, target)
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private suspend fun extractImageFromZip(zipFile: File, wantedName: String, destination: File) {
        val tmp = File(destination.parentFile, ".${destination.name}.tmp")
        var found = false
        try {
            zipFile.inputStream().buffered(IO_BUF).use { raw ->
                ZipInputStream(raw).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory && entry.name.substringAfterLast('/') == wantedName) {
                            streamToFile(zis, tmp)
                            found = true
                            zis.closeEntry()
                            break
                        }
                        zis.closeEntry()
                    }
                }
            }
            if (!found) {
                throw IllegalStateException("$wantedName not found inside ${zipFile.name}")
            }
            moveReplace(tmp, destination)
        } catch (t: Throwable) {
            tmp.delete()
            throw t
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
        const val WAYDROID_VENDOR_OTA_URL: String =
            "https://ota.waydro.id/vendor/waydroid_arm64_only/MAINLINE.json"
        private const val IO_BUF = 256 * 1024
    }
}

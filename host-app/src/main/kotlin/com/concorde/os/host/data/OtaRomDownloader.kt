package com.concorde.os.host.data

import com.concorde.os.protocol.DEFAULT_ROM_MANIFEST_URL
import com.concorde.os.protocol.RomManifest
import com.concorde.os.protocol.RomManifestCodec
import com.concorde.os.protocol.RomReleaseEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Resumable HTTP OTA ROM downloader and SHA-256 verifier for ConcordeOS GitHub Releases.
 *
 * Supports HTTP `Range: bytes=<offset>-` resume (`206 Partial Content` append vs `200 OK` restart),
 * streaming SHA-256 integrity checks with constant-time comparison, and a built-in fallback
 * catalog for `taezeem14/concorde-os` `16.0.0-mach1` when offline or prior to the first release.
 */
class OtaRomDownloader(
    private val client: OkHttpClient = defaultClient(),
) {
    /**
     * Fetches and parses `rom-manifest.json` from [manifestUrl], falling back to the built-in
     * `16.0.0-mach1` catalog if the endpoint is unreachable or not yet published.
     */
    suspend fun fetchManifest(
        manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    ): RomManifest = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(manifestUrl)
                .header("Accept", "application/json")
                .header("User-Agent", "ConcordeOS-Host/16.0.0-mach1")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext builtInFallbackManifest(manifestUrl)
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext builtInFallbackManifest(manifestUrl)
                }
                RomManifestCodec.decode(body)
            }
        } catch (_: Exception) {
            builtInFallbackManifest(manifestUrl)
        }
    }

    /**
     * Downloads [release] into [targetFile] using a sibling `.part` file for resumable transfers.
     * Verifies SHA-256 when [RomReleaseEntry.sha256] is a valid 64-hex digest.
     *
     * @return the lowercase hex SHA-256 digest of the downloaded archive.
     */
    suspend fun downloadRelease(
        release: RomReleaseEntry,
        targetFile: File,
        onProgress: (bytesRead: Long, totalBytes: Long, resumedFromOffset: Long) -> Unit = { _, _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")

        var existingOffset = if (partFile.exists()) partFile.length() else 0L
        var retriedAfter416 = false
        var downloadComplete = false

        while (!downloadComplete) {
            val reqBuilder = Request.Builder()
                .url(release.downloadUrl)
                .header("User-Agent", "ConcordeOS-Host/16.0.0-mach1")
            if (existingOffset > 0L) {
                reqBuilder.header("Range", "bytes=$existingOffset-")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 416) {
                    if (release.sizeBytes > 0L && existingOffset == release.sizeBytes) {
                        // Already completely downloaded.
                        downloadComplete = true
                        return@use
                    }
                    if (!retriedAfter416) {
                        retriedAfter416 = true
                        partFile.delete()
                        existingOffset = 0L
                        return@use
                    }
                    throw IOException("HTTP 416 Range Not Satisfiable while downloading ${release.version}")
                }

                if (!response.isSuccessful) {
                    throw IOException("OTA download failed with HTTP ${response.code} for ${release.downloadUrl}")
                }

                val isPartial = response.code == 206 && existingOffset > 0L
                val resumedFromOffset = if (isPartial) existingOffset else 0L
                val body = response.body ?: throw IOException("Empty HTTP response body for ${release.downloadUrl}")
                val contentLength = body.contentLength()
                val totalBytes = when {
                    isPartial && contentLength > 0L -> resumedFromOffset + contentLength
                    !isPartial && contentLength > 0L -> contentLength
                    release.sizeBytes > 0L -> release.sizeBytes
                    else -> -1L
                }

                var bytesRead = resumedFromOffset
                onProgress(bytesRead, totalBytes, resumedFromOffset)

                FileOutputStream(partFile, isPartial).use { fos ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(IO_BUFFER_SIZE)
                        var lastReportMs = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            fos.write(buffer, 0, read)
                            bytesRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= PROGRESS_THROTTLE_MS || (totalBytes > 0L && bytesRead >= totalBytes)) {
                                lastReportMs = now
                                onProgress(bytesRead, totalBytes, resumedFromOffset)
                            }
                        }
                    }
                    fos.fd.sync()
                }
                downloadComplete = true
            }
        }

        val actualSha = computeSha256(partFile)
        if (release.hasValidSha256Format() && !constantTimeHexEquals(actualSha, release.sha256)) {
            partFile.delete()
            throw SecurityException(
                "SHA-256 verification failed for ${release.version}: expected ${release.sha256.lowercase(Locale.US)}, got $actualSha",
            )
        }

        moveFileAtomically(partFile, targetFile)
        actualSha
    }

    /**
     * Computes the lowercase hexadecimal SHA-256 digest of [file].
     */
    fun computeSha256(file: File): String =
        FileInputStream(file).use { input -> computeSha256(input) }

    /**
     * Streams [input] through SHA-256 without loading the full file into memory.
     */
    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHexLower()
    }

    /**
     * Computes the lowercase hexadecimal SHA-256 digest of raw [bytes].
     */
    fun computeSha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexLower()

    /**
     * Verifies [file] against [expectedSha256] using a constant-time digest comparison.
     */
    fun verifySha256(file: File, expectedSha256: String): Boolean {
        if (!file.isFile) return false
        val normalizedExpected = expectedSha256.trim().lowercase(Locale.US)
        if (normalizedExpected.length != 64 || !normalizedExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false
        }
        val actual = computeSha256(file)
        return constantTimeHexEquals(actual, normalizedExpected)
    }

    private fun constantTimeHexEquals(a: String, b: String): Boolean {
        val ab = a.trim().lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        val bb = b.trim().lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        return MessageDigest.isEqual(ab, bb)
    }

    private fun moveFileAtomically(source: File, destination: File) {
        if (destination.exists() && !destination.delete()) {
            throw IOException("Failed to replace existing file: ${destination.absolutePath}")
        }
        if (!source.renameTo(destination)) {
            source.copyTo(destination, overwrite = true)
            source.delete()
        }
    }

    private fun ByteArray.toHexLower(): String {
        val hex = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            hex[i * 2] = HEX_DIGITS[v ushr 4]
            hex[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return String(hex)
    }

    companion object {
        private const val IO_BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_THROTTLE_MS = 100L
        private val HEX_DIGITS = "0123456789abcdef".toCharArray()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        /**
         * Built-in catalog entry matching `taezeem14/concorde-os` `16.0.0-mach1` for offline preview
         * or before the initial GitHub Release artifact is uploaded.
         */
        fun builtInFallbackManifest(
            manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
        ): RomManifest = RomManifest(
            schemaVersion = 1,
            channel = "oxygen-16-stable",
            latestVersion = "16.0.0-mach1",
            generatedAt = "2026-12-20T00:00:00Z",
            manifestUrl = manifestUrl,
            releases = listOf(
                RomReleaseEntry(
                    version = "16.0.0-mach1",
                    codename = "BreakMach",
                    oxygenParityVersion = "OS16.0",
                    androidBaseVersion = "16",
                    apiLevel = 35,
                    gsiUpstream = "aosp-arm64-ab-vanilla",
                    architecture = "arm64-v8a",
                    publishedAt = "2026-12-20T00:00:00Z",
                    artifactName = "concorde-os-16.0.0-mach1-arm64.tar.zst",
                    downloadUrl = "https://github.com/taezeem14/concorde-os/releases/download/v16.0.0-mach1/concorde-os-16.0.0-mach1-arm64.tar.zst",
                    sha256 = "0000000000000000000000000000000000000000000000000000000000000000",
                    sizeBytes = 1_184_890_880L,
                    uncompressedSizeBytes = 2_899_102_924L,
                    preRooted = true,
                    rootProvider = "concorde-sud",
                    minHostVersionCode = 1600,
                    includedSuite = listOf(
                        "ConcordeLauncher",
                        "ConcordeSystemUI",
                        "ConcordeSettings",
                        "ConcordeSuperuser",
                        "ConcordeTerminal",
                    ),
                    changelog = listOf(
                        "Initial ConcordeOS 16.0.0-mach1 (OxygenOS 16 Edition) ARM64 GSI rootfs release.",
                        "Includes Liquid Gaussian Glass SystemUI, Fluid Cloud Live Alerts, and Flux Themes.",
                        "Pre-rooted with concorde-sud broker daemon and hardware identity spoof overlays.",
                        "Hardened W^X-compliant native bootstrap shim for Android 10-16 hosts.",
                    ),
                ),
            ),
        )
    }
}

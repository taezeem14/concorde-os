package com.concorde.os.host.data

import com.concorde.os.protocol.DEFAULT_ROM_MANIFEST_URL
import com.concorde.os.protocol.RomManifest
import com.concorde.os.protocol.RomManifestCodec
import com.concorde.os.protocol.RomReleaseEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
                .header("User-Agent", "ConcordeOS-Host/16.1.0-mach1")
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
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            builtInFallbackManifest(manifestUrl)
        }
    }

    /**
     * Downloads [release] into [targetFile] using a sibling `.part` file and `.etag` validator for
     * resumable transfers. Refuses unverified manifests that lack a valid non-placeholder SHA-256.
     *
     * @return the lowercase hex SHA-256 digest of the downloaded archive.
     */
    suspend fun downloadRelease(
        release: RomReleaseEntry,
        targetFile: File,
        onProgress: (bytesRead: Long, totalBytes: Long, resumedFromOffset: Long) -> Unit = { _, _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        if (!release.hasValidSha256Format()) {
            throw SecurityException(
                "Release ${release.version} lacks a valid non-placeholder SHA-256 digest; refusing unverified OTA install.",
            )
        }

        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val etagFile = File(targetFile.parentFile, "${targetFile.name}.etag")

        var existingOffset = if (partFile.exists()) partFile.length() else 0L
        var retriedRangeReset = false
        var downloadComplete = false

        while (!downloadComplete) {
            currentCoroutineContext().ensureActive()
            val reqBuilder = Request.Builder()
                .url(release.downloadUrl)
                .header("User-Agent", "ConcordeOS-Host/16.1.0-mach1")
                .header("Accept-Encoding", "identity")
            if (existingOffset > 0L) {
                reqBuilder.header("Range", "bytes=$existingOffset-")
                val savedEtag = readStrongEtag(etagFile)
                if (savedEtag != null) {
                    reqBuilder.header("If-Range", savedEtag)
                }
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 416) {
                    if (release.sizeBytes > 0L && existingOffset == release.sizeBytes) {
                        // Already completely downloaded.
                        downloadComplete = true
                        return@use
                    }
                    if (!retriedRangeReset) {
                        retriedRangeReset = true
                        partFile.delete()
                        etagFile.delete()
                        existingOffset = 0L
                        return@use
                    }
                    throw IOException("HTTP 416 Range Not Satisfiable while downloading ${release.version}")
                }

                if (!response.isSuccessful) {
                    throw IOException("OTA download failed with HTTP ${response.code} for ${release.downloadUrl}")
                }

                val isPartial = response.code == 206
                if (isPartial) {
                    val contentRange = response.header("Content-Range")
                    val rangeStart = parseContentRangeStart(contentRange)
                    if (existingOffset <= 0L || rangeStart != existingOffset) {
                        if (!retriedRangeReset) {
                            retriedRangeReset = true
                            partFile.delete()
                            etagFile.delete()
                            existingOffset = 0L
                            return@use
                        }
                        throw IOException(
                            "Server returned mismatched Content-Range '$contentRange' for requested offset $existingOffset",
                        )
                    }
                }

                val resumedFromOffset = if (isPartial) existingOffset else 0L
                val responseEtag = response.header("ETag")?.trim()
                if (!responseEtag.isNullOrBlank() && !responseEtag.startsWith("W/")) {
                    writeEtag(etagFile, responseEtag)
                } else if (!isPartial) {
                    etagFile.delete()
                }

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
                            currentCoroutineContext().ensureActive()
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

        currentCoroutineContext().ensureActive()
        val actualSha = computeSha256(partFile)
        if (!constantTimeHexEquals(actualSha, release.sha256)) {
            partFile.delete()
            etagFile.delete()
            throw SecurityException(
                "SHA-256 verification failed for ${release.version}: expected ${release.sha256.lowercase(Locale.US)}, got $actualSha",
            )
        }

        moveFileAtomically(partFile, targetFile)
        etagFile.delete()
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
        if (normalizedExpected.length != 64 ||
            !normalizedExpected.all { it in '0'..'9' || it in 'a'..'f' } ||
            normalizedExpected.all { it == '0' }
        ) {
            return false
        }
        val actual = computeSha256(file)
        return constantTimeHexEquals(actual, normalizedExpected)
    }

    private fun parseContentRangeStart(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = CONTENT_RANGE_REGEX.matchEntire(header.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun readStrongEtag(etagFile: File): String? = runCatching {
        if (!etagFile.isFile) return null
        val value = etagFile.readText(Charsets.UTF_8).trim()
        if (value.isNotEmpty() && !value.startsWith("W/")) value else null
    }.getOrNull()

    private fun writeEtag(etagFile: File, etag: String) {
        runCatching {
            FileOutputStream(etagFile).use { fos ->
                fos.write(etag.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
        }
    }

    private fun constantTimeHexEquals(a: String, b: String): Boolean {
        val ab = a.trim().lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        val bb = b.trim().lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        return MessageDigest.isEqual(ab, bb)
    }

    private fun moveFileAtomically(source: File, destination: File) {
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
        private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+|\*)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val response = chain.proceed(request)
                if (request.isHttps && response.isRedirect) {
                    val locationHeader = response.header("Location")
                    val resolved = if (!locationHeader.isNullOrBlank()) {
                        request.url.resolve(locationHeader)
                    } else {
                        null
                    }
                    if (resolved != null && !resolved.isHttps) {
                        response.close()
                        throw SecurityException(
                            "Refusing insecure HTTPS to HTTP redirect downgrade to ${resolved.scheme}://${resolved.host}",
                        )
                    }
                }
                response
            }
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
            isFallbackCatalog = true,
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

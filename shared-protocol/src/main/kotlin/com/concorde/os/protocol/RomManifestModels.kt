package com.concorde.os.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

const val DEFAULT_ROM_MANIFEST_URL: String =
    "https://github.com/taezeem14/concorde-os/releases/latest/download/rom-manifest.json"

/**
 * Root OTA ROM catalog published to GitHub Releases (`rom-manifest.json`) and consumed
 * by the Host Hypervisor App's OxygenOS-styled **ROM Hub ("System Update")** engine.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RomManifest(
    @JsonNames("schema_version")
    val schemaVersion: Int = 1,
    val channel: String = "oxygen-16-stable",
    @JsonNames("latest_version")
    val latestVersion: String,
    @JsonNames("generated_at")
    val generatedAt: String = "",
    @JsonNames("manifest_url")
    val manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    val releases: List<RomReleaseEntry> = emptyList(),
    val isFallbackCatalog: Boolean = false,
) {
    /**
     * Resolves the release entry matching [latestVersion] (falling back to the first release if needed).
     */
    fun resolveLatestRelease(): RomReleaseEntry? =
        releases.firstOrNull { it.version == latestVersion } ?: releases.firstOrNull()

    fun findRelease(version: String): RomReleaseEntry? =
        releases.firstOrNull { it.version == version }
}

/**
 * Single downloadable ARM64 ConcordeOS GSI `.tar.zst` rootfs release entry.
 *
 * Matches `rom-builder/manifest_template.json` camelCase schema 1:1 while also accepting
 * snake_case aliases via [@JsonNames].
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RomReleaseEntry(
    val version: String,
    val codename: String = "BreakMach",
    @JsonNames("oxygen_parity_version", "oxygen_skin_version", "oxygenSkinVersion")
    val oxygenParityVersion: String = "OS16.0",
    @JsonNames("android_base_version", "android_version", "androidVersion")
    val androidBaseVersion: String = "16",
    @JsonNames("api_level")
    val apiLevel: Int = 35,
    @JsonNames("gsi_upstream", "gsi_base", "gsiBase")
    val gsiUpstream: String = "aosp-arm64-ab-vanilla",
    @JsonNames("arch")
    val architecture: String = "arm64-v8a",
    @JsonNames("published_at")
    val publishedAt: String = "",
    @JsonNames("artifact_name", "archive_file_name", "archiveFileName")
    val artifactName: String = "",
    @JsonNames("download_url")
    val downloadUrl: String,
    val sha256: String,
    @JsonNames("size_bytes", "compressed_size_bytes", "compressedSizeBytes")
    val sizeBytes: Long = 0L,
    @JsonNames("uncompressed_size_bytes")
    val uncompressedSizeBytes: Long = 0L,
    @JsonNames("pre_rooted")
    val preRooted: Boolean = true,
    @JsonNames("root_provider", "su_daemon", "suDaemon")
    val rootProvider: String = "concorde-sud",
    @JsonNames("min_host_version_code")
    val minHostVersionCode: Int = 1,
    @JsonNames("included_suite", "preinstalled_suite", "preinstalledSuite")
    val includedSuite: List<String> = listOf(
        "ConcordeLauncher",
        "ConcordeSystemUI",
        "ConcordeSettings",
        "ConcordeSuperuser",
        "ConcordeTerminal",
    ),
    val changelog: List<String> = emptyList(),
) {
    val archiveFileName: String
        get() = artifactName

    val compressedSizeBytes: Long
        get() = sizeBytes

    val preinstalledSuite: List<String>
        get() = includedSuite

    val gsiBase: String
        get() = gsiUpstream

    val arch: String
        get() = architecture

    val oxygenSkinVersion: String
        get() = oxygenParityVersion

    val androidVersion: String
        get() = androidBaseVersion

    /**
     * Validates that [sha256] is a well-formed 64-character hexadecimal digest and not an all-zero placeholder.
     */
    fun hasValidSha256Format(): Boolean =
        sha256.length == 64 &&
            sha256.all { ch ->
                ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
            } &&
            !sha256.all { it == '0' }
}

/**
 * Serialization & validation helper for `rom-manifest.json`.
 */
object RomManifestCodec {
    fun encode(manifest: RomManifest): String =
        ConcordeJson.json.encodeToString(RomManifest.serializer(), manifest)

    fun decode(rawJson: String): RomManifest =
        ConcordeJson.json.decodeFromString(RomManifest.serializer(), rawJson)
}

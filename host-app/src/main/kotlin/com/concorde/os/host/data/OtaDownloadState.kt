package com.concorde.os.host.data

import com.concorde.os.protocol.RomManifest
import com.concorde.os.protocol.RomReleaseEntry

/**
 * State machine emitted by the OTA ROM Hub ("System Update") pipeline.
 */
sealed interface OtaDownloadState {
    data object Idle : OtaDownloadState

    data class CheckingManifest(
        val url: String,
    ) : OtaDownloadState

    data class ManifestReady(
        val manifest: RomManifest,
        val isFallbackCatalog: Boolean = false,
    ) : OtaDownloadState

    data class Downloading(
        val version: String,
        val bytesRead: Long,
        val totalBytes: Long,
        val resumedFromOffset: Long,
    ) : OtaDownloadState {
        val progressFraction: Float
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class VerifyingAndExtracting(
        val version: String,
        val stage: String,
        val progress: Float,
    ) : OtaDownloadState

    data class Installed(
        val version: String,
        val rootfsPath: String,
        val sha256: String,
    ) : OtaDownloadState

    data class Error(
        val reason: String,
        val retryRelease: RomReleaseEntry? = null,
    ) : OtaDownloadState
}

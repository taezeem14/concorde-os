package com.concorde.os.host.data

import android.util.Log
import com.concorde.os.engine.ConcordeNativeBridge
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.HardwareSpoofProfile
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Persists and broadcasts guest hardware identity spoof overlays (`spoof.prop` &
 * `/system/etc/concorde.spoof.prop`) backed by [HardwareSpoofPresets].
 */
class IdentitySpooferManager {

    /**
     * All curated flagship spoof profiles available in ConcordeOS Studio.
     */
    val presets: List<HardwareSpoofProfile> = HardwareSpoofPresets.ALL_PRESETS

    /**
     * Generates a deterministic unique spoof profile from [seed].
     */
    fun generateRandomizedProfile(seed: Long): HardwareSpoofProfile =
        HardwareSpoofPresets.generateCustomRandomizedProfile(seed)

    /**
     * Serializes [profile] to canonical JSON for Room persistence.
     */
    fun serializeProfile(profile: HardwareSpoofProfile): String =
        ConcordeJson.json.encodeToString(HardwareSpoofProfile.serializer(), profile)

    /**
     * Parses [profileJson], falling back to [HardwareSpoofPresets.ONEPLUS_15] if corrupted.
     */
    fun parseProfile(profileJson: String): HardwareSpoofProfile = runCatching {
        ConcordeJson.json.decodeFromString(HardwareSpoofProfile.serializer(), profileJson)
    }.onFailure { err ->
        runCatching { Log.w(TAG, "Failed to parse spoof profile JSON; using ONEPLUS_15 default", err) }
    }.getOrDefault(HardwareSpoofPresets.ONEPLUS_15)

    /**
     * Atomically writes `<vmDir>/overlays/spoof.prop` and `<rootfsDir>/system/etc/concorde.spoof.prop`,
     * then dispatches [ConcordeControlMessage.SpoofProfileUpdate] via [ConcordeNativeBridge].
     *
     * @return the raw JSON-RPC response string from [ConcordeNativeBridge.sendControlMessage].
     */
    fun applyProfile(
        vmId: String,
        vmDir: File,
        rootfsDir: File,
        profile: HardwareSpoofProfile,
    ): String {
        val propContent = buildString {
            appendLine("# ConcordeOS Hardware Identity Spoof Overlay")
            appendLine("# Profile: ${profile.profileName}")
            appendLine(profile.toBuildPropBlock())
            appendLine()
        }

        val overlayFile = File(vmDir, "overlays/spoof.prop")
        val guestEtcFile = File(rootfsDir, "system/etc/concorde.spoof.prop")

        writeTextAtomically(overlayFile, propContent)
        writeTextAtomically(guestEtcFile, propContent)

        val message = ConcordeControlMessage.SpoofProfileUpdate(
            vmId = vmId,
            profile = profile,
        )
        val envelopeJson = ConcordeJson.encodeEnvelope(ConcordeJson.wrapEnvelope(message))
        return ConcordeNativeBridge.sendControlMessage(vmId, envelopeJson)
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tempFile = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(content.toByteArray(StandardCharsets.UTF_8))
                fos.fd.sync()
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    companion object {
        private const val TAG = "IdentitySpooferManager"
    }
}

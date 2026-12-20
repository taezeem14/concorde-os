package com.concorde.os.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import java.util.UUID

const val CONCORDE_PROTOCOL_VERSION: Int = 1

/**
 * Top-level length-prefixed wire envelope transported over `concorde_ctrl.sock`
 * between Host Hypervisor (`host-app` / `native-engine`) and Guest ConcordeOS daemons/APKs.
 */
@Serializable
data class IpcEnvelope(
    val protocolVersion: Int = CONCORDE_PROTOCOL_VERSION,
    val messageId: String,
    val timestampMs: Long,
    val payload: ConcordeControlMessage,
)

@Serializable
enum class BootPhase {
    STOPPED,
    EXTRACTING,
    INIT_NAMESPACE,
    STARTING_SERVICES,
    GRAPHICS_ATTACHED,
    RUNNING,
    ERROR,
}

@Serializable
enum class FluidAlertCategory {
    VM_STATUS,
    ROOT_PROMPT,
    FILE_DROP,
    MEDIA_PLAYBACK,
    TIMER,
    SCREEN_RECORD,
    OTA_DOWNLOAD,
}

@Serializable
enum class TrinityMode {
    PERFORMANCE,
    BALANCED,
    BATTERY,
}

@Serializable
enum class RootVerdict {
    ALLOW_ONCE,
    ALLOW_ALWAYS,
    DENY,
}

@Serializable
enum class BridgeDirection {
    HOST_TO_GUEST,
    GUEST_TO_HOST,
}

/**
 * Polymorphic control plane messages multiplexed over `concorde_ctrl.sock` using `"type"` discriminator.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface ConcordeControlMessage {

    @Serializable
    @SerialName("boot.state")
    data class BootStateEvent(
        val vmId: String,
        val phase: BootPhase,
        val progressPercent: Int,
        val detail: String,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("fluid_cloud.event")
    data class FluidCloudEvent(
        val alertId: String,
        val category: FluidAlertCategory,
        val title: String,
        val subtitle: String,
        val accentHex: String = "#EB0028",
        val progress: Float? = null,
        val active: Boolean = true,
        val actions: List<String> = emptyList(),
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("trinity.telemetry")
    data class TrinityTelemetryEvent(
        val vmId: String,
        val cpuPercent: Float,
        val allocatedRamMb: Int,
        val usedRamMb: Int,
        val virtualRamMb: Int = 4096,
        val fps: Int,
        val frameTimeMs: Float,
        val mode: TrinityMode,
        val thermalCelsius: Float,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("root.request")
    data class RootGrantRequest(
        val requestId: String,
        val uid: Int,
        val pid: Int,
        val packageName: String,
        val command: String,
        val timestampMs: Long,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("root.decision")
    data class RootGrantDecision(
        val requestId: String,
        val verdict: RootVerdict,
        val rememberPolicy: Boolean = true,
        val stealthUnmount: Boolean = false,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("bridge.clipboard")
    data class ClipboardSyncPayload(
        val direction: BridgeDirection,
        val mimeType: String = "text/plain",
        val textContent: String,
        val timestampMs: Long,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("bridge.file_drop")
    data class FileDropTransfer(
        val transferId: String,
        val direction: BridgeDirection,
        val fileName: String,
        val guestTargetPath: String = "/sdcard/ConcordeShare",
        val sizeBytes: Long,
        val sha256: String,
        val bytesTransferred: Long,
        val completed: Boolean,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("display.config")
    data class DisplayConfigCommand(
        val vmId: String,
        val widthPx: Int,
        val heightPx: Int,
        val dpi: Int,
        val refreshRateHz: Int,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("spoof.update")
    data class SpoofProfileUpdate(
        val vmId: String,
        val profile: HardwareSpoofProfile,
    ) : ConcordeControlMessage

    @Serializable
    @SerialName("ack.response")
    data class ControlAckResponse(
        val correlationId: String,
        val ok: Boolean,
        val message: String = "",
    ) : ConcordeControlMessage
}

/**
 * Canonical JSON codec configured for ConcordeOS IPC envelopes, control messages,
 * spoof profiles, and OTA ROM manifests.
 */
object ConcordeJson {
    @OptIn(ExperimentalSerializationApi::class)
    val json: Json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun wrapEnvelope(
        payload: ConcordeControlMessage,
        messageId: String = UUID.randomUUID().toString(),
        timestampMs: Long = System.currentTimeMillis(),
        protocolVersion: Int = CONCORDE_PROTOCOL_VERSION,
    ): IpcEnvelope = IpcEnvelope(
        protocolVersion = protocolVersion,
        messageId = messageId,
        timestampMs = timestampMs,
        payload = payload,
    )

    fun encodeEnvelope(envelope: IpcEnvelope): String =
        json.encodeToString(IpcEnvelope.serializer(), envelope)

    fun decodeEnvelope(rawJson: String): IpcEnvelope =
        json.decodeFromString(IpcEnvelope.serializer(), rawJson)

    fun encodeMessage(message: ConcordeControlMessage): String =
        json.encodeToString(ConcordeControlMessage.serializer(), message)

    fun decodeMessage(rawJson: String): ConcordeControlMessage =
        json.decodeFromString(ConcordeControlMessage.serializer(), rawJson)
}

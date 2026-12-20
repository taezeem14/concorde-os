package com.concorde.os.protocol

import com.concorde.os.protocol.ConcordeControlMessage.BootStateEvent
import com.concorde.os.protocol.ConcordeControlMessage.ClipboardSyncPayload
import com.concorde.os.protocol.ConcordeControlMessage.ControlAckResponse
import com.concorde.os.protocol.ConcordeControlMessage.DisplayConfigCommand
import com.concorde.os.protocol.ConcordeControlMessage.FileDropTransfer
import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantDecision
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantRequest
import com.concorde.os.protocol.ConcordeControlMessage.SpoofProfileUpdate
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SharedProtocolVerificationTest {

    @Test
    fun `all 10 ConcordeControlMessage variants roundtrip through ConcordeJson and IpcFrameCodec`() {
        val messages = listOf(
            BootStateEvent("vm-1", BootPhase.RUNNING, 100, "OxygenOS 16 shell ready"),
            FluidCloudEvent(
                alertId = "fc-root-1",
                category = FluidAlertCategory.ROOT_PROMPT,
                title = "Superuser Request",
                subtitle = "com.termux requesting uid 0",
                actions = listOf("Allow", "Deny"),
            ),
            TrinityTelemetryEvent(
                vmId = "vm-1",
                cpuPercent = 24.5f,
                allocatedRamMb = 8192,
                usedRamMb = 3420,
                virtualRamMb = 4096,
                fps = 120,
                frameTimeMs = 8.3f,
                mode = TrinityMode.PERFORMANCE,
                thermalCelsius = 36.2f,
            ),
            RootGrantRequest("req-9", 10142, 4390, "com.concorde.terminal", "/system/bin/sh", 1700000000L),
            RootGrantDecision("req-9", RootVerdict.ALLOW_ALWAYS, rememberPolicy = true, stealthUnmount = false),
            ClipboardSyncPayload(BridgeDirection.HOST_TO_GUEST, "text/plain", "adb devices", 1700000001L),
            FileDropTransfer(
                transferId = "xf-1",
                direction = BridgeDirection.HOST_TO_GUEST,
                fileName = "module.zip",
                sizeBytes = 65536L,
                sha256 = "a".repeat(64),
                bytesTransferred = 65536L,
                completed = true,
            ),
            DisplayConfigCommand("vm-1", 1080, 2400, 420, 120),
            SpoofProfileUpdate("vm-1", HardwareSpoofPresets.ONEPLUS_15),
            ControlAckResponse("msg-1", ok = true, message = "Applied"),
        )

        val stream = ByteArrayOutputStream()
        val envelopes = messages.mapIndexed { idx, msg ->
            val env = ConcordeJson.wrapEnvelope(
                payload = msg,
                messageId = "msg-$idx",
                timestampMs = 1700000000L + idx,
            )
            IpcFrameCodec.writeEnvelope(stream, env)
            env
        }

        val decoded = IpcFrameCodec.decodeAllEnvelopes(stream.toByteArray())
        assertEquals(envelopes, decoded)
    }

    @Test
    fun `IpcFrameCodec rejects oversized uint32_be frame headers to prevent OOM DoS`() {
        // 5 MiB header (exceeds 4 MiB MAX_FRAME_BYTES)
        val fiveMib = 5 * 1024 * 1024
        val maliciousHeader = byteArrayOf(
            ((fiveMib ushr 24) and 0xFF).toByte(),
            ((fiveMib ushr 16) and 0xFF).toByte(),
            ((fiveMib ushr 8) and 0xFF).toByte(),
            (fiveMib and 0xFF).toByte(),
        )
        assertThrows(IpcFramingException::class.java) {
            IpcFrameCodec.readFrame(ByteArrayInputStream(maliciousHeader))
        }

        // 0xFFFFFFFF unsigned uint32 header (would be -1 if parsed as signed Int)
        val unsignedMaxHeader = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        assertThrows(IpcFramingException::class.java) {
            IpcFrameCodec.readFrame(ByteArrayInputStream(unsignedMaxHeader))
        }
    }

    @Test
    fun `FluidCloudStateMachine enforces deterministic OxygenOS 16 priority hierarchy`() {
        val sm = FluidCloudStateMachine()

        sm.upsert(FluidCloudEvent("vm-1", FluidAlertCategory.VM_STATUS, "ConcordeOS Running", "120 FPS"))
        sm.upsert(FluidCloudEvent("media-1", FluidAlertCategory.MEDIA_PLAYBACK, "Synthwave", "Playing"))
        sm.upsert(FluidCloudEvent("ota-1", FluidAlertCategory.OTA_DOWNLOAD, "ConcordeOS 16.0.2", "64%", progress = 0.64f))

        assertEquals("ota-1", sm.primaryAlert()?.alertId)
        assertEquals("media-1", sm.secondaryAlert()?.alertId)

        val expanded = sm.toggleExpand()
        assertTrue(expanded.isExpanded)
        assertEquals("ota-1", expanded.expandedAlertId)

        // ROOT_PROMPT preempts OTA_DOWNLOAD and collapses previous expansion cleanly
        val preempted = sm.upsert(
            FluidCloudEvent("root-1", FluidAlertCategory.ROOT_PROMPT, "Root Access", "uid 10142"),
        )
        assertEquals("root-1", preempted.primaryAlert?.alertId)
        assertEquals("ota-1", preempted.secondaryAlert?.alertId)
        assertFalse(preempted.isExpanded)

        // Dismissing via active = false restores OTA_DOWNLOAD to primary
        val afterDismiss = sm.upsert(
            FluidCloudEvent("root-1", FluidAlertCategory.ROOT_PROMPT, "Root Access", "Done", active = false),
        )
        assertEquals("ota-1", afterDismiss.primaryAlert?.alertId)
        assertNull(afterDismiss.expandedAlertId)
    }

    @Test
    fun `HardwareSpoofPresets emit valid build prop lines and deterministic seeded profiles`() {
        val op15Props = HardwareSpoofPresets.ONEPLUS_15.toBuildPropLines()
        assertTrue(op15Props.contains("ro.product.model=CPH2723"))
        assertTrue(op15Props.contains("ro.soc.model=SM8850"))

        val op13Props = HardwareSpoofPresets.ONEPLUS_13.toBuildPropLines()
        assertTrue(op13Props.contains("ro.product.model=CPH2653"))
        assertTrue(op13Props.contains("ro.soc.model=SM8750"))

        val pixelProps = HardwareSpoofPresets.PIXEL_9_PRO.toBuildPropLines()
        assertTrue(pixelProps.contains("ro.product.device=komodo"))
        assertTrue(pixelProps.contains("ro.soc.model=Tensor G4"))

        val seededA = HardwareSpoofPresets.generateCustomRandomizedProfile(seed = 20261220L)
        val seededB = HardwareSpoofPresets.generateCustomRandomizedProfile(seed = 20261220L)
        val seededC = HardwareSpoofPresets.generateCustomRandomizedProfile(seed = 99999999L)
        assertEquals(seededA, seededB)
        assertNotEquals(seededA.bootloaderSerial, seededC.bootloaderSerial)
    }

    @Test
    fun `RomManifest roundtrips OTA release catalog cleanly`() {
        val release = RomReleaseEntry(
            version = "16.0.0-mach1",
            codename = "BreakMach",
            artifactName = "concorde-os-16.0.0-mach1-arm64.tar.zst",
            downloadUrl = "https://github.com/taezeem14/concorde-os/releases/download/rom-v16.0.0-mach1/concorde-os-16.0.0-mach1-arm64.tar.zst",
            sizeBytes = 734003200L,
            uncompressedSizeBytes = 2415919104L,
            sha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            changelog = listOf("OxygenOS 16 Flux Themes 2.0", "Pre-rooted concorde-sud 1.0"),
        )
        assertTrue(release.hasValidSha256Format())
        assertEquals("concorde-os-16.0.0-mach1-arm64.tar.zst", release.archiveFileName)
        assertEquals(734003200L, release.compressedSizeBytes)

        val manifest = RomManifest(
            latestVersion = "16.0.0-mach1",
            generatedAt = "2026-12-20T15:00:00Z",
            releases = listOf(release),
        )
        val json = RomManifestCodec.encode(manifest)
        val decoded = RomManifestCodec.decode(json)
        assertEquals(manifest, decoded)
        assertEquals(release, decoded.resolveLatestRelease())
    }
}

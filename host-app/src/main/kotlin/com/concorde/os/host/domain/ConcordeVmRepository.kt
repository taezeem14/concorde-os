package com.concorde.os.host.domain

import android.content.Context
import android.view.Surface
import com.concorde.os.engine.ConcordeNativeBridge
import com.concorde.os.host.data.EncryptedSnapshotEngine
import com.concorde.os.host.data.IdentitySpooferManager
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.OtaRomDownloader
import com.concorde.os.host.data.SnapshotEntity
import com.concorde.os.host.data.TarZstArchiveExtractor
import com.concorde.os.host.data.VmDatabase
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.host.service.ConcordeVmService
import com.concorde.os.protocol.BridgeDirection
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.ConcordeControlMessage.ClipboardSyncPayload
import com.concorde.os.protocol.ConcordeControlMessage.FileDropTransfer
import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantDecision
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantRequest
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.DEFAULT_ROM_MANIFEST_URL
import com.concorde.os.protocol.FluidAlertCategory
import com.concorde.os.protocol.FluidCloudSnapshot
import com.concorde.os.protocol.FluidCloudStateMachine
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.HardwareSpoofProfile
import com.concorde.os.protocol.RomReleaseEntry
import com.concorde.os.protocol.RootVerdict
import com.concorde.os.protocol.TrinityMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified hypervisor orchestration repository consumed by the Host App's OxygenOS 16 UI layer.
 * Coordinates Room persistence, native container runtime ([ConcordeNativeBridge]), OTA ROM downloads,
 * hardened `.tar.zst` extraction, Argon2id+AES-256-GCM snapshots, hardware identity spoofing, and
 * Fluid Cloud live alerts.
 */
class ConcordeVmRepository(
    private val context: Context,
    private val database: VmDatabase,
    private val otaDownloader: OtaRomDownloader = OtaRomDownloader(),
    private val archiveExtractor: TarZstArchiveExtractor = TarZstArchiveExtractor(),
    private val snapshotEngine: EncryptedSnapshotEngine = EncryptedSnapshotEngine(archiveExtractor, otaDownloader),
    private val identitySpoofer: IdentitySpooferManager = IdentitySpooferManager(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fluidCloud = FluidCloudStateMachine()
    private val telemetryParser = Json { ignoreUnknownKeys = true }

    private val vmDao = database.vmInstanceDao()
    private val snapshotDao = database.snapshotDao()

    private val baseDir: File by lazy {
        File(context.filesDir, "concorde").apply { mkdirs() }
    }

    private val _otaState = MutableStateFlow<OtaDownloadState>(OtaDownloadState.Idle)
    val otaState: StateFlow<OtaDownloadState> = _otaState.asStateFlow()

    val fluidCloudState: StateFlow<FluidCloudSnapshot> = fluidCloud.state

    private val _liveTelemetry = MutableStateFlow<Map<String, TrinityTelemetryEvent>>(emptyMap())
    val liveTelemetry: StateFlow<Map<String, TrinityTelemetryEvent>> = _liveTelemetry.asStateFlow()

    val instances: Flow<List<VmInstanceEntity>> = vmDao.observeAll()

    fun observeSnapshots(vmId: String): Flow<List<SnapshotEntity>> = snapshotDao.observeForVm(vmId)

    private val pendingRootPrompts = ConcurrentHashMap<String, String>() // alertId -> vmId
    private val bootTimestampsMs = ConcurrentHashMap<String, Long>()
    private var telemetryJob: Job? = null

    suspend fun ensureDefaultInstance(): VmInstanceEntity = withContext(Dispatchers.IO) {
        val existing = vmDao.getAll().firstOrNull()
        if (existing != null) {
            return@withContext existing
        }
        createInstance(
            name = "ConcordeOS 16 · Primary",
            trinityMode = TrinityMode.PERFORMANCE,
            ramMb = 6144,
            fpsCap = 120,
            preset = HardwareSpoofPresets.ONEPLUS_15,
        )
    }

    suspend fun createInstance(
        name: String,
        trinityMode: TrinityMode = TrinityMode.PERFORMANCE,
        ramMb: Int = 6144,
        fpsCap: Int = 120,
        preset: HardwareSpoofProfile = HardwareSpoofPresets.ONEPLUS_15,
    ): VmInstanceEntity = withContext(Dispatchers.IO) {
        val vmId = "vm-${UUID.randomUUID().toString().take(8)}"
        val entity = VmInstanceEntity(
            id = vmId,
            name = name.trim().ifBlank { "ConcordeOS Instance" },
            romVersion = DEFAULT_ROM_VERSION,
            rootEnabled = true,
            stealthUnmount = false,
            resolutionWidth = 1080,
            resolutionHeight = 2400,
            dpi = 420,
            fpsCap = fpsCap.coerceIn(30, 165),
            allocatedRamMb = ramMb.coerceIn(1024, 32768),
            trinityMode = trinityMode.name,
            spoofProfileJson = identitySpoofer.serializeProfile(preset),
            state = STATE_STOPPED,
        )
        ensureVmDirectories(vmId)
        vmDao.upsert(entity)
        identitySpoofer.applyProfile(vmId, vmDir(vmId), rootfsDir(vmId), preset)
        entity
    }

    suspend fun updateInstance(entity: VmInstanceEntity) = withContext(Dispatchers.IO) {
        vmDao.update(entity)
    }

    suspend fun applySpoofProfile(vmId: String, profile: HardwareSpoofProfile) = withContext(Dispatchers.IO) {
        val existing = vmDao.getById(vmId) ?: return@withContext
        val updated = existing.copy(spoofProfileJson = identitySpoofer.serializeProfile(profile))
        vmDao.update(updated)
        identitySpoofer.applyProfile(vmId, vmDir(vmId), rootfsDir(vmId), profile)
    }

    suspend fun bootInstance(vmId: String) = withContext(Dispatchers.IO) {
        val vm = vmDao.getById(vmId) ?: return@withContext
        vmDao.updateState(vmId, STATE_BOOTING)
        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = vmStatusAlertId(vmId),
                category = FluidAlertCategory.VM_STATUS,
                title = vm.name,
                subtitle = "Initializing container runtime…",
                accentHex = "#EB0028",
                progress = 0.25f,
                active = true,
            ),
        )

        val vmRoot = ensureVmDirectories(vmId)
        val rootfs = rootfsDir(vmId)
        val socketDir = File(vmRoot, "run").apply { mkdirs() }
        val nativeLibDir = context.applicationInfo?.nativeLibraryDir.orEmpty()

        val initCode = ConcordeNativeBridge.initContainer(
            vmId = vmId,
            rootfsDir = rootfs.absolutePath,
            nativeLibDir = nativeLibDir,
            socketDir = socketDir.absolutePath,
            ramLimitMb = vm.allocatedRamMb,
        )

        if (initCode != ConcordeNativeBridge.STATUS_OK &&
            initCode != ConcordeNativeBridge.STATUS_ALREADY_RUNNING
        ) {
            vmDao.updateState(vmId, STATE_ERROR)
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = vmStatusAlertId(vmId),
                    category = FluidAlertCategory.VM_STATUS,
                    title = vm.name,
                    subtitle = "Init failed (code $initCode)",
                    accentHex = "#EB0028",
                    active = true,
                ),
            )
            return@withContext
        }

        val profile = identitySpoofer.parseProfile(vm.spoofProfileJson)
        identitySpoofer.applyProfile(vmId, vmRoot, rootfs, profile)

        val envVars = arrayOf(
            "CONCORDE_VM_ID=$vmId",
            "CONCORDE_TRINITY_MODE=${vm.trinityMode}",
            "CONCORDE_ROOT_ENABLED=${if (vm.rootEnabled) "1" else "0"}",
            "CONCORDE_STEALTH_UNMOUNT=${if (vm.stealthUnmount) "1" else "0"}",
            "CONCORDE_FPS_CAP=${vm.fpsCap}",
        )
        val startCode = ConcordeNativeBridge.startGuest(vmId, "/init.concorde.rc", envVars)
        if (startCode != ConcordeNativeBridge.STATUS_OK &&
            startCode != ConcordeNativeBridge.STATUS_ALREADY_RUNNING
        ) {
            vmDao.updateState(vmId, STATE_ERROR)
            return@withContext
        }

        bootTimestampsMs[vmId] = System.currentTimeMillis()
        vmDao.updateState(vmId, STATE_RUNNING)

        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = vmStatusAlertId(vmId),
                category = FluidAlertCategory.VM_STATUS,
                title = vm.name,
                subtitle = "Active · ${vm.trinityMode} · ${vm.fpsCap} Hz",
                accentHex = "#00C853",
                active = true,
                actions = listOf("STOP"),
            ),
        )

        runCatching {
            ConcordeVmService.start(context, vmId, vm.name, vm.trinityMode)
        }
        startTelemetryLoopIfNeeded()
    }

    suspend fun stopInstance(vmId: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        val vm = vmDao.getById(vmId)
        ConcordeNativeBridge.stopGuest(vmId, force)

        val startMs = bootTimestampsMs.remove(vmId)
        val addedSeconds = if (startMs != null) {
            ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        val totalUptime = (vm?.uptimeSeconds ?: 0L) + addedSeconds
        vmDao.updateStateAndUptime(vmId, STATE_STOPPED, totalUptime)

        fluidCloud.dismiss(vmStatusAlertId(vmId))
        _liveTelemetry.update { current -> current - vmId }

        val anyStillRunning = vmDao.getAll().any { it.state == STATE_RUNNING }
        if (!anyStillRunning) {
            telemetryJob?.cancel()
            telemetryJob = null
            runCatching { ConcordeVmService.stop(context) }
        }
    }

    suspend fun setRootEnabled(
        vmId: String,
        enabled: Boolean,
        stealthUnmount: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val vm = vmDao.getById(vmId) ?: return@withContext
        val updated = vm.copy(
            rootEnabled = enabled,
            stealthUnmount = stealthUnmount,
        )
        vmDao.update(updated)

        val rootConf = File(ensureVmDirectories(vmId), "overlays/root.conf")
        rootConf.parentFile?.mkdirs()
        rootConf.writeText(
            "root_enabled=$enabled\nstealth_unmount=$stealthUnmount\n",
        )

        val policyMsg = RootGrantDecision(
            requestId = "policy-$vmId",
            verdict = if (enabled) RootVerdict.ALLOW_ALWAYS else RootVerdict.DENY,
            rememberPolicy = true,
            stealthUnmount = stealthUnmount,
        )
        dispatchControlMessage(vmId, policyMsg)
    }

    suspend fun triggerSimulatedRootPrompt(
        vmId: String,
        packageName: String = "com.concorde.os.terminal",
        command: String = "su -c id",
    ) = withContext(Dispatchers.IO) {
        val alertId = "root-${UUID.randomUUID().toString().take(8)}"
        pendingRootPrompts[alertId] = vmId

        dispatchControlMessage(
            vmId = vmId,
            message = RootGrantRequest(
                requestId = alertId,
                uid = 10248,
                pid = 4312,
                packageName = packageName,
                command = command,
                timestampMs = System.currentTimeMillis(),
            ),
        )

        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = alertId,
                category = FluidAlertCategory.ROOT_PROMPT,
                title = "Superuser Request",
                subtitle = "$packageName · $command",
                accentHex = "#EB0028",
                active = true,
                actions = listOf("ALLOW_ONCE", "ALLOW_ALWAYS", "DENY"),
            ),
        )
    }

    suspend fun respondToRootPrompt(alertId: String, verdict: RootVerdict) = withContext(Dispatchers.IO) {
        val vmId = pendingRootPrompts.remove(alertId)
            ?: vmDao.getAll().firstOrNull()?.id
            ?: return@withContext
        val vm = vmDao.getById(vmId)
        dispatchControlMessage(
            vmId = vmId,
            message = RootGrantDecision(
                requestId = alertId,
                verdict = verdict,
                rememberPolicy = verdict != RootVerdict.ALLOW_ONCE,
                stealthUnmount = vm?.stealthUnmount ?: false,
            ),
        )
        fluidCloud.dismiss(alertId)
    }

    suspend fun createSnapshot(
        vmId: String,
        label: String,
        passphrase: CharArray? = null,
    ): SnapshotEntity = withContext(Dispatchers.IO) {
        val vm = vmDao.getById(vmId) ?: throw IllegalArgumentException("VM not found: $vmId")
        val snapshotId = "snap-${UUID.randomUUID().toString().take(8)}"
        val encrypted = passphrase != null && passphrase.isNotEmpty()
        val ext = if (encrypted) "tar.zst.enc" else "tar.zst"
        val archiveFile = File(snapshotsDir(vmId), "$snapshotId.$ext")

        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = "snap-op-$vmId",
                category = FluidAlertCategory.VM_STATUS,
                title = "Creating Snapshot",
                subtitle = label.ifBlank { snapshotId },
                accentHex = "#EB0028",
                progress = 0.4f,
                active = true,
            ),
        )

        val rootfs = rootfsDir(vmId).apply { mkdirs() }
        val artifact = try {
            snapshotEngine.createSnapshot(
                sourceRootfsDir = rootfs,
                destinationArchive = archiveFile,
                passphrase = passphrase,
            )
        } finally {
            fluidCloud.dismiss("snap-op-$vmId")
        }

        val entity = SnapshotEntity(
            snapshotId = snapshotId,
            vmId = vm.id,
            label = label.trim().ifBlank { "Snapshot $snapshotId" },
            archivePath = artifact.archiveFile.absolutePath,
            sizeBytes = artifact.sizeBytes,
            sha256 = artifact.sha256,
            encrypted = artifact.encrypted,
        )
        snapshotDao.upsert(entity)
        entity
    }

    suspend fun restoreSnapshot(
        snapshotId: String,
        passphrase: CharArray? = null,
    ) = withContext(Dispatchers.IO) {
        val snapshot = snapshotDao.getById(snapshotId)
            ?: throw IllegalArgumentException("Snapshot not found: $snapshotId")
        val vm = vmDao.getById(snapshot.vmId)
            ?: throw IllegalArgumentException("VM not found for snapshot: ${snapshot.vmId}")

        if (vm.state == STATE_RUNNING) {
            stopInstance(vm.id, force = false)
        }

        snapshotEngine.restoreSnapshot(
            snapshotArchive = File(snapshot.archivePath),
            targetRootfsDir = rootfsDir(vm.id),
            passphrase = passphrase,
            expectedSha256 = snapshot.sha256,
        )

        val profile = identitySpoofer.parseProfile(vm.spoofProfileJson)
        identitySpoofer.applyProfile(vm.id, vmDir(vm.id), rootfsDir(vm.id), profile)
    }

    suspend fun refreshOtaManifest(
        manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    ) = withContext(Dispatchers.IO) {
        _otaState.value = OtaDownloadState.CheckingManifest(manifestUrl)
        try {
            val manifest = otaDownloader.fetchManifest(manifestUrl)
            _otaState.value = OtaDownloadState.ManifestReady(manifest)
        } catch (t: Throwable) {
            _otaState.value = OtaDownloadState.Error(t.message ?: "Failed to check OTA manifest")
        }
    }

    suspend fun startOtaDownloadAndInstall(release: RomReleaseEntry) = withContext(Dispatchers.IO) {
        val alertId = "ota-${release.version}"
        val archiveName = release.artifactName.ifBlank { "concorde-os-${release.version}-arm64.tar.zst" }
        val archiveFile = File(otaDir(), archiveName)
        val installRootfs = File(romsDir(), "${release.version}/rootfs")

        try {
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = alertId,
                    category = FluidAlertCategory.OTA_DOWNLOAD,
                    title = "ConcordeOS ${release.version}",
                    subtitle = "Starting download…",
                    accentHex = "#EB0028",
                    progress = 0f,
                    active = true,
                ),
            )

            val sha256 = otaDownloader.downloadRelease(
                release = release,
                targetFile = archiveFile,
                onProgress = { read, total, resumedFrom ->
                    _otaState.value = OtaDownloadState.Downloading(
                        version = release.version,
                        bytesRead = read,
                        totalBytes = total,
                        resumedFromOffset = resumedFrom,
                    )
                    val frac = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    fluidCloud.upsert(
                        FluidCloudEvent(
                            alertId = alertId,
                            category = FluidAlertCategory.OTA_DOWNLOAD,
                            title = "ConcordeOS ${release.version}",
                            subtitle = if (resumedFrom > 0L) "Resuming OTA download…" else "Downloading ROM package…",
                            accentHex = "#EB0028",
                            progress = frac,
                            active = true,
                        ),
                    )
                },
            )

            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = release.version,
                stage = "Verifying SHA-256 & extracting rootfs",
                progress = 0.2f,
            )
            archiveExtractor.extract(
                archiveFile = archiveFile,
                destinationDir = installRootfs,
                onProgress = { _, entries ->
                    val approx = (0.2f + (entries.coerceAtMost(400) / 500f)).coerceIn(0.2f, 0.98f)
                    _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                        version = release.version,
                        stage = "Extracting rootfs ($entries entries)",
                        progress = approx,
                    )
                },
            )

            _otaState.value = OtaDownloadState.Installed(
                version = release.version,
                rootfsPath = installRootfs.absolutePath,
                sha256 = sha256,
            )
            fluidCloud.dismiss(alertId)
        } catch (t: Throwable) {
            fluidCloud.dismiss(alertId)
            _otaState.value = OtaDownloadState.Error(t.message ?: "OTA install failed")
        }
    }

    suspend fun sideloadLocalArchive(
        displayName: String,
        inputStreamProvider: () -> InputStream,
    ) = withContext(Dispatchers.IO) {
        val safeBase = displayName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "sideload.tar.zst" }
        val versionTag = "sideload-${System.currentTimeMillis()}"
        val tempArchive = File(otaDir(), "$versionTag-$safeBase")
        val targetRootfs = File(romsDir(), "$versionTag/rootfs")

        try {
            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = versionTag,
                stage = "Staging local ROM archive",
                progress = 0.1f,
            )
            inputStreamProvider().use { input ->
                FileOutputStream(tempArchive).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.fd.sync()
                }
            }
            val sha256 = otaDownloader.computeSha256(tempArchive)
            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = versionTag,
                stage = "Extracting verified rootfs",
                progress = 0.45f,
            )
            archiveExtractor.extract(tempArchive, targetRootfs)
            _otaState.value = OtaDownloadState.Installed(
                version = versionTag,
                rootfsPath = targetRootfs.absolutePath,
                sha256 = sha256,
            )
        } catch (t: Throwable) {
            tempArchive.delete()
            _otaState.value = OtaDownloadState.Error(t.message ?: "Local sideload failed")
        }
    }

    suspend fun syncClipboardToGuest(vmId: String, text: String) = withContext(Dispatchers.IO) {
        dispatchControlMessage(
            vmId = vmId,
            message = ClipboardSyncPayload(
                direction = BridgeDirection.HOST_TO_GUEST,
                mimeType = "text/plain",
                textContent = text,
                timestampMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun dropFileToGuestShare(
        vmId: String,
        fileName: String,
        bytes: ByteArray,
    ): FileDropTransfer = withContext(Dispatchers.IO) {
        val safeName = fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .trim()
            .ifBlank { "drop-${System.currentTimeMillis()}.bin" }

        val shareDir = File(rootfsDir(vmId), "sdcard/ConcordeShare").apply { mkdirs() }
        val destination = File(shareDir, safeName)
        FileOutputStream(destination).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }

        val sha256 = otaDownloader.computeSha256(bytes)
        val transfer = FileDropTransfer(
            transferId = "drop-${UUID.randomUUID().toString().take(8)}",
            direction = BridgeDirection.HOST_TO_GUEST,
            fileName = safeName,
            guestTargetPath = "/sdcard/ConcordeShare/$safeName",
            sizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            bytesTransferred = bytes.size.toLong(),
            completed = true,
        )
        dispatchControlMessage(vmId, transfer)

        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = transfer.transferId,
                category = FluidAlertCategory.FILE_DROP,
                title = "File Dropped",
                subtitle = "$safeName (${bytes.size} B) -> Guest Share",
                accentHex = "#00C853",
                progress = 1f,
                active = true,
                actions = listOf("DISMISS"),
            ),
        )
        transfer
    }

    fun attachGuestSurface(vmId: String, surface: Surface, width: Int, height: Int, dpi: Int) {
        ConcordeNativeBridge.attachSurface(vmId, surface, width, height, dpi)
    }

    fun detachGuestSurface(vmId: String) {
        ConcordeNativeBridge.detachSurface(vmId)
    }

    fun forwardTouch(
        vmId: String,
        action: Int,
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        eventTimeNs: Long,
    ) {
        ConcordeNativeBridge.dispatchTouchEvent(vmId, action, pointerId, x, y, pressure, eventTimeNs)
    }

    fun forwardKey(
        vmId: String,
        action: Int,
        keyCode: Int,
        metaState: Int,
        eventTimeNs: Long,
    ) {
        ConcordeNativeBridge.dispatchKeyEvent(vmId, action, keyCode, metaState, eventTimeNs)
    }

    fun toggleFluidCloudExpanded() {
        fluidCloud.toggleExpand()
    }

    fun dismissFluidCloudAlert(alertId: String) {
        fluidCloud.dismiss(alertId)
    }

    fun phantomKillerAdbCommands(): List<String> = listOf(
        """adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"""",
        """adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"""",
        """adb shell "settings put global settings_enable_monitor_phantom_procs false"""",
    )

    private fun startTelemetryLoopIfNeeded() {
        if (telemetryJob?.isActive == true) return
        telemetryJob = scope.launch {
            while (isActive) {
                val runningVms = vmDao.getAll().filter { it.state == STATE_RUNNING }
                if (runningVms.isEmpty()) {
                    break
                }
                val updatedMap = HashMap<String, TrinityTelemetryEvent>(runningVms.size)
                for (vm in runningVms) {
                    val mode = runCatching { TrinityMode.valueOf(vm.trinityMode) }
                        .getOrDefault(TrinityMode.PERFORMANCE)
                    val raw = ConcordeNativeBridge.getTrinityMetricsJson(vm.id)
                    updatedMap[vm.id] = parseTelemetryJson(vm, mode, raw)
                }
                _liveTelemetry.value = updatedMap
                delay(TELEMETRY_POLL_MS)
            }
        }
    }

    private fun parseTelemetryJson(
        vm: VmInstanceEntity,
        mode: TrinityMode,
        rawJson: String,
    ): TrinityTelemetryEvent = runCatching {
        val obj = telemetryParser.parseToJsonElement(rawJson).jsonObject
        val cpu = obj["cpuPercent"]?.jsonPrimitive?.floatOrNull ?: 0f
        val usedRam = obj["usedRamMb"]?.jsonPrimitive?.intOrNull ?: 0
        val allocRam = obj["allocatedRamMb"]?.jsonPrimitive?.intOrNull ?: vm.allocatedRamMb
        val fps = obj["fps"]?.jsonPrimitive?.floatOrNull?.toInt() ?: vm.fpsCap
        val frameTime = obj["frameTimeMs"]?.jsonPrimitive?.floatOrNull ?: 0f
        val thermal = obj["thermalCelsius"]?.jsonPrimitive?.floatOrNull ?: 36.0f
        TrinityTelemetryEvent(
            vmId = vm.id,
            cpuPercent = cpu,
            allocatedRamMb = allocRam,
            usedRamMb = usedRam,
            virtualRamMb = 4096,
            fps = fps,
            frameTimeMs = frameTime,
            mode = mode,
            thermalCelsius = thermal,
        )
    }.getOrElse {
        TrinityTelemetryEvent(
            vmId = vm.id,
            cpuPercent = 0f,
            allocatedRamMb = vm.allocatedRamMb,
            usedRamMb = 0,
            virtualRamMb = 4096,
            fps = 0,
            frameTimeMs = 0f,
            mode = mode,
            thermalCelsius = 36.0f,
        )
    }

    private fun dispatchControlMessage(vmId: String, message: ConcordeControlMessage): String {
        val envelopeJson = ConcordeJson.encodeEnvelope(ConcordeJson.wrapEnvelope(message))
        return ConcordeNativeBridge.sendControlMessage(vmId, envelopeJson)
    }

    private fun ensureVmDirectories(vmId: String): File {
        val root = vmDir(vmId).apply { mkdirs() }
        File(root, "overlays").mkdirs()
        File(root, "run").mkdirs()
        val guest = rootfsDir(vmId).apply { mkdirs() }
        File(guest, "system/etc").mkdirs()
        File(guest, "sdcard/ConcordeShare").mkdirs()
        snapshotsDir(vmId).mkdirs()
        return root
    }

    private fun vmDir(vmId: String): File = File(baseDir, "vms/$vmId")

    private fun rootfsDir(vmId: String): File = File(vmDir(vmId), "rootfs")

    private fun snapshotsDir(vmId: String): File = File(baseDir, "snapshots/$vmId")

    private fun otaDir(): File = File(baseDir, "ota").apply { mkdirs() }

    private fun romsDir(): File = File(baseDir, "roms").apply { mkdirs() }

    private fun vmStatusAlertId(vmId: String): String = "vm-status-$vmId"

    companion object {
        const val DEFAULT_ROM_VERSION: String = "16.0.0-mach1"
        const val STATE_STOPPED: String = "STOPPED"
        const val STATE_BOOTING: String = "BOOTING"
        const val STATE_RUNNING: String = "RUNNING"
        const val STATE_ERROR: String = "ERROR"
        private const val TELEMETRY_POLL_MS: Long = 1000L
    }
}

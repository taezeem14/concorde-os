package com.concorde.os.host.domain

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import com.concorde.os.engine.ConcordeNativeBridge
import com.concorde.os.engine.WayondroidNativeBridge
import com.concorde.os.host.data.CuratedGuestApp
import com.concorde.os.host.data.EncryptedSnapshotEngine
import com.concorde.os.host.data.GuestAppInstallState
import com.concorde.os.host.data.GuestAppInstaller
import com.concorde.os.host.data.IdentitySpooferManager
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.OtaRomDownloader
import com.concorde.os.host.data.SnapshotEntity
import com.concorde.os.host.data.TarZstArchiveExtractor
import com.concorde.os.host.data.UniversalRomImporter
import com.concorde.os.host.data.VmDatabase
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.host.data.WaydroidImageVariant
import com.concorde.os.host.data.WaydroidInstallState
import com.concorde.os.host.data.WaydroidRomInstaller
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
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
    private val waydroidInstaller: WaydroidRomInstaller = WaydroidRomInstaller(),
    private val universalImporter: UniversalRomImporter = UniversalRomImporter(waydroidInstaller, archiveExtractor),
    private val guestAppInstaller: GuestAppInstaller = GuestAppInstaller(),
    private val wayondroidClient: WayondroidEngineClient = WayondroidEngineClient(
        nativeLibDirProvider = { context.applicationInfo?.nativeLibraryDir.orEmpty() },
        instancesBaseDirProvider = { File(context.filesDir, "concorde/vms") },
    ),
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

    private val _waydroidState = MutableStateFlow<WaydroidInstallState>(WaydroidInstallState.Idle)
    val waydroidState: StateFlow<WaydroidInstallState> = _waydroidState.asStateFlow()

    private val _guestAppState = MutableStateFlow<GuestAppInstallState>(GuestAppInstallState.Idle)
    val guestAppState: StateFlow<GuestAppInstallState> = _guestAppState.asStateFlow()

    val guestAppCatalog: List<CuratedGuestApp>
        get() = guestAppInstaller.catalog

    private val _enginePackaged = MutableStateFlow(false)
    val enginePackaged: StateFlow<Boolean> = _enginePackaged.asStateFlow()

    private val _gpuPackaged = MutableStateFlow(false)
    val gpuPackaged: StateFlow<Boolean> = _gpuPackaged.asStateFlow()

    private val _wayondroidVmIds = MutableStateFlow<Set<String>>(emptySet())
    val wayondroidVmIds: StateFlow<Set<String>> = _wayondroidVmIds.asStateFlow()

    private val _gpuEnabledByVm = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val gpuEnabledByVm: StateFlow<Map<String, Boolean>> = _gpuEnabledByVm.asStateFlow()

    val fluidCloudState: StateFlow<FluidCloudSnapshot> = fluidCloud.state

    private val _liveTelemetry = MutableStateFlow<Map<String, TrinityTelemetryEvent>>(emptyMap())
    val liveTelemetry: StateFlow<Map<String, TrinityTelemetryEvent>> = _liveTelemetry.asStateFlow()

    val instances: Flow<List<VmInstanceEntity>> = vmDao.observeAll()

    fun observeSnapshots(vmId: String): Flow<List<SnapshotEntity>> = snapshotDao.observeForVm(vmId)

    private val pendingRootPrompts = ConcurrentHashMap<String, String>() // alertId -> vmId
    private val bootTimestampsMs = ConcurrentHashMap<String, Long>()
    private val vmMutexes = ConcurrentHashMap<String, Mutex>()
    private val activeWayondroidVms = ConcurrentHashMap.newKeySet<String>()
    private val wayondroidDisplayHandles = ConcurrentHashMap<String, Long>()
    private val wayondroidLastFrames = ConcurrentHashMap<String, Pair<Long, Long>>() // vmId -> (framesDrawn, timestampMs)
    private val defaultInstanceMutex = Mutex()
    private val reconcileMutex = Mutex()
    private val telemetryLock = Any()

    @Volatile
    private var reconciled = false

    @Volatile
    private var activeOtaJob: Job? = null

    @Volatile
    private var activeWaydroidJob: Job? = null

    @Volatile
    private var activeOtaRelease: RomReleaseEntry? = null

    private var telemetryJob: Job? = null

    init {
        scope.launch {
            _enginePackaged.value = wayondroidClient.isBinaryPackaged()
            _gpuPackaged.value = wayondroidClient.isGpuPackaged()
            runCatching { ensureReconciled() }
            runCatching { refreshVmMetadataCache() }
        }
        scope.launch {
            wayondroidClient.events.collect { event ->
                handleWayondroidEvent(event)
            }
        }
    }

    fun isWayondroidVm(vm: VmInstanceEntity): Boolean =
        _wayondroidVmIds.value.contains(vm.id) || File(vmDir(vm.id), "system.img").isFile

    fun isWayondroidEnginePackaged(): Boolean = _enginePackaged.value || wayondroidClient.isBinaryPackaged()

    fun isWayondroidGpuPackaged(): Boolean = _gpuPackaged.value || wayondroidClient.isGpuPackaged()

    fun isGpuHostSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun isWayondroidHostApi28Warning(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    private fun defaultGpuEnabled(): Boolean = isGpuHostSupported() && isWayondroidGpuPackaged()

    fun isVmGpuEnabled(vmId: String): Boolean {
        _gpuEnabledByVm.value[vmId]?.let { return it }
        val conf = File(vmDir(vmId), "gpu.conf")
        if (!conf.isFile) return defaultGpuEnabled()
        val raw = runCatching { conf.readText(StandardCharsets.UTF_8) }.getOrNull().orEmpty()
        return raw.lineSequence()
            .firstOrNull { it.startsWith("gpu_enabled=") }
            ?.substringAfter('=')
            ?.trim()
            ?.equals("true", ignoreCase = true)
            ?: defaultGpuEnabled()
    }

    suspend fun setVmGpuEnabled(vmId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val effective = enabled && isGpuHostSupported()
        val conf = File(ensureVmDirectories(vmId), "gpu.conf")
        writeTextAtomically(conf, "gpu_enabled=$effective\n")
        _gpuEnabledByVm.update { it + (vmId to effective) }
    }

    private suspend fun refreshVmMetadataCache() {
        val all = vmDao.getAll()
        val wayIds = LinkedHashSet<String>()
        val gpuMap = LinkedHashMap<String, Boolean>()
        for (vm in all) {
            val dir = vmDir(vm.id)
            if (File(dir, "system.img").isFile) {
                wayIds.add(vm.id)
            }
            gpuMap[vm.id] = isVmGpuEnabled(vm.id)
        }
        _wayondroidVmIds.value = wayIds
        _gpuEnabledByVm.value = gpuMap
    }

    fun wayondroidVinefbPath(vmId: String): String =
        File(vmDir(vmId), "shared/vinefb").absolutePath

    private fun vmMutex(vmId: String): Mutex = vmMutexes.computeIfAbsent(vmId) { Mutex() }

    private suspend fun ensureReconciled() {
        if (reconciled) return
        reconcileMutex.withLock {
            if (!reconciled) {
                vmDao.reconcileStaleActiveStates(
                    bootingState = STATE_BOOTING,
                    runningState = STATE_RUNNING,
                    stoppedState = STATE_STOPPED,
                )
                reconciled = true
            }
        }
    }

    suspend fun hasActiveInstances(): Boolean = withContext(Dispatchers.IO) {
        ensureReconciled()
        vmDao.getAll().any { it.state == STATE_RUNNING || it.state == STATE_BOOTING }
    }

    suspend fun ensureDefaultInstance(): VmInstanceEntity = withContext(Dispatchers.IO) {
        ensureReconciled()
        defaultInstanceMutex.withLock {
            val existing = vmDao.getAll().firstOrNull()
            if (existing != null) {
                return@withLock existing
            }
            createInstance(
                name = "ConcordeOS 16 · Primary",
                trinityMode = TrinityMode.PERFORMANCE,
                ramMb = 6144,
                fpsCap = 120,
                preset = HardwareSpoofPresets.ONEPLUS_15,
            )
        }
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

    suspend fun updateDisplayConfig(
        vmId: String,
        width: Int,
        height: Int,
        dpi: Int,
        fpsCap: Int,
    ) = withContext(Dispatchers.IO) {
        vmDao.updateDisplayConfig(
            vmId = vmId,
            resolutionWidth = width.coerceAtLeast(320),
            resolutionHeight = height.coerceAtLeast(480),
            dpi = dpi.coerceIn(120, 640),
            fpsCap = fpsCap.coerceIn(30, 165),
        )
    }

    suspend fun updateAllocatedRam(vmId: String, ramMb: Int) = withContext(Dispatchers.IO) {
        vmDao.updateRam(vmId = vmId, allocatedRamMb = ramMb.coerceIn(1024, 32768))
    }

    suspend fun updateTrinityMode(vmId: String, mode: TrinityMode) = withContext(Dispatchers.IO) {
        vmDao.updateTrinityMode(vmId = vmId, trinityMode = mode.name)
    }

    suspend fun applySpoofProfile(vmId: String, profile: HardwareSpoofProfile) = withContext(Dispatchers.IO) {
        val existing = vmDao.getById(vmId) ?: return@withContext
        val serialized = identitySpoofer.serializeProfile(profile)
        vmDao.updateSpoofProfile(vmId, serialized)
        identitySpoofer.applyProfile(vmId, vmDir(vmId), effectiveRootfsDir(existing), profile)
    }

    suspend fun bootInstance(vmId: String): Result<Unit> = withContext(Dispatchers.IO) {
        ensureReconciled()
        vmMutex(vmId).withLock {
            val vm = vmDao.getById(vmId)
                ?: return@withLock Result.failure(IllegalArgumentException("VM not found: $vmId"))

            try {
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
                if (isWayondroidVm(vm)) {
                    return@withLock bootWayondroidInstanceLocked(vm, vmRoot)
                }

                val rootfs = effectiveRootfsDir(vm).apply { mkdirs() }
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
                    val errorMsg = if (initCode == ConcordeNativeBridge.STATUS_ROOTFS_INVALID) {
                        "No valid ROM rootfs found. Download or sideload a ConcordeOS ROM in ROM Hub first."
                    } else {
                        "Container initialization failed (code $initCode)"
                    }
                    vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
                    fluidCloud.upsert(
                        FluidCloudEvent(
                            alertId = vmStatusAlertId(vmId),
                            category = FluidAlertCategory.VM_STATUS,
                            title = vm.name,
                            subtitle = errorMsg,
                            accentHex = "#EB0028",
                            active = true,
                        ),
                    )
                    return@withLock Result.failure(IllegalStateException(errorMsg))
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
                    val errorMsg = "Guest start failed (code $startCode)"
                    vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
                    fluidCloud.upsert(
                        FluidCloudEvent(
                            alertId = vmStatusAlertId(vmId),
                            category = FluidAlertCategory.VM_STATUS,
                            title = vm.name,
                            subtitle = errorMsg,
                            accentHex = "#EB0028",
                            active = true,
                        ),
                    )
                    return@withLock Result.failure(IllegalStateException(errorMsg))
                }

                val nowMs = System.currentTimeMillis()
                bootTimestampsMs[vmId] = nowMs
                vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_RUNNING, vm.uptimeSeconds, nowMs)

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
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (oom: OutOfMemoryError) {
                throw oom
            } catch (e: Exception) {
                vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
                fluidCloud.upsert(
                    FluidCloudEvent(
                        alertId = vmStatusAlertId(vmId),
                        category = FluidAlertCategory.VM_STATUS,
                        title = vm.name,
                        subtitle = e.message ?: "Boot failed",
                        accentHex = "#EB0028",
                        active = true,
                    ),
                )
                Result.failure(e)
            }
        }
    }

    suspend fun stopInstance(vmId: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        ensureReconciled()
        vmMutex(vmId).withLock {
            stopInstanceLocked(vmId, force)
        }
    }

    private suspend fun bootWayondroidInstanceLocked(
        vm: VmInstanceEntity,
        vmRoot: File,
    ): Result<Unit> {
        val vmId = vm.id
        if (!wayondroidClient.isBinaryPackaged()) {
            val errorMsg = "Wayondroid native engine binaries are not packaged in this build."
            vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = vmStatusAlertId(vmId),
                    category = FluidAlertCategory.VM_STATUS,
                    title = vm.name,
                    subtitle = errorMsg,
                    accentHex = "#EB0028",
                    active = true,
                ),
            )
            return Result.failure(IllegalStateException(errorMsg))
        }

        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = vmStatusAlertId(vmId),
                category = FluidAlertCategory.VM_STATUS,
                title = vm.name,
                subtitle = "Starting Wayondroid (tawcroot + binderd)…",
                accentHex = "#EB0028",
                progress = 0.25f,
                active = true,
            ),
        )

        val connectResult = wayondroidClient.ensureConnected()
        if (connectResult.isFailure) {
            val err = connectResult.exceptionOrNull()?.message ?: "Failed to start Wayondroid helper"
            vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = vmStatusAlertId(vmId),
                    category = FluidAlertCategory.VM_STATUS,
                    title = vm.name,
                    subtitle = err,
                    accentHex = "#EB0028",
                    active = true,
                ),
            )
            return Result.failure(connectResult.exceptionOrNull() ?: IllegalStateException(err))
        }

        val ramBudget = vm.allocatedRamMb.coerceIn(512, 16384)
        val refreshHz = vm.fpsCap.coerceIn(30, 120)
        val useGpu = isVmGpuEnabled(vmId) && isWayondroidGpuPackaged() && isGpuHostSupported()
        val startReply = wayondroidClient.request(
            "start",
            vmId,
            vmRoot.absolutePath,
            "width=${vm.resolutionWidth}",
            "height=${vm.resolutionHeight}",
            "dpi=${vm.dpi}",
            "refresh=$refreshHz",
            "ram_mb=$ramBudget",
            "graphics=${if (useGpu) "gfxstream" else "software"}",
            timeoutMs = 45_000L,
        )
        if (!startReply.ok) {
            val err = startReply.payload.ifBlank { "Wayondroid start failed" }
            vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_ERROR, vm.uptimeSeconds, 0L)
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = vmStatusAlertId(vmId),
                    category = FluidAlertCategory.VM_STATUS,
                    title = vm.name,
                    subtitle = err,
                    accentHex = "#EB0028",
                    active = true,
                ),
            )
            return Result.failure(IllegalStateException(err))
        }

        activeWayondroidVms.add(vmId)
        val nowMs = System.currentTimeMillis()
        bootTimestampsMs[vmId] = nowMs
        // rootless_server.cpp boots asynchronously and emits state=running or state=error via tick().
        vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_BOOTING, vm.uptimeSeconds, nowMs)
        fluidCloud.upsert(
            FluidCloudEvent(
                alertId = vmStatusAlertId(vmId),
                category = FluidAlertCategory.VM_STATUS,
                title = vm.name,
                subtitle = "Booting Android 13 (first boot extracts & optimizes)…",
                accentHex = "#1A73E8",
                progress = 0.55f,
                active = true,
                actions = listOf("STOP"),
            ),
        )
        runCatching {
            ConcordeVmService.start(context, vmId, vm.name, vm.trinityMode)
        }
        startTelemetryLoopIfNeeded()
        return Result.success(Unit)
    }

    private suspend fun handleWayondroidEvent(event: WayondroidEvent) {
        when (event.name) {
            "state" -> {
                val vmId = event.fields.getOrNull(0) ?: return
                val stateName = event.fields.getOrNull(1)?.lowercase(Locale.US) ?: return
                val errorText = event.fields.getOrNull(2).orEmpty()
                val vm = vmDao.getById(vmId) ?: return
                when (stateName) {
                    "booting" -> {
                        activeWayondroidVms.add(vmId)
                        vmDao.updateState(vmId, STATE_BOOTING)
                        fluidCloud.upsert(
                            FluidCloudEvent(
                                alertId = vmStatusAlertId(vmId),
                                category = FluidAlertCategory.VM_STATUS,
                                title = vm.name,
                                subtitle = "Booting Android 13…",
                                accentHex = "#1A73E8",
                                progress = 0.65f,
                                active = true,
                                actions = listOf("STOP"),
                            ),
                        )
                    }
                    "running" -> {
                        activeWayondroidVms.add(vmId)
                        val startMs = bootTimestampsMs.computeIfAbsent(vmId) { System.currentTimeMillis() }
                        vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_RUNNING, vm.uptimeSeconds, startMs)
                        fluidCloud.upsert(
                            FluidCloudEvent(
                                alertId = vmStatusAlertId(vmId),
                                category = FluidAlertCategory.VM_STATUS,
                                title = vm.name,
                                subtitle = "Android 13 Running · ${vm.fpsCap.coerceIn(30, 120)} Hz",
                                accentHex = "#00C853",
                                active = true,
                                actions = listOf("STOP"),
                            ),
                        )
                        startTelemetryLoopIfNeeded()
                    }
                    "error" -> {
                        activeWayondroidVms.remove(vmId)
                        closeWayondroidDisplay(vmId)
                        val reason = errorText.ifBlank { "Wayondroid guest exited with error" }
                        Log.e("WayondroidEngine", "VM $vmId stopped with error: $reason")
                        handleNativeExit(vm, STATE_ERROR, reason)
                        scope.launch {
                            runCatching {
                                val diag = fetchWayondroidDiagnostics(vmId)
                                diag.lineSequence().take(120).forEach { line ->
                                    Log.e("WayondroidEngine", "[diag:$vmId] $line")
                                }
                            }
                        }
                        stopServiceIfIdle()
                    }
                    "stopped" -> {
                        activeWayondroidVms.remove(vmId)
                        closeWayondroidDisplay(vmId)
                        handleNativeExit(vm, STATE_STOPPED, null)
                        stopServiceIfIdle()
                    }
                }
            }
            "helper_exit" -> {
                val reason = event.fields.getOrNull(0)?.ifBlank { null } ?: "Wayondroid helper exited"
                val activeIds = activeWayondroidVms.toList()
                activeWayondroidVms.clear()
                for (vmId in activeIds) {
                    closeWayondroidDisplay(vmId)
                    val vm = vmDao.getById(vmId)
                    if (vm != null && (vm.state == STATE_BOOTING || vm.state == STATE_RUNNING)) {
                        handleNativeExit(vm, STATE_ERROR, reason)
                    }
                }
                if (activeIds.isNotEmpty()) {
                    stopServiceIfIdle()
                }
            }
        }
    }

    private suspend fun stopServiceIfIdle() {
        val anyStillActive = vmDao.getAll().any { it.state == STATE_RUNNING || it.state == STATE_BOOTING }
        if (!anyStillActive) {
            synchronized(telemetryLock) {
                telemetryJob?.cancel()
                telemetryJob = null
            }
            runCatching { ConcordeVmService.stop(context) }
        }
    }

    private suspend fun stopInstanceLocked(vmId: String, force: Boolean) {
        val vm = vmDao.getById(vmId)
        val isWayondroid = activeWayondroidVms.remove(vmId) || (vm != null && isWayondroidVm(vm))
        if (isWayondroid) {
            closeWayondroidDisplay(vmId)
            wayondroidLastFrames.remove(vmId)
            wayondroidClient.request(if (force) "kill" else "stop", vmId, timeoutMs = 15_000L)
        } else {
            ConcordeNativeBridge.stopGuest(vmId, force)
        }

        val startMs = bootTimestampsMs.remove(vmId) ?: vm?.bootTimestampMs?.takeIf { it > 0L }
        val addedSeconds = if (startMs != null) {
            ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        val totalUptime = (vm?.uptimeSeconds ?: 0L) + addedSeconds
        vmDao.updateStateUptimeAndBootTimestamp(vmId, STATE_STOPPED, totalUptime, 0L)

        fluidCloud.dismiss(vmStatusAlertId(vmId))
        _liveTelemetry.update { current -> current - vmId }

        stopServiceIfIdle()
    }

    suspend fun setRootEnabled(
        vmId: String,
        enabled: Boolean,
        stealthUnmount: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val vm = vmDao.getById(vmId) ?: return@withContext
        vmDao.updateRootConfig(vmId, enabled, stealthUnmount)

        val vmRoot = ensureVmDirectories(vmId)
        val rootConf = File(vmRoot, "overlays/root.conf")
        writeTextAtomically(
            rootConf,
            "root_enabled=$enabled\nstealth_unmount=$stealthUnmount\n",
        )

        val socketDir = File(vmRoot, "run").apply { mkdirs() }
        val stealthMarker = File(socketDir, "concorde_sud.sock.stealth")
        if (stealthUnmount) {
            writeTextAtomically(stealthMarker, "stealth=1\n")
        } else if (stealthMarker.exists()) {
            stealthMarker.delete()
        }

        val policyMsg = RootGrantDecision(
            requestId = "policy-$vmId",
            verdict = if (enabled) RootVerdict.ALLOW_ALWAYS else RootVerdict.DENY,
            rememberPolicy = true,
            stealthUnmount = stealthUnmount,
        )
        dispatchControlMessage(vmId, policyMsg)

        val rpcId = "stealth-${UUID.randomUUID().toString().take(8)}"
        val stealthRpc = """{"jsonrpc":"2.0","id":"$rpcId","method":"root.stealth_unmount","params":{"stealth":$stealthUnmount,"rootEnabled":$enabled}}"""
        ConcordeNativeBridge.sendControlMessage(vmId, stealthRpc)
        sendRawJsonRpcToSudSocketIfPresent(File(socketDir, "concorde_sud.sock"), stealthRpc)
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
        if (vmId == null) {
            // Never redirect stale/unknown alerts to an arbitrary VM.
            fluidCloud.dismiss(alertId)
            return@withContext
        }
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
        ensureReconciled()
        vmMutex(vmId).withLock {
            val vm = vmDao.getById(vmId) ?: throw IllegalArgumentException("VM not found: $vmId")
            if (vm.state == STATE_RUNNING || vm.state == STATE_BOOTING) {
                stopInstanceLocked(vm.id, force = false)
            }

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

            val rootfs = effectiveRootfsDir(vm).apply { mkdirs() }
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
    }

    suspend fun restoreSnapshot(
        snapshotId: String,
        passphrase: CharArray? = null,
    ) = withContext(Dispatchers.IO) {
        ensureReconciled()
        val snapshot = snapshotDao.getById(snapshotId)
            ?: throw IllegalArgumentException("Snapshot not found: $snapshotId")
        vmMutex(snapshot.vmId).withLock {
            val vm = vmDao.getById(snapshot.vmId)
                ?: throw IllegalArgumentException("VM not found for snapshot: ${snapshot.vmId}")

            if (vm.state == STATE_RUNNING || vm.state == STATE_BOOTING) {
                stopInstanceLocked(vm.id, force = false)
            }

            val targetRootfs = rootfsDir(vm.id)
            snapshotEngine.restoreSnapshot(
                snapshotArchive = File(snapshot.archivePath),
                targetRootfsDir = targetRootfs,
                passphrase = passphrase,
                expectedSha256 = snapshot.sha256,
            )
            vmDao.updateRomInfo(vm.id, vm.romVersion, targetRootfs.absolutePath)

            val profile = identitySpoofer.parseProfile(vm.spoofProfileJson)
            identitySpoofer.applyProfile(vm.id, vmDir(vm.id), targetRootfs, profile)
        }
    }

    suspend fun deleteSnapshot(snapshotId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val snapshot = snapshotDao.getById(snapshotId)
                ?: return@withContext Result.failure(IllegalArgumentException("Snapshot not found: $snapshotId"))
            val archive = File(snapshot.archivePath)
            if (archive.exists()) {
                archive.delete()
            }
            snapshotDao.deleteById(snapshotId)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun cancelActiveOta() {
        activeOtaJob?.cancel()
    }

    fun cancelActiveWaydroidInstall() {
        activeWaydroidJob?.cancel()
    }

    suspend fun installWaydroidVariant(
        variant: WaydroidImageVariant,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val vm = resolveTargetVm(targetVmId)
            ?: throw IllegalStateException("No VM instance available to install Android 13 into")
        if (vm.state == STATE_RUNNING || vm.state == STATE_BOOTING) {
            vmMutex(vm.id).withLock { stopInstanceLocked(vm.id, force = false) }
        }
        activeWaydroidJob = currentCoroutineContext()[Job]
        val alertId = "waydroid-install-${vm.id}"
        try {
            _waydroidState.value = WaydroidInstallState.Installing(
                label = variant.displayName,
                stage = "Preparing Waydroid download…",
                progress = 0.01f,
            )
            val versionLabel = waydroidInstaller.installVariant(
                variant = variant,
                vmDir = ensureVmDirectories(vm.id),
                cacheDir = otaDir(),
            ) { stage, progress ->
                _waydroidState.value = WaydroidInstallState.Installing(
                    label = variant.displayName,
                    stage = stage,
                    progress = progress,
                )
                fluidCloud.upsert(
                    FluidCloudEvent(
                        alertId = alertId,
                        category = FluidAlertCategory.OTA_DOWNLOAD,
                        title = variant.displayName,
                        subtitle = stage,
                        accentHex = "#1A73E8",
                        progress = progress,
                        active = true,
                    ),
                )
            }
            val rootfsPath = File(vmDir(vm.id), "rootless/rootfs").absolutePath
            vmDao.updateRomInfo(vm.id, versionLabel, rootfsPath)
            _wayondroidVmIds.update { it + vm.id }
            _waydroidState.value = WaydroidInstallState.Ready(versionLabel, vm.id)
        } catch (ce: CancellationException) {
            _waydroidState.value = WaydroidInstallState.Error("Waydroid download cancelled", retryVariant = variant)
            throw ce
        } catch (oom: OutOfMemoryError) {
            _waydroidState.value = WaydroidInstallState.Error("Out of memory installing Waydroid image", retryVariant = variant)
            throw oom
        } catch (e: Exception) {
            _waydroidState.value = WaydroidInstallState.Error(
                reason = e.message ?: "Waydroid installation failed",
                retryVariant = variant,
            )
        } finally {
            fluidCloud.dismiss(alertId)
            activeWaydroidJob = null
        }
    }

    suspend fun importWaydroidVrom(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        targetVmId: String? = null,
    ) = importUniversalRom(
        displayName = displayName,
        inputStreamProvider = inputStreamProvider,
        autoPairWaydroidVendor = true,
        targetVmId = targetVmId,
    )

    suspend fun importUniversalRom(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        autoPairWaydroidVendor: Boolean = true,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val vm = resolveTargetVm(targetVmId)
            ?: throw IllegalStateException("No VM instance available to import ROM into")
        if (vm.state == STATE_RUNNING || vm.state == STATE_BOOTING) {
            vmMutex(vm.id).withLock { stopInstanceLocked(vm.id, force = false) }
        }
        activeWaydroidJob = currentCoroutineContext()[Job]
        val alertId = "rom-import-${vm.id}"
        try {
            _waydroidState.value = WaydroidInstallState.Installing(
                label = displayName,
                stage = "Detecting ROM format…",
                progress = 0.04f,
            )
            val result = universalImporter.importRom(
                displayName = displayName,
                inputStreamProvider = inputStreamProvider,
                vmDir = ensureVmDirectories(vm.id),
                rootfsDir = rootfsDir(vm.id),
                cacheDir = otaDir(),
                autoPairWaydroidVendor = autoPairWaydroidVendor,
            ) { stage, progress ->
                _waydroidState.value = WaydroidInstallState.Installing(
                    label = displayName,
                    stage = stage,
                    progress = progress,
                )
                fluidCloud.upsert(
                    FluidCloudEvent(
                        alertId = alertId,
                        category = FluidAlertCategory.OTA_DOWNLOAD,
                        title = displayName,
                        subtitle = stage,
                        accentHex = "#1A73E8",
                        progress = progress,
                        active = true,
                    ),
                )
            }
            val rootfsPath = if (result.isRootlessContainer) {
                File(vmDir(vm.id), "rootless/rootfs").absolutePath
            } else {
                rootfsDir(vm.id).absolutePath
            }
            vmDao.updateRomInfo(vm.id, result.displayVersion, rootfsPath)
            if (result.isRootlessContainer) {
                _wayondroidVmIds.update { it + vm.id }
            }
            _waydroidState.value = WaydroidInstallState.Ready(result.displayVersion, vm.id)
        } catch (ce: CancellationException) {
            _waydroidState.value = WaydroidInstallState.Error("ROM import cancelled")
            throw ce
        } catch (oom: OutOfMemoryError) {
            _waydroidState.value = WaydroidInstallState.Error("Out of memory importing ROM")
            throw oom
        } catch (e: Exception) {
            _waydroidState.value = WaydroidInstallState.Error(e.message ?: "ROM import failed")
        } finally {
            fluidCloud.dismiss(alertId)
            activeWaydroidJob = null
        }
    }

    suspend fun installCuratedGuestApp(
        app: CuratedGuestApp,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val vm = resolveTargetVm(targetVmId)
            ?: throw IllegalStateException("No VM instance available")
        if (!activeWayondroidVms.contains(vm.id)) {
            val msg = "Boot ${vm.name} first before installing ${app.name} into the guest container."
            _guestAppState.value = GuestAppInstallState.Error(msg)
            return@withContext
        }
        try {
            _guestAppState.value = GuestAppInstallState.Working(app.name, "Starting download…", 0.05f)
            val msg = guestAppInstaller.installCuratedApp(
                app = app,
                vmId = vm.id,
                vmDir = vmDir(vm.id),
                wayondroidClient = wayondroidClient,
            ) { stage, progress ->
                _guestAppState.value = GuestAppInstallState.Working(app.name, stage, progress)
            }
            _guestAppState.value = GuestAppInstallState.Done("${app.name}: $msg")
        } catch (ce: CancellationException) {
            _guestAppState.value = GuestAppInstallState.Error("Cancelled")
            throw ce
        } catch (e: Exception) {
            _guestAppState.value = GuestAppInstallState.Error(e.message ?: "Failed to install ${app.name}")
        }
    }

    suspend fun installLocalGuestApk(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val vm = resolveTargetVm(targetVmId)
            ?: throw IllegalStateException("No VM instance available")
        if (!activeWayondroidVms.contains(vm.id)) {
            val msg = "Boot ${vm.name} first before sideloading APKs into the guest."
            _guestAppState.value = GuestAppInstallState.Error(msg)
            return@withContext
        }
        try {
            _guestAppState.value = GuestAppInstallState.Working(displayName, "Staging APK…", 0.1f)
            val msg = guestAppInstaller.installLocalApk(
                displayName = displayName,
                inputStreamProvider = inputStreamProvider,
                vmId = vm.id,
                vmDir = vmDir(vm.id),
                wayondroidClient = wayondroidClient,
            ) { stage, progress ->
                _guestAppState.value = GuestAppInstallState.Working(displayName, stage, progress)
            }
            _guestAppState.value = GuestAppInstallState.Done("$displayName: $msg")
        } catch (ce: CancellationException) {
            _guestAppState.value = GuestAppInstallState.Error("APK install cancelled")
            throw ce
        } catch (e: Exception) {
            _guestAppState.value = GuestAppInstallState.Error(e.message ?: "APK install failed")
        }
    }

    suspend fun applyOxygenOsGuestPreset(targetVmId: String? = null) = withContext(Dispatchers.IO) {
        val vm = resolveTargetVm(targetVmId)
            ?: throw IllegalStateException("No VM instance available")
        if (!activeWayondroidVms.contains(vm.id)) {
            val msg = "Boot ${vm.name} first before applying OxygenOS guest tweaks."
            _guestAppState.value = GuestAppInstallState.Error(msg)
            return@withContext
        }
        try {
            _guestAppState.value = GuestAppInstallState.Working("OxygenOS Feel", "Applying settings…", 0.3f)
            val msg = guestAppInstaller.applyOxygenOsFeelPreset(
                vmId = vm.id,
                wayondroidClient = wayondroidClient,
            ) { stage, progress ->
                _guestAppState.value = GuestAppInstallState.Working("OxygenOS Feel", stage, progress)
            }
            _guestAppState.value = GuestAppInstallState.Done(msg)
        } catch (ce: CancellationException) {
            _guestAppState.value = GuestAppInstallState.Error("Cancelled")
            throw ce
        } catch (e: Exception) {
            _guestAppState.value = GuestAppInstallState.Error(e.message ?: "Failed to apply guest preset")
        }
    }

    suspend fun fetchWayondroidDiagnostics(vmId: String): String = withContext(Dispatchers.IO) {
        val reply = wayondroidClient.request("diag", vmId, timeoutMs = 10_000L)
        if (reply.ok && reply.payload.isNotBlank()) {
            return@withContext reply.payload
        }
        val logsDir = File(vmDir(vmId), "rootless/logs")
        buildString {
            appendLine("Engine: Wayondroid rootless (tawcroot + binderd)")
            appendLine("Host API: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Binaries packaged: ${isWayondroidEnginePackaged()} | GPU Vulkan stack: ${isWayondroidGpuPackaged()}")
            appendLine("GPU mode: ${if (isVmGpuEnabled(vmId) && isGpuHostSupported()) "gfxstream (Vulkan)" else "software (ANGLE/lavapipe)"}")
            if (isWayondroidHostApi28Warning()) {
                appendLine("Compat: Android 9 (API 28) legacy seccomp compatibility active.")
            }
            appendLine("Helper diag: ${reply.payload.ifBlank { "helper not connected" }}")
            if (logsDir.isDirectory) {
                for (name in listOf("prepare.log", "init.log", "binderd.log", "vine_wl.log", "vine_kumquat.log", "vine_pulse.log")) {
                    val f = File(logsDir, name)
                    if (f.isFile && f.length() > 0L) {
                        val lines = runCatching { f.readLines(StandardCharsets.UTF_8) }.getOrDefault(emptyList())
                        if (lines.isNotEmpty()) {
                            appendLine("\n--- $name ---")
                            lines.takeLast(35).forEach { appendLine(it) }
                        }
                    }
                }
            } else {
                appendLine("\nNo rootless logs found yet under ${logsDir.absolutePath}")
            }
            val enosysFile = File(vmDir(vmId), "rootless/tawcroot/enosys.log")
            if (enosysFile.isFile && enosysFile.length() > 0L) {
                val lines = runCatching { enosysFile.readLines(StandardCharsets.UTF_8) }.getOrDefault(emptyList())
                if (lines.isNotEmpty()) {
                    appendLine("\n--- enosys.log ---")
                    lines.takeLast(40).forEach { appendLine(it) }
                }
            }
            val kmsgFile = File(vmDir(vmId), "rootless/rootfs/dev/kmsg")
            if (kmsgFile.isFile && kmsgFile.length() > 0L) {
                val kmsgLines = runCatching {
                    kmsgFile.readText(StandardCharsets.UTF_8)
                        .replace('\u0000', '\n')
                        .lineSequence()
                        .map { it.trimEnd() }
                        .filter { it.isNotBlank() }
                        .toList()
                }.getOrDefault(emptyList())
                if (kmsgLines.isNotEmpty()) {
                    appendLine("\n--- kmsg ---")
                    if (kmsgLines.size <= 80) {
                        kmsgLines.forEach { appendLine(it) }
                    } else {
                        kmsgLines.take(40).forEach { appendLine(it) }
                        appendLine("... (${kmsgLines.size - 80} lines omitted) ...")
                        kmsgLines.takeLast(40).forEach { appendLine(it) }
                    }
                }
            }
        }
    }

    private suspend fun resolveTargetVm(targetVmId: String?): VmInstanceEntity? =
        if (!targetVmId.isNullOrBlank()) {
            vmDao.getById(targetVmId)
        } else {
            vmDao.getAll().firstOrNull()
        }

    suspend fun refreshOtaManifest(
        manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    ) = withContext(Dispatchers.IO) {
        _otaState.value = OtaDownloadState.CheckingManifest(manifestUrl)
        try {
            val manifest = otaDownloader.fetchManifest(manifestUrl)
            _otaState.value = OtaDownloadState.ManifestReady(
                manifest = manifest,
                isFallbackCatalog = manifest.isFallbackCatalog,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (e: Exception) {
            _otaState.value = OtaDownloadState.Error(e.message ?: "Failed to check OTA manifest")
        }
    }

    suspend fun startOtaDownloadAndInstall(
        release: RomReleaseEntry,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val safeVersion = sanitizeSegment(release.version, "rom")
        val alertId = "ota-$safeVersion"
        val archiveName = sanitizeSegment(
            release.artifactName.ifBlank { "concorde-os-$safeVersion-arm64.tar.zst" },
            "concorde-os-$safeVersion-arm64.tar.zst",
        )
        val archiveFile = File(otaDir(), archiveName)
        val etagFile = File(otaDir(), "$archiveName.etag")
        val versionDir = File(romsDir(), safeVersion).apply { mkdirs() }
        val installRootfs = File(versionDir, "rootfs")
        val tempExtractDir = File(versionDir, ".extract-${UUID.randomUUID()}")

        activeOtaJob = currentCoroutineContext()[Job]
        activeOtaRelease = release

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

            currentCoroutineContext().ensureActive()
            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = release.version,
                stage = "Verifying SHA-256 & extracting rootfs",
                progress = 0.2f,
            )
            archiveExtractor.extract(
                archiveFile = archiveFile,
                destinationDir = tempExtractDir,
                onProgress = { _, entries ->
                    val approx = (0.2f + (entries.coerceAtMost(400) / 500f)).coerceIn(0.2f, 0.98f)
                    _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                        version = release.version,
                        stage = "Extracting rootfs ($entries entries)",
                        progress = approx,
                    )
                },
            )

            swapDirectoryAtomically(tempExtractDir, installRootfs)
            archiveFile.delete()
            etagFile.delete()
            linkInstalledRomToVm(targetVmId, release.version, installRootfs)

            _otaState.value = OtaDownloadState.Installed(
                version = release.version,
                rootfsPath = installRootfs.absolutePath,
                sha256 = sha256,
            )
            fluidCloud.dismiss(alertId)
        } catch (ce: CancellationException) {
            fluidCloud.dismiss(alertId)
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error("OTA download cancelled", retryRelease = release)
            throw ce
        } catch (oom: OutOfMemoryError) {
            fluidCloud.dismiss(alertId)
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error("Out of memory during OTA install", retryRelease = release)
            throw oom
        } catch (e: Exception) {
            fluidCloud.dismiss(alertId)
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error(
                reason = e.message ?: "OTA install failed",
                retryRelease = release,
            )
        } finally {
            activeOtaJob = null
            activeOtaRelease = null
        }
    }

    suspend fun sideloadLocalArchive(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        targetVmId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val safeBase = sanitizeSegment(displayName, "sideload.tar.zst")
        val versionTag = "sideload-${System.currentTimeMillis()}"
        val tempArchive = File(otaDir(), "$versionTag-$safeBase")
        val versionDir = File(romsDir(), versionTag).apply { mkdirs() }
        val targetRootfs = File(versionDir, "rootfs")
        val tempExtractDir = File(versionDir, ".extract-${UUID.randomUUID()}")

        activeOtaJob = currentCoroutineContext()[Job]
        activeOtaRelease = null

        try {
            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = versionTag,
                stage = "Staging local ROM archive",
                progress = 0.1f,
            )
            inputStreamProvider().use { input ->
                FileOutputStream(tempArchive).use { output ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
            val sha256 = otaDownloader.computeSha256(tempArchive)
            currentCoroutineContext().ensureActive()
            _otaState.value = OtaDownloadState.VerifyingAndExtracting(
                version = versionTag,
                stage = "Extracting verified rootfs",
                progress = 0.45f,
            )
            archiveExtractor.extract(tempArchive, tempExtractDir)
            swapDirectoryAtomically(tempExtractDir, targetRootfs)
            tempArchive.delete()
            linkInstalledRomToVm(targetVmId, versionTag, targetRootfs)

            _otaState.value = OtaDownloadState.Installed(
                version = versionTag,
                rootfsPath = targetRootfs.absolutePath,
                sha256 = sha256,
            )
        } catch (ce: CancellationException) {
            tempArchive.delete()
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error("Local sideload cancelled")
            throw ce
        } catch (oom: OutOfMemoryError) {
            tempArchive.delete()
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error("Out of memory during local sideload")
            throw oom
        } catch (e: Exception) {
            tempArchive.delete()
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            _otaState.value = OtaDownloadState.Error(e.message ?: "Local sideload failed")
        } finally {
            activeOtaJob = null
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

    suspend fun dropFileToGuestShareStream(
        vmId: String,
        fileName: String,
        inputStreamProvider: () -> InputStream,
    ): Result<FileDropTransfer> = withContext(Dispatchers.IO) {
        val safeName = fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .trim()
            .ifBlank { "drop-${System.currentTimeMillis()}.bin" }

        val vm = vmDao.getById(vmId)
        val rootfs = if (vm != null) effectiveRootfsDir(vm) else rootfsDir(vmId)
        val shareDir = File(rootfs, "sdcard/ConcordeShare").apply { mkdirs() }
        val destination = File(shareDir, safeName)
        val tempFile = File(shareDir, ".$safeName.${UUID.randomUUID()}.tmp")

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            inputStreamProvider().use { input ->
                FileOutputStream(tempFile).use { fos ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        fos.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    fos.fd.sync()
                }
            }
            moveFileAtomically(tempFile, destination)
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }

            val transfer = FileDropTransfer(
                transferId = "drop-${UUID.randomUUID().toString().take(8)}",
                direction = BridgeDirection.HOST_TO_GUEST,
                fileName = safeName,
                guestTargetPath = "/sdcard/ConcordeShare/$safeName",
                sizeBytes = totalBytes,
                sha256 = sha256,
                bytesTransferred = totalBytes,
                completed = true,
            )
            dispatchControlMessage(vmId, transfer)

            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = transfer.transferId,
                    category = FluidAlertCategory.FILE_DROP,
                    title = "File Dropped",
                    subtitle = "$safeName ($totalBytes B) -> Guest Share",
                    accentHex = "#00C853",
                    progress = 1f,
                    active = true,
                    actions = listOf("DISMISS"),
                ),
            )
            Result.success(transfer)
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (oom: OutOfMemoryError) {
            tempFile.delete()
            throw oom
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    suspend fun dropFileToGuestShare(
        vmId: String,
        fileName: String,
        bytes: ByteArray,
    ): FileDropTransfer = dropFileToGuestShareStream(
        vmId = vmId,
        fileName = fileName,
        inputStreamProvider = { ByteArrayInputStream(bytes) },
    ).getOrThrow()

    fun openWayondroidDisplay(vmId: String): Long {
        wayondroidDisplayHandles[vmId]?.takeIf { it != 0L }?.let { return it }
        val fbFile = File(wayondroidVinefbPath(vmId))
        if (!fbFile.isFile || !WayondroidNativeBridge.isLoaded) return 0L
        val created = WayondroidNativeBridge.openDisplayHandle(fbFile.absolutePath)
        if (created == 0L) return 0L
        val existing = wayondroidDisplayHandles.putIfAbsent(vmId, created)
        return if (existing != null && existing != 0L) {
            WayondroidNativeBridge.closeDisplayHandle(created)
            existing
        } else {
            created
        }
    }

    fun attachWayondroidSurface(vmId: String, surface: Surface, refreshHz: Int) {
        val handle = openWayondroidDisplay(vmId)
        if (handle == 0L) return
        WayondroidNativeBridge.setFrameRate(handle, refreshHz.coerceIn(30, 120))
        WayondroidNativeBridge.attachDisplaySurface(handle, surface)
        WayondroidNativeBridge.startDisplay(handle)
    }

    fun detachWayondroidSurface(vmId: String) {
        val handle = wayondroidDisplayHandles[vmId] ?: return
        if (handle != 0L) {
            WayondroidNativeBridge.detachDisplaySurface(handle)
        }
    }

    fun closeWayondroidDisplay(vmId: String) {
        val handle = wayondroidDisplayHandles.remove(vmId) ?: return
        if (handle != 0L) {
            WayondroidNativeBridge.stopDisplay(handle)
            WayondroidNativeBridge.closeDisplayHandle(handle)
        }
    }

    fun attachGuestSurface(vmId: String, surface: Surface, width: Int, height: Int, dpi: Int) {
        ConcordeNativeBridge.attachSurface(vmId, surface, width, height, dpi)
    }

    fun detachGuestSurface(vmId: String) {
        ConcordeNativeBridge.detachSurface(vmId)
    }

    fun forwardMotionEvent(
        vmId: String,
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        guestWidth: Int,
        guestHeight: Int,
    ) {
        val actionMasked = event.actionMasked
        if (activeWayondroidVms.contains(vmId)) {
            val w = viewWidth.coerceAtLeast(1).toFloat()
            val h = viewHeight.coerceAtLeast(1).toFloat()
            val count = event.pointerCount.coerceIn(0, 10)
            if (count == 0) return
            val index = if (actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                actionMasked == MotionEvent.ACTION_POINTER_UP
            ) {
                event.actionIndex.coerceIn(0, count - 1)
            } else {
                0
            }
            val line = buildString {
                append("touch ")
                append(actionMasked)
                append(' ')
                append(index)
                append(' ')
                append(count)
                for (i in 0 until count) {
                    val px = (event.getX(i) / w).coerceIn(0f, 1f)
                    val py = (event.getY(i) / h).coerceIn(0f, 1f)
                    append(' ')
                    append(event.getPointerId(i))
                    append(' ')
                    append(String.format(Locale.US, "%.5f", px))
                    append(' ')
                    append(String.format(Locale.US, "%.5f", py))
                }
            }
            wayondroidClient.sendFireAndForget(
                "agent_send",
                vmId,
                line,
                droppable = actionMasked == MotionEvent.ACTION_MOVE,
            )
            return
        }

        val eventTimeNs = event.eventTime * 1_000_000L
        val scaleX = if (viewWidth > 0) guestWidth.toFloat() / viewWidth.toFloat() else 1f
        val scaleY = if (viewHeight > 0) guestHeight.toFloat() / viewHeight.toFloat() else 1f
        when (actionMasked) {
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_CANCEL,
            -> {
                for (i in 0 until event.pointerCount) {
                    forwardTouch(
                        vmId = vmId,
                        action = actionMasked,
                        pointerId = event.getPointerId(i),
                        x = event.getX(i) * scaleX,
                        y = event.getY(i) * scaleY,
                        pressure = event.getPressure(i),
                        eventTimeNs = eventTimeNs,
                    )
                }
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP,
            -> {
                val idx = event.actionIndex
                forwardTouch(
                    vmId = vmId,
                    action = actionMasked,
                    pointerId = event.getPointerId(idx),
                    x = event.getX(idx) * scaleX,
                    y = event.getY(idx) * scaleY,
                    pressure = event.getPressure(idx),
                    eventTimeNs = eventTimeNs,
                )
            }
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP,
            -> {
                if (event.pointerCount > 0) {
                    forwardTouch(
                        vmId = vmId,
                        action = actionMasked,
                        pointerId = event.getPointerId(0),
                        x = event.getX(0) * scaleX,
                        y = event.getY(0) * scaleY,
                        pressure = event.getPressure(0),
                        eventTimeNs = eventTimeNs,
                    )
                }
            }
        }
    }

    fun sendGuestKeyTap(vmId: String, keyCode: Int) {
        if (activeWayondroidVms.contains(vmId)) {
            wayondroidClient.sendFireAndForget("agent_send", vmId, "key $keyCode 1")
            wayondroidClient.sendFireAndForget("agent_send", vmId, "key $keyCode 0")
        } else {
            val now = System.nanoTime()
            ConcordeNativeBridge.dispatchKeyEvent(vmId, KeyEvent.ACTION_DOWN, keyCode, 0, now)
            ConcordeNativeBridge.dispatchKeyEvent(vmId, KeyEvent.ACTION_UP, keyCode, 0, now + 1_000_000L)
        }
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
        if (activeWayondroidVms.contains(vmId)) {
            val down = when (action) {
                KeyEvent.ACTION_DOWN -> 1
                KeyEvent.ACTION_UP -> 0
                else -> return
            }
            wayondroidClient.sendFireAndForget("agent_send", vmId, "key $keyCode $down")
            return
        }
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
        synchronized(telemetryLock) {
            if (telemetryJob?.isActive == true) return
            telemetryJob = scope.launch {
                try {
                    while (isActive) {
                        val activeVms = vmDao.getAll().filter {
                            it.state == STATE_RUNNING || (it.state == STATE_BOOTING && activeWayondroidVms.contains(it.id))
                        }
                        if (activeVms.isEmpty()) {
                            break
                        }
                        val updatedMap = HashMap<String, TrinityTelemetryEvent>(activeVms.size)
                        for (vm in activeVms) {
                            val mode = runCatching { TrinityMode.valueOf(vm.trinityMode) }
                                .getOrDefault(TrinityMode.PERFORMANCE)
                            if (activeWayondroidVms.contains(vm.id)) {
                                val handle = wayondroidDisplayHandles[vm.id] ?: 0L
                                val info = if (handle != 0L) WayondroidNativeBridge.getDisplayInfo(handle) else LongArray(6)
                                val framesDrawn = info.getOrElse(5) { 0L }
                                val nowMs = System.currentTimeMillis()
                                val prev = wayondroidLastFrames.put(vm.id, framesDrawn to nowMs)
                                val fps = if (prev != null && nowMs > prev.second && framesDrawn >= prev.first) {
                                    (((framesDrawn - prev.first) * 1000L) / (nowMs - prev.second)).toInt().coerceIn(0, 240)
                                } else {
                                    0
                                }
                                updatedMap[vm.id] = TrinityTelemetryEvent(
                                    vmId = vm.id,
                                    cpuPercent = 0f,
                                    allocatedRamMb = vm.allocatedRamMb,
                                    usedRamMb = 0,
                                    virtualRamMb = 0,
                                    fps = fps,
                                    frameTimeMs = if (fps > 0) 1000f / fps.toFloat() else 0f,
                                    mode = mode,
                                    thermalCelsius = 36.0f,
                                )
                                continue
                            }
                            val raw = ConcordeNativeBridge.getTrinityMetricsJson(vm.id)
                            val nativeState = extractNativeState(raw)
                            when (nativeState) {
                                "CRASHED", "ERROR" -> {
                                    handleNativeExit(vm, STATE_ERROR, "Guest container crashed ($nativeState)")
                                    continue
                                }
                                "STOPPED", "UNINITIALIZED" -> {
                                    handleNativeExit(vm, STATE_STOPPED, null)
                                    continue
                                }
                            }
                            updatedMap[vm.id] = parseTelemetryJson(vm, mode, raw)
                        }
                        _liveTelemetry.value = updatedMap
                        if (updatedMap.isEmpty()) {
                            runCatching { ConcordeVmService.stop(context) }
                            break
                        }
                        delay(TELEMETRY_POLL_MS)
                    }
                } finally {
                    synchronized(telemetryLock) {
                        telemetryJob = null
                    }
                }
            }
        }
    }

    private suspend fun handleNativeExit(vm: VmInstanceEntity, targetState: String, errorSubtitle: String?) {
        val startMs = bootTimestampsMs.remove(vm.id) ?: vm.bootTimestampMs.takeIf { it > 0L }
        val addedSeconds = if (startMs != null) {
            ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        vmDao.updateStateUptimeAndBootTimestamp(vm.id, targetState, vm.uptimeSeconds + addedSeconds, 0L)
        _liveTelemetry.update { current -> current - vm.id }
        if (errorSubtitle != null) {
            fluidCloud.upsert(
                FluidCloudEvent(
                    alertId = vmStatusAlertId(vm.id),
                    category = FluidAlertCategory.VM_STATUS,
                    title = vm.name,
                    subtitle = errorSubtitle,
                    accentHex = "#EB0028",
                    active = true,
                ),
            )
        } else {
            fluidCloud.dismiss(vmStatusAlertId(vm.id))
        }
    }

    private fun extractNativeState(rawJson: String): String? = runCatching {
        telemetryParser.parseToJsonElement(rawJson).jsonObject["state"]?.jsonPrimitive?.content
    }.getOrNull()

    private fun parseTelemetryJson(
        vm: VmInstanceEntity,
        mode: TrinityMode,
        rawJson: String,
    ): TrinityTelemetryEvent = runCatching {
        val obj = telemetryParser.parseToJsonElement(rawJson).jsonObject
        val cpu = obj["cpuPercent"]?.jsonPrimitive?.floatOrNull ?: 0f
        val usedRam = obj["usedRamMb"]?.jsonPrimitive?.intOrNull ?: 0
        val allocRam = obj["allocatedRamMb"]?.jsonPrimitive?.intOrNull ?: vm.allocatedRamMb
        val fps = obj["fps"]?.jsonPrimitive?.floatOrNull?.toInt() ?: 0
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

    private suspend fun linkInstalledRomToVm(
        targetVmId: String?,
        version: String,
        rootfs: File,
    ) {
        val vm = if (!targetVmId.isNullOrBlank()) {
            vmDao.getById(targetVmId)
        } else {
            vmDao.getAll().firstOrNull()
        } ?: return
        vmDao.updateRomInfo(vm.id, version, rootfs.absolutePath)
        val profile = identitySpoofer.parseProfile(vm.spoofProfileJson)
        runCatching {
            identitySpoofer.applyProfile(vm.id, ensureVmDirectories(vm.id), rootfs, profile)
        }
    }

    private fun swapDirectoryAtomically(sourceDir: File, targetDir: File) {
        val backupDir = File(targetDir.parentFile, ".${targetDir.name}-backup-${UUID.randomUUID()}")
        val hadExisting = targetDir.exists()
        var swapSucceeded = false
        if (hadExisting) {
            snapshotEngine.moveDirectory(targetDir, backupDir)
        }
        try {
            snapshotEngine.moveDirectory(sourceDir, targetDir)
            swapSucceeded = true
        } catch (t: Throwable) {
            if (hadExisting && backupDir.exists()) {
                if (targetDir.exists()) targetDir.deleteRecursively()
                runCatching { snapshotEngine.moveDirectory(backupDir, targetDir) }
            }
            throw t
        } finally {
            if (swapSucceeded && backupDir.exists()) {
                backupDir.deleteRecursively()
            }
        }
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tempFile = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(content.toByteArray(StandardCharsets.UTF_8))
                fos.fd.sync()
            }
            moveFileAtomically(tempFile, target)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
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

    private fun sendRawJsonRpcToSudSocketIfPresent(socketFile: File, jsonRpcPayload: String) {
        if (!socketFile.exists()) return
        runCatching {
            val payloadBytes = jsonRpcPayload.toByteArray(StandardCharsets.UTF_8)
            val len = payloadBytes.size
            val header = byteArrayOf(
                ((len ushr 24) and 0xFF).toByte(),
                ((len ushr 16) and 0xFF).toByte(),
                ((len ushr 8) and 0xFF).toByte(),
                (len and 0xFF).toByte(),
            )
            LocalSocket().use { socket ->
                socket.connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                socket.soTimeout = 1000
                socket.outputStream.use { out ->
                    out.write(header)
                    out.write(payloadBytes)
                    out.flush()
                }
            }
        }
    }

    private fun sanitizeSegment(raw: String, fallback: String): String = raw
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .replace("..", "_")
        .trim()
        .ifBlank { fallback }

    private fun effectiveRootfsDir(vm: VmInstanceEntity): File {
        if (vm.installedRootfsPath.isNotBlank()) {
            val candidate = File(vm.installedRootfsPath)
            if (candidate.isDirectory) return candidate
        }
        return rootfsDir(vm.id)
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
        private const val IO_BUFFER_SIZE: Int = 64 * 1024
    }
}

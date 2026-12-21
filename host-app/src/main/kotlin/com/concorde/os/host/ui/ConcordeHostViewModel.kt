package com.concorde.os.host.ui

import android.os.Build
import android.view.MotionEvent
import android.view.Surface
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.host.data.CuratedGuestApp
import com.concorde.os.host.data.GuestAppInstallState
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.SnapshotEntity
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.host.data.WaydroidImageVariant
import com.concorde.os.host.data.WaydroidInstallState
import com.concorde.os.host.domain.ConcordeVmRepository
import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.DEFAULT_ROM_MANIFEST_URL
import com.concorde.os.protocol.FluidCloudSnapshot
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.HardwareSpoofProfile
import com.concorde.os.protocol.RomReleaseEntry
import com.concorde.os.protocol.RootVerdict
import com.concorde.os.protocol.TrinityMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ToastBannerState(
    val id: Long,
    val message: String,
    val isError: Boolean = false,
)

enum class HostTab(val label: String) {
    CONTROL_DECK("Control Deck"),
    ROM_HUB("ROM Hub"),
    VIEWPORT("Viewport"),
    SETTINGS("Settings"),
}

data class HostUiState(
    val activeTab: HostTab = HostTab.CONTROL_DECK,
    val darkTheme: Boolean = true,
    val fluxClockFont: FluxClockFontStyle = FluxClockFontStyle.ONE_SANS,
    val selectedVmId: String? = null,
    val showNewInstanceSheet: Boolean = false,
    val snapshotSheetVmId: String? = null,
    val pendingRestoreSnapshot: SnapshotEntity? = null,
    val restoreError: String? = null,
    val pendingRootAuthAlert: FluidCloudEvent? = null,
    val pendingRootAlwaysAllow: Boolean = false,
    val pendingStopVmId: String? = null,
    val showAdbHelperSheet: Boolean = false,
    val fpsHudVisible: Boolean = true,
    val smartSidebarOpen: Boolean = false,
    val isBusy: Boolean = false,
    val initError: String? = null,
    val manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    val toast: ToastBannerState? = null,
)

class ConcordeHostViewModel(
    val repository: ConcordeVmRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HostUiState())
    val uiState: StateFlow<HostUiState> = _uiState.asStateFlow()

    private val activeActionCount = AtomicInteger(0)
    private val toastSeq = AtomicLong(0L)

    val instances: StateFlow<List<VmInstanceEntity>> = repository.instances
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    val otaState: StateFlow<OtaDownloadState> = repository.otaState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = OtaDownloadState.Idle,
        )

    val waydroidState: StateFlow<WaydroidInstallState> = repository.waydroidState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = WaydroidInstallState.Idle,
        )

    val guestAppState: StateFlow<GuestAppInstallState> = repository.guestAppState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = GuestAppInstallState.Idle,
        )

    val guestAppCatalog: List<CuratedGuestApp>
        get() = repository.guestAppCatalog

    val enginePackaged: StateFlow<Boolean> = repository.enginePackaged
    val gpuPackaged: StateFlow<Boolean> = repository.gpuPackaged
    val wayondroidVmIds: StateFlow<Set<String>> = repository.wayondroidVmIds
    val gpuEnabledByVm: StateFlow<Map<String, Boolean>> = repository.gpuEnabledByVm

    val isApi28Host: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    val isGpuHostSupported: Boolean
        get() = repository.isGpuHostSupported()

    fun isWayondroidVm(vm: VmInstanceEntity): Boolean = repository.isWayondroidVm(vm)

    fun isWayondroidEnginePackaged(): Boolean = repository.isWayondroidEnginePackaged()

    val fluidCloudState: StateFlow<FluidCloudSnapshot> = repository.fluidCloudState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = FluidCloudSnapshot(),
        )

    val liveTelemetry: StateFlow<Map<String, TrinityTelemetryEvent>> = repository.liveTelemetry
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyMap(),
        )

    val adbCommands: List<String> by lazy { repository.phantomKillerAdbCommands() }

    init {
        retryInitDefaultInstance()
    }

    fun retryInitDefaultInstance() {
        viewModelScope.launch {
            _uiState.update { it.copy(initError = null) }
            try {
                val defaultVm = repository.ensureDefaultInstance()
                _uiState.update { state ->
                    if (state.selectedVmId == null) state.copy(selectedVmId = defaultVm.id) else state
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                val msg = error.message ?: "Failed to initialize default VM"
                _uiState.update { it.copy(initError = msg) }
                showToast(msg, isError = true)
            }
        }
    }

    fun observeSnapshots(vmId: String): Flow<List<SnapshotEntity>> =
        repository.observeSnapshots(vmId)

    fun selectTab(tab: HostTab) {
        _uiState.update { it.copy(activeTab = tab, smartSidebarOpen = false) }
    }

    fun selectVm(vmId: String) {
        _uiState.update { it.copy(selectedVmId = vmId) }
    }

    fun openViewportFor(vmId: String) {
        _uiState.update {
            it.copy(
                selectedVmId = vmId,
                activeTab = HostTab.VIEWPORT,
                smartSidebarOpen = false,
            )
        }
    }

    fun openSettingsFor(vmId: String) {
        _uiState.update {
            it.copy(
                selectedVmId = vmId,
                activeTab = HostTab.SETTINGS,
                smartSidebarOpen = false,
            )
        }
    }

    fun toggleDarkTheme() {
        _uiState.update { it.copy(darkTheme = !it.darkTheme) }
    }

    fun setDarkTheme(dark: Boolean) {
        _uiState.update { it.copy(darkTheme = dark) }
    }

    fun toggleFluxClockFont() {
        _uiState.update { state ->
            val next = if (state.fluxClockFont == FluxClockFontStyle.ONE_SANS) {
                FluxClockFontStyle.FLUX_SERIF
            } else {
                FluxClockFontStyle.ONE_SANS
            }
            state.copy(fluxClockFont = next)
        }
    }

    fun setFluxClockFont(style: FluxClockFontStyle) {
        _uiState.update { it.copy(fluxClockFont = style) }
    }

    fun setNewInstanceSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showNewInstanceSheet = visible) }
    }

    fun openSnapshotSheet(vmId: String) {
        _uiState.update { it.copy(snapshotSheetVmId = vmId) }
    }

    fun closeSnapshotSheet() {
        _uiState.update { it.copy(snapshotSheetVmId = null) }
    }

    fun requestRestoreSnapshot(snapshot: SnapshotEntity) {
        _uiState.update { it.copy(pendingRestoreSnapshot = snapshot, restoreError = null) }
    }

    fun dismissRestoreDialog() {
        _uiState.update { it.copy(pendingRestoreSnapshot = null, restoreError = null) }
    }

    fun requestRootAuthDialog(alert: FluidCloudEvent, alwaysAllow: Boolean = false) {
        _uiState.update { it.copy(pendingRootAuthAlert = alert, pendingRootAlwaysAllow = alwaysAllow) }
    }

    fun dismissRootAuthDialog() {
        _uiState.update { it.copy(pendingRootAuthAlert = null, pendingRootAlwaysAllow = false) }
    }

    fun requestStopConfirmation(vmId: String) {
        _uiState.update { it.copy(pendingStopVmId = vmId) }
    }

    fun dismissStopConfirmation() {
        _uiState.update { it.copy(pendingStopVmId = null) }
    }

    fun setAdbHelperSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showAdbHelperSheet = visible) }
    }

    fun toggleFpsHud() {
        _uiState.update { it.copy(fpsHudVisible = !it.fpsHudVisible) }
    }

    fun setSmartSidebarOpen(open: Boolean) {
        _uiState.update { it.copy(smartSidebarOpen = open) }
    }

    fun toggleSmartSidebar() {
        _uiState.update { it.copy(smartSidebarOpen = !it.smartSidebarOpen) }
    }

    fun updateManifestUrl(url: String) {
        _uiState.update { it.copy(manifestUrl = url) }
    }

    fun showToast(message: String, isError: Boolean = false) {
        val id = toastSeq.incrementAndGet()
        _uiState.update { it.copy(toast = ToastBannerState(id = id, message = message, isError = isError)) }
    }

    fun clearToast(expectedId: Long? = null) {
        _uiState.update { state ->
            if (expectedId == null || state.toast?.id == expectedId) {
                state.copy(toast = null)
            } else {
                state
            }
        }
    }

    fun createInstance(
        name: String,
        trinityMode: TrinityMode,
        ramMb: Int,
        fpsCap: Int,
        preset: HardwareSpoofProfile,
    ) {
        val cleanName = name.trim().ifEmpty { "ConcordeOS VM ${instances.value.size + 1}" }
        launchAction(successMessage = "Created $cleanName") {
            val created = repository.createInstance(
                name = cleanName,
                trinityMode = trinityMode,
                ramMb = ramMb,
                fpsCap = fpsCap,
                preset = preset,
            )
            _uiState.update {
                it.copy(
                    selectedVmId = created.id,
                    showNewInstanceSheet = false,
                )
            }
        }
    }

    fun updateDisplayConfig(vmId: String, width: Int, height: Int, dpi: Int, fpsCap: Int, message: String? = null) {
        launchAction(successMessage = message) {
            repository.updateDisplayConfig(vmId, width, height, dpi, fpsCap)
        }
    }

    fun updateAllocatedRam(vmId: String, ramMb: Int, message: String? = null) {
        launchAction(successMessage = message) {
            repository.updateAllocatedRam(vmId, ramMb)
        }
    }

    fun updateTrinityMode(vmId: String, mode: TrinityMode, message: String? = null) {
        launchAction(successMessage = message) {
            repository.updateTrinityMode(vmId, mode)
        }
    }

    fun setVmGpuEnabled(vmId: String, enabled: Boolean, message: String? = null) {
        launchAction(successMessage = message) {
            repository.setVmGpuEnabled(vmId, enabled)
        }
    }

    fun updateInstance(entity: VmInstanceEntity, message: String? = null) {
        launchAction(successMessage = message) {
            repository.updateInstance(entity)
        }
    }

    fun applySpoofProfile(vmId: String, profile: HardwareSpoofProfile) {
        launchAction(successMessage = "Applied ${profile.profileName}") {
            repository.applySpoofProfile(vmId, profile)
        }
    }

    fun bootInstance(vmId: String, openViewport: Boolean = false) {
        launchAction {
            val targetVm = instances.value.firstOrNull { it.id == vmId }
            val isWayondroid = targetVm != null && repository.isWayondroidVm(targetVm)
            val result = repository.bootInstance(vmId)
            result.onSuccess {
                showToast(
                    if (isWayondroid) "Wayondroid Android 13 container booting…" else "ConcordeOS instance booting",
                    isError = false,
                )
                if (openViewport) {
                    _uiState.update { it.copy(selectedVmId = vmId, activeTab = HostTab.VIEWPORT) }
                }
            }.onFailure { err ->
                showToast(err.message ?: "Failed to boot instance — install a ROM in ROM Hub first", isError = true)
            }
        }
    }

    fun stopInstance(vmId: String, force: Boolean = false) {
        _uiState.update { it.copy(pendingStopVmId = null) }
        launchAction(successMessage = if (force) "Instance force stopped" else "Instance stopped") {
            repository.stopInstance(vmId, force = force)
        }
    }

    fun setRootEnabled(vmId: String, enabled: Boolean, stealthUnmount: Boolean) {
        val label = when {
            !enabled -> "concorde-sud disabled"
            stealthUnmount -> "Root enabled (Stealth Unmount active)"
            else -> "concorde-sud root enabled"
        }
        launchAction(successMessage = label) {
            repository.setRootEnabled(vmId, enabled = enabled, stealthUnmount = stealthUnmount)
        }
    }

    fun triggerSimulatedRootPrompt(
        vmId: String,
        packageName: String = "com.concorde.os.terminal",
        command: String = "su -c id",
    ) {
        launchAction(successMessage = "Root prompt sent to Fluid Cloud") {
            repository.triggerSimulatedRootPrompt(vmId, packageName = packageName, command = command)
        }
    }

    fun respondToRootPrompt(alertId: String, verdict: RootVerdict) {
        val label = when (verdict) {
            RootVerdict.ALLOW_ONCE -> "Root granted once"
            RootVerdict.ALLOW_ALWAYS -> "Root policy saved (Always Allow)"
            RootVerdict.DENY -> "Root request denied"
        }
        _uiState.update { it.copy(pendingRootAuthAlert = null, pendingRootAlwaysAllow = false) }
        launchAction(successMessage = label) {
            repository.respondToRootPrompt(alertId, verdict)
        }
    }

    fun createSnapshot(
        vmId: String,
        label: String,
        passphrase: String,
        onComplete: (Result<Unit>) -> Unit = {},
    ) {
        val cleanLabel = label.trim().ifEmpty { "Snapshot ${formatShortTimestamp(System.currentTimeMillis())}" }
        val chars = if (passphrase.isNotEmpty()) passphrase.toCharArray() else null
        viewModelScope.launch {
            beginBusy()
            try {
                repository.createSnapshot(vmId, cleanLabel, chars)
                showToast(
                    if (chars != null) "Encrypted snapshot '$cleanLabel' saved" else "Snapshot '$cleanLabel' saved",
                    isError = false,
                )
                onComplete(Result.success(Unit))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                showToast(e.message ?: "Snapshot failed", isError = true)
                onComplete(Result.failure(e))
            } finally {
                chars?.fill('\u0000')
                endBusy()
            }
        }
    }

    fun deleteSnapshot(snapshot: SnapshotEntity) {
        launchAction {
            repository.deleteSnapshot(snapshot.snapshotId)
                .onSuccess { showToast("Deleted '${snapshot.label}'", isError = false) }
                .onFailure { showToast(it.message ?: "Failed to delete snapshot", isError = true) }
        }
    }

    fun restoreSnapshot(snapshot: SnapshotEntity, passphrase: String) {
        val chars = if (snapshot.encrypted && passphrase.isNotEmpty()) passphrase.toCharArray() else null
        viewModelScope.launch {
            beginBusy()
            _uiState.update { it.copy(restoreError = null) }
            try {
                repository.restoreSnapshot(snapshot.snapshotId, chars)
                _uiState.update { it.copy(pendingRestoreSnapshot = null, restoreError = null, snapshotSheetVmId = null) }
                showToast("Restored snapshot '${snapshot.label}'", isError = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                // Keep dialog open so user can retry passphrase immediately!
                _uiState.update { it.copy(restoreError = e.message ?: "Decryption or restore failed") }
            } finally {
                chars?.fill('\u0000')
                endBusy()
            }
        }
    }

    fun refreshOtaManifest(url: String = _uiState.value.manifestUrl) {
        launchAction {
            repository.refreshOtaManifest(url.trim().ifEmpty { DEFAULT_ROM_MANIFEST_URL })
        }
    }

    fun startOtaDownloadAndInstall(release: RomReleaseEntry) {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.startOtaDownloadAndInstall(release, targetVmId = targetVmId)
            when (val st = repository.otaState.value) {
                is OtaDownloadState.Installed ->
                    showToast("ConcordeOS ${st.version} installed", isError = false)
                is OtaDownloadState.Error ->
                    showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun cancelActiveOta() {
        repository.cancelActiveOta()
        showToast("OTA transfer cancelled", isError = false)
    }

    fun installWaydroidVariant(variant: WaydroidImageVariant) {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.installWaydroidVariant(variant, targetVmId = targetVmId)
            when (val st = repository.waydroidState.value) {
                is WaydroidInstallState.Ready ->
                    showToast("${st.version} ready — boot from Control Deck", isError = false)
                is WaydroidInstallState.Error ->
                    showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun importWaydroidVrom(displayName: String, inputStreamProvider: () -> InputStream) {
        importUniversalRom(displayName, inputStreamProvider, autoPairWaydroidVendor = true)
    }

    fun importUniversalRom(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        autoPairWaydroidVendor: Boolean = true,
    ) {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.importUniversalRom(
                displayName = displayName,
                inputStreamProvider = inputStreamProvider,
                autoPairWaydroidVendor = autoPairWaydroidVendor,
                targetVmId = targetVmId,
            )
            when (val st = repository.waydroidState.value) {
                is WaydroidInstallState.Ready ->
                    showToast("Imported ${st.version} — boot from Control Deck", isError = false)
                is WaydroidInstallState.Error ->
                    showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun installCuratedGuestApp(app: CuratedGuestApp) {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.installCuratedGuestApp(app, targetVmId = targetVmId)
            when (val st = repository.guestAppState.value) {
                is GuestAppInstallState.Done -> showToast(st.message, isError = false)
                is GuestAppInstallState.Error -> showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun installLocalGuestApk(displayName: String, inputStreamProvider: () -> InputStream) {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.installLocalGuestApk(displayName, inputStreamProvider, targetVmId = targetVmId)
            when (val st = repository.guestAppState.value) {
                is GuestAppInstallState.Done -> showToast(st.message, isError = false)
                is GuestAppInstallState.Error -> showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun applyOxygenOsGuestPreset() {
        val targetVmId = resolveActiveVm()?.id
        launchAction {
            repository.applyOxygenOsGuestPreset(targetVmId = targetVmId)
            when (val st = repository.guestAppState.value) {
                is GuestAppInstallState.Done -> showToast(st.message, isError = false)
                is GuestAppInstallState.Error -> showToast(st.reason, isError = true)
                else -> Unit
            }
        }
    }

    fun cancelActiveWaydroidInstall() {
        repository.cancelActiveWaydroidInstall()
        showToast("ROM installation cancelled", isError = false)
    }

    suspend fun fetchWayondroidDiagnostics(vmId: String): String =
        repository.fetchWayondroidDiagnostics(vmId)

    fun sideloadLocalArchive(displayName: String, inputStreamProvider: () -> InputStream) {
        importUniversalRom(displayName, inputStreamProvider, autoPairWaydroidVendor = true)
    }

    fun syncClipboardToGuest(vmId: String, text: String) {
        if (text.isBlank()) {
            showToast("Host clipboard is empty", isError = true)
            return
        }
        launchAction(successMessage = "Clipboard synced to guest VM") {
            repository.syncClipboardToGuest(vmId, text)
        }
    }

    fun dropFileToGuestShareStream(vmId: String, fileName: String, inputStreamProvider: () -> InputStream) {
        launchAction {
            repository.dropFileToGuestShareStream(vmId, fileName, inputStreamProvider)
                .onSuccess { showToast("Sent ${it.fileName} to /sdcard/ConcordeShare", isError = false) }
                .onFailure { showToast(it.message ?: "File drop failed", isError = true) }
        }
    }

    fun attachGuestSurface(vmId: String, surface: Surface, width: Int, height: Int, dpi: Int) {
        repository.attachGuestSurface(vmId, surface, width, height, dpi)
    }

    fun detachGuestSurface(vmId: String) {
        repository.detachGuestSurface(vmId)
    }

    fun openWayondroidDisplay(vmId: String): Long =
        repository.openWayondroidDisplay(vmId)

    fun attachWayondroidSurface(vmId: String, surface: Surface, refreshHz: Int) {
        repository.attachWayondroidSurface(vmId, surface, refreshHz)
    }

    fun detachWayondroidSurface(vmId: String) {
        repository.detachWayondroidSurface(vmId)
    }

    fun closeWayondroidDisplay(vmId: String) {
        repository.closeWayondroidDisplay(vmId)
    }

    fun forwardMotionEvent(
        vmId: String,
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        guestWidth: Int,
        guestHeight: Int,
    ) {
        repository.forwardMotionEvent(vmId, event, viewWidth, viewHeight, guestWidth, guestHeight)
    }

    fun sendGuestKeyTap(vmId: String, keyCode: Int) {
        repository.sendGuestKeyTap(vmId, keyCode)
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
        repository.forwardTouch(vmId, action, pointerId, x, y, pressure, eventTimeNs)
    }

    fun forwardKey(vmId: String, action: Int, keyCode: Int, metaState: Int, eventTimeNs: Long) {
        repository.forwardKey(vmId, action, keyCode, metaState, eventTimeNs)
    }

    fun toggleFluidCloudExpanded() {
        repository.toggleFluidCloudExpanded()
    }

    fun dismissFluidCloudAlert(alertId: String) {
        repository.dismissFluidCloudAlert(alertId)
    }

    fun resolveActiveVm(list: List<VmInstanceEntity> = instances.value): VmInstanceEntity? {
        val currentId = _uiState.value.selectedVmId
        return list.firstOrNull { it.id == currentId } ?: list.firstOrNull()
    }

    private fun beginBusy() {
        if (activeActionCount.incrementAndGet() == 1) {
            _uiState.update { it.copy(isBusy = true) }
        }
    }

    private fun endBusy() {
        if (activeActionCount.decrementAndGet() <= 0) {
            activeActionCount.set(0)
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    private fun launchAction(
        successMessage: String? = null,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            beginBusy()
            try {
                block()
                if (!successMessage.isNullOrBlank()) {
                    showToast(successMessage, isError = false)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                showToast(error.message ?: "Operation failed", isError = true)
            } finally {
                endBusy()
            }
        }
    }

    class Factory(
        private val repository: ConcordeVmRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ConcordeHostViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return ConcordeHostViewModel(repository) as T
        }
    }
}

internal fun parseSpoofProfileOrDefault(rawJson: String): HardwareSpoofProfile {
    if (rawJson.isBlank()) return HardwareSpoofPresets.ONEPLUS_15
    return runCatching {
        ConcordeJson.json.decodeFromString(HardwareSpoofProfile.serializer(), rawJson)
    }.getOrDefault(HardwareSpoofPresets.ONEPLUS_15)
}

internal fun parseTrinityMode(raw: String): TrinityMode =
    TrinityMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TrinityMode.PERFORMANCE

internal fun isVmRunning(state: String): Boolean =
    state.equals("RUNNING", ignoreCase = true) || state.equals("GRAPHICS_ATTACHED", ignoreCase = true)

internal fun isVmTransitioning(state: String): Boolean =
    state.equals("EXTRACTING", ignoreCase = true) ||
        state.equals("INIT_NAMESPACE", ignoreCase = true) ||
        state.equals("STARTING_SERVICES", ignoreCase = true) ||
        state.equals("BOOTING", ignoreCase = true)

internal fun formatUptimeHms(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

internal fun formatByteCount(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L).toDouble()
    return when {
        safe >= 1_073_741_824.0 -> String.format(Locale.US, "%.2f GB", safe / 1_073_741_824.0)
        safe >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
        safe >= 1_024.0 -> String.format(Locale.US, "%.0f KB", safe / 1_024.0)
        else -> "${bytes.coerceAtLeast(0L)} B"
    }
}

private val shortDateFormat = ThreadLocal.withInitial {
    SimpleDateFormat("MMM d, HH:mm", Locale.US)
}

internal fun formatShortTimestamp(epochMs: Long): String =
    shortDateFormat.get()?.format(Date(epochMs)).orEmpty()

internal fun parseAccentColor(hex: String, fallback: Color = Color(0xFFEB0028)): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

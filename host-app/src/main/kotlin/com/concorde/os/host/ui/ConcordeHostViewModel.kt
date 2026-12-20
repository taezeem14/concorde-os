package com.concorde.os.host.ui

import android.view.Surface
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.SnapshotEntity
import com.concorde.os.host.data.VmInstanceEntity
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
    val pendingRootAuthAlert: FluidCloudEvent? = null,
    val showAdbHelperSheet: Boolean = false,
    val fpsHudVisible: Boolean = true,
    val smartSidebarOpen: Boolean = false,
    val isBusy: Boolean = false,
    val manifestUrl: String = DEFAULT_ROM_MANIFEST_URL,
    val toastMessage: String? = null,
    val toastIsError: Boolean = false,
)

class ConcordeHostViewModel(
    val repository: ConcordeVmRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HostUiState())
    val uiState: StateFlow<HostUiState> = _uiState.asStateFlow()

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
        viewModelScope.launch {
            runCatching { repository.ensureDefaultInstance() }
                .onSuccess { defaultVm ->
                    _uiState.update { state ->
                        if (state.selectedVmId == null) state.copy(selectedVmId = defaultVm.id) else state
                    }
                }
                .onFailure { error ->
                    showToast("Failed to initialize default VM: ${error.message ?: "unknown"}", isError = true)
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
        _uiState.update { it.copy(pendingRestoreSnapshot = snapshot) }
    }

    fun dismissRestoreDialog() {
        _uiState.update { it.copy(pendingRestoreSnapshot = null) }
    }

    fun requestRootAuthDialog(alert: FluidCloudEvent) {
        _uiState.update { it.copy(pendingRootAuthAlert = alert) }
    }

    fun dismissRootAuthDialog() {
        _uiState.update { it.copy(pendingRootAuthAlert = null) }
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
        _uiState.update { it.copy(toastMessage = message, toastIsError = isError) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null, toastIsError = false) }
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
        launchAction(successMessage = "Booting ConcordeOS instance") {
            repository.bootInstance(vmId)
            if (openViewport) {
                _uiState.update { it.copy(selectedVmId = vmId, activeTab = HostTab.VIEWPORT) }
            }
        }
    }

    fun stopInstance(vmId: String, force: Boolean = false) {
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
        _uiState.update { it.copy(pendingRootAuthAlert = null) }
        launchAction(successMessage = label) {
            repository.respondToRootPrompt(alertId, verdict)
        }
    }

    fun createSnapshot(vmId: String, label: String, passphrase: String) {
        val cleanLabel = label.trim().ifEmpty { "Snapshot ${formatShortTimestamp(System.currentTimeMillis())}" }
        val chars = if (passphrase.isNotEmpty()) passphrase.toCharArray() else null
        launchAction(
            successMessage = if (chars != null) {
                "Encrypted snapshot '$cleanLabel' saved"
            } else {
                "Snapshot '$cleanLabel' saved"
            },
        ) {
            try {
                repository.createSnapshot(vmId, cleanLabel, chars)
            } finally {
                chars?.fill('\u0000')
            }
        }
    }

    fun restoreSnapshot(snapshot: SnapshotEntity, passphrase: String) {
        val chars = if (snapshot.encrypted && passphrase.isNotEmpty()) passphrase.toCharArray() else null
        _uiState.update { it.copy(pendingRestoreSnapshot = null, snapshotSheetVmId = null) }
        launchAction(successMessage = "Restored snapshot '${snapshot.label}'") {
            try {
                repository.restoreSnapshot(snapshot.snapshotId, chars)
            } finally {
                chars?.fill('\u0000')
            }
        }
    }

    fun refreshOtaManifest(url: String = _uiState.value.manifestUrl) {
        launchAction {
            repository.refreshOtaManifest(url.trim().ifEmpty { DEFAULT_ROM_MANIFEST_URL })
        }
    }

    fun startOtaDownloadAndInstall(release: RomReleaseEntry) {
        launchAction(successMessage = "ConcordeOS ${release.version} download started") {
            repository.startOtaDownloadAndInstall(release)
        }
    }

    fun sideloadLocalArchive(displayName: String, inputStreamProvider: () -> InputStream) {
        launchAction(successMessage = "Sideloaded $displayName") {
            repository.sideloadLocalArchive(displayName, inputStreamProvider)
        }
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

    fun dropFileToGuestShare(vmId: String, fileName: String, bytes: ByteArray) {
        launchAction(successMessage = "Sent $fileName to /sdcard/ConcordeShare") {
            repository.dropFileToGuestShare(vmId, fileName, bytes)
        }
    }

    fun attachGuestSurface(vmId: String, surface: Surface, width: Int, height: Int, dpi: Int) {
        repository.attachGuestSurface(vmId, surface, width, height, dpi)
    }

    fun detachGuestSurface(vmId: String) {
        repository.detachGuestSurface(vmId)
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

    private fun launchAction(
        successMessage: String? = null,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                block()
                if (!successMessage.isNullOrBlank()) {
                    showToast(successMessage, isError = false)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                showToast(error.message ?: "Operation failed", isError = true)
            } finally {
                _uiState.update { it.copy(isBusy = false) }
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

internal fun formatShortTimestamp(epochMs: Long): String {
    val sdf = SimpleDateFormat("MMM d, HH:mm", Locale.US)
    return sdf.format(Date(epochMs))
}

internal fun parseAccentColor(hex: String, fallback: Color = Color(0xFFEB0028)): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

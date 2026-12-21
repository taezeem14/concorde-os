package com.concorde.os.host.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.AnimatedRedOneCounter
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.TrinityMode
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private data class DisplayPreset(
    val label: String,
    val width: Int,
    val height: Int,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstanceSettingsScreen(
    viewModel: ConcordeHostViewModel,
    uiState: HostUiState,
    instances: List<VmInstanceEntity>,
    selectedVm: VmInstanceEntity?,
    hasFluidPill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val topPadding = if (hasFluidPill) 64.dp else 14.dp
    val isDark = OxygenTheme.colors.isDark
    val gpuEnabledByVm by viewModel.gpuEnabledByVm.collectAsStateWithLifecycle()
    val gpuPackaged by viewModel.gpuPackaged.collectAsStateWithLifecycle()
    val gpuHostSupported = remember { viewModel.isGpuHostSupported }
    val clipboardManager = LocalClipboardManager.current
    var showBuildPropPreview by remember { mutableStateOf(false) }
    var buildPropCopied by remember { mutableStateOf(false) }
    var pendingRestartHint by remember(selectedVm?.id) { mutableStateOf(false) }

    LaunchedEffect(buildPropCopied) {
        if (buildPropCopied) {
            delay(1_800L)
            buildPropCopied = false
        }
    }

    LaunchedEffect(selectedVm?.id, selectedVm?.state) {
        if (selectedVm == null || (!isVmRunning(selectedVm.state) && !isVmTransitioning(selectedVm.state))) {
            pendingRestartHint = false
        }
    }

    val resolutionPresets = remember {
        listOf(
            DisplayPreset("1080×2400", 1080, 2400),
            DisplayPreset("1440×3168", 1440, 3168),
            DisplayPreset("720×1600", 720, 1600),
        )
    }
    val dpiOptions = remember { listOf(360, 420, 480, 560) }
    val refreshOptions = remember { listOf(60, 90, 120) }

    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .oxygenRubberBandOverscroll(),
            contentPadding = PaddingValues(
                start = OxygenSpacing.screenGutter,
                end = OxygenSpacing.screenGutter,
                top = topPadding,
                bottom = 112.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenEntranceReveal(index = 0, replayKey = "settings_hdr"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Settings",
                        style = OxygenTheme.typography.headlineLarge,
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (selectedVm != null) {
                            "Configuring ${selectedVm.name} • OxygenOS 16 Parity"
                        } else {
                            "Global Host Preferences & Diagnostics"
                        },
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Instance selector chips when multiple VMs exist
            if (instances.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .oxygenEntranceReveal(index = 1, replayKey = "settings_vms")
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        instances.forEach { vm ->
                            SelectablePill(
                                label = vm.name,
                                selected = vm.id == selectedVm?.id,
                                accent = OxygenTheme.colors.signatureRed,
                                onClick = { viewModel.selectVm(vm.id) },
                            )
                        }
                    }
                }
            }

            // Restart-required banner when display/RAM/Trinity changes are made while VM is live
            item {
                val vmLive = selectedVm != null && (isVmRunning(selectedVm.state) || isVmTransitioning(selectedVm.state))
                AnimatedVisibility(
                    visible = vmLive && pendingRestartHint,
                    enter = expandVertically(animationSpec = snappySpring()) + fadeIn(),
                    exit = shrinkVertically(animationSpec = snappySpring()) + fadeOut(),
                ) {
                    Surface(
                        color = OxygenTheme.colors.warningAmber.copy(alpha = if (isDark) 0.16f else 0.14f),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = semanticAmber,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Restart ${selectedVm?.name ?: "the VM"} to apply updated display, RAM, or Trinity settings.",
                                style = OxygenTheme.typography.bodySmall,
                                color = semanticAmber,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Appearance & Flux Themes 2.0 (global host controls)
            item {
                OxygenGroupedCard(
                    sectionTitle = "Appearance & Flux Themes 2.0",
                    modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "settings_appearance"),
                ) {
                    OxygenSettingRow(
                        title = "OLED Pure Dark Mode",
                        subtitle = if (uiState.darkTheme) "Pure #000000 OLED canvas" else "Ceramic Light #F7F7F9 canvas",
                        icon = Icons.Rounded.DarkMode,
                        iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                        checked = uiState.darkTheme,
                        onCheckedChange = viewModel::setDarkTheme,
                    )
                    OxygenHairlineDivider(startIndent = 50.dp)
                    OxygenSettingRow(
                        title = "Flux Serif Clock Font",
                        subtitle = if (uiState.fluxClockFont == FluxClockFontStyle.FLUX_SERIF) {
                            "Editorial Serif active on hero clocks"
                        } else {
                            "Geometric One Sans active on hero clocks"
                        },
                        icon = Icons.Rounded.FontDownload,
                        iconBadgeColor = OxygenTheme.colors.signatureRed,
                        checked = uiState.fluxClockFont == FluxClockFontStyle.FLUX_SERIF,
                        onCheckedChange = { useSerif ->
                            viewModel.setFluxClockFont(
                                if (useSerif) FluxClockFontStyle.FLUX_SERIF else FluxClockFontStyle.ONE_SANS,
                            )
                        },
                        switchActiveColor = OxygenTheme.colors.signatureRed,
                    )
                }
            }

            if (selectedVm != null) {
                val activeProfile = parseSpoofProfileOrDefault(selectedVm.spoofProfileJson)
                val vmLive = isVmRunning(selectedVm.state) || isVmTransitioning(selectedVm.state)

                // 1. Display & Refresh Rate
                item {
                    OxygenGroupedCard(
                        sectionTitle = "Display & Refresh Rate",
                        modifier = Modifier.oxygenEntranceReveal(index = 3, replayKey = "settings_display"),
                    ) {
                        OxygenSettingRow(
                            title = "Virtual Display Resolution",
                            subtitle = "Applied to SurfaceView compositor",
                            icon = Icons.Rounded.DisplaySettings,
                            iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                            trailingValue = "${selectedVm.resolutionWidth}×${selectedVm.resolutionHeight}",
                            showChevron = false,
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            resolutionPresets.forEach { preset ->
                                val isSelected = selectedVm.resolutionWidth == preset.width &&
                                    selectedVm.resolutionHeight == preset.height
                                SelectablePill(
                                    label = preset.label,
                                    selected = isSelected,
                                    accent = OxygenTheme.colors.oxygenBlue,
                                    onClick = {
                                        viewModel.updateDisplayConfig(
                                            vmId = selectedVm.id,
                                            width = preset.width,
                                            height = preset.height,
                                            dpi = selectedVm.dpi,
                                            fpsCap = selectedVm.fpsCap,
                                            message = if (vmLive) {
                                                "Resolution saved (${preset.label}) — restart VM to apply"
                                            } else {
                                                "Resolution set to ${preset.label}"
                                            },
                                        )
                                        if (vmLive) pendingRestartHint = true
                                    },
                                )
                            }
                        }

                        OxygenHairlineDivider()

                        OxygenSettingRow(
                            title = "Density (DPI)",
                            subtitle = "Controls UI scale inside guest Android",
                            trailingValue = "${selectedVm.dpi} dpi",
                            showChevron = false,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            dpiOptions.forEach { dpi ->
                                SelectablePill(
                                    label = "$dpi",
                                    selected = selectedVm.dpi == dpi,
                                    accent = OxygenTheme.colors.oxygenBlue,
                                    onClick = {
                                        viewModel.updateDisplayConfig(
                                            vmId = selectedVm.id,
                                            width = selectedVm.resolutionWidth,
                                            height = selectedVm.resolutionHeight,
                                            dpi = dpi,
                                            fpsCap = selectedVm.fpsCap,
                                            message = if (vmLive) {
                                                "DPI saved ($dpi) — restart VM to apply"
                                            } else {
                                                "DPI set to $dpi"
                                            },
                                        )
                                        if (vmLive) pendingRestartHint = true
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        OxygenHairlineDivider()

                        OxygenSettingRow(
                            title = "Refresh Rate Cap",
                            subtitle = "Target FPS pacing for guest surface",
                            trailingValue = "${selectedVm.fpsCap} Hz",
                            showChevron = false,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            refreshOptions.forEach { hz ->
                                SelectablePill(
                                    label = "$hz Hz",
                                    selected = selectedVm.fpsCap == hz,
                                    accent = OxygenTheme.colors.trinityEmerald,
                                    onClick = {
                                        viewModel.updateDisplayConfig(
                                            vmId = selectedVm.id,
                                            width = selectedVm.resolutionWidth,
                                            height = selectedVm.resolutionHeight,
                                            dpi = selectedVm.dpi,
                                            fpsCap = hz,
                                            message = if (vmLive) {
                                                "Refresh cap saved (${hz}Hz) — restart VM to apply"
                                            } else {
                                                "Refresh rate set to ${hz}Hz"
                                            },
                                        )
                                        if (vmLive) pendingRestartHint = true
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // 2. Trinity Engine Lab
                item {
                    var sliderRamMb by remember(selectedVm.id, selectedVm.allocatedRamMb) {
                        mutableFloatStateOf(selectedVm.allocatedRamMb.toFloat().coerceIn(4096f, 12288f))
                    }
                    LaunchedEffect(selectedVm.allocatedRamMb) {
                        sliderRamMb = selectedVm.allocatedRamMb.toFloat().coerceIn(4096f, 12288f)
                    }
                    val currentMode = parseTrinityMode(selectedVm.trinityMode)
                    val snappedPreview = ((sliderRamMb / 512f).roundToInt() * 512).coerceIn(4096, 12288)

                    OxygenGroupedCard(
                        sectionTitle = "Trinity Engine Lab",
                        modifier = Modifier.oxygenEntranceReveal(index = 4, replayKey = "settings_trinity"),
                    ) {
                        OxygenSettingRow(
                            title = "Scheduler Profile",
                            subtitle = "Balances CPU affinity, thermals & GPU frame pacing",
                            icon = Icons.Rounded.Speed,
                            iconBadgeColor = OxygenTheme.colors.trinityEmerald,
                            showChevron = false,
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TrinityMode.entries.forEach { mode ->
                                SelectablePill(
                                    label = mode.name.lowercase(Locale.US)
                                        .replaceFirstChar { it.uppercaseChar() },
                                    selected = currentMode == mode,
                                    accent = OxygenTheme.colors.trinityEmerald,
                                    onClick = {
                                        viewModel.updateTrinityMode(
                                            vmId = selectedVm.id,
                                            mode = mode,
                                            message = if (vmLive) {
                                                "Trinity Engine saved (${mode.name}) — restart VM to apply"
                                            } else {
                                                "Trinity Engine → ${mode.name}"
                                            },
                                        )
                                        if (vmLive) pendingRestartHint = true
                                    },
                                )
                            }
                        }

                        OxygenHairlineDivider()

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(OxygenTheme.colors.trinityEmerald),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Memory,
                                            contentDescription = null,
                                            tint = oxygenOnAccent(OxygenTheme.colors.trinityEmerald),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "Allocated RAM",
                                            style = OxygenTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                            color = OxygenTheme.colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "4096 MB – 12288 MB container pool",
                                            style = OxygenTheme.typography.bodySmall,
                                            color = OxygenTheme.colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                AnimatedRedOneCounter(
                                    text = "$snappedPreview MB",
                                    style = OxygenTheme.typography.titleSmall,
                                    baseColor = semanticEmerald,
                                    redColor = semanticRed,
                                )
                            }
                            Slider(
                                value = sliderRamMb,
                                onValueChange = { sliderRamMb = it },
                                onValueChangeFinished = {
                                    val snapped = ((sliderRamMb / 512f).roundToInt() * 512).coerceIn(4096, 12288)
                                    if (snapped != selectedVm.allocatedRamMb) {
                                        viewModel.updateAllocatedRam(
                                            vmId = selectedVm.id,
                                            ramMb = snapped,
                                            message = if (vmLive) {
                                                "Allocated RAM saved ($snapped MB) — restart VM to apply"
                                            } else {
                                                "Allocated RAM set to $snapped MB"
                                            },
                                        )
                                        if (vmLive) pendingRestartHint = true
                                    }
                                },
                                valueRange = 4096f..12288f,
                                steps = 15,
                                colors = SliderDefaults.colors(
                                    thumbColor = OxygenTheme.colors.trinityEmerald,
                                    activeTrackColor = OxygenTheme.colors.trinityEmerald,
                                    inactiveTrackColor = OxygenTheme.colors.secondaryContainer,
                                ),
                            )
                        }

                        OxygenHairlineDivider()

                        val gpuAvailable = gpuPackaged && gpuHostSupported
                        val gpuOn = gpuEnabledByVm[selectedVm.id] ?: gpuAvailable
                        OxygenSettingRow(
                            title = "Hardware GPU Acceleration (gfxstream)",
                            subtitle = when {
                                !gpuHostSupported -> "Requires Android 10+ (API 29+) for ASurfaceControl GPU output; using ANGLE/lavapipe"
                                !gpuPackaged -> "GPU stack binaries not packaged in this build; using software ANGLE"
                                gpuOn -> "Vulkan pass-through via vine_kumquat + zero-copy AHardwareBuffer"
                                else -> "Disabled — using CPU ANGLE/lavapipe software renderer"
                            },
                            icon = Icons.Rounded.Bolt,
                            iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                            checked = gpuOn && gpuAvailable,
                            enabled = gpuAvailable,
                            onCheckedChange = { enabled ->
                                viewModel.setVmGpuEnabled(
                                    vmId = selectedVm.id,
                                    enabled = enabled,
                                    message = if (vmLive) {
                                        "GPU mode saved (${if (enabled) "gfxstream Vulkan" else "software"}) — restart VM to apply"
                                    } else {
                                        "GPU acceleration ${if (enabled) "enabled (Vulkan gfxstream)" else "disabled (software)"}"
                                    },
                                )
                                if (vmLive) pendingRestartHint = true
                            },
                            switchActiveColor = OxygenTheme.colors.oxygenBlue,
                        )
                    }
                }

                // 3. Hardware Identity Spoofer
                item {
                    OxygenGroupedCard(
                        sectionTitle = "Hardware Identity Spoofer",
                        modifier = Modifier.oxygenEntranceReveal(index = 5, replayKey = "settings_spoofer"),
                    ) {
                        OxygenSettingRow(
                            title = "Active Device Identity",
                            subtitle = activeProfile.profileName,
                            icon = Icons.Rounded.Fingerprint,
                            iconBadgeColor = OxygenTheme.colors.signatureRed,
                            trailingValue = activeProfile.model,
                            showChevron = false,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "OnePlus 15" to HardwareSpoofPresets.ONEPLUS_15,
                                "OnePlus 13" to HardwareSpoofPresets.ONEPLUS_13,
                                "Pixel 9 Pro" to HardwareSpoofPresets.PIXEL_9_PRO,
                            ).forEach { (shortLabel, preset) ->
                                SelectablePill(
                                    label = shortLabel,
                                    selected = activeProfile.profileName == preset.profileName &&
                                        activeProfile.bootloaderSerial == preset.bootloaderSerial,
                                    accent = OxygenTheme.colors.signatureRed,
                                    onClick = { viewModel.applySpoofProfile(selectedVm.id, preset) },
                                )
                            }
                        }

                        OxygenHairlineDivider()

                        OxygenSettingRow(
                            title = "Randomize Fingerprint",
                            subtitle = "Generate unique flagship build.prop & serial",
                            icon = Icons.Rounded.Shuffle,
                            iconBadgeColor = Color(0xFF8B5CF6),
                            onClick = {
                                val randomized = HardwareSpoofPresets.generateCustomRandomizedProfile(
                                    seed = System.currentTimeMillis(),
                                )
                                viewModel.applySpoofProfile(selectedVm.id, randomized)
                            },
                        )

                        OxygenHairlineDivider()

                        OxygenSettingRow(
                            title = "Live build.prop Preview",
                            subtitle = if (showBuildPropPreview) "Tap to collapse" else "Tap to inspect overlay keys",
                            icon = Icons.Rounded.Terminal,
                            iconBadgeColor = OxygenTheme.colors.secondaryContainer,
                            iconTint = OxygenTheme.colors.textPrimary,
                            onClick = { showBuildPropPreview = !showBuildPropPreview },
                        )

                        AnimatedVisibility(
                            visible = showBuildPropPreview,
                            enter = expandVertically(animationSpec = snappySpring()) + fadeIn(),
                            exit = shrinkVertically(animationSpec = snappySpring()) + fadeOut(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val buildPropText = remember(activeProfile) { activeProfile.toBuildPropBlock() }
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isDark) Color(0xFF0A0A0D) else Color(0xFFF2F2F6),
                                ) {
                                    SelectionContainer {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 260.dp)
                                                .verticalScroll(rememberScrollState())
                                                .horizontalScroll(rememberScrollState())
                                                .padding(12.dp),
                                        ) {
                                            Text(
                                                text = buildPropText,
                                                style = OxygenTheme.typography.bodySmall.copy(
                                                    fontFamily = ConcordeMonoFontFamily,
                                                ),
                                                color = OxygenTheme.colors.textSecondary,
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    val copyInteraction = remember { MutableInteractionSource() }
                                    Surface(
                                        color = if (buildPropCopied) {
                                            OxygenTheme.colors.trinityEmerald.copy(alpha = 0.16f)
                                        } else {
                                            OxygenTheme.colors.secondaryContainer
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .oxygenPressScale(copyInteraction, pressedScale = 0.94f)
                                            .clip(CircleShape)
                                            .clickable(
                                                interactionSource = copyInteraction,
                                                indication = null,
                                            ) {
                                                clipboardManager.setText(AnnotatedString(buildPropText))
                                                buildPropCopied = true
                                                viewModel.showToast("Copied build.prop overlay")
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (buildPropCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                                contentDescription = null,
                                                tint = if (buildPropCopied) semanticEmerald else semanticBlue,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                text = if (buildPropCopied) "Copied!" else "Copy build.prop",
                                                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (buildPropCopied) semanticEmerald else OxygenTheme.colors.textPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Superuser & Stealth Isolation
                item {
                    OxygenGroupedCard(
                        sectionTitle = "Superuser & Stealth Isolation",
                        modifier = Modifier.oxygenEntranceReveal(index = 6, replayKey = "settings_root"),
                    ) {
                        OxygenSettingRow(
                            title = "concorde-sud Root Access",
                            subtitle = "Bridge container su daemon to Fluid Cloud approval",
                            icon = Icons.Rounded.Security,
                            iconBadgeColor = OxygenTheme.colors.signatureRed,
                            checked = selectedVm.rootEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.setRootEnabled(
                                    vmId = selectedVm.id,
                                    enabled = enabled,
                                    stealthUnmount = if (enabled) selectedVm.stealthUnmount else false,
                                )
                            },
                            switchActiveColor = OxygenTheme.colors.signatureRed,
                        )

                        OxygenHairlineDivider(startIndent = 50.dp)

                        OxygenSettingRow(
                            title = "Stealth Unmount",
                            subtitle = "Hide su mounts & overlays from guest root detectors",
                            icon = Icons.Rounded.VisibilityOff,
                            iconBadgeColor = OxygenTheme.colors.warningAmber,
                            checked = selectedVm.stealthUnmount,
                            enabled = selectedVm.rootEnabled,
                            onCheckedChange = { stealth ->
                                viewModel.setRootEnabled(
                                    vmId = selectedVm.id,
                                    enabled = selectedVm.rootEnabled,
                                    stealthUnmount = stealth,
                                )
                            },
                            switchActiveColor = OxygenTheme.colors.warningAmber,
                        )

                        OxygenHairlineDivider(startIndent = 50.dp)

                        OxygenSettingRow(
                            title = "Test Fluid Cloud Root Prompt",
                            subtitle = "Send a simulated 'su -c id' grant request",
                            icon = Icons.Rounded.Fingerprint,
                            iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                            onClick = { viewModel.triggerSimulatedRootPrompt(selectedVm.id) },
                        )
                    }
                }
            }

            // 5. Android 12–16 Phantom Process Killer Helper
            item {
                OxygenGroupedCard(
                    sectionTitle = "Host Diagnostics • Android 12–16",
                    modifier = Modifier.oxygenEntranceReveal(index = 7, replayKey = "settings_diag"),
                ) {
                    OxygenSettingRow(
                        title = "Phantom Process Killer Helper",
                        subtitle = "Prevent Android from terminating background VM child processes (Signal 9)",
                        icon = Icons.Rounded.BugReport,
                        iconBadgeColor = OxygenTheme.colors.warningAmber,
                        trailingValue = "Fix Guide",
                        onClick = { viewModel.setAdbHelperSheetVisible(true) },
                    )
                }
            }
        }
    }

    if (uiState.showAdbHelperSheet) {
        PhantomKillerAdbBottomSheet(
            commands = viewModel.adbCommands,
            onCopy = { label, _ ->
                viewModel.showToast("Copied $label")
            },
            onDismiss = { viewModel.setAdbHelperSheetVisible(false) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhantomKillerAdbBottomSheet(
    commands: List<String>,
    onCopy: (label: String, text: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboardManager = LocalClipboardManager.current
    val isDark = OxygenTheme.colors.isDark
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    var copiedKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedKey) {
        if (copiedKey != null) {
            delay(1_800L)
            copiedKey = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = OxygenTheme.colors.elevatedCard,
        contentColor = OxygenTheme.colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.warningAmber.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = semanticAmber,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Phantom Process Killer Helper",
                        style = OxygenTheme.typography.titleLarge,
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Run once via Wireless ADB on Android 12–16",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
            }

            Text(
                text = "Android's ActivityManager kills child processes once more than 32 phantom processes run (Signal 9). Tap any command below to copy and execute it over Wireless Debugging or a desktop ADB shell:",
                style = OxygenTheme.typography.bodySmall,
                color = OxygenTheme.colors.textSecondary,
            )

            commands.forEachIndexed { index, cmd ->
                val key = "cmd_$index"
                val isCopied = copiedKey == key
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    color = if (isDark) Color(0xFF0C0C10) else Color(0xFFF1F1F5),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenPressScale(interaction, pressedScale = 0.98f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(interactionSource = interaction, indication = null) {
                            clipboardManager.setText(AnnotatedString(cmd))
                            copiedKey = key
                            onCopy("command ${index + 1}", cmd)
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                Text(
                                    text = cmd,
                                    style = OxygenTheme.typography.bodySmall.copy(
                                        fontFamily = ConcordeMonoFontFamily,
                                    ),
                                    color = OxygenTheme.colors.textPrimary,
                                    softWrap = false,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isCopied) {
                                        OxygenTheme.colors.trinityEmerald.copy(alpha = 0.16f)
                                    } else {
                                        Color.Transparent
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = if (isCopied) "Copied" else "Copy Command",
                                tint = if (isCopied) semanticEmerald else OxygenTheme.colors.signatureRed,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            val allCopied = copiedKey == "all"
            val copyAllInteraction = remember { MutableInteractionSource() }
            Button(
                onClick = {
                    val joined = commands.joinToString("\n")
                    clipboardManager.setText(AnnotatedString(joined))
                    copiedKey = "all"
                    onCopy("all ADB commands", joined)
                },
                interactionSource = copyAllInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .oxygenPressScale(copyAllInteraction, pressedScale = 0.97f),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (allCopied) {
                        OxygenTheme.colors.trinityEmerald
                    } else {
                        OxygenTheme.colors.signatureRed
                    },
                    contentColor = if (allCopied) {
                        oxygenOnAccent(OxygenTheme.colors.trinityEmerald)
                    } else {
                        Color.White
                    },
                ),
            ) {
                Icon(
                    imageVector = if (allCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (allCopied) "Copied All Commands!" else "Copy All Commands",
                    style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

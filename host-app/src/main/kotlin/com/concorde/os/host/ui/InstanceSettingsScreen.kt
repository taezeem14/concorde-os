package com.concorde.os.host.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DisplaySettings
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FontDownload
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.TrinityMode
import java.util.Locale
import kotlin.math.roundToInt

private data class DisplayPreset(
    val label: String,
    val width: Int,
    val height: Int,
)

@Composable
fun InstanceSettingsScreen(
    viewModel: ConcordeHostViewModel,
    uiState: HostUiState,
    instances: List<VmInstanceEntity>,
    selectedVm: VmInstanceEntity?,
    hasFluidPill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val topPadding = if (hasFluidPill) 60.dp else 14.dp
    var showBuildPropPreview by remember { mutableStateOf(true) }

    val resolutionPresets = remember {
        listOf(
            DisplayPreset("1080×2400", 1080, 2400),
            DisplayPreset("1440×3168", 1440, 3168),
            DisplayPreset("720×1600", 720, 1600),
        )
    }
    val dpiOptions = remember { listOf(360, 420, 480, 560) }
    val refreshOptions = remember { listOf(60, 90, 120) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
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
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Settings",
                        style = OxygenTheme.typography.headlineLarge,
                        color = OxygenTheme.colors.textPrimary,
                    )
                    Text(
                        text = if (selectedVm != null) {
                            "Configuring ${selectedVm.name} • OxygenOS 16 Parity"
                        } else {
                            "Global Host Preferences & Diagnostics"
                        },
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
            }

            // Instance selector chips when multiple VMs exist
            if (instances.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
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

            // Appearance & Flux Themes 2.0 (global host controls)
            item {
                OxygenGroupedCard(sectionTitle = "Appearance & Flux Themes 2.0") {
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

                // 1. Display & Refresh Rate
                item {
                    OxygenGroupedCard(sectionTitle = "Display & Refresh Rate") {
                        OxygenSettingRow(
                            title = "Virtual Display Resolution",
                            subtitle = "Applied to SurfaceView compositor",
                            icon = Icons.Rounded.DisplaySettings,
                            iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                            trailingValue = "${selectedVm.resolutionWidth}×${selectedVm.resolutionHeight}",
                            showChevron = false,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            resolutionPresets.forEach { preset ->
                                val isSelected = selectedVm.resolutionWidth == preset.width &&
                                    selectedVm.resolutionHeight == preset.height
                                SelectablePill(
                                    label = preset.label,
                                    selected = isSelected,
                                    accent = OxygenTheme.colors.oxygenBlue,
                                    onClick = {
                                        viewModel.updateInstance(
                                            selectedVm.copy(
                                                resolutionWidth = preset.width,
                                                resolutionHeight = preset.height,
                                            ),
                                            message = "Resolution set to ${preset.label}",
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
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
                                        viewModel.updateInstance(
                                            selectedVm.copy(dpi = dpi),
                                            message = "DPI set to $dpi",
                                        )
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
                                        viewModel.updateInstance(
                                            selectedVm.copy(fpsCap = hz),
                                            message = "Refresh rate set to ${hz}Hz",
                                        )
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

                    OxygenGroupedCard(sectionTitle = "Trinity Engine Lab") {
                        OxygenSettingRow(
                            title = "Scheduler Profile",
                            subtitle = "Balances CPU affinity, thermals & GPU frame pacing",
                            icon = Icons.Rounded.Speed,
                            iconBadgeColor = OxygenTheme.colors.trinityEmerald,
                            showChevron = false,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TrinityMode.entries.forEach { mode ->
                                SelectablePill(
                                    label = mode.name.lowercase(Locale.US)
                                        .replaceFirstChar { it.uppercaseChar() },
                                    selected = currentMode == mode,
                                    accent = OxygenTheme.colors.trinityEmerald,
                                    onClick = {
                                        viewModel.updateInstance(
                                            selectedVm.copy(trinityMode = mode.name),
                                            message = "Trinity Engine → ${mode.name}",
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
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
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "Allocated RAM",
                                            style = OxygenTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                            color = OxygenTheme.colors.textPrimary,
                                        )
                                        Text(
                                            text = "4096 MB – 12288 MB container pool",
                                            style = OxygenTheme.typography.bodySmall,
                                            color = OxygenTheme.colors.textSecondary,
                                        )
                                    }
                                }
                                RedOneText(
                                    text = "${((sliderRamMb / 512f).roundToInt() * 512)} MB",
                                    style = OxygenTheme.typography.titleSmall,
                                    baseColor = OxygenTheme.colors.trinityEmerald,
                                    redColor = OxygenTheme.colors.signatureRed,
                                )
                            }
                            Slider(
                                value = sliderRamMb,
                                onValueChange = { sliderRamMb = it },
                                onValueChangeFinished = {
                                    val snapped = ((sliderRamMb / 512f).roundToInt() * 512).coerceIn(4096, 12288)
                                    if (snapped != selectedVm.allocatedRamMb) {
                                        viewModel.updateInstance(
                                            selectedVm.copy(allocatedRamMb = snapped),
                                            message = "Allocated RAM set to $snapped MB",
                                        )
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
                    }
                }

                // 3. Hardware Identity Spoofer
                item {
                    OxygenGroupedCard(sectionTitle = "Hardware Identity Spoofer") {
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
                                    selected = activeProfile.model == preset.model &&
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

                        AnimatedVisibility(visible = showBuildPropPreview) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = if (OxygenTheme.colors.isDark) Color(0xFF0A0A0D) else Color(0xFFF2F2F6),
                            ) {
                                Text(
                                    text = activeProfile.toBuildPropBlock(),
                                    style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = OxygenTheme.colors.textSecondary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp),
                                )
                            }
                        }
                    }
                }

                // 4. Superuser & Stealth Isolation
                item {
                    OxygenGroupedCard(sectionTitle = "Superuser & Stealth Isolation") {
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
                OxygenGroupedCard(sectionTitle = "Host Diagnostics • Android 12–16") {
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
            onCopy = { label, text ->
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.warningAmber.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = OxygenTheme.colors.warningAmber,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "Phantom Process Killer Helper",
                        style = OxygenTheme.typography.titleLarge,
                        color = OxygenTheme.colors.textPrimary,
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
                Surface(
                    color = if (OxygenTheme.colors.isDark) Color(0xFF0C0C10) else Color(0xFFF1F1F5),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            clipboardManager.setText(AnnotatedString(cmd))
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
                        Text(
                            text = cmd,
                            style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy Command",
                            tint = OxygenTheme.colors.signatureRed,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Button(
                onClick = {
                    val joined = commands.joinToString("\n")
                    clipboardManager.setText(AnnotatedString(joined))
                    onCopy("all ADB commands", joined)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxygenTheme.colors.signatureRed,
                    contentColor = Color.White,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Copy All Commands",
                    style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

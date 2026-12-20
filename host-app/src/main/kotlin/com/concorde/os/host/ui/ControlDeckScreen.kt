package com.concorde.os.host.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.OxygenBentoTile
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.RefractiveRingUnlock
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.OnePlusClockText
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.host.data.SnapshotEntity
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import com.concorde.os.protocol.FluidCloudSnapshot
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.HardwareSpoofProfile
import com.concorde.os.protocol.TrinityMode
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlDeckScreen(
    viewModel: ConcordeHostViewModel,
    uiState: HostUiState,
    instances: List<VmInstanceEntity>,
    fluidCloud: FluidCloudSnapshot,
    liveTelemetry: Map<String, TrinityTelemetryEvent>,
    modifier: Modifier = Modifier,
) {
    val hasFluidPill = fluidCloud.primaryAlert != null
    val topPadding = if (hasFluidPill) 60.dp else 14.dp

    var currentTimeText by remember { mutableStateOf(formatNowClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTimeText = formatNowClock()
            delay(15_000L)
        }
    }

    val runningCount = remember(instances) { instances.count { isVmRunning(it.state) } }
    val totalRamMb = remember(instances) { instances.sumOf { it.allocatedRamMb } }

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header + quick OLED/Light & Flux font toggles
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        RedOneText(
                            text = "ConcordeOS",
                            style = OxygenTheme.typography.headlineLarge,
                            baseColor = OxygenTheme.colors.textPrimary,
                        )
                        RedOneText(
                            text = "OxygenOS 16 • Hypervisor Deck",
                            style = OxygenTheme.typography.labelMedium,
                            baseColor = OxygenTheme.colors.textSecondary,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeaderIconChip(
                            icon = Icons.Rounded.FontDownload,
                            contentDescription = "Toggle Flux Serif Clock",
                            active = uiState.fluxClockFont == FluxClockFontStyle.FLUX_SERIF,
                            onClick = viewModel::toggleFluxClockFont,
                        )
                        HeaderIconChip(
                            icon = if (uiState.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "Toggle OLED Dark / Ceramic Light",
                            active = !uiState.darkTheme,
                            onClick = viewModel::toggleDarkTheme,
                        )
                        Surface(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { viewModel.setNewInstanceSheetVisible(true) },
                            color = OxygenTheme.colors.signatureRed,
                            shape = CircleShape,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "New VM Instance",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Hero Flux Clock + Hypervisor summary bento strip
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = OxygenShapes.bentoShape,
                    color = OxygenTheme.colors.elevatedCard,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        OxygenTheme.colors.signatureRed.copy(alpha = if (OxygenTheme.colors.isDark) 0.16f else 0.08f),
                                        Color.Transparent,
                                    ),
                                    radius = 540f,
                                ),
                            )
                            .padding(20.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                OnePlusClockText(
                                    timeText = currentTimeText,
                                    fontSize = 48.sp,
                                    fontWeight = FontWeight.Light,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (uiState.fluxClockFont == FluxClockFontStyle.FLUX_SERIF) {
                                        "Flux Serif • Break Mach"
                                    } else {
                                        "One Sans • ARM64 Container Host"
                                    },
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textSecondary,
                                )
                            }

                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusPillBadge(
                                    text = "$runningCount / ${instances.size} Live",
                                    accent = if (runningCount > 0) {
                                        OxygenTheme.colors.trinityEmerald
                                    } else {
                                        OxygenTheme.colors.textTertiary
                                    },
                                    icon = Icons.Rounded.Bolt,
                                )
                                StatusPillBadge(
                                    text = "${totalRamMb / 1024} GB Pool",
                                    accent = OxygenTheme.colors.oxygenBlue,
                                    icon = Icons.Rounded.Memory,
                                )
                            }
                        }
                    }
                }
            }

            // Compact 2x2 Bento quick-metrics row
            item {
                val primaryVm = viewModel.resolveActiveVm(instances)
                val primaryTelemetry = primaryVm?.let { liveTelemetry[it.id] }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OxygenSpacing.cardGap),
                ) {
                    OxygenBentoTile(
                        label = "Trinity FPS",
                        value = "${primaryTelemetry?.fps ?: primaryVm?.fpsCap ?: 120} Hz",
                        subtitle = if (primaryTelemetry != null) {
                            String.format(Locale.US, "%.1f ms frame", primaryTelemetry.frameTimeMs)
                        } else {
                            "Adaptive cap"
                        },
                        icon = Icons.Rounded.Speed,
                        accentColor = OxygenTheme.colors.trinityEmerald,
                        progress = if (primaryTelemetry != null) {
                            (primaryTelemetry.fps.toFloat() / 120f).coerceIn(0f, 1f)
                        } else {
                            1f
                        },
                        modifier = Modifier.weight(1f),
                    )
                    OxygenBentoTile(
                        label = "Root Engine",
                        value = if (primaryVm?.rootEnabled == true) "concorde-sud" else "Isolated",
                        subtitle = if (primaryVm?.stealthUnmount == true) {
                            "Stealth Unmount ON"
                        } else {
                            "Fluid Cloud prompt"
                        },
                        icon = Icons.Rounded.Security,
                        accentColor = OxygenTheme.colors.signatureRed,
                        useRedOneValue = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            primaryVm?.let {
                                viewModel.triggerSimulatedRootPrompt(it.id)
                            }
                        },
                    )
                }
            }

            // Section header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Virtual Instances",
                        style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = OxygenTheme.colors.textPrimary,
                    )
                    Text(
                        text = "+ New Instance",
                        style = OxygenTheme.typography.labelLarge,
                        color = OxygenTheme.colors.signatureRed,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { viewModel.setNewInstanceSheetVisible(true) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            if (instances.isEmpty()) {
                item {
                    OxygenGroupedCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Smartphone,
                                contentDescription = null,
                                tint = OxygenTheme.colors.textTertiary,
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Initializing ConcordeOS Container...",
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Tap + New Instance to provision another isolated ARM64 VM.",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                items(instances, key = { it.id }) { vm ->
                    VmInstanceCard(
                        vm = vm,
                        selected = vm.id == uiState.selectedVmId,
                        telemetry = liveTelemetry[vm.id],
                        onSelect = { viewModel.selectVm(vm.id) },
                        onBootOrEnter = {
                            if (isVmRunning(vm.state)) {
                                viewModel.openViewportFor(vm.id)
                            } else {
                                viewModel.bootInstance(vm.id, openViewport = true)
                            }
                        },
                        onStop = { viewModel.stopInstance(vm.id) },
                        onSnapshot = { viewModel.openSnapshotSheet(vm.id) },
                        onConfigure = { viewModel.openSettingsFor(vm.id) },
                    )
                }
            }
        }
    }

    // "+ New Instance" modal sheet
    if (uiState.showNewInstanceSheet) {
        NewInstanceModalSheet(
            suggestedIndex = instances.size + 1,
            onDismiss = { viewModel.setNewInstanceSheetVisible(false) },
            onCreate = { name, mode, ramMb, fpsCap, preset ->
                viewModel.createInstance(
                    name = name,
                    trinityMode = mode,
                    ramMb = ramMb,
                    fpsCap = fpsCap,
                    preset = preset,
                )
            },
        )
    }

    // Snapshot Manager modal sheet
    uiState.snapshotSheetVmId?.let { vmId ->
        val targetVm = instances.firstOrNull { it.id == vmId }
        if (targetVm != null) {
            SnapshotManagerSheet(
                vm = targetVm,
                viewModel = viewModel,
                onDismiss = viewModel::closeSnapshotSheet,
                onSelectRestore = { snapshot -> viewModel.requestRestoreSnapshot(snapshot) },
            )
        }
    }

    // Encrypted / Standard Snapshot Restore dialog with RefractiveRingUnlock
    uiState.pendingRestoreSnapshot?.let { snapshot ->
        RestoreSnapshotRefractiveDialog(
            snapshot = snapshot,
            onConfirmRestore = { passphrase -> viewModel.restoreSnapshot(snapshot, passphrase) },
            onDismiss = viewModel::dismissRestoreDialog,
        )
    }
}

@Composable
private fun VmInstanceCard(
    vm: VmInstanceEntity,
    selected: Boolean,
    telemetry: TrinityTelemetryEvent?,
    onSelect: () -> Unit,
    onBootOrEnter: () -> Unit,
    onStop: () -> Unit,
    onSnapshot: () -> Unit,
    onConfigure: () -> Unit,
) {
    val running = isVmRunning(vm.state)
    val transitioning = isVmTransitioning(vm.state)
    val profile = remember(vm.spoofProfileJson) { parseSpoofProfileOrDefault(vm.spoofProfileJson) }

    // Smooth local 1Hz uptime counter when running
    var liveUptimeSeconds by remember(vm.id, vm.uptimeSeconds, running) {
        mutableLongStateOf(vm.uptimeSeconds)
    }
    LaunchedEffect(vm.id, running, vm.uptimeSeconds) {
        liveUptimeSeconds = vm.uptimeSeconds
        while (running) {
            delay(1_000L)
            liveUptimeSeconds += 1L
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "VmStatePulse_${vm.id}")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "PulseDotAlpha",
    )

    val stateColor = when {
        running -> OxygenTheme.colors.trinityEmerald
        transitioning -> OxygenTheme.colors.warningAmber
        else -> OxygenTheme.colors.textTertiary
    }

    val cardBorder = if (selected) {
        OxygenTheme.colors.signatureRed.copy(alpha = 0.45f)
    } else {
        Color.Transparent
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(OxygenShapes.bentoShape)
            .border(width = 1.dp, color = cardBorder, shape = OxygenShapes.bentoShape)
            .clickable(onClick = onSelect),
        shape = OxygenShapes.bentoShape,
        color = OxygenTheme.colors.elevatedCard,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top Row: Name + state + live RedOne uptime counter
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    stateColor.copy(alpha = if (running || transitioning) pulseAlpha else 1f),
                                ),
                        )
                        Text(
                            text = vm.name,
                            style = OxygenTheme.typography.titleLarge,
                            color = OxygenTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RedOneText(
                            text = vm.romVersion,
                            style = OxygenTheme.typography.labelSmall,
                            baseColor = OxygenTheme.colors.textSecondary,
                        )
                        Text(
                            text = "•",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textTertiary,
                        )
                        Text(
                            text = vm.state.uppercase(Locale.US),
                            style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = stateColor,
                        )
                    }
                }

                // Live RedOne uptime counter
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "UPTIME",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textTertiary,
                    )
                    RedOneText(
                        text = formatUptimeHms(liveUptimeSeconds),
                        style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        baseColor = OxygenTheme.colors.textPrimary,
                    )
                }
            }

            // Trinity Engine live chips (#1DB954 emerald accent)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val cpuText = if (telemetry != null) {
                    "CPU ${telemetry.cpuPercent.roundToInt()}%"
                } else {
                    vm.trinityMode.uppercase(Locale.US)
                }
                val ramText = if (telemetry != null) {
                    "${telemetry.usedRamMb / 1024}/${telemetry.allocatedRamMb / 1024} GB (+${telemetry.virtualRamMb / 1024}v)"
                } else {
                    "${vm.allocatedRamMb} MB RAM"
                }
                val fpsText = "${telemetry?.fps ?: vm.fpsCap} FPS"

                TelemetryChip(text = cpuText, accent = OxygenTheme.colors.trinityEmerald)
                TelemetryChip(text = ramText, accent = OxygenTheme.colors.trinityEmerald)
                TelemetryChip(text = fpsText, accent = OxygenTheme.colors.trinityEmerald)
                if (telemetry != null) {
                    TelemetryChip(
                        text = String.format(Locale.US, "%.0f°C", telemetry.thermalCelsius),
                        accent = if (telemetry.thermalCelsius >= 44f) {
                            OxygenTheme.colors.warningAmber
                        } else {
                            OxygenTheme.colors.oxygenBlue
                        },
                    )
                }
            }

            // Security & identity badge row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (vm.rootEnabled) {
                    StatusPillBadge(
                        text = "Root • concorde-sud",
                        accent = OxygenTheme.colors.signatureRed,
                        icon = Icons.Rounded.Security,
                    )
                }
                if (vm.stealthUnmount) {
                    StatusPillBadge(
                        text = "Stealth Unmount",
                        accent = OxygenTheme.colors.warningAmber,
                        icon = Icons.Rounded.VisibilityOff,
                    )
                }
                StatusPillBadge(
                    text = "${profile.manufacturer} ${profile.model}",
                    accent = OxygenTheme.colors.oxygenBlue,
                    icon = Icons.Rounded.Smartphone,
                )
            }

            OxygenHairlineDivider()

            // Action row: Boot / Enter Viewport, Snapshot, Configure, optional Stop
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onBootOrEnter,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) {
                            OxygenTheme.colors.trinityEmerald
                        } else {
                            OxygenTheme.colors.signatureRed
                        },
                        contentColor = if (running) Color.Black else Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = if (running) Icons.Rounded.Smartphone else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (running) "Enter Viewport" else "Boot VM",
                        style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                }

                if (running || transitioning) {
                    ActionIconButton(
                        icon = Icons.Rounded.Stop,
                        contentDescription = "Stop VM",
                        tint = OxygenTheme.colors.signatureRed,
                        onClick = onStop,
                    )
                }

                ActionIconButton(
                    icon = Icons.Rounded.History,
                    contentDescription = "Snapshots",
                    tint = OxygenTheme.colors.textPrimary,
                    onClick = onSnapshot,
                )

                ActionIconButton(
                    icon = Icons.Rounded.Tune,
                    contentDescription = "Configure",
                    tint = OxygenTheme.colors.textPrimary,
                    onClick = onConfigure,
                )
            }
        }
    }
}

@Composable
private fun HeaderIconChip(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        color = if (active) {
            OxygenTheme.colors.signatureRed.copy(alpha = 0.16f)
        } else {
            OxygenTheme.colors.elevatedCard
        },
        shape = CircleShape,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) OxygenTheme.colors.signatureRed else OxygenTheme.colors.textPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun ActionIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        color = OxygenTheme.colors.secondaryContainer,
        shape = CircleShape,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun TelemetryChip(
    text: String,
    accent: Color,
) {
    Surface(
        color = accent.copy(alpha = if (OxygenTheme.colors.isDark) 0.14f else 0.12f),
        shape = CircleShape,
    ) {
        RedOneText(
            text = text,
            style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            baseColor = accent,
            redColor = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
internal fun StatusPillBadge(
    text: String,
    accent: Color,
    icon: ImageVector? = null,
) {
    Surface(
        color = accent.copy(alpha = if (OxygenTheme.colors.isDark) 0.15f else 0.11f),
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = accent,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewInstanceModalSheet(
    suggestedIndex: Int,
    onDismiss: () -> Unit,
    onCreate: (name: String, mode: TrinityMode, ramMb: Int, fpsCap: Int, preset: HardwareSpoofProfile) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("ConcordeOS VM $suggestedIndex") }
    var selectedMode by remember { mutableStateOf(TrinityMode.PERFORMANCE) }
    var ramMb by remember { mutableFloatStateOf(6144f) }
    var fpsCap by remember { mutableIntStateOf(120) }
    var selectedPreset by remember { mutableStateOf(HardwareSpoofPresets.ONEPLUS_15) }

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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RedOneText(
                text = "New ConcordeOS 16 Instance",
                style = OxygenTheme.typography.headlineSmall,
                baseColor = OxygenTheme.colors.textPrimary,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Instance Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = oxygenTextFieldColors(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Trinity Engine Profile",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TrinityMode.entries.forEach { mode ->
                        SelectablePill(
                            label = mode.name.lowercase(Locale.US)
                                .replaceFirstChar { it.uppercaseChar() },
                            selected = mode == selectedMode,
                            accent = OxygenTheme.colors.trinityEmerald,
                            onClick = { selectedMode = mode },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Allocated RAM",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                    )
                    RedOneText(
                        text = "${((ramMb / 512f).roundToInt() * 512)} MB",
                        style = OxygenTheme.typography.labelLarge,
                        baseColor = OxygenTheme.colors.textPrimary,
                    )
                }
                Slider(
                    value = ramMb,
                    onValueChange = { ramMb = it },
                    valueRange = 4096f..12288f,
                    steps = 15,
                    colors = SliderDefaults.colors(
                        thumbColor = OxygenTheme.colors.signatureRed,
                        activeTrackColor = OxygenTheme.colors.signatureRed,
                        inactiveTrackColor = OxygenTheme.colors.secondaryContainer,
                    ),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Refresh Rate Cap",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(60, 90, 120).forEach { hz ->
                        SelectablePill(
                            label = "$hz Hz",
                            selected = fpsCap == hz,
                            accent = OxygenTheme.colors.oxygenBlue,
                            onClick = { fpsCap = hz },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Hardware Identity Preset",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HardwareSpoofPresets.ALL_PRESETS.forEach { preset ->
                        SelectablePill(
                            label = preset.profileName,
                            selected = selectedPreset.model == preset.model,
                            accent = OxygenTheme.colors.signatureRed,
                            onClick = { selectedPreset = preset },
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val snappedRam = ((ramMb / 512f).roundToInt() * 512).coerceIn(4096, 12288)
                    onCreate(name, selectedMode, snappedRam, fpsCap, selectedPreset)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxygenTheme.colors.signatureRed,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = "Provision Instance",
                    style = OxygenTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnapshotManagerSheet(
    vm: VmInstanceEntity,
    viewModel: ConcordeHostViewModel,
    onDismiss: () -> Unit,
    onSelectRestore: (SnapshotEntity) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snapshotsFlow = remember(vm.id) { viewModel.observeSnapshots(vm.id) }
    val snapshots by snapshotsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var label by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text(
                    text = "Snapshots • ${vm.name}",
                    style = OxygenTheme.typography.headlineSmall,
                    color = OxygenTheme.colors.textPrimary,
                )
                Text(
                    text = "Optional Argon2id + AES-256-GCM encrypted backup vault",
                    style = OxygenTheme.typography.bodySmall,
                    color = OxygenTheme.colors.textSecondary,
                )
            }

            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Snapshot Label") },
                placeholder = { Text("e.g. Clean OxygenOS 16 Base") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = oxygenTextFieldColors(),
            )

            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text("Argon2id Passphrase (Optional)") },
                placeholder = { Text("Leave blank for unencrypted archive") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (passphrase.isNotEmpty()) {
                            OxygenTheme.colors.signatureRed
                        } else {
                            OxygenTheme.colors.textTertiary
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = oxygenTextFieldColors(),
            )

            Button(
                onClick = {
                    viewModel.createSnapshot(vm.id, label, passphrase)
                    label = ""
                    passphrase = ""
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
                    imageVector = Icons.Rounded.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (passphrase.isNotEmpty()) "Create Encrypted Snapshot" else "Create Snapshot",
                    style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }

            OxygenHairlineDivider()

            Text(
                text = "Saved Snapshots (${snapshots.size})",
                style = OxygenTheme.typography.labelMedium,
                color = OxygenTheme.colors.textSecondary,
            )

            if (snapshots.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No snapshots saved for this instance yet.",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textTertiary,
                    )
                }
            } else {
                snapshots.take(6).forEach { snap ->
                    Surface(
                        color = OxygenTheme.colors.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (snap.encrypted) Icons.Rounded.Lock else Icons.Rounded.History,
                                contentDescription = null,
                                tint = if (snap.encrypted) {
                                    OxygenTheme.colors.signatureRed
                                } else {
                                    OxygenTheme.colors.oxygenBlue
                                },
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = snap.label,
                                    style = OxygenTheme.typography.titleSmall,
                                    color = OxygenTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatByteCount(snap.sizeBytes)} • ${formatShortTimestamp(snap.createdAtMs)} • ${snap.sha256.take(8)}",
                                    style = OxygenTheme.typography.labelSmall,
                                    color = OxygenTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = OxygenTheme.colors.signatureRed.copy(alpha = 0.16f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onSelectRestore(snap) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Restore,
                                        contentDescription = null,
                                        tint = OxygenTheme.colors.signatureRed,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "Restore",
                                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = OxygenTheme.colors.signatureRed,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RestoreSnapshotRefractiveDialog(
    snapshot: SnapshotEntity,
    onConfirmRestore: (passphrase: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    val readyToUnlock = !snapshot.encrypted || passphrase.isNotEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        OxygenGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = OxygenShapes.bentoShape,
            blurRadius = 32.dp,
            glassColor = if (OxygenTheme.colors.isDark) Color(0xF0141418) else Color(0xF5FFFFFF),
            specularBorderColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.4f),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (snapshot.encrypted) "Unlock Encrypted Snapshot" else "Confirm Snapshot Restore",
                    style = OxygenTheme.typography.headlineSmall,
                    color = OxygenTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${snapshot.label} • ${formatByteCount(snapshot.sizeBytes)}",
                    style = OxygenTheme.typography.bodySmall,
                    color = OxygenTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                if (snapshot.encrypted) {
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Argon2id Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = oxygenTextFieldColors(),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                RefractiveRingUnlock(
                    onUnlocked = { onConfirmRestore(passphrase) },
                    label = if (readyToUnlock) {
                        "Hold to Decrypt & Restore"
                    } else {
                        "Enter Passphrase Above"
                    },
                    enabled = readyToUnlock,
                    holdDurationMs = 820,
                    accentColor = OxygenTheme.colors.signatureRed,
                    sensorSize = 82.dp,
                )

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Cancel",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SelectablePill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(CircleShape)
            .border(
                width = 1.dp,
                color = if (selected) accent else OxygenTheme.colors.hairlineDivider,
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.16f) else OxygenTheme.colors.secondaryContainer,
        shape = CircleShape,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = OxygenTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) accent else OxygenTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun oxygenTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = OxygenTheme.colors.signatureRed,
    unfocusedBorderColor = OxygenTheme.colors.hairlineDivider,
    focusedLabelColor = OxygenTheme.colors.signatureRed,
    unfocusedLabelColor = OxygenTheme.colors.textSecondary,
    focusedTextColor = OxygenTheme.colors.textPrimary,
    unfocusedTextColor = OxygenTheme.colors.textPrimary,
    cursorColor = OxygenTheme.colors.signatureRed,
)

private fun formatNowClock(): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.US)
    return sdf.format(Date())
}

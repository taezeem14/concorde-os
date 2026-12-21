package com.concorde.os.host.ui

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.AnimatedRedOneCounter
import com.concorde.os.design.components.OxygenBentoTile
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.RefractiveRingUnlock
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OnePlusClockText
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val liveTelemetry by viewModel.liveTelemetry.collectAsStateWithLifecycle()
    val gpuEnabledByVm by viewModel.gpuEnabledByVm.collectAsStateWithLifecycle()
    val gpuPackaged by viewModel.gpuPackaged.collectAsStateWithLifecycle()
    val gpuHostSupported = remember { viewModel.isGpuHostSupported }
    val isDark = OxygenTheme.colors.isDark
    val hasFluidPill = fluidCloud.primaryAlert != null
    val topPadding = if (hasFluidPill) 64.dp else 14.dp
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }

    var currentTimeText by remember(is24Hour) { mutableStateOf(formatNowClock(is24Hour)) }
    LaunchedEffect(is24Hour) {
        while (true) {
            currentTimeText = formatNowClock(is24Hour)
            val now = System.currentTimeMillis()
            val delayMs = (60_000L - (now % 60_000L)).coerceIn(1_000L, 60_000L)
            delay(delayMs)
        }
    }

    val runningCount = remember(instances) { instances.count { isVmRunning(it.state) } }
    val totalRamMb = remember(instances) { instances.sumOf { it.allocatedRamMb } }

    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header + quick OLED/Light & Flux font toggles
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenEntranceReveal(index = 0, replayKey = "deck_hdr"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        RedOneText(
                            text = "ConcordeOS",
                            style = OxygenTheme.typography.headlineLarge,
                            baseColor = OxygenTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        RedOneText(
                            text = "OxygenOS 16 • Hypervisor Deck",
                            style = OxygenTheme.typography.labelMedium,
                            baseColor = OxygenTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        val addInteraction = remember { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier
                                .size(44.dp)
                                .oxygenPressScale(addInteraction, pressedScale = 0.90f)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = addInteraction,
                                    indication = null,
                                ) { viewModel.setNewInstanceSheetVisible(true) },
                            color = OxygenTheme.colors.signatureRed,
                            shape = CircleShape,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "New VM Instance",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Hero Flux Clock + Hypervisor summary bento strip with subtle specular shimmer
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenEntranceReveal(index = 1, replayKey = "deck_hero"),
                    shape = OxygenShapes.bentoShape,
                    color = OxygenTheme.colors.elevatedCard,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .oxygenShimmer(
                                enabled = runningCount > 0,
                                highlightColor = if (isDark) {
                                    Color.White.copy(alpha = 0.06f)
                                } else {
                                    OxygenTheme.colors.signatureRed.copy(alpha = 0.05f)
                                },
                                durationMs = 2800,
                            )
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        OxygenTheme.colors.signatureRed.copy(alpha = if (isDark) 0.18f else 0.09f),
                                        Color.Transparent,
                                    ),
                                    radius = 560f,
                                ),
                            )
                            .padding(20.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                OnePlusClockText(
                                    timeText = currentTimeText,
                                    fontSize = 46.sp,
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
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusPillBadge(
                                    text = "$runningCount / ${instances.size} Live",
                                    accent = if (runningCount > 0) {
                                        semanticEmerald
                                    } else {
                                        OxygenTheme.colors.textTertiary
                                    },
                                    icon = Icons.Rounded.Bolt,
                                )
                                StatusPillBadge(
                                    text = "${totalRamMb / 1024} GB Pool",
                                    accent = semanticBlue,
                                    icon = Icons.Rounded.Memory,
                                )
                            }
                        }
                    }
                }
            }

            // Equal-height 2-column Bento quick-metrics row
            item {
                val primaryVm = viewModel.resolveActiveVm(instances)
                val primaryTelemetry = primaryVm?.let { liveTelemetry[it.id] }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .oxygenEntranceReveal(index = 2, replayKey = "deck_bento"),
                    horizontalArrangement = Arrangement.spacedBy(OxygenSpacing.cardGap),
                ) {
                    val fpsTileInteraction = remember { MutableInteractionSource() }
                    OxygenBentoTile(
                        label = "Trinity FPS",
                        value = "${primaryTelemetry?.fps ?: primaryVm?.fpsCap ?: 120} Hz",
                        subtitle = if (primaryTelemetry != null) {
                            String.format(Locale.US, "%.1f ms frame", primaryTelemetry.frameTimeMs)
                        } else {
                            "Adaptive cap"
                        },
                        icon = Icons.Rounded.Speed,
                        accentColor = semanticEmerald,
                        progress = if (primaryTelemetry != null) {
                            (primaryTelemetry.fps.toFloat() / 120f).coerceIn(0f, 1f)
                        } else {
                            1f
                        },
                        modifier = Modifier
                            .weight(1f)
                            .oxygenPressScale(fpsTileInteraction, pressedScale = 0.97f),
                    )
                    val rootTileInteraction = remember { MutableInteractionSource() }
                    OxygenBentoTile(
                        label = "Root Engine",
                        value = if (primaryVm?.rootEnabled == true) "concorde-sud" else "Isolated",
                        subtitle = if (primaryVm?.stealthUnmount == true) {
                            "Stealth Unmount ON"
                        } else {
                            "Tap to test prompt"
                        },
                        icon = Icons.Rounded.Security,
                        accentColor = semanticRed,
                        useRedOneValue = false,
                        modifier = Modifier
                            .weight(1f)
                            .oxygenPressScale(rootTileInteraction, pressedScale = 0.97f),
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
                        .oxygenEntranceReveal(index = 3, replayKey = "deck_sec")
                        .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Virtual Instances",
                        style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val newLinkInteraction = remember { MutableInteractionSource() }
                    Text(
                        text = "+ New Instance",
                        style = OxygenTheme.typography.labelLarge,
                        color = semanticRed,
                        modifier = Modifier
                            .oxygenPressScale(newLinkInteraction, pressedScale = 0.94f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = newLinkInteraction,
                                indication = null,
                            ) { viewModel.setNewInstanceSheetVisible(true) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }

            if (instances.isEmpty()) {
                item {
                    val initErr = uiState.initError
                    OxygenGroupedCard(
                        modifier = Modifier.oxygenEntranceReveal(index = 4, replayKey = "deck_empty"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (initErr != null) Icons.Rounded.ErrorOutline else Icons.Rounded.Smartphone,
                                contentDescription = null,
                                tint = if (initErr != null) semanticRed else OxygenTheme.colors.textTertiary,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = if (initErr != null) {
                                    "Could Not Initialize Hypervisor"
                                } else {
                                    "Initializing ConcordeOS Container..."
                                },
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = initErr ?: "Tap + New Instance to provision another isolated ARM64 VM.",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                            if (initErr != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Button(
                                    onClick = viewModel::retryInitDefaultInstance,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = OxygenTheme.colors.signatureRed,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Retry Initialization",
                                        style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(instances, key = { _, vm -> vm.id }) { idx, vm ->
                    VmInstanceCard(
                        vm = vm,
                        selected = vm.id == uiState.selectedVmId,
                        telemetry = liveTelemetry[vm.id],
                        gpuAccelerated = gpuPackaged && gpuHostSupported && (gpuEnabledByVm[vm.id] ?: true),
                        entranceIndex = (idx + 4).coerceAtMost(8),
                        onSelect = { viewModel.selectVm(vm.id) },
                        onBootOrEnter = {
                            if (isVmRunning(vm.state)) {
                                viewModel.openViewportFor(vm.id)
                            } else {
                                viewModel.bootInstance(vm.id, openViewport = true)
                            }
                        },
                        onStop = { viewModel.requestStopConfirmation(vm.id) },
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
            errorMessage = uiState.restoreError,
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
    gpuAccelerated: Boolean,
    entranceIndex: Int,
    onSelect: () -> Unit,
    onBootOrEnter: () -> Unit,
    onStop: () -> Unit,
    onSnapshot: () -> Unit,
    onConfigure: () -> Unit,
) {
    val isDark = OxygenTheme.colors.isDark
    val running = isVmRunning(vm.state)
    val transitioning = isVmTransitioning(vm.state)
    val isError = vm.state.equals("ERROR", ignoreCase = true)
    val profile = remember(vm.spoofProfileJson) { parseSpoofProfileOrDefault(vm.spoofProfileJson) }

    // Accurate bootTimestampMs-backed 1Hz uptime counter
    var liveUptimeSeconds by remember(vm.id, vm.uptimeSeconds, vm.bootTimestampMs, running) {
        val elapsed = if (running && vm.bootTimestampMs > 0L) {
            ((System.currentTimeMillis() - vm.bootTimestampMs) / 1_000L).coerceAtLeast(0L)
        } else {
            0L
        }
        mutableLongStateOf(vm.uptimeSeconds + elapsed)
    }
    LaunchedEffect(vm.id, running, vm.uptimeSeconds, vm.bootTimestampMs) {
        while (true) {
            val elapsed = if (running && vm.bootTimestampMs > 0L) {
                ((System.currentTimeMillis() - vm.bootTimestampMs) / 1_000L).coerceAtLeast(0L)
            } else {
                0L
            }
            liveUptimeSeconds = vm.uptimeSeconds + elapsed
            if (!running) break
            delay(1_000L)
        }
    }

    val pulseAlpha = 1f

    val rawStateColor = when {
        running -> OxygenTheme.colors.trinityEmerald
        transitioning -> OxygenTheme.colors.warningAmber
        isError -> OxygenTheme.colors.signatureRed
        else -> OxygenTheme.colors.textTertiary
    }
    val textStateColor = when {
        running || transitioning || isError -> oxygenSemanticText(rawStateColor, isDark)
        else -> OxygenTheme.colors.textTertiary
    }
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)

    val cardBorder = if (selected) {
        OxygenTheme.colors.signatureRed.copy(alpha = 0.45f)
    } else {
        Color.Transparent
    }

    val cardInteraction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .oxygenEntranceReveal(index = entranceIndex, replayKey = vm.id)
            .oxygenPressScale(cardInteraction, pressedScale = 0.985f)
            .clip(OxygenShapes.bentoShape)
            .border(width = 1.dp, color = cardBorder, shape = OxygenShapes.bentoShape)
            .clickable(interactionSource = cardInteraction, indication = null, onClick = onSelect),
        shape = OxygenShapes.bentoShape,
        color = OxygenTheme.colors.elevatedCard,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .oxygenShimmer(
                    enabled = transitioning,
                    highlightColor = OxygenTheme.colors.warningAmber.copy(alpha = if (isDark) 0.12f else 0.10f),
                    durationMs = 1500,
                )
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
                                .background(rawStateColor.copy(alpha = pulseAlpha)),
                        )
                        Text(
                            text = vm.name,
                            style = OxygenTheme.typography.titleLarge,
                            color = OxygenTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RedOneText(
                            text = vm.romVersion,
                            style = OxygenTheme.typography.labelSmall,
                            baseColor = OxygenTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "•",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textTertiary,
                        )
                        Text(
                            text = vm.state.uppercase(Locale.US),
                            style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = textStateColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Live rolling RedOne uptime counter
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "UPTIME",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textTertiary,
                    )
                    AnimatedRedOneCounter(
                        text = formatUptimeHms(liveUptimeSeconds),
                        style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        baseColor = OxygenTheme.colors.textPrimary,
                    )
                }
            }

            // Trinity Engine live chips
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

                TelemetryChip(text = cpuText, accent = semanticEmerald)
                TelemetryChip(text = ramText, accent = semanticEmerald)
                TelemetryChip(text = fpsText, accent = semanticEmerald)
                if (telemetry != null) {
                    TelemetryChip(
                        text = String.format(Locale.US, "%.0f°C", telemetry.thermalCelsius),
                        accent = if (telemetry.thermalCelsius >= 44f) semanticAmber else semanticBlue,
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
                        accent = semanticRed,
                        icon = Icons.Rounded.Security,
                    )
                }
                if (vm.stealthUnmount) {
                    StatusPillBadge(
                        text = "Stealth Unmount",
                        accent = semanticAmber,
                        icon = Icons.Rounded.VisibilityOff,
                    )
                }
                StatusPillBadge(
                    text = if (gpuAccelerated) "GPU · Vulkan" else "GPU · ANGLE",
                    accent = if (gpuAccelerated) semanticEmerald else semanticBlue,
                    icon = Icons.Rounded.Bolt,
                )
                StatusPillBadge(
                    text = "${profile.manufacturer} ${profile.model}",
                    accent = semanticBlue,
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
                val bootInteraction = remember { MutableInteractionSource() }
                val primaryBtnBg = if (running) {
                    OxygenTheme.colors.trinityEmerald
                } else {
                    OxygenTheme.colors.signatureRed
                }
                Button(
                    onClick = onBootOrEnter,
                    interactionSource = bootInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .oxygenPressScale(bootInteraction, pressedScale = 0.96f),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primaryBtnBg,
                        contentColor = oxygenOnAccent(primaryBtnBg),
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
                        text = when {
                            running -> "Enter Viewport"
                            transitioning -> "Booting..."
                            else -> "Boot VM"
                        },
                        style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (running || transitioning) {
                    ActionIconButton(
                        icon = Icons.Rounded.Stop,
                        contentDescription = "Stop VM",
                        tint = semanticRed,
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
    val interaction = remember { MutableInteractionSource() }
    val activeInk = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)
    Surface(
        modifier = Modifier
            .size(44.dp)
            .oxygenPressScale(interaction, pressedScale = 0.90f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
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
                tint = if (active) activeInk else OxygenTheme.colors.textPrimary,
                modifier = Modifier.size(20.dp),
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
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .size(48.dp)
            .oxygenPressScale(interaction, pressedScale = 0.90f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        color = OxygenTheme.colors.secondaryContainer,
        shape = CircleShape,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(20.dp),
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
                overflow = TextOverflow.Ellipsis,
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
    val snappedRam = ((ramMb / 512f).roundToInt() * 512).coerceIn(4096, 12288)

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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Allocated RAM",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                    )
                    AnimatedRedOneCounter(
                        text = "$snappedRam MB",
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
                            selected = selectedPreset.profileName == preset.profileName,
                            accent = OxygenTheme.colors.signatureRed,
                            onClick = { selectedPreset = preset },
                        )
                    }
                }
            }

            val createInteraction = remember { MutableInteractionSource() }
            Button(
                onClick = {
                    onCreate(name, selectedMode, snappedRam, fpsCap, selectedPreset)
                },
                interactionSource = createInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .oxygenPressScale(createInteraction, pressedScale = 0.97f),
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
    val isDark = OxygenTheme.colors.isDark
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)

    var label by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var passphraseError by remember { mutableStateOf<String?>(null) }

    val passwordsMismatch = passphrase.isNotEmpty() && passphrase != confirmPassphrase

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = OxygenTheme.colors.elevatedCard,
        contentColor = OxygenTheme.colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .imePadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text(
                        text = "Snapshots • ${vm.name}",
                        style = OxygenTheme.typography.headlineSmall,
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Optional Argon2id + AES-256-GCM encrypted backup vault",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
            }

            item {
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
            }

            item {
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = {
                        passphrase = it
                        passphraseError = null
                    },
                    label = { Text("Argon2id Passphrase (Optional)") },
                    placeholder = { Text("Leave blank for unencrypted archive") },
                    singleLine = true,
                    visualTransformation = if (showPassphrase) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = if (passphrase.isNotEmpty()) semanticRed else OxygenTheme.colors.textTertiary,
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                imageVector = if (showPassphrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassphrase) "Hide passphrase" else "Show passphrase",
                                tint = OxygenTheme.colors.textSecondary,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = oxygenTextFieldColors(),
                )
            }

            item {
                AnimatedVisibility(
                    visible = passphrase.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = confirmPassphrase,
                            onValueChange = {
                                confirmPassphrase = it
                                passphraseError = null
                            },
                            label = { Text("Confirm Passphrase") },
                            singleLine = true,
                            isError = passwordsMismatch,
                            visualTransformation = if (showPassphrase) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = oxygenTextFieldColors(),
                        )
                        if (passwordsMismatch) {
                            Text(
                                text = "Passphrases do not match",
                                style = OxygenTheme.typography.labelSmall,
                                color = semanticRed,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }

            if (passphraseError != null) {
                item {
                    Text(
                        text = passphraseError.orEmpty(),
                        style = OxygenTheme.typography.labelSmall,
                        color = semanticRed,
                    )
                }
            }

            item {
                val saveInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = {
                        if (passwordsMismatch) {
                            passphraseError = "Confirm passphrase must match before saving"
                            return@Button
                        }
                        viewModel.createSnapshot(vm.id, label, passphrase) { result ->
                            if (result.isSuccess) {
                                label = ""
                                passphrase = ""
                                confirmPassphrase = ""
                                passphraseError = null
                            }
                        }
                    },
                    interactionSource = saveInteraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .oxygenPressScale(saveInteraction, pressedScale = 0.97f),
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
            }

            item { OxygenHairlineDivider() }

            item {
                Text(
                    text = "Saved Snapshots (${snapshots.size})",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
            }

            if (snapshots.isEmpty()) {
                item {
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
                }
            } else {
                items(snapshots, key = { it.snapshotId }) { snap ->
                    val armedDelete = pendingDeleteId == snap.snapshotId
                    Surface(
                        color = OxygenTheme.colors.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (snap.encrypted) Icons.Rounded.Lock else Icons.Rounded.History,
                                contentDescription = null,
                                tint = if (snap.encrypted) semanticRed else semanticBlue,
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
                            Spacer(modifier = Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    if (armedDelete) {
                                        pendingDeleteId = null
                                        viewModel.deleteSnapshot(snap)
                                    } else {
                                        pendingDeleteId = snap.snapshotId
                                    }
                                },
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = if (armedDelete) "Confirm delete snapshot" else "Delete snapshot",
                                    tint = if (armedDelete) semanticRed else OxygenTheme.colors.textTertiary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            val restoreInteraction = remember { MutableInteractionSource() }
                            Surface(
                                color = OxygenTheme.colors.signatureRed.copy(alpha = 0.16f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .oxygenPressScale(restoreInteraction, pressedScale = 0.94f)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = restoreInteraction,
                                        indication = null,
                                    ) {
                                        pendingDeleteId = null
                                        onSelectRestore(snap)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Restore,
                                        contentDescription = null,
                                        tint = semanticRed,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "Restore",
                                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = semanticRed,
                                        maxLines = 1,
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
    errorMessage: String?,
    onConfirmRestore: (passphrase: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember(snapshot.snapshotId) { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    val readyToUnlock = !snapshot.encrypted || passphrase.isNotEmpty()
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        OxygenGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .imePadding()
                .padding(horizontal = 24.dp),
            shape = OxygenShapes.bentoShape,
            blurRadius = 32.dp,
            glassColor = if (OxygenTheme.colors.isDark) Color(0xF0141418) else Color(0xF5FFFFFF),
            specularBorderColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.4f),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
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
                        isError = !errorMessage.isNullOrBlank(),
                        visualTransformation = if (showPassphrase) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPassphrase) "Hide passphrase" else "Show passphrase",
                                    tint = OxygenTheme.colors.textSecondary,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = oxygenTextFieldColors(),
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = OxygenTheme.colors.signatureRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = errorMessage,
                            style = OxygenTheme.typography.labelSmall,
                            color = semanticRed,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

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
                    sensorSize = 84.dp,
                )

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = "Cancel",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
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
    val interaction = remember { MutableInteractionSource() }
    val textAccent = oxygenSemanticText(accent, OxygenTheme.colors.isDark)
    Surface(
        modifier = modifier
            .heightIn(min = 42.dp)
            .oxygenPressScale(interaction, pressedScale = 0.94f)
            .clip(CircleShape)
            .border(
                width = 1.dp,
                color = if (selected) accent else OxygenTheme.colors.hairlineDivider,
                shape = CircleShape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.16f) else OxygenTheme.colors.secondaryContainer,
        shape = CircleShape,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = OxygenTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) textAccent else OxygenTheme.colors.textSecondary,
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

private val clockFormat24 = ThreadLocal.withInitial {
    SimpleDateFormat("HH:mm", Locale.US)
}
private val clockFormat12 = ThreadLocal.withInitial {
    SimpleDateFormat("h:mm", Locale.US)
}

private fun formatNowClock(is24Hour: Boolean): String {
    val formatter = if (is24Hour) clockFormat24.get() else clockFormat12.get()
    return formatter?.format(Date()).orEmpty()
}

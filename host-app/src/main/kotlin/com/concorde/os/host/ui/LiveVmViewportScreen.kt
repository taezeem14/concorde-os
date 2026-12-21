package com.concorde.os.host.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.fluidCloudSpring
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import com.concorde.os.protocol.FluidAlertCategory
import com.concorde.os.protocol.FluidCloudSnapshot
import com.concorde.os.protocol.RootVerdict
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveVmViewportScreen(
    viewModel: ConcordeHostViewModel,
    vm: VmInstanceEntity?,
    fluidCloud: FluidCloudSnapshot,
    fpsHudVisible: Boolean,
    smartSidebarOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val liveTelemetry by viewModel.liveTelemetry.collectAsStateWithLifecycle()
    val wayondroidVmIds by viewModel.wayondroidVmIds.collectAsStateWithLifecycle()
    val telemetry = vm?.let { liveTelemetry[it.id] }
    var controlsExpanded by remember { mutableStateOf(false) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    var showDiagDialog by remember { mutableStateOf(false) }
    var diagText by remember { mutableStateOf("") }
    var diagLoading by remember { mutableStateOf(false) }
    var diagRefreshKey by remember { mutableIntStateOf(0) }
    var wayondroidFrameReady by remember(vm?.id) { mutableStateOf(false) }
    val isWayondroid = vm != null && wayondroidVmIds.contains(vm.id)

    LaunchedEffect(showDiagDialog, vm?.id, diagRefreshKey) {
        val target = vm
        if (showDiagDialog && target != null) {
            diagLoading = true
            diagText = viewModel.fetchWayondroidDiagnostics(target.id)
            diagLoading = false
        }
    }

    val fileDropLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && vm != null) {
            val fileName = resolveUriDisplayName(context, uri) ?: "concorde-drop.bin"
            viewModel.dropFileToGuestShareStream(vm.id, fileName) {
                context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Unable to open selected file stream")
            }
        }
    }

    val running = vm != null && isVmRunning(vm.state)
    val transitioning = vm != null && isVmTransitioning(vm.state)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (vm != null && (running || transitioning)) {
            // Keyed per VM so switching instances cleanly re-binds SurfaceHolder & listeners.
            key(vm.id, isWayondroid) {
                GuestSurfaceViewport(
                    vm = vm,
                    running = running || transitioning,
                    isWayondroid = isWayondroid,
                    viewModel = viewModel,
                    onSurfaceViewReady = { surfaceViewRef = it },
                    onWayondroidDisplayState = { wayondroidFrameReady = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isWayondroid && !wayondroidFrameReady) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    OxygenGlassSurface(
                        shape = OxygenShapes.bentoShape,
                        blurRadius = 18.dp,
                        glassColor = Color(0xCC111116),
                        specularBorderColor = OxygenTheme.colors.oxygenBlue.copy(alpha = 0.45f),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 18.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.8.dp,
                                color = OxygenTheme.colors.oxygenBlue,
                            )
                            Text(
                                text = "Starting Android Container (Wayondroid)…",
                                style = OxygenTheme.typography.titleSmall,
                                color = Color(0xFFF5F5F7),
                            )
                            Text(
                                text = "First boot extracts system.img & compiles ART caches.\nWaiting for vine_wl display buffer…",
                                style = OxygenTheme.typography.bodySmall,
                                color = Color(0xFFA2A2AE),
                                textAlign = TextAlign.Center,
                            )
                            TextButton(onClick = { showDiagDialog = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.BugReport,
                                    contentDescription = null,
                                    tint = OxygenTheme.colors.oxygenBlue,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "View Guest Logs",
                                    color = OxygenTheme.colors.oxygenBlue,
                                    style = OxygenTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Elegant OLED standby overlay when VM is stopped (blocks pointer pass-through!).
        if (vm == null || (!running && !transitioning)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                OxygenTheme.colors.signatureRed.copy(alpha = 0.22f),
                                Color(0xEE000000),
                            ),
                        ),
                    )
                    .pointerInput(Unit) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(OxygenTheme.colors.signatureRed.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = OxygenTheme.colors.signatureRed,
                            modifier = Modifier.size(32.dp),
                        )
                    }

                    RedOneText(
                        text = vm?.name ?: "No VM Selected",
                        style = OxygenTheme.typography.headlineMedium,
                        baseColor = Color(0xFFF5F5F7),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = when {
                            vm == null -> "Return to Control Deck to provision a ConcordeOS 16 VM."
                            vm.state.equals("ERROR", ignoreCase = true) ->
                                "Container stopped with an error (${vm.resolutionWidth}x${vm.resolutionHeight} • ${vm.fpsCap}Hz). Inspect guest logs or retry Boot."
                            else ->
                                "Container is stopped (${vm.resolutionWidth}x${vm.resolutionHeight} • ${vm.fpsCap}Hz). Boot to attach live guest SurfaceView."
                        },
                        style = OxygenTheme.typography.bodyMedium,
                        color = Color(0xFFA2A2AE),
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (vm != null) {
                            val bootInteraction = remember { MutableInteractionSource() }
                            Button(
                                onClick = { viewModel.bootInstance(vm.id, openViewport = true) },
                                interactionSource = bootInteraction,
                                shape = CircleShape,
                                modifier = Modifier
                                    .heightIn(min = 46.dp)
                                    .oxygenPressScale(bootInteraction),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OxygenTheme.colors.signatureRed,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Boot ConcordeOS",
                                    style = OxygenTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (vm != null && isWayondroid) {
                            val logsInteraction = remember { MutableInteractionSource() }
                            Surface(
                                modifier = Modifier
                                    .heightIn(min = 46.dp)
                                    .oxygenPressScale(logsInteraction)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = logsInteraction,
                                        indication = null,
                                        onClick = { showDiagDialog = true },
                                    ),
                                color = OxygenTheme.colors.oxygenBlue.copy(alpha = 0.24f),
                                shape = CircleShape,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BugReport,
                                        contentDescription = null,
                                        tint = OxygenTheme.colors.oxygenBlue,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "View Guest Logs",
                                        style = OxygenTheme.typography.labelLarge,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        val backInteraction = remember { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 46.dp)
                                .oxygenPressScale(backInteraction)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = backInteraction,
                                    indication = null,
                                    onClick = { viewModel.selectTab(HostTab.CONTROL_DECK) },
                                ),
                            color = Color(0x28FFFFFF),
                            shape = CircleShape,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Control Deck",
                                    style = OxygenTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        val incomingRoot = fluidCloud.primaryAlert?.takeIf { it.category == FluidAlertCategory.ROOT_PROMPT }

        // Optional Trinity Engine FPS HUD overlay (auto-hides while Fluid Cloud is expanded or VM is stopped).
        AnimatedVisibility(
            visible = fpsHudVisible && vm != null && (running || transitioning) && !controlsExpanded && incomingRoot == null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 60.dp, start = 14.dp),
        ) {
            OxygenGlassSurface(
                shape = RoundedCornerShape(14.dp),
                blurRadius = 0.dp,
                glassColor = Color(0xCC0D0D11),
                specularBorderColor = OxygenTheme.colors.trinityEmerald.copy(alpha = 0.45f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = OxygenTheme.colors.trinityEmerald,
                        modifier = Modifier.size(14.dp),
                    )
                    val fps = telemetry?.fps ?: 0
                    val frameMs = telemetry?.frameTimeMs ?: 0f
                    val cpu = telemetry?.cpuPercent?.roundToInt() ?: 0
                    Text(
                        text = if (fps > 0) {
                            String.format(Locale.US, "%d FPS • %.1fms • %d%%", fps, frameMs, cpu)
                        } else {
                            String.format(Locale.US, "Attaching • %d%% CPU", cpu)
                        },
                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = OxygenTheme.colors.trinityEmerald,
                    )
                }
            }
        }

        // Outside-tap dismiss scrim for expanded Viewport controls / Smart Sidebar
        if (controlsExpanded || (incomingRoot != null && fluidCloud.isExpanded)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (incomingRoot != null && fluidCloud.isExpanded) {
                                viewModel.toggleFluidCloudExpanded()
                            } else {
                                controlsExpanded = false
                            }
                        },
                    ),
            )
        }

        // Top-center Fluid Cloud expandable capsule (Root prompt preemption OR Viewport Hypervisor Controls).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 8.dp, start = 16.dp, end = 16.dp),
        ) {
            if (incomingRoot != null) {
                HostFluidCloudCapsule(
                    alert = incomingRoot,
                    expanded = fluidCloud.isExpanded,
                    overflowCount = fluidCloud.overflowCount,
                    onToggleExpand = viewModel::toggleFluidCloudExpanded,
                    onActionClick = { actionLabel ->
                        val normalized = actionLabel.lowercase(Locale.US)
                        when {
                            normalized.contains("deny") ->
                                viewModel.respondToRootPrompt(incomingRoot.alertId, RootVerdict.DENY)
                            normalized.contains("always") ->
                                viewModel.requestRootAuthDialog(incomingRoot, alwaysAllow = true)
                            else ->
                                viewModel.requestRootAuthDialog(incomingRoot, alwaysAllow = false)
                        }
                    },
                    onDismiss = { viewModel.dismissFluidCloudAlert(incomingRoot.alertId) },
                )
            } else {
                FluidCloudPill(
                    title = vm?.name ?: "ConcordeOS",
                    subtitle = if (running) {
                        val liveFps = telemetry?.fps ?: 0
                        if (liveFps > 0) "${liveFps}Hz" else "Live"
                    } else {
                        vm?.state ?: "Idle"
                    },
                    expanded = controlsExpanded,
                    onToggleExpand = { controlsExpanded = !controlsExpanded },
                    accentColor = if (running) OxygenTheme.colors.trinityEmerald else OxygenTheme.colors.signatureRed,
                    livePulse = running || transitioning,
                    expandedContent = {
                        if (vm != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.Save,
                                        label = "Snapshot",
                                        accent = OxygenTheme.colors.oxygenBlue,
                                        onClick = {
                                            controlsExpanded = false
                                            viewModel.createSnapshot(vm.id, "Quick Viewport", "")
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.Security,
                                        label = if (vm.rootEnabled) "Root ON" else "Root OFF",
                                        accent = OxygenTheme.colors.signatureRed,
                                        onClick = {
                                            viewModel.setRootEnabled(
                                                vmId = vm.id,
                                                enabled = !vm.rootEnabled,
                                                stealthUnmount = vm.stealthUnmount,
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.FolderZip,
                                        label = "Drop File",
                                        accent = OxygenTheme.colors.warningAmber,
                                        onClick = {
                                            controlsExpanded = false
                                            fileDropLauncher.launch(arrayOf("*/*"))
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.Speed,
                                        label = if (fpsHudVisible) "Hide HUD" else "Show HUD",
                                        accent = OxygenTheme.colors.trinityEmerald,
                                        onClick = viewModel::toggleFpsHud,
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.Security,
                                        label = "Test su",
                                        accent = OxygenTheme.colors.signatureRed,
                                        onClick = {
                                            controlsExpanded = false
                                            viewModel.triggerSimulatedRootPrompt(vm.id)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.PowerSettingsNew,
                                        label = if (running) "Stop" else "Exit",
                                        accent = OxygenTheme.colors.signatureRed,
                                        onClick = {
                                            controlsExpanded = false
                                            if (running) {
                                                viewModel.requestStopConfirmation(vm.id)
                                            } else {
                                                viewModel.selectTab(HostTab.CONTROL_DECK)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.BugReport,
                                        label = "Logs",
                                        accent = OxygenTheme.colors.oxygenBlue,
                                        onClick = {
                                            controlsExpanded = false
                                            showDiagDialog = true
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                        label = "Guest Back",
                                        accent = OxygenTheme.colors.trinityEmerald,
                                        onClick = {
                                            viewModel.sendGuestKeyTap(vm.id, KeyEvent.KEYCODE_BACK)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CapsuleActionChip(
                                        icon = Icons.Rounded.Home,
                                        label = "Guest Home",
                                        accent = OxygenTheme.colors.warningAmber,
                                        onClick = {
                                            viewModel.sendGuestKeyTap(vm.id, KeyEvent.KEYCODE_HOME)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 40.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x1FFFFFFF))
                                        .clickable {
                                            controlsExpanded = false
                                            viewModel.selectTab(HostTab.CONTROL_DECK)
                                        }
                                        .padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Back to Control Deck",
                                        style = OxygenTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }

        // Edge-anchored OxygenOS Smart Sidebar pull-out handle tab (with systemGestureExclusion!).
        AnimatedVisibility(
            visible = !smartSidebarOpen,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .displayCutoutPadding()
                .padding(end = 2.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(96.dp)
                    .systemGestureExclusion()
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { _, dragAmount ->
                            if (dragAmount < -12f) {
                                viewModel.setSmartSidebarOpen(true)
                            }
                        }
                    }
                    .clickable { viewModel.setSmartSidebarOpen(true) },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .height(68.dp)
                        .clip(CircleShape)
                        .background(Color(0xAAFFFFFF)),
                )
            }
        }

        // Outside-tap dismiss scrim for Smart Sidebar so taps don't leak into guest VM.
        if (smartSidebarOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { viewModel.setSmartSidebarOpen(false) },
                    ),
            )
        }

        // Frosted Glass OxygenOS Smart Sidebar Drawer.
        AnimatedVisibility(
            visible = smartSidebarOpen,
            enter = slideInHorizontally(animationSpec = fluidCloudSpring()) { it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(animationSpec = fluidCloudSpring()) { it } + fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(end = 12.dp, top = 16.dp, bottom = 16.dp),
        ) {
            OxygenGlassSurface(
                modifier = Modifier.width(228.dp),
                shape = OxygenShapes.bentoShape,
                blurRadius = 0.dp,
                glassColor = Color(0xE6151519),
                specularBorderColor = Color(0x33FFFFFF),
                contentPadding = PaddingValues(14.dp),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Smart Sidebar",
                            style = OxygenTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFF5F5F7),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { viewModel.setSmartSidebarOpen(false) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close Sidebar",
                                tint = Color(0xFFB8B8C2),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    SidebarActionRow(
                        icon = Icons.Rounded.FolderZip,
                        title = "O+ Connect File Drop",
                        subtitle = "/sdcard/ConcordeShare",
                        accent = OxygenTheme.colors.oxygenBlue,
                        onClick = {
                            viewModel.setSmartSidebarOpen(false)
                            if (vm != null) {
                                fileDropLauncher.launch(arrayOf("*/*"))
                            } else {
                                viewModel.showToast("No active VM selected", isError = true)
                            }
                        },
                    )

                    SidebarActionRow(
                        icon = Icons.Rounded.ContentPaste,
                        title = "Clipboard Sync",
                        subtitle = "Host → Guest text",
                        accent = OxygenTheme.colors.trinityEmerald,
                        onClick = {
                            val clipText = clipboardManager.getText()?.text.orEmpty()
                            if (vm != null) {
                                viewModel.syncClipboardToGuest(vm.id, clipText)
                            } else {
                                viewModel.showToast("No active VM selected", isError = true)
                            }
                            viewModel.setSmartSidebarOpen(false)
                        },
                    )

                    SidebarActionRow(
                        icon = Icons.Rounded.CameraAlt,
                        title = "Capture Frame",
                        subtitle = if (running) "Save PNG via PixelCopy" else "Boot VM first",
                        accent = OxygenTheme.colors.warningAmber,
                        onClick = {
                            viewModel.setSmartSidebarOpen(false)
                            val targetView = surfaceViewRef
                            if (!running || targetView == null || targetView.width <= 0 || targetView.height <= 0) {
                                viewModel.showToast("Start the VM viewport before capturing", isError = true)
                            } else {
                                captureSurfaceFrame(context, targetView, vm?.name ?: "ConcordeOS") { ok, msg ->
                                    viewModel.showToast(msg, isError = !ok)
                                }
                            }
                        },
                    )

                    SidebarActionRow(
                        icon = Icons.Rounded.Speed,
                        title = "Trinity FPS HUD",
                        subtitle = if (fpsHudVisible) "Overlay visible" else "Overlay hidden",
                        accent = OxygenTheme.colors.trinityEmerald,
                        onClick = { viewModel.toggleFpsHud() },
                    )

                    SidebarActionRow(
                        icon = Icons.Rounded.BugReport,
                        title = "Guest Diagnostics",
                        subtitle = if (isWayondroid) "Wayondroid diag & logs" else "Runtime log summary",
                        accent = OxygenTheme.colors.oxygenBlue,
                        onClick = {
                            viewModel.setSmartSidebarOpen(false)
                            showDiagDialog = true
                        },
                    )

                    SidebarActionRow(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        title = "Control Deck",
                        subtitle = "Exit live viewport",
                        accent = OxygenTheme.colors.signatureRed,
                        onClick = {
                            viewModel.setSmartSidebarOpen(false)
                            viewModel.selectTab(HostTab.CONTROL_DECK)
                        },
                    )
                }
            }
        }

        if (showDiagDialog && vm != null) {
            AlertDialog(
                onDismissRequest = { showDiagDialog = false },
                containerColor = OxygenTheme.colors.elevatedCard,
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = null,
                            tint = OxygenTheme.colors.oxygenBlue,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Guest Diagnostics",
                            style = OxygenTheme.typography.titleLarge,
                            color = OxygenTheme.colors.textPrimary,
                        )
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (diagLoading) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = OxygenTheme.colors.oxygenBlue,
                                )
                                Text(
                                    text = "Collecting guest logs…",
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textSecondary,
                                )
                            }
                        } else {
                            SelectionContainer {
                                Text(
                                    text = diagText.ifBlank { "No diagnostic output yet." },
                                    style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
                                    color = OxygenTheme.colors.textPrimary,
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        clipboardManager.setText(AnnotatedString(diagText))
                        viewModel.showToast("Diagnostics copied")
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = OxygenTheme.colors.oxygenBlue,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Copy", color = OxygenTheme.colors.oxygenBlue)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { diagRefreshKey++ }) {
                            Text(text = "Refresh", color = OxygenTheme.colors.textPrimary)
                        }
                        TextButton(onClick = { showDiagDialog = false }) {
                            Text(text = "Close", color = OxygenTheme.colors.textSecondary)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun GuestSurfaceViewport(
    vm: VmInstanceEntity,
    running: Boolean,
    isWayondroid: Boolean,
    viewModel: ConcordeHostViewModel,
    onSurfaceViewReady: (SurfaceView?) -> Unit,
    onWayondroidDisplayState: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentVm by rememberUpdatedState(vm)
    val currentRunning by rememberUpdatedState(running)
    val currentIsWayondroid by rememberUpdatedState(isWayondroid)
    var activeHolder by remember { mutableStateOf<SurfaceHolder?>(null) }
    var surfaceW by remember { mutableIntStateOf(0) }
    var surfaceH by remember { mutableIntStateOf(0) }

    // Re-attach cleanly whenever running state or guest resolution/DPI changes.
    LaunchedEffect(vm.id, running, isWayondroid, vm.resolutionWidth, vm.resolutionHeight, vm.dpi, vm.fpsCap, surfaceW, surfaceH) {
        val holder = activeHolder
        if (!running || holder == null || holder.surface?.isValid != true || surfaceW <= 0 || surfaceH <= 0) {
            onWayondroidDisplayState(false)
            return@LaunchedEffect
        }
        if (isWayondroid) {
            onWayondroidDisplayState(false)
            // Poll until vine_wl creates shared/vinefb (first boot extracts ext4 images first).
            while (holder.surface?.isValid == true) {
                val handle = viewModel.openWayondroidDisplay(vm.id)
                if (handle != 0L) {
                    viewModel.attachWayondroidSurface(vm.id, holder.surface, vm.fpsCap)
                    onWayondroidDisplayState(true)
                    break
                }
                delay(350L)
            }
        } else {
            viewModel.attachGuestSurface(vm.id, holder.surface, surfaceW, surfaceH, vm.dpi)
        }
    }

    DisposableEffect(vm.id, isWayondroid) {
        onDispose {
            onSurfaceViewReady(null)
            onWayondroidDisplayState(false)
            if (isWayondroid) {
                viewModel.closeWayondroidDisplay(vm.id)
            } else {
                viewModel.detachGuestSurface(vm.id)
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                keepScreenOn = running
                requestFocus()
                onSurfaceViewReady(this)

                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        activeHolder = holder
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) {
                        activeHolder = holder
                        surfaceW = width
                        surfaceH = height
                        if (currentRunning && holder.surface?.isValid == true && width > 0 && height > 0) {
                            if (currentIsWayondroid) {
                                viewModel.attachWayondroidSurface(currentVm.id, holder.surface, currentVm.fpsCap)
                            } else {
                                viewModel.attachGuestSurface(
                                    currentVm.id,
                                    holder.surface,
                                    width,
                                    height,
                                    currentVm.dpi,
                                )
                            }
                        }
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        if (activeHolder === holder) {
                            activeHolder = null
                        }
                        surfaceW = 0
                        surfaceH = 0
                        onWayondroidDisplayState(false)
                        if (currentIsWayondroid) {
                            viewModel.detachWayondroidSurface(currentVm.id)
                        } else {
                            viewModel.detachGuestSurface(currentVm.id)
                        }
                    }
                })

                setOnTouchListener { view, event ->
                    if (!currentRunning) return@setOnTouchListener false
                    viewModel.forwardMotionEvent(
                        vmId = currentVm.id,
                        event = event,
                        viewWidth = view.width,
                        viewHeight = view.height,
                        guestWidth = currentVm.resolutionWidth,
                        guestHeight = currentVm.resolutionHeight,
                    )
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                    }
                    true
                }

                setOnKeyListener { _, keyCode, keyEvent ->
                    if (!currentRunning) return@setOnKeyListener false
                    // Let host handle volume, back, and power keys natively.
                    when (keyCode) {
                        KeyEvent.KEYCODE_BACK,
                        KeyEvent.KEYCODE_VOLUME_UP,
                        KeyEvent.KEYCODE_VOLUME_DOWN,
                        KeyEvent.KEYCODE_VOLUME_MUTE,
                        KeyEvent.KEYCODE_POWER,
                        -> false
                        else -> {
                            viewModel.forwardKey(
                                vmId = currentVm.id,
                                action = keyEvent.action,
                                keyCode = keyCode,
                                metaState = keyEvent.metaState,
                                eventTimeNs = keyEvent.eventTime * 1_000_000L,
                            )
                            true
                        }
                    }
                }
            }
        },
        update = { surfaceView ->
            surfaceView.tag = vm.id
            surfaceView.keepScreenOn = running
        },
    )
}

private fun captureSurfaceFrame(
    context: Context,
    surfaceView: SurfaceView,
    vmName: String,
    onResult: (Boolean, String) -> Unit,
) {
    val w = surfaceView.width
    val h = surfaceView.height
    if (w <= 0 || h <= 0) {
        onResult(false, "Surface not ready for capture")
        return
    }
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val handler = Handler(Looper.getMainLooper())
    try {
        PixelCopy.request(
            surfaceView,
            bitmap,
            { copyResult ->
                if (copyResult != PixelCopy.SUCCESS) {
                    bitmap.recycle()
                    onResult(false, "Capture failed (PixelCopy code $copyResult)")
                    return@request
                }
                val fileName = "ConcordeOS_${System.currentTimeMillis()}.png"
                val saved = runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ConcordeOS")
                        }
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("MediaStore insert failed")
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: throw IOException("Unable to open image stream")
                }.isSuccess
                bitmap.recycle()
                if (saved) {
                    onResult(true, "Saved $fileName from $vmName")
                } else {
                    onResult(false, "Could not save screenshot (storage unavailable)")
                }
            },
            handler,
        )
    } catch (e: Exception) {
        bitmap.recycle()
        onResult(false, e.message ?: "Screenshot failed")
    }
}

@Composable
private fun CapsuleActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .oxygenPressScale(interaction, pressedScale = 0.93f)
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.16f))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = OxygenTheme.typography.labelSmall,
            color = Color(0xFFF5F5F7),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SidebarActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .oxygenPressScale(interaction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x16FFFFFF))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = OxygenTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = Color(0xFFF5F5F7),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = OxygenTheme.typography.labelSmall,
                color = Color(0xFF9E9EAA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun resolveUriDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
    }.getOrNull()
}

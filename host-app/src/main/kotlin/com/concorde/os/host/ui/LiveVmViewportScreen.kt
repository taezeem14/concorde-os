package com.concorde.os.host.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.fluidCloudSpring
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.host.data.VmInstanceEntity
import com.concorde.os.protocol.ConcordeControlMessage.TrinityTelemetryEvent
import com.concorde.os.protocol.FluidAlertCategory
import com.concorde.os.protocol.FluidCloudSnapshot
import com.concorde.os.protocol.RootVerdict
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun LiveVmViewportScreen(
    viewModel: ConcordeHostViewModel,
    vm: VmInstanceEntity?,
    fluidCloud: FluidCloudSnapshot,
    telemetry: TrinityTelemetryEvent?,
    fpsHudVisible: Boolean,
    smartSidebarOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var controlsExpanded by remember { mutableStateOf(false) }

    val fileDropLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && vm != null) {
            runCatching {
                val fileName = resolveUriDisplayName(context, uri) ?: "concorde-drop.bin"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: ByteArray(0)
                viewModel.dropFileToGuestShare(vm.id, fileName, bytes)
            }.onFailure { err ->
                viewModel.showToast("File drop failed: ${err.message ?: "error"}", isError = true)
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
        if (vm != null) {
            // Edge-to-edge native SurfaceView with multi-touch & hardware key forwarding.
            GuestSurfaceViewport(
                vm = vm,
                viewModel = viewModel,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Elegant OLED standby overlay when VM is stopped.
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
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 32.dp),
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
                        text = if (vm != null) {
                            "Container is stopped (${vm.resolutionWidth}x${vm.resolutionHeight} • ${vm.fpsCap}Hz). Boot to attach live guest SurfaceView."
                        } else {
                            "Return to Control Deck to provision a ConcordeOS 16 VM."
                        },
                        style = OxygenTheme.typography.bodyMedium,
                        color = Color(0xFFA2A2AE),
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (vm != null) {
                            Button(
                                onClick = { viewModel.bootInstance(vm.id, openViewport = true) },
                                shape = CircleShape,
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
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { viewModel.selectTab(HostTab.CONTROL_DECK) },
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
                                )
                            }
                        }
                    }
                }
            }
        }

        // Optional Trinity Engine FPS HUD overlay (top-left).
        AnimatedVisibility(
            visible = fpsHudVisible && vm != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 60.dp, start = 14.dp),
        ) {
            OxygenGlassSurface(
                shape = RoundedCornerShape(14.dp),
                blurRadius = 20.dp,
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
                    val fps = telemetry?.fps ?: vm?.fpsCap ?: 120
                    val frameMs = telemetry?.frameTimeMs ?: (1000f / fps.coerceAtLeast(1))
                    val cpu = telemetry?.cpuPercent?.roundToInt() ?: 0
                    Text(
                        text = String.format(Locale.US, "%d FPS • %.1fms • %d%%", fps, frameMs, cpu),
                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = OxygenTheme.colors.trinityEmerald,
                    )
                }
            }
        }

        // Top-center Fluid Cloud expandable capsule (Root prompt preemption OR Viewport Hypervisor Controls).
        val incomingRoot = fluidCloud.primaryAlert?.takeIf { it.category == FluidAlertCategory.ROOT_PROMPT }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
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
                                viewModel.respondToRootPrompt(incomingRoot.alertId, RootVerdict.ALLOW_ALWAYS)
                            else ->
                                viewModel.requestRootAuthDialog(incomingRoot)
                        }
                    },
                    onDismiss = { viewModel.dismissFluidCloudAlert(incomingRoot.alertId) },
                )
            } else {
                FluidCloudPill(
                    title = vm?.name ?: "ConcordeOS",
                    subtitle = if (running) "${telemetry?.fps ?: vm?.fpsCap ?: 120}Hz" else vm?.state ?: "Idle",
                    expanded = controlsExpanded,
                    onToggleExpand = { controlsExpanded = !controlsExpanded },
                    accentColor = if (running) OxygenTheme.colors.trinityEmerald else OxygenTheme.colors.signatureRed,
                    livePulse = running,
                    expandedContent = {
                        if (vm != null) {
                            Spacer(modifier = Modifier.height(2.dp))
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
                                            viewModel.stopInstance(vm.id)
                                        } else {
                                            viewModel.selectTab(HostTab.CONTROL_DECK)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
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
                    },
                )
            }
        }

        // Edge-anchored OxygenOS Smart Sidebar pull-out handle tab (right edge).
        AnimatedVisibility(
            visible = !smartSidebarOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 2.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(92.dp)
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
                        .background(Color(0x99FFFFFF)),
                )
            }
        }

        // Frosted Glass OxygenOS Smart Sidebar Drawer.
        AnimatedVisibility(
            visible = smartSidebarOpen,
            enter = slideInHorizontally(animationSpec = fluidCloudSpring()) { it } + fadeIn(),
            exit = slideOutHorizontally(animationSpec = fluidCloudSpring()) { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .navigationBarsPadding()
                .padding(end = 12.dp),
        ) {
            OxygenGlassSurface(
                modifier = Modifier.width(214.dp),
                shape = OxygenShapes.bentoShape,
                blurRadius = 28.dp,
                glassColor = Color(0xD8151519),
                specularBorderColor = Color(0x33FFFFFF),
                contentPadding = PaddingValues(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Smart Sidebar",
                            style = OxygenTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFF5F5F7),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Sidebar",
                            tint = Color(0xFFB8B8C2),
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { viewModel.setSmartSidebarOpen(false) },
                        )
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
                        subtitle = "Screenshot notice",
                        accent = OxygenTheme.colors.warningAmber,
                        onClick = {
                            viewModel.setSmartSidebarOpen(false)
                            viewModel.showToast(
                                "Viewport frame capture queued for ${vm?.name ?: "ConcordeOS"}",
                            )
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
    }
}

@Composable
private fun GuestSurfaceViewport(
    vm: VmInstanceEntity,
    viewModel: ConcordeHostViewModel,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(vm.id) {
        onDispose {
            viewModel.detachGuestSurface(vm.id)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                keepScreenOn = true
                requestFocus()

                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        val width = holder.surfaceFrame.width().takeIf { it > 0 } ?: vm.resolutionWidth
                        val height = holder.surfaceFrame.height().takeIf { it > 0 } ?: vm.resolutionHeight
                        viewModel.attachGuestSurface(vm.id, holder.surface, width, height, vm.dpi)
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) {
                        viewModel.attachGuestSurface(vm.id, holder.surface, width, height, vm.dpi)
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        viewModel.detachGuestSurface(vm.id)
                    }
                })

                setOnTouchListener { view, event ->
                    val actionMasked = event.actionMasked
                    val eventTimeNs = event.eventTime * 1_000_000L
                    when (actionMasked) {
                        MotionEvent.ACTION_MOVE -> {
                            for (i in 0 until event.pointerCount) {
                                viewModel.forwardTouch(
                                    vmId = vm.id,
                                    action = MotionEvent.ACTION_MOVE,
                                    pointerId = event.getPointerId(i),
                                    x = event.getX(i),
                                    y = event.getY(i),
                                    pressure = event.getPressure(i),
                                    eventTimeNs = eventTimeNs,
                                )
                            }
                        }

                        MotionEvent.ACTION_POINTER_DOWN,
                        MotionEvent.ACTION_POINTER_UP,
                        -> {
                            val idx = event.actionIndex
                            viewModel.forwardTouch(
                                vmId = vm.id,
                                action = actionMasked,
                                pointerId = event.getPointerId(idx),
                                x = event.getX(idx),
                                y = event.getY(idx),
                                pressure = event.getPressure(idx),
                                eventTimeNs = eventTimeNs,
                            )
                        }

                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL,
                        -> {
                            if (event.pointerCount > 0) {
                                viewModel.forwardTouch(
                                    vmId = vm.id,
                                    action = actionMasked,
                                    pointerId = event.getPointerId(0),
                                    x = event.getX(0),
                                    y = event.getY(0),
                                    pressure = event.getPressure(0),
                                    eventTimeNs = eventTimeNs,
                                )
                            }
                            if (actionMasked == MotionEvent.ACTION_UP) {
                                view.performClick()
                            }
                        }
                    }
                    true
                }

                setOnKeyListener { _, keyCode, keyEvent ->
                    viewModel.forwardKey(
                        vmId = vm.id,
                        action = keyEvent.action,
                        keyCode = keyCode,
                        metaState = keyEvent.metaState,
                        eventTimeNs = keyEvent.eventTime * 1_000_000L,
                    )
                    true
                }
            }
        },
        update = { surfaceView ->
            surfaceView.tag = vm.id
        },
    )
}

@Composable
private fun CapsuleActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x16FFFFFF))
            .clickable(onClick = onClick)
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

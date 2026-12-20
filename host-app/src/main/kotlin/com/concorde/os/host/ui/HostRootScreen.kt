package com.concorde.os.host.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.RefractiveRingUnlock
import com.concorde.os.design.motion.fluidCloudSpring
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import com.concorde.os.protocol.FluidAlertCategory
import com.concorde.os.protocol.RootVerdict
import kotlinx.coroutines.delay

@Composable
fun HostRootScreen(
    viewModel: ConcordeHostViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val instances by viewModel.instances.collectAsStateWithLifecycle()
    val otaState by viewModel.otaState.collectAsStateWithLifecycle()
    val fluidCloud by viewModel.fluidCloudState.collectAsStateWithLifecycle()
    val liveTelemetry by viewModel.liveTelemetry.collectAsStateWithLifecycle()

    val selectedVm = remember(instances, uiState.selectedVmId) {
        instances.firstOrNull { it.id == uiState.selectedVmId } ?: instances.firstOrNull()
    }

    // Priority BackHandler so Back collapses overlays or returns to Control Deck instead of exiting app.
    BackHandler(
        enabled = uiState.smartSidebarOpen ||
            fluidCloud.isExpanded ||
            uiState.activeTab != HostTab.CONTROL_DECK,
    ) {
        when {
            uiState.smartSidebarOpen -> viewModel.setSmartSidebarOpen(false)
            fluidCloud.isExpanded -> viewModel.toggleFluidCloudExpanded()
            uiState.activeTab != HostTab.CONTROL_DECK -> viewModel.selectTab(HostTab.CONTROL_DECK)
        }
    }

    // Remember last non-null toast so exit animation never flashes an empty green pill.
    var lastToast by remember { mutableStateOf<ToastBannerState?>(null) }
    if (uiState.toast != null) {
        lastToast = uiState.toast
    }

    LaunchedEffect(uiState.toast?.id) {
        val activeToast = uiState.toast ?: return@LaunchedEffect
        delay(3_200L)
        viewModel.clearToast(expectedId = activeToast.id)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas),
    ) {
        AnimatedContent(
            targetState = uiState.activeTab,
            transitionSpec = {
                val involvesViewport = targetState == HostTab.VIEWPORT || initialState == HostTab.VIEWPORT
                if (involvesViewport) {
                    // Never apply scale transform to a native SurfaceView plane (avoids cutout/hole artifacts).
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                } else {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.985f, animationSpec = snappySpring()))
                        .togetherWith(
                            fadeOut(tween(140)) + scaleOut(targetScale = 0.985f, animationSpec = snappySpring()),
                        )
                }
            },
            label = "ConcordeHostTabContent",
            modifier = Modifier.fillMaxSize(),
        ) { tab ->
            when (tab) {
                HostTab.CONTROL_DECK -> ControlDeckScreen(
                    viewModel = viewModel,
                    uiState = uiState,
                    instances = instances,
                    fluidCloud = fluidCloud,
                    liveTelemetry = liveTelemetry,
                )

                HostTab.ROM_HUB -> RomHubScreen(
                    viewModel = viewModel,
                    otaState = otaState,
                    hasFluidPill = fluidCloud.primaryAlert != null,
                )

                HostTab.VIEWPORT -> LiveVmViewportScreen(
                    viewModel = viewModel,
                    vm = selectedVm,
                    fluidCloud = fluidCloud,
                    telemetry = selectedVm?.let { liveTelemetry[it.id] },
                    fpsHudVisible = uiState.fpsHudVisible,
                    smartSidebarOpen = uiState.smartSidebarOpen,
                )

                HostTab.SETTINGS -> InstanceSettingsScreen(
                    viewModel = viewModel,
                    uiState = uiState,
                    instances = instances,
                    selectedVm = selectedVm,
                    hasFluidPill = fluidCloud.primaryAlert != null,
                )
            }
        }

        // Top-center floating Fluid Cloud live capsule (non-viewport tabs; Viewport hosts its own action capsule).
        if (uiState.activeTab != HostTab.VIEWPORT && fluidCloud.primaryAlert != null) {
            val primary = fluidCloud.primaryAlert!!

            // Outside-tap scrim collapses expanded Fluid Cloud so underlying headers aren't accidentally tapped.
            if (fluidCloud.isExpanded) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.22f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { viewModel.toggleFluidCloudExpanded() },
                        ),
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(top = 8.dp, start = 16.dp, end = 16.dp),
            ) {
                HostFluidCloudCapsule(
                    alert = primary,
                    expanded = fluidCloud.isExpanded,
                    overflowCount = fluidCloud.overflowCount,
                    onToggleExpand = { viewModel.toggleFluidCloudExpanded() },
                    onActionClick = { actionLabel ->
                        handleFluidCloudAction(
                            alert = primary,
                            actionLabel = actionLabel,
                            viewModel = viewModel,
                        )
                    },
                    onDismiss = { viewModel.dismissFluidCloudAlert(primary.alertId) },
                )
            }
        }

        // Frosted Gaussian-blur floating bottom navigation dock with sliding active indicator.
        AnimatedVisibility(
            visible = uiState.activeTab != HostTab.VIEWPORT,
            enter = slideInVertically(animationSpec = fluidCloudSpring()) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(animationSpec = fluidCloudSpring()) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            OxygenFloatingNavDock(
                activeTab = uiState.activeTab,
                onSelectTab = viewModel::selectTab,
            )
        }

        // Floating toast feedback pill above dock (or above bottom edge in Viewport).
        AnimatedVisibility(
            visible = uiState.toast != null,
            enter = slideInVertically(animationSpec = snappySpring()) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(animationSpec = snappySpring()) { it / 2 } + fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = if (uiState.activeTab == HostTab.VIEWPORT) 24.dp else 92.dp,
                ),
        ) {
            val activeToast = lastToast
            val message = activeToast?.message.orEmpty()
            val isError = activeToast?.isError == true
            val accent = if (isError) {
                OxygenTheme.colors.signatureRed
            } else {
                OxygenTheme.colors.trinityEmerald
            }
            OxygenGlassSurface(
                shape = CircleShape,
                blurRadius = 24.dp,
                glassColor = Color(0xE816161B),
                specularBorderColor = accent.copy(alpha = 0.45f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                onClick = { viewModel.clearToast() },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isError) {
                            Icons.Rounded.ErrorOutline
                        } else {
                            Icons.Rounded.CheckCircle
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = message,
                        style = OxygenTheme.typography.labelLarge,
                        color = Color(0xFFF5F5F7),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Refractive Ring Unlock dialog for approving concorde-sud root prompts (gates both Once & Always!).
        uiState.pendingRootAuthAlert?.let { alert ->
            RootPromptRefractiveDialog(
                alert = alert,
                alwaysAllowMode = uiState.pendingRootAlwaysAllow,
                onAllowOnce = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.ALLOW_ONCE) },
                onAllowAlways = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.ALLOW_ALWAYS) },
                onDeny = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.DENY) },
                onDismiss = viewModel::dismissRootAuthDialog,
            )
        }

        // Confirmation dialog before stopping any running VM instance.
        uiState.pendingStopVmId?.let { stopVmId ->
            val vmName = instances.firstOrNull { it.id == stopVmId }?.name ?: "ConcordeOS VM"
            AlertDialog(
                onDismissRequest = viewModel::dismissStopConfirmation,
                containerColor = OxygenTheme.colors.elevatedCard,
                title = {
                    Text(
                        text = "Stop $vmName?",
                        style = OxygenTheme.typography.titleLarge,
                        color = OxygenTheme.colors.textPrimary,
                    )
                },
                text = {
                    Text(
                        text = "Active guest processes inside this container will be shut down cleanly. Unsaved guest work may be lost.",
                        style = OxygenTheme.typography.bodyMedium,
                        color = OxygenTheme.colors.textSecondary,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.stopInstance(stopVmId, force = false) }) {
                        Text(
                            text = "Stop VM",
                            color = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissStopConfirmation) {
                        Text(text = "Cancel", color = OxygenTheme.colors.textSecondary)
                    }
                },
            )
        }
    }
}

@Composable
internal fun HostFluidCloudCapsule(
    alert: FluidCloudEvent,
    expanded: Boolean,
    overflowCount: Int,
    onToggleExpand: () -> Unit,
    onActionClick: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = parseAccentColor(alert.accentHex, OxygenTheme.colors.signatureRed)
    val icon = when (alert.category) {
        FluidAlertCategory.ROOT_PROMPT -> Icons.Rounded.Security
        FluidAlertCategory.FILE_DROP -> Icons.Rounded.FolderZip
        FluidAlertCategory.OTA_DOWNLOAD -> Icons.Rounded.SystemUpdate
        FluidAlertCategory.VM_STATUS -> Icons.Rounded.Memory
        FluidAlertCategory.MEDIA_PLAYBACK -> Icons.Rounded.Smartphone
        FluidAlertCategory.TIMER -> Icons.Rounded.Memory
        FluidAlertCategory.SCREEN_RECORD -> Icons.Rounded.Smartphone
    }

    val resolvedActions = if (alert.actions.isNotEmpty()) {
        alert.actions.map(::formatFluidActionLabel)
    } else if (alert.category == FluidAlertCategory.ROOT_PROMPT) {
        listOf("Allow", "Deny")
    } else {
        emptyList()
    }

    val hasExplicitDismiss = resolvedActions.any { it.equals("Dismiss", ignoreCase = true) }
    FluidCloudPill(
        title = alert.title,
        subtitle = if (!expanded && overflowCount > 0) {
            "+$overflowCount"
        } else {
            alert.subtitle
        },
        expanded = expanded,
        onToggleExpand = onToggleExpand,
        accentColor = accent,
        leadingIcon = icon,
        progress = alert.progress,
        livePulse = alert.category == FluidAlertCategory.VM_STATUS || alert.category == FluidAlertCategory.ROOT_PROMPT,
        actions = resolvedActions,
        onActionClick = onActionClick,
        modifier = modifier,
        expandedContent = if (alert.category != FluidAlertCategory.ROOT_PROMPT && !hasExplicitDismiss) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (overflowCount > 0) "$overflowCount more live alert(s)" else "Live Alert",
                        style = OxygenTheme.typography.labelSmall,
                        color = Color(0xFF9E9EA8),
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color(0xFFC4C4CE),
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Dismiss",
                            style = OxygenTheme.typography.labelSmall,
                            color = Color(0xFFC4C4CE),
                        )
                    }
                }
            }
        } else {
            null
        },
    )
}

private fun formatFluidActionLabel(raw: String): String = when (raw.trim().uppercase()) {
    "ALLOW_ONCE" -> "Allow"
    "ALLOW_ALWAYS" -> "Always"
    "DENY" -> "Deny"
    "STOP" -> "Stop"
    "DISMISS" -> "Dismiss"
    else -> raw.replace('_', ' ').lowercase().replaceFirstChar { it.uppercaseChar() }
}

private fun handleFluidCloudAction(
    alert: FluidCloudEvent,
    actionLabel: String,
    viewModel: ConcordeHostViewModel,
) {
    val normalized = actionLabel.trim().lowercase()
    when (alert.category) {
        FluidAlertCategory.ROOT_PROMPT -> when {
            normalized.contains("deny") || normalized.contains("reject") ->
                viewModel.respondToRootPrompt(alert.alertId, RootVerdict.DENY)

            normalized.contains("always") ->
                viewModel.requestRootAuthDialog(alert, alwaysAllow = true)

            else ->
                viewModel.requestRootAuthDialog(alert, alwaysAllow = false)
        }

        FluidAlertCategory.OTA_DOWNLOAD -> viewModel.selectTab(HostTab.ROM_HUB)
        FluidAlertCategory.VM_STATUS -> {
            val targetVmId = alert.alertId.removePrefix("vm-status-").takeIf {
                alert.alertId.startsWith("vm-status-") && it.isNotBlank()
            } ?: viewModel.resolveActiveVm()?.id ?: return
            if (normalized.contains("stop")) {
                viewModel.requestStopConfirmation(targetVmId)
            } else {
                viewModel.openViewportFor(targetVmId)
            }
        }

        else -> viewModel.dismissFluidCloudAlert(alert.alertId)
    }
}

@Composable
private fun OxygenFloatingNavDock(
    activeTab: HostTab,
    onSelectTab: (HostTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dockItems = remember {
        listOf(
            Triple(HostTab.CONTROL_DECK, "Deck", Icons.Rounded.Dashboard),
            Triple(HostTab.ROM_HUB, "ROM Hub", Icons.Rounded.SystemUpdate),
            Triple(HostTab.VIEWPORT, "Viewport", Icons.Rounded.Smartphone),
            Triple(HostTab.SETTINGS, "Settings", Icons.Rounded.Tune),
        )
    }
    val activeIndex = dockItems.indexOfFirst { it.first == activeTab }.coerceAtLeast(0)

    OxygenGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        blurRadius = 30.dp,
        glassColor = if (OxygenTheme.colors.isDark) Color(0xD818181D) else Color(0xECFFFFFF),
        specularBorderColor = OxygenTheme.colors.glassSpecularBorder,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val itemWidth = maxWidth / dockItems.size
            val indicatorOffset by animateDpAsState(
                targetValue = itemWidth * activeIndex,
                animationSpec = snappySpring(),
                label = "DockSlidingIndicator",
            )

            // Gliding OxygenOS 16 active pill indicator behind the selected destination.
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(itemWidth)
                    .height(52.dp)
                    .padding(horizontal = 2.dp)
                    .clip(CircleShape)
                    .background(
                        OxygenTheme.colors.signatureRed.copy(
                            alpha = if (OxygenTheme.colors.isDark) 0.22f else 0.13f,
                        ),
                    ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dockItems.forEach { (tab, label, icon) ->
                    val selected = tab == activeTab
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) {
                            oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)
                        } else {
                            OxygenTheme.colors.textSecondary
                        },
                        animationSpec = snappySpring(),
                        label = "DockItemColor",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 0.96f,
                        animationSpec = snappySpring(),
                        label = "DockIconBounce",
                    )

                    val interactionSource = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .oxygenPressScale(interactionSource, pressedScale = 0.92f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = { onSelectTab(tab) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = contentColor,
                            modifier = Modifier
                                .size(21.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = OxygenTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RootPromptRefractiveDialog(
    alert: FluidCloudEvent,
    alwaysAllowMode: Boolean = false,
    onAllowOnce: () -> Unit,
    onAllowAlways: () -> Unit,
    onDeny: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        OxygenGlassSurface(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .imePadding(),
            shape = OxygenShapes.bentoShape,
            blurRadius = 32.dp,
            glassColor = if (OxygenTheme.colors.isDark) Color(0xF0141418) else Color(0xF8FFFFFF),
            specularBorderColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.45f),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.signatureRed.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = OxygenTheme.colors.signatureRed,
                        modifier = Modifier.size(24.dp),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                RedOneText(
                    text = alert.title,
                    style = OxygenTheme.typography.headlineSmall,
                    baseColor = OxygenTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = alert.subtitle,
                    style = OxygenTheme.typography.bodyMedium,
                    color = OxygenTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(16.dp))

                RefractiveRingUnlock(
                    onUnlocked = if (alwaysAllowMode) onAllowAlways else onAllowOnce,
                    label = if (alwaysAllowMode) {
                        "Hold to Always Grant Root"
                    } else {
                        "Hold to Grant Root (Once)"
                    },
                    holdDurationMs = 760,
                    accentColor = OxygenTheme.colors.signatureRed,
                    sensorSize = 84.dp,
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = onDeny),
                        color = OxygenTheme.colors.secondaryContainer,
                        shape = CircleShape,
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Deny",
                                style = OxygenTheme.typography.labelLarge,
                                color = OxygenTheme.colors.textPrimary,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = if (alwaysAllowMode) onAllowOnce else onAllowAlways),
                        color = OxygenTheme.colors.signatureRed.copy(alpha = 0.16f),
                        shape = CircleShape,
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (alwaysAllowMode) "Allow Once" else "Always Allow",
                                style = OxygenTheme.typography.labelLarge,
                                color = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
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

package com.concorde.os.host.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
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

    // Auto-dismiss transient feedback toast pill after 3.2 seconds.
    LaunchedEffect(uiState.toastMessage) {
        if (uiState.toastMessage != null) {
            delay(3_200L)
            viewModel.clearToast()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas),
    ) {
        AnimatedContent(
            targetState = uiState.activeTab,
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.985f, animationSpec = snappySpring()))
                    .togetherWith(
                        fadeOut(tween(140)) + scaleOut(targetScale = 0.985f, animationSpec = snappySpring()),
                    )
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
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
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

        // Frosted Gaussian-blur floating bottom navigation dock.
        AnimatedVisibility(
            visible = uiState.activeTab != HostTab.VIEWPORT,
            enter = slideInVertically(animationSpec = fluidCloudSpring()) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(animationSpec = fluidCloudSpring()) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            OxygenFloatingNavDock(
                activeTab = uiState.activeTab,
                onSelectTab = viewModel::selectTab,
            )
        }

        // Floating toast feedback pill above dock (or above bottom edge in Viewport).
        AnimatedVisibility(
            visible = uiState.toastMessage != null,
            enter = slideInVertically(animationSpec = snappySpring()) { it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(animationSpec = snappySpring()) { it / 2 } + fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = if (uiState.activeTab == HostTab.VIEWPORT) 24.dp else 92.dp,
                ),
        ) {
            val message = uiState.toastMessage.orEmpty()
            val accent = if (uiState.toastIsError) {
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
                modifier = Modifier.clickable { viewModel.clearToast() },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (uiState.toastIsError) {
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

        // Refractive Ring Unlock dialog for approving concorde-sud root prompts.
        uiState.pendingRootAuthAlert?.let { alert ->
            RootPromptRefractiveDialog(
                alert = alert,
                onAllowOnce = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.ALLOW_ONCE) },
                onAllowAlways = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.ALLOW_ALWAYS) },
                onDeny = { viewModel.respondToRootPrompt(alert.alertId, RootVerdict.DENY) },
                onDismiss = viewModel::dismissRootAuthDialog,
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
        expandedContent = if (alert.category != FluidAlertCategory.ROOT_PROMPT) {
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
                viewModel.respondToRootPrompt(alert.alertId, RootVerdict.ALLOW_ALWAYS)

            else ->
                viewModel.requestRootAuthDialog(alert)
        }

        FluidAlertCategory.OTA_DOWNLOAD -> viewModel.selectTab(HostTab.ROM_HUB)
        FluidAlertCategory.VM_STATUS -> {
            if (normalized.contains("stop")) {
                viewModel.resolveActiveVm()?.let { viewModel.stopInstance(it.id) }
            } else {
                viewModel.resolveActiveVm()?.let { viewModel.openViewportFor(it.id) }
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

    OxygenGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        blurRadius = 30.dp,
        glassColor = OxygenTheme.colors.frostedGlass,
        specularBorderColor = OxygenTheme.colors.glassSpecularBorder,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dockItems.forEach { (tab, label, icon) ->
                val selected = tab == activeTab
                val pillColor by animateColorAsState(
                    targetValue = if (selected) {
                        OxygenTheme.colors.signatureRed.copy(alpha = if (OxygenTheme.colors.isDark) 0.22f else 0.14f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = snappySpring(),
                    label = "DockPillBg",
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) {
                        OxygenTheme.colors.signatureRed
                    } else {
                        OxygenTheme.colors.textSecondary
                    },
                    animationSpec = snappySpring(),
                    label = "DockItemColor",
                )

                val interactionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(pillColor)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = { onSelectTab(tab) },
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = contentColor,
                        modifier = Modifier.size(21.dp),
                    )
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

@Composable
internal fun RootPromptRefractiveDialog(
    alert: FluidCloudEvent,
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
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = OxygenShapes.bentoShape,
            blurRadius = 32.dp,
            glassColor = if (OxygenTheme.colors.isDark) Color(0xF0141418) else Color(0xF5FFFFFF),
            specularBorderColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.45f),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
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
                    onUnlocked = onAllowOnce,
                    label = "Hold to Grant Root (Once)",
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
                            .clickable(onClick = onAllowAlways),
                        color = OxygenTheme.colors.signatureRed.copy(alpha = 0.16f),
                        shape = CircleShape,
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Always Allow",
                                style = OxygenTheme.typography.labelLarge,
                                color = OxygenTheme.colors.signatureRed,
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

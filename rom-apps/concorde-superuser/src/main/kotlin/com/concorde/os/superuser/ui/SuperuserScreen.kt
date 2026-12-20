package com.concorde.os.superuser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.motion.RefractiveRingUnlock
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantRequest
import com.concorde.os.protocol.RootVerdict
import com.concorde.os.superuser.ipc.ConcordeSudSocketClient
import com.concorde.os.superuser.model.OverlayModule
import com.concorde.os.superuser.model.SuperuserCatalog
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConcordeSuperuserScreen(
    socketClient: ConcordeSudSocketClient,
    initialStealthMode: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val socketOnline = remember { socketClient.isSocketAvailable() }

    var pendingRequest by remember { mutableStateOf<RootGrantRequest?>(SuperuserCatalog.samplePendingRequest) }
    var showApprovalSheet by remember { mutableStateOf(false) }
    var selectedVerdictForRing by remember { mutableStateOf(RootVerdict.ALLOW_ONCE) }
    var stealthUnmount by remember { mutableStateOf(initialStealthMode) }
    var policies by remember { mutableStateOf(SuperuserCatalog.defaultPolicies) }
    var auditLogs by remember { mutableStateOf(SuperuserCatalog.defaultAuditLogs) }
    var modules by remember { mutableStateOf(loadModulesWithFallback()) }

    fun finalizeVerdict(request: RootGrantRequest, verdict: RootVerdict) {
        val now = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        auditLogs = SuperuserCatalog.recordVerdict(auditLogs, request, verdict, now)
        if (verdict == RootVerdict.ALLOW_ALWAYS || verdict == RootVerdict.DENY) {
            policies = SuperuserCatalog.applyPolicyToggle(
                policies,
                request.packageName,
                allowed = verdict == RootVerdict.ALLOW_ALWAYS,
            )
        }
        pendingRequest = null
        showApprovalSheet = false
        scope.launch {
            socketClient.sendDecision(
                requestId = request.requestId,
                verdict = verdict,
                rememberPolicy = verdict == RootVerdict.ALLOW_ALWAYS,
                stealthUnmount = stealthUnmount,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .oxygenRubberBandOverscroll()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = OxygenSpacing.screenGutter),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Superuser",
                    style = OxygenTheme.typography.headlineLarge,
                    color = OxygenTheme.colors.textPrimary,
                )
                RedOneText(
                    text = if (socketOnline) {
                        "concorde-sud • UID 0 Live"
                    } else {
                        "concorde-sud • Standalone Preview"
                    },
                    style = OxygenTheme.typography.bodySmall,
                    baseColor = OxygenTheme.colors.textSecondary,
                )
            }
            Surface(
                shape = CircleShape,
                color = if (stealthUnmount) {
                    OxygenTheme.colors.warningAmber.copy(alpha = 0.20f)
                } else {
                    OxygenTheme.colors.signatureRed.copy(alpha = 0.18f)
                },
            ) {
                Text(
                    text = if (stealthUnmount) "STEALTH" else "UID 0",
                    style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (stealthUnmount) OxygenTheme.colors.warningAmber else OxygenTheme.colors.signatureRed,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Live Fluid Cloud Root Approval Banner
        val activeReq = pendingRequest
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (activeReq != null) {
                FluidCloudPill(
                    title = "Root Approval Needed",
                    subtitle = "${activeReq.packageName} • uid=${activeReq.uid}",
                    expanded = true,
                    accentColor = OxygenTheme.colors.signatureRed,
                    leadingIcon = Icons.Rounded.Security,
                    actions = listOf("Approve", "Deny"),
                    onActionClick = { label ->
                        if (label == "Approve") {
                            showApprovalSheet = true
                        } else {
                            finalizeVerdict(activeReq, RootVerdict.DENY)
                        }
                    },
                )
            } else {
                FluidCloudPill(
                    title = "All Requests Handled",
                    subtitle = "Tap to simulate incoming su grant",
                    expanded = false,
                    accentColor = OxygenTheme.colors.trinityEmerald,
                    leadingIcon = Icons.Rounded.Security,
                    livePulse = false,
                    onToggleExpand = { pendingRequest = SuperuserCatalog.samplePendingRequest },
                )
            }
        }

        // One-tap Stealth / Unmount Root Toggle (--stealth-unmount)
        OxygenGroupedCard(sectionTitle = "Isolation Controls") {
            OxygenSettingRow(
                title = "Stealth / Unmount Root",
                subtitle = "Passes --stealth-unmount to hide su mounts from guest apps",
                icon = Icons.Rounded.VisibilityOff,
                iconBadgeColor = if (stealthUnmount) OxygenTheme.colors.warningAmber else OxygenTheme.colors.signatureRed,
                checked = stealthUnmount,
                switchActiveColor = OxygenTheme.colors.warningAmber,
                onCheckedChange = { next ->
                    stealthUnmount = next
                    scope.launch {
                        socketClient.sendDecision(
                            requestId = "stealth_${System.currentTimeMillis()}",
                            verdict = RootVerdict.DENY,
                            rememberPolicy = false,
                            stealthUnmount = next,
                        )
                    }
                },
            )
        }

        // Per-App Persistent Allow/Deny Toggles
        OxygenGroupedCard(sectionTitle = "Persistent App Policies") {
            policies.forEachIndexed { idx, policy ->
                if (idx > 0) OxygenHairlineDivider(startIndent = 50.dp)
                OxygenSettingRow(
                    title = policy.label,
                    subtitle = "${policy.packageName} • uid=${policy.uid}",
                    icon = Icons.Rounded.Terminal,
                    iconBadgeColor = if (policy.allowed) OxygenTheme.colors.signatureRed else OxygenTheme.colors.secondaryContainer,
                    checked = policy.allowed,
                    switchActiveColor = OxygenTheme.colors.signatureRed,
                    onCheckedChange = { enabled ->
                        policies = SuperuserCatalog.applyPolicyToggle(policies, policy.packageName, enabled)
                    },
                )
            }
        }

        // Overlay Module Manager (/data/adb/concorde_modules)
        OxygenGroupedCard(sectionTitle = "Overlay Modules (${SuperuserCatalog.MODULES_DIR})") {
            modules.forEachIndexed { idx, module ->
                if (idx > 0) OxygenHairlineDivider(startIndent = 50.dp)
                OxygenSettingRow(
                    title = "${module.name} ${module.version}",
                    subtitle = module.description,
                    icon = Icons.Rounded.Extension,
                    iconBadgeColor = if (module.enabled) OxygenTheme.colors.oxygenBlue else OxygenTheme.colors.secondaryContainer,
                    checked = module.enabled,
                    switchActiveColor = OxygenTheme.colors.oxygenBlue,
                    onCheckedChange = { enabled ->
                        modules = modules.map { m -> if (m.id == module.id) m.copy(enabled = enabled) else m }
                    },
                )
            }
        }

        // Timestamped Audit Log Timeline
        OxygenGroupedCard(sectionTitle = "Audit Log Timeline") {
            auditLogs.forEachIndexed { idx, entry ->
                if (idx > 0) OxygenHairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = OxygenTheme.colors.textTertiary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry.packageName,
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            VerdictBadge(entry.verdict)
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "UID ${entry.uid} • PID ${entry.pid} • ${entry.timestampLabel}",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textTertiary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "$ ${entry.command}",
                            style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    // RefractiveRingUnlock Approval Sheet
    val req = pendingRequest
    if (showApprovalSheet && req != null) {
        AlertDialog(
            onDismissRequest = { showApprovalSheet = false },
            containerColor = OxygenTheme.colors.elevatedCard,
            title = {
                Column {
                    Text(
                        text = "Authorize Root Grant",
                        style = OxygenTheme.typography.titleLarge,
                        color = OxygenTheme.colors.textPrimary,
                    )
                    Text(
                        text = "${req.packageName} (uid=${req.uid}, pid=${req.pid})",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = OxygenTheme.colors.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = req.command,
                            style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            RootVerdict.ALLOW_ONCE to "Allow Once",
                            RootVerdict.ALLOW_ALWAYS to "Always",
                            RootVerdict.DENY to "Deny",
                        ).forEach { (verdict, label) ->
                            val selected = selectedVerdictForRing == verdict
                            Surface(
                                shape = CircleShape,
                                color = when {
                                    selected && verdict == RootVerdict.DENY -> OxygenTheme.colors.warningAmber
                                    selected -> OxygenTheme.colors.signatureRed
                                    else -> OxygenTheme.colors.secondaryContainer
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedVerdictForRing = verdict },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = OxygenTheme.typography.labelSmall,
                                        color = if (selected) Color.White else OxygenTheme.colors.textPrimary,
                                    )
                                }
                            }
                        }
                    }

                    RefractiveRingUnlock(
                        label = "Hold to confirm ${selectedVerdictForRing.name}",
                        accentColor = if (selectedVerdictForRing == RootVerdict.DENY) {
                            OxygenTheme.colors.warningAmber
                        } else {
                            OxygenTheme.colors.signatureRed
                        },
                        onUnlocked = { finalizeVerdict(req, selectedVerdictForRing) },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { finalizeVerdict(req, selectedVerdictForRing) }) {
                    Text("Confirm", color = OxygenTheme.colors.signatureRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showApprovalSheet = false }) {
                    Text("Cancel", color = OxygenTheme.colors.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun VerdictBadge(verdict: RootVerdict) {
    val (label, bg) = when (verdict) {
        RootVerdict.ALLOW_ONCE -> "ONCE" to OxygenTheme.colors.oxygenBlue
        RootVerdict.ALLOW_ALWAYS -> "ALLOW" to OxygenTheme.colors.trinityEmerald
        RootVerdict.DENY -> "DENY" to OxygenTheme.colors.signatureRed
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg.copy(alpha = 0.20f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = bg,
        )
    }
}

private fun loadModulesWithFallback(): List<OverlayModule> {
    val dir = File(SuperuserCatalog.MODULES_DIR)
    if (!dir.exists() || !dir.isDirectory) {
        return SuperuserCatalog.defaultModules
    }
    val entries = runCatching { dir.listFiles()?.filter { it.isDirectory }.orEmpty() }.getOrDefault(emptyList())
    if (entries.isEmpty()) return SuperuserCatalog.defaultModules
    return entries.map { folder ->
        OverlayModule(
            id = folder.name,
            name = folder.name.replace('_', ' ').replaceFirstChar { it.uppercase() },
            version = "installed",
            description = "Overlay module mounted from ${folder.absolutePath}",
            enabled = !File(folder, "disable").exists(),
        )
    }
}

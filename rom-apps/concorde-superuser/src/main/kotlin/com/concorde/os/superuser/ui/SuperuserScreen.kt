package com.concorde.os.superuser.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.motion.RefractiveRingUnlock
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.protocol.ConcordeControlMessage.RootGrantRequest
import com.concorde.os.protocol.RootVerdict
import com.concorde.os.superuser.ipc.ConcordeSudSocketClient
import com.concorde.os.superuser.model.OverlayModule
import com.concorde.os.superuser.model.SuperuserCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface ModulesLoadState {
    data object Loading : ModulesLoadState
    data class Live(val modules: List<OverlayModule>) : ModulesLoadState
    data class Preview(val modules: List<OverlayModule>, val reason: String) : ModulesLoadState
}

@Composable
fun ConcordeSuperuserScreen(
    socketClient: ConcordeSudSocketClient,
    initialStealthMode: Boolean = false,
    stealthTriggerSeq: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = OxygenTheme.colors.isDark
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)

    var socketOnline by remember { mutableStateOf(false) }
    var pendingRequest by remember { mutableStateOf<RootGrantRequest?>(SuperuserCatalog.samplePendingRequest) }
    var showApprovalSheet by remember { mutableStateOf(false) }
    var selectedVerdictForRing by remember { mutableStateOf(RootVerdict.ALLOW_ONCE) }
    var stealthUnmount by remember { mutableStateOf(initialStealthMode) }
    var policies by remember { mutableStateOf(SuperuserCatalog.defaultPolicies) }
    var auditLogs by remember { mutableStateOf(SuperuserCatalog.defaultAuditLogs) }
    var modulesState by remember { mutableStateOf<ModulesLoadState>(ModulesLoadState.Loading) }

    LaunchedEffect(socketClient) {
        socketOnline = withContext(Dispatchers.IO) { socketClient.isSocketAvailable() }
        modulesState = withContext(Dispatchers.IO) { loadModulesAsync() }
    }

    LaunchedEffect(stealthTriggerSeq) {
        if (stealthTriggerSeq > 0) {
            stealthUnmount = true
            val res = socketClient.setStealthUnmount(true)
            val msg = when {
                res.isFailure -> "Stealth IPC failed: ${res.exceptionOrNull()?.message}"
                res.getOrNull() == true -> "Stealth Unmount enabled on concorde-sud"
                res.getOrNull() == false -> "Daemon rejected Stealth Unmount request"
                else -> "Stealth Unmount enabled (standalone preview)"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun finalizeVerdict(request: RootGrantRequest, verdict: RootVerdict) {
        val now = auditTimeFormat.get()?.format(Date()).orEmpty()
        auditLogs = SuperuserCatalog.recordVerdict(auditLogs, request, verdict, now)
        if (verdict == RootVerdict.ALLOW_ALWAYS || verdict == RootVerdict.DENY) {
            policies = SuperuserCatalog.applyPolicyToggle(
                policies = policies,
                packageName = request.packageName,
                allowed = verdict == RootVerdict.ALLOW_ALWAYS,
                uid = request.uid,
            )
        }
        pendingRequest = null
        showApprovalSheet = false
        scope.launch {
            val res = socketClient.sendDecision(
                requestId = request.requestId,
                verdict = verdict,
                rememberPolicy = verdict != RootVerdict.ALLOW_ONCE,
                stealthUnmount = stealthUnmount,
            )
            if (res.isFailure) {
                Toast.makeText(context, "Decision IPC error: ${res.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            } else if (res.getOrNull() == false) {
                Toast.makeText(context, "concorde-sud did not confirm verdict", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
            .imePadding()
            .oxygenRubberBandOverscroll()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = OxygenSpacing.screenGutter),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .oxygenEntranceReveal(index = 0, replayKey = "su_hdr"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Superuser",
                    style = OxygenTheme.typography.headlineLarge,
                    color = OxygenTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                RedOneText(
                    text = if (socketOnline) {
                        "concorde-sud • UID 0 Live"
                    } else {
                        "concorde-sud • Standalone Preview"
                    },
                    style = OxygenTheme.typography.bodySmall,
                    baseColor = OxygenTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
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
                    color = if (stealthUnmount) semanticAmber else semanticRed,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Live Fluid Cloud Root Approval Banner
        val activeReq = pendingRequest
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .oxygenEntranceReveal(index = 1, replayKey = "su_banner")
                .oxygenShimmer(
                    enabled = activeReq != null,
                    highlightColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.08f),
                    durationMs = 2000,
                ),
            contentAlignment = Alignment.Center,
        ) {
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
                            selectedVerdictForRing = RootVerdict.ALLOW_ONCE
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

        // One-tap Stealth / Unmount Root Toggle (aligned with concorde_sud_main.cpp root.stealth_unmount)
        OxygenGroupedCard(
            sectionTitle = "Isolation Controls",
            modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "su_stealth"),
        ) {
            OxygenSettingRow(
                title = "Stealth / Unmount Root",
                subtitle = "Sends root.stealth_unmount to hide su mounts from guest apps",
                icon = Icons.Rounded.VisibilityOff,
                iconBadgeColor = if (stealthUnmount) OxygenTheme.colors.warningAmber else OxygenTheme.colors.signatureRed,
                checked = stealthUnmount,
                switchActiveColor = OxygenTheme.colors.warningAmber,
                onCheckedChange = { next ->
                    stealthUnmount = next
                    scope.launch {
                        val res = socketClient.setStealthUnmount(next)
                        val msg = when {
                            res.isFailure -> "Stealth IPC failed: ${res.exceptionOrNull()?.message}"
                            res.getOrNull() == true -> if (next) "Stealth Unmount active" else "Stealth Unmount disabled"
                            res.getOrNull() == false -> "Daemon did not confirm stealth state"
                            else -> if (next) "Stealth enabled (standalone preview)" else "Stealth disabled (standalone preview)"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }

        // Per-App Persistent Allow/Deny Toggles
        OxygenGroupedCard(
            sectionTitle = "Persistent App Policies",
            modifier = Modifier.oxygenEntranceReveal(index = 3, replayKey = "su_policies"),
        ) {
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
                        policies = SuperuserCatalog.applyPolicyToggle(policies, policy.packageName, enabled, uid = policy.uid)
                    },
                )
            }
        }

        // Overlay Module Manager (/data/adb/concorde_modules)
        val moduleSectionTitle = when (val st = modulesState) {
            is ModulesLoadState.Loading -> "Overlay Modules (Scanning...)"
            is ModulesLoadState.Live -> "Overlay Modules (${SuperuserCatalog.MODULES_DIR})"
            is ModulesLoadState.Preview -> "Overlay Modules (Preview)"
        }
        OxygenGroupedCard(
            sectionTitle = moduleSectionTitle,
            modifier = Modifier.oxygenEntranceReveal(index = 4, replayKey = "su_modules"),
        ) {
            when (val st = modulesState) {
                is ModulesLoadState.Loading -> {
                    Text(
                        text = "Scanning ${SuperuserCatalog.MODULES_DIR}...",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                is ModulesLoadState.Live -> {
                    if (st.modules.isEmpty()) {
                        Text(
                            text = "No overlay modules installed in ${SuperuserCatalog.MODULES_DIR}.",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textTertiary,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    } else {
                        ModuleListRows(st.modules) { updated ->
                            modulesState = ModulesLoadState.Live(updated)
                        }
                    }
                }
                is ModulesLoadState.Preview -> {
                    Text(
                        text = st.reason,
                        style = OxygenTheme.typography.labelSmall,
                        color = semanticAmber,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    ModuleListRows(st.modules) { updated ->
                        modulesState = ModulesLoadState.Preview(updated, st.reason)
                    }
                }
            }
        }

        // Timestamped Audit Log Timeline
        OxygenGroupedCard(
            sectionTitle = "Audit Log Timeline",
            modifier = Modifier.oxygenEntranceReveal(index = 5, replayKey = "su_logs"),
        ) {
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
                            Spacer(modifier = Modifier.width(8.dp))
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
                            style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    // RefractiveRingUnlock Approval Sheet (no one-tap bypass button!)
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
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
                            style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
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
                            val bg = when {
                                selected && verdict == RootVerdict.DENY -> OxygenTheme.colors.warningAmber
                                selected -> OxygenTheme.colors.signatureRed
                                else -> OxygenTheme.colors.secondaryContainer
                            }
                            val interaction = remember { MutableInteractionSource() }
                            Surface(
                                shape = CircleShape,
                                color = bg,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 38.dp)
                                    .oxygenPressScale(interaction, pressedScale = 0.94f)
                                    .clip(CircleShape)
                                    .clickable(interactionSource = interaction, indication = null) {
                                        selectedVerdictForRing = verdict
                                    },
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) oxygenOnAccent(bg) else OxygenTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    val verdictLabel = when (selectedVerdictForRing) {
                        RootVerdict.ALLOW_ONCE -> "Allow Once"
                        RootVerdict.ALLOW_ALWAYS -> "Always Allow"
                        RootVerdict.DENY -> "Deny"
                    }
                    RefractiveRingUnlock(
                        label = "Hold to confirm $verdictLabel",
                        accentColor = if (selectedVerdictForRing == RootVerdict.DENY) {
                            OxygenTheme.colors.warningAmber
                        } else {
                            OxygenTheme.colors.signatureRed
                        },
                        onUnlocked = { finalizeVerdict(req, selectedVerdictForRing) },
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showApprovalSheet = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Cancel", color = OxygenTheme.colors.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun ModuleListRows(
    modules: List<OverlayModule>,
    onModulesUpdated: (List<OverlayModule>) -> Unit,
) {
    modules.forEachIndexed { idx, module ->
        if (idx > 0) OxygenHairlineDivider(startIndent = 50.dp)
        OxygenSettingRow(
            title = module.name,
            subtitle = module.description,
            trailingValue = module.version,
            icon = Icons.Rounded.Extension,
            iconBadgeColor = if (module.enabled) OxygenTheme.colors.oxygenBlue else OxygenTheme.colors.secondaryContainer,
            checked = module.enabled,
            switchActiveColor = OxygenTheme.colors.oxygenBlue,
            onCheckedChange = { enabled ->
                onModulesUpdated(
                    modules.map { m -> if (m.id == module.id) m.copy(enabled = enabled) else m },
                )
            },
        )
    }
}

@Composable
private fun VerdictBadge(verdict: RootVerdict) {
    val isDark = OxygenTheme.colors.isDark
    val (label, rawColor) = when (verdict) {
        RootVerdict.ALLOW_ONCE -> "ONCE" to OxygenTheme.colors.oxygenBlue
        RootVerdict.ALLOW_ALWAYS -> "ALLOW" to OxygenTheme.colors.trinityEmerald
        RootVerdict.DENY -> "DENY" to OxygenTheme.colors.signatureRed
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(rawColor.copy(alpha = 0.20f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = oxygenSemanticText(rawColor, isDark),
        )
    }
}

private val auditTimeFormat = ThreadLocal.withInitial {
    SimpleDateFormat("HH:mm:ss", Locale.US)
}

private fun loadModulesAsync(): ModulesLoadState {
    val dir = File(SuperuserCatalog.MODULES_DIR)
    if (!dir.exists() || !dir.isDirectory) {
        return ModulesLoadState.Preview(
            modules = SuperuserCatalog.defaultModules,
            reason = "${SuperuserCatalog.MODULES_DIR} not mounted — showing reference catalog.",
        )
    }
    val listing = runCatching { dir.listFiles()?.filter { it.isDirectory } }.getOrNull()
        ?: return ModulesLoadState.Preview(
            modules = SuperuserCatalog.defaultModules,
            reason = "Permission denied scanning ${SuperuserCatalog.MODULES_DIR} — showing reference catalog.",
        )
    val installed = listing.map { folder ->
        OverlayModule(
            id = folder.name,
            name = folder.name.replace('_', ' ').replaceFirstChar { it.uppercaseChar() },
            version = "installed",
            description = "Mounted at ${folder.absolutePath}",
            enabled = !File(folder, "disable").exists(),
        )
    }
    return ModulesLoadState.Live(installed)
}

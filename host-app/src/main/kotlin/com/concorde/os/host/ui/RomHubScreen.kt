package com.concorde.os.host.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.AutoDarkAppIcon
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.WaydroidImageVariant
import com.concorde.os.host.data.WaydroidInstallState
import com.concorde.os.protocol.RomReleaseEntry
import java.io.IOException
import kotlin.math.roundToInt

private data class SuiteAppMeta(
    val packageTitle: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RomHubScreen(
    viewModel: ConcordeHostViewModel,
    otaState: OtaDownloadState,
    hasFluidPill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val waydroidState by viewModel.waydroidState.collectAsStateWithLifecycle()
    val enginePackaged = remember { viewModel.isWayondroidEnginePackaged() }
    val api28Warning = remember { viewModel.isApi28Host }
    val topPadding = if (hasFluidPill) 64.dp else 14.dp
    val isTransferActive = otaState is OtaDownloadState.Downloading ||
        otaState is OtaDownloadState.VerifyingAndExtracting ||
        otaState is OtaDownloadState.CheckingManifest

    val vromLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val displayName = queryDisplayName(context, uri) ?: "waydroid-image.vrom"
            viewModel.importWaydroidVrom(displayName) {
                context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Unable to open selected .vrom package")
            }
        }
    }

    val sideloadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val displayName = queryDisplayName(context, uri) ?: "concorde-rom-sideload.tar.zst"
            viewModel.sideloadLocalArchive(displayName) {
                context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Unable to open selected ROM archive")
            }
        }
    }

    val activeRelease: RomReleaseEntry? = remember(otaState) {
        when (otaState) {
            is OtaDownloadState.ManifestReady -> otaState.manifest.resolveLatestRelease()
            else -> null
        }
    }

    val defaultChangelog = remember {
        listOf(
            "Initial ConcordeOS 16.0.0-mach1 (BreakMach) ARM64 GSI release with 1:1 OnePlus OxygenOS 16 visual and motion parity",
            "Baked-in ConcordeOS System Suite: ConcordeLauncher (Flux Themes 2.0 & Shelf), ConcordeSystemUI (Fluid Cloud & Split Control Center), ConcordeSettings, ConcordeSuperuser, and ConcordeTerminal",
            "Pre-rooted container-safe concorde-sud daemon bridged to Fluid Cloud live root approval prompts",
            "Static priority-999 OxygenOS 16 RRO theme overlay (#000000 OLED canvas, #EB0028 Signature Red, 24dp squircle geometry) and 60fps kinetic boot animation",
        )
    }

    val suiteApps = remember {
        listOf(
            SuiteAppMeta("ConcordeLauncher", "Flux Themes 2.0, Shelf & Parallel Motion", Icons.Rounded.Apps, Color(0xFFEB0028)),
            SuiteAppMeta("ConcordeSystemUI", "Fluid Cloud & Split Control Center", Icons.Rounded.Smartphone, Color(0xFF1A73E8)),
            SuiteAppMeta("ConcordeSettings", "About Bento Grid & Trinity Engine Lab", Icons.Rounded.Settings, Color(0xFF1DB954)),
            SuiteAppMeta("ConcordeSuperuser", "concorde-sud Root Policies & Stealth", Icons.Rounded.Security, Color(0xFFF5A623)),
            SuiteAppMeta("ConcordeTerminal", "ARM64 Shell with Instant su Bridge", Icons.Rounded.Terminal, Color(0xFF8B5CF6)),
        )
    }

    val displayedVersion = activeRelease?.version ?: when (otaState) {
        is OtaDownloadState.Downloading -> otaState.version
        is OtaDownloadState.VerifyingAndExtracting -> otaState.version
        is OtaDownloadState.Installed -> otaState.version
        else -> "16.0.0-mach1"
    }
    val displayedCodename = activeRelease?.codename ?: "BreakMach"
    val displayedGsiBase = activeRelease?.gsiUpstream ?: "aosp-arm64-ab-vanilla"
    val displayedArch = activeRelease?.architecture ?: "arm64-v8a"
    val displayedChangelog = activeRelease?.changelog?.takeIf { it.isNotEmpty() } ?: defaultChangelog
    val displayedSuite = activeRelease?.includedSuite ?: suiteApps.map { it.packageTitle }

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
            // OxygenOS 16 Software Update Title Bar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenEntranceReveal(index = 0, replayKey = "rom_hdr"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ROM Hub",
                            style = OxygenTheme.typography.headlineLarge,
                            color = OxygenTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Software Update • OTA & Sideload",
                            style = OxygenTheme.typography.labelMedium,
                            color = OxygenTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val refreshInteraction = remember { MutableInteractionSource() }
                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .oxygenPressScale(refreshInteraction, pressedScale = 0.90f, enabled = !isTransferActive)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = refreshInteraction,
                                indication = null,
                                enabled = !isTransferActive,
                                onClick = { viewModel.refreshOtaManifest() },
                            ),
                        color = OxygenTheme.colors.elevatedCard,
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Check for Updates",
                                tint = if (isTransferActive) {
                                    OxygenTheme.colors.textTertiary
                                } else {
                                    OxygenTheme.colors.textPrimary
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // Luminous ConcordeOS 16.0.0 • Break Mach Hero Banner with specular shimmer sweep
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenEntranceReveal(index = 1, replayKey = "rom_hero"),
                    shape = OxygenShapes.bentoShape,
                    color = if (OxygenTheme.colors.isDark) Color(0xFF101014) else Color(0xFFFFFFFF),
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .oxygenShimmer(
                                enabled = isTransferActive || otaState is OtaDownloadState.Idle,
                                highlightColor = if (OxygenTheme.colors.isDark) {
                                    Color.White.copy(alpha = 0.08f)
                                } else {
                                    OxygenTheme.colors.signatureRed.copy(alpha = 0.06f)
                                },
                                durationMs = 2600,
                            )
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        OxygenTheme.colors.signatureRed.copy(alpha = if (OxygenTheme.colors.isDark) 0.28f else 0.14f),
                                        OxygenTheme.colors.oxygenBlue.copy(alpha = if (OxygenTheme.colors.isDark) 0.14f else 0.08f),
                                        Color.Transparent,
                                    ),
                                ),
                            )
                            .padding(20.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    color = OxygenTheme.colors.signatureRed,
                                    shape = CircleShape,
                                ) {
                                    Text(
                                        text = activeRelease?.oxygenParityVersion ?: "OS16.0",
                                        style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                                StatusPillBadge(
                                    text = "$displayedArch • GSI",
                                    accent = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, OxygenTheme.colors.isDark),
                                    icon = Icons.Rounded.Memory,
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                RedOneText(
                                    text = "ConcordeOS 16.0.0",
                                    style = OxygenTheme.typography.headlineLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.6).sp,
                                    ),
                                    baseColor = OxygenTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                RedOneText(
                                    text = "$displayedVersion • $displayedCodename",
                                    style = OxygenTheme.typography.titleMedium,
                                    baseColor = OxygenTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusPillBadge(
                                    text = "Android ${activeRelease?.androidBaseVersion ?: "16"} Base",
                                    accent = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, OxygenTheme.colors.isDark),
                                    icon = Icons.Rounded.SystemUpdate,
                                )
                                if (activeRelease?.preRooted != false) {
                                    StatusPillBadge(
                                        text = activeRelease?.rootProvider ?: "concorde-sud",
                                        accent = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                                        icon = Icons.Rounded.Security,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Rootless Wayondroid Android 13+ (LineageOS 20) Engine Card
            item {
                WaydroidAndroid13Card(
                    state = waydroidState,
                    enginePackaged = enginePackaged,
                    api28Warning = api28Warning,
                    onInstallVariant = viewModel::installWaydroidVariant,
                    onCancel = viewModel::cancelActiveWaydroidInstall,
                    onImportVrom = { vromLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "rom_waydroid"),
                )
            }

            // Live OTA Download / Verification / Cancel / Retry / Sideload Action Card
            item {
                OtaStatusActionCard(
                    otaState = otaState,
                    latestRelease = activeRelease,
                    isTransferActive = isTransferActive,
                    onCheckUpdates = { viewModel.refreshOtaManifest() },
                    onDownloadRelease = { viewModel.startOtaDownloadAndInstall(it) },
                    onCancelTransfer = { viewModel.cancelActiveOta() },
                    onSideloadClick = {
                        // Use "*/*" alone so Android 9 (API 28) DocumentsUI never grays out .tar.zst/.vrom files.
                        sideloadLauncher.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier.oxygenEntranceReveal(index = 3, replayKey = "rom_ota"),
                )
            }

            // Grouped 20.dp Official Changelog Card
            item {
                OxygenGroupedCard(
                    sectionTitle = "Official Changelog",
                    modifier = Modifier.oxygenEntranceReveal(index = 3, replayKey = "rom_changelog"),
                ) {
                    displayedChangelog.forEachIndexed { index, note ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(OxygenTheme.colors.signatureRed),
                            )
                            Text(
                                text = note,
                                style = OxygenTheme.typography.bodyMedium,
                                color = OxygenTheme.colors.textPrimary,
                            )
                        }
                        if (index < displayedChangelog.lastIndex) {
                            OxygenHairlineDivider(startIndent = 19.dp)
                        }
                    }
                }
            }

            // Grouped 20.dp ARM64 AOSP GSI Base & Integrity Card
            item {
                OxygenGroupedCard(sectionTitle = "System Base & Integrity") {
                    IntegrityRow(
                        label = "Upstream GSI Base",
                        value = displayedGsiBase,
                        valueColor = OxygenTheme.colors.textPrimary,
                    )
                    OxygenHairlineDivider()
                    IntegrityRow(
                        label = "Architecture ABI",
                        value = displayedArch,
                        valueColor = OxygenTheme.colors.trinityEmerald,
                    )
                    OxygenHairlineDivider()
                    IntegrityRow(
                        label = "Root Provider",
                        value = activeRelease?.rootProvider ?: "concorde-sud (container-safe)",
                        valueColor = OxygenTheme.colors.signatureRed,
                    )
                    if (activeRelease != null && activeRelease.sizeBytes > 0L) {
                        OxygenHairlineDivider()
                        IntegrityRow(
                            label = "Compressed Size",
                            value = formatByteCount(activeRelease.sizeBytes),
                            valueColor = OxygenTheme.colors.textSecondary,
                        )
                    }
                    val isFallback = (otaState as? OtaDownloadState.ManifestReady)?.isFallbackCatalog == true
                    val digest = when (otaState) {
                        is OtaDownloadState.Installed -> otaState.sha256
                        is OtaDownloadState.ManifestReady -> activeRelease?.sha256.orEmpty()
                        else -> ""
                    }
                    val hasRealDigest = digest.length == 64 && digest.any { it != '0' }
                    if (digest.isNotBlank()) {
                        OxygenHairlineDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = hasRealDigest) {
                                    clipboardManager.setText(AnnotatedString(digest))
                                    viewModel.showToast("SHA-256 copied to clipboard")
                                }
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (hasRealDigest && !isFallback) {
                                            Icons.Rounded.Verified
                                        } else {
                                            Icons.Rounded.WarningAmber
                                        },
                                        contentDescription = null,
                                        tint = oxygenSemanticText(
                                            if (hasRealDigest && !isFallback) OxygenTheme.colors.trinityEmerald else OxygenTheme.colors.warningAmber,
                                            OxygenTheme.colors.isDark,
                                        ),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = if (hasRealDigest && !isFallback) "SHA-256 Digest" else "Offline Catalog (Unverified)",
                                        style = OxygenTheme.typography.labelMedium,
                                        color = OxygenTheme.colors.textSecondary,
                                    )
                                }
                                if (hasRealDigest) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy SHA-256",
                                        tint = OxygenTheme.colors.textTertiary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            SelectionContainer {
                                Text(
                                    text = if (hasRealDigest) digest else "Refresh online to fetch verified release checksum.",
                                    style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
                                    color = OxygenTheme.colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // Grouped 20.dp 5-app Pre-Installed OxygenOS Suite checklist
            item {
                OxygenGroupedCard(sectionTitle = "Pre-Installed OxygenOS 16 Suite (5 Apps)") {
                    suiteApps.forEachIndexed { index, app ->
                        val included = displayedSuite.any { it.equals(app.packageTitle, ignoreCase = true) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AutoDarkAppIcon(
                                label = app.packageTitle,
                                icon = app.icon,
                                accentColor = app.accent,
                                tileSize = 42.dp,
                                cornerRadius = 12.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.packageTitle,
                                    style = OxygenTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                    color = OxygenTheme.colors.textPrimary,
                                )
                                Text(
                                    text = app.subtitle,
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = if (included) "Included" else "Optional",
                                tint = if (included) {
                                    OxygenTheme.colors.trinityEmerald
                                } else {
                                    OxygenTheme.colors.textTertiary
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (index < suiteApps.lastIndex) {
                            OxygenHairlineDivider(startIndent = 54.dp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaydroidAndroid13Card(
    state: WaydroidInstallState,
    enginePackaged: Boolean,
    api28Warning: Boolean,
    onInstallVariant: (WaydroidImageVariant) -> Unit,
    onCancel: () -> Unit,
    onImportVrom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isInstalling = state is WaydroidInstallState.Installing
    val emeraldInk = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, OxygenTheme.colors.isDark)
    val amberInk = oxygenSemanticText(OxygenTheme.colors.warningAmber, OxygenTheme.colors.isDark)
    val blueInk = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, OxygenTheme.colors.isDark)
    val redInk = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)

    OxygenGroupedCard(
        sectionTitle = "Android 13+ Rootless Engine (Wayondroid)",
        modifier = modifier,
        verticalPadding = 16.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    RedOneText(
                        text = "Waydroid · LineageOS 20",
                        style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        baseColor = OxygenTheme.colors.textPrimary,
                    )
                    Text(
                        text = "tawcroot + binderd + vine_wl (GPL-3.0 / MIT)",
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPillBadge(
                    text = if (enginePackaged) "Engine Ready" else "Unpackaged",
                    accent = if (enginePackaged) emeraldInk else amberInk,
                    icon = if (enginePackaged) Icons.Rounded.Verified else Icons.Rounded.WarningAmber,
                )
            }

            // Honest device & upstream limitations notice
            Surface(
                shape = OxygenShapes.groupedCardShape,
                color = if (api28Warning) {
                    OxygenTheme.colors.warningAmber.copy(alpha = if (OxygenTheme.colors.isDark) 0.14f else 0.10f)
                } else {
                    OxygenTheme.colors.oxygenBlue.copy(alpha = if (OxygenTheme.colors.isDark) 0.12f else 0.08f)
                },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (api28Warning) Icons.Rounded.WarningAmber else Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = if (api28Warning) amberInk else blueInk,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp),
                    )
                    Text(
                        text = buildString {
                            if (api28Warning) {
                                append("Android 9 (API 28) detected: Zygote seccomp blocks raw memfd_create inside tawcroot. Android 10+ (API 29+) with 6 GB+ RAM is recommended to boot Android 13. ")
                            } else {
                                append("Recommended: Android 10+ (API 29+) & 6 GB+ RAM. ")
                            }
                            append("Uses software rendering (vinefb). Future Android 14–17 .vrom images wait on upstream packed APEX support. Images download directly from ota.waydro.id.")
                        },
                        style = OxygenTheme.typography.bodySmall,
                        color = OxygenTheme.colors.textPrimary,
                    )
                }
            }

            when (state) {
                is WaydroidInstallState.Installing -> {
                    val frac = state.progress?.coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = state.label,
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (frac != null) {
                                RedOneText(
                                    text = "${(frac * 100f).roundToInt()}%",
                                    style = OxygenTheme.typography.labelLarge,
                                    baseColor = blueInk,
                                )
                            }
                        }
                        if (frac != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(CircleShape)
                                    .background(OxygenTheme.colors.secondaryContainer),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(OxygenTheme.colors.oxygenBlue),
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                                color = OxygenTheme.colors.oxygenBlue,
                                trackColor = OxygenTheme.colors.secondaryContainer,
                            )
                        }
                        Text(
                            text = state.stage,
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                }
                is WaydroidInstallState.Ready -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = emeraldInk,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "${state.version} installed — tap Boot on Control Deck to launch.",
                            style = OxygenTheme.typography.bodySmall,
                            color = emeraldInk,
                        )
                    }
                }
                is WaydroidInstallState.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = redInk,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = state.reason,
                            style = OxygenTheme.typography.bodySmall,
                            color = redInk,
                        )
                    }
                }
                WaydroidInstallState.Idle -> Unit
            }

            if (isInstalling) {
                Button(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OxygenTheme.colors.secondaryContainer,
                        contentColor = OxygenTheme.colors.textPrimary,
                    ),
                ) {
                    Icon(imageVector = Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Cancel Waydroid Download", style = OxygenTheme.typography.labelLarge)
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val vanillaInteraction = remember { MutableInteractionSource() }
                    Button(
                        onClick = { onInstallVariant(WaydroidImageVariant.LINEAGE20_VANILLA) },
                        interactionSource = vanillaInteraction,
                        enabled = enginePackaged,
                        modifier = Modifier.height(44.dp).oxygenPressScale(vanillaInteraction, enabled = enginePackaged),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OxygenTheme.colors.oxygenBlue,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(imageVector = Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "A13 Vanilla",
                            style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }

                    val gappsInteraction = remember { MutableInteractionSource() }
                    Button(
                        onClick = { onInstallVariant(WaydroidImageVariant.LINEAGE20_GAPPS) },
                        interactionSource = gappsInteraction,
                        enabled = enginePackaged,
                        modifier = Modifier.height(44.dp).oxygenPressScale(gappsInteraction, enabled = enginePackaged),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OxygenTheme.colors.signatureRed,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(imageVector = Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "A13 Google Play",
                            style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }

                    val vromInteraction = remember { MutableInteractionSource() }
                    Surface(
                        modifier = Modifier
                            .height(44.dp)
                            .oxygenPressScale(vromInteraction, pressedScale = 0.94f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = vromInteraction,
                                indication = null,
                                onClick = onImportVrom,
                            ),
                        color = OxygenTheme.colors.secondaryContainer,
                        shape = CircleShape,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = "Import .vrom",
                                tint = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Import .vrom",
                                style = OxygenTheme.typography.labelLarge,
                                color = OxygenTheme.colors.textPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OtaStatusActionCard(
    otaState: OtaDownloadState,
    latestRelease: RomReleaseEntry?,
    isTransferActive: Boolean,
    onCheckUpdates: () -> Unit,
    onDownloadRelease: (RomReleaseEntry) -> Unit,
    onCancelTransfer: () -> Unit,
    onSideloadClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val emeraldInk = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, OxygenTheme.colors.isDark)
    val amberInk = oxygenSemanticText(OxygenTheme.colors.warningAmber, OxygenTheme.colors.isDark)
    val redInk = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)

    OxygenGroupedCard(modifier = modifier, verticalPadding = 16.dp) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (otaState) {
                is OtaDownloadState.Idle -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDownload,
                            contentDescription = null,
                            tint = OxygenTheme.colors.oxygenBlue,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ready to check OTA channel",
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = "Supports HTTP-Range resume & SHA-256 verification",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                        }
                    }
                }

                is OtaDownloadState.CheckingManifest -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = OxygenTheme.colors.signatureRed,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Checking rom-manifest.json...",
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = otaState.url,
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                is OtaDownloadState.ManifestReady -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (otaState.isFallbackCatalog) Icons.Rounded.WarningAmber else Icons.Rounded.Verified,
                            contentDescription = null,
                            tint = if (otaState.isFallbackCatalog) amberInk else emeraldInk,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            RedOneText(
                                text = if (otaState.isFallbackCatalog) {
                                    "Offline preview (${otaState.manifest.latestVersion})"
                                } else {
                                    "Release ${otaState.manifest.latestVersion} available"
                                },
                                style = OxygenTheme.typography.titleSmall,
                                baseColor = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = if (otaState.isFallbackCatalog) {
                                    "Could not reach GitHub Releases; connect and refresh before downloading."
                                } else {
                                    "Channel: ${otaState.manifest.channel} • ${otaState.manifest.releases.size} release(s)"
                                },
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                        }
                    }
                }

                is OtaDownloadState.Downloading -> {
                    val hasKnownTotal = otaState.totalBytes > 0L
                    val ratio = if (hasKnownTotal) {
                        (otaState.bytesRead.toFloat() / otaState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val animatedRatio by animateFloatAsState(
                        targetValue = ratio,
                        animationSpec = tween(durationMillis = 220),
                        label = "OtaDownloadProgress",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RedOneText(
                                text = "Downloading ${otaState.version}",
                                style = OxygenTheme.typography.titleSmall,
                                baseColor = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            RedOneText(
                                text = if (hasKnownTotal) "${(ratio * 100f).roundToInt()}%" else "LIVE",
                                style = OxygenTheme.typography.labelLarge,
                                baseColor = redInk,
                            )
                        }
                        if (hasKnownTotal) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(CircleShape)
                                    .background(OxygenTheme.colors.secondaryContainer),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(animatedRatio.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(OxygenTheme.colors.signatureRed),
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(CircleShape),
                                color = OxygenTheme.colors.signatureRed,
                                trackColor = OxygenTheme.colors.secondaryContainer,
                            )
                        }
                        Text(
                            text = buildString {
                                append(formatByteCount(otaState.bytesRead))
                                if (hasKnownTotal) {
                                    append(" / ")
                                    append(formatByteCount(otaState.totalBytes))
                                }
                                if (otaState.resumedFromOffset > 0L) {
                                    append(" • Resumed from ")
                                    append(formatByteCount(otaState.resumedFromOffset))
                                }
                            },
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                }

                is OtaDownloadState.VerifyingAndExtracting -> {
                    val safeTarget = if (otaState.progress.isFinite()) otaState.progress.coerceIn(0f, 1f) else 0f
                    val animatedProgress by animateFloatAsState(
                        targetValue = safeTarget,
                        animationSpec = tween(durationMillis = 220),
                        label = "OtaVerifyProgress",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = otaState.stage,
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            RedOneText(
                                text = "${(animatedProgress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                                style = OxygenTheme.typography.labelLarge,
                                baseColor = emeraldInk,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                                .background(OxygenTheme.colors.secondaryContainer),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(OxygenTheme.colors.trinityEmerald),
                            )
                        }
                        Text(
                            text = "Verifying SHA-256 checksum & unpacking ARM64 rootfs",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                }

                is OtaDownloadState.Installed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = emeraldInk,
                            modifier = Modifier.size(26.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            RedOneText(
                                text = "ConcordeOS ${otaState.version} Installed",
                                style = OxygenTheme.typography.titleSmall,
                                baseColor = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = otaState.rootfsPath,
                                style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
                                color = OxygenTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                is OtaDownloadState.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = redInk,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Notice",
                                style = OxygenTheme.typography.titleSmall,
                                color = redInk,
                            )
                            Text(
                                text = otaState.reason,
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                        }
                    }
                }
            }

            val retryRelease = (otaState as? OtaDownloadState.Error)?.retryRelease
            val canDownload = latestRelease != null && (otaState as? OtaDownloadState.ManifestReady)?.isFallbackCatalog != true
            val primaryInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    otaState is OtaDownloadState.Downloading || otaState is OtaDownloadState.VerifyingAndExtracting -> {
                        Button(
                            onClick = onCancelTransfer,
                            interactionSource = primaryInteraction,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .oxygenPressScale(primaryInteraction),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxygenTheme.colors.secondaryContainer,
                                contentColor = OxygenTheme.colors.textPrimary,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Cancel Transfer",
                                style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    retryRelease != null -> {
                        Button(
                            onClick = { onDownloadRelease(retryRelease) },
                            interactionSource = primaryInteraction,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .oxygenPressScale(primaryInteraction),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxygenTheme.colors.signatureRed,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Retry Download",
                                style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    canDownload -> {
                        Button(
                            onClick = { onDownloadRelease(latestRelease!!) },
                            interactionSource = primaryInteraction,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .oxygenPressScale(primaryInteraction),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxygenTheme.colors.signatureRed,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Download & Install",
                                style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    else -> {
                        Button(
                            onClick = onCheckUpdates,
                            enabled = !isTransferActive,
                            interactionSource = primaryInteraction,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .oxygenPressScale(primaryInteraction, enabled = !isTransferActive),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxygenTheme.colors.signatureRed,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Check Updates",
                                style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                val sideInteraction = remember { MutableInteractionSource() }
                Surface(
                    modifier = Modifier
                        .height(46.dp)
                        .oxygenPressScale(sideInteraction, pressedScale = 0.94f, enabled = !isTransferActive)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = sideInteraction,
                            indication = null,
                            enabled = !isTransferActive,
                            onClick = onSideloadClick,
                        ),
                    color = OxygenTheme.colors.secondaryContainer.copy(alpha = if (isTransferActive) 0.5f else 1f),
                    shape = CircleShape,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Sideload Local .tar.zst",
                            tint = if (isTransferActive) OxygenTheme.colors.textTertiary else OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = ".tar.zst",
                            style = OxygenTheme.typography.labelLarge,
                            color = if (isTransferActive) OxygenTheme.colors.textTertiary else OxygenTheme.colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegrityRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    val accessibleValueColor = oxygenSemanticText(valueColor, OxygenTheme.colors.isDark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = OxygenTheme.typography.bodyMedium,
            color = OxygenTheme.colors.textSecondary,
            modifier = Modifier.weight(0.45f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = OxygenTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = if (valueColor == OxygenTheme.colors.textPrimary || valueColor == OxygenTheme.colors.textSecondary) {
                valueColor
            } else {
                accessibleValueColor
            },
            modifier = Modifier.weight(0.55f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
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

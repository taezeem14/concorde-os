package com.concorde.os.host.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concorde.os.design.components.AutoDarkAppIcon
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.silkySpring
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.protocol.RomReleaseEntry
import java.io.IOException

private data class SuiteAppMeta(
    val packageTitle: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
)

@Composable
fun RomHubScreen(
    viewModel: ConcordeHostViewModel,
    otaState: OtaDownloadState,
    hasFluidPill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val topPadding = if (hasFluidPill) 60.dp else 14.dp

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
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "ROM Hub",
                            style = OxygenTheme.typography.headlineLarge,
                            color = OxygenTheme.colors.textPrimary,
                        )
                        Text(
                            text = "Software Update • OTA & Sideload",
                            style = OxygenTheme.typography.labelMedium,
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { viewModel.refreshOtaManifest() },
                        color = OxygenTheme.colors.elevatedCard,
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Check for Updates",
                                tint = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // Luminous ConcordeOS 16.0.0 • Break Mach Hero Banner
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = OxygenShapes.bentoShape,
                    color = if (OxygenTheme.colors.isDark) Color(0xFF101014) else Color(0xFFFFFFFF),
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        OxygenTheme.colors.signatureRed.copy(alpha = if (OxygenTheme.colors.isDark) 0.28f else 0.14f),
                                        OxygenTheme.colors.oxygenBlue.copy(alpha = if (OxygenTheme.colors.isDark) 0.14f else 0.08f),
                                        Color.Transparent,
                                    ),
                                ),
                            )
                            .padding(22.dp),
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
                                    accent = OxygenTheme.colors.trinityEmerald,
                                    icon = Icons.Rounded.Memory,
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                RedOneText(
                                    text = "ConcordeOS 16.0.0",
                                    style = OxygenTheme.typography.displaySmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.8).sp,
                                    ),
                                    baseColor = OxygenTheme.colors.textPrimary,
                                )
                                RedOneText(
                                    text = "$displayedVersion • $displayedCodename",
                                    style = OxygenTheme.typography.titleMedium,
                                    baseColor = OxygenTheme.colors.textSecondary,
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPillBadge(
                                    text = "Android ${activeRelease?.androidBaseVersion ?: "16"} Base",
                                    accent = OxygenTheme.colors.oxygenBlue,
                                    icon = Icons.Rounded.SystemUpdate,
                                )
                                if (activeRelease?.preRooted != false) {
                                    StatusPillBadge(
                                        text = activeRelease?.rootProvider ?: "concorde-sud",
                                        accent = OxygenTheme.colors.signatureRed,
                                        icon = Icons.Rounded.Security,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Live OTA Download / Verification / Sideload Action Card
            item {
                OtaStatusActionCard(
                    otaState = otaState,
                    latestRelease = activeRelease,
                    onCheckUpdates = { viewModel.refreshOtaManifest() },
                    onDownloadRelease = { viewModel.startOtaDownloadAndInstall(it) },
                    onSideloadClick = {
                        sideloadLauncher.launch(
                            arrayOf(
                                "application/zstd",
                                "application/x-zstd",
                                "application/x-tar",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                )
            }

            // Grouped 20.dp Official Changelog Card
            item {
                OxygenGroupedCard(sectionTitle = "Official Changelog") {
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
                    val digest = when (otaState) {
                        is OtaDownloadState.Installed -> otaState.sha256
                        is OtaDownloadState.ManifestReady -> activeRelease?.sha256.orEmpty()
                        else -> ""
                    }
                    if (digest.isNotBlank()) {
                        OxygenHairlineDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = OxygenTheme.colors.trinityEmerald,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "SHA-256 Digest",
                                    style = OxygenTheme.typography.labelMedium,
                                    color = OxygenTheme.colors.textSecondary,
                                )
                            }
                            Text(
                                text = digest,
                                style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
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

@Composable
private fun OtaStatusActionCard(
    otaState: OtaDownloadState,
    latestRelease: RomReleaseEntry?,
    onCheckUpdates: () -> Unit,
    onDownloadRelease: (RomReleaseEntry) -> Unit,
    onSideloadClick: () -> Unit,
) {
    OxygenGroupedCard(verticalPadding = 16.dp) {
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
                            imageVector = Icons.Rounded.Verified,
                            contentDescription = null,
                            tint = OxygenTheme.colors.trinityEmerald,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            RedOneText(
                                text = "Release ${otaState.manifest.latestVersion} available",
                                style = OxygenTheme.typography.titleSmall,
                                baseColor = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = "Channel: ${otaState.manifest.channel} • ${otaState.manifest.releases.size} release(s)",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                        }
                    }
                }

                is OtaDownloadState.Downloading -> {
                    val ratio = if (otaState.totalBytes > 0L) {
                        (otaState.bytesRead.toFloat() / otaState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val animatedRatio by animateFloatAsState(
                        targetValue = ratio,
                        animationSpec = silkySpring(),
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
                            )
                            RedOneText(
                                text = "${(ratio * 100f).toInt()}%",
                                style = OxygenTheme.typography.labelLarge,
                                baseColor = OxygenTheme.colors.signatureRed,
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
                                    .fillMaxWidth(animatedRatio)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(OxygenTheme.colors.signatureRed),
                            )
                        }
                        Text(
                            text = buildString {
                                append(formatByteCount(otaState.bytesRead))
                                if (otaState.totalBytes > 0L) {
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
                    val animatedProgress by animateFloatAsState(
                        targetValue = otaState.progress.coerceIn(0f, 1f),
                        animationSpec = silkySpring(),
                        label = "OtaVerifyProgress",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = otaState.stage,
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.textPrimary,
                            )
                            RedOneText(
                                text = "${(animatedProgress * 100f).toInt()}%",
                                style = OxygenTheme.typography.labelLarge,
                                baseColor = OxygenTheme.colors.trinityEmerald,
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
                                    .fillMaxWidth(animatedProgress)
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
                            tint = OxygenTheme.colors.trinityEmerald,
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
                                style = OxygenTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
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
                            tint = OxygenTheme.colors.signatureRed,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Notice",
                                style = OxygenTheme.typography.titleSmall,
                                color = OxygenTheme.colors.signatureRed,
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (latestRelease != null) {
                    Button(
                        onClick = { onDownloadRelease(latestRelease) },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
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
                        )
                    }
                } else {
                    Button(
                        onClick = onCheckUpdates,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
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
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSideloadClick),
                    color = OxygenTheme.colors.secondaryContainer,
                    shape = CircleShape,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Sideload Local .tar.zst",
                            tint = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = ".tar.zst",
                            style = OxygenTheme.typography.labelLarge,
                            color = OxygenTheme.colors.textPrimary,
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
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = OxygenTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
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

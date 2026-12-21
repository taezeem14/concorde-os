package com.concorde.os.host.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.host.data.CuratedGuestApp
import com.concorde.os.host.data.GuestAppCategory
import com.concorde.os.host.data.GuestAppInstallState
import com.concorde.os.host.data.OtaDownloadState
import com.concorde.os.host.data.WaydroidImageVariant
import com.concorde.os.host.data.WaydroidInstallState
import java.io.IOException
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RomHubScreen(
    viewModel: ConcordeHostViewModel,
    @Suppress("UNUSED_PARAMETER") otaState: OtaDownloadState,
    hasFluidPill: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val waydroidState by viewModel.waydroidState.collectAsStateWithLifecycle()
    val guestAppState by viewModel.guestAppState.collectAsStateWithLifecycle()
    val enginePackaged by viewModel.enginePackaged.collectAsStateWithLifecycle()
    val gpuPackaged by viewModel.gpuPackaged.collectAsStateWithLifecycle()
    val isApi28 = remember { viewModel.isApi28Host }
    val gpuHostSupported = remember { viewModel.isGpuHostSupported }
    var autoPairVendor by remember { mutableStateOf(true) }

    val topPadding = if (hasFluidPill) 64.dp else 14.dp
    val isDark = OxygenTheme.colors.isDark
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)

    val universalRomLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveRomUriName(context, uri) ?: "custom-rom.zip"
            viewModel.importUniversalRom(
                displayName = fileName,
                inputStreamProvider = {
                    context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open selected ROM file")
                },
                autoPairWaydroidVendor = autoPairVendor,
            )
        }
    }

    val localApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveRomUriName(context, uri) ?: "app.apk"
            viewModel.installLocalGuestApk(
                displayName = fileName,
                inputStreamProvider = {
                    context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open selected APK file")
                },
            )
        }
    }

    val isRomBusy = waydroidState is WaydroidInstallState.Installing
    val isAppBusy = guestAppState is GuestAppInstallState.Working

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding(),
            contentPadding = PaddingValues(
                start = OxygenSpacing.screenGutter,
                end = OxygenSpacing.screenGutter,
                top = topPadding,
                bottom = 112.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RedOneText(
                        text = "ROM & Guest Hub",
                        style = OxygenTheme.typography.headlineLarge,
                        baseColor = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Android 13–16 Containers · Vulkan GPU · Real 3rd-Party Launchers",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 1. One-Tap Official Android 13 (Waydroid LineageOS 20)
            item {
                OxygenGroupedCard(sectionTitle = "One-Tap Android 13 (Recommended)") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(OxygenShapes.iconTileShape)
                                    .background(OxygenTheme.colors.oxygenBlue.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Smartphone,
                                    contentDescription = null,
                                    tint = semanticBlue,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "LineageOS 20 · Android 13 (ARM64)",
                                    style = OxygenTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = OxygenTheme.colors.textPrimary,
                                )
                                Text(
                                    text = "Full rootless Android 13 via tawcroot + binderd + Wayland compositor.",
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textSecondary,
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HubBadge(
                                text = if (enginePackaged) "Engine Ready" else "Engine Missing",
                                accent = if (enginePackaged) semanticEmerald else semanticRed,
                                icon = Icons.Rounded.Verified,
                            )
                            HubBadge(
                                text = when {
                                    gpuPackaged && gpuHostSupported -> "Vulkan GPU (gfxstream)"
                                    isApi28 -> "Android 9 Compat + ANGLE"
                                    else -> "Software ANGLE"
                                },
                                accent = if (gpuPackaged && gpuHostSupported) semanticEmerald else semanticBlue,
                                icon = Icons.Rounded.Memory,
                            )
                        }

                        when (val st = waydroidState) {
                            is WaydroidInstallState.Installing -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = st.stage,
                                            style = OxygenTheme.typography.bodySmall,
                                            color = semanticBlue,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (st.progress != null) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "${(st.progress * 100f).roundToInt()}%",
                                                style = OxygenTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = semanticBlue,
                                            )
                                        }
                                    }
                                    if (st.progress != null) {
                                        LinearProgressIndicator(
                                            progress = { st.progress.coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape),
                                            color = OxygenTheme.colors.oxygenBlue,
                                            trackColor = OxygenTheme.colors.secondaryContainer,
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape),
                                            color = OxygenTheme.colors.oxygenBlue,
                                            trackColor = OxygenTheme.colors.secondaryContainer,
                                        )
                                    }
                                    Surface(
                                        color = OxygenTheme.colors.secondaryContainer,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { viewModel.cancelActiveWaydroidInstall() },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Rounded.Close, null, tint = OxygenTheme.colors.textPrimary, modifier = Modifier.size(14.dp))
                                            Text("Cancel", style = OxygenTheme.typography.labelSmall, color = OxygenTheme.colors.textPrimary)
                                        }
                                    }
                                }
                            }

                            is WaydroidInstallState.Ready -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = semanticEmerald, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "${st.version} installed — boot it from Control Deck.",
                                        style = OxygenTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = semanticEmerald,
                                    )
                                }
                            }

                            is WaydroidInstallState.Error -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.ErrorOutline, null, tint = semanticRed, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = st.reason,
                                        style = OxygenTheme.typography.bodySmall,
                                        color = semanticRed,
                                    )
                                }
                            }

                            WaydroidInstallState.Idle -> Unit
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { viewModel.installWaydroidVariant(WaydroidImageVariant.LINEAGE20_VANILLA) },
                                enabled = !isRomBusy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OxygenTheme.colors.oxygenBlue,
                                    contentColor = oxygenOnAccent(OxygenTheme.colors.oxygenBlue),
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 46.dp),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Vanilla", style = OxygenTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                onClick = { viewModel.installWaydroidVariant(WaydroidImageVariant.LINEAGE20_GAPPS) },
                                enabled = !isRomBusy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OxygenTheme.colors.signatureRed,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 46.dp),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Google Play", style = OxygenTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // 2. Universal ROM / GSI / ZIP / payload.bin Importer (Android 13–16 Experimental)
            item {
                OxygenGroupedCard(sectionTitle = "Universal ROM / GSI Importer (Android 13–16)") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Import any ARM64 Android ROM or Treble GSI directly from storage: .zip (including A/B OTA payload.bin), .vrom, raw or sparse .img, .img.xz, .img.gz, .img.zst, or .tar.zst.",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                        Text(
                            text = "Experimental Android 14–16 GSI support: automatically unpacks multi-partition images (system/product/system_ext/odm) and packed .apex/.capex modules on boot.",
                            style = OxygenTheme.typography.bodySmall,
                            color = semanticAmber,
                        )

                        OxygenHairlineDivider()

                        OxygenSettingRow(
                            title = "Auto-pair Waydroid MAINLINE vendor",
                            subtitle = "Automatically adds Waydroid hwcomposer & audio vendor.img when importing standalone GSIs",
                            icon = Icons.Rounded.AutoAwesome,
                            iconBadgeColor = OxygenTheme.colors.trinityEmerald,
                            checked = autoPairVendor,
                            onCheckedChange = { autoPairVendor = it },
                            switchActiveColor = OxygenTheme.colors.trinityEmerald,
                        )

                        Button(
                            onClick = { universalRomLauncher.launch(arrayOf("*/*")) },
                            enabled = !isRomBusy,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxygenTheme.colors.secondaryContainer,
                                contentColor = OxygenTheme.colors.textPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Import Any .zip / .vrom / .img / .img.xz / payload.bin",
                                style = OxygenTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // 3. Real Third-Party Launchers & OxygenOS Guest Experience
            item {
                OxygenGroupedCard(sectionTitle = "Guest Launchers & OxygenOS Feel") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Install real open-source launchers, icon packs, and app stores directly into your running Android guest — no toy placeholder apps.",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )

                        when (val appSt = guestAppState) {
                            is GuestAppInstallState.Working -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = OxygenTheme.colors.signatureRed,
                                    )
                                    Text(
                                        text = "${appSt.label}: ${appSt.stage}",
                                        style = OxygenTheme.typography.bodySmall,
                                        color = semanticBlue,
                                    )
                                }
                            }
                            is GuestAppInstallState.Done -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = semanticEmerald, modifier = Modifier.size(18.dp))
                                    Text(appSt.message, style = OxygenTheme.typography.bodySmall, color = semanticEmerald)
                                }
                            }
                            is GuestAppInstallState.Error -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.ErrorOutline, null, tint = semanticRed, modifier = Modifier.size(18.dp))
                                    Text(appSt.reason, style = OxygenTheme.typography.bodySmall, color = semanticRed)
                                }
                            }
                            GuestAppInstallState.Idle -> Unit
                        }

                        // Quick OxygenOS Guest Preset + Local APK Sideload
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { viewModel.applyOxygenOsGuestPreset() },
                                enabled = !isAppBusy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OxygenTheme.colors.signatureRed,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("OxygenOS Preset", style = OxygenTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                onClick = {
                                    localApkLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                                },
                                enabled = !isAppBusy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OxygenTheme.colors.secondaryContainer,
                                    contentColor = OxygenTheme.colors.textPrimary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                            ) {
                                Icon(Icons.Rounded.InstallMobile, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Install .apk", style = OxygenTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        OxygenHairlineDivider()

                        viewModel.guestAppCatalog.forEachIndexed { index, app ->
                            GuestCatalogRow(
                                app = app,
                                enabled = !isAppBusy,
                                onInstall = { viewModel.installCuratedGuestApp(app) },
                            )
                            if (index < viewModel.guestAppCatalog.lastIndex) {
                                OxygenHairlineDivider(startIndent = 50.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuestCatalogRow(
    app: CuratedGuestApp,
    enabled: Boolean,
    onInstall: () -> Unit,
) {
    val accent = when (app.category) {
        GuestAppCategory.LAUNCHER -> OxygenTheme.colors.signatureRed
        GuestAppCategory.ICONS -> OxygenTheme.colors.oxygenBlue
        GuestAppCategory.STORE -> OxygenTheme.colors.trinityEmerald
    }
    val icon = when (app.category) {
        GuestAppCategory.LAUNCHER -> Icons.Rounded.Home
        GuestAppCategory.ICONS -> Icons.Rounded.Palette
        GuestAppCategory.STORE -> Icons.Rounded.Storefront
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = app.name,
                    style = OxygenTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = OxygenTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${app.category.label} · ${app.license}",
                    style = OxygenTheme.typography.labelSmall,
                    color = OxygenTheme.colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = app.summary,
                style = OxygenTheme.typography.bodySmall,
                color = OxygenTheme.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            color = if (enabled) accent.copy(alpha = 0.16f) else OxygenTheme.colors.secondaryContainer,
            shape = CircleShape,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onInstall),
        ) {
            Text(
                text = "Install",
                style = OxygenTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (enabled) oxygenSemanticText(accent, OxygenTheme.colors.isDark) else OxygenTheme.colors.textTertiary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun HubBadge(
    text: String,
    accent: Color,
    icon: ImageVector,
) {
    Surface(
        color = accent.copy(alpha = 0.14f),
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
            Text(
                text = text,
                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun resolveRomUriName(context: Context, uri: Uri): String? {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                val name = cursor.getString(idx)
                if (!name.isNullOrBlank()) return name
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
}

package com.concorde.os.settings.ui

import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.concorde.os.design.components.AnimatedRedOneCounter
import com.concorde.os.design.components.OxygenBentoTile
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSettingRow
import com.concorde.os.design.components.OxygenSwitch
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.HardwareSpoofPresets
import com.concorde.os.protocol.TrinityMode
import com.concorde.os.settings.ipc.ConcordeSocketClient
import com.concorde.os.settings.model.SettingsCatalog
import com.concorde.os.settings.model.SettingsPage
import com.concorde.os.settings.model.SettingsUiState
import com.concorde.os.settings.model.SharedFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private sealed interface ShareScanResult {
    data object Loading : ShareScanResult
    data class Live(val entries: List<SharedFileEntry>) : ShareScanResult
    data class Unavailable(val reason: String) : ShareScanResult
}

@Composable
fun ConcordeSettingsRoot(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    initialPage: SettingsPage = SettingsPage.HOME,
    socketClient: ConcordeSocketClient,
) {
    var currentPage by remember(initialPage) { mutableStateOf(initialPage) }
    // Hoist search and home scroll above Crossfade so returning preserves user context
    var homeSearchQuery by remember { mutableStateOf("") }
    val homeScrollState = rememberScrollState()

    BackHandler(enabled = currentPage != SettingsPage.HOME) {
        currentPage = SettingsPage.HOME
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
            .imePadding(),
    ) {
        Crossfade(targetState = currentPage, label = "SettingsPageTransition") { page ->
            when (page) {
                SettingsPage.HOME -> SettingsHomePage(
                    state = state,
                    searchQuery = homeSearchQuery,
                    onSearchQueryChange = { homeSearchQuery = it },
                    scrollState = homeScrollState,
                    onNavigate = { currentPage = it },
                )
                SettingsPage.WALLPAPER_STYLE -> WallpaperStylePage(
                    state = state,
                    onStateChange = onStateChange,
                    onBack = { currentPage = SettingsPage.HOME },
                )
                SettingsPage.TRINITY_ENGINE -> TrinityEnginePage(
                    state = state,
                    onStateChange = onStateChange,
                    onBack = { currentPage = SettingsPage.HOME },
                )
                SettingsPage.PRIVACY_SPOOFER -> PrivacySpooferPage(
                    state = state,
                    onStateChange = onStateChange,
                    socketClient = socketClient,
                    onBack = { currentPage = SettingsPage.HOME },
                )
                SettingsPage.HOST_BRIDGE -> HostBridgePage(
                    state = state,
                    onStateChange = onStateChange,
                    onBack = { currentPage = SettingsPage.HOME },
                )
                SettingsPage.ABOUT_CONCORDE -> AboutConcordePage(
                    state = state,
                    onStateChange = onStateChange,
                    onBack = { currentPage = SettingsPage.HOME },
                )
            }
        }
    }
}

@Composable
private fun SettingsSubPageHeader(
    title: String,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = OxygenTheme.colors.textPrimary,
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = title,
            style = OxygenTheme.typography.headlineSmall,
            color = OxygenTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SettingsHomePage(
    state: SettingsUiState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    scrollState: ScrollState,
    onNavigate: (SettingsPage) -> Unit,
) {
    val filteredItems = remember(searchQuery) { SettingsCatalog.filterMenuItems(searchQuery) }
    val grouped = remember(filteredItems) { filteredItems.groupBy { it.section } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .oxygenRubberBandOverscroll()
            .verticalScroll(scrollState)
            .padding(horizontal = OxygenSpacing.screenGutter),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Settings",
            style = OxygenTheme.typography.headlineLarge,
            color = OxygenTheme.colors.textPrimary,
            modifier = Modifier.oxygenEntranceReveal(index = 0, replayKey = "set_hdr"),
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .oxygenEntranceReveal(index = 1, replayKey = "set_search"),
            singleLine = true,
            shape = CircleShape,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search settings",
                    tint = OxygenTheme.colors.textSecondary,
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = OxygenTheme.colors.textSecondary,
                        )
                    }
                }
            },
            placeholder = {
                Text(
                    text = "Search settings, Trinity, spoof...",
                    color = OxygenTheme.colors.textTertiary,
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = OxygenTheme.colors.elevatedCard,
                unfocusedContainerColor = OxygenTheme.colors.elevatedCard,
                focusedBorderColor = OxygenTheme.colors.oxygenBlue,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = OxygenTheme.colors.textPrimary,
                unfocusedTextColor = OxygenTheme.colors.textPrimary,
            ),
        )

        OxygenGroupedCard(modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "set_banner")) {
            OxygenSettingRow(
                title = state.deviceName,
                subtitle = "ConcordeOS 16.0.0 • Official • ${state.activeSpoofProfile.model}",
                icon = Icons.Rounded.PhonelinkSetup,
                iconBadgeColor = OxygenTheme.colors.signatureRed,
                onClick = { onNavigate(SettingsPage.ABOUT_CONCORDE) },
            )
        }

        grouped.entries.forEachIndexed { secIdx, (section, items) ->
            OxygenGroupedCard(
                sectionTitle = section,
                modifier = Modifier.oxygenEntranceReveal(index = (secIdx + 3).coerceAtMost(8), replayKey = "set_sec_$section"),
            ) {
                items.forEachIndexed { idx, item ->
                    if (idx > 0) OxygenHairlineDivider(startIndent = 50.dp)
                    OxygenSettingRow(
                        title = item.title,
                        subtitle = item.subtitle,
                        icon = iconForPage(item.page),
                        iconBadgeColor = Color(item.badgeColorHex),
                        onClick = { onNavigate(item.page) },
                    )
                }
            }
        }

        if (filteredItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No settings matching \"$searchQuery\"",
                    style = OxygenTheme.typography.bodyMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun WallpaperStylePage(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    onBack: () -> Unit,
) {
    val isDark = OxygenTheme.colors.isDark
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsSubPageHeader("Wallpaper & Style", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OxygenGroupedCard(
                sectionTitle = "Theme Mode",
                modifier = Modifier.oxygenEntranceReveal(index = 0, replayKey = "wp_theme"),
            ) {
                OxygenSettingRow(
                    title = "OLED Dark Mode",
                    subtitle = if (state.darkTheme) "Pure #000000 OLED canvas" else "Ceramic #F7F7F9 alabaster canvas",
                    icon = Icons.Rounded.Palette,
                    iconBadgeColor = OxygenTheme.colors.signatureRed,
                    checked = state.darkTheme,
                    switchActiveColor = OxygenTheme.colors.signatureRed,
                    onCheckedChange = { onStateChange(state.copy(darkTheme = it)) },
                )
                OxygenHairlineDivider(startIndent = 50.dp)
                OxygenSettingRow(
                    title = "Auto Dark Icons",
                    subtitle = "Automatically darken squircle icon surfaces",
                    checked = state.autoDarkIcons,
                    switchActiveColor = OxygenTheme.colors.oxygenBlue,
                    onCheckedChange = { onStateChange(state.copy(autoDarkIcons = it)) },
                )
            }

            OxygenGroupedCard(
                sectionTitle = "Flux Themes 2.0 Presets",
                modifier = Modifier.oxygenEntranceReveal(index = 1, replayKey = "wp_presets"),
            ) {
                SettingsCatalog.fluxPresets.forEachIndexed { idx, presetName ->
                    if (idx > 0) OxygenHairlineDivider()
                    val selected = state.fluxPresetName == presetName
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onStateChange(state.copy(fluxPresetName = presetName)) }
                            .padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = presetName,
                            style = OxygenTheme.typography.bodyLarge,
                            color = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (selected) "Active" else "Select",
                            style = OxygenTheme.typography.labelMedium,
                            color = if (selected) semanticRed else OxygenTheme.colors.textTertiary,
                        )
                    }
                }
            }

            OxygenGroupedCard(
                sectionTitle = "Clock Typography",
                modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "wp_font"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FluxClockFontStyle.entries.forEach { font ->
                        val selected = state.clockFontStyle == font
                        val label = if (font == FluxClockFontStyle.ONE_SANS) "One Sans" else "Flux Serif"
                        val interaction = remember { MutableInteractionSource() }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) {
                                OxygenTheme.colors.oxygenBlue
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier
                                .weight(1f)
                                .oxygenPressScale(interaction, pressedScale = 0.96f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(interactionSource = interaction, indication = null) {
                                    onStateChange(state.copy(clockFontStyle = font))
                                },
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                RedOneText(
                                    text = "12:01",
                                    style = OxygenTheme.typography.headlineMedium.copy(
                                        fontFamily = font.toFontFamily(),
                                    ),
                                    baseColor = if (selected) Color.White else OxygenTheme.colors.textPrimary,
                                    redColor = if (selected) Color.White else OxygenTheme.colors.signatureRed,
                                    maxLines = 1,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = label,
                                    style = OxygenTheme.typography.labelMedium,
                                    color = if (selected) Color.White else OxygenTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TrinityEnginePage(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    onBack: () -> Unit,
) {
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, OxygenTheme.colors.isDark)
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsSubPageHeader("Trinity Engine", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OxygenGroupedCard(
                sectionTitle = "Power & Scheduling Profile",
                modifier = Modifier.oxygenEntranceReveal(index = 0, replayKey = "tr_profile"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TrinityMode.entries.forEach { mode ->
                        val selected = state.trinityMode == mode
                        val bgColor = when {
                            selected && mode == TrinityMode.PERFORMANCE -> OxygenTheme.colors.signatureRed
                            selected && mode == TrinityMode.BALANCED -> OxygenTheme.colors.oxygenBlue
                            selected -> OxygenTheme.colors.trinityEmerald
                            else -> OxygenTheme.colors.secondaryContainer
                        }
                        val interaction = remember { MutableInteractionSource() }
                        Surface(
                            shape = CircleShape,
                            color = bgColor,
                            modifier = Modifier
                                .weight(1f)
                                .oxygenPressScale(interaction, pressedScale = 0.94f)
                                .clip(CircleShape)
                                .clickable(interactionSource = interaction, indication = null) {
                                    onStateChange(state.copy(trinityMode = mode))
                                },
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = mode.name.lowercase(Locale.US).replaceFirstChar { it.uppercaseChar() },
                                    style = OxygenTheme.typography.labelMedium,
                                    color = if (selected) oxygenOnAccent(bgColor) else OxygenTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            OxygenGroupedCard(
                sectionTitle = "Vitalization Engines",
                modifier = Modifier.oxygenEntranceReveal(index = 1, replayKey = "tr_vitals"),
            ) {
                OxygenSettingRow(
                    title = "CPU Vitalization",
                    subtitle = "Frequency governor tuned for 120 Hz pacing",
                    icon = Icons.Rounded.Speed,
                    iconBadgeColor = OxygenTheme.colors.signatureRed,
                    checked = state.cpuVitalization,
                    switchActiveColor = OxygenTheme.colors.signatureRed,
                    onCheckedChange = { onStateChange(state.copy(cpuVitalization = it)) },
                )
                OxygenHairlineDivider(startIndent = 50.dp)
                OxygenSettingRow(
                    title = "RAM Vitalization",
                    subtitle = "Keep hot guest apps resident in memory",
                    icon = Icons.Rounded.Memory,
                    iconBadgeColor = OxygenTheme.colors.trinityEmerald,
                    checked = state.ramVitalization,
                    switchActiveColor = OxygenTheme.colors.trinityEmerald,
                    onCheckedChange = { onStateChange(state.copy(ramVitalization = it)) },
                )
                OxygenHairlineDivider(startIndent = 50.dp)
                OxygenSettingRow(
                    title = "ROM Vitalization",
                    subtitle = "Defragment & compress container overlay blocks",
                    icon = Icons.Rounded.Storage,
                    iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                    checked = state.romVitalization,
                    switchActiveColor = OxygenTheme.colors.oxygenBlue,
                    onCheckedChange = { onStateChange(state.copy(romVitalization = it)) },
                )
            }

            OxygenGroupedCard(
                sectionTitle = "Virtual RAM Expansion",
                modifier = Modifier.oxygenEntranceReveal(index = 2, replayKey = "tr_vram"),
            ) {
                Column(modifier = Modifier.padding(vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            AnimatedRedOneCounter(
                                text = "Expand by +${state.virtualRamGb} GB",
                                style = OxygenTheme.typography.titleMedium,
                                baseColor = OxygenTheme.colors.textPrimary,
                            )
                            Text(
                                text = "zRAM swap backed by fast NVMe/UFS storage",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                        }
                        OxygenSwitch(
                            checked = state.virtualRamEnabled,
                            onCheckedChange = { onStateChange(state.copy(virtualRamEnabled = it)) },
                            activeColor = OxygenTheme.colors.trinityEmerald,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Slider(
                        value = state.virtualRamGb.toFloat(),
                        onValueChange = { raw ->
                            val snapped = when {
                                raw < 6f -> 4
                                raw < 10f -> 8
                                else -> 12
                            }
                            onStateChange(state.copy(virtualRamGb = snapped))
                        },
                        enabled = state.virtualRamEnabled,
                        valueRange = 4f..12f,
                        steps = 1,
                        colors = SliderDefaults.colors(
                            thumbColor = OxygenTheme.colors.trinityEmerald,
                            activeTrackColor = OxygenTheme.colors.trinityEmerald,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf(4, 8, 12).forEach { gb ->
                            Text(
                                text = "+$gb GB",
                                style = OxygenTheme.typography.labelSmall,
                                color = if (state.virtualRamGb == gb) semanticEmerald else OxygenTheme.colors.textTertiary,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PrivacySpooferPage(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    socketClient: ConcordeSocketClient,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = OxygenTheme.colors.isDark
    val profile = state.activeSpoofProfile
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsSubPageHeader("Privacy & Identity Spoofer", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OxygenGroupedCard(
                sectionTitle = "Select Hardware Identity Preset",
                modifier = Modifier.oxygenEntranceReveal(index = 0, replayKey = "sp_presets"),
            ) {
                val options = listOf(
                    "OnePlus 15" to HardwareSpoofPresets.ONEPLUS_15,
                    "OnePlus 13" to HardwareSpoofPresets.ONEPLUS_13,
                    "Pixel 9 Pro" to HardwareSpoofPresets.PIXEL_9_PRO,
                )
                options.forEachIndexed { idx, (label, preset) ->
                    if (idx > 0) OxygenHairlineDivider()
                    val selected = profile.profileName == preset.profileName
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onStateChange(state.copy(activeSpoofProfile = preset))
                                scope.launch {
                                    val res = socketClient.sendMessage(
                                        ConcordeControlMessage.SpoofProfileUpdate("default", preset),
                                    )
                                    val msg = when {
                                        res.isFailure -> "Saved locally (IPC error: ${res.exceptionOrNull()?.message})"
                                        res.getOrNull() == null -> "Saved locally (standalone preview)"
                                        else -> "Synced ${preset.profileName} to host bridge"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = OxygenTheme.typography.bodyLarge,
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${preset.brand} • ${preset.model} • ${preset.socModel}",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (selected) "Active" else "Apply",
                            style = OxygenTheme.typography.labelMedium,
                            color = if (selected) semanticRed else semanticBlue,
                        )
                    }
                }
                OxygenHairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val randomized = HardwareSpoofPresets.generateCustomRandomizedProfile(System.currentTimeMillis())
                            onStateChange(state.copy(activeSpoofProfile = randomized))
                            scope.launch {
                                val res = socketClient.sendMessage(
                                    ConcordeControlMessage.SpoofProfileUpdate("default", randomized),
                                )
                                val msg = when {
                                    res.isFailure -> "Randomized locally (IPC error)"
                                    res.getOrNull() == null -> "Randomized locally (standalone preview)"
                                    else -> "Randomized profile synced to host"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Custom Randomized",
                            style = OxygenTheme.typography.bodyLarge,
                            color = OxygenTheme.colors.textPrimary,
                        )
                        Text(
                            text = "Generate non-colliding model, fingerprint & serial",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Generate",
                        style = OxygenTheme.typography.labelMedium,
                        color = semanticAmber,
                    )
                }
            }

            OxygenGroupedCard(
                sectionTitle = "Live Guest ro.product.* Readout",
                modifier = Modifier.oxygenEntranceReveal(index = 1, replayKey = "sp_props"),
            ) {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        profile.toBuildPropLines().take(12).forEach { line ->
                            Text(
                                text = line,
                                style = OxygenTheme.typography.bodySmall.copy(fontFamily = ConcordeMonoFontFamily),
                                color = OxygenTheme.colors.textSecondary,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HostBridgePage(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    onBack: () -> Unit,
) {
    val isDark = OxygenTheme.colors.isDark
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)
    var refreshTick by remember { mutableIntStateOf(0) }
    var scanResult by remember { mutableStateOf<ShareScanResult>(ShareScanResult.Loading) }

    LaunchedEffect(refreshTick) {
        scanResult = ShareScanResult.Loading
        scanResult = withContext(Dispatchers.IO) { readShareDirectoryAsync("/sdcard/ConcordeShare") }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsSubPageHeader("Host Bridge (O+ Connect)", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OxygenGroupedCard(
                sectionTitle = "Cross-System Sync",
                modifier = Modifier.oxygenEntranceReveal(index = 0, replayKey = "hb_sync"),
            ) {
                OxygenSettingRow(
                    title = "Universal Clipboard Sync",
                    subtitle = "Bidirectional text clipboard between Host & Guest",
                    icon = Icons.Rounded.Wifi,
                    iconBadgeColor = OxygenTheme.colors.oxygenBlue,
                    checked = state.clipboardSyncEnabled,
                    switchActiveColor = OxygenTheme.colors.oxygenBlue,
                    onCheckedChange = { onStateChange(state.copy(clipboardSyncEnabled = it)) },
                )
            }

            OxygenGroupedCard(
                sectionTitle = "/sdcard/ConcordeShare Inspector",
                modifier = Modifier.oxygenEntranceReveal(index = 1, replayKey = "hb_share"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val summaryText = when (val r = scanResult) {
                        is ShareScanResult.Loading -> "Scanning shared mount..."
                        is ShareScanResult.Live -> "${r.entries.size} items in /sdcard/ConcordeShare"
                        is ShareScanResult.Unavailable -> "Shared mount unavailable"
                    }
                    Text(
                        text = summaryText,
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { refreshTick++ }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh share directory",
                            tint = semanticBlue,
                        )
                    }
                }
                when (val r = scanResult) {
                    is ShareScanResult.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = OxygenTheme.colors.oxygenBlue,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    is ShareScanResult.Unavailable -> {
                        Text(
                            text = r.reason,
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textTertiary,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    is ShareScanResult.Live -> {
                        if (r.entries.isEmpty()) {
                            Text(
                                text = "Folder is empty. Drop files from the host Viewport Smart Sidebar to share them here.",
                                style = OxygenTheme.typography.bodySmall,
                                color = OxygenTheme.colors.textTertiary,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        } else {
                            r.entries.forEachIndexed { idx, entry ->
                                if (idx > 0) OxygenHairlineDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile,
                                        contentDescription = null,
                                        tint = if (entry.isDirectory) semanticAmber else semanticBlue,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = entry.name,
                                        style = OxygenTheme.typography.bodyMedium,
                                        color = OxygenTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = entry.sizeLabel,
                                        style = OxygenTheme.typography.labelSmall,
                                        color = OxygenTheme.colors.textTertiary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AboutConcordePage(
    state: SettingsUiState,
    onStateChange: (SettingsUiState) -> Unit,
    onBack: () -> Unit,
) {
    val isDark = OxygenTheme.colors.isDark
    var editingDeviceName by remember { mutableStateOf(false) }
    var draftName by remember(state.deviceName) { mutableStateOf(state.deviceName) }
    val storageStats = remember { readStorageStats() }
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsSubPageHeader("About ConcordeOS", onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Theme-adaptive Hero Card (fixes black-on-maroon light mode bug!)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 0, replayKey = "ab_hero"),
                shape = OxygenShapes.bentoShape,
                color = OxygenTheme.colors.elevatedCard,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oxygenShimmer(
                            enabled = true,
                            highlightColor = OxygenTheme.colors.signatureRed.copy(alpha = if (isDark) 0.10f else 0.06f),
                            durationMs = 3000,
                        )
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    OxygenTheme.colors.signatureRed.copy(alpha = if (isDark) 0.30f else 0.14f),
                                    OxygenTheme.colors.elevatedCard,
                                ),
                            ),
                        )
                        .padding(22.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = OxygenTheme.colors.signatureRed,
                        ) {
                            Text(
                                text = "16.0.0 • OFFICIAL",
                                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                        Text(
                            text = "ConcordeOS",
                            style = OxygenTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                            color = OxygenTheme.colors.textPrimary,
                        )
                        Text(
                            text = "OxygenOS 16 Edition • BreakMach Release",
                            style = OxygenTheme.typography.bodyMedium,
                            color = OxygenTheme.colors.textSecondary,
                        )
                        RedOneText(
                            text = "Build OS16.0.0 • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            style = OxygenTheme.typography.labelMedium,
                            baseColor = OxygenTheme.colors.textTertiary,
                            redColor = semanticRed,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .oxygenEntranceReveal(index = 1, replayKey = "ab_row1"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OxygenBentoTile(
                    label = "Device Name",
                    value = state.deviceName,
                    subtitle = "Tap to edit inline",
                    icon = Icons.Rounded.Edit,
                    accentColor = semanticBlue,
                    useRedOneValue = false,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        draftName = state.deviceName
                        editingDeviceName = true
                    },
                )
                OxygenBentoTile(
                    label = "Storage",
                    value = storageStats.valueText,
                    subtitle = storageStats.subtitleText,
                    icon = Icons.Rounded.Storage,
                    accentColor = semanticAmber,
                    progress = storageStats.usedFraction,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .oxygenEntranceReveal(index = 2, replayKey = "ab_row2"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OxygenBentoTile(
                    label = "Processor",
                    value = Build.SUPPORTED_ABIS.firstOrNull()?.uppercase(Locale.US) ?: "ARM64-V8A",
                    subtitle = state.activeSpoofProfile.socModel,
                    icon = Icons.Rounded.Speed,
                    accentColor = semanticRed,
                    useRedOneValue = false,
                    modifier = Modifier.weight(1f),
                )
                OxygenBentoTile(
                    label = "RAM",
                    value = if (state.virtualRamEnabled) {
                        "12.0 + ${state.virtualRamGb}.0 GB"
                    } else {
                        "12.0 GB"
                    },
                    subtitle = if (state.virtualRamEnabled) "Virtual RAM Expansion On" else "Expansion Off",
                    icon = Icons.Rounded.Memory,
                    accentColor = semanticEmerald,
                    modifier = Modifier.weight(1f),
                    footerContent = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "RAM Expansion",
                                style = OxygenTheme.typography.labelSmall,
                                color = OxygenTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            OxygenSwitch(
                                checked = state.virtualRamEnabled,
                                onCheckedChange = { onStateChange(state.copy(virtualRamEnabled = it)) },
                                activeColor = OxygenTheme.colors.trinityEmerald,
                            )
                        }
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .oxygenEntranceReveal(index = 3, replayKey = "ab_row3"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OxygenBentoTile(
                    label = "Android Version",
                    value = "Android ${Build.VERSION.RELEASE}",
                    subtitle = "SDK ${Build.VERSION.SDK_INT} • Treble",
                    icon = Icons.Rounded.SystemUpdate,
                    accentColor = semanticRed,
                    useRedOneValue = true,
                    modifier = Modifier.weight(1f),
                )
                OxygenBentoTile(
                    label = "Root Status",
                    value = "concorde-sud",
                    subtitle = "UID 0 Isolated Broker",
                    icon = Icons.Rounded.Security,
                    accentColor = semanticRed,
                    useRedOneValue = false,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (editingDeviceName) {
        AlertDialog(
            onDismissRequest = {
                draftName = state.deviceName
                editingDeviceName = false
            },
            containerColor = OxygenTheme.colors.elevatedCard,
            title = { Text("Edit Device Name", color = OxygenTheme.colors.textPrimary) },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = OxygenTheme.colors.signatureRed,
                        unfocusedBorderColor = OxygenTheme.colors.hairlineDivider,
                        focusedTextColor = OxygenTheme.colors.textPrimary,
                        unfocusedTextColor = OxygenTheme.colors.textPrimary,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (draftName.isNotBlank()) {
                            onStateChange(state.copy(deviceName = draftName.trim()))
                        }
                        editingDeviceName = false
                    },
                ) {
                    Text("Save", color = semanticRed)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        draftName = state.deviceName
                        editingDeviceName = false
                    },
                ) {
                    Text("Cancel", color = OxygenTheme.colors.textSecondary)
                }
            },
        )
    }
}

private data class StorageStats(
    val valueText: String,
    val subtitleText: String,
    val usedFraction: Float,
)

private fun readStorageStats(): StorageStats = runCatching {
    val stat = StatFs(Environment.getDataDirectory().path)
    val total = stat.totalBytes.coerceAtLeast(1L)
    val free = stat.availableBytes.coerceIn(0L, total)
    val used = total - free
    val frac = (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    val pct = (frac * 100f).toInt()
    val usedGb = used / (1024.0 * 1024.0 * 1024.0)
    val totalGb = total / (1024.0 * 1024.0 * 1024.0)
    StorageStats(
        valueText = String.format(Locale.US, "%.0f / %.0f GB", usedGb, totalGb),
        subtitleText = "$pct% used • Data partition",
        usedFraction = frac,
    )
}.getOrDefault(
    StorageStats(
        valueText = "Unavailable",
        subtitleText = "Could not query StatFs",
        usedFraction = 0f,
    ),
)

private fun iconForPage(page: SettingsPage): ImageVector = when (page) {
    SettingsPage.HOST_BRIDGE -> Icons.Rounded.Wifi
    SettingsPage.WALLPAPER_STYLE -> Icons.Rounded.Palette
    SettingsPage.TRINITY_ENGINE -> Icons.Rounded.Speed
    SettingsPage.PRIVACY_SPOOFER -> Icons.Rounded.PrivacyTip
    SettingsPage.ABOUT_CONCORDE -> Icons.Rounded.Info
    SettingsPage.HOME -> Icons.Rounded.Info
}

private fun readShareDirectoryAsync(path: String): ShareScanResult {
    val dir = File(path)
    if (!dir.exists() || !dir.isDirectory) {
        return ShareScanResult.Unavailable(
            "Mount $path is not attached in this standalone environment.",
        )
    }
    return runCatching {
        val files = dir.listFiles()?.toList()
            ?: return ShareScanResult.Unavailable("Permission denied reading $path.")
        val entries = files.sortedBy { it.name.lowercase(Locale.US) }.map { file ->
            SharedFileEntry(
                name = file.name,
                sizeLabel = if (file.isDirectory) "Folder" else formatBytes(file.length()),
                isDirectory = file.isDirectory,
            )
        }
        ShareScanResult.Live(entries)
    }.getOrElse {
        ShareScanResult.Unavailable("Unable to inspect $path: ${it.message}")
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

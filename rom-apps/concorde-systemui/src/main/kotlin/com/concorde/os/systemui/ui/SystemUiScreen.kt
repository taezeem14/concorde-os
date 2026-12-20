package com.concorde.os.systemui.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.concorde.os.design.components.AnimatedRedOneCounter
import com.concorde.os.design.components.FluidCloudPill
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.oxygenOnAccent
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.protocol.FluidAlertCategory
import com.concorde.os.protocol.FluidCloudStateMachine
import com.concorde.os.systemui.ipc.ConcordeSocketClient
import com.concorde.os.systemui.model.FloatingWindowTarget
import com.concorde.os.systemui.model.QuickSettingTile
import com.concorde.os.systemui.model.SystemUiCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ConcordeSystemUiScreen(
    socketClient: ConcordeSocketClient,
    darkTheme: Boolean = true,
    onDarkThemeChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val isDark = OxygenTheme.colors.isDark
    val cloudMachine = remember {
        FluidCloudStateMachine().apply {
            upsert(SystemUiCatalog.sampleMediaAlert)
            upsert(SystemUiCatalog.sampleFileDropAlert)
        }
    }
    val cloudSnapshot by cloudMachine.state.collectAsState()

    var hostBridgeEnabled by remember { mutableStateOf(true) }
    var rootModeEnabled by remember { mutableStateOf(true) }
    var brightness by remember { mutableFloatStateOf(0.76f) }
    var volume by remember { mutableFloatStateOf(0.58f) }
    var isPlaying by remember { mutableStateOf(true) }
    var mediaProgress by remember { mutableFloatStateOf(0.42f) }
    var tiles by remember { mutableStateOf(SystemUiCatalog.defaultQuickTiles) }
    var reorderMode by remember { mutableStateOf(false) }
    var socketOnline by remember { mutableStateOf(false) }

    LaunchedEffect(socketClient) {
        socketOnline = withContext(Dispatchers.IO) { socketClient.isSocketAvailable() }
    }

    LaunchedEffect(darkTheme) {
        tiles = tiles.map { tile ->
            if (tile.id == "dark_mode") tile.copy(enabled = darkTheme) else tile
        }
    }

    BackHandler(enabled = cloudSnapshot.isExpanded || reorderMode) {
        when {
            cloudSnapshot.isExpanded -> cloudMachine.toggleExpand()
            reorderMode -> reorderMode = false
        }
    }

    val canvasBrush = remember(isDark, OxygenTheme.colors.canvas) {
        if (isDark) {
            Brush.verticalGradient(
                colors = listOf(Color(0xFF141824), Color(0xFF000000), Color(0xFF0A0A0D)),
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(Color(0xFFE7ECF5), Color(0xFFF7F7F9), Color(0xFFFFFFFF)),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(canvasBrush),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .oxygenRubberBandOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Top-center Fluid Cloud (Live Alerts) Capsule
            val overflowAlerts = remember(cloudSnapshot.queuedAlerts, cloudSnapshot.primaryAlert) {
                cloudSnapshot.queuedAlerts.filter { it.alertId != cloudSnapshot.primaryAlert?.alertId }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 0, replayKey = "sysui_cloud"),
                contentAlignment = Alignment.Center,
            ) {
                val primary = cloudSnapshot.primaryAlert
                if (primary != null) {
                    val accent = parseHexColor(primary.accentHex, OxygenTheme.colors.signatureRed)
                    FluidCloudPill(
                        title = primary.title,
                        subtitle = if (overflowAlerts.isNotEmpty() && !cloudSnapshot.isExpanded) {
                            "${primary.subtitle} (+${overflowAlerts.size})"
                        } else {
                            primary.subtitle
                        },
                        expanded = cloudSnapshot.isExpanded,
                        onToggleExpand = { cloudMachine.toggleExpand() },
                        accentColor = accent,
                        leadingIcon = iconForCategory(primary.category),
                        progress = primary.progress,
                        actions = primary.actions,
                        onActionClick = { action ->
                            when {
                                action.equals("Stop", ignoreCase = true) ||
                                    action.equals("Cancel", ignoreCase = true) ||
                                    action.equals("Deny", ignoreCase = true) ||
                                    action.equals("Allow", ignoreCase = true) -> {
                                    if (primary.alertId == SystemUiCatalog.sampleRecordAlert.alertId) {
                                        tiles = tiles.map {
                                            if (it.id == "screen_record") it.copy(enabled = false) else it
                                        }
                                    }
                                    cloudMachine.dismiss(primary.alertId)
                                }
                                action.equals("Pause", ignoreCase = true) -> {
                                    if (primary.category == FluidAlertCategory.MEDIA_PLAYBACK) {
                                        isPlaying = false
                                        cloudMachine.upsert(
                                            primary.copy(actions = listOf("Play", "Next")),
                                        )
                                    } else {
                                        Toast.makeText(context, "Paused • ${primary.title}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                action.equals("Play", ignoreCase = true) -> {
                                    isPlaying = true
                                    cloudMachine.upsert(
                                        primary.copy(actions = listOf("Pause", "Next")),
                                    )
                                }
                                action.equals("Next", ignoreCase = true) -> {
                                    mediaProgress = 0.08f
                                    cloudMachine.upsert(primary.copy(progress = 0.08f))
                                    Toast.makeText(context, "Skipped forward", Toast.LENGTH_SHORT).show()
                                }
                                action.equals("Reset", ignoreCase = true) -> {
                                    cloudMachine.upsert(primary.copy(title = "05:00", progress = 1.0f))
                                }
                                else -> {
                                    Toast.makeText(context, "$action • ${primary.title}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                } else {
                    FluidCloudPill(
                        title = "ConcordeOS 16",
                        subtitle = if (socketOnline) "Bridge Connected" else "Standalone Preview",
                        expanded = false,
                        accentColor = OxygenTheme.colors.trinityEmerald,
                        livePulse = socketOnline,
                    )
                }
            }

            // Secondary queued alerts strip when expanded
            AnimatedVisibility(
                visible = cloudSnapshot.isExpanded && overflowAlerts.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(overflowAlerts, key = { it.alertId }) { alert ->
                        Surface(
                            shape = CircleShape,
                            color = OxygenTheme.colors.elevatedCard,
                            modifier = Modifier.clickable { cloudMachine.upsert(alert) },
                        ) {
                            Text(
                                text = "${alert.title} • Tap to focus",
                                style = OxygenTheme.typography.labelSmall,
                                color = OxygenTheme.colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            // Live Alert Event Trigger Chips
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 1, replayKey = "sysui_chips"),
            ) {
                val chips = listOf(
                    "Root Grant" to SystemUiCatalog.sampleRootAlert,
                    "O+ Drop" to SystemUiCatalog.sampleFileDropAlert,
                    "Screen Rec" to SystemUiCatalog.sampleRecordAlert,
                    "Timer" to SystemUiCatalog.sampleTimerAlert,
                    "Media" to SystemUiCatalog.sampleMediaAlert,
                )
                items(chips) { (label, event) ->
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        shape = CircleShape,
                        color = OxygenTheme.colors.secondaryContainer,
                        modifier = Modifier
                            .oxygenPressScale(interaction, pressedScale = 0.94f)
                            .clip(CircleShape)
                            .clickable(interactionSource = interaction, indication = null) {
                                cloudMachine.upsert(event)
                            },
                    ) {
                        Text(
                            text = "+ $label",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // Split Control Center Frosted Panel
            OxygenGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 2, replayKey = "sysui_panel"),
                shape = OxygenShapes.controlCenterShape,
                blurRadius = 30.dp,
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Control Center",
                                style = OxygenTheme.typography.headlineSmall,
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (socketOnline) "concorde_ctrl.sock • Live" else "Split Panel • Local Preview",
                                style = OxygenTheme.typography.labelSmall,
                                color = OxygenTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        val reorderInteraction = remember { MutableInteractionSource() }
                        Surface(
                            shape = CircleShape,
                            color = if (reorderMode) {
                                OxygenTheme.colors.signatureRed
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .oxygenPressScale(reorderInteraction, pressedScale = 0.93f)
                                .clip(CircleShape)
                                .clickable(interactionSource = reorderInteraction, indication = null) {
                                    reorderMode = !reorderMode
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Reorder tiles",
                                    tint = if (reorderMode) Color.White else OxygenTheme.colors.textPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (reorderMode) "Done" else "Reorder",
                                    style = OxygenTheme.typography.labelSmall,
                                    color = if (reorderMode) Color.White else OxygenTheme.colors.textPrimary,
                                )
                            }
                        }
                    }

                    // Top 2x1 Pill Toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HeroPillToggle(
                            label = "Host Bridge",
                            subtitle = if (hostBridgeEnabled) "Wi-Fi • O+ Link" else "Disconnected",
                            icon = Icons.Rounded.Wifi,
                            active = hostBridgeEnabled,
                            activeColor = OxygenTheme.colors.oxygenBlue,
                            modifier = Modifier.weight(1f),
                            onClick = { hostBridgeEnabled = !hostBridgeEnabled },
                        )
                        HeroPillToggle(
                            label = "Root Mode",
                            subtitle = if (rootModeEnabled) "concorde-sud On" else "Stealth Masked",
                            icon = Icons.Rounded.Security,
                            active = rootModeEnabled,
                            activeColor = OxygenTheme.colors.signatureRed,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                rootModeEnabled = !rootModeEnabled
                                if (rootModeEnabled) {
                                    cloudMachine.upsert(SystemUiCatalog.sampleRootAlert)
                                } else {
                                    cloudMachine.dismiss(SystemUiCatalog.sampleRootAlert.alertId)
                                }
                            },
                        )
                    }

                    // Responsive Vertical Brightness/Volume Sliders + Media Player Card
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 380.dp
                        if (compact) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(148.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    VerticalPillSlider(
                                        value = brightness,
                                        onValueChange = { brightness = it },
                                        icon = Icons.Rounded.BrightnessHigh,
                                        label = "Bright",
                                        activeColor = Color(0xFFF5F5F7),
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    )
                                    VerticalPillSlider(
                                        value = volume,
                                        onValueChange = { volume = it },
                                        icon = Icons.Rounded.VolumeUp,
                                        label = "Vol",
                                        activeColor = OxygenTheme.colors.oxygenBlue,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    )
                                }
                                MediaPlayerCard(
                                    isPlaying = isPlaying,
                                    mediaProgress = mediaProgress,
                                    onProgressChange = { mediaProgress = it },
                                    onPrev = { mediaProgress = (mediaProgress - 0.1f).coerceAtLeast(0f) },
                                    onTogglePlay = { isPlaying = !isPlaying },
                                    onNext = { mediaProgress = (mediaProgress + 0.1f).coerceAtMost(1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                VerticalPillSlider(
                                    value = brightness,
                                    onValueChange = { brightness = it },
                                    icon = Icons.Rounded.BrightnessHigh,
                                    label = "Bright",
                                    activeColor = Color(0xFFF5F5F7),
                                    modifier = Modifier
                                        .width(68.dp)
                                        .fillMaxHeight(),
                                )
                                VerticalPillSlider(
                                    value = volume,
                                    onValueChange = { volume = it },
                                    icon = Icons.Rounded.VolumeUp,
                                    label = "Vol",
                                    activeColor = OxygenTheme.colors.oxygenBlue,
                                    modifier = Modifier
                                        .width(68.dp)
                                        .fillMaxHeight(),
                                )
                                MediaPlayerCard(
                                    isPlaying = isPlaying,
                                    mediaProgress = mediaProgress,
                                    onProgressChange = { mediaProgress = it },
                                    onPrev = { mediaProgress = (mediaProgress - 0.1f).coerceAtLeast(0f) },
                                    onTogglePlay = { isPlaying = !isPlaying },
                                    onNext = { mediaProgress = (mediaProgress + 0.1f).coerceAtMost(1f) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }

                    // 4-Column Quick Tile Grid with Interactive Reordering
                    val rows = tiles.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        rows.forEachIndexed { rowIdx, rowTiles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowTiles.forEachIndexed { colIdx, tile ->
                                    val absoluteIdx = rowIdx * 4 + colIdx
                                    QuickTileCell(
                                        tile = tile,
                                        reorderMode = reorderMode,
                                        canMoveLeft = absoluteIdx > 0,
                                        canMoveRight = absoluteIdx < tiles.lastIndex,
                                        modifier = Modifier.weight(1f),
                                        onToggle = {
                                            val newEnabled = !tile.enabled
                                            tiles = tiles.mapIndexed { i, item ->
                                                if (i == absoluteIdx) item.copy(enabled = newEnabled) else item
                                            }
                                            when (tile.id) {
                                                "dark_mode" -> onDarkThemeChange(newEnabled)
                                                "screen_record" -> {
                                                    if (newEnabled) {
                                                        cloudMachine.upsert(SystemUiCatalog.sampleRecordAlert)
                                                    } else {
                                                        cloudMachine.dismiss(SystemUiCatalog.sampleRecordAlert.alertId)
                                                    }
                                                }
                                            }
                                        },
                                        onMoveLeft = {
                                            tiles = SystemUiCatalog.swapTiles(tiles, absoluteIdx, absoluteIdx - 1)
                                        },
                                        onMoveRight = {
                                            tiles = SystemUiCatalog.swapTiles(tiles, absoluteIdx, absoluteIdx + 1)
                                        },
                                    )
                                }
                                repeat(4 - rowTiles.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Flexible Floating Window / Open Canvas Helper
            OxygenGroupedCard(
                sectionTitle = "Open Canvas • Split & Floating Windows",
                modifier = Modifier.oxygenEntranceReveal(index = 3, replayKey = "sysui_open_canvas"),
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SystemUiCatalog.floatingTargets.forEach { target ->
                        val interaction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .oxygenPressScale(interaction, pressedScale = 0.97f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(OxygenTheme.colors.secondaryContainer)
                                .clickable(interactionSource = interaction, indication = null) {
                                    launchAdjacent(context, target)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = target.label,
                                    style = OxygenTheme.typography.titleSmall,
                                    color = OxygenTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = target.description,
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = "Launch adjacent",
                                tint = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark),
                                modifier = Modifier.size(18.dp),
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
private fun MediaPlayerCard(
    isPlaying: Boolean,
    mediaProgress: Float,
    onProgressChange: (Float) -> Unit,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = OxygenTheme.colors.elevatedCard.copy(alpha = 0.92f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .oxygenShimmer(
                    enabled = isPlaying,
                    highlightColor = OxygenTheme.colors.signatureRed.copy(alpha = 0.08f),
                    durationMs = 2400,
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(OxygenTheme.colors.signatureRed, Color(0xFF420A15)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mach One",
                        style = OxygenTheme.typography.titleSmall,
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isPlaying) "Playing • Concorde Audio" else "Paused • Concorde Audio",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Slider(
                value = mediaProgress,
                onValueChange = onProgressChange,
                colors = SliderDefaults.colors(
                    thumbColor = OxygenTheme.colors.signatureRed,
                    activeTrackColor = OxygenTheme.colors.signatureRed,
                    inactiveTrackColor = OxygenTheme.colors.secondaryContainer,
                ),
                modifier = Modifier.heightIn(min = 32.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrev, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = OxygenTheme.colors.textPrimary,
                    )
                }
                val playInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .oxygenPressScale(playInteraction, pressedScale = 0.90f)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.signatureRed)
                        .clickable(interactionSource = playInteraction, indication = null, onClick = onTogglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = OxygenTheme.colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroPillToggle(
    label: String,
    subtitle: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val activeInk = oxygenOnAccent(activeColor)
    Surface(
        modifier = modifier
            .heightIn(min = 68.dp)
            .oxygenPressScale(interaction, pressedScale = 0.95f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        shape = CircleShape,
        color = if (active) activeColor else OxygenTheme.colors.secondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (active) activeInk.copy(alpha = 0.22f) else OxygenTheme.colors.elevatedCard),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (active) activeInk else OxygenTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = OxygenTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (active) activeInk else OxygenTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = OxygenTheme.typography.labelSmall,
                    color = if (active) activeInk.copy(alpha = 0.85f) else OxygenTheme.colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun VerticalPillSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    icon: ImageVector,
    label: String,
    activeColor: Color,
    modifier: Modifier = Modifier,
) {
    var heightPx by remember { mutableFloatStateOf(1f) }
    val clamped = value.coerceIn(0f, 1f)
    val latestValue by rememberUpdatedState(clamped)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val fillInk = oxygenOnAccent(activeColor)
    val topInk = if (clamped > 0.82f) fillInk else OxygenTheme.colors.textPrimary
    val bottomInk = if (clamped > 0.22f) fillInk else OxygenTheme.colors.textPrimary

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(OxygenTheme.colors.secondaryContainer.copy(alpha = 0.88f))
            .border(1.dp, OxygenTheme.colors.glassSpecularBorder, RoundedCornerShape(28.dp))
            .onSizeChanged { heightPx = it.height.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    val delta = -dragAmount / heightPx
                    latestOnChange((latestValue + delta).coerceIn(0f, 1f))
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(clamped)
                .background(activeColor.copy(alpha = 0.90f)),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            AnimatedRedOneCounter(
                text = "${(clamped * 100).toInt()}%",
                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                baseColor = topInk,
                redColor = topInk,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = bottomInk,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = label,
                    style = OxygenTheme.typography.labelSmall,
                    color = bottomInk,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun QuickTileCell(
    tile: QuickSettingTile,
    reorderMode: Boolean,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .oxygenPressScale(interaction, pressedScale = 0.90f, enabled = !reorderMode)
                .clip(CircleShape)
                .background(
                    if (tile.enabled) tile.activeAccent else OxygenTheme.colors.secondaryContainer,
                )
                .border(
                    width = if (reorderMode) 1.5.dp else 0.dp,
                    color = if (reorderMode) OxygenTheme.colors.signatureRed else Color.Transparent,
                    shape = CircleShape,
                )
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = !reorderMode,
                    onClick = onToggle,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = iconForTile(tile.id),
                contentDescription = tile.label,
                tint = if (tile.enabled) oxygenOnAccent(tile.activeAccent) else OxygenTheme.colors.textSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = tile.label,
            style = OxygenTheme.typography.labelSmall,
            color = OxygenTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (reorderMode) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canMoveLeft) {
                    IconButton(onClick = onMoveLeft, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Move ${tile.label} left",
                            tint = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (canMoveRight) {
                    IconButton(onClick = onMoveRight, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Move ${tile.label} right",
                            tint = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun iconForTile(id: String): ImageVector = when (id) {
    "bluetooth" -> Icons.Rounded.Bluetooth
    "dnd" -> Icons.Rounded.DoNotDisturbOn
    "rotate" -> Icons.Rounded.ScreenRotation
    "flashlight" -> Icons.Rounded.FlashlightOn
    "dark_mode" -> Icons.Rounded.DarkMode
    "screen_record" -> Icons.Rounded.Videocam
    "clipboard_sync" -> Icons.Rounded.ContentPaste
    "hotspot" -> Icons.Rounded.WifiTethering
    "airplane" -> Icons.Rounded.AirplanemodeActive
    "auto_dark_icons" -> Icons.Rounded.Contrast
    "stealth_root" -> Icons.Rounded.Security
    "trinity_perf" -> Icons.Rounded.Speed
    else -> Icons.Rounded.Wifi
}

private fun iconForCategory(category: FluidAlertCategory): ImageVector = when (category) {
    FluidAlertCategory.ROOT_PROMPT -> Icons.Rounded.Security
    FluidAlertCategory.FILE_DROP -> Icons.Rounded.FileDownload
    FluidAlertCategory.MEDIA_PLAYBACK -> Icons.Rounded.MusicNote
    FluidAlertCategory.TIMER -> Icons.Rounded.Timer
    FluidAlertCategory.SCREEN_RECORD -> Icons.Rounded.Videocam
    else -> Icons.Rounded.Speed
}

private fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

private fun launchAdjacent(context: Context, target: FloatingWindowTarget) {
    val intent = context.packageManager.getLaunchIntentForPackage(target.packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    }
    if (intent != null) {
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "Could not open ${target.label}: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    } else {
        Toast.makeText(context, "${target.label} is not installed in this environment", Toast.LENGTH_SHORT).show()
    }
}

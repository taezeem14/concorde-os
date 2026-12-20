package com.concorde.os.launcher.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concorde.os.design.components.AutoDarkAppIcon
import com.concorde.os.design.components.OxygenBentoTile
import com.concorde.os.design.components.OxygenGroupedCard
import com.concorde.os.design.components.OxygenHairlineDivider
import com.concorde.os.design.components.OxygenSwitch
import com.concorde.os.design.glass.OxygenGlassSurface
import com.concorde.os.design.motion.fluidCloudSpring
import com.concorde.os.design.motion.oxygenEntranceReveal
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OnePlusClockText
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.launcher.ipc.ConcordeSocketClient
import com.concorde.os.launcher.model.AppTileSize
import com.concorde.os.launcher.model.FluxClockLayout
import com.concorde.os.launcher.model.FluxConfiguration
import com.concorde.os.launcher.model.FluxThemePreset
import com.concorde.os.launcher.model.InlineAppShortcut
import com.concorde.os.launcher.model.LauncherAppItem
import com.concorde.os.launcher.model.LauncherCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConcordeLauncherRoot(
    installedApps: List<LauncherAppItem>,
    fluxConfig: FluxConfiguration,
    onFluxConfigChange: (FluxConfiguration) -> Unit,
    socketClient: ConcordeSocketClient,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val prefs = remember(context) { context.getSharedPreferences("concorde_launcher_ui", Context.MODE_PRIVATE) }
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }

    var homeApps by remember(installedApps) {
        mutableStateOf(applySavedTilePrefs(installedApps, prefs))
    }
    var showShelf by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    var showSidebar by remember { mutableStateOf(false) }
    var showFluxEditor by remember { mutableStateOf(false) }
    var shortcutPickerTargetId by remember { mutableStateOf<String?>(null) }
    var quickNote by remember {
        mutableStateOf(prefs.getString("quick_note", "ConcordeOS 16 • Virtual core primed at 120 Hz").orEmpty())
    }
    var currentTime by remember(is24Hour) { mutableStateOf(formatTimeNow(is24Hour)) }
    var currentDate by remember { mutableStateOf(formatDateNow()) }
    var bridgeConnected by remember { mutableStateOf(false) }

    LaunchedEffect(socketClient) {
        bridgeConnected = withContext(Dispatchers.IO) { socketClient.isSocketAvailable() }
    }

    LaunchedEffect(is24Hour) {
        while (true) {
            currentTime = formatTimeNow(is24Hour)
            currentDate = formatDateNow()
            val now = System.currentTimeMillis()
            val delayMs = (60_000L - (now % 60_000L)).coerceIn(1_000L, 60_000L)
            delay(delayMs)
        }
    }

    // Priority BackHandler for overlays & dialogs
    BackHandler(
        enabled = showFluxEditor || shortcutPickerTargetId != null || showSidebar || showDrawer || showShelf,
    ) {
        when {
            showFluxEditor -> showFluxEditor = false
            shortcutPickerTargetId != null -> shortcutPickerTargetId = null
            showSidebar -> showSidebar = false
            showDrawer -> showDrawer = false
            showShelf -> showShelf = false
        }
    }

    val swipeThresholdPx = remember(density) { with(density) { 42.dp.toPx() } }
    val preset = fluxConfig.preset
    val bgBrush = remember(preset) {
        Brush.verticalGradient(
            colors = listOf(preset.primaryColor, preset.midColor, preset.baseColor),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .pointerInput(swipeThresholdPx, showShelf, showDrawer) {
                var cumulativeY = 0f
                detectVerticalDragGestures(
                    onDragStart = { cumulativeY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        cumulativeY += dragAmount
                        if (cumulativeY > swipeThresholdPx && !showShelf && !showDrawer) {
                            showShelf = true
                            cumulativeY = 0f
                        } else if (cumulativeY < -swipeThresholdPx && !showShelf && !showDrawer) {
                            showDrawer = true
                            cumulativeY = 0f
                        }
                    },
                )
            },
    ) {
        // Ambient depth bloom behind Red-1 clock
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            preset.accentColor.copy(alpha = if (fluxConfig.darkTheme) 0.24f else 0.14f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Main Home Canvas
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = OxygenSpacing.screenGutter),
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Top Flux control chips (360dp-safe wrapping)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 0, replayKey = "launcher_chips"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassChipButton(
                    icon = Icons.Rounded.WbSunny,
                    label = "Shelf",
                    onClick = { showShelf = true },
                )
                GlassChipButton(
                    icon = Icons.Rounded.Palette,
                    label = "Flux 2.0",
                    accent = preset.accentColor,
                    onClick = { showFluxEditor = true },
                )
                GlassChipButton(
                    icon = Icons.Rounded.DarkMode,
                    label = if (fluxConfig.autoDarkIcons) "Dark Icons" else "Color Icons",
                    onClick = {
                        onFluxConfigChange(
                            fluxConfig.copy(autoDarkIcons = !fluxConfig.autoDarkIcons),
                        )
                    },
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Flux Themes 2.0 Red-1 Clock
            FluxClockHeader(
                timeText = currentTime,
                dateText = currentDate,
                layout = fluxConfig.clockLayout,
                fontStyle = fluxConfig.clockFontStyle,
                accentColor = preset.accentColor,
                bridgeConnected = bridgeConnected,
                modifier = Modifier.oxygenEntranceReveal(index = 1, replayKey = "launcher_clock"),
                onCycleLayout = {
                    val all = FluxClockLayout.entries
                    val next = all[(all.indexOf(fluxConfig.clockLayout) + 1) % all.size]
                    onFluxConfigChange(fluxConfig.copy(clockLayout = next))
                },
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Quick widgets strip with subtle shimmer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 2, replayKey = "launcher_widgets"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OxygenGlassSurface(
                    modifier = Modifier
                        .weight(1f)
                        .oxygenShimmer(
                            enabled = bridgeConnected,
                            highlightColor = Color.White.copy(alpha = 0.08f),
                            durationMs = 2600,
                        ),
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column {
                        Text(
                            text = "TRINITY RAM",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        RedOneText(
                            text = "12 + 8 GB",
                            style = OxygenTheme.typography.titleMedium,
                            baseColor = OxygenTheme.colors.textPrimary,
                            redColor = OxygenTheme.colors.signatureRed,
                            maxLines = 1,
                        )
                    }
                }
                val shellInteraction = remember { MutableInteractionSource() }
                OxygenGlassSurface(
                    modifier = Modifier
                        .weight(1f)
                        .oxygenPressScale(shellInteraction, pressedScale = 0.96f)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(
                            interactionSource = shellInteraction,
                            indication = null,
                        ) { launchShortcut(context, InlineAppShortcut.NEW_ROOT_SHELL) },
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column {
                        Text(
                            text = "QUICK SHELL",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "su • root",
                                style = OxygenTheme.typography.titleMedium,
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Scrollable Resizable Icon Grid
            Column(
                modifier = Modifier
                    .weight(1f)
                    .oxygenEntranceReveal(index = 3, replayKey = "launcher_grid")
                    .oxygenRubberBandOverscroll()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ResizableAppGrid(
                    apps = homeApps,
                    autoDarkIcons = fluxConfig.autoDarkIcons,
                    onLaunchApp = { app -> launchApp(context, app) },
                    onResizeApp = { appId ->
                        homeApps = homeApps.map { item ->
                            if (item.id == appId) {
                                val next = item.tileSize.nextSize()
                                prefs.edit().putString("size_$appId", next.name).apply()
                                item.copy(tileSize = next)
                            } else {
                                item
                            }
                        }
                    },
                    onOpenShortcutPicker = { appId -> shortcutPickerTargetId = appId },
                    onRunShortcut = { shortcut -> launchShortcut(context, shortcut) },
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Frosted Dock + Drawer trigger
            OxygenGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .oxygenEntranceReveal(index = 4, replayKey = "launcher_dock")
                    .padding(bottom = 10.dp),
                shape = RoundedCornerShape(28.dp),
                blurRadius = 28.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val dockItems = homeApps.filter { it.isBuiltInSuite }.take(4)
                    dockItems.forEach { app ->
                        AutoDarkAppIcon(
                            label = app.label,
                            icon = resolveIcon(app.packageName),
                            accentColor = app.accentColor,
                            autoDarkEnabled = fluxConfig.autoDarkIcons,
                            tileSize = 48.dp,
                            onClick = { launchApp(context, app) },
                        )
                    }
                    val drawerBtnInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .oxygenPressScale(drawerBtnInteraction, pressedScale = 0.90f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(OxygenTheme.colors.signatureRed.copy(alpha = 0.20f))
                            .border(
                                1.dp,
                                OxygenTheme.colors.signatureRed.copy(alpha = 0.45f),
                                RoundedCornerShape(16.dp),
                            )
                            .clickable(
                                interactionSource = drawerBtnInteraction,
                                indication = null,
                            ) { showDrawer = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = "App Drawer",
                            tint = OxygenTheme.colors.textPrimary,
                        )
                    }
                }
            }
        }

        // Smart Sidebar right-edge handle with system gesture exclusion
        val handleInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .systemGestureExclusion()
                .padding(end = 2.dp)
                .width(22.dp)
                .height(92.dp)
                .oxygenPressScale(handleInteraction, pressedScale = 0.92f)
                .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                .background(OxygenTheme.colors.frostedGlass)
                .border(
                    width = 1.dp,
                    color = OxygenTheme.colors.glassSpecularBorder,
                    shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                )
                .clickable(
                    interactionSource = handleInteraction,
                    indication = null,
                ) { showSidebar = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = "Open Smart Sidebar",
                tint = OxygenTheme.colors.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }

        // Concorde Shelf overlay
        AnimatedVisibility(
            visible = showShelf,
            enter = slideInVertically(animationSpec = fluidCloudSpring()) { -it } + fadeIn(),
            exit = slideOutVertically(animationSpec = snappySpring()) { -it } + fadeOut(),
        ) {
            ConcordeShelfOverlay(
                timeText = currentTime,
                dateText = currentDate,
                fontStyle = fluxConfig.clockFontStyle,
                quickNote = quickNote,
                onQuickNoteChange = { updated ->
                    quickNote = updated
                    prefs.edit().putString("quick_note", updated).apply()
                },
                onRunShortcut = { shortcut -> launchShortcut(context, shortcut) },
                onDismiss = { showShelf = false },
            )
        }

        // Fluid App Drawer overlay
        AnimatedVisibility(
            visible = showDrawer,
            enter = slideInVertically(animationSpec = fluidCloudSpring()) { it } + fadeIn(),
            exit = slideOutVertically(animationSpec = snappySpring()) { it } + fadeOut(),
        ) {
            FluidAppDrawerOverlay(
                apps = homeApps,
                autoDarkIcons = fluxConfig.autoDarkIcons,
                onToggleAutoDark = {
                    onFluxConfigChange(fluxConfig.copy(autoDarkIcons = !fluxConfig.autoDarkIcons))
                },
                onLaunchApp = { app ->
                    showDrawer = false
                    launchApp(context, app)
                },
                onDismiss = { showDrawer = false },
            )
        }

        // Smart Sidebar slide-in overlay
        AnimatedVisibility(
            visible = showSidebar,
            enter = slideInHorizontally(animationSpec = snappySpring()) { it } + fadeIn(),
            exit = slideOutHorizontally(animationSpec = snappySpring()) { it } + fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable { showSidebar = false },
                contentAlignment = Alignment.CenterEnd,
            ) {
                OxygenGlassSurface(
                    modifier = Modifier
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(end = 12.dp, top = 12.dp, bottom = 12.dp)
                        .width(136.dp)
                        .consumeTaps(),
                    shape = RoundedCornerShape(28.dp),
                    blurRadius = 30.dp,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Sidebar",
                                style = OxygenTheme.typography.labelSmall,
                                color = OxygenTheme.colors.textSecondary,
                            )
                            IconButton(
                                onClick = { showSidebar = false },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close Sidebar",
                                    tint = OxygenTheme.colors.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        homeApps.filter { it.isBuiltInSuite }.forEach { app ->
                            val itemInteraction = remember { MutableInteractionSource() }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .oxygenPressScale(itemInteraction, pressedScale = 0.92f)
                                    .clickable(interactionSource = itemInteraction, indication = null) {
                                        showSidebar = false
                                        launchApp(context, app)
                                    },
                            ) {
                                AutoDarkAppIcon(
                                    label = app.label,
                                    icon = resolveIcon(app.packageName),
                                    accentColor = app.accentColor,
                                    autoDarkEnabled = fluxConfig.autoDarkIcons,
                                    tileSize = 44.dp,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = app.label,
                                    style = OxygenTheme.typography.labelSmall,
                                    color = OxygenTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        OxygenHairlineDivider()
                        InlineAppShortcut.entries.take(2).forEach { shortcut ->
                            Surface(
                                shape = CircleShape,
                                color = OxygenTheme.colors.secondaryContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showSidebar = false
                                        launchShortcut(context, shortcut)
                                    },
                            ) {
                                Text(
                                    text = shortcut.label.split(" ").take(2).joinToString(" "),
                                    style = OxygenTheme.typography.labelSmall,
                                    color = OxygenTheme.colors.textPrimary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Pin Inline Shortcut Dialog
        val shortcutTarget = homeApps.firstOrNull { it.id == shortcutPickerTargetId }
        if (shortcutTarget != null) {
            AlertDialog(
                onDismissRequest = { shortcutPickerTargetId = null },
                containerColor = OxygenTheme.colors.elevatedCard,
                title = {
                    Text(
                        text = "Pin shortcut to ${shortcutTarget.label}",
                        color = OxygenTheme.colors.textPrimary,
                        style = OxygenTheme.typography.titleMedium,
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        InlineAppShortcut.entries.forEach { shortcut ->
                            val alreadyPinned = shortcutTarget.pinnedShortcuts.contains(shortcut)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (alreadyPinned) {
                                    OxygenTheme.colors.signatureRed.copy(alpha = 0.16f)
                                } else {
                                    OxygenTheme.colors.secondaryContainer
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        homeApps = homeApps.map { app ->
                                            if (app.id != shortcutTarget.id) return@map app
                                            val updated = if (alreadyPinned) {
                                                app.pinnedShortcuts - shortcut
                                            } else {
                                                (app.pinnedShortcuts + shortcut).take(3)
                                            }
                                            prefs.edit()
                                                .putString("shortcuts_${app.id}", updated.joinToString(",") { it.id })
                                                .apply()
                                            app.copy(pinnedShortcuts = updated)
                                        }
                                        shortcutPickerTargetId = null
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = shortcut.label,
                                        color = OxygenTheme.colors.textPrimary,
                                        style = OxygenTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = if (alreadyPinned) "Pinned" else "+ Pin",
                                        color = oxygenSemanticText(
                                            if (alreadyPinned) {
                                                OxygenTheme.colors.signatureRed
                                            } else {
                                                OxygenTheme.colors.oxygenBlue
                                            },
                                            OxygenTheme.colors.isDark,
                                        ),
                                        style = OxygenTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { shortcutPickerTargetId = null }) {
                        Text(
                            "Done",
                            color = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                        )
                    }
                },
            )
        }

        // Flux Themes 2.0 Editor Dialog
        if (showFluxEditor) {
            FluxThemeEditorDialog(
                config = fluxConfig,
                onUpdate = { next -> onFluxConfigChange(next) },
                onDismiss = { showFluxEditor = false },
            )
        }
    }
}

@Composable
private fun FluxClockHeader(
    timeText: String,
    dateText: String,
    layout: FluxClockLayout,
    fontStyle: FluxClockFontStyle,
    accentColor: Color,
    bridgeConnected: Boolean,
    modifier: Modifier = Modifier,
    onCycleLayout: () -> Unit,
) {
    val clockSize = when (layout) {
        FluxClockLayout.STRETCHED -> 68.sp
        FluxClockLayout.ASYMMETRIC -> 58.sp
        FluxClockLayout.MINIMALIST -> 46.sp
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onCycleLayout),
        horizontalAlignment = when (layout) {
            FluxClockLayout.STRETCHED -> Alignment.Start
            FluxClockLayout.ASYMMETRIC -> Alignment.End
            FluxClockLayout.MINIMALIST -> Alignment.CenterHorizontally
        },
    ) {
        AnimatedContent(
            targetState = Triple(timeText, layout, fontStyle),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "FluxClockMorph",
        ) { (time, _, style) ->
            OnePlusClockText(
                timeText = time,
                fontSize = clockSize,
                fontStyle = style,
                baseColor = OxygenTheme.colors.textPrimary,
                redColor = accentColor,
                fontWeight = if (layout == FluxClockLayout.STRETCHED) FontWeight.Thin else FontWeight.Light,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RedOneText(
                text = dateText,
                style = OxygenTheme.typography.titleSmall,
                baseColor = OxygenTheme.colors.textSecondary,
                redColor = accentColor,
            )
            Text(
                text = "• ${layout.displayName}",
                style = OxygenTheme.typography.labelSmall,
                color = OxygenTheme.colors.textTertiary,
            )
            if (bridgeConnected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.trinityEmerald),
                )
            }
        }
    }
}

@Composable
private fun ResizableAppGrid(
    apps: List<LauncherAppItem>,
    autoDarkIcons: Boolean,
    onLaunchApp: (LauncherAppItem) -> Unit,
    onResizeApp: (String) -> Unit,
    onOpenShortcutPicker: (String) -> Unit,
    onRunShortcut: (InlineAppShortcut) -> Unit,
) {
    val rows = remember(apps) { packIntoRows(apps, maxCols = 4) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                var usedCols = 0
                rowItems.forEach { app ->
                    val span = app.tileSize.spanCols
                    usedCols += span
                    ResizableAppTile(
                        app = app,
                        autoDarkIcons = autoDarkIcons,
                        modifier = Modifier.weight(span.toFloat()),
                        onLaunch = { onLaunchApp(app) },
                        onResize = { onResizeApp(app.id) },
                        onAddShortcut = { onOpenShortcutPicker(app.id) },
                        onRunShortcut = onRunShortcut,
                    )
                }
                if (usedCols < 4) {
                    Spacer(modifier = Modifier.weight((4 - usedCols).toFloat()))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResizableAppTile(
    app: LauncherAppItem,
    autoDarkIcons: Boolean,
    modifier: Modifier = Modifier,
    onLaunch: () -> Unit,
    onResize: () -> Unit,
    onAddShortcut: () -> Unit,
    onRunShortcut: (InlineAppShortcut) -> Unit,
) {
    val tileHeight by animateDpAsState(
        targetValue = when (app.tileSize) {
            AppTileSize.ONE_BY_ONE -> 96.dp
            AppTileSize.ONE_BY_TWO -> 108.dp
            AppTileSize.TWO_BY_TWO -> 168.dp
        },
        animationSpec = snappySpring(),
        label = "TileHeight",
    )
    val tileInteraction = remember { MutableInteractionSource() }

    if (app.tileSize == AppTileSize.ONE_BY_ONE) {
        Column(
            modifier = modifier
                .height(tileHeight)
                .oxygenPressScale(tileInteraction, pressedScale = 0.92f)
                .combinedClickable(
                    interactionSource = tileInteraction,
                    indication = null,
                    onClick = onLaunch,
                    onLongClick = onResize,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box {
                AutoDarkAppIcon(
                    label = app.label,
                    icon = resolveIcon(app.packageName),
                    accentColor = app.accentColor,
                    autoDarkEnabled = autoDarkIcons,
                    tileSize = 54.dp,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-6).dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.elevatedCard)
                        .border(0.5.dp, OxygenTheme.colors.hairlineDivider, CircleShape)
                        .clickable(onClick = onResize),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AspectRatio,
                        contentDescription = "Resize tile",
                        tint = OxygenTheme.colors.textSecondary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = app.label,
                style = OxygenTheme.typography.labelSmall,
                color = OxygenTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        OxygenGlassSurface(
            modifier = modifier
                .height(tileHeight)
                .oxygenPressScale(tileInteraction, pressedScale = 0.97f)
                .combinedClickable(
                    interactionSource = tileInteraction,
                    indication = null,
                    onClick = onLaunch,
                    onLongClick = onResize,
                ),
            shape = RoundedCornerShape(OxygenShapes.resizableIconRadius + 4.dp),
            blurRadius = 20.dp,
            contentPadding = PaddingValues(12.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AutoDarkAppIcon(
                        label = app.label,
                        icon = resolveIcon(app.packageName),
                        accentColor = app.accentColor,
                        autoDarkEnabled = autoDarkIcons,
                        tileSize = 36.dp,
                        cornerRadius = 11.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = app.label,
                            style = OxygenTheme.typography.titleSmall,
                            color = OxygenTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = app.tileSize.label,
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textTertiary,
                            maxLines = 1,
                        )
                    }
                }

                // Bottom row: shortcut chip + clean action buttons (never crowding title)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (app.pinnedShortcuts.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                app.pinnedShortcuts.take(if (app.tileSize == AppTileSize.TWO_BY_TWO) 3 else 1)
                                    .forEach { shortcut ->
                                        Surface(
                                            shape = CircleShape,
                                            color = app.accentColor.copy(alpha = 0.20f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onRunShortcut(shortcut) },
                                        ) {
                                            Text(
                                                text = shortcut.label,
                                                style = OxygenTheme.typography.labelSmall,
                                                color = OxygenTheme.colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                            }
                        } else {
                            Text(
                                text = "Pin shortcut",
                                style = OxygenTheme.typography.labelSmall,
                                color = OxygenTheme.colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(OxygenTheme.colors.secondaryContainer)
                            .clickable(onClick = onAddShortcut),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Pin shortcut",
                            tint = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(OxygenTheme.colors.secondaryContainer)
                            .clickable(onClick = onResize),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AspectRatio,
                            contentDescription = "Resize tile",
                            tint = OxygenTheme.colors.textSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConcordeShelfOverlay(
    timeText: String,
    dateText: String,
    fontStyle: FluxClockFontStyle,
    quickNote: String,
    onQuickNoteChange: (String) -> Unit,
    onRunShortcut: (InlineAppShortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }
    val scrollState = rememberScrollState()

    OxygenGlassSurface(
        modifier = Modifier
            .fillMaxSize()
            .consumeTaps()
            .pointerInput(dismissThresholdPx, scrollState.value) {
                var upDrag = 0f
                detectVerticalDragGestures(
                    onDragStart = { upDrag = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (scrollState.value == 0 && dragAmount < 0f) {
                            upDrag += -dragAmount
                            if (upDrag > dismissThresholdPx) {
                                upDrag = 0f
                                onDismiss()
                            }
                        }
                    },
                )
            },
        shape = RoundedCornerShape(0.dp),
        blurRadius = 32.dp,
        glassColor = OxygenTheme.colors.canvas.copy(alpha = 0.90f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding()
                .padding(horizontal = OxygenSpacing.screenGutter)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Concorde Shelf",
                    style = OxygenTheme.typography.headlineSmall,
                    color = OxygenTheme.colors.textPrimary,
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close Shelf",
                        tint = OxygenTheme.colors.textPrimary,
                    )
                }
            }

            // Red-1 Clock & Weather Card
            OxygenGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        OnePlusClockText(
                            timeText = timeText,
                            fontSize = 44.sp,
                            fontStyle = fontStyle,
                        )
                        RedOneText(
                            text = dateText,
                            style = OxygenTheme.typography.bodySmall,
                            baseColor = OxygenTheme.colors.textSecondary,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Icon(
                            imageVector = Icons.Rounded.WbSunny,
                            contentDescription = "Weather",
                            tint = oxygenSemanticText(OxygenTheme.colors.warningAmber, OxygenTheme.colors.isDark),
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        RedOneText(
                            text = "21°C • Clear",
                            style = OxygenTheme.typography.titleSmall,
                            baseColor = OxygenTheme.colors.textPrimary,
                        )
                        Text(
                            text = "San Francisco",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textTertiary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OxygenBentoTile(
                    label = "RAM Vitalization",
                    value = "8.1 / 12 GB",
                    subtitle = "+8 GB Virtual RAM Ready",
                    icon = Icons.Rounded.Memory,
                    accentColor = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, OxygenTheme.colors.isDark),
                    progress = 0.67f,
                    modifier = Modifier.weight(1f),
                )
                OxygenBentoTile(
                    label = "Storage",
                    value = "41 / 256 GB",
                    subtitle = "ROM Vitalized",
                    icon = Icons.Rounded.Folder,
                    accentColor = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, OxygenTheme.colors.isDark),
                    progress = 0.16f,
                    modifier = Modifier.weight(1f),
                )
            }

            OxygenGroupedCard(sectionTitle = "Quick Notes") {
                OutlinedTextField(
                    value = quickNote,
                    onValueChange = onQuickNoteChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = null,
                            tint = oxygenSemanticText(OxygenTheme.colors.warningAmber, OxygenTheme.colors.isDark),
                        )
                    },
                    placeholder = { Text("Jot something down...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = OxygenTheme.colors.signatureRed,
                        unfocusedBorderColor = OxygenTheme.colors.hairlineDivider,
                        focusedTextColor = OxygenTheme.colors.textPrimary,
                        unfocusedTextColor = OxygenTheme.colors.textPrimary,
                    ),
                    shape = RoundedCornerShape(14.dp),
                )
            }

            OxygenGroupedCard(sectionTitle = "Toolbox Shortcuts") {
                InlineAppShortcut.entries.forEachIndexed { idx, shortcut ->
                    if (idx > 0) OxygenHairlineDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                onDismiss()
                                onRunShortcut(shortcut)
                            }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = shortcut.label,
                            style = OxygenTheme.typography.bodyLarge,
                            color = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Launch",
                            style = OxygenTheme.typography.labelMedium,
                            color = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun FluidAppDrawerOverlay(
    apps: List<LauncherAppItem>,
    autoDarkIcons: Boolean,
    onToggleAutoDark: () -> Unit,
    onLaunchApp: (LauncherAppItem) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(apps, searchQuery) {
        LauncherCatalog.fuzzyMatchApps(apps, searchQuery)
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    var railHeightPx by remember { mutableFloatStateOf(1f) }
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }

    fun jumpToLetter(letter: Char) {
        activeLetter = letter
        val idx = if (letter == '#') {
            filtered.indexOfFirst { it.sortLetter == '#' }
        } else {
            filtered.indexOfFirst { it.sortLetter != '#' && it.sortLetter >= letter }
                .takeIf { it >= 0 }
                ?: filtered.indexOfFirst { it.sortLetter == '#' }
        }
        if (idx >= 0) {
            scope.launch { listState.animateScrollToItem(idx) }
        }
    }

    OxygenGlassSurface(
        modifier = Modifier
            .fillMaxSize()
            .consumeTaps(),
        shape = RoundedCornerShape(0.dp),
        blurRadius = 32.dp,
        glassColor = OxygenTheme.colors.canvas.copy(alpha = 0.94f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding(),
        ) {
            // Drawer Header (swipe down on header to dismiss)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dismissThresholdPx) {
                        var downDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { downDrag = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                if (dragAmount > 0f) {
                                    downDrag += dragAmount
                                    if (downDrag > dismissThresholdPx) {
                                        downDrag = 0f
                                        onDismiss()
                                    }
                                }
                            },
                        )
                    }
                    .padding(horizontal = OxygenSpacing.screenGutter, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "All Apps",
                        style = OxygenTheme.typography.headlineSmall,
                        color = OxygenTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${filtered.size} items • Fluid Drawer",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Auto Dark",
                        style = OxygenTheme.typography.labelMedium,
                        color = OxygenTheme.colors.textSecondary,
                    )
                    OxygenSwitch(
                        checked = autoDarkIcons,
                        onCheckedChange = { onToggleAutoDark() },
                        activeColor = OxygenTheme.colors.signatureRed,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Drawer",
                            tint = OxygenTheme.colors.textPrimary,
                        )
                    }
                }
            }

            // App list + A-Z scrub rail
            Box(modifier = Modifier.weight(1f)) {
                if (filtered.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = OxygenTheme.colors.textTertiary,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No apps match \"$searchQuery\"",
                            style = OxygenTheme.typography.titleSmall,
                            color = OxygenTheme.colors.textPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Try a shorter prefix or clear your query.",
                            style = OxygenTheme.typography.bodySmall,
                            color = OxygenTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = OxygenSpacing.screenGutter, end = 36.dp)
                            .oxygenRubberBandOverscroll(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(filtered, key = { _, app -> app.id }) { idx, app ->
                            val rowInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .oxygenEntranceReveal(index = idx.coerceAtMost(8), staggerMs = 24L, replayKey = searchQuery)
                                    .oxygenPressScale(rowInteraction, pressedScale = 0.97f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(interactionSource = rowInteraction, indication = null) {
                                        onLaunchApp(app)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AutoDarkAppIcon(
                                    label = app.label,
                                    icon = resolveIcon(app.packageName),
                                    accentColor = app.accentColor,
                                    autoDarkEnabled = autoDarkIcons,
                                    tileSize = 46.dp,
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        style = OxygenTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        color = OxygenTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.category,
                                        style = OxygenTheme.typography.bodySmall,
                                        color = OxygenTheme.colors.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // Vertical A-Z scrub rail with drag scrubbing
                val rail = LauncherCatalog.alphabetRail
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(end = 6.dp, top = 8.dp, bottom = 8.dp)
                        .width(24.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.secondaryContainer.copy(alpha = 0.72f))
                        .onSizeChanged { railHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                        .pointerInput(filtered, railHeightPx) {
                            detectVerticalDragGestures(
                                onDragEnd = { activeLetter = null },
                                onDragCancel = { activeLetter = null },
                                onVerticalDrag = { change, _ ->
                                    change.consume()
                                    val frac = (change.position.y / railHeightPx).coerceIn(0f, 0.999f)
                                    val idx = (frac * rail.size).toInt().coerceIn(0, rail.lastIndex)
                                    jumpToLetter(rail[idx])
                                },
                            )
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    rail.forEach { letter ->
                        val isActive = activeLetter == letter
                        Text(
                            text = letter.toString(),
                            fontSize = 9.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                            color = if (isActive) {
                                oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark)
                            } else {
                                OxygenTheme.colors.textTertiary
                            },
                            modifier = Modifier.clickable { jumpToLetter(letter) },
                        )
                    }
                }
            }

            // Bottom-anchored fuzzy search bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OxygenSpacing.screenGutter, vertical = 12.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = CircleShape,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search apps",
                            tint = OxygenTheme.colors.textSecondary,
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear",
                                    tint = OxygenTheme.colors.textSecondary,
                                )
                            }
                        }
                    },
                    placeholder = {
                        Text(
                            text = "Fuzzy search apps or packages...",
                            color = OxygenTheme.colors.textTertiary,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = OxygenTheme.colors.elevatedCard,
                        unfocusedContainerColor = OxygenTheme.colors.elevatedCard,
                        focusedBorderColor = OxygenTheme.colors.signatureRed,
                        unfocusedBorderColor = OxygenTheme.colors.hairlineDivider,
                        focusedTextColor = OxygenTheme.colors.textPrimary,
                        unfocusedTextColor = OxygenTheme.colors.textPrimary,
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FluxThemeEditorDialog(
    config: FluxConfiguration,
    onUpdate: (FluxConfiguration) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OxygenTheme.colors.elevatedCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Flux Themes 2.0",
                    color = OxygenTheme.colors.textPrimary,
                    style = OxygenTheme.typography.titleLarge,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Depth Preset",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FluxThemePreset.entries) { preset ->
                        val selected = preset == config.preset
                        val interaction = remember { MutableInteractionSource() }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                preset.accentColor.copy(alpha = 0.22f)
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier
                                .oxygenPressScale(interaction, pressedScale = 0.95f)
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) preset.accentColor else Color.Transparent,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .clickable(interactionSource = interaction, indication = null) {
                                    onUpdate(
                                        config.copy(
                                            preset = preset,
                                            darkTheme = preset != FluxThemePreset.CERAMIC_DAWN,
                                        ),
                                    )
                                },
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Box(
                                    modifier = Modifier
                                        .width(78.dp)
                                        .height(22.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(preset.primaryColor, preset.accentColor),
                                            ),
                                        ),
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = preset.displayName,
                                    style = OxygenTheme.typography.labelSmall,
                                    color = OxygenTheme.colors.textPrimary,
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Red-1 Clock Layout",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluxClockLayout.entries.forEach { layout ->
                        val selected = layout == config.clockLayout
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                OxygenTheme.colors.signatureRed
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier.clickable {
                                onUpdate(config.copy(clockLayout = layout))
                            },
                        ) {
                            Text(
                                text = layout.displayName,
                                style = OxygenTheme.typography.labelSmall,
                                color = if (selected) Color.White else OxygenTheme.colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                Text(
                    text = "Clock Font",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluxClockFontStyle.entries.forEach { font ->
                        val selected = font == config.clockFontStyle
                        val label = if (font == FluxClockFontStyle.ONE_SANS) "One Sans" else "Flux Serif"
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                OxygenTheme.colors.oxygenBlue
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier.clickable {
                                onUpdate(config.copy(clockFontStyle = font))
                            },
                        ) {
                            Text(
                                text = label,
                                style = OxygenTheme.typography.labelSmall,
                                color = if (selected) Color.White else OxygenTheme.colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    "Done",
                    color = oxygenSemanticText(OxygenTheme.colors.signatureRed, OxygenTheme.colors.isDark),
                )
            }
        },
    )
}

@Composable
private fun GlassChipButton(
    icon: ImageVector,
    label: String,
    accent: Color = OxygenTheme.colors.textPrimary,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    OxygenGlassSurface(
        modifier = Modifier
            .oxygenPressScale(interaction, pressedScale = 0.94f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        shape = CircleShape,
        blurRadius = 18.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = OxygenTheme.typography.labelSmall,
                color = OxygenTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun Modifier.consumeTaps(): Modifier = composed {
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = {},
    )
}

private fun applySavedTilePrefs(
    apps: List<LauncherAppItem>,
    prefs: android.content.SharedPreferences,
): List<LauncherAppItem> = apps.map { app ->
    val savedSize = prefs.getString("size_${app.id}", null)
        ?.let { name -> AppTileSize.entries.firstOrNull { it.name == name } }
    val savedShortcutsRaw = prefs.getString("shortcuts_${app.id}", null)
    val savedShortcuts = if (savedShortcutsRaw != null) {
        savedShortcutsRaw.split(',')
            .filter { it.isNotBlank() }
            .mapNotNull { id -> InlineAppShortcut.entries.firstOrNull { it.id == id } }
    } else {
        null
    }
    app.copy(
        tileSize = savedSize ?: app.tileSize,
        pinnedShortcuts = savedShortcuts ?: app.pinnedShortcuts,
    )
}

private fun packIntoRows(apps: List<LauncherAppItem>, maxCols: Int): List<List<LauncherAppItem>> {
    val rows = mutableListOf<List<LauncherAppItem>>()
    var currentRow = mutableListOf<LauncherAppItem>()
    var usedCols = 0
    for (app in apps) {
        val span = app.tileSize.spanCols.coerceAtMost(maxCols)
        if (usedCols + span > maxCols && currentRow.isNotEmpty()) {
            rows.add(currentRow)
            currentRow = mutableListOf()
            usedCols = 0
        }
        currentRow.add(app)
        usedCols += span
    }
    if (currentRow.isNotEmpty()) {
        rows.add(currentRow)
    }
    return rows
}

private fun resolveIcon(packageName: String): ImageVector = when {
    packageName.contains("settings") -> Icons.Rounded.Settings
    packageName.contains("superuser") -> Icons.Rounded.Security
    packageName.contains("terminal") -> Icons.Rounded.Terminal
    packageName.contains("systemui") -> Icons.Rounded.Tune
    packageName.contains("documents") || packageName.contains("files") -> Icons.Rounded.Folder
    packageName.contains("chrome") || packageName.contains("browser") -> Icons.Rounded.Language
    packageName.contains("camera") -> Icons.Rounded.CameraAlt
    packageName.contains("gallery") || packageName.contains("photo") -> Icons.Rounded.PhotoLibrary
    packageName.contains("music") -> Icons.Rounded.MusicNote
    packageName.contains("notes") -> Icons.Rounded.EditNote
    else -> Icons.Rounded.Apps
}

private fun launchApp(context: Context, app: LauncherAppItem) {
    val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "Could not launch ${app.label}: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    } else {
        Toast.makeText(context, "${app.label} is not installed in this environment", Toast.LENGTH_SHORT).show()
    }
}

private fun launchShortcut(context: Context, shortcut: InlineAppShortcut) {
    val intent = context.packageManager.getLaunchIntentForPackage(shortcut.targetPackage)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra("concorde_action", shortcut.actionHint)
    }
    if (intent != null) {
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, "Could not launch ${shortcut.label}: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    } else {
        Toast.makeText(context, "${shortcut.label} requires ${shortcut.targetPackage}", Toast.LENGTH_SHORT).show()
    }
}

private val timeFormat24 = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.US) }
private val timeFormat12 = ThreadLocal.withInitial { SimpleDateFormat("h:mm", Locale.US) }
private val dateFormat = ThreadLocal.withInitial { SimpleDateFormat("EEE, MMM d", Locale.US) }

private fun formatTimeNow(is24Hour: Boolean): String =
    (if (is24Hour) timeFormat24.get() else timeFormat12.get())?.format(Date()).orEmpty()

private fun formatDateNow(): String =
    dateFormat.get()?.format(Date()).orEmpty()

package com.concorde.os.launcher.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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
import com.concorde.os.design.motion.oxygenRubberBandOverscroll
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.FluxClockFontStyle
import com.concorde.os.design.theme.OnePlusClockText
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.launcher.ipc.ConcordeSocketClient
import com.concorde.os.launcher.model.AppTileSize
import com.concorde.os.launcher.model.FluxClockLayout
import com.concorde.os.launcher.model.FluxConfiguration
import com.concorde.os.launcher.model.FluxThemePreset
import com.concorde.os.launcher.model.InlineAppShortcut
import com.concorde.os.launcher.model.LauncherAppItem
import com.concorde.os.launcher.model.LauncherCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConcordeLauncherRoot(
    installedApps: List<LauncherAppItem>,
    fluxConfig: FluxConfiguration,
    onFluxConfigChange: (FluxConfiguration) -> Unit,
    socketClient: ConcordeSocketClient,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var homeApps by remember(installedApps) { mutableStateOf(installedApps) }
    var showShelf by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    var showSidebar by remember { mutableStateOf(false) }
    var showFluxEditor by remember { mutableStateOf(false) }
    var shortcutPickerTargetId by remember { mutableStateOf<String?>(null) }
    var quickNote by remember { mutableStateOf("ConcordeOS 16 • Virtual core primed at 120 Hz") }
    var currentTime by remember { mutableStateOf(formatTimeNow()) }
    var currentDate by remember { mutableStateOf(formatDateNow()) }
    val bridgeConnected = remember { socketClient.isSocketAvailable() }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = formatTimeNow()
            currentDate = formatDateNow()
            delay(15_000L)
        }
    }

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
            .pointerInput(Unit) {
                var cumulativeY = 0f
                detectVerticalDragGestures(
                    onDragStart = { cumulativeY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        cumulativeY += dragAmount
                        if (cumulativeY > 110f && !showShelf && !showDrawer) {
                            showShelf = true
                            cumulativeY = 0f
                        } else if (cumulativeY < -110f && !showShelf && !showDrawer) {
                            showDrawer = true
                            cumulativeY = 0f
                        }
                    },
                )
            },
    ) {
        // Subtle radial ambient depth bloom behind Red-1 clock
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
                .padding(horizontal = OxygenSpacing.screenGutter),
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Top Flux control chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassChipButton(
                    icon = Icons.Rounded.WbSunny,
                    label = "Shelf",
                    onClick = { showShelf = true },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Flux Themes 2.0 Red-1 Clock
            FluxClockHeader(
                timeText = currentTime,
                dateText = currentDate,
                layout = fluxConfig.clockLayout,
                fontStyle = fluxConfig.clockFontStyle,
                accentColor = preset.accentColor,
                bridgeConnected = bridgeConnected,
                onCycleLayout = {
                    val all = FluxClockLayout.entries
                    val next = all[(all.indexOf(fluxConfig.clockLayout) + 1) % all.size]
                    onFluxConfigChange(fluxConfig.copy(clockLayout = next))
                },
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Quick widgets strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OxygenGlassSurface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column {
                        Text(
                            text = "TRINITY RAM",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        RedOneText(
                            text = "12 + 8 GB",
                            style = OxygenTheme.typography.titleMedium,
                            baseColor = OxygenTheme.colors.textPrimary,
                            redColor = OxygenTheme.colors.signatureRed,
                        )
                    }
                }
                OxygenGlassSurface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            launchShortcut(context, InlineAppShortcut.NEW_ROOT_SHELL)
                        },
                    shape = RoundedCornerShape(18.dp),
                    blurRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column {
                        Text(
                            text = "QUICK SHELL",
                            style = OxygenTheme.typography.labelSmall,
                            color = OxygenTheme.colors.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = OxygenTheme.colors.signatureRed,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "su • root",
                                style = OxygenTheme.typography.titleMedium,
                                color = OxygenTheme.colors.textPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Scrollable Resizable Icon Grid
            Column(
                modifier = Modifier
                    .weight(1f)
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
                            if (item.id == appId) item.copy(tileSize = item.tileSize.nextSize()) else item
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
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(OxygenTheme.colors.signatureRed.copy(alpha = 0.20f))
                            .border(
                                1.dp,
                                OxygenTheme.colors.signatureRed.copy(alpha = 0.45f),
                                RoundedCornerShape(16.dp),
                            )
                            .clickable { showDrawer = true },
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

        // Smart Sidebar right-edge handle
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 2.dp)
                .width(18.dp)
                .height(88.dp)
                .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                .background(OxygenTheme.colors.frostedGlass)
                .border(
                    width = 1.dp,
                    color = OxygenTheme.colors.glassSpecularBorder,
                    shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                )
                .clickable { showSidebar = true },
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
                onQuickNoteChange = { quickNote = it },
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
                    .background(Color.Black.copy(alpha = 0.25f))
                    .clickable { showSidebar = false },
                contentAlignment = Alignment.CenterEnd,
            ) {
                OxygenGlassSurface(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .width(126.dp)
                        .clickable(enabled = false) {},
                    shape = RoundedCornerShape(28.dp),
                    blurRadius = 30.dp,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(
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
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = OxygenTheme.colors.textSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { showSidebar = false },
                            )
                        }
                        homeApps.filter { it.isBuiltInSuite }.forEach { app ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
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
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 6.dp),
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
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                    )
                                    Text(
                                        text = if (alreadyPinned) "Pinned" else "+ Pin",
                                        color = if (alreadyPinned) {
                                            OxygenTheme.colors.signatureRed
                                        } else {
                                            OxygenTheme.colors.oxygenBlue
                                        },
                                        style = OxygenTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { shortcutPickerTargetId = null }) {
                        Text("Done", color = OxygenTheme.colors.signatureRed)
                    }
                },
            )
        }

        // Flux Themes 2.0 Editor Dialog
        if (showFluxEditor) {
            FluxThemeEditorDialog(
                config = fluxConfig,
                onUpdate = { next -> onFluxConfigChange(next) },
                onDismiss = {
                    showFluxEditor = false
                    scope.launch {
                        // Gracefully inform host bridge if present
                    }
                },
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
    onCycleLayout: () -> Unit,
) {
    val clockSize = when (layout) {
        FluxClockLayout.STRETCHED -> 72.sp
        FluxClockLayout.ASYMMETRIC -> 62.sp
        FluxClockLayout.MINIMALIST -> 48.sp
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCycleLayout),
        horizontalAlignment = when (layout) {
            FluxClockLayout.STRETCHED -> Alignment.Start
            FluxClockLayout.ASYMMETRIC -> Alignment.End
            FluxClockLayout.MINIMALIST -> Alignment.CenterHorizontally
        },
    ) {
        OnePlusClockText(
            timeText = timeText,
            fontSize = clockSize,
            fontStyle = fontStyle,
            baseColor = OxygenTheme.colors.textPrimary,
            redColor = accentColor,
            fontWeight = if (layout == FluxClockLayout.STRETCHED) FontWeight.Thin else FontWeight.Light,
        )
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
    // Pack tiles cleanly into 4-column rows respecting 1x1, 1x2, and 2x2 spans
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
            AppTileSize.ONE_BY_TWO -> 96.dp
            AppTileSize.TWO_BY_TWO -> 162.dp
        },
        animationSpec = snappySpring(),
        label = "TileHeight",
    )

    if (app.tileSize == AppTileSize.ONE_BY_ONE) {
        Column(
            modifier = modifier
                .height(tileHeight)
                .combinedClickable(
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
                        .offset(x = 4.dp, y = (-4).dp)
                        .size(18.dp)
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
                        modifier = Modifier.size(10.dp),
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
                .combinedClickable(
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        AutoDarkAppIcon(
                            label = app.label,
                            icon = resolveIcon(app.packageName),
                            accentColor = app.accentColor,
                            autoDarkEnabled = autoDarkIcons,
                            tileSize = 38.dp,
                            cornerRadius = 12.dp,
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
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(OxygenTheme.colors.secondaryContainer)
                                .clickable(onClick = onAddShortcut),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Pin shortcut",
                                tint = OxygenTheme.colors.textPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(OxygenTheme.colors.secondaryContainer)
                                .clickable(onClick = onResize),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AspectRatio,
                                contentDescription = "Resize tile",
                                tint = OxygenTheme.colors.textSecondary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }

                // Inline pinned shortcut pills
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
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                    }
                } else {
                    Text(
                        text = "Tap + to pin shortcut",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textTertiary,
                        maxLines = 1,
                    )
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
    OxygenGlassSurface(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = false) {},
        shape = RoundedCornerShape(0.dp),
        blurRadius = 32.dp,
        glassColor = OxygenTheme.colors.canvas.copy(alpha = 0.88f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = OxygenSpacing.screenGutter)
                .verticalScroll(rememberScrollState()),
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
                    Column {
                        OnePlusClockText(
                            timeText = timeText,
                            fontSize = 48.sp,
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
                            tint = OxygenTheme.colors.warningAmber,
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

            // Trinity Engine RAM/Storage widget
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OxygenBentoTile(
                    label = "RAM Vitalization",
                    value = "8.1 / 12 GB",
                    subtitle = "+8 GB Virtual RAM Ready",
                    icon = Icons.Rounded.Memory,
                    accentColor = OxygenTheme.colors.trinityEmerald,
                    progress = 0.67f,
                    modifier = Modifier.weight(1f),
                )
                OxygenBentoTile(
                    label = "Storage",
                    value = "41 / 256 GB",
                    subtitle = "ROM Vitalized",
                    icon = Icons.Rounded.Folder,
                    accentColor = OxygenTheme.colors.oxygenBlue,
                    progress = 0.16f,
                    modifier = Modifier.weight(1f),
                )
            }

            // Quick Notes card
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
                            tint = OxygenTheme.colors.warningAmber,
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

            // Toolbox shortcuts
            OxygenGroupedCard(sectionTitle = "Toolbox Shortcuts") {
                InlineAppShortcut.entries.forEachIndexed { idx, shortcut ->
                    if (idx > 0) OxygenHairlineDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onRunShortcut(shortcut)
                            }
                            .padding(vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = shortcut.label,
                            style = OxygenTheme.typography.bodyLarge,
                            color = OxygenTheme.colors.textPrimary,
                        )
                        Text(
                            text = "Launch",
                            style = OxygenTheme.typography.labelMedium,
                            color = OxygenTheme.colors.signatureRed,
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

    OxygenGlassSurface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(0.dp),
        blurRadius = 32.dp,
        glassColor = OxygenTheme.colors.canvas.copy(alpha = 0.92f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Drawer Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = OxygenSpacing.screenGutter, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "All Apps",
                        style = OxygenTheme.typography.headlineSmall,
                        color = OxygenTheme.colors.textPrimary,
                    )
                    Text(
                        text = "${filtered.size} items • Fluid Drawer",
                        style = OxygenTheme.typography.labelSmall,
                        color = OxygenTheme.colors.textSecondary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = OxygenSpacing.screenGutter, end = 34.dp)
                        .oxygenRubberBandOverscroll(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onLaunchApp(app) }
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
                                )
                                Text(
                                    text = app.category,
                                    style = OxygenTheme.typography.bodySmall,
                                    color = OxygenTheme.colors.textTertiary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Vertical A-Z scrub rail
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(end = 6.dp, top = 8.dp, bottom = 8.dp)
                        .width(22.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.secondaryContainer.copy(alpha = 0.65f)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    LauncherCatalog.alphabetRail.forEach { letter ->
                        val isActive = activeLetter == letter
                        Text(
                            text = letter.toString(),
                            fontSize = 9.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                            color = if (isActive) {
                                OxygenTheme.colors.signatureRed
                            } else {
                                OxygenTheme.colors.textTertiary
                            },
                            modifier = Modifier.clickable {
                                activeLetter = letter
                                val idx = filtered.indexOfFirst { it.sortLetter >= letter }
                                if (idx >= 0) {
                                    scope.launch { listState.animateScrollToItem(idx) }
                                }
                            },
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
                    tint = OxygenTheme.colors.signatureRed,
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
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Depth Preset",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FluxThemePreset.entries) { preset ->
                        val selected = preset == config.preset
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                preset.accentColor.copy(alpha = 0.22f)
                            } else {
                                OxygenTheme.colors.secondaryContainer
                            },
                            modifier = Modifier
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) preset.accentColor else Color.Transparent,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .clickable {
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
                                        .width(72.dp)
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                Text(
                    text = "Clock Font",
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Apply", color = OxygenTheme.colors.signatureRed)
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
    OxygenGlassSurface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = CircleShape,
        blurRadius = 18.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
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
            )
        }
    }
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
    } else {
        Toast.makeText(context, "${app.label} (${app.packageName})", Toast.LENGTH_SHORT).show()
    }
}

private fun launchShortcut(context: Context, shortcut: InlineAppShortcut) {
    val intent = context.packageManager.getLaunchIntentForPackage(shortcut.targetPackage)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra("concorde_action", shortcut.actionHint)
    }
    if (intent != null) {
        runCatching { context.startActivity(intent) }
    } else {
        Toast.makeText(context, "Shortcut: ${shortcut.label}", Toast.LENGTH_SHORT).show()
    }
}

private fun formatTimeNow(): String =
    SimpleDateFormat("HH:mm", Locale.US).format(Date())

private fun formatDateNow(): String =
    SimpleDateFormat("EEE, MMM d", Locale.US).format(Date())

package com.concorde.os.terminal.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.oxygenShimmer
import com.concorde.os.design.theme.ConcordeMonoFontFamily
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.oxygenSemanticText
import com.concorde.os.terminal.ipc.ConcordeSocketClient
import com.concorde.os.terminal.model.TerminalExtras
import com.concorde.os.terminal.model.TerminalLine
import com.concorde.os.terminal.model.TerminalLineKind
import com.concorde.os.terminal.model.TerminalSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID

private const val MAX_SESSION_LINES = 2_000

@Composable
fun ConcordeTerminalScreen(
    socketClient: ConcordeSocketClient,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    autoSuOnStart: Boolean = false,
    autoSuTriggerSeq: Int = 0,
) {
    val scope = rememberCoroutineScope()
    val isDark = OxygenTheme.colors.isDark
    val semanticRed = oxygenSemanticText(OxygenTheme.colors.signatureRed, isDark)
    val semanticBlue = oxygenSemanticText(OxygenTheme.colors.oxygenBlue, isDark)
    val semanticEmerald = oxygenSemanticText(OxygenTheme.colors.trinityEmerald, isDark)
    val semanticAmber = oxygenSemanticText(OxygenTheme.colors.warningAmber, isDark)

    var sessionCounter by remember { mutableIntStateOf(1) }
    var sessions by remember {
        mutableStateOf(
            listOf(
                TerminalSession(
                    id = "s_1",
                    title = "Session 1",
                    isRoot = autoSuOnStart,
                ),
            ),
        )
    }
    var activeSessionId by remember { mutableStateOf("s_1") }
    // Per-tab draft input and modifier state
    val inputBySession = remember { mutableStateMapOf<String, TextFieldValue>() }
    val ctrlBySession = remember { mutableStateMapOf<String, Boolean>() }
    val altBySession = remember { mutableStateMapOf<String, Boolean>() }
    val runningJobs = remember { mutableStateMapOf<String, Job>() }

    DisposableEffect(Unit) {
        onDispose {
            runningJobs.values.forEach { it.cancel() }
            runningJobs.clear()
        }
    }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.first()
    val commandInput = inputBySession[activeSession.id] ?: TextFieldValue("")
    val ctrlActive = ctrlBySession[activeSession.id] == true
    val altActive = altBySession[activeSession.id] == true
    val isActiveRunning = runningJobs.containsKey(activeSession.id)
    val listState = rememberLazyListState()

    val isNearBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= (total - 3).coerceAtLeast(0)
        }
    }

    fun updateSession(sessionId: String, transform: (TerminalSession) -> TerminalSession) {
        sessions = sessions.map { if (it.id == sessionId) transform(it) else it }
    }

    fun appendLines(sessionId: String, newLines: List<TerminalLine>) {
        if (newLines.isEmpty()) return
        updateSession(sessionId) { s ->
            val combined = s.lines + newLines
            val capped = if (combined.size > MAX_SESSION_LINES) {
                combined.takeLast(MAX_SESSION_LINES)
            } else {
                combined
            }
            s.copy(lines = capped)
        }
    }

    fun appendLine(sessionId: String, line: TerminalLine) = appendLines(sessionId, listOf(line))

    fun stopSessionCommand(sessionId: String) {
        val job = runningJobs.remove(sessionId) ?: return
        job.cancel()
        appendLine(sessionId, TerminalLine("^C [cancelled]", TerminalLineKind.SYSTEM))
    }

    // Handle singleTop re-launch with concorde_action=su
    LaunchedEffect(autoSuTriggerSeq) {
        if (autoSuTriggerSeq > 0) {
            updateSession(activeSession.id) { s ->
                if (s.isRoot) s else {
                    s.copy(
                        isRoot = true,
                        lines = (s.lines + TerminalLine("Switched session to root prompt (su)", TerminalLineKind.SYSTEM))
                            .takeLast(MAX_SESSION_LINES),
                    )
                }
            }
        }
    }

    fun executeCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        val targetId = activeSession.id
        val useRoot = activeSession.isRoot
        val promptPrefix = if (useRoot) "root@concorde:#" else "guest@concorde:$"

        updateSession(targetId) { s ->
            val updatedLines = (s.lines + TerminalLine("$promptPrefix $cmd", TerminalLineKind.COMMAND, isRoot = useRoot))
                .takeLast(MAX_SESSION_LINES)
            s.copy(
                lines = updatedLines,
                history = (s.history + cmd).takeLast(200),
                historyCursor = -1,
            )
        }
        inputBySession[targetId] = TextFieldValue("")

        if (cmd == "clear") {
            updateSession(targetId) { s -> s.copy(lines = emptyList()) }
            return
        }

        if (cmd == "su") {
            updateSession(targetId) { s ->
                val nextRoot = !s.isRoot
                s.copy(
                    isRoot = nextRoot,
                    lines = (
                        s.lines + TerminalLine(
                            if (nextRoot) "Switched prompt mode to root (su)" else "Dropped back to user shell (sh)",
                            TerminalLineKind.SYSTEM,
                        )
                    ).takeLast(MAX_SESSION_LINES),
                )
            }
            return
        }

        // Prevent overlapping command jobs in the same session
        runningJobs[targetId]?.cancel()

        val job = scope.launch {
            try {
                when (cmd) {
                    "concorde-info" -> {
                        val real = runShellCommand(cmd, useRoot)
                        if (real.exitCode == 0 && real.hadOutput) {
                            appendLines(targetId, real.lines)
                        } else {
                            val header = TerminalLine("[standalone preview — diagnostic fallback]", TerminalLineKind.SYSTEM)
                            appendLines(
                                targetId,
                                listOf(header) + TerminalExtras.buildFallbackInfo().map {
                                    TerminalLine(it, TerminalLineKind.STDOUT)
                                },
                            )
                        }
                    }
                    "concorde-bridge-ping" -> {
                        val socketUp = withContext(Dispatchers.IO) { socketClient.isSocketAvailable() }
                        val pingReply = if (socketUp) socketClient.ping().getOrNull() else null
                        if (!pingReply.isNullOrBlank()) {
                            appendLines(
                                targetId,
                                listOf(
                                    TerminalLine("PONG /dev/socket/concorde_ctrl.sock", TerminalLineKind.STDOUT),
                                    TerminalLine(pingReply, TerminalLineKind.STDOUT),
                                ),
                            )
                        } else {
                            val header = TerminalLine("[standalone preview — bridge diagnostic]", TerminalLineKind.SYSTEM)
                            appendLines(
                                targetId,
                                listOf(header) + TerminalExtras.buildFallbackBridgePing(socketUp).map {
                                    TerminalLine(it, TerminalLineKind.STDOUT)
                                },
                            )
                        }
                    }
                    else -> {
                        streamShellCommandBatched(
                            command = cmd,
                            useRoot = useRoot,
                            onBatch = { batch -> appendLines(targetId, batch) },
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                runningJobs.remove(targetId)
            }
        }
        runningJobs[targetId] = job
    }

    LaunchedEffect(activeSession.id, activeSession.lines.size) {
        if (activeSession.lines.isNotEmpty() && isNearBottom) {
            listState.scrollToItem(activeSession.lines.lastIndex)
        }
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
        // Top Header with Multi-Session Tabs (+), Clear, and Theme Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OxygenTheme.colors.elevatedCard)
                .padding(horizontal = OxygenSpacing.screenGutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(sessions, key = { it.id }) { session ->
                    val selected = session.id == activeSession.id
                    val tabInteraction = remember { MutableInteractionSource() }
                    val accent = if (session.isRoot) OxygenTheme.colors.signatureRed else OxygenTheme.colors.oxygenBlue
                    Surface(
                        shape = CircleShape,
                        color = if (selected) accent.copy(alpha = 0.22f) else OxygenTheme.colors.secondaryContainer,
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .oxygenPressScale(tabInteraction, pressedScale = 0.94f)
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) accent else Color.Transparent,
                                shape = CircleShape,
                            )
                            .clip(CircleShape)
                            .clickable(interactionSource = tabInteraction, indication = null) {
                                activeSessionId = session.id
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (session.isRoot) "# ${session.title}" else session.title,
                                style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = OxygenTheme.colors.textPrimary,
                            )
                            if (sessions.size > 1) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close ${session.title}",
                                    tint = OxygenTheme.colors.textSecondary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable {
                                            runningJobs.remove(session.id)?.cancel()
                                            inputBySession.remove(session.id)
                                            ctrlBySession.remove(session.id)
                                            altBySession.remove(session.id)
                                            val remaining = sessions.filterNot { it.id == session.id }
                                            sessions = remaining
                                            if (activeSessionId == session.id) {
                                                activeSessionId = remaining.first().id
                                            }
                                        },
                                )
                            }
                        }
                    }
                }
                item {
                    val addInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .oxygenPressScale(addInteraction, pressedScale = 0.90f)
                            .clip(CircleShape)
                            .background(OxygenTheme.colors.secondaryContainer)
                            .clickable(interactionSource = addInteraction, indication = null) {
                                sessionCounter++
                                val newId = "s_${UUID.randomUUID().toString().take(6)}"
                                sessions = sessions + TerminalSession(id = newId, title = "Session $sessionCounter")
                                activeSessionId = newId
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New session",
                            tint = OxygenTheme.colors.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            IconButton(
                onClick = { updateSession(activeSession.id) { it.copy(lines = emptyList()) } },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = "Clear terminal",
                    tint = OxygenTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onToggleTheme, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "Toggle theme",
                    tint = OxygenTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Quick Action Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val suInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = CircleShape,
                color = if (activeSession.isRoot) {
                    OxygenTheme.colors.signatureRed
                } else {
                    OxygenTheme.colors.signatureRed.copy(alpha = 0.20f)
                },
                modifier = Modifier
                    .oxygenPressScale(suInteraction, pressedScale = 0.94f)
                    .oxygenShimmer(
                        enabled = isActiveRunning,
                        highlightColor = Color.White.copy(alpha = 0.22f),
                        durationMs = 1500,
                    )
                    .clip(CircleShape)
                    .clickable(interactionSource = suInteraction, indication = null) {
                        updateSession(activeSession.id) { s ->
                            val nextRoot = !s.isRoot
                            s.copy(
                                isRoot = nextRoot,
                                lines = (
                                    s.lines + TerminalLine(
                                        if (nextRoot) "Root shell enabled (su)" else "Standard shell enabled (sh)",
                                        TerminalLineKind.SYSTEM,
                                    )
                                ).takeLast(MAX_SESSION_LINES),
                            )
                        }
                    },
            ) {
                Text(
                    text = if (activeSession.isRoot) "su • ROOT ON" else "su • Root",
                    style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (activeSession.isRoot) Color.White else semanticRed,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            QuickCommandChip("concorde-info") { executeCommand("concorde-info") }
            QuickCommandChip("concorde-bridge-ping") { executeCommand("concorde-bridge-ping") }
            QuickCommandChip("uname -a") { executeCommand("uname -a") }
            QuickCommandChip("id") { executeCommand("id") }
        }

        // Selectable Monospace Terminal Output Stream (per-line isRoot coloring + Light Mode contrast)
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = OxygenSpacing.screenGutter),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(activeSession.lines) { line ->
                    val color = when (line.kind) {
                        TerminalLineKind.COMMAND -> if (line.isRoot) semanticRed else semanticEmerald
                        TerminalLineKind.STDOUT -> OxygenTheme.colors.textPrimary
                        TerminalLineKind.STDERR -> semanticAmber
                        TerminalLineKind.SYSTEM -> semanticBlue
                    }
                    Text(
                        text = line.text,
                        color = color,
                        style = TextStyle(
                            fontFamily = ConcordeMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                }
            }
        }

        // Command Input Prompt (TextFieldValue + ASCII + Send/Stop morph)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OxygenTheme.colors.elevatedCard)
                .padding(horizontal = OxygenSpacing.screenGutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (activeSession.isRoot) "#" else "$",
                color = if (activeSession.isRoot) semanticRed else semanticEmerald,
                style = TextStyle(
                    fontFamily = ConcordeMonoFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = Modifier.width(8.dp))
            BasicTextField(
                value = commandInput,
                onValueChange = { inputBySession[activeSession.id] = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = OxygenTheme.colors.textPrimary,
                    fontFamily = ConcordeMonoFontFamily,
                    fontSize = 14.sp,
                ),
                cursorBrush = SolidColor(OxygenTheme.colors.signatureRed),
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Send,
                    keyboardType = KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput.text) }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (commandInput.text.isEmpty()) {
                        Text(
                            text = if (isActiveRunning) "Running command (tap Stop to cancel)..." else "Enter command...",
                            color = OxygenTheme.colors.textTertiary,
                            fontFamily = ConcordeMonoFontFamily,
                            fontSize = 14.sp,
                        )
                    }
                    inner()
                },
            )
            IconButton(
                onClick = {
                    if (isActiveRunning && commandInput.text.isBlank()) {
                        stopSessionCommand(activeSession.id)
                    } else {
                        executeCommand(commandInput.text)
                    }
                },
                modifier = Modifier.size(48.dp),
            ) {
                AnimatedContent(
                    targetState = isActiveRunning && commandInput.text.isBlank(),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "SendStopIcon",
                ) { showStop ->
                    Icon(
                        imageVector = if (showStop) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                        contentDescription = if (showStop) "Stop running command" else "Run command",
                        tint = if (showStop) semanticAmber else OxygenTheme.colors.signatureRed,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Tactile Extra Key Bar with working cursor ←/→ and real CTRL+C / ESC cancel
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OxygenTheme.colors.secondaryContainer)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TerminalExtras.extraKeys.forEach { key ->
                val isStickyActive = (key == "CTRL" && ctrlActive) || (key == "ALT" && altActive)
                val keyInteraction = remember { MutableInteractionSource() }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isStickyActive) {
                        OxygenTheme.colors.signatureRed
                    } else {
                        OxygenTheme.colors.elevatedCard
                    },
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .oxygenPressScale(keyInteraction, pressedScale = 0.90f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(interactionSource = keyInteraction, indication = null) {
                            when (key) {
                                "CTRL" -> ctrlBySession[activeSession.id] = !ctrlActive
                                "ALT" -> altBySession[activeSession.id] = !altActive
                                "ESC" -> {
                                    if (isActiveRunning) {
                                        stopSessionCommand(activeSession.id)
                                    } else {
                                        inputBySession[activeSession.id] = TextFieldValue("")
                                    }
                                    ctrlBySession[activeSession.id] = false
                                    altBySession[activeSession.id] = false
                                }
                                "↑" -> {
                                    val (cursor, recalled) = TerminalExtras.navigateHistory(
                                        activeSession.history,
                                        activeSession.historyCursor,
                                        directionUp = true,
                                    )
                                    updateSession(activeSession.id) { it.copy(historyCursor = cursor) }
                                    if (recalled != null) {
                                        inputBySession[activeSession.id] = TextFieldValue(
                                            text = recalled,
                                            selection = TextRange(recalled.length),
                                        )
                                    }
                                }
                                "↓" -> {
                                    val (cursor, recalled) = TerminalExtras.navigateHistory(
                                        activeSession.history,
                                        activeSession.historyCursor,
                                        directionUp = false,
                                    )
                                    updateSession(activeSession.id) { it.copy(historyCursor = cursor) }
                                    if (recalled != null) {
                                        inputBySession[activeSession.id] = TextFieldValue(
                                            text = recalled,
                                            selection = TextRange(recalled.length),
                                        )
                                    }
                                }
                                "←" -> {
                                    val cur = commandInput.selection.start
                                    val nextPos = (cur - 1).coerceIn(0, commandInput.text.length)
                                    inputBySession[activeSession.id] = commandInput.copy(
                                        selection = TextRange(nextPos),
                                    )
                                }
                                "→" -> {
                                    val cur = commandInput.selection.end
                                    val nextPos = (cur + 1).coerceIn(0, commandInput.text.length)
                                    inputBySession[activeSession.id] = commandInput.copy(
                                        selection = TextRange(nextPos),
                                    )
                                }
                                else -> {
                                    val nextText = TerminalExtras.applyKeyToInput(
                                        commandInput.text,
                                        key,
                                        ctrlActive,
                                        altActive,
                                    )
                                    inputBySession[activeSession.id] = TextFieldValue(
                                        text = nextText,
                                        selection = TextRange(nextText.length),
                                    )
                                    ctrlBySession[activeSession.id] = false
                                    altBySession[activeSession.id] = false
                                }
                            }
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = key,
                            color = if (isStickyActive) Color.White else OxygenTheme.colors.textPrimary,
                            style = TextStyle(
                                fontFamily = ConcordeMonoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickCommandChip(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = CircleShape,
        color = OxygenTheme.colors.secondaryContainer,
        modifier = Modifier
            .oxygenPressScale(interaction, pressedScale = 0.94f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Text(
            text = label,
            style = OxygenTheme.typography.labelSmall.copy(fontFamily = ConcordeMonoFontFamily),
            color = OxygenTheme.colors.textPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

private data class CommandResult(
    val exitCode: Int,
    val lines: List<TerminalLine>,
) {
    val hadOutput: Boolean
        get() = lines.isNotEmpty()
}

private fun buildShellInvocation(command: String, useRoot: Boolean): List<String> {
    val trimmed = command.trimStart()
    // Avoid double-nesting `su -c "su -c ..."` when user already prefixes su
    if (useRoot && (trimmed == "su" || trimmed.startsWith("su "))) {
        return listOf("sh", "-c", command)
    }
    return listOf(if (useRoot) "su" else "sh", "-c", command)
}

private suspend fun runShellCommand(command: String, useRoot: Boolean): CommandResult =
    withContext(Dispatchers.IO) {
        val stdoutLines = mutableListOf<TerminalLine>()
        val stderrLines = mutableListOf<TerminalLine>()
        var process: Process? = null
        val exitCode = try {
            process = ProcessBuilder(buildShellInvocation(command, useRoot)).start()
            runCatching { process.outputStream.close() }
            val outJob = launch {
                BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                    seq.take(MAX_SESSION_LINES).forEach {
                        stdoutLines.add(TerminalLine(it, TerminalLineKind.STDOUT))
                    }
                }
            }
            val errJob = launch {
                BufferedReader(InputStreamReader(process.errorStream)).useLines { seq ->
                    seq.take(MAX_SESSION_LINES).forEach {
                        stderrLines.add(TerminalLine(it, TerminalLineKind.STDERR))
                    }
                }
            }
            val code = process.waitFor()
            outJob.join()
            errJob.join()
            code
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            stderrLines.add(TerminalLine("err: ${ex.message ?: "failed to spawn shell"}", TerminalLineKind.STDERR))
            127
        } finally {
            process?.destroyForcibly()
        }
        CommandResult(exitCode, stdoutLines + stderrLines)
    }

private suspend fun streamShellCommandBatched(
    command: String,
    useRoot: Boolean,
    onBatch: (List<TerminalLine>) -> Unit,
) = withContext(Dispatchers.IO) {
    var process: Process? = null
    val channel = Channel<TerminalLine>(capacity = 512)
    val flusher = launch(Dispatchers.Main) {
        val buffer = ArrayList<TerminalLine>(64)
        while (true) {
            val first = channel.receiveCatching().getOrNull() ?: break
            buffer.add(first)
            // Drain ready items and coalesce bursts over a 50ms frame budget
            delay(50L)
            while (buffer.size < 256) {
                val next = channel.tryReceive().getOrNull() ?: break
                buffer.add(next)
            }
            onBatch(buffer.toList())
            buffer.clear()
        }
        if (buffer.isNotEmpty()) {
            onBatch(buffer.toList())
            buffer.clear()
        }
    }

    try {
        process = ProcessBuilder(buildShellInvocation(command, useRoot)).start()
        runCatching { process.outputStream.close() }
        val stdoutJob = launch {
            BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                for (line in seq) {
                    channel.send(TerminalLine(line, TerminalLineKind.STDOUT))
                }
            }
        }
        val stderrJob = launch {
            BufferedReader(InputStreamReader(process.errorStream)).useLines { seq ->
                for (line in seq) {
                    channel.send(TerminalLine(line, TerminalLineKind.STDERR))
                }
            }
        }
        val exitCode = process.waitFor()
        stdoutJob.join()
        stderrJob.join()
        if (exitCode != 0) {
            channel.send(TerminalLine("[exit $exitCode]", TerminalLineKind.SYSTEM))
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (ex: Exception) {
        channel.trySend(TerminalLine("err: ${ex.message ?: "unable to execute command"}", TerminalLineKind.STDERR))
    } finally {
        process?.destroyForcibly()
        channel.close()
        flusher.join()
    }
}

package com.concorde.os.terminal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.terminal.ipc.ConcordeSocketClient
import com.concorde.os.terminal.model.TerminalExtras
import com.concorde.os.terminal.model.TerminalLine
import com.concorde.os.terminal.model.TerminalLineKind
import com.concorde.os.terminal.model.TerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID

@Composable
fun ConcordeTerminalScreen(
    socketClient: ConcordeSocketClient,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    autoSuOnStart: Boolean = false,
) {
    val scope = rememberCoroutineScope()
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
    var commandInput by remember { mutableStateOf("") }
    var ctrlActive by remember { mutableStateOf(false) }
    var altActive by remember { mutableStateOf(false) }
    var isRunning by remember { mutableStateOf(false) }

    val activeSession = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.first()
    val listState = rememberLazyListState()

    fun updateSession(sessionId: String, transform: (TerminalSession) -> TerminalSession) {
        sessions = sessions.map { if (it.id == sessionId) transform(it) else it }
    }

    fun appendLine(sessionId: String, line: TerminalLine) {
        updateSession(sessionId) { s -> s.copy(lines = s.lines + line) }
    }

    fun executeCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        val targetId = activeSession.id
        val useRoot = activeSession.isRoot
        val promptPrefix = if (useRoot) "root@concorde:#" else "guest@concorde:$"

        updateSession(targetId) { s ->
            s.copy(
                lines = s.lines + TerminalLine("$promptPrefix $cmd", TerminalLineKind.COMMAND),
                history = s.history + cmd,
                historyCursor = -1,
            )
        }
        commandInput = ""

        if (cmd == "clear") {
            updateSession(targetId) { s -> s.copy(lines = emptyList()) }
            return
        }

        if (cmd == "su") {
            updateSession(targetId) { s ->
                s.copy(
                    isRoot = !s.isRoot,
                    lines = s.lines + TerminalLine(
                        if (!s.isRoot) "Switched prompt mode to root (su)" else "Dropped back to user shell (sh)",
                        TerminalLineKind.SYSTEM,
                    ),
                )
            }
            return
        }

        isRunning = true
        scope.launch {
            try {
                when (cmd) {
                    "concorde-info" -> {
                        val real = runShellCommand(cmd, useRoot)
                        if (real.exitCode == 0 && real.hadOutput) {
                            real.lines.forEach { appendLine(targetId, it) }
                        } else {
                            TerminalExtras.buildFallbackInfo().forEach {
                                appendLine(targetId, TerminalLine(it, TerminalLineKind.STDOUT))
                            }
                        }
                    }
                    "concorde-bridge-ping" -> {
                        val socketUp = socketClient.isSocketAvailable()
                        val real = runShellCommand(cmd, useRoot)
                        if (real.exitCode == 0 && real.hadOutput) {
                            real.lines.forEach { appendLine(targetId, it) }
                        } else {
                            TerminalExtras.buildFallbackBridgePing(socketUp).forEach {
                                appendLine(targetId, TerminalLine(it, TerminalLineKind.STDOUT))
                            }
                        }
                    }
                    else -> {
                        streamShellCommand(
                            command = cmd,
                            useRoot = useRoot,
                            onLine = { line ->
                                appendLine(targetId, line)
                            },
                        )
                    }
                }
            } finally {
                isRunning = false
            }
        }
    }

    LaunchedEffect(activeSession.lines.size) {
        if (activeSession.lines.isNotEmpty()) {
            listState.animateScrollToItem(activeSession.lines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OxygenTheme.colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top Header with Multi-Session Tabs (+), su Root Quick Chip, and Theme Toggle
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
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            if (session.isRoot) OxygenTheme.colors.signatureRed.copy(alpha = 0.22f)
                            else OxygenTheme.colors.oxygenBlue.copy(alpha = 0.22f)
                        } else {
                            OxygenTheme.colors.secondaryContainer
                        },
                        modifier = Modifier
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) {
                                    if (session.isRoot) OxygenTheme.colors.signatureRed else OxygenTheme.colors.oxygenBlue
                                } else {
                                    Color.Transparent
                                },
                                shape = CircleShape,
                            )
                            .clickable { activeSessionId = session.id },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
                                    contentDescription = "Close tab",
                                    tint = OxygenTheme.colors.textSecondary,
                                    modifier = Modifier
                                        .size(13.dp)
                                        .clickable {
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
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(OxygenTheme.colors.secondaryContainer)
                            .clickable {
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
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            IconButton(
                onClick = { updateSession(activeSession.id) { it.copy(lines = emptyList()) } },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = "Clear terminal",
                    tint = OxygenTheme.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onToggleTheme, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "Toggle theme",
                    tint = OxygenTheme.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Quick Action Chips: su Root (#EB0028), concorde-info, concorde-bridge-ping
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = OxygenSpacing.screenGutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (activeSession.isRoot) {
                    OxygenTheme.colors.signatureRed
                } else {
                    OxygenTheme.colors.signatureRed.copy(alpha = 0.20f)
                },
                modifier = Modifier.clickable {
                    updateSession(activeSession.id) { s ->
                        val nextRoot = !s.isRoot
                        s.copy(
                            isRoot = nextRoot,
                            lines = s.lines + TerminalLine(
                                if (nextRoot) "Root shell enabled (su)" else "Standard shell enabled (sh)",
                                TerminalLineKind.SYSTEM,
                            ),
                        )
                    }
                },
            ) {
                Text(
                    text = if (activeSession.isRoot) "su • ROOT ON" else "su • Root",
                    style = OxygenTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (activeSession.isRoot) Color.White else OxygenTheme.colors.signatureRed,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            QuickCommandChip("concorde-info") { executeCommand("concorde-info") }
            QuickCommandChip("concorde-bridge-ping") { executeCommand("concorde-bridge-ping") }
            QuickCommandChip("uname -a") { executeCommand("uname -a") }
            QuickCommandChip("id") { executeCommand("id") }
        }

        // Monospace Terminal Output Stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = OxygenSpacing.screenGutter),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items(activeSession.lines) { line ->
                val color = when (line.kind) {
                    TerminalLineKind.COMMAND -> if (activeSession.isRoot) {
                        OxygenTheme.colors.signatureRed
                    } else {
                        OxygenTheme.colors.trinityEmerald
                    }
                    TerminalLineKind.STDOUT -> OxygenTheme.colors.textPrimary
                    TerminalLineKind.STDERR -> OxygenTheme.colors.warningAmber
                    TerminalLineKind.SYSTEM -> OxygenTheme.colors.oxygenBlue
                }
                Text(
                    text = line.text,
                    color = color,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    ),
                )
            }
        }

        // Command Input Prompt
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OxygenTheme.colors.elevatedCard)
                .padding(horizontal = OxygenSpacing.screenGutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (activeSession.isRoot) "#" else "$",
                color = if (activeSession.isRoot) OxygenTheme.colors.signatureRed else OxygenTheme.colors.trinityEmerald,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = Modifier.width(8.dp))
            BasicTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = OxygenTheme.colors.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                ),
                cursorBrush = SolidColor(OxygenTheme.colors.signatureRed),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput) }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (commandInput.isEmpty()) {
                        Text(
                            text = if (isRunning) "Running command..." else "Enter command...",
                            color = OxygenTheme.colors.textTertiary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                        )
                    }
                    inner()
                },
            )
            IconButton(
                onClick = { executeCommand(commandInput) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Send,
                    contentDescription = "Run command",
                    tint = OxygenTheme.colors.signatureRed,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Tactile Extra Key Bar (ESC, TAB, CTRL, ALT, -, /, |, ↑, ↓, ←, →)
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
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isStickyActive) {
                        OxygenTheme.colors.signatureRed
                    } else {
                        OxygenTheme.colors.elevatedCard
                    },
                    modifier = Modifier.clickable {
                        when (key) {
                            "CTRL" -> ctrlActive = !ctrlActive
                            "ALT" -> altActive = !altActive
                            "↑" -> {
                                val (cursor, recalled) = TerminalExtras.navigateHistory(
                                    activeSession.history,
                                    activeSession.historyCursor,
                                    directionUp = true,
                                )
                                updateSession(activeSession.id) { it.copy(historyCursor = cursor) }
                                if (recalled != null) commandInput = recalled
                            }
                            "↓" -> {
                                val (cursor, recalled) = TerminalExtras.navigateHistory(
                                    activeSession.history,
                                    activeSession.historyCursor,
                                    directionUp = false,
                                )
                                updateSession(activeSession.id) { it.copy(historyCursor = cursor) }
                                if (recalled != null) commandInput = recalled
                            }
                            else -> {
                                commandInput = TerminalExtras.applyKeyToInput(
                                    commandInput,
                                    key,
                                    ctrlActive,
                                    altActive,
                                )
                                ctrlActive = false
                                altActive = false
                            }
                        }
                    },
                ) {
                    Text(
                        text = key,
                        color = if (isStickyActive) Color.White else OxygenTheme.colors.textPrimary,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickCommandChip(label: String, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = OxygenTheme.colors.secondaryContainer,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = OxygenTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = OxygenTheme.colors.textPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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

private suspend fun runShellCommand(command: String, useRoot: Boolean): CommandResult =
    withContext(Dispatchers.IO) {
        val stdoutLines = mutableListOf<TerminalLine>()
        val stderrLines = mutableListOf<TerminalLine>()
        val exitCode = runCatching {
            val shell = if (useRoot) "su" else "sh"
            val process = ProcessBuilder(shell, "-c", command).start()
            val outJob = launch {
                BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                    seq.forEach { stdoutLines.add(TerminalLine(it, TerminalLineKind.STDOUT)) }
                }
            }
            val errJob = launch {
                BufferedReader(InputStreamReader(process.errorStream)).useLines { seq ->
                    seq.forEach { stderrLines.add(TerminalLine(it, TerminalLineKind.STDERR)) }
                }
            }
            val code = process.waitFor()
            outJob.join()
            errJob.join()
            code
        }.getOrElse { ex ->
            stderrLines.add(TerminalLine("err: ${ex.message ?: "failed to spawn shell"}", TerminalLineKind.STDERR))
            127
        }
        CommandResult(exitCode, stdoutLines + stderrLines)
    }

private suspend fun streamShellCommand(
    command: String,
    useRoot: Boolean,
    onLine: (TerminalLine) -> Unit,
) = withContext(Dispatchers.IO) {
    runCatching {
        val shell = if (useRoot) "su" else "sh"
        val process = ProcessBuilder(shell, "-c", command).start()
        val stdoutJob = launch {
            BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                seq.forEach { line ->
                    withContext(Dispatchers.Main) {
                        onLine(TerminalLine(line, TerminalLineKind.STDOUT))
                    }
                }
            }
        }
        val stderrJob = launch {
            BufferedReader(InputStreamReader(process.errorStream)).useLines { seq ->
                seq.forEach { line ->
                    withContext(Dispatchers.Main) {
                        onLine(TerminalLine(line, TerminalLineKind.STDERR))
                    }
                }
            }
        }
        val exitCode = process.waitFor()
        stdoutJob.join()
        stderrJob.join()
        if (exitCode != 0) {
            withContext(Dispatchers.Main) {
                onLine(TerminalLine("[exit $exitCode]", TerminalLineKind.SYSTEM))
            }
        }
    }.onFailure { ex ->
        withContext(Dispatchers.Main) {
            onLine(TerminalLine("err: ${ex.message ?: "unable to execute command"}", TerminalLineKind.STDERR))
        }
    }
}

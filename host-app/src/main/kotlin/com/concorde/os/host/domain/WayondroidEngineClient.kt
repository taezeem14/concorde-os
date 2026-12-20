package com.concorde.os.host.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class WayondroidReply(val ok: Boolean, val payload: String)

data class WayondroidEvent(val name: String, val fields: List<String>)

/**
 * Tab-separated line protocol encoder/decoder matching `third_party/wayondroid/cpp/helper/line_server.cpp`.
 */
object WayondroidProtocol {
    fun escape(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\\' -> append("\\\\")
                else -> append(c)
            }
        }
    }

    fun unescape(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                i++
                append(
                    when (val n = text[i]) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> n
                    },
                )
            } else {
                append(c)
            }
            i++
        }
    }

    fun encodeRequest(id: String, command: String, args: List<String>): String =
        (listOf(id, command) + args.map(::escape)).joinToString("\t")

    fun parseKeyValues(payload: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (line in payload.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                map[line.substring(0, eq)] = line.substring(eq + 1)
            }
        }
        return map
    }
}

/**
 * Manages the rootless `libvine_helper.so --rootless` child process (`tawcroot` + `binderd` +
 * `vine_wl` + `vine_pulse`) that boots real Waydroid LineageOS 20 (Android 13+) guest images
 * completely unprivileged inside the host app's UID.
 */
class WayondroidEngineClient(
    private val nativeLibDirProvider: () -> String,
    private val instancesBaseDirProvider: () -> File,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectLock = Mutex()
    private val nextId = AtomicLong(1L)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<WayondroidReply>>()
    private val writeQueue = Channel<String>(Channel.UNLIMITED)
    private val backlog = AtomicInteger(0)
    private val stderrTail = ArrayDeque<String>()

    private val _events = MutableSharedFlow<WayondroidEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<WayondroidEvent> = _events.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    private var process: Process? = null
    private var jobs: List<Job> = emptyList()

    fun isBinaryPackaged(): Boolean {
        val dir = nativeLibDirProvider()
        if (dir.isBlank()) return false
        return listOf(
            "libvine_helper.so",
            "libtawcroot.so",
            "libbinderd.so",
            "libvine_wl.so",
            "libvine_lmkd.so",
            "libvine_pulse.so",
        ).all { File(dir, it).let { f -> f.isFile && f.canExecute() } } &&
            listOf(
                "libvine_gralloc.so",
                "libvine_vold_shim.so",
            ).all { File(dir, it).isFile }
    }

    suspend fun ensureConnected(timeoutMs: Long = 20_000L): Result<Unit> = connectLock.withLock {
        if (_connected.value && process?.isAlive == true) {
            return@withLock Result.success(Unit)
        }
        teardownLocked()

        val libDir = nativeLibDirProvider()
        val helperFile = File(libDir, "libvine_helper.so")
        if (!helperFile.isFile || !helperFile.canExecute()) {
            return@withLock Result.failure(
                IllegalStateException("Wayondroid helper binary unavailable at ${helperFile.absolutePath}"),
            )
        }
        val baseDir = instancesBaseDirProvider().apply { mkdirs() }

        val proc = try {
            ProcessBuilder(
                helperFile.absolutePath,
                "--rootless",
                "--base",
                baseDir.absolutePath,
                "--libdir",
                libDir,
            )
                .redirectErrorStream(false)
                .start()
        } catch (t: Throwable) {
            return@withLock Result.failure(
                IllegalStateException("Failed to launch Wayondroid helper: ${t.message}", t),
            )
        }

        process = proc
        val readyGate = CompletableDeferred<Unit>()
        jobs = listOf(
            scope.launch { readLoop(proc, readyGate) },
            scope.launch { drainStderr(proc) },
            scope.launch { writeLoop(proc) },
        )

        val readyOk = withTimeoutOrNull(timeoutMs) {
            try {
                readyGate.await()
                true
            } catch (_: Throwable) {
                false
            }
        } ?: false

        if (!readyOk) {
            val detail = synchronized(stderrTail) { stderrTail.takeLast(4).joinToString(" ").trim() }
            teardownLocked()
            return@withLock Result.failure(
                IllegalStateException(
                    if (detail.isNotBlank()) "Wayondroid helper failed: $detail"
                    else "Wayondroid helper timed out starting",
                ),
            )
        }

        val hello = rawRequest("hello", emptyList(), 8_000L)
        if (!hello.ok) {
            teardownLocked()
            return@withLock Result.failure(IllegalStateException("Wayondroid handshake failed: ${hello.payload}"))
        }
        _connected.value = true
        Result.success(Unit)
    }

    suspend fun request(command: String, vararg args: String, timeoutMs: Long = 20_000L): WayondroidReply {
        if (!_connected.value || process?.isAlive != true) {
            return WayondroidReply(false, "Wayondroid helper is not connected")
        }
        return rawRequest(command, args.toList(), timeoutMs)
    }

    fun sendFireAndForget(command: String, vararg args: String, droppable: Boolean = false) {
        if (!_connected.value || process?.isAlive != true) return
        if (droppable && backlog.get() > MAX_INPUT_BACKLOG) return
        enqueue(WayondroidProtocol.encodeRequest("-", command, args.toList()))
    }

    suspend fun shutdown() {
        if (_connected.value && process?.isAlive == true) {
            rawRequest("quit", emptyList(), 8_000L)
            delay(100L)
        }
        connectLock.withLock {
            teardownLocked()
        }
    }

    private suspend fun rawRequest(command: String, args: List<String>, timeoutMs: Long): WayondroidReply {
        val id = nextId.getAndIncrement().toString()
        val deferred = CompletableDeferred<WayondroidReply>()
        pending[id] = deferred
        enqueue(WayondroidProtocol.encodeRequest(id, command, args))
        val reply = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pending.remove(id)
        return reply ?: WayondroidReply(false, "Timed out waiting for Wayondroid reply ($command)")
    }

    private fun enqueue(line: String) {
        backlog.incrementAndGet()
        if (writeQueue.trySend(line).isFailure) {
            backlog.decrementAndGet()
        }
    }

    private fun readLoop(proc: Process, readyGate: CompletableDeferred<Unit>) {
        try {
            proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val fields = line.split('\t')
                    if (fields.size < 2) continue
                    if (fields[0] == "*") {
                        val eventName = fields[1]
                        val eventArgs = fields.drop(2).map(WayondroidProtocol::unescape)
                        if (eventName == "ready") {
                            readyGate.complete(Unit)
                        } else {
                            _events.tryEmit(WayondroidEvent(eventName, eventArgs))
                        }
                    } else if (fields.size >= 3) {
                        val id = fields[0]
                        val ok = fields[1] == "ok"
                        val payload = WayondroidProtocol.unescape(fields[2])
                        pending.remove(id)?.complete(WayondroidReply(ok, payload))
                    }
                }
            }
        } catch (_: IOException) {
            // Stream closed on process termination.
        }
        val tail = synchronized(stderrTail) { stderrTail.takeLast(3).joinToString(" ").trim() }
        val reason = if (tail.isNotBlank()) "Wayondroid helper exited: $tail" else "Wayondroid helper exited"
        readyGate.completeExceptionally(IOException(reason))
        pending.values.forEach { it.complete(WayondroidReply(false, reason)) }
        pending.clear()
        if (process === proc) {
            _connected.value = false
            _events.tryEmit(WayondroidEvent("helper_exit", listOf(reason)))
        }
    }

    private fun drainStderr(proc: Process) {
        try {
            proc.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    synchronized(stderrTail) {
                        stderrTail.addLast(line)
                        while (stderrTail.size > 16) stderrTail.removeFirst()
                    }
                }
            }
        } catch (_: IOException) {
            // Process exited.
        }
    }

    private suspend fun writeLoop(proc: Process) {
        val out = proc.outputStream
        try {
            for (line in writeQueue) {
                backlog.decrementAndGet()
                out.write((line + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (_: IOException) {
            // Process exited.
        }
    }

    private fun teardownLocked() {
        _connected.value = false
        val p = process
        process = null
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        if (p != null) {
            runCatching { p.destroy() }
        }
        pending.values.forEach { it.complete(WayondroidReply(false, "Wayondroid helper stopped")) }
        pending.clear()
    }

    companion object {
        private const val MAX_INPUT_BACKLOG = 24
    }
}

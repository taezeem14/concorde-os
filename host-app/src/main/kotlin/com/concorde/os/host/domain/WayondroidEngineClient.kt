package com.concorde.os.host.domain

import android.util.Log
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

    fun describeExitCode(code: Int): String {
        if (code < 128) return "exit $code"
        val sig = code - 128
        val name = when (sig) {
            4 -> "SIGILL"
            6 -> "SIGABRT"
            7 -> "SIGBUS"
            9 -> "SIGKILL"
            11 -> "SIGSEGV"
            13 -> "SIGPIPE"
            15 -> "SIGTERM"
            31 -> "SIGSYS (seccomp)"
            else -> "SIG$sig"
        }
        return "exit $code ($name)"
    }
}

/**
 * Manages the rootless `libvine_helper.so --rootless` child process (`tawcroot` + `binderd` +
 * `vine_wl` + `vine_pulse` + optional `vine_kumquat`/`gfxstream` Vulkan GPU stack) that boots
 * Android 13+ guest containers completely unprivileged inside the host app's UID.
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

    fun isGpuPackaged(): Boolean {
        val dir = nativeLibDirProvider()
        if (dir.isBlank()) return false
        return File(dir, "libvine_kumquat.so").let { it.isFile && it.canExecute() } &&
            File(dir, "libgfxstream_backend.so").isFile &&
            File(dir, "libvine_vk_gfxstream.so").isFile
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
        val tmpDir = File(baseDir, ".tmp").apply { mkdirs() }

        val proc = try {
            ProcessBuilder(
                helperFile.absolutePath,
                "--rootless",
                "--base",
                baseDir.absolutePath,
                "--libdir",
                libDir,
            ).apply {
                environment()["TMPDIR"] = tmpDir.absolutePath
                environment()["LD_LIBRARY_PATH"] = libDir
                redirectErrorStream(false)
            }.start()
        } catch (t: Throwable) {
            safeLogE("Failed to launch Wayondroid helper", t)
            return@withLock Result.failure(
                IllegalStateException("Failed to launch Wayondroid helper: ${t.message}", t),
            )
        }

        process = proc
        val readyGate = CompletableDeferred<Unit>()
        val stderrDone = CompletableDeferred<Unit>()
        jobs = listOf(
            scope.launch { readLoop(proc, readyGate, stderrDone) },
            scope.launch { drainStderr(proc, stderrDone) },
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
            withTimeoutOrNull(400L) { stderrDone.await() }
            val exitInfo = runCatching {
                if (!proc.isAlive) WayondroidProtocol.describeExitCode(proc.exitValue()) else null
            }.getOrNull()
            val detail = synchronized(stderrTail) { stderrTail.takeLast(6).joinToString(" | ").trim() }
            teardownLocked()
            val msg = buildString {
                append("Wayondroid helper failed")
                if (exitInfo != null) append(" ($exitInfo)")
                if (detail.isNotBlank()) append(": $detail")
                else if (exitInfo == null) append(": timed out waiting for ready signal")
            }
            safeLogE(msg, null)
            return@withLock Result.failure(IllegalStateException(msg))
        }

        val hello = rawRequest("hello", emptyList(), 8_000L)
        if (!hello.ok) {
            teardownLocked()
            return@withLock Result.failure(IllegalStateException("Wayondroid handshake failed: ${hello.payload}"))
        }
        _connected.value = true
        safeLogI("Connected to Wayondroid rootless helper: ${hello.payload.replace('\n', ' ')}")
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

    private suspend fun readLoop(
        proc: Process,
        readyGate: CompletableDeferred<Unit>,
        stderrDone: CompletableDeferred<Unit>,
    ) {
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
                            safeLogI("event=$eventName args=$eventArgs")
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
        withTimeoutOrNull(400L) { stderrDone.await() }
        val exitCode = runCatching { proc.waitFor() }.getOrNull()
        val exitText = exitCode?.let(WayondroidProtocol::describeExitCode)
        val tail = synchronized(stderrTail) { stderrTail.takeLast(4).joinToString(" | ").trim() }
        val reason = buildString {
            append("Wayondroid helper exited")
            if (exitText != null) append(" ($exitText)")
            if (tail.isNotBlank()) append(": $tail")
        }
        safeLogW(reason)
        readyGate.completeExceptionally(IOException(reason))
        pending.values.forEach { it.complete(WayondroidReply(false, reason)) }
        pending.clear()
        if (process === proc) {
            _connected.value = false
            _events.tryEmit(WayondroidEvent("helper_exit", listOf(reason)))
        }
    }

    private fun drainStderr(proc: Process, done: CompletableDeferred<Unit>) {
        try {
            proc.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isNotBlank()) safeLogW("stderr: $line")
                    synchronized(stderrTail) {
                        stderrTail.addLast(line)
                        while (stderrTail.size > 24) stderrTail.removeFirst()
                    }
                }
            }
        } catch (_: IOException) {
            // Process exited.
        } finally {
            done.complete(Unit)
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
        while (writeQueue.tryReceive().isSuccess) {
            // Drain any stale queued requests from the previous helper instance.
        }
        backlog.set(0)
        synchronized(stderrTail) { stderrTail.clear() }
        pending.values.forEach { it.complete(WayondroidReply(false, "Wayondroid helper stopped")) }
        pending.clear()
    }

    private fun safeLogI(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    private fun safeLogW(msg: String) {
        runCatching { Log.w(TAG, msg) }
    }

    private fun safeLogE(msg: String, t: Throwable?) {
        runCatching { if (t != null) Log.e(TAG, msg, t) else Log.e(TAG, msg) }
    }

    companion object {
        private const val TAG = "WayondroidEngine"
        private const val MAX_INPUT_BACKLOG = 24
    }
}

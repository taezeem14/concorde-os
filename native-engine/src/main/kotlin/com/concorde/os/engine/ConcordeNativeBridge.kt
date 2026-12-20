package com.concorde.os.engine

import android.view.Surface
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Primary Kotlin JNI facade for the ConcordeOS C++20 NDK Virtualization Runtime (`libconcorde_engine.so`).
 *
 * Automatically loads `concorde_engine` on Android hardware/emulators and transparently falls back
 * to an in-memory simulated runtime state inside host JVM unit tests or Compose UI previews where
 * native NDK shared objects are unavailable.
 */
object ConcordeNativeBridge {

    const val STATUS_OK: Int = 0
    const val STATUS_INVALID_ARGUMENT: Int = -1
    const val STATUS_NOT_FOUND: Int = -2
    const val STATUS_ALREADY_RUNNING: Int = -3
    const val STATUS_ROOTFS_INVALID: Int = -4
    const val STATUS_SHIM_MISSING: Int = -5
    const val STATUS_SOCKET_BIND_FAILED: Int = -6
    const val STATUS_PROCESS_SPAWN_FAILED: Int = -7
    const val STATUS_SURFACE_ATTACH_FAILED: Int = -8
    const val STATUS_IPC_NOT_CONNECTED: Int = -9
    const val STATUS_SHM_ALLOC_FAILED: Int = -10

    const val BOOTSTRAP_SHIM_FILENAME: String = "libconcorde_bootstrap.so"
    const val SUD_SHIM_FILENAME: String = "libconcorde_sud.so"
    const val CTRL_SOCKET_FILENAME: String = "concorde_ctrl.sock"
    const val INPUT_SOCKET_FILENAME: String = "concorde_input.sock"

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("concorde_engine")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    /**
     * `true` only on host JVM unit tests / Compose previews (where Android runtime isn't present).
     * On real Android hardware where `libconcorde_engine.so` fails to load (e.g. unsupported 32-bit
     * `armeabi-v7a`), bridge calls return explicit error codes instead of pretending a fake VM runs.
     */
    val isSimulatedFallbackAllowed: Boolean = try {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        !vmName.contains("Dalvik", ignoreCase = true)
    } catch (_: Throwable) {
        false
    }

    private data class SimulatedVmRuntime(
        val vmId: String,
        val rootfsDir: String,
        val nativeLibDir: String,
        val socketDir: String,
        val ramLimitMb: Int,
        @Volatile var state: String = "CONFIGURED",
        @Volatile var initPath: String = "/init.concorde.rc",
        @Volatile var bootStartEpochMs: Long = 0L,
        @Volatile var surfaceAttached: Boolean = false,
        @Volatile var surfaceWidth: Int = 1080,
        @Volatile var surfaceHeight: Int = 2400,
        @Volatile var surfaceDpi: Int = 480,
        val touchCounter: AtomicLong = AtomicLong(0L),
        val keyCounter: AtomicLong = AtomicLong(0L),
        val frameCounter: AtomicLong = AtomicLong(0L)
    )

    private val simulatedRegistry = ConcurrentHashMap<String, SimulatedVmRuntime>()

    fun initContainer(
        vmId: String,
        rootfsDir: String,
        nativeLibDir: String,
        socketDir: String,
        ramLimitMb: Int
    ): Int {
        if (isNativeLoaded) {
            return nativeInitContainer(vmId, rootfsDir, nativeLibDir, socketDir, ramLimitMb)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        if (vmId.isBlank() ||
            ramLimitMb !in 128..65536 ||
            hasUnsafePath(rootfsDir) ||
            hasUnsafePath(nativeLibDir) ||
            hasUnsafePath(socketDir)
        ) {
            return STATUS_INVALID_ARGUMENT
        }
        simulatedRegistry[vmId] = SimulatedVmRuntime(
            vmId = vmId,
            rootfsDir = rootfsDir,
            nativeLibDir = nativeLibDir,
            socketDir = socketDir,
            ramLimitMb = ramLimitMb
        )
        return STATUS_OK
    }

    @JvmOverloads
    fun startGuest(
        vmId: String,
        initPath: String,
        envVars: Array<String> = emptyArray()
    ): Int {
        if (isNativeLoaded) {
            return nativeStartGuest(vmId, initPath, envVars)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        if (vm.state == "RUNNING") {
            return STATUS_ALREADY_RUNNING
        }
        vm.initPath = initPath.ifBlank { "/init.concorde.rc" }
        vm.bootStartEpochMs = System.currentTimeMillis()
        vm.state = "RUNNING"
        return STATUS_OK
    }

    @JvmOverloads
    fun stopGuest(
        vmId: String,
        forceKill: Boolean = false
    ): Int {
        if (isNativeLoaded) {
            return nativeStopGuest(vmId, forceKill)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        vm.state = "STOPPED"
        vm.bootStartEpochMs = 0L
        return STATUS_OK
    }

    fun attachSurface(
        vmId: String,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int
    ): Int {
        if (width <= 0 || height <= 0) {
            return STATUS_INVALID_ARGUMENT
        }
        if (isNativeLoaded) {
            return nativeAttachSurface(vmId, surface, width, height, dpi)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        vm.surfaceAttached = true
        vm.surfaceWidth = width
        vm.surfaceHeight = height
        vm.surfaceDpi = if (dpi > 0) dpi else 480
        vm.frameCounter.incrementAndGet()
        return STATUS_OK
    }

    fun detachSurface(vmId: String): Int {
        if (isNativeLoaded) {
            return nativeDetachSurface(vmId)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        vm.surfaceAttached = false
        return STATUS_OK
    }

    fun dispatchTouchEvent(
        vmId: String,
        action: Int,
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        eventTimeNs: Long
    ): Int {
        if (isNativeLoaded) {
            return nativeDispatchTouchEvent(vmId, action, pointerId, x, y, pressure, eventTimeNs)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        vm.touchCounter.incrementAndGet()
        return STATUS_OK
    }

    fun dispatchKeyEvent(
        vmId: String,
        action: Int,
        keyCode: Int,
        metaState: Int,
        eventTimeNs: Long
    ): Int {
        if (isNativeLoaded) {
            return nativeDispatchKeyEvent(vmId, action, keyCode, metaState, eventTimeNs)
        }
        if (!isSimulatedFallbackAllowed) {
            return STATUS_SHIM_MISSING
        }
        val vm = simulatedRegistry[vmId] ?: return STATUS_NOT_FOUND
        vm.keyCounter.incrementAndGet()
        return STATUS_OK
    }

    fun sendControlMessage(
        vmId: String,
        jsonPayload: String
    ): String {
        if (isNativeLoaded) {
            return nativeSendControlMessage(vmId, jsonPayload)
        }
        if (!isSimulatedFallbackAllowed) {
            return """{"jsonrpc":"2.0","id":null,"error":{"code":-32005,"message":"Native engine libconcorde_engine.so unavailable on this ABI"}}"""
        }
        if (jsonPayload.isBlank()) {
            return """{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":"Invalid JSON-RPC frame size"}}"""
        }
        val vm = simulatedRegistry[vmId]
            ?: return """{"jsonrpc":"2.0","id":null,"error":{"code":-32004,"message":"VM instance not initialized"}}"""

        val reqId = extractJsonScalar(jsonPayload, "id")
        val method = extractJsonScalar(jsonPayload, "method").ifEmpty { "control.dispatch" }
        val idJson = if (reqId.isEmpty()) "null" else "\"${escapeJson(reqId)}\""
        val status = if (vm.state == "RUNNING") "delivered" else "queued"
        val clients = if (vm.state == "RUNNING") 1 else 0

        return """{"jsonrpc":"2.0","id":$idJson,"result":{"status":"$status","vmId":"${escapeJson(vmId)}","method":"${escapeJson(method)}","deliveredClients":$clients}}"""
    }

    fun getTrinityMetricsJson(vmId: String): String {
        if (isNativeLoaded) {
            return nativeGetTrinityMetrics(vmId)
        }
        if (!isSimulatedFallbackAllowed) {
            return String.format(
                Locale.US,
                """{"vmId":"%s","state":"ERROR","cpuPercent":0.00,"usedRamMb":0,"allocatedRamMb":0,"fps":0.00,"frameTimeMs":0.00,"thermalCelsius":36.0,"uptimeMs":0,"renderedFrames":0,"guestPid":-1,"guestFramebufferAttached":false}""",
                escapeJson(vmId)
            )
        }
        val vm = simulatedRegistry[vmId]
        if (vm == null) {
            return String.format(
                Locale.US,
                """{"vmId":"%s","state":"UNINITIALIZED","cpuPercent":0.00,"usedRamMb":0,"allocatedRamMb":0,"fps":0.00,"frameTimeMs":0.00,"thermalCelsius":36.0,"uptimeMs":0,"renderedFrames":0,"guestPid":-1,"guestFramebufferAttached":false}""",
                escapeJson(vmId)
            )
        }

        val isRunning = vm.state == "RUNNING"
        val uptimeMs = if (isRunning && vm.bootStartEpochMs > 0L) {
            (System.currentTimeMillis() - vm.bootStartEpochMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val cpuPct = if (isRunning) 14.50 else 0.0
        val usedRam = if (isRunning) (vm.ramLimitMb / 3).coerceAtLeast(256) else 0
        val fps = if (vm.surfaceAttached) 60.0 else 0.0
        val frameMs = if (vm.surfaceAttached) 1.42 else 0.0
        val frames = if (vm.surfaceAttached) vm.frameCounter.incrementAndGet() else vm.frameCounter.get()
        val pid = if (isRunning) 4200 else -1

        return String.format(
            Locale.US,
            """{"vmId":"%s","state":"%s","cpuPercent":%.2f,"usedRamMb":%d,"allocatedRamMb":%d,"fps":%.2f,"frameTimeMs":%.2f,"thermalCelsius":36.4,"uptimeMs":%d,"renderedFrames":%d,"guestPid":%d,"guestFramebufferAttached":%s}""",
            escapeJson(vmId),
            vm.state,
            cpuPct,
            usedRam,
            vm.ramLimitMb,
            fps,
            frameMs,
            uptimeMs,
            frames,
            pid,
            if (isRunning && vm.surfaceAttached) "true" else "false"
        )
    }

    internal fun clearSimulatedStateForTesting() {
        if (!isNativeLoaded) {
            simulatedRegistry.clear()
        }
    }

    private fun hasUnsafePath(path: String): Boolean {
        if (path.isBlank()) {
            return true
        }
        return path.split('/', '\\').any { it == ".." }
    }

    private fun escapeJson(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun extractJsonScalar(json: String, key: String): String {
        val marker = "\"$key\""
        val keyIdx = json.indexOf(marker)
        if (keyIdx < 0) {
            return ""
        }
        val colonIdx = json.indexOf(':', keyIdx + marker.length)
        if (colonIdx < 0) {
            return ""
        }
        var idx = colonIdx + 1
        while (idx < json.length && json[idx].isWhitespace()) {
            idx++
        }
        if (idx >= json.length) {
            return ""
        }
        if (json[idx] == '"') {
            idx++
            val sb = StringBuilder()
            while (idx < json.length) {
                val c = json[idx++]
                if (c == '\\' && idx < json.length) {
                    sb.append(json[idx++])
                } else if (c == '"') {
                    return sb.toString()
                } else {
                    sb.append(c)
                }
            }
            return ""
        }
        val start = idx
        while (idx < json.length && json[idx] != ',' && json[idx] != '}' && !json[idx].isWhitespace()) {
            idx++
        }
        val token = json.substring(start, idx)
        return if (token == "null") "" else token
    }

    private external fun nativeInitContainer(
        vmId: String,
        rootfsDir: String,
        nativeLibDir: String,
        socketDir: String,
        ramLimitMb: Int
    ): Int

    private external fun nativeStartGuest(
        vmId: String,
        initPath: String,
        envVars: Array<String>
    ): Int

    private external fun nativeStopGuest(
        vmId: String,
        forceKill: Boolean
    ): Int

    private external fun nativeAttachSurface(
        vmId: String,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int
    ): Int

    private external fun nativeDetachSurface(vmId: String): Int

    private external fun nativeDispatchTouchEvent(
        vmId: String,
        action: Int,
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        eventTimeNs: Long
    ): Int

    private external fun nativeDispatchKeyEvent(
        vmId: String,
        action: Int,
        keyCode: Int,
        metaState: Int,
        eventTimeNs: Long
    ): Int

    private external fun nativeSendControlMessage(
        vmId: String,
        jsonPayload: String
    ): String

    private external fun nativeGetTrinityMetrics(vmId: String): String
}

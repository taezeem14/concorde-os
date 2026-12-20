package com.concorde.os.superuser.ipc

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.IpcEnvelope
import com.concorde.os.protocol.IpcFrameCodec
import com.concorde.os.protocol.RootVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Unix domain socket client aligned with `concorde_sud_main.cpp` on `/dev/socket/concorde_sud.sock`.
 * Gracefully falls back when running outside the container runtime.
 */
class ConcordeSudSocketClient(
    val socketPath: String = DEFAULT_SUD_SOCKET,
) {
    fun isSocketAvailable(): Boolean = runCatching { File(socketPath).exists() }.getOrDefault(false)

    /**
     * Toggles daemon-side stealth unmount state via `root.stealth_unmount` JSON-RPC frame.
     * Returns `null` when daemon socket is not present (standalone mode).
     */
    suspend fun setStealthUnmount(enabled: Boolean): Result<Boolean?> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isSocketAvailable()) return@runCatching null
                val id = "stealth-${System.currentTimeMillis()}"
                val json = """{"jsonrpc":"2.0","id":"$id","method":"root.stealth_unmount","params":{"stealth":$enabled}}"""
                LocalSocket().use { socket ->
                    socket.soTimeout = SOCKET_TIMEOUT_MS
                    socket.connect(
                        LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                    )
                    IpcFrameCodec.writeFrame(socket.outputStream, json.toByteArray(StandardCharsets.UTF_8))
                    val replyBytes = IpcFrameCodec.readFrameOrNull(socket.inputStream)
                        ?: return@runCatching false
                    val reply = String(replyBytes, StandardCharsets.UTF_8)
                    val okStatus = reply.contains("\"status\":\"ok\"") || reply.contains("\"ok\":true")
                    val matchesState = reply.contains("\"stealth\":$enabled")
                    okStatus && matchesState
                }
            }
        }

    suspend fun sendDecision(
        requestId: String,
        verdict: RootVerdict,
        rememberPolicy: Boolean = true,
        stealthUnmount: Boolean = false,
    ): Result<Boolean?> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSocketAvailable()) return@runCatching null
            val message = ConcordeControlMessage.RootGrantDecision(
                requestId = requestId,
                verdict = verdict,
                rememberPolicy = rememberPolicy,
                stealthUnmount = stealthUnmount,
            )
            LocalSocket().use { socket ->
                socket.soTimeout = SOCKET_TIMEOUT_MS
                socket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                )
                IpcFrameCodec.writeEnvelope(socket.outputStream, ConcordeJson.wrapEnvelope(message))
                val replyBytes = IpcFrameCodec.readFrameOrNull(socket.inputStream)
                    ?: return@runCatching false
                val reply = String(replyBytes, StandardCharsets.UTF_8)
                reply.contains("\"ok\":true") || reply.contains("\"status\":\"ok\"")
            }
        }
    }

    suspend fun sendMessage(message: ConcordeControlMessage): Result<IpcEnvelope?> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isSocketAvailable()) return@runCatching null
                LocalSocket().use { socket ->
                    socket.soTimeout = SOCKET_TIMEOUT_MS
                    socket.connect(
                        LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                    )
                    IpcFrameCodec.writeEnvelope(socket.outputStream, ConcordeJson.wrapEnvelope(message))
                    runCatching { IpcFrameCodec.readEnvelopeOrNull(socket.inputStream) }.getOrNull()
                }
            }
        }

    companion object {
        const val DEFAULT_SUD_SOCKET: String = "/dev/socket/concorde_sud.sock"
        private const val SOCKET_TIMEOUT_MS: Int = 1_500
    }
}

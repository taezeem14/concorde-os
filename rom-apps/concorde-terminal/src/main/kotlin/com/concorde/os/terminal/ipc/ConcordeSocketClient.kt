package com.concorde.os.terminal.ipc

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.IpcEnvelope
import com.concorde.os.protocol.IpcFrameCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

class ConcordeSocketClient(
    val socketPath: String = DEFAULT_CTRL_SOCKET,
) {
    fun isSocketAvailable(): Boolean = runCatching { File(socketPath).exists() }.getOrDefault(false)

    /**
     * Sends a lightweight `guest.ping` JSON-RPC frame matching the native bridge protocol.
     * Returns `null` when the socket is unbound (standalone mode).
     */
    suspend fun ping(): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSocketAvailable()) return@runCatching null
            val id = "ping-${System.currentTimeMillis()}"
            val json = """{"jsonrpc":"2.0","id":"$id","method":"guest.ping","params":{"source":"concorde-terminal"}}"""
            LocalSocket().use { socket ->
                socket.soTimeout = SOCKET_TIMEOUT_MS
                socket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                )
                IpcFrameCodec.writeFrame(socket.outputStream, json.toByteArray(StandardCharsets.UTF_8))
                IpcFrameCodec.readFrameOrNull(socket.inputStream)?.let { String(it, StandardCharsets.UTF_8) }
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
        const val DEFAULT_CTRL_SOCKET: String = "/dev/socket/concorde_ctrl.sock"
        private const val SOCKET_TIMEOUT_MS: Int = 1_500
    }
}

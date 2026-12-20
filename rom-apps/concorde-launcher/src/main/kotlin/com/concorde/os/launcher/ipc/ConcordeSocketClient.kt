package com.concorde.os.launcher.ipc

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.concorde.os.protocol.ConcordeControlMessage
import com.concorde.os.protocol.ConcordeJson
import com.concorde.os.protocol.IpcEnvelope
import com.concorde.os.protocol.IpcFrameCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightweight Unix domain socket client for `/dev/socket/concorde_ctrl.sock`.
 * Gracefully returns failure/null in standalone previews or emulators where the socket is unbound.
 */
class ConcordeSocketClient(
    val socketPath: String = DEFAULT_CTRL_SOCKET,
) {
    fun isSocketAvailable(): Boolean = runCatching {
        val file = File(socketPath)
        file.exists()
    }.getOrDefault(false)

    suspend fun sendMessage(message: ConcordeControlMessage): Result<IpcEnvelope?> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isSocketAvailable()) return@runCatching null
                LocalSocket().use { socket ->
                    socket.soTimeout = SOCKET_TIMEOUT_MS
                    socket.connect(
                        LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM),
                    )
                    val envelope = ConcordeJson.wrapEnvelope(message)
                    IpcFrameCodec.writeEnvelope(socket.outputStream, envelope)
                    runCatching { IpcFrameCodec.readEnvelopeOrNull(socket.inputStream) }.getOrNull()
                }
            }
        }

    companion object {
        const val DEFAULT_CTRL_SOCKET: String = "/dev/socket/concorde_ctrl.sock"
        private const val SOCKET_TIMEOUT_MS: Int = 1_500
    }
}

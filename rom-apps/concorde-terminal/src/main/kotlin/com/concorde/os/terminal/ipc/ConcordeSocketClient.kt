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

class ConcordeSocketClient(
    val socketPath: String = DEFAULT_CTRL_SOCKET,
) {
    fun isSocketAvailable(): Boolean = runCatching { File(socketPath).exists() }.getOrDefault(false)

    suspend fun ping(): Result<IpcEnvelope?> = sendMessage(
        ConcordeControlMessage.BootStateEvent(
            vmId = "guest-local",
            phase = com.concorde.os.protocol.BootPhase.RUNNING,
            progressPercent = 100,
            detail = "concorde-bridge-ping",
        ),
    )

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

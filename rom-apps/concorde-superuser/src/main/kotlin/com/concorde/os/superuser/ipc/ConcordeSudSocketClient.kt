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

/**
 * Lightweight Unix domain socket client for `/dev/socket/concorde_sud.sock`.
 * Gracefully falls back to standalone state when the daemon socket is unbound.
 */
class ConcordeSudSocketClient(
    val socketPath: String = DEFAULT_SUD_SOCKET,
) {
    fun isSocketAvailable(): Boolean = runCatching { File(socketPath).exists() }.getOrDefault(false)

    suspend fun sendDecision(
        requestId: String,
        verdict: RootVerdict,
        rememberPolicy: Boolean = true,
        stealthUnmount: Boolean = false,
    ): Result<IpcEnvelope?> = sendMessage(
        ConcordeControlMessage.RootGrantDecision(
            requestId = requestId,
            verdict = verdict,
            rememberPolicy = rememberPolicy,
            stealthUnmount = stealthUnmount,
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
        const val DEFAULT_SUD_SOCKET: String = "/dev/socket/concorde_sud.sock"
        private const val SOCKET_TIMEOUT_MS: Int = 1_500
    }
}

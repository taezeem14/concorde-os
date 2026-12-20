package com.concorde.os.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Raised when a length-prefixed IPC frame violates the `uint32_be` framing invariant
 * (zero-length, truncated stream, or payload exceeding [IpcFrameCodec.MAX_FRAME_BYTES]).
 */
class IpcFramingException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Binary length-prefixed framing codec (`uint32_be` + UTF-8 JSON payload) for `concorde_ctrl.sock`.
 *
 * Enforces a hard ceiling of [MAX_FRAME_BYTES] (`4 MiB`) per frame to prevent OOM DoS attacks
 * across the Host<->Guest boundary.
 */
object IpcFrameCodec {
    const val HEADER_BYTES: Int = 4
    const val MAX_FRAME_BYTES: Int = 4 * 1024 * 1024

    /**
     * Encodes raw UTF-8 payload bytes into a single `[uint32_be][payload]` byte array.
     */
    fun encodeFrameBytes(payloadUtf8: ByteArray): ByteArray {
        validateOutboundLength(payloadUtf8.size)
        val out = ByteArray(HEADER_BYTES + payloadUtf8.size)
        val len = payloadUtf8.size
        out[0] = ((len ushr 24) and 0xFF).toByte()
        out[1] = ((len ushr 16) and 0xFF).toByte()
        out[2] = ((len ushr 8) and 0xFF).toByte()
        out[3] = (len and 0xFF).toByte()
        System.arraycopy(payloadUtf8, 0, out, HEADER_BYTES, payloadUtf8.size)
        return out
    }

    fun encodeJsonFrame(rawJson: String): ByteArray =
        encodeFrameBytes(rawJson.toByteArray(StandardCharsets.UTF_8))

    fun encodeEnvelopeFrame(envelope: IpcEnvelope): ByteArray =
        encodeJsonFrame(ConcordeJson.encodeEnvelope(envelope))

    fun encodeMessageFrame(message: ConcordeControlMessage): ByteArray =
        encodeJsonFrame(ConcordeJson.encodeMessage(message))

    /**
     * Decodes a single length-prefixed `[uint32_be][payload]` byte array into raw UTF-8 payload bytes.
     */
    fun decodeFrameBytes(frame: ByteArray): ByteArray {
        if (frame.size < HEADER_BYTES) {
            throw IpcFramingException("Frame buffer too short (${frame.size} bytes < $HEADER_BYTES header bytes)")
        }
        val declaredLen = readUnsignedInt32Be(frame, 0)
        if (declaredLen <= 0L || declaredLen > MAX_FRAME_BYTES.toLong()) {
            throw IpcFramingException(
                "Invalid IPC frame length: $declaredLen bytes (allowed 1..$MAX_FRAME_BYTES)",
            )
        }
        val expectedTotal = HEADER_BYTES + declaredLen.toInt()
        if (frame.size < expectedTotal) {
            throw IpcFramingException(
                "Truncated IPC frame: declared $declaredLen payload bytes, available ${frame.size - HEADER_BYTES}",
            )
        }
        return frame.copyOfRange(HEADER_BYTES, expectedTotal)
    }

    fun decodeJsonFrame(frame: ByteArray): String =
        String(decodeFrameBytes(frame), StandardCharsets.UTF_8)

    fun decodeEnvelopeFrame(frame: ByteArray): IpcEnvelope =
        ConcordeJson.decodeEnvelope(decodeJsonFrame(frame))

    fun decodeMessageFrame(frame: ByteArray): ConcordeControlMessage =
        ConcordeJson.decodeMessage(decodeJsonFrame(frame))

    /**
     * Writes a length-prefixed frame directly to [output] and flushes the stream.
     */
    @Throws(IOException::class)
    fun writeFrame(output: OutputStream, payloadUtf8: ByteArray) {
        validateOutboundLength(payloadUtf8.size)
        val len = payloadUtf8.size
        val header = byteArrayOf(
            ((len ushr 24) and 0xFF).toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte(),
        )
        output.write(header)
        output.write(payloadUtf8)
        output.flush()
    }

    @Throws(IOException::class)
    fun writeEnvelope(output: OutputStream, envelope: IpcEnvelope) {
        val bytes = ConcordeJson.encodeEnvelope(envelope).toByteArray(StandardCharsets.UTF_8)
        writeFrame(output, bytes)
    }

    @Throws(IOException::class)
    fun writeMessage(output: OutputStream, message: ConcordeControlMessage) {
        val bytes = ConcordeJson.encodeMessage(message).toByteArray(StandardCharsets.UTF_8)
        writeFrame(output, bytes)
    }

    /**
     * Reads the next length-prefixed frame from [input], returning `null` strictly on clean EOF
     * before the first header byte. Throws [IpcFramingException] or [EOFException] if truncated
     * mid-frame or if the declared length violates `1..MAX_FRAME_BYTES`.
     */
    @Throws(IOException::class)
    fun readFrameOrNull(input: InputStream): ByteArray? {
        val firstByte = input.read()
        if (firstByte == -1) {
            return null
        }

        val header = ByteArray(HEADER_BYTES)
        header[0] = firstByte.toByte()
        readFullyExact(input, header, offset = 1, length = HEADER_BYTES - 1)

        val declaredLen = readUnsignedInt32Be(header, 0)
        if (declaredLen <= 0L || declaredLen > MAX_FRAME_BYTES.toLong()) {
            throw IpcFramingException(
                "Invalid IPC frame length: $declaredLen bytes (allowed 1..$MAX_FRAME_BYTES)",
            )
        }

        val payload = ByteArray(declaredLen.toInt())
        readFullyExact(input, payload, offset = 0, length = payload.size)
        return payload
    }

    @Throws(IOException::class)
    fun readFrame(input: InputStream): ByteArray =
        readFrameOrNull(input) ?: throw EOFException("Unexpected EOF while reading IPC frame header")

    @Throws(IOException::class)
    fun readEnvelopeOrNull(input: InputStream): IpcEnvelope? {
        val payload = readFrameOrNull(input) ?: return null
        return ConcordeJson.decodeEnvelope(String(payload, StandardCharsets.UTF_8))
    }

    @Throws(IOException::class)
    fun readEnvelope(input: InputStream): IpcEnvelope =
        readEnvelopeOrNull(input) ?: throw EOFException("Unexpected EOF while reading IPC envelope")

    @Throws(IOException::class)
    fun readMessageOrNull(input: InputStream): ConcordeControlMessage? {
        val payload = readFrameOrNull(input) ?: return null
        return ConcordeJson.decodeMessage(String(payload, StandardCharsets.UTF_8))
    }

    @Throws(IOException::class)
    fun readMessage(input: InputStream): ConcordeControlMessage =
        readMessageOrNull(input) ?: throw EOFException("Unexpected EOF while reading IPC message")

    /**
     * Decodes a sequence of back-to-back frames contained in [multiFrameBuffer].
     */
    fun decodeAllEnvelopes(multiFrameBuffer: ByteArray): List<IpcEnvelope> {
        val result = mutableListOf<IpcEnvelope>()
        ByteArrayInputStream(multiFrameBuffer).use { input ->
            while (true) {
                val env = readEnvelopeOrNull(input) ?: break
                result.add(env)
            }
        }
        return result
    }

    /**
     * Encodes multiple envelopes back-to-back into a single byte array.
     */
    fun encodeAllEnvelopes(envelopes: Iterable<IpcEnvelope>): ByteArray {
        val out = ByteArrayOutputStream()
        for (envelope in envelopes) {
            writeEnvelope(out, envelope)
        }
        return out.toByteArray()
    }

    private fun validateOutboundLength(sizeBytes: Int) {
        if (sizeBytes <= 0 || sizeBytes > MAX_FRAME_BYTES) {
            throw IpcFramingException(
                "Outbound IPC payload size $sizeBytes bytes outside allowed 1..$MAX_FRAME_BYTES range",
            )
        }
    }

    private fun readUnsignedInt32Be(buffer: ByteArray, offset: Int): Long {
        val b0 = buffer[offset].toLong() and 0xFFL
        val b1 = buffer[offset + 1].toLong() and 0xFFL
        val b2 = buffer[offset + 2].toLong() and 0xFFL
        val b3 = buffer[offset + 3].toLong() and 0xFFL
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    @Throws(IOException::class)
    private fun readFullyExact(input: InputStream, dest: ByteArray, offset: Int, length: Int) {
        var remaining = length
        var cursor = offset
        while (remaining > 0) {
            val count = input.read(dest, cursor, remaining)
            if (count < 0) {
                throw IpcFramingException(
                    "Truncated IPC stream: expected $length bytes, missing $remaining bytes before EOF",
                )
            }
            cursor += count
            remaining -= count
        }
    }
}

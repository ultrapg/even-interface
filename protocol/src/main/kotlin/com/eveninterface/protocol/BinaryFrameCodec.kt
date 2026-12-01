package com.eveninterface.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Binary frame types carried over WebSocket binary frames for zero-Base64-overhead streaming.
 *
 * Wire header layout (16 bytes, big-endian):
 *  - bytes 0..1: magic `0x45, 0x49` ("EI")
 *  - byte 2: version (1)
 *  - byte 3: kind (1 = AUDIO_PCM, 2 = IMAGE_DATA, 3 = FLOW_CONTROL)
 *  - byte 4: flags (codec/encoding or flags)
 *  - byte 5: channelId (1 = glasses mic, 2 = phone mic, or image containerId low byte)
 *  - bytes 6..7: seq (uint16)
 *  - bytes 8..11: streamId (uint32)
 *  - bytes 12..15: payloadLength (uint32)
 */
enum class BinaryFrameKind(val wireByte: Byte) {
    AUDIO_PCM(0x01),
    IMAGE_DATA(0x02),
    FLOW_CONTROL(0x03),
    ;

    companion object {
        fun fromWireByte(b: Byte): BinaryFrameKind? = entries.firstOrNull { it.wireByte == b }
    }
}

data class BinaryFrame(
    val kind: BinaryFrameKind,
    val flags: Byte,
    val channelId: Byte,
    val seq: Int,
    val streamId: Int,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BinaryFrame) return false
        return kind == other.kind &&
            flags == other.flags &&
            channelId == other.channelId &&
            seq == other.seq &&
            streamId == other.streamId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + flags
        result = 31 * result + channelId
        result = 31 * result + seq
        result = 31 * result + streamId
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

data class ImageBinaryPayload(
    val containerId: Int,
    val containerName: String,
    val encoding: ImageEncoding,
    val imageBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImageBinaryPayload) return false
        return containerId == other.containerId &&
            containerName == other.containerName &&
            encoding == other.encoding &&
            imageBytes.contentEquals(other.imageBytes)
    }

    override fun hashCode(): Int {
        var result = containerId
        result = 31 * result + containerName.hashCode()
        result = 31 * result + encoding.hashCode()
        result = 31 * result + imageBytes.contentHashCode()
        return result
    }
}

object BinaryFrameCodec {
    const val MAGIC_0: Byte = 0x45 // 'E'
    const val MAGIC_1: Byte = 0x49 // 'I'
    const val HEADER_SIZE = 16
    const val WIRE_VERSION: Byte = 1
    const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024 // 2 MiB safety cap

    fun encode(frame: BinaryFrame): ByteArray {
        require(frame.payload.size <= MAX_PAYLOAD_BYTES) {
            "Binary payload exceeds max size (${frame.payload.size} > $MAX_PAYLOAD_BYTES)"
        }
        val buf = ByteBuffer.allocate(HEADER_SIZE + frame.payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC_0)
        buf.put(MAGIC_1)
        buf.put(WIRE_VERSION)
        buf.put(frame.kind.wireByte)
        buf.put(frame.flags)
        buf.put(frame.channelId)
        buf.putShort((frame.seq and 0xFFFF).toShort())
        buf.putInt(frame.streamId)
        buf.putInt(frame.payload.size)
        buf.put(frame.payload)
        return buf.array()
    }

    fun decode(bytes: ByteArray): BinaryFrame {
        require(bytes.size >= HEADER_SIZE) { "Frame too short: ${bytes.size}" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val m0 = buf.get()
        val m1 = buf.get()
        require(m0 == MAGIC_0 && m1 == MAGIC_1) { "Invalid magic bytes" }
        val version = buf.get()
        require(version == WIRE_VERSION) { "Unsupported binary frame version: $version" }
        val kindByte = buf.get()
        val kind = BinaryFrameKind.fromWireByte(kindByte)
            ?: throw IllegalArgumentException("Unknown binary frame kind: $kindByte")
        val flags = buf.get()
        val channelId = buf.get()
        val seq = buf.getShort().toInt() and 0xFFFF
        val streamId = buf.getInt()
        val payloadLen = buf.getInt()
        require(payloadLen in 0..MAX_PAYLOAD_BYTES) { "Invalid payload length: $payloadLen" }
        require(bytes.size == HEADER_SIZE + payloadLen) {
            "Length mismatch: expected ${HEADER_SIZE + payloadLen}, got ${bytes.size}"
        }
        val payload = ByteArray(payloadLen)
        buf.get(payload)
        return BinaryFrame(
            kind = kind,
            flags = flags,
            channelId = channelId,
            seq = seq,
            streamId = streamId,
            payload = payload,
        )
    }

    fun encodeAudioPcm(
        pcmBytes: ByteArray,
        seq: Int,
        streamId: Int = 1,
        fromGlasses: Boolean = true,
    ): ByteArray = encode(
        BinaryFrame(
            kind = BinaryFrameKind.AUDIO_PCM,
            flags = 0x01, // 16kHz 16-bit LE mono PCM
            channelId = if (fromGlasses) 0x01 else 0x02,
            seq = seq,
            streamId = streamId,
            payload = pcmBytes,
        ),
    )

    fun encodeImageData(
        containerId: Int,
        containerName: String,
        encoding: ImageEncoding,
        imageBytes: ByteArray,
        seq: Int,
    ): ByteArray {
        val nameBytes = containerName.toByteArray(StandardCharsets.UTF_8)
        require(nameBytes.size <= 64) { "containerName UTF-8 length exceeds 64 bytes" }
        val inner = ByteBuffer.allocate(6 + nameBytes.size + imageBytes.size).order(ByteOrder.BIG_ENDIAN)
        inner.putInt(containerId)
        inner.putShort(nameBytes.size.toShort())
        inner.put(nameBytes)
        inner.put(imageBytes)
        return encode(
            BinaryFrame(
                kind = BinaryFrameKind.IMAGE_DATA,
                flags = encoding.wireCode,
                channelId = (containerId and 0xFF).toByte(),
                seq = seq,
                streamId = containerId,
                payload = inner.array(),
            ),
        )
    }

    fun decodeImageData(frame: BinaryFrame): ImageBinaryPayload {
        require(frame.kind == BinaryFrameKind.IMAGE_DATA) { "Not an IMAGE_DATA frame" }
        require(frame.payload.size >= 6) { "IMAGE_DATA payload too short" }
        val buf = ByteBuffer.wrap(frame.payload).order(ByteOrder.BIG_ENDIAN)
        val containerId = buf.getInt()
        val nameLen = buf.getShort().toInt() and 0xFFFF
        require(nameLen in 1..64 && frame.payload.size >= 6 + nameLen) { "Invalid containerName length: $nameLen" }
        val nameBytes = ByteArray(nameLen)
        buf.get(nameBytes)
        val imageBytes = ByteArray(frame.payload.size - 6 - nameLen)
        buf.get(imageBytes)
        return ImageBinaryPayload(
            containerId = containerId,
            containerName = String(nameBytes, StandardCharsets.UTF_8),
            encoding = ImageEncoding.fromWireCode(frame.flags),
            imageBytes = imageBytes,
        )
    }
}

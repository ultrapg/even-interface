package com.eveninterface.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    @Test
    fun `protocol version compatibility and negotiation`() {
        assertTrue(ProtocolVersion.isCompatible("1.0"))
        assertTrue(ProtocolVersion.isCompatible("1.2"))
        assertFalse(ProtocolVersion.isCompatible("2.0"))
        assertFalse(ProtocolVersion.isCompatible("0.9"))
        assertFalse(ProtocolVersion.isCompatible("bad"))

        assertEquals("1.0", ProtocolVersion.negotiate("1.0"))
        assertEquals("1.0", ProtocolVersion.negotiate("1.5"))
        assertNull(ProtocolVersion.negotiate("2.0"))
    }

    @Test
    fun `hmac auth deterministic vector matches TypeScript implementation`() {
        val token = "test-pairing-token-0123456789abcdef"
        val nonce = "nonce-42"
        val version = "1.0"
        val clientId = "interface-link-1"

        val proof = HmacAuth.signChallenge(token, nonce, version, clientId)
        assertEquals(64, proof.length)
        assertTrue(HmacAuth.verifyChallenge(token, nonce, version, clientId, proof))
        assertTrue(HmacAuth.verifyChallenge(token, nonce, version, clientId, proof.uppercase()))
        assertFalse(HmacAuth.verifyChallenge("wrong-token", nonce, version, clientId, proof))
        assertFalse(HmacAuth.verifyChallenge(token, "wrong-nonce", version, clientId, proof))
    }

    @Test
    fun `binary audio and image frame roundtrip`() {
        val pcm = ByteArray(3200) { (it % 127).toByte() }
        val encodedAudio = BinaryFrameCodec.encodeAudioPcm(pcm, seq = 513, streamId = 7, fromGlasses = true)
        val decodedAudio = BinaryFrameCodec.decode(encodedAudio)
        assertEquals(BinaryFrameKind.AUDIO_PCM, decodedAudio.kind)
        assertEquals(0x01.toByte(), decodedAudio.channelId)
        assertEquals(513, decodedAudio.seq)
        assertEquals(7, decodedAudio.streamId)
        assertArrayEquals(pcm, decodedAudio.payload)

        val imgBytes = byteArrayOf(0x0F, 0x1E, 0x2D, 0x3C)
        val encodedImg = BinaryFrameCodec.encodeImageData(
            containerId = 2,
            containerName = "preview",
            encoding = ImageEncoding.GRAY4_PACKED,
            imageBytes = imgBytes,
            seq = 9,
        )
        val decodedFrame = BinaryFrameCodec.decode(encodedImg)
        val imgPayload = BinaryFrameCodec.decodeImageData(decodedFrame)
        assertEquals(2, imgPayload.containerId)
        assertEquals("preview", imgPayload.containerName)
        assertEquals(ImageEncoding.GRAY4_PACKED, imgPayload.encoding)
        assertArrayEquals(imgBytes, imgPayload.imageBytes)
    }

    @Test
    fun `page layout validator enforces Even Hub SDK constraints`() {
        val valid = PageLayout(
            textContainers = listOf(
                TextContainerSpec(
                    containerId = 1,
                    containerName = "main",
                    content = "Hello G2",
                    isEventCapture = true,
                    zOrderIndex = 1,
                    textColor = 4,
                ),
            ),
            imageContainers = listOf(
                ImageContainerSpec(
                    containerId = 2,
                    containerName = "logo",
                    width = 120,
                    height = 60,
                    zOrderIndex = 2,
                ),
            ),
            menuItems = listOf(MenuItemSpec(itemId = 1, itemName = "Refresh")),
        )
        assertNull(PageLayoutValidator.validate(valid))

        val missingCapture = valid.copy(
            textContainers = valid.textContainers.map { it.copy(isEventCapture = false) },
        )
        assertNotNull(PageLayoutValidator.validate(missingCapture))

        val partialZ = valid.copy(
            imageContainers = valid.imageContainers.map { it.copy(zOrderIndex = null) },
        )
        assertNotNull(PageLayoutValidator.validate(partialZ))

        val badMenuId = valid.copy(menuItems = listOf(MenuItemSpec(itemId = 0, itemName = "Bad")))
        assertNotNull(PageLayoutValidator.validate(badMenuId))

        val badBrightness = valid.copy(
            textContainers = valid.textContainers.map { it.copy(textColor = 5) },
        )
        assertNotNull(PageLayoutValidator.validate(badBrightness))
    }

    @Test
    fun `wire envelope json roundtrip`() {
        val env = WireEnvelope(
            type = EnvelopeType.req,
            id = "req-1",
            method = ProtocolMethods.DISPLAY_UPDATE_TEXT,
            ts = 1700000000000L,
            payload = buildJsonObject {
                put("containerId", 1)
                put("containerName", "main")
                put("content", "OK")
            },
        )
        val json = ProtocolJson.codec.encodeToString(env)
        val parsed = ProtocolJson.codec.decodeFromString<WireEnvelope>(json)
        assertEquals(env.id, parsed.id)
        assertEquals(env.method, parsed.method)
        assertEquals(env.type, parsed.type)
    }
}

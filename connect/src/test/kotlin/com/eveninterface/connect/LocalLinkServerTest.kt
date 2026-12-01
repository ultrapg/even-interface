package com.eveninterface.connect

import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.protocol.BinaryFrameCodec
import com.eveninterface.protocol.BridgeCapabilities
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.EnvelopeType
import com.eveninterface.protocol.HardwareConnectType
import com.eveninterface.protocol.HardwareModel
import com.eveninterface.protocol.HmacAuth
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolMethods
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.TextContainerSpec
import com.eveninterface.protocol.WireEnvelope
import java.net.HttpURLConnection
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLinkServerTest {

    @Test
    fun `health endpoint serves CORS and Private Network headers on loopback`() {
        val manager = LinkSessionManager(initialPort = 0, tokenProvider = { "secret-token-123" })
        manager.start(0)
        try {
            val port = manager.boundPort
            val conn = URI("http://127.0.0.1:$port${ProtocolVersion.HEALTH_PATH}")
                .toURL()
                .openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            assertEquals(200, conn.responseCode)
            assertEquals("*", conn.getHeaderField("Access-Control-Allow-Origin"))
            assertEquals("true", conn.getHeaderField("Access-Control-Allow-Private-Network"))
            val body = conn.inputStream.bufferedReader().readText()
            assertTrue(body.contains("interface-connect"))
        } finally {
            manager.stop()
        }
    }

    @Test
    fun `end-to-end HMAC handshake, ping RTT, display RPC, and binary PCM + image framing`(): Unit = runBlocking {
        val token = "e2e-loopback-token-xyz"
        val manager = LinkSessionManager(initialPort = 0, tokenProvider = { token })
        manager.start(0)
        try {
            val port = manager.boundPort
            val welcomeFuture = CompletableFuture<WireEnvelope>()
            val renderReqFuture = CompletableFuture<WireEnvelope>()
            val imageBinaryFuture = CompletableFuture<ByteArray>()

            val client = HttpClient.newHttpClient()
            lateinit var wsRef: WebSocket
            wsRef = client.newWebSocketBuilder()
                .buildAsync(
                    URI("ws://127.0.0.1:$port${ProtocolVersion.LINK_PATH}"),
                    object : WebSocket.Listener {
                        private val textBuf = StringBuilder()
                        private val binBuf = java.io.ByteArrayOutputStream()

                        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                            textBuf.append(data)
                            if (last) {
                                val msg = textBuf.toString()
                                textBuf.setLength(0)
                                val env = ProtocolJson.codec.decodeFromString<WireEnvelope>(msg)
                                when {
                                    env.method == ProtocolMethods.AUTH_CHALLENGE -> {
                                        val nonce = env.payload!!.jsonObject["nonce"]!!.jsonPrimitive.content
                                        val proof = HmacAuth.signChallenge(token, nonce, ProtocolVersion.CURRENT, "link-test")
                                        val hello = WireEnvelope(
                                            type = EnvelopeType.req,
                                            id = "hello-1",
                                            method = ProtocolMethods.AUTH_HELLO,
                                            payload = buildJsonObject {
                                                put("clientId", "link-test")
                                                put("protocolVersion", ProtocolVersion.CURRENT)
                                                put("proof", proof)
                                                put(
                                                    "capabilities",
                                                    ProtocolJson.codec.encodeToJsonElement(
                                                        BridgeCapabilities.serializer(),
                                                        BridgeCapabilities(),
                                                    ),
                                                )
                                                put(
                                                    "deviceInfo",
                                                    ProtocolJson.codec.encodeToJsonElement(
                                                        DeviceInfoModel.serializer(),
                                                        DeviceInfoModel(
                                                            model = HardwareModel.G2,
                                                            serialNumber = "G2-TEST-9999",
                                                            status = com.eveninterface.protocol.DeviceStatusModel(
                                                                serialNumber = "G2-TEST-9999",
                                                                connectType = HardwareConnectType.CONNECTED,
                                                                batteryLevel = 88,
                                                            ),
                                                        ),
                                                    ),
                                                )
                                            },
                                        )
                                        webSocket.sendText(ProtocolJson.codec.encodeToString(hello), true)
                                    }
                                    env.method == ProtocolMethods.AUTH_WELCOME -> {
                                        welcomeFuture.complete(env)
                                    }
                                    env.type == EnvelopeType.ping -> {
                                        val pong = WireEnvelope(type = EnvelopeType.pong, id = env.id)
                                        webSocket.sendText(ProtocolJson.codec.encodeToString(pong), true)
                                    }
                                    env.method == ProtocolMethods.DISPLAY_RENDER_PAGE -> {
                                        renderReqFuture.complete(env)
                                        val res = WireEnvelope(type = EnvelopeType.res, id = env.id)
                                        webSocket.sendText(ProtocolJson.codec.encodeToString(res), true)
                                    }
                                }
                            }
                            webSocket.request(1)
                            return null
                        }

                        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
                            val chunk = ByteArray(data.remaining())
                            data.get(chunk)
                            binBuf.write(chunk)
                            if (last) {
                                imageBinaryFuture.complete(binBuf.toByteArray())
                                binBuf.reset()
                            }
                            webSocket.request(1)
                            return null
                        }
                    },
                )
                .get(5, TimeUnit.SECONDS)

            val welcome = welcomeFuture.get(5, TimeUnit.SECONDS)
            assertEquals(ProtocolMethods.AUTH_WELCOME, welcome.method)
            assertEquals(LinkConnectionPhase.CONNECTED, manager.telemetry.value.phase)
            assertEquals(HardwareModel.G2, manager.deviceInfo.value?.model)

            val rtt = manager.pingRttMs().getOrThrow()
            assertTrue(rtt >= 0L)

            val layout = PageLayout(
                textContainers = listOf(
                    TextContainerSpec(
                        containerId = 1,
                        containerName = "main",
                        content = "Probe OK",
                        isEventCapture = true,
                    ),
                ),
            )
            assertTrue(manager.renderPage(layout).isSuccess)
            assertEquals(ProtocolMethods.DISPLAY_RENDER_PAGE, renderReqFuture.get(5, TimeUnit.SECONDS).method)

            val sampleImg = byteArrayOf(1, 2, 3, 4, 5, 6)
            assertTrue(manager.sendImageBinary(2, "img", ImageEncoding.GRAY4_PACKED, sampleImg).isSuccess)
            val rxImgFrame = BinaryFrameCodec.decode(imageBinaryFuture.get(5, TimeUnit.SECONDS))
            val rxImgPayload = BinaryFrameCodec.decodeImageData(rxImgFrame)
            assertArrayEquals(sampleImg, rxImgPayload.imageBytes)

            val pcm = ByteArray(640) { (it % 50).toByte() }
            wsRef.sendBinary(ByteBuffer.wrap(BinaryFrameCodec.encodeAudioPcm(pcm, seq = 1)), true).get(2, TimeUnit.SECONDS)
            // Brief wait for async socket read
            Thread.sleep(150)
            assertEquals(1L, manager.telemetry.value.audioFramesRx)
            assertEquals(640L, manager.telemetry.value.audioBytesRx)

            wsRef.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS)
        } finally {
            manager.stop()
        }
    }
}

package com.eveninterface.connect

import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.connect.core.AppRegistryRepository
import com.eveninterface.connect.core.AuthorizationManager
import com.eveninterface.connect.core.CallerIdentityVerifier
import com.eveninterface.connect.core.DiagnosticStatus
import com.eveninterface.connect.core.DiagnosticTestId
import com.eveninterface.connect.core.DiagnosticsEngine
import com.eveninterface.connect.core.SessionCoordinator
import com.eveninterface.connect.core.VerifiedCallerIdentity
import com.eveninterface.protocol.BridgeCapabilities
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.DeviceStatusModel
import com.eveninterface.protocol.EnvelopeType
import com.eveninterface.protocol.HardwareConnectType
import com.eveninterface.protocol.HardwareModel
import com.eveninterface.protocol.HmacAuth
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolMethods
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.WireEnvelope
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsEngineTest {

    @Test
    fun `runAllTests evaluates real responses and exportSanitizedReport strips secrets and serials`(): Unit = runBlocking {
        val secretToken = "deadbeefcafebabe0123456789abcdef"
        val rawSerial = "G2SN123456789"
        val linkManager = LinkSessionManager(
            initialPort = 0,
            tokenProvider = { secretToken },
        )
        val repo = AppRegistryRepository(null)
        val auth = AuthorizationManager(repo, CallerIdentityVerifier { Result.success(VerifiedCallerIdentity(1, it, "c")) })
        val coordinator = SessionCoordinator(linkManager, repo, auth)
        val engine = DiagnosticsEngine(
            linkManager = linkManager,
            sessionCoordinator = coordinator,
            recentLogsProvider = { listOf("Connected SN=$rawSerial token=$secretToken") },
        )

        linkManager.start(0)
        try {
            val port = linkManager.boundPort
            val http = HttpClient.newHttpClient()

            fun connectMockPeer(): Pair<WebSocket, CompletableFuture<Unit>> {
                val ready = CompletableFuture<Unit>()
                lateinit var ws: WebSocket
                ws = http.newWebSocketBuilder().buildAsync(
                    URI("ws://127.0.0.1:$port${ProtocolVersion.LINK_PATH}"),
                    object : WebSocket.Listener {
                        private val sb = StringBuilder()
                        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                            sb.append(data)
                            if (last) {
                                val msg = sb.toString()
                                sb.setLength(0)
                                val env = ProtocolJson.codec.decodeFromString<WireEnvelope>(msg)
                                when {
                                    env.method == ProtocolMethods.AUTH_CHALLENGE -> {
                                        val nonce = env.payload!!.jsonObject["nonce"]!!.jsonPrimitive.content
                                        val proof = HmacAuth.signChallenge(secretToken, nonce, ProtocolVersion.CURRENT, "mock-sim")
                                        val hello = WireEnvelope(
                                            type = EnvelopeType.req,
                                            id = "h1",
                                            method = ProtocolMethods.AUTH_HELLO,
                                            payload = buildJsonObject {
                                                put("clientId", "mock-sim")
                                                put("protocolVersion", ProtocolVersion.CURRENT)
                                                put("proof", proof)
                                                put(
                                                    "capabilities",
                                                    ProtocolJson.codec.encodeToJsonElement(
                                                        BridgeCapabilities.serializer(),
                                                        BridgeCapabilities(simulatorMode = true, supportsImu = false),
                                                    ),
                                                )
                                            },
                                        )
                                        webSocket.sendText(ProtocolJson.codec.encodeToString(hello), true)
                                    }
                                    env.method == ProtocolMethods.AUTH_WELCOME -> ready.complete(Unit)
                                    env.type == EnvelopeType.ping -> webSocket.sendText(
                                        ProtocolJson.codec.encodeToString(WireEnvelope(type = EnvelopeType.pong, id = env.id)),
                                        true,
                                    )
                                    env.method == ProtocolMethods.DEVICE_GET_INFO -> {
                                        val dev = DeviceInfoModel(
                                            model = HardwareModel.G2,
                                            serialNumber = rawSerial,
                                            status = DeviceStatusModel(rawSerial, HardwareConnectType.CONNECTED, batteryLevel = 95),
                                        )
                                        webSocket.sendText(
                                            ProtocolJson.codec.encodeToString(
                                                WireEnvelope(
                                                    type = EnvelopeType.res,
                                                    id = env.id,
                                                    method = env.method,
                                                    payload = ProtocolJson.codec.encodeToJsonElement(DeviceInfoModel.serializer(), dev),
                                                ),
                                            ),
                                            true,
                                        )
                                    }
                                    env.method == ProtocolMethods.RECONNECT_TEST -> {
                                        webSocket.sendText(
                                            ProtocolJson.codec.encodeToString(
                                                WireEnvelope(type = EnvelopeType.res, id = env.id, method = env.method),
                                            ),
                                            true,
                                        )
                                        // Simulate controlled disconnect & reconnect
                                        Thread {
                                            Thread.sleep(100)
                                            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "reconnect test")
                                            Thread.sleep(100)
                                            connectMockPeer()
                                        }.start()
                                    }
                                    env.type == EnvelopeType.req -> {
                                        webSocket.sendText(
                                            ProtocolJson.codec.encodeToString(
                                                WireEnvelope(type = EnvelopeType.res, id = env.id, method = env.method),
                                            ),
                                            true,
                                        )
                                    }
                                }
                            }
                            webSocket.request(1)
                            return null
                        }

                        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
                            webSocket.request(1)
                            return null
                        }
                    },
                ).get(5, TimeUnit.SECONDS)
                return ws to ready
            }

            val (_, ready) = connectMockPeer()
            ready.get(5, TimeUnit.SECONDS)

            engine.runAllTests()
            val byId = engine.results.value.associateBy { it.id }

            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.CONNECTION]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.HANDSHAKE]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.RTT_LATENCY]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.DEVICE_INFO]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.TEXT_RENDER]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.DISPLAY_UPDATE]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.LIST_RENDER]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.IMAGE_RENDER]?.status)
            assertEquals(DiagnosticStatus.REQUIRES_USER_INTERACTION, byId[DiagnosticTestId.INPUT_MONITOR]?.status)
            assertEquals(DiagnosticStatus.REQUIRES_USER_INTERACTION, byId[DiagnosticTestId.MICROPHONE_STREAM]?.status)
            assertEquals(DiagnosticStatus.UNSUPPORTED, byId[DiagnosticTestId.SENSOR_IMU]?.status)
            assertEquals(DiagnosticStatus.PASS, byId[DiagnosticTestId.RECONNECT_STABILITY]?.status)

            val jsonReport = engine.exportSanitizedReportJson()
            assertFalse("Token leaked in report!", jsonReport.contains(secretToken))
            assertFalse("Raw serial leaked in report!", jsonReport.contains(rawSerial))
            assertTrue("Masked serial expected", jsonReport.contains("****6789"))
            assertTrue("Redacted token expected", jsonReport.contains("[REDACTED_TOKEN]"))
        } finally {
            linkManager.stop()
        }
    }
}

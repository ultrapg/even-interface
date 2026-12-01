package com.eveninterface.sdk

import android.content.Context
import android.content.ContextWrapper
import com.eveninterface.ipc.IInterfaceConnectService
import com.eveninterface.ipc.IInterfaceSessionCallback
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.BridgeCapabilities
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.HardwareConnectType
import com.eveninterface.protocol.HardwareModel
import com.eveninterface.protocol.InputEventModel
import com.eveninterface.protocol.InputGesture
import com.eveninterface.protocol.InputSource
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.SessionLifecycleState
import com.eveninterface.protocol.SessionStateModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceSdkTest {

    @Test
    fun `missing Interface Connect throws ConnectNotInstalledException`(): Unit = runBlocking {
        val client = InterfaceClient(
            context = fakeContext(),
            installationInspector = { ConnectDiscovery.ConnectInstallation(installed = false) },
        )
        var caught: Throwable? = null
        try {
            client.connect()
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue("Expected ConnectNotInstalledException, got $caught", caught is ConnectNotInstalledException)
    }

    @Test
    fun `incompatible Interface Connect throws ConnectIncompatibleException`(): Unit = runBlocking {
        val fakeService = FakeConnectService(
            serviceInfo = ServiceInfoPayload(
                serviceName = "Interface Connect",
                versionName = "0.0.1",
                versionCode = 1,
                ipcVersion = 999,
                protocolVersion = "2.0",
            ),
        )
        val client = InterfaceClient(fakeContext(), fakeService)
        var caught: Throwable? = null
        try {
            client.connect()
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is ConnectIncompatibleException)
    }

    @Test
    fun `full SDK lifecycle, rendering, events, mic Flow cancellation, and close`(): Unit = runBlocking {
        val fakeService = FakeConnectService()
        val client = InterfaceClient(fakeContext(), fakeService)

        val status = client.connect()
        assertTrue(status.isGlassesBridgeReady)
        assertEquals(ProtocolVersion.CURRENT, status.protocolVersion)

        val auth = client.registerApp("Demo App")
        assertEquals(AuthorizationStatus.AUTHORIZED, auth.status)

        val permAuth = client.requestPermissions(setOf(InterfacePermission.DISPLAY, InterfacePermission.MICROPHONE))
        assertTrue(permAuth.grantedPermissions.contains(InterfacePermission.MICROPHONE))

        val session = client.openSession()
        session.renderText("Hello SDK", title = "Demo")
        assertEquals(1, fakeService.renderedPages)

        session.updateText(2, "body", "Updated")
        assertEquals(1, fakeService.updatedTexts)

        session.renderImage(3, "img", byteArrayOf(1, 2, 3))
        assertEquals(1, fakeService.renderedImages)

        // Dispatch an input event from service -> SDK
        fakeService.lastCallback?.onInputEvent(
            session.sessionId,
            ProtocolJson.codec.encodeToString(
                InputEventModel(source = InputSource.RING_R1, gesture = InputGesture.CLICK),
            ),
        )

        // Start mic, collect 2 frames, and verify Flow cancellation calls stopMicrophone()
        val frames = mutableListOf<AudioPcmFrame>()
        val collectJob = launch {
            session.startMicrophone().take(2).toList(frames)
        }
        var tries = 0
        while (!fakeService.micStarted && tries++ < 100) delay(10)
        assertTrue(fakeService.micStarted)
        delay(30)

        fakeService.lastCallback?.onAudioFrame(session.sessionId, byteArrayOf(10, 0, 20, 0), 16000, 1, 1, 100L)
        fakeService.lastCallback?.onAudioFrame(session.sessionId, byteArrayOf(30, 0, 40, 0), 16000, 1, 2, 200L)
        kotlinx.coroutines.withTimeout(3000) { collectJob.join() }

        assertEquals(2, frames.size)
        var stopTries = 0
        while (!fakeService.micStopped && stopTries++ < 100) delay(10)
        assertTrue(fakeService.micStopped)

        session.close()
        assertTrue(fakeService.closedSessions.contains(session.sessionId))
        client.disconnect()
    }

    @Test
    fun `error mapping turns PERMISSION_DENIED into PermissionDeniedException`(): Unit = runBlocking {
        val fakeService = FakeConnectService(failRenderWith = ProtocolErrorCode.PERMISSION_DENIED)
        val client = InterfaceClient(fakeContext(), fakeService)
        client.connect()
        client.registerApp("Demo")
        val session = client.openSession()

        var caught: Throwable? = null
        try {
            session.renderText("Should fail")
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is PermissionDeniedException)
    }

    private fun fakeContext(): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = "com.example.demo"
    }

    private class FakeConnectService(
        private val serviceInfo: ServiceInfoPayload = ServiceInfoPayload(
            serviceName = "Interface Connect",
            versionName = "0.1.0",
            versionCode = 1,
            ipcVersion = ProtocolVersion.IPC_VERSION,
            protocolVersion = ProtocolVersion.CURRENT,
        ),
        private val failRenderWith: ProtocolErrorCode? = null,
    ) : IInterfaceConnectService.Stub() {
        var lastCallback: IInterfaceSessionCallback? = null
        var renderedPages = 0
        var updatedTexts = 0
        var renderedImages = 0
        var micStarted = false
        var micStopped = false
        val closedSessions = mutableListOf<String>()

        private fun ok(json: String? = null): String =
            ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = true, payloadJson = json))

        private fun err(code: ProtocolErrorCode, msg: String): String =
            ProtocolJson.codec.encodeToString(
                IpcResultEnvelope(ok = false, error = ProtocolError(code, msg)),
            )

        override fun getServiceInfo(): String = ok(ProtocolJson.codec.encodeToString(serviceInfo))

        override fun getConnectionState(): String = ok(
            ProtocolJson.codec.encodeToString(
                InterfaceClient.LinkPhaseUpdate(
                    phase = LinkConnectionPhase.CONNECTED,
                    protocolVersion = ProtocolVersion.CURRENT,
                ),
            ),
        )

        override fun getCapabilities(): String = ok(ProtocolJson.codec.encodeToString(BridgeCapabilities()))

        override fun registerApp(metadataJson: String, callback: IInterfaceSessionCallback): String {
            lastCallback = callback
            return ok(
                ProtocolJson.codec.encodeToString(
                    AuthorizationState(
                        packageName = "com.example.demo",
                        status = AuthorizationStatus.AUTHORIZED,
                        grantedPermissions = PermissionScope.entries.toSet(),
                    ),
                ),
            )
        }

        override fun requestPermissions(packageName: String, permissions: Array<out String>): String =
            ok(
                ProtocolJson.codec.encodeToString(
                    AuthorizationState(
                        packageName = packageName,
                        status = AuthorizationStatus.AUTHORIZED,
                        grantedPermissions = permissions.map { PermissionScope.valueOf(it) }.toSet(),
                    ),
                ),
            )

        override fun getAuthorizationState(packageName: String): String =
            ok(
                ProtocolJson.codec.encodeToString(
                    AuthorizationState(packageName = packageName, status = AuthorizationStatus.AUTHORIZED),
                ),
            )

        override fun openSession(packageName: String, callback: IInterfaceSessionCallback): String {
            lastCallback = callback
            return ok(
                ProtocolJson.codec.encodeToString(
                    SessionStateModel(
                        sessionId = "sess-1",
                        packageName = packageName,
                        displayName = "Demo",
                        state = SessionLifecycleState.ACTIVE,
                        ownsDisplay = true,
                    ),
                ),
            )
        }

        override fun closeSession(sessionId: String): String {
            closedSessions.add(sessionId)
            return ok()
        }

        override fun renderPage(sessionId: String, pageLayoutJson: String): String {
            failRenderWith?.let { return err(it, "Denied by policy") }
            renderedPages++
            return ok()
        }

        override fun updateText(sessionId: String, textUpgradeJson: String): String {
            updatedTexts++
            return ok()
        }

        override fun renderImage(
            sessionId: String,
            containerId: Int,
            containerName: String,
            encodingCode: Int,
            imageBytes: ByteArray,
        ): String {
            renderedImages++
            return ok()
        }

        override fun startMicrophone(sessionId: String): String {
            micStarted = true
            return ok()
        }

        override fun stopMicrophone(sessionId: String): String {
            micStopped = true
            return ok()
        }

        override fun setImuEnabled(sessionId: String, enabled: Boolean, paceMs: Int): String = ok()

        override fun getDeviceInfo(sessionId: String): String = ok(
            ProtocolJson.codec.encodeToString(
                DeviceInfoModel(
                    model = HardwareModel.G2,
                    serialNumber = "G2-SIM",
                    status = com.eveninterface.protocol.DeviceStatusModel(
                        serialNumber = "G2-SIM",
                        connectType = HardwareConnectType.CONNECTED,
                        batteryLevel = 92,
                    ),
                ),
            ),
        )
    }
}

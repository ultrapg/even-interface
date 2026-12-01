package com.eveninterface.connect

import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.connect.core.AppRegistryRepository
import com.eveninterface.connect.core.AuthorizationManager
import com.eveninterface.connect.core.CallerIdentityVerifier
import com.eveninterface.connect.core.SessionCoordinator
import com.eveninterface.connect.core.VerifiedCallerIdentity
import com.eveninterface.ipc.IInterfaceSessionCallback
import com.eveninterface.protocol.AppMetadataModel
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.InputEventModel
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.TextContainerSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorizationAndSessionTest {

    @Test
    fun `spoofed caller identity is rejected`() {
        val repo = AppRegistryRepository(null)
        val verifier = CallerIdentityVerifier { claimed ->
            if (claimed == "com.evil.spoof") {
                Result.failure(SecurityException("Caller UID does not own com.evil.spoof"))
            } else {
                Result.success(VerifiedCallerIdentity(10001, claimed, "deadbeef"))
            }
        }
        val auth = AuthorizationManager(repo, verifier)
        val res = auth.registerApp(AppMetadataModel("com.evil.spoof", "Spoof", "0.1.0"))
        assertTrue(res.isFailure)
    }

    @Test
    fun `signing certificate change revokes authorization and clears granted permissions`() {
        var currentCert = "cert-sha256-v1"
        val repo = AppRegistryRepository(null)
        val auth = AuthorizationManager(
            repo,
            CallerIdentityVerifier { pkg -> Result.success(VerifiedCallerIdentity(10002, pkg, currentCert)) },
        )

        val reg = auth.registerApp(AppMetadataModel("com.example.app", "App", "0.1.0")).getOrThrow()
        assertEquals(AuthorizationStatus.PENDING, reg.status)
        auth.requestPermissions("com.example.app", setOf(PermissionScope.DISPLAY, PermissionScope.MICROPHONE))
        auth.approveApp("com.example.app", grantPendingPermissions = true)
        assertTrue(auth.hasPermission("com.example.app", PermissionScope.MICROPHONE))

        // Re-register with a different signing certificate -> must reset to PENDING and clear permissions
        currentCert = "cert-sha256-tampered"
        val afterTamper = auth.registerApp(AppMetadataModel("com.example.app", "App", "0.1.0")).getOrThrow()
        assertEquals(AuthorizationStatus.PENDING, afterTamper.status)
        assertTrue(afterTamper.grantedPermissions.isEmpty())
    }

    @Test
    fun `session isolation blocks unapproved apps, background rendering, and cross-app hijacking`(): Unit = runBlocking {
        val repo = AppRegistryRepository(null)
        val link = LinkSessionManager(initialPort = 0, tokenProvider = { "tok" })
        lateinit var coordinator: SessionCoordinator
        val auth = AuthorizationManager(
            repo,
            CallerIdentityVerifier { pkg -> Result.success(VerifiedCallerIdentity(10010, pkg, "cert-$pkg")) },
            onAuthorizationChanged = { pkg, state -> coordinator.notifyAuthorizationChanged(pkg, state) },
        )
        coordinator = SessionCoordinator(link, repo, auth)

        val cbA = RecordingCallback()
        val cbB = RecordingCallback()

        auth.registerApp(AppMetadataModel("com.app.a", "App A", "0.1.0"))
        auth.requestPermissions("com.app.a", setOf(PermissionScope.DISPLAY, PermissionScope.INPUT))

        // Unapproved App A cannot open session
        assertTrue(coordinator.openSession("com.app.a", cbA).isFailure)

        // Approve App A -> opens session and owns display
        auth.approveApp("com.app.a", grantPendingPermissions = true)
        val sessA = coordinator.openSession("com.app.a", cbA).getOrThrow()
        assertTrue(sessA.ownsDisplay)

        // Approve App B -> opens session and takes display ownership; App A moves to BACKGROUNDED
        auth.registerApp(AppMetadataModel("com.app.b", "App B", "0.1.0"))
        auth.requestPermissions("com.app.b", setOf(PermissionScope.DISPLAY))
        auth.approveApp("com.app.b", grantPendingPermissions = true)
        val sessB = coordinator.openSession("com.app.b", cbB).getOrThrow()
        assertTrue(sessB.ownsDisplay)

        // Cross-app hijack attempt: App B tries to render using App A's sessionId -> PERMISSION_DENIED
        val layout = PageLayout(
            textContainers = listOf(TextContainerSpec(1, "main", content = "Hi", isEventCapture = true)),
        )
        val hijackErr = coordinator.renderPage(sessA.sessionId, "com.app.b", layout)
        assertNotNull(hijackErr)
        assertEquals(ProtocolErrorCode.PERMISSION_DENIED, hijackErr!!.code)

        // Backgrounded App A tries to render -> DISPLAY_NOT_OWNED
        val bgErr = coordinator.renderPage(sessA.sessionId, "com.app.a", layout)
        assertNotNull(bgErr)
        assertEquals(ProtocolErrorCode.DISPLAY_NOT_OWNED, bgErr!!.code)

        // App B lacks MICROPHONE permission -> PERMISSION_DENIED
        val micErr = coordinator.startMicrophone(sessB.sessionId, "com.app.b")
        assertNotNull(micErr)
        assertEquals(ProtocolErrorCode.PERMISSION_DENIED, micErr!!.code)

        // Revoking App B closes its session
        auth.revokeApp("com.app.b")
        assertTrue(coordinator.activeSessions.value.none { it.sessionId == sessB.sessionId })
    }

    private class RecordingCallback : IInterfaceSessionCallback.Stub() {
        val inputs = mutableListOf<InputEventModel>()
        override fun onConnectionStateChanged(stateJson: String) {}
        override fun onAuthorizationChanged(authJson: String) {}
        override fun onSessionStateChanged(sessionId: String, stateJson: String) {}
        override fun onInputEvent(sessionId: String, eventJson: String) {}
        override fun onSensorEvent(sessionId: String, sensorJson: String) {}
        override fun onLifecycleEvent(sessionId: String, lifecycleJson: String) {}
        override fun onDeviceStatusChanged(statusJson: String) {}
        override fun onAudioFrame(sessionId: String, pcmBytes: ByteArray, sampleRate: Int, channels: Int, seq: Int, timestampMs: Long) {}
        override fun onError(sessionId: String, errorJson: String) {}
    }
}

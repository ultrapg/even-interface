package com.eveninterface.connect

import android.app.Application
import android.content.Context
import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.connect.bridge.PairingTokenStore
import com.eveninterface.connect.core.AndroidCallerIdentityVerifier
import com.eveninterface.connect.core.AppRegistryRepository
import com.eveninterface.connect.core.AuthorizationManager
import com.eveninterface.connect.core.DiagnosticsEngine
import com.eveninterface.connect.core.SessionCoordinator
import com.eveninterface.connect.service.InterfaceBinderImpl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared singleton runtime for Interface Connect (bridge server, authorization, sessions, diagnostics).
 */
class ConnectRuntime(context: Context) {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    val tokenStore = PairingTokenStore(context)
    val appRegistry = AppRegistryRepository(context)

    val linkManager = LinkSessionManager(
        initialPort = tokenStore.getPort(),
        tokenProvider = { tokenStore.getToken() },
        onLog = ::appendLog,
    )

    lateinit var sessionCoordinator: SessionCoordinator
        private set

    val authManager = AuthorizationManager(
        repository = appRegistry,
        identityVerifier = AndroidCallerIdentityVerifier(context),
        onAuthorizationChanged = { pkg, state ->
            if (::sessionCoordinator.isInitialized) {
                sessionCoordinator.notifyAuthorizationChanged(pkg, state)
            }
        },
    )

    init {
        sessionCoordinator = SessionCoordinator(
            linkManager = linkManager,
            appRegistry = appRegistry,
            authManager = authManager,
            onMicStateChanged = { owner ->
                appendLog(if (owner != null) "Glasses microphone activated by $owner" else "Glasses microphone stopped")
            },
        )
    }

    val diagnosticsEngine = DiagnosticsEngine(
        linkManager = linkManager,
        sessionCoordinator = sessionCoordinator,
        appVersion = BuildConfig.VERSION_NAME,
        recentLogsProvider = { _logs.value },
    )

    val binder = InterfaceBinderImpl(
        linkManager = linkManager,
        authManager = authManager,
        sessionCoordinator = sessionCoordinator,
    )

    fun startBridge() {
        linkManager.start(tokenStore.getPort())
    }

    fun stopBridge() {
        linkManager.stop()
    }

    fun rotatePairingToken(): String {
        val next = tokenStore.rotateToken()
        linkManager.onTokenRotated()
        appendLog("Rotated local pairing token (${tokenStore.tokenFingerprint()})")
        return next
    }

    fun updatePort(port: Int) {
        tokenStore.setPort(port)
        if (linkManager.isConnected || linkManager.telemetry.value.phase != com.eveninterface.protocol.LinkConnectionPhase.STOPPED) {
            linkManager.stop()
            linkManager.start(tokenStore.getPort())
        }
        appendLog("Updated local bridge port to ${tokenStore.getPort()}")
    }

    suspend fun emergencyStopMic() {
        diagnosticsEngine.stopExplicitMicrophoneTest()
        sessionCoordinator.emergencyStopMicrophone()
    }

    private fun appendLog(msg: String) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _logs.value = (listOf("[$fmt] $msg") + _logs.value).take(80)
    }
}

class InterfaceConnectApp : Application() {
    lateinit var runtime: ConnectRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = ConnectRuntime(this)
    }
}

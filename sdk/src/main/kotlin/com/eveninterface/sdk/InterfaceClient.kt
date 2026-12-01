package com.eveninterface.sdk

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import com.eveninterface.ipc.IInterfaceConnectService
import com.eveninterface.ipc.IInterfaceSessionCallback
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.SessionStateModel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString

/**
 * Primary entry point for third-party Android applications integrating Even Realities G2/R1
 * capabilities via Interface Connect.
 */
class InterfaceClient(
    private val context: Context,
    private val serviceBinderOverride: IInterfaceConnectService? = null,
    private val installationInspector: (Context) -> ConnectDiscovery.ConnectInstallation =
        ConnectDiscovery::inspectInstallation,
) {
    private val appContext = context.applicationContext ?: context
    private val sessions = ConcurrentHashMap<String, InterfaceSession>()

    @Volatile
    private var service: IInterfaceConnectService? = serviceBinderOverride

    @Volatile
    private var bound = false

    @Volatile
    private var connectDeferred: CompletableDeferred<IInterfaceConnectService>? = null

    private val _connectionState = MutableStateFlow(ConnectionStatus())
    val connectionState: StateFlow<ConnectionStatus> = _connectionState.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    val deviceInfo: StateFlow<DeviceInfo?> = _deviceInfo.asStateFlow()

    private val _capabilities = MutableStateFlow<DeviceCapabilities?>(null)
    val capabilities: StateFlow<DeviceCapabilities?> = _capabilities.asStateFlow()

    private val _authorizationState = MutableStateFlow<AuthorizationState?>(null)
    val authorizationState: StateFlow<AuthorizationState?> = _authorizationState.asStateFlow()

    private val callback = object : IInterfaceSessionCallback.Stub() {
        override fun onConnectionStateChanged(stateJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<LinkPhaseUpdate>(stateJson) }
                .onSuccess { upd ->
                    _connectionState.value = _connectionState.value.copy(
                        linkPhase = upd.phase,
                        protocolVersion = upd.protocolVersion,
                        lastError = upd.lastError,
                    )
                }
        }

        override fun onAuthorizationChanged(authJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<AuthorizationState>(authJson) }
                .onSuccess { _authorizationState.value = it }
        }

        override fun onSessionStateChanged(sessionId: String, stateJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<SessionStateModel>(stateJson) }
                .onSuccess { sessions[sessionId]?.dispatchState(it) }
        }

        override fun onInputEvent(sessionId: String, eventJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<InputEvent>(eventJson) }
                .onSuccess { sessions[sessionId]?.dispatchInput(it) }
        }

        override fun onSensorEvent(sessionId: String, sensorJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<ImuSample>(sensorJson) }
                .onSuccess { sessions[sessionId]?.dispatchSensor(it) }
        }

        override fun onLifecycleEvent(sessionId: String, lifecycleJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<SessionLifecycleEvent>(lifecycleJson) }
                .onSuccess { sessions[sessionId]?.dispatchLifecycle(it) }
        }

        override fun onDeviceStatusChanged(statusJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<DeviceStatus>(statusJson) }
                .onSuccess { status ->
                    val current = _deviceInfo.value ?: DeviceInfo()
                    _deviceInfo.value = current.copy(
                        serialNumber = status.serialNumber.ifBlank { current.serialNumber },
                        status = status,
                    )
                }
        }

        override fun onAudioFrame(
            sessionId: String,
            pcmBytes: ByteArray,
            sampleRate: Int,
            channels: Int,
            seq: Int,
            timestampMs: Long,
        ) {
            sessions[sessionId]?.dispatchAudio(
                AudioPcmFrame(
                    pcmBytes = pcmBytes,
                    sampleRate = sampleRate,
                    channels = channels,
                    seq = seq,
                    timestampMs = timestampMs,
                ),
            )
        }

        override fun onError(sessionId: String, errorJson: String) {
            runCatching { ProtocolJson.codec.decodeFromString<ProtocolError>(errorJson) }
                .onSuccess { err ->
                    sessions[sessionId]?.dispatchError(RemoteProtocolException.toException(err))
                }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = IInterfaceConnectService.Stub.asInterface(binder)
            service = svc
            bound = true
            connectDeferred?.complete(svc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            _connectionState.value = _connectionState.value.copy(
                bindingState = ServiceBindingState.DISCONNECTED,
                linkPhase = LinkConnectionPhase.STOPPED,
                lastError = "Interface Connect service disconnected",
            )
        }

        override fun onBindingDied(name: ComponentName?) {
            service = null
            bound = false
            _connectionState.value = _connectionState.value.copy(
                bindingState = ServiceBindingState.DISCONNECTED,
                lastError = "Interface Connect binding died",
            )
        }

        override fun onNullBinding(name: ComponentName?) {
            service = null
            bound = false
            connectDeferred?.completeExceptionally(DisconnectedException("Interface Connect returned null binding"))
        }
    }

    /**
     * Binds to Interface Connect, verifies IPC & protocol compatibility, and fetches initial
     * connection state and hardware capabilities.
     */
    suspend fun connect(timeoutMs: Long = 5000L): ConnectionStatus = withContext(Dispatchers.IO) {
        val svc = serviceBinderOverride ?: bindToConnectService(timeoutMs)
        val infoRaw = runCatching { svc.serviceInfo }.getOrElse {
            throw DisconnectedException("Failed to query Interface Connect service info", it)
        }
        val infoEnv = ProtocolJson.codec.decodeFromString<IpcResultEnvelope>(infoRaw)
        if (!infoEnv.ok || infoEnv.payloadJson == null) {
            throw RemoteProtocolException.toException(
                infoEnv.error ?: ProtocolError(ProtocolErrorCode.INTERNAL_ERROR, "Missing service info"),
            )
        }
        val info = ProtocolJson.codec.decodeFromString<ServiceInfoPayload>(infoEnv.payloadJson)
        if (info.ipcVersion != ProtocolVersion.IPC_VERSION || !ProtocolVersion.isCompatible(info.protocolVersion)) {
            _connectionState.value = ConnectionStatus(
                bindingState = ServiceBindingState.INCOMPATIBLE,
                connectVersionName = info.versionName,
                protocolVersion = info.protocolVersion,
                lastError = "Incompatible Interface Connect v${info.versionName} (IPC ${info.ipcVersion})",
            )
            throw ConnectIncompatibleException(info.versionName, ProtocolVersion.IPC_VERSION)
        }

        val stateRaw = svc.connectionState
        val stateEnv = ProtocolJson.codec.decodeFromString<IpcResultEnvelope>(stateRaw)
        val linkPhaseUpdate = stateEnv.payloadJson?.let {
            runCatching { ProtocolJson.codec.decodeFromString<LinkPhaseUpdate>(it) }.getOrNull()
        }

        val capRaw = svc.capabilities
        val capEnv = ProtocolJson.codec.decodeFromString<IpcResultEnvelope>(capRaw)
        if (capEnv.ok && capEnv.payloadJson != null) {
            _capabilities.value = runCatching {
                ProtocolJson.codec.decodeFromString<DeviceCapabilities>(capEnv.payloadJson)
            }.getOrNull()
        }

        val status = ConnectionStatus(
            bindingState = ServiceBindingState.CONNECTED,
            linkPhase = linkPhaseUpdate?.phase ?: LinkConnectionPhase.STOPPED,
            protocolVersion = info.protocolVersion,
            connectVersionName = info.versionName,
            lastError = linkPhaseUpdate?.lastError,
        )
        _connectionState.value = status
        status
    }

    fun disconnect() {
        sessions.values.toList().forEach { runCatching { it.close() } }
        sessions.clear()
        if (bound && serviceBinderOverride == null) {
            runCatching { appContext.unbindService(serviceConnection) }
        }
        bound = false
        service = serviceBinderOverride
        _connectionState.value = ConnectionStatus(bindingState = ServiceBindingState.DISCONNECTED)
    }

    suspend fun registerApp(
        displayName: String,
        appVersion: String = "0.1.0",
    ): AuthorizationState = withContext(Dispatchers.IO) {
        val svc = requireService()
        val metadata = AppMetadata(
            packageName = appContext.packageName,
            displayName = displayName,
            sdkVersion = InterfaceSdkInfo.SDK_VERSION,
            appVersion = appVersion,
        )
        val payload = unwrapIpc<AuthorizationState>(svc.registerApp(ProtocolJson.codec.encodeToString(metadata), callback))
        _authorizationState.value = payload
        payload
    }

    suspend fun requestPermissions(permissions: Set<InterfacePermission>): AuthorizationState =
        withContext(Dispatchers.IO) {
            val svc = requireService()
            val names = permissions.map { it.name }.toTypedArray()
            val payload = unwrapIpc<AuthorizationState>(svc.requestPermissions(appContext.packageName, names))
            _authorizationState.value = payload
            payload
        }

    suspend fun getAuthorizationState(): AuthorizationState = withContext(Dispatchers.IO) {
        val svc = requireService()
        val payload = unwrapIpc<AuthorizationState>(svc.getAuthorizationState(appContext.packageName))
        _authorizationState.value = payload
        payload
    }

    suspend fun openSession(): InterfaceSession = withContext(Dispatchers.IO) {
        val svc = requireService()
        val state = unwrapIpc<SessionStateModel>(svc.openSession(appContext.packageName, callback))
        val session = InterfaceSession(
            sessionId = state.sessionId,
            initialState = state,
            serviceProvider = { service },
            onClosed = { id -> sessions.remove(id) },
        )
        sessions[state.sessionId] = session
        session
    }

    private suspend fun bindToConnectService(timeoutMs: Long): IInterfaceConnectService {
        service?.let { return it }
        val install = installationInspector(appContext)
        if (!install.installed || install.serviceComponent == null) {
            _connectionState.value = ConnectionStatus(
                bindingState = ServiceBindingState.CONNECT_NOT_INSTALLED,
                lastError = "Interface Connect is not installed",
            )
            throw ConnectNotInstalledException()
        }

        _connectionState.value = _connectionState.value.copy(bindingState = ServiceBindingState.BINDING)
        val deferred = CompletableDeferred<IInterfaceConnectService>()
        connectDeferred = deferred
        val ok = appContext.bindService(
            ConnectDiscovery.serviceIntent(),
            serviceConnection,
            Context.BIND_AUTO_CREATE,
        )
        if (!ok) {
            _connectionState.value = ConnectionStatus(
                bindingState = ServiceBindingState.DISCONNECTED,
                lastError = "bindService returned false",
            )
            throw DisconnectedException("Unable to bind to Interface Connect")
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (e: Exception) {
            _connectionState.value = ConnectionStatus(
                bindingState = ServiceBindingState.DISCONNECTED,
                lastError = e.message,
            )
            throw DisconnectedException("Timed out binding to Interface Connect", e)
        }
    }

    private fun requireService(): IInterfaceConnectService =
        service ?: throw DisconnectedException()

    private inline fun <reified T> unwrapIpc(raw: String): T {
        val env = ProtocolJson.codec.decodeFromString<IpcResultEnvelope>(raw)
        if (!env.ok || env.payloadJson == null) {
            throw RemoteProtocolException.toException(
                env.error ?: ProtocolError(ProtocolErrorCode.INTERNAL_ERROR, "Malformed IPC response"),
            )
        }
        return ProtocolJson.codec.decodeFromString(env.payloadJson)
    }

    @kotlinx.serialization.Serializable
    data class LinkPhaseUpdate(
        val phase: LinkConnectionPhase,
        val protocolVersion: String? = null,
        val lastError: String? = null,
    )
}

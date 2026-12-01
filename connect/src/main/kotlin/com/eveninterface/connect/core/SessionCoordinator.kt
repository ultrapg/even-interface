package com.eveninterface.connect.core

import android.os.IBinder
import com.eveninterface.connect.bridge.AudioPcmPacket
import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.ipc.IInterfaceSessionCallback
import com.eveninterface.protocol.AuthorizationStateModel
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.LauncherAppItem
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.PageLayoutValidator
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.SessionLifecycleState
import com.eveninterface.protocol.SessionStateModel
import com.eveninterface.protocol.TextUpgradeSpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

data class ManagedSession(
    val sessionId: String,
    val packageName: String,
    val displayName: String,
    val callback: IInterfaceSessionCallback,
    val state: SessionLifecycleState = SessionLifecycleState.ACTIVE,
    val ownsDisplay: Boolean = false,
    val ownsMicrophone: Boolean = false,
    val imuEnabled: Boolean = false,
    val deathRecipient: IBinder.DeathRecipient? = null,
) {
    fun toModel() = SessionStateModel(
        sessionId = sessionId,
        packageName = packageName,
        displayName = displayName,
        state = state,
        ownsDisplay = ownsDisplay,
        ownsMicrophone = ownsMicrophone,
        imuEnabled = imuEnabled,
    )
}

/**
 * Coordinates active application sessions, exclusive display and microphone ownership,
 * cross-app data isolation, automatic cleanup on Binder death, and glasses launcher switching.
 */
class SessionCoordinator(
    private val linkManager: LinkSessionManager,
    private val appRegistry: AppRegistryRepository,
    private val authManager: AuthorizationManager,
    private val onMicStateChanged: (activeAppName: String?) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val sessions = ConcurrentHashMap<String, ManagedSession>()
    private val appCallbacks = ConcurrentHashMap<String, IInterfaceSessionCallback>()

    @Volatile
    private var displayOwnerSessionId: String? = null

    @Volatile
    private var micOwnerSessionId: String? = null

    @Volatile
    private var diagnosticsMicActive: Boolean = false

    private val _activeSessions = MutableStateFlow<List<SessionStateModel>>(emptyList())
    val activeSessions: StateFlow<List<SessionStateModel>> = _activeSessions.asStateFlow()

    private val _micOwnerName = MutableStateFlow<String?>(null)
    val micOwnerName: StateFlow<String?> = _micOwnerName.asStateFlow()

    init {
        observeLinkStreams()
    }

    private fun observeLinkStreams() {
        scope.launch {
            linkManager.telemetry.collect { tel ->
                val json = ProtocolJson.codec.encodeToString(
                    com.eveninterface.sdk.InterfaceClient.LinkPhaseUpdate(
                        phase = tel.phase,
                        protocolVersion = tel.protocolVersion,
                        lastError = tel.lastError,
                    ),
                )
                broadcastCallback { it.onConnectionStateChanged(json) }
                if (tel.phase == LinkConnectionPhase.CONNECTED) {
                    syncLauncherToGlasses()
                } else if (tel.phase == LinkConnectionPhase.RECONNECTING || tel.phase == LinkConnectionPhase.STOPPED) {
                    clearMicOwnershipLocally()
                }
            }
        }

        scope.launch {
            linkManager.inputEvents.collect { ev ->
                val owner = getDisplayOwnerSession() ?: return@collect
                if (authManager.hasPermission(owner.packageName, PermissionScope.INPUT)) {
                    val json = ProtocolJson.codec.encodeToString(ev)
                    runCatching { owner.callback.onInputEvent(owner.sessionId, json) }
                }
            }
        }

        scope.launch {
            linkManager.imuEvents.collect { sample ->
                val owner = getDisplayOwnerSession() ?: return@collect
                if (owner.imuEnabled && authManager.hasPermission(owner.packageName, PermissionScope.SENSORS)) {
                    val json = ProtocolJson.codec.encodeToString(sample)
                    runCatching { owner.callback.onSensorEvent(owner.sessionId, json) }
                }
            }
        }

        scope.launch {
            linkManager.lifecycleEvents.collect { lc ->
                val owner = getDisplayOwnerSession() ?: return@collect
                val json = ProtocolJson.codec.encodeToString(lc)
                runCatching { owner.callback.onLifecycleEvent(owner.sessionId, json) }
            }
        }

        scope.launch {
            linkManager.deviceInfo.collect { info ->
                val status = info?.status ?: return@collect
                val json = ProtocolJson.codec.encodeToString(status)
                sessions.values.forEach { sess ->
                    if (authManager.hasPermission(sess.packageName, PermissionScope.DEVICE_INFO)) {
                        runCatching { sess.callback.onDeviceStatusChanged(json) }
                    }
                }
            }
        }

        scope.launch {
            linkManager.audioFrames.collect { pkt ->
                dispatchAudioPacket(pkt)
            }
        }

        scope.launch {
            linkManager.sessionSelectEvents.collect { sel ->
                activateAppByPackage(sel.packageName)
            }
        }

        scope.launch {
            linkManager.returnLauncherEvents.collect {
                returnToLauncher()
            }
        }
    }

    fun registerAppCallback(packageName: String, callback: IInterfaceSessionCallback) {
        appCallbacks[packageName] = callback
    }

    fun notifyAuthorizationChanged(packageName: String, state: AuthorizationStateModel) {
        val json = ProtocolJson.codec.encodeToString(state)
        appCallbacks[packageName]?.let { cb ->
            runCatching { cb.onAuthorizationChanged(json) }
        }
        if (state.status == AuthorizationStatus.DENIED || state.status == AuthorizationStatus.REVOKED) {
            sessions.values.filter { it.packageName == packageName }.forEach { sess ->
                closeSessionInternal(sess.sessionId)
            }
        }
        scope.launch { syncLauncherToGlasses() }
    }

    fun openSession(
        packageName: String,
        callback: IInterfaceSessionCallback,
    ): Result<SessionStateModel> {
        val authErr = authManager.checkSessionOpeningAllowed(packageName)
        if (authErr != null) {
            return Result.failure(SessionFailureException(authErr))
        }
        val record = appRegistry.get(packageName)
            ?: return Result.failure(
                SessionFailureException(ProtocolError(ProtocolErrorCode.NOT_AUTHORIZED, "App not registered")),
            )

        val sessionId = UUID.randomUUID().toString()
        val deathRecipient = IBinder.DeathRecipient {
            closeSessionInternal(sessionId)
        }
        runCatching { callback.asBinder()?.linkToDeath(deathRecipient, 0) }

        val shouldOwnDisplay = synchronized(lock) {
            // Demote previous display owner to BACKGROUNDED
            val prevId = displayOwnerSessionId
            if (prevId != null) {
                sessions[prevId]?.let { prev ->
                    sessions[prevId] = prev.copy(
                        state = SessionLifecycleState.BACKGROUNDED,
                        ownsDisplay = false,
                    )
                    emitSessionState(sessions[prevId]!!)
                    if (prev.ownsMicrophone) {
                        scope.launch { stopMicForSession(prev.sessionId) }
                    }
                }
            }
            displayOwnerSessionId = sessionId
            true
        }

        val managed = ManagedSession(
            sessionId = sessionId,
            packageName = packageName,
            displayName = record.displayName,
            callback = callback,
            state = SessionLifecycleState.ACTIVE,
            ownsDisplay = shouldOwnDisplay,
            deathRecipient = deathRecipient,
        )
        sessions[sessionId] = managed
        publishSessions()
        scope.launch { syncLauncherToGlasses() }
        return Result.success(managed.toModel())
    }

    fun closeSession(sessionId: String, callerPackage: String? = null): ProtocolError? {
        val sess = sessions[sessionId] ?: return null
        if (callerPackage != null && sess.packageName != callerPackage) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Session belongs to another app")
        }
        closeSessionInternal(sessionId)
        return null
    }

    private fun closeSessionInternal(sessionId: String) {
        val removed = sessions.remove(sessionId) ?: return
        removed.deathRecipient?.let { dr ->
            runCatching { removed.callback.asBinder()?.unlinkToDeath(dr, 0) }
        }
        val closedModel = removed.copy(
            state = SessionLifecycleState.CLOSED,
            ownsDisplay = false,
            ownsMicrophone = false,
            imuEnabled = false,
        )
        emitSessionState(closedModel)

        if (micOwnerSessionId == sessionId) {
            micOwnerSessionId = null
            _micOwnerName.value = null
            onMicStateChanged(null)
            scope.launch { linkManager.setAudioEnabled(false) }
        }
        if (removed.imuEnabled) {
            scope.launch { linkManager.setImuEnabled(false) }
        }
        synchronized(lock) {
            if (displayOwnerSessionId == sessionId) {
                displayOwnerSessionId = null
                scope.launch { showLauncherOnGlasses() }
            }
        }
        publishSessions()
    }

    suspend fun renderPage(
        sessionId: String,
        callerPackage: String,
        layout: PageLayout,
    ): ProtocolError? {
        val sess = validateDisplayOwnership(sessionId, callerPackage) ?: return getOwnershipError(sessionId, callerPackage)
        if (!authManager.hasPermission(sess.packageName, PermissionScope.DISPLAY)) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing DISPLAY permission")
        }
        val invalid = PageLayoutValidator.validate(layout)
        if (invalid != null) {
            return ProtocolError(ProtocolErrorCode.INVALID_PAYLOAD, invalid)
        }
        val res = linkManager.renderPage(layout)
        return res.exceptionOrNull()?.let {
            ProtocolError(ProtocolErrorCode.HARDWARE_UNAVAILABLE, it.message ?: "Display render failed", retryable = true)
        }
    }

    suspend fun updateText(
        sessionId: String,
        callerPackage: String,
        upgrade: TextUpgradeSpec,
    ): ProtocolError? {
        val sess = validateDisplayOwnership(sessionId, callerPackage) ?: return getOwnershipError(sessionId, callerPackage)
        if (!authManager.hasPermission(sess.packageName, PermissionScope.DISPLAY)) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing DISPLAY permission")
        }
        val invalid = PageLayoutValidator.validateTextUpgrade(upgrade)
        if (invalid != null) {
            return ProtocolError(ProtocolErrorCode.INVALID_PAYLOAD, invalid)
        }
        val res = linkManager.updateText(upgrade)
        return res.exceptionOrNull()?.let {
            ProtocolError(ProtocolErrorCode.HARDWARE_UNAVAILABLE, it.message ?: "Text update failed", retryable = true)
        }
    }

    fun renderImage(
        sessionId: String,
        callerPackage: String,
        containerId: Int,
        containerName: String,
        encoding: ImageEncoding,
        imageBytes: ByteArray,
    ): ProtocolError? {
        val sess = validateDisplayOwnership(sessionId, callerPackage) ?: return getOwnershipError(sessionId, callerPackage)
        if (!authManager.hasPermission(sess.packageName, PermissionScope.DISPLAY)) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing DISPLAY permission")
        }
        if (imageBytes.isEmpty()) {
            return ProtocolError(ProtocolErrorCode.INVALID_PAYLOAD, "Image payload cannot be empty")
        }
        val res = linkManager.sendImageBinary(containerId, containerName, encoding, imageBytes)
        return res.exceptionOrNull()?.let {
            ProtocolError(ProtocolErrorCode.HARDWARE_UNAVAILABLE, it.message ?: "Image send failed", retryable = true)
        }
    }

    suspend fun startMicrophone(sessionId: String, callerPackage: String): ProtocolError? {
        val sess = sessions[sessionId]
            ?: return ProtocolError(ProtocolErrorCode.SESSION_NOT_ACTIVE, "Session not found")
        if (sess.packageName != callerPackage) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Session belongs to another app")
        }
        if (!authManager.hasPermission(sess.packageName, PermissionScope.MICROPHONE)) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing MICROPHONE permission")
        }
        if (displayOwnerSessionId != sessionId) {
            return ProtocolError(ProtocolErrorCode.DISPLAY_NOT_OWNED, "Background session cannot activate microphone")
        }
        if (diagnosticsMicActive || (micOwnerSessionId != null && micOwnerSessionId != sessionId)) {
            return ProtocolError(ProtocolErrorCode.MIC_OWNED_BY_OTHER, "Microphone is already owned by another active component")
        }

        val res = linkManager.setAudioEnabled(true)
        if (res.isFailure) {
            return ProtocolError(
                ProtocolErrorCode.HARDWARE_UNAVAILABLE,
                res.exceptionOrNull()?.message ?: "Failed to start glasses microphone",
                retryable = true,
            )
        }
        micOwnerSessionId = sessionId
        sessions[sessionId] = sess.copy(ownsMicrophone = true)
        _micOwnerName.value = sess.displayName
        onMicStateChanged(sess.displayName)
        emitSessionState(sessions[sessionId]!!)
        publishSessions()
        return null
    }

    suspend fun stopMicrophone(sessionId: String, callerPackage: String): ProtocolError? {
        val sess = sessions[sessionId] ?: return null
        if (sess.packageName != callerPackage) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Session belongs to another app")
        }
        stopMicForSession(sessionId)
        return null
    }

    private suspend fun stopMicForSession(sessionId: String) {
        if (micOwnerSessionId == sessionId) {
            micOwnerSessionId = null
            _micOwnerName.value = null
            onMicStateChanged(null)
            linkManager.setAudioEnabled(false)
        }
        sessions[sessionId]?.let { sess ->
            val updated = sess.copy(ownsMicrophone = false)
            sessions[sessionId] = updated
            emitSessionState(updated)
            publishSessions()
        }
    }

    suspend fun setDiagnosticsMicOwner(active: Boolean) {
        diagnosticsMicActive = active
        if (active) {
            micOwnerSessionId?.let { stopMicForSession(it) }
            _micOwnerName.value = "Diagnostics"
            onMicStateChanged("Diagnostics")
        } else if (micOwnerSessionId == null) {
            _micOwnerName.value = null
            onMicStateChanged(null)
        }
    }

    suspend fun emergencyStopMicrophone() {
        diagnosticsMicActive = false
        val ownerId = micOwnerSessionId
        micOwnerSessionId = null
        _micOwnerName.value = null
        onMicStateChanged(null)
        linkManager.setAudioEnabled(false)
        if (ownerId != null) {
            sessions[ownerId]?.let { sess ->
                val updated = sess.copy(ownsMicrophone = false)
                sessions[ownerId] = updated
                emitSessionState(updated)
                publishSessions()
            }
        }
    }

    suspend fun setImuEnabled(
        sessionId: String,
        callerPackage: String,
        enabled: Boolean,
        paceMs: Int,
    ): ProtocolError? {
        val sess = validateDisplayOwnership(sessionId, callerPackage) ?: return getOwnershipError(sessionId, callerPackage)
        if (enabled && !authManager.hasPermission(sess.packageName, PermissionScope.SENSORS)) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing SENSORS permission")
        }
        val res = linkManager.setImuEnabled(enabled, paceMs)
        if (res.isFailure) {
            return ProtocolError(
                ProtocolErrorCode.HARDWARE_UNAVAILABLE,
                res.exceptionOrNull()?.message ?: "IMU control failed",
                retryable = true,
            )
        }
        val updated = sess.copy(imuEnabled = enabled)
        sessions[sessionId] = updated
        emitSessionState(updated)
        publishSessions()
        return null
    }

    suspend fun getDeviceInfo(sessionId: String, callerPackage: String): Result<DeviceInfoModel?> {
        val sess = sessions[sessionId]
            ?: return Result.failure(SessionFailureException(ProtocolError(ProtocolErrorCode.SESSION_NOT_ACTIVE, "Session not active")))
        if (sess.packageName != callerPackage) {
            return Result.failure(SessionFailureException(ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Session belongs to another app")))
        }
        if (!authManager.hasPermission(sess.packageName, PermissionScope.DEVICE_INFO)) {
            return Result.failure(SessionFailureException(ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Missing DEVICE_INFO permission")))
        }
        val cached = linkManager.deviceInfo.value
        if (cached != null) return Result.success(cached)
        return linkManager.queryDeviceInfo()
    }

    fun activateAppByPackage(packageName: String) {
        val target = sessions.values.firstOrNull { it.packageName == packageName }
        if (target == null) {
            scope.launch { syncLauncherToGlasses() }
            return
        }
        synchronized(lock) {
            val prevId = displayOwnerSessionId
            if (prevId != null && prevId != target.sessionId) {
                sessions[prevId]?.let { prev ->
                    sessions[prevId] = prev.copy(state = SessionLifecycleState.BACKGROUNDED, ownsDisplay = false)
                    emitSessionState(sessions[prevId]!!)
                    if (prev.ownsMicrophone) {
                        scope.launch { stopMicForSession(prev.sessionId) }
                    }
                }
            }
            displayOwnerSessionId = target.sessionId
            val updated = target.copy(state = SessionLifecycleState.ACTIVE, ownsDisplay = true)
            sessions[target.sessionId] = updated
            emitSessionState(updated)
        }
        publishSessions()
        scope.launch { syncLauncherToGlasses() }
    }

    fun returnToLauncher() {
        synchronized(lock) {
            val prevId = displayOwnerSessionId
            displayOwnerSessionId = null
            if (prevId != null) {
                sessions[prevId]?.let { prev ->
                    sessions[prevId] = prev.copy(state = SessionLifecycleState.BACKGROUNDED, ownsDisplay = false)
                    emitSessionState(sessions[prevId]!!)
                    if (prev.ownsMicrophone) {
                        scope.launch { stopMicForSession(prev.sessionId) }
                    }
                }
            }
        }
        publishSessions()
        scope.launch { showLauncherOnGlasses() }
    }

    suspend fun syncLauncherToGlasses() {
        if (!linkManager.isConnected) return
        val items = buildLauncherItems()
        val activePkg = getDisplayOwnerSession()?.packageName
        linkManager.syncLauncherApps(items, activePkg)
    }

    suspend fun showLauncherOnGlasses() {
        if (!linkManager.isConnected) return
        val items = buildLauncherItems()
        linkManager.showLauncher(items, null)
    }

    private fun buildLauncherItems(): List<LauncherAppItem> {
        val activePkg = getDisplayOwnerSession()?.packageName
        return appRegistry.listAll()
            .filter { it.status == AuthorizationStatus.AUTHORIZED }
            .map { rec ->
                LauncherAppItem(
                    packageName = rec.packageName,
                    displayName = rec.displayName,
                    isActive = rec.packageName == activePkg,
                )
            }
    }

    private fun dispatchAudioPacket(pkt: AudioPcmPacket) {
        val ownerId = micOwnerSessionId ?: return
        val owner = sessions[ownerId] ?: return
        if (!authManager.hasPermission(owner.packageName, PermissionScope.MICROPHONE)) return
        runCatching {
            owner.callback.onAudioFrame(
                owner.sessionId,
                pkt.pcmBytes,
                pkt.sampleRate,
                pkt.channels,
                pkt.seq,
                pkt.timestampMs,
            )
        }
    }

    private fun validateDisplayOwnership(sessionId: String, callerPackage: String): ManagedSession? {
        val sess = sessions[sessionId] ?: return null
        if (sess.packageName != callerPackage) return null
        if (displayOwnerSessionId != sessionId) return null
        return sess
    }

    private fun getOwnershipError(sessionId: String, callerPackage: String): ProtocolError {
        val sess = sessions[sessionId]
            ?: return ProtocolError(ProtocolErrorCode.SESSION_NOT_ACTIVE, "Session is not active")
        if (sess.packageName != callerPackage) {
            return ProtocolError(ProtocolErrorCode.PERMISSION_DENIED, "Session belongs to another app")
        }
        return ProtocolError(ProtocolErrorCode.DISPLAY_NOT_OWNED, "Session does not currently own the glasses display")
    }

    private fun getDisplayOwnerSession(): ManagedSession? =
        displayOwnerSessionId?.let { sessions[it] }

    private fun clearMicOwnershipLocally() {
        diagnosticsMicActive = false
        val ownerId = micOwnerSessionId
        micOwnerSessionId = null
        _micOwnerName.value = null
        onMicStateChanged(null)
        if (ownerId != null) {
            sessions[ownerId]?.let { sess ->
                val updated = sess.copy(ownsMicrophone = false)
                sessions[ownerId] = updated
                emitSessionState(updated)
                publishSessions()
            }
        }
    }

    private fun emitSessionState(sess: ManagedSession) {
        val json = ProtocolJson.codec.encodeToString(sess.toModel())
        runCatching { sess.callback.onSessionStateChanged(sess.sessionId, json) }
    }

    private fun broadcastCallback(block: (IInterfaceSessionCallback) -> Unit) {
        val sent = HashSet<IInterfaceSessionCallback>()
        sessions.values.forEach {
            if (sent.add(it.callback)) runCatching { block(it.callback) }
        }
        appCallbacks.values.forEach {
            if (sent.add(it)) runCatching { block(it) }
        }
    }

    private fun publishSessions() {
        _activeSessions.value = sessions.values.map { it.toModel() }
    }
}

class SessionFailureException(val protocolError: ProtocolError) : Exception(protocolError.message)

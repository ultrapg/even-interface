package com.eveninterface.connect.service

import com.eveninterface.connect.BuildConfig
import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.connect.core.AuthorizationManager
import com.eveninterface.connect.core.SessionCoordinator
import com.eveninterface.connect.core.SessionFailureException
import com.eveninterface.ipc.IInterfaceConnectService
import com.eveninterface.ipc.IInterfaceSessionCallback
import com.eveninterface.protocol.AppMetadataModel
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.TextUpgradeSpec
import com.eveninterface.sdk.InterfaceClient
import com.eveninterface.sdk.IpcResultEnvelope
import com.eveninterface.sdk.ServiceInfoPayload
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString

/**
 * Concrete AIDL Binder implementation exposed by [InterfaceConnectService].
 * Verifies caller UID & signing certificate on every mutating call.
 */
class InterfaceBinderImpl(
    private val linkManager: LinkSessionManager,
    private val authManager: AuthorizationManager,
    private val sessionCoordinator: SessionCoordinator,
) : IInterfaceConnectService.Stub() {

    override fun getServiceInfo(): String = okJson(
        ProtocolJson.codec.encodeToString(
            ServiceInfoPayload(
                serviceName = "Interface Connect",
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                ipcVersion = ProtocolVersion.IPC_VERSION,
                protocolVersion = ProtocolVersion.CURRENT,
            ),
        ),
    )

    override fun getConnectionState(): String {
        val tel = linkManager.telemetry.value
        return okJson(
            ProtocolJson.codec.encodeToString(
                InterfaceClient.LinkPhaseUpdate(
                    phase = tel.phase,
                    protocolVersion = tel.protocolVersion,
                    lastError = tel.lastError,
                ),
            ),
        )
    }

    override fun getCapabilities(): String {
        val caps = linkManager.capabilities.value
        return if (caps != null) {
            okJson(ProtocolJson.codec.encodeToString(caps))
        } else {
            okJson(ProtocolJson.codec.encodeToString(com.eveninterface.protocol.BridgeCapabilities()))
        }
    }

    override fun registerApp(metadataJson: String, callback: IInterfaceSessionCallback): String {
        val meta = runCatching { ProtocolJson.codec.decodeFromString<AppMetadataModel>(metadataJson) }.getOrElse {
            return errJson(ProtocolErrorCode.INVALID_PAYLOAD, "Invalid metadata JSON: ${it.message}")
        }
        val res = authManager.registerApp(meta)
        return res.fold(
            onSuccess = { state ->
                sessionCoordinator.registerAppCallback(meta.packageName, callback)
                okJson(ProtocolJson.codec.encodeToString(state))
            },
            onFailure = { e -> errJson(ProtocolErrorCode.AUTH_FAILED, e.message ?: "Caller verification failed") },
        )
    }

    override fun requestPermissions(packageName: String, permissions: Array<out String>): String {
        val scopes = permissions.mapNotNull { runCatching { PermissionScope.valueOf(it) }.getOrNull() }.toSet()
        return authManager.requestPermissions(packageName, scopes).fold(
            onSuccess = { state -> okJson(ProtocolJson.codec.encodeToString(state)) },
            onFailure = { e -> errJson(ProtocolErrorCode.AUTH_FAILED, e.message ?: "Permission request failed") },
        )
    }

    override fun getAuthorizationState(packageName: String): String =
        authManager.getAuthorizationState(packageName).fold(
            onSuccess = { state -> okJson(ProtocolJson.codec.encodeToString(state)) },
            onFailure = { e -> errJson(ProtocolErrorCode.AUTH_FAILED, e.message ?: "Caller verification failed") },
        )

    override fun openSession(packageName: String, callback: IInterfaceSessionCallback): String {
        val caller = authManager.verifyCaller(packageName).getOrElse {
            return errJson(ProtocolErrorCode.AUTH_FAILED, it.message ?: "Caller verification failed")
        }
        return sessionCoordinator.openSession(caller.packageName, callback).fold(
            onSuccess = { sess -> okJson(ProtocolJson.codec.encodeToString(sess)) },
            onFailure = { e ->
                val pe = (e as? SessionFailureException)?.protocolError
                    ?: ProtocolError(ProtocolErrorCode.INTERNAL_ERROR, e.message ?: "Open session failed")
                ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = pe))
            },
        )
    }

    override fun closeSession(sessionId: String): String {
        sessionCoordinator.closeSession(sessionId, callerPackage = null)
        return okJson(null)
    }

    override fun renderPage(sessionId: String, pageLayoutJson: String): String {
        val layout = runCatching { ProtocolJson.codec.decodeFromString<PageLayout>(pageLayoutJson) }.getOrElse {
            return errJson(ProtocolErrorCode.INVALID_PAYLOAD, "Invalid page layout JSON")
        }
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = runBlocking { sessionCoordinator.renderPage(sessionId, pkg, layout) }
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun updateText(sessionId: String, textUpgradeJson: String): String {
        val upgrade = runCatching { ProtocolJson.codec.decodeFromString<TextUpgradeSpec>(textUpgradeJson) }.getOrElse {
            return errJson(ProtocolErrorCode.INVALID_PAYLOAD, "Invalid text upgrade JSON")
        }
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = runBlocking { sessionCoordinator.updateText(sessionId, pkg, upgrade) }
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun renderImage(
        sessionId: String,
        containerId: Int,
        containerName: String,
        encodingCode: Int,
        imageBytes: ByteArray,
    ): String {
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = sessionCoordinator.renderImage(
            sessionId = sessionId,
            callerPackage = pkg,
            containerId = containerId,
            containerName = containerName,
            encoding = ImageEncoding.fromWireCode(encodingCode.toByte()),
            imageBytes = imageBytes,
        )
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun startMicrophone(sessionId: String): String {
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = runBlocking { sessionCoordinator.startMicrophone(sessionId, pkg) }
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun stopMicrophone(sessionId: String): String {
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = runBlocking { sessionCoordinator.stopMicrophone(sessionId, pkg) }
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun setImuEnabled(sessionId: String, enabled: Boolean, paceMs: Int): String {
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val err = runBlocking { sessionCoordinator.setImuEnabled(sessionId, pkg, enabled, paceMs) }
        return if (err == null) okJson(null) else ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = err))
    }

    override fun getDeviceInfo(sessionId: String): String {
        val pkg = resolveSingleCallerPackage()
            ?: return errJson(ProtocolErrorCode.AUTH_FAILED, "Unable to verify caller UID")
        val res = runBlocking { sessionCoordinator.getDeviceInfo(sessionId, pkg) }
        return res.fold(
            onSuccess = { info -> okJson(info?.let { ProtocolJson.codec.encodeToString(it) }) },
            onFailure = { e ->
                val pe = (e as? SessionFailureException)?.protocolError
                    ?: ProtocolError(ProtocolErrorCode.HARDWARE_UNAVAILABLE, e.message ?: "Device info unavailable")
                ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = pe))
            },
        )
    }

    private fun resolveSingleCallerPackage(): String? {
        val sessList = sessionCoordinator.activeSessions.value
        for (s in sessList) {
            if (authManager.verifyCaller(s.packageName).isSuccess) {
                return s.packageName
            }
        }
        return null
    }

    private fun okJson(payload: String?): String =
        ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = true, payloadJson = payload))

    private fun errJson(code: ProtocolErrorCode, msg: String): String =
        ProtocolJson.codec.encodeToString(IpcResultEnvelope(ok = false, error = ProtocolError(code, msg)))
}

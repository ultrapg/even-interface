package com.eveninterface.sdk

import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode

/**
 * Base exception for all Interface SDK failures.
 */
sealed class InterfaceException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Interface Connect app (`com.eveninterface.connect`) is not installed on the Android device. */
class ConnectNotInstalledException(
    message: String = "Interface Connect is not installed on this device.",
) : InterfaceException(message)

/** Installed Interface Connect version is incompatible with this SDK's IPC/protocol version. */
class ConnectIncompatibleException(
    val installedVersion: String?,
    val expectedIpcVersion: Int,
    message: String = "Incompatible Interface Connect installation (installed=$installedVersion, requiredIpc=$expectedIpcVersion).",
) : InterfaceException(message)

/** Not currently bound to Interface Connect service. */
class DisconnectedException(
    message: String = "Not connected to Interface Connect service.",
    cause: Throwable? = null,
) : InterfaceException(message, cause)

/** Application has not been authorized by the user in Interface Connect. */
class NotAuthorizedException(
    message: String = "Application is awaiting user authorization in Interface Connect.",
) : InterfaceException(message)

/** Requested capability lacks a user-granted permission in Interface Connect. */
class PermissionDeniedException(
    val permission: String? = null,
    message: String = "Permission denied by Interface Connect.",
) : InterfaceException(message)

/** Session is closed or no longer owns the requested hardware resource. */
class SessionNotActiveException(
    message: String = "Session is not active or does not own the display.",
) : InterfaceException(message)

/** Glasses or Interface Link are currently disconnected or unable to fulfill the hardware request. */
class HardwareUnavailableException(
    message: String = "Even glasses or Interface Link are currently unavailable.",
) : InterfaceException(message)

/** Request parameters failed local or remote validation. */
class InvalidRequestException(
    message: String,
) : InterfaceException(message)

/** Structured remote error returned over IPC or Interface Protocol. */
class RemoteProtocolException(
    val error: ProtocolError,
) : InterfaceException("${error.code}: ${error.message}") {
    companion object {
        fun toException(error: ProtocolError): InterfaceException = when (error.code) {
            ProtocolErrorCode.NOT_AUTHORIZED -> NotAuthorizedException(error.message)
            ProtocolErrorCode.PERMISSION_DENIED -> PermissionDeniedException(message = error.message)
            ProtocolErrorCode.SESSION_NOT_ACTIVE,
            ProtocolErrorCode.DISPLAY_NOT_OWNED,
            ProtocolErrorCode.MIC_OWNED_BY_OTHER,
            -> SessionNotActiveException(error.message)
            ProtocolErrorCode.HARDWARE_UNAVAILABLE,
            ProtocolErrorCode.TIMEOUT,
            -> HardwareUnavailableException(error.message)
            ProtocolErrorCode.INVALID_PAYLOAD -> InvalidRequestException(error.message)
            ProtocolErrorCode.VERSION_MISMATCH -> ConnectIncompatibleException(null, 1, error.message)
            else -> RemoteProtocolException(error)
        }
    }
}

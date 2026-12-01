package com.eveninterface.protocol

import kotlinx.serialization.Serializable

/**
 * Canonical error codes returned across Interface Protocol and Android IPC boundaries.
 */
@Serializable
enum class ProtocolErrorCode {
    AUTH_FAILED,
    VERSION_MISMATCH,
    PERMISSION_DENIED,
    NOT_AUTHORIZED,
    SESSION_NOT_ACTIVE,
    DISPLAY_NOT_OWNED,
    MIC_OWNED_BY_OTHER,
    HARDWARE_UNAVAILABLE,
    INVALID_PAYLOAD,
    TIMEOUT,
    RATE_LIMITED,
    INTERNAL_ERROR,
}

/**
 * Structured error payload transmitted over Interface Protocol or IPC callbacks.
 */
@Serializable
data class ProtocolError(
    val code: ProtocolErrorCode,
    val message: String,
    val retryable: Boolean = false,
    val details: String? = null,
)

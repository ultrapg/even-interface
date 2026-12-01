package com.eveninterface.protocol

import kotlinx.serialization.Serializable

/**
 * Granular permissions enforced by Interface Connect for each third-party Android application.
 */
@Serializable
enum class PermissionScope {
    DISPLAY,
    INPUT,
    MICROPHONE,
    SENSORS,
    DEVICE_INFO,
}

/**
 * Authorization decision for an Android client package.
 */
@Serializable
enum class AuthorizationStatus {
    PENDING,
    AUTHORIZED,
    DENIED,
    REVOKED,
}

/**
 * Registered third-party Android application metadata.
 */
@Serializable
data class AppMetadataModel(
    val packageName: String,
    val displayName: String,
    val sdkVersion: String,
    val appVersion: String = "0.1.0",
)

/**
 * Entry synchronized to Interface Link's glasses launcher menu.
 */
@Serializable
data class LauncherAppItem(
    val packageName: String,
    val displayName: String,
    val isActive: Boolean = false,
)

/**
 * Session lifecycle state exposed to Interface SDK clients and Interface Connect UI.
 */
@Serializable
enum class SessionLifecycleState {
    CREATED,
    ACTIVE,
    BACKGROUNDED,
    CLOSED,
}

/**
 * Current state snapshot of an application session.
 */
@Serializable
data class SessionStateModel(
    val sessionId: String,
    val packageName: String,
    val displayName: String,
    val state: SessionLifecycleState,
    val ownsDisplay: Boolean = false,
    val ownsMicrophone: Boolean = false,
    val imuEnabled: Boolean = false,
)

/**
 * Authorization snapshot returned to SDK clients.
 */
@Serializable
data class AuthorizationStateModel(
    val packageName: String,
    val status: AuthorizationStatus,
    val grantedPermissions: Set<PermissionScope> = emptySet(),
    val pendingPermissions: Set<PermissionScope> = emptySet(),
)

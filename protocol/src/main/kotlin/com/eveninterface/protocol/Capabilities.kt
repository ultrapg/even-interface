package com.eveninterface.protocol

import kotlinx.serialization.Serializable

/**
 * Hardware and bridge capabilities reported by Interface Link during handshake.
 */
@Serializable
data class BridgeCapabilities(
    val canvasWidth: Int = 576,
    val canvasHeight: Int = 288,
    val colorDepthBits: Int = 4,
    val maxContainersPerPage: Int = 12,
    val maxTextListContainers: Int = 8,
    val maxImageContainers: Int = 4,
    val textBrightnessLevels: Int = 5,
    val supportsZOrder: Boolean = true,
    val supportsContextualMenu: Boolean = true,
    val supportsGlassesMic: Boolean = true,
    val supportsPhoneMic: Boolean = false,
    val supportsImu: Boolean = true,
    val simulatorMode: Boolean = false,
    val evenHubSdkVersion: String = "0.0.16",
    val bridgeVersion: String = "0.1.1",
)

/**
 * Current state of the physical/bridged link between Interface Connect and Interface Link.
 */
@Serializable
enum class LinkConnectionPhase {
    STOPPED,
    WAITING_FOR_LINK,
    AUTHENTICATING,
    CONNECTED,
    RECONNECTING,
    ERROR,
}

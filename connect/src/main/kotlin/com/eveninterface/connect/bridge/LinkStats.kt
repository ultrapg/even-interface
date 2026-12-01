package com.eveninterface.connect.bridge

import com.eveninterface.protocol.LinkConnectionPhase
import kotlinx.serialization.Serializable

@Serializable
data class LinkTelemetrySnapshot(
    val phase: LinkConnectionPhase = LinkConnectionPhase.STOPPED,
    val port: Int = 17420,
    val protocolVersion: String? = null,
    val activePeerId: String? = null,
    val connectedSinceMs: Long? = null,
    val reconnectCount: Int = 0,
    val lastRttMs: Long? = null,
    val minRttMs: Long? = null,
    val avgRttMs: Long? = null,
    val maxRttMs: Long? = null,
    val controlMessagesRx: Long = 0,
    val controlMessagesTx: Long = 0,
    val controlMessagesDropped: Long = 0,
    val audioFramesRx: Long = 0,
    val audioBytesRx: Long = 0,
    val audioDroppedFrames: Long = 0,
    val audioFramesPerSec: Double = 0.0,
    val audioBytesPerSec: Double = 0.0,
    val imageFramesTx: Long = 0,
    val imageBytesTx: Long = 0,
    val lastError: String? = null,
)

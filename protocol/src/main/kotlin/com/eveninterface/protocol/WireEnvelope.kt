package com.eveninterface.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Wire message category for JSON control envelopes over the local WebSocket link.
 */
@Serializable
enum class EnvelopeType {
    req,
    res,
    evt,
    ping,
    pong,
}

/**
 * Versioned JSON control envelope exchanged between Interface Connect and Interface Link.
 */
@Serializable
data class WireEnvelope(
    val v: String = ProtocolVersion.CURRENT,
    val type: EnvelopeType,
    val id: String? = null,
    val method: String? = null,
    val ts: Long = System.currentTimeMillis(),
    val payload: JsonElement? = null,
    val error: ProtocolError? = null,
)

/**
 * Canonical protocol method names.
 */
object ProtocolMethods {
    const val AUTH_CHALLENGE = "auth.challenge"
    const val AUTH_HELLO = "auth.hello"
    const val AUTH_WELCOME = "auth.welcome"

    const val DISPLAY_RENDER_PAGE = "display.renderPage"
    const val DISPLAY_UPDATE_TEXT = "display.updateText"
    const val DISPLAY_SHOW_LAUNCHER = "display.showLauncher"

    const val AUDIO_CONTROL = "audio.control"
    const val IMU_CONTROL = "imu.control"
    const val DEVICE_GET_INFO = "device.getInfo"

    const val LAUNCHER_SYNC = "launcher.sync"
    const val SESSION_SELECT = "session.select"
    const val SESSION_RETURN_LAUNCHER = "session.returnLauncher"
    const val RECONNECT_TEST = "link.reconnectTest"

    const val EVENT_INPUT = "event.input"
    const val EVENT_LIFECYCLE = "event.lifecycle"
    const val EVENT_DEVICE_STATUS = "event.deviceStatus"
    const val EVENT_IMU = "event.imu"
    const val EVENT_AUDIO_STATE = "event.audioState"
}

/**
 * Shared JSON configuration for protocol serialization.
 */
object ProtocolJson {
    val codec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
}

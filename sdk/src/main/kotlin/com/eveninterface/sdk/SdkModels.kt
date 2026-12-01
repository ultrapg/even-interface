package com.eveninterface.sdk

import com.eveninterface.protocol.AppMetadataModel
import com.eveninterface.protocol.AuthorizationStateModel
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.BridgeCapabilities
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.DeviceStatusModel
import com.eveninterface.protocol.GlassesLifecycleKind
import com.eveninterface.protocol.HardwareConnectType
import com.eveninterface.protocol.HardwareModel
import com.eveninterface.protocol.ImageContainerSpec
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.ImuPaceModel
import com.eveninterface.protocol.ImuSampleModel
import com.eveninterface.protocol.InputEventModel
import com.eveninterface.protocol.InputGesture
import com.eveninterface.protocol.InputSource
import com.eveninterface.protocol.LifecycleEventModel
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.ListContainerSpec
import com.eveninterface.protocol.ListItemSpec
import com.eveninterface.protocol.MenuItemSpec
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.SessionLifecycleState
import com.eveninterface.protocol.SessionStateModel
import com.eveninterface.protocol.TextContainerSpec
import com.eveninterface.protocol.TextUpgradeSpec
import kotlinx.serialization.Serializable

typealias InterfacePermission = PermissionScope
typealias AppMetadata = AppMetadataModel
typealias AuthorizationState = AuthorizationStateModel
typealias DeviceCapabilities = BridgeCapabilities
typealias DeviceInfo = DeviceInfoModel
typealias DeviceStatus = DeviceStatusModel
typealias InputEvent = InputEventModel
typealias ImuSample = ImuSampleModel
typealias ImuPace = ImuPaceModel
typealias SessionLifecycleEvent = LifecycleEventModel
typealias SessionState = SessionStateModel

typealias TextContainer = TextContainerSpec
typealias ListContainer = ListContainerSpec
typealias ListItem = ListItemSpec
typealias ImageContainer = ImageContainerSpec
typealias MenuItem = MenuItemSpec
typealias TextUpgrade = TextUpgradeSpec
typealias PageLayout = com.eveninterface.protocol.PageLayout
typealias ImageEncoding = com.eveninterface.protocol.ImageEncoding
typealias AuthorizationStatus = com.eveninterface.protocol.AuthorizationStatus
typealias LinkConnectionPhase = com.eveninterface.protocol.LinkConnectionPhase
typealias InputGesture = com.eveninterface.protocol.InputGesture
typealias InputSource = com.eveninterface.protocol.InputSource
typealias HardwareModel = com.eveninterface.protocol.HardwareModel
typealias HardwareConnectType = com.eveninterface.protocol.HardwareConnectType
typealias GlassesLifecycleKind = com.eveninterface.protocol.GlassesLifecycleKind

/** High-level IPC + bridge connection status observed by SDK clients. */
enum class ServiceBindingState {
    DISCONNECTED,
    BINDING,
    CONNECTED,
    CONNECT_NOT_INSTALLED,
    INCOMPATIBLE,
}

@Serializable
data class ServiceInfoPayload(
    val serviceName: String,
    val versionName: String,
    val versionCode: Long,
    val ipcVersion: Int,
    val protocolVersion: String,
)

@Serializable
data class IpcResultEnvelope(
    val ok: Boolean,
    val payloadJson: String? = null,
    val error: ProtocolError? = null,
)

data class ConnectionStatus(
    val bindingState: ServiceBindingState = ServiceBindingState.DISCONNECTED,
    val linkPhase: LinkConnectionPhase = LinkConnectionPhase.STOPPED,
    val protocolVersion: String? = null,
    val connectVersionName: String? = null,
    val lastError: String? = null,
) {
    val isServiceBound: Boolean
        get() = bindingState == ServiceBindingState.CONNECTED

    val isGlassesBridgeReady: Boolean
        get() = isServiceBound && linkPhase == LinkConnectionPhase.CONNECTED
}

data class AudioPcmFrame(
    val pcmBytes: ByteArray,
    val sampleRate: Int = 16000,
    val channels: Int = 1,
    val seq: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    /** Computes normalized RMS amplitude in 0.0..1.0 from signed 16-bit LE PCM samples. */
    fun rmsAmplitude(): Float {
        if (pcmBytes.size < 2) return 0f
        var sumSq = 0.0
        val sampleCount = pcmBytes.size / 2
        for (i in 0 until sampleCount) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
        }
        return kotlin.math.sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioPcmFrame) return false
        return pcmBytes.contentEquals(other.pcmBytes) &&
            sampleRate == other.sampleRate &&
            channels == other.channels &&
            seq == other.seq &&
            timestampMs == other.timestampMs
    }

    override fun hashCode(): Int {
        var result = pcmBytes.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + channels
        result = 31 * result + seq
        result = 31 * result + timestampMs.hashCode()
        return result
    }
}

object InterfaceSdkInfo {
    const val SDK_VERSION = "0.1.0"
    const val CONNECT_PACKAGE = "com.eveninterface.connect"
    const val CONNECT_ACTION = "com.eveninterface.action.CONNECT_SERVICE"
}

@Suppress("unused")
private val keepImports = listOf(
    AuthorizationStatus::class,
    GlassesLifecycleKind::class,
    HardwareConnectType::class,
    HardwareModel::class,
    ImageEncoding::class,
    InputGesture::class,
    InputSource::class,
    PageLayout::class,
    SessionLifecycleState::class,
)

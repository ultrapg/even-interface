package com.eveninterface.protocol

import kotlinx.serialization.Serializable

/**
 * Physical origin of a touch or button input event.
 */
@Serializable
enum class InputSource {
    UNKNOWN,
    GLASSES_RIGHT,
    RING_R1,
    GLASSES_LEFT,
}

/**
 * Gesture or UI interaction type mapped from Even Hub `OsEventTypeList` and list/menu events.
 */
@Serializable
enum class InputGesture {
    CLICK,
    DOUBLE_CLICK,
    SCROLL_UP,
    SCROLL_DOWN,
    LONG_PRESS,
    LONG_PRESS_RELEASE,
    LIST_SELECT,
    MENU_CLICK,
}

/**
 * Normalized input event delivered from Interface Link -> Interface Connect -> SDK client.
 */
@Serializable
data class InputEventModel(
    val source: InputSource,
    val gesture: InputGesture,
    val containerId: Int? = null,
    val containerName: String? = null,
    val selectedItemIndex: Int? = null,
    val selectedItemName: String? = null,
    val menuItemId: Int? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Lifecycle events reported by the Even Hub host / glasses OS.
 */
@Serializable
enum class GlassesLifecycleKind {
    FOREGROUND_ENTER,
    FOREGROUND_EXIT,
    ABNORMAL_EXIT,
    SYSTEM_EXIT,
    LAUNCH_APP_MENU,
    LAUNCH_GLASSES_MENU,
}

@Serializable
data class LifecycleEventModel(
    val kind: GlassesLifecycleKind,
    val reasonCode: Int? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Hardware model reported by Even Hub `DeviceModel`.
 */
@Serializable
enum class HardwareModel {
    UNKNOWN,
    G1,
    G2,
    RING1,
}

/**
 * Hardware connection state reported by Even Hub `DeviceConnectType`.
 */
@Serializable
enum class HardwareConnectType {
    NONE,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    CONNECTION_FAILED,
}

/**
 * Live status of the connected Even Realities hardware.
 */
@Serializable
data class DeviceStatusModel(
    val serialNumber: String = "",
    val connectType: HardwareConnectType = HardwareConnectType.NONE,
    val isWearing: Boolean? = null,
    val batteryLevel: Int? = null,
    val isCharging: Boolean? = null,
    val isInCase: Boolean? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Static and dynamic information about the paired Even device.
 */
@Serializable
data class DeviceInfoModel(
    val model: HardwareModel = HardwareModel.UNKNOWN,
    val serialNumber: String = "",
    val status: DeviceStatusModel = DeviceStatusModel(),
)

/**
 * IMU sensor sample delivered from G2 glasses when IMU streaming is active.
 */
@Serializable
data class ImuSampleModel(
    val x: Double,
    val y: Double,
    val z: Double,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Reporting pace for IMU sensor updates (Even Hub protocol pacing codes in ms).
 */
@Serializable
enum class ImuPaceModel(val code: Int) {
    P100(100),
    P200(200),
    P300(300),
    P400(400),
    P500(500),
    P600(600),
    P700(700),
    P800(800),
    P900(900),
    P1000(1000),
}

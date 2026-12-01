# Interface SDK API Reference

Package: `com.eveninterface.sdk` (`com.eveninterface:interface-sdk:0.1.0`)

## `InterfaceClient`

Constructor: `InterfaceClient(context: Context)`

- `val connectionState: StateFlow<ConnectionStatus>` — live IPC binding state (`ServiceBindingState`) and glasses link phase (`LinkConnectionPhase`).
- `val deviceInfo: StateFlow<DeviceInfo?>` — live hardware model (`G1`, `G2`, `RING1`), masked/reported serial, battery, wearing, charging state.
- `val capabilities: StateFlow<DeviceCapabilities?>` — canvas dimensions, container limits, feature flags.
- `val authorizationState: StateFlow<AuthorizationState?>` — current approval status and granted/pending permissions.
- `suspend fun connect(timeoutMs: Long = 5000L): ConnectionStatus` — binds to `com.eveninterface.connect` and checks IPC/protocol compatibility. Throws `ConnectNotInstalledException`, `ConnectIncompatibleException`, or `DisconnectedException`.
- `fun disconnect()` — closes open sessions and unbinds from the service.
- `suspend fun registerApp(displayName: String, appVersion: String = "0.1.0"): AuthorizationState`
- `suspend fun requestPermissions(permissions: Set<InterfacePermission>): AuthorizationState`
- `suspend fun getAuthorizationState(): AuthorizationState`
- `suspend fun openSession(): InterfaceSession` — throws `NotAuthorizedException` until approved by the user in Interface Connect.

## `InterfaceSession` (`AutoCloseable`)

- `val sessionState: StateFlow<SessionState>`
- `val inputEvents: SharedFlow<InputEvent>` — G2 left/right temple and R1 ring gestures (`CLICK`, `DOUBLE_CLICK`, `SCROLL_UP`, `SCROLL_DOWN`, `LONG_PRESS`, `LONG_PRESS_RELEASE`, `LIST_SELECT`, `MENU_CLICK`).
- `val sensorEvents: SharedFlow<ImuSample>` — X/Y/Z IMU samples when enabled.
- `val lifecycleEvents: SharedFlow<SessionLifecycleEvent>` — foreground/background/exit signals.
- `suspend fun renderPage(layout: PageLayout)` — validates Even Hub container/z-order/menu rules locally and renders on glasses.
- `suspend fun renderText(content: String, title: String? = null, borderWidth: Int = 0, menuItems: List<MenuItem> = emptyList())`
- `suspend fun renderList(items: List<String>, title: String? = null, menuItems: List<MenuItem> = emptyList())`
- `suspend fun updateText(containerId: Int, containerName: String, content: String, textColor: Int? = null)`
- `suspend fun renderImage(containerId: Int, containerName: String, imageBytes: ByteArray, encoding: ImageEncoding = ImageEncoding.AUTO)`
- `fun startMicrophone(): Flow<AudioPcmFrame>` — starts 16 kHz signed 16-bit LE mono PCM stream; stops automatically on Flow cancellation.
- `suspend fun stopMicrophone()`
- `suspend fun enableImu(pace: ImuPace = ImuPace.P500)` / `suspend fun disableImu()`
- `suspend fun getDeviceInfo(): DeviceInfo?`
- `override fun close()` — stops mic/IMU and releases display ownership.

## `ConnectDiscovery`

- `ConnectDiscovery.inspectInstallation(context)` — returns `installed`, `versionName`, `versionCode`, and `serviceComponent`.
- `ConnectDiscovery.createOpenConnectIntent(context)` — launch intent for Interface Connect.

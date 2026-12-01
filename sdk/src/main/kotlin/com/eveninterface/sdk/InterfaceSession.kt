package com.eveninterface.sdk

import com.eveninterface.ipc.IInterfaceConnectService
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.PageLayoutValidator
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.SessionStateModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * Active application session bound to Interface Connect.
 *
 * Manages display rendering, input/sensor subscriptions, and explicit microphone streaming.
 */
class InterfaceSession internal constructor(
    val sessionId: String,
    initialState: SessionStateModel,
    private val serviceProvider: () -> IInterfaceConnectService?,
    private val onClosed: (String) -> Unit,
) : AutoCloseable {

    private val _sessionState = MutableStateFlow(initialState)
    val sessionState: StateFlow<SessionStateModel> = _sessionState.asStateFlow()

    private val _inputEvents = MutableSharedFlow<InputEvent>(extraBufferCapacity = 64)
    val inputEvents: SharedFlow<InputEvent> = _inputEvents.asSharedFlow()

    private val _sensorEvents = MutableSharedFlow<ImuSample>(extraBufferCapacity = 64)
    val sensorEvents: SharedFlow<ImuSample> = _sensorEvents.asSharedFlow()

    private val _lifecycleEvents = MutableSharedFlow<SessionLifecycleEvent>(extraBufferCapacity = 32)
    val lifecycleEvents: SharedFlow<SessionLifecycleEvent> = _lifecycleEvents.asSharedFlow()

    private val _audioFrames = MutableSharedFlow<AudioPcmFrame>(extraBufferCapacity = 128)
    private val _errors = MutableSharedFlow<InterfaceException>(extraBufferCapacity = 16)
    val errors: SharedFlow<InterfaceException> = _errors.asSharedFlow()

    @Volatile
    private var closed = false

    internal fun dispatchState(state: SessionStateModel) {
        _sessionState.value = state
    }

    internal fun dispatchInput(event: InputEvent) {
        _inputEvents.tryEmit(event)
    }

    internal fun dispatchSensor(sample: ImuSample) {
        _sensorEvents.tryEmit(sample)
    }

    internal fun dispatchLifecycle(event: SessionLifecycleEvent) {
        _lifecycleEvents.tryEmit(event)
    }

    internal fun dispatchAudio(frame: AudioPcmFrame) {
        _audioFrames.tryEmit(frame)
    }

    internal fun dispatchError(err: InterfaceException) {
        _errors.tryEmit(err)
    }

    suspend fun renderPage(layout: PageLayout) {
        ensureOpen()
        val validationError = PageLayoutValidator.validate(layout)
        if (validationError != null) {
            throw InvalidRequestException(validationError)
        }
        val json = ProtocolJson.codec.encodeToString(layout)
        callService { svc -> svc.renderPage(sessionId, json) }
    }

    /** Convenience helper to render a single full-screen text page on the glasses. */
    suspend fun renderText(
        content: String,
        title: String? = null,
        borderWidth: Int = 0,
        menuItems: List<MenuItem> = emptyList(),
    ) {
        val textContainers = if (title != null) {
            listOf(
                TextContainer(
                    containerId = 1,
                    containerName = "header",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 52,
                    borderWidth = 1,
                    borderColor = 8,
                    borderRadius = 4,
                    content = title,
                    textColor = 4,
                    isEventCapture = false,
                ),
                TextContainer(
                    containerId = 2,
                    containerName = "body",
                    x = 0,
                    y = 60,
                    width = 576,
                    height = 228,
                    borderWidth = borderWidth,
                    content = content,
                    textColor = 4,
                    isEventCapture = true,
                ),
            )
        } else {
            listOf(
                TextContainer(
                    containerId = 1,
                    containerName = "main",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 288,
                    borderWidth = borderWidth,
                    content = content,
                    textColor = 4,
                    isEventCapture = true,
                ),
            )
        }
        renderPage(PageLayout(textContainers = textContainers, menuItems = menuItems))
    }

    /** Convenience helper to render a selectable list page on the glasses. */
    suspend fun renderList(
        items: List<String>,
        title: String? = null,
        menuItems: List<MenuItem> = emptyList(),
    ) {
        val headers = if (title != null) {
            listOf(
                TextContainer(
                    containerId = 1,
                    containerName = "header",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 48,
                    borderWidth = 1,
                    borderColor = 8,
                    borderRadius = 4,
                    content = title,
                    textColor = 4,
                    isEventCapture = false,
                ),
            )
        } else {
            emptyList()
        }
        val list = ListContainer(
            containerId = if (title != null) 2 else 1,
            containerName = "list",
            x = 0,
            y = if (title != null) 56 else 0,
            width = 576,
            height = if (title != null) 232 else 288,
            isEventCapture = true,
            itemContainer = ListItem(items = items, showSelectionBorder = true),
        )
        renderPage(PageLayout(textContainers = headers, listContainers = listOf(list), menuItems = menuItems))
    }

    suspend fun updateText(
        containerId: Int,
        containerName: String,
        content: String,
        textColor: Int? = null,
    ) {
        ensureOpen()
        val spec = TextUpgrade(
            containerId = containerId,
            containerName = containerName,
            content = content,
            textColor = textColor,
        )
        val err = PageLayoutValidator.validateTextUpgrade(spec)
        if (err != null) throw InvalidRequestException(err)
        callService { svc -> svc.updateText(sessionId, ProtocolJson.codec.encodeToString(spec)) }
    }

    suspend fun renderImage(
        containerId: Int,
        containerName: String,
        imageBytes: ByteArray,
        encoding: ImageEncoding = ImageEncoding.AUTO,
    ) {
        ensureOpen()
        if (imageBytes.isEmpty()) throw InvalidRequestException("Image payload cannot be empty")
        callService { svc ->
            svc.renderImage(sessionId, containerId, containerName, encoding.wireCode.toInt(), imageBytes)
        }
    }

    /**
     * Explicitly starts microphone capture and returns a Flow of PCM frames (16 kHz, 16-bit LE mono).
     * Stopping or cancelling collection automatically instructs Interface Connect to stop the mic.
     */
    fun startMicrophone(): Flow<AudioPcmFrame> = callbackFlow {
        ensureOpen()
        // Subscribe before starting remote audio stream so early PCM frames are never dropped
        val collectJob = launch {
            _audioFrames.collect { frame ->
                trySend(frame)
            }
        }
        callService { svc -> svc.startMicrophone(sessionId) }
        awaitClose {
            collectJob.cancel()
            runCatching { serviceProvider()?.stopMicrophone(sessionId) }
        }
    }

    suspend fun stopMicrophone() {
        if (closed) return
        callService { svc -> svc.stopMicrophone(sessionId) }
    }

    suspend fun enableImu(pace: ImuPace = ImuPace.P500) {
        ensureOpen()
        callService { svc -> svc.setImuEnabled(sessionId, true, pace.code) }
    }

    suspend fun disableImu() {
        if (closed) return
        callService { svc -> svc.setImuEnabled(sessionId, false, ImuPace.P500.code) }
    }

    suspend fun getDeviceInfo(): DeviceInfo? {
        ensureOpen()
        val raw = callService { svc -> svc.getDeviceInfo(sessionId) }
        return raw?.let { ProtocolJson.codec.decodeFromString<DeviceInfo>(it) }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { serviceProvider()?.stopMicrophone(sessionId) }
        runCatching { serviceProvider()?.setImuEnabled(sessionId, false, ImuPace.P500.code) }
        runCatching { serviceProvider()?.closeSession(sessionId) }
        onClosed(sessionId)
    }

    private fun ensureOpen() {
        if (closed) throw SessionNotActiveException("Session $sessionId is already closed")
    }

    private suspend fun callService(block: (IInterfaceConnectService) -> String): String? =
        withContext(Dispatchers.IO) {
            val svc = serviceProvider() ?: throw DisconnectedException()
            val raw = runCatching { block(svc) }.getOrElse { throw DisconnectedException("IPC failed", it) }
            val env = ProtocolJson.codec.decodeFromString<IpcResultEnvelope>(raw)
            if (!env.ok) {
                throw RemoteProtocolException.toException(
                    env.error ?: com.eveninterface.protocol.ProtocolError(
                        com.eveninterface.protocol.ProtocolErrorCode.INTERNAL_ERROR,
                        "Unknown IPC error",
                    ),
                )
            }
            env.payloadJson
        }
}

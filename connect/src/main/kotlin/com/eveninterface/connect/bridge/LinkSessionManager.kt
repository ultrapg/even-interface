package com.eveninterface.connect.bridge

import com.eveninterface.protocol.BinaryFrameCodec
import com.eveninterface.protocol.BinaryFrameKind
import com.eveninterface.protocol.BridgeCapabilities
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.DeviceStatusModel
import com.eveninterface.protocol.EnvelopeType
import com.eveninterface.protocol.HmacAuth
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.ImuSampleModel
import com.eveninterface.protocol.InputEventModel
import com.eveninterface.protocol.LauncherAppItem
import com.eveninterface.protocol.LifecycleEventModel
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolMethods
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.TextUpgradeSpec
import com.eveninterface.protocol.WireEnvelope
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Serializable
data class AudioPcmPacket(
    val pcmBytes: ByteArray,
    val sampleRate: Int = 16000,
    val channels: Int = 1,
    val seq: Int,
    val timestampMs: Long = System.currentTimeMillis(),
    val fromGlasses: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioPcmPacket) return false
        return pcmBytes.contentEquals(other.pcmBytes) &&
            sampleRate == other.sampleRate &&
            channels == other.channels &&
            seq == other.seq &&
            timestampMs == other.timestampMs &&
            fromGlasses == other.fromGlasses
    }

    override fun hashCode(): Int {
        var result = pcmBytes.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + channels
        result = 31 * result + seq
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + fromGlasses.hashCode()
        return result
    }
}

@Serializable
data class AuthChallengePayload(
    val nonce: String,
    val protocolVersion: String,
    val serverName: String = "Interface Connect",
)

@Serializable
data class AuthHelloPayload(
    val clientId: String,
    val clientName: String = "Interface Link",
    val protocolVersion: String,
    val proof: String,
    val capabilities: BridgeCapabilities,
    val deviceInfo: DeviceInfoModel? = null,
)

@Serializable
data class AuthWelcomePayload(
    val negotiatedVersion: String,
    val peerId: String,
    val serverTimeMs: Long,
)

@Serializable
data class SessionSelectEvent(
    val packageName: String,
    val displayName: String? = null,
)

/**
 * Manages authenticated WebSocket connections from Interface Link, protocol negotiation,
 * correlated RPCs, heartbeats, RTT telemetry, and binary PCM/image framing.
 */
class LinkSessionManager(
    initialPort: Int = ProtocolVersion.DEFAULT_LINK_PORT,
    private val tokenProvider: () -> String,
    private val onLog: (String) -> Unit = {},
) : LocalLinkServer.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()

    private var server: LocalLinkServer? = null
    private var heartbeatJob: Job? = null
    private var configuredPort: Int = initialPort

    private val pendingAuthNonces = ConcurrentHashMap<String, String>()
    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<WireEnvelope>>()

    @Volatile
    private var activePeer: LocalLinkServer.PeerSocket? = null

    @Volatile
    private var activeClientId: String? = null

    private val imageSeq = AtomicInteger(0)
    private val expectedAudioSeq = AtomicInteger(-1)
    private val audioRateWindowStartMs = AtomicLong(0L)
    private val audioWindowFrames = AtomicLong(0L)
    private val audioWindowBytes = AtomicLong(0L)
    private val hadPriorConnection = AtomicBoolean(false)
    private val rttSamples = ArrayDeque<Long>()

    private val _telemetry = MutableStateFlow(LinkTelemetrySnapshot(port = initialPort))
    val telemetry: StateFlow<LinkTelemetrySnapshot> = _telemetry.asStateFlow()

    private val _capabilities = MutableStateFlow<BridgeCapabilities?>(null)
    val capabilities: StateFlow<BridgeCapabilities?> = _capabilities.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfoModel?>(null)
    val deviceInfo: StateFlow<DeviceInfoModel?> = _deviceInfo.asStateFlow()

    private val _inputEvents = MutableSharedFlow<InputEventModel>(extraBufferCapacity = 64)
    val inputEvents: SharedFlow<InputEventModel> = _inputEvents.asSharedFlow()

    private val _lifecycleEvents = MutableSharedFlow<LifecycleEventModel>(extraBufferCapacity = 32)
    val lifecycleEvents: SharedFlow<LifecycleEventModel> = _lifecycleEvents.asSharedFlow()

    private val _imuEvents = MutableSharedFlow<ImuSampleModel>(extraBufferCapacity = 64)
    val imuEvents: SharedFlow<ImuSampleModel> = _imuEvents.asSharedFlow()

    private val _audioFrames = MutableSharedFlow<AudioPcmPacket>(extraBufferCapacity = 128)
    val audioFrames: SharedFlow<AudioPcmPacket> = _audioFrames.asSharedFlow()

    private val _sessionSelectEvents = MutableSharedFlow<SessionSelectEvent>(extraBufferCapacity = 16)
    val sessionSelectEvents: SharedFlow<SessionSelectEvent> = _sessionSelectEvents.asSharedFlow()

    private val _returnLauncherEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val returnLauncherEvents: SharedFlow<Unit> = _returnLauncherEvents.asSharedFlow()

    val boundPort: Int
        get() = server?.boundPort ?: configuredPort

    val isConnected: Boolean
        get() = _telemetry.value.phase == LinkConnectionPhase.CONNECTED && activePeer != null

    @Synchronized
    fun start(port: Int = configuredPort) {
        if (server?.isRunning == true) return
        configuredPort = port
        val s = LocalLinkServer(
            port = port,
            listener = this,
            healthSupplier = {
                val t = _telemetry.value
                """{"status":"ok","service":"interface-connect","protocol":"${ProtocolVersion.CURRENT}","phase":"${t.phase.name}","port":${boundPort}}"""
            },
        )
        s.start()
        server = s
        _telemetry.value = _telemetry.value.copy(
            phase = LinkConnectionPhase.WAITING_FOR_LINK,
            port = s.boundPort,
            lastError = null,
        )
        onLog("Local link server listening on 127.0.0.1:${s.boundPort}")
        startHeartbeatLoop()
    }

    @Synchronized
    fun stop() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        failPendingRequests("Link server stopped")
        pendingAuthNonces.clear()
        activePeer = null
        activeClientId = null
        server?.stop()
        server = null
        _telemetry.value = _telemetry.value.copy(
            phase = LinkConnectionPhase.STOPPED,
            activePeerId = null,
            connectedSinceMs = null,
        )
        onLog("Local link server stopped")
    }

    fun onTokenRotated() {
        onLog("Pairing token rotated; disconnecting active link peer")
        activePeer?.close(4003, "pairing token rotated")
        server?.disconnectAll(4003, "pairing token rotated")
    }

    fun resetAudioStats() {
        expectedAudioSeq.set(-1)
        audioRateWindowStartMs.set(System.currentTimeMillis())
        audioWindowFrames.set(0L)
        audioWindowBytes.set(0L)
        _telemetry.value = _telemetry.value.copy(
            audioFramesRx = 0,
            audioBytesRx = 0,
            audioDroppedFrames = 0,
            audioFramesPerSec = 0.0,
            audioBytesPerSec = 0.0,
        )
    }

    override fun onPeerConnected(peer: LocalLinkServer.PeerSocket) {
        val nonceBytes = ByteArray(16)
        random.nextBytes(nonceBytes)
        val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
        pendingAuthNonces[peer.peerId] = nonce

        _telemetry.value = _telemetry.value.copy(
            phase = LinkConnectionPhase.AUTHENTICATING,
            lastError = null,
        )

        val challenge = WireEnvelope(
            type = EnvelopeType.evt,
            method = ProtocolMethods.AUTH_CHALLENGE,
            payload = ProtocolJson.codec.encodeToJsonElement(
                AuthChallengePayload(
                    nonce = nonce,
                    protocolVersion = ProtocolVersion.CURRENT,
                ),
            ),
        )
        peer.sendText(ProtocolJson.codec.encodeToString(challenge))
        onLog("Peer connected (${peer.remoteAddress}), sent HMAC challenge")
    }

    override fun onTextMessage(peer: LocalLinkServer.PeerSocket, text: String) {
        val env = runCatching { ProtocolJson.codec.decodeFromString<WireEnvelope>(text) }.getOrNull()
        if (env == null) {
            updateTelemetry { it.copy(controlMessagesDropped = it.controlMessagesDropped + 1) }
            onLog("Dropped malformed JSON frame from ${peer.peerId}")
            return
        }
        updateTelemetry { it.copy(controlMessagesRx = it.controlMessagesRx + 1) }

        if (env.type == EnvelopeType.req && env.method == ProtocolMethods.AUTH_HELLO) {
            handleAuthHello(peer, env)
            return
        }

        if (peer != activePeer) {
            sendErrorResponse(
                peer,
                env.id,
                ProtocolError(ProtocolErrorCode.AUTH_FAILED, "Unauthenticated peer"),
            )
            peer.close(4001, "unauthenticated")
            return
        }

        when (env.type) {
            EnvelopeType.res -> {
                val reqId = env.id ?: return
                pendingRequests.remove(reqId)?.complete(env)
            }
            EnvelopeType.pong -> {
                val reqId = env.id ?: return
                pendingRequests.remove(reqId)?.complete(env)
            }
            EnvelopeType.ping -> {
                val pong = WireEnvelope(
                    type = EnvelopeType.pong,
                    id = env.id,
                    ts = System.currentTimeMillis(),
                    payload = env.payload,
                )
                sendEnvelope(peer, pong)
            }
            EnvelopeType.evt -> handlePeerEvent(env)
            EnvelopeType.req -> handlePeerRequest(peer, env)
        }
    }

    override fun onBinaryMessage(peer: LocalLinkServer.PeerSocket, bytes: ByteArray) {
        if (peer != activePeer) {
            onLog("Rejected binary frame from unauthenticated peer")
            return
        }
        val frame = runCatching { BinaryFrameCodec.decode(bytes) }.getOrNull()
        if (frame == null) {
            updateTelemetry { it.copy(audioDroppedFrames = it.audioDroppedFrames + 1) }
            return
        }
        if (frame.kind == BinaryFrameKind.AUDIO_PCM) {
            val prevExpected = expectedAudioSeq.getAndSet((frame.seq + 1) and 0xFFFF)
            var droppedDelta = 0L
            if (prevExpected >= 0 && frame.seq != prevExpected) {
                droppedDelta = ((frame.seq - prevExpected) and 0xFFFF).toLong().coerceAtMost(1000)
            }
            val now = System.currentTimeMillis()
            val windowStart = audioRateWindowStartMs.get().let { if (it == 0L) now else it }
            audioRateWindowStartMs.compareAndSet(0L, now)
            val wFrames = audioWindowFrames.incrementAndGet()
            val wBytes = audioWindowBytes.addAndGet(frame.payload.size.toLong())
            val elapsedSec = ((now - windowStart).coerceAtLeast(100L)) / 1000.0
            if (now - windowStart >= 2000L) {
                audioRateWindowStartMs.set(now)
                audioWindowFrames.set(0L)
                audioWindowBytes.set(0L)
            }
            updateTelemetry {
                it.copy(
                    audioFramesRx = it.audioFramesRx + 1,
                    audioBytesRx = it.audioBytesRx + frame.payload.size,
                    audioDroppedFrames = it.audioDroppedFrames + droppedDelta,
                    audioFramesPerSec = wFrames / elapsedSec,
                    audioBytesPerSec = wBytes / elapsedSec,
                )
            }
            _audioFrames.tryEmit(
                AudioPcmPacket(
                    pcmBytes = frame.payload,
                    seq = frame.seq,
                    timestampMs = now,
                    fromGlasses = frame.channelId == 0x01.toByte(),
                ),
            )
        }
    }

    override fun onPeerDisconnected(peer: LocalLinkServer.PeerSocket, reason: String) {
        pendingAuthNonces.remove(peer.peerId)
        if (peer == activePeer) {
            activePeer = null
            activeClientId = null
            failPendingRequests("Interface Link disconnected: $reason")
            val nextPhase = if (server?.isRunning == true) {
                LinkConnectionPhase.RECONNECTING
            } else {
                LinkConnectionPhase.STOPPED
            }
            _telemetry.value = _telemetry.value.copy(
                phase = nextPhase,
                activePeerId = null,
                connectedSinceMs = null,
                lastError = reason,
            )
            onLog("Interface Link disconnected: $reason")
        }
    }

    private fun handleAuthHello(peer: LocalLinkServer.PeerSocket, env: WireEnvelope) {
        val nonce = pendingAuthNonces.remove(peer.peerId)
        val payload = env.payload?.let {
            runCatching { ProtocolJson.codec.decodeFromJsonElement<AuthHelloPayload>(it) }.getOrNull()
        }
        if (nonce == null || payload == null) {
            sendErrorResponse(peer, env.id, ProtocolError(ProtocolErrorCode.AUTH_FAILED, "Invalid auth.hello payload"))
            peer.close(4001, "invalid auth")
            return
        }

        val negotiated = ProtocolVersion.negotiate(payload.protocolVersion)
        if (negotiated == null) {
            sendErrorResponse(
                peer,
                env.id,
                ProtocolError(
                    ProtocolErrorCode.VERSION_MISMATCH,
                    "Unsupported protocol version ${payload.protocolVersion}; expected ${ProtocolVersion.CURRENT}",
                ),
            )
            peer.close(4002, "version mismatch")
            return
        }

        val token = tokenProvider()
        val verified = HmacAuth.verifyChallenge(
            token = token,
            nonce = nonce,
            protocolVersion = payload.protocolVersion,
            clientId = payload.clientId,
            proofHex = payload.proof,
        )
        if (!verified) {
            _telemetry.value = _telemetry.value.copy(
                phase = LinkConnectionPhase.WAITING_FOR_LINK,
                lastError = "Authentication failed: invalid pairing token",
            )
            sendErrorResponse(peer, env.id, ProtocolError(ProtocolErrorCode.AUTH_FAILED, "Invalid pairing token"))
            peer.close(4001, "auth failed")
            onLog("Rejected peer ${peer.remoteAddress}: invalid pairing token")
            return
        }

        val previous = activePeer
        if (previous != null && previous != peer) {
            previous.close(4000, "superseded by newer Interface Link connection")
        }

        activePeer = peer
        activeClientId = payload.clientId
        _capabilities.value = payload.capabilities
        if (payload.deviceInfo != null) {
            _deviceInfo.value = payload.deviceInfo
        }

        val isReconnect = hadPriorConnection.getAndSet(true)
        val now = System.currentTimeMillis()
        _telemetry.value = _telemetry.value.copy(
            phase = LinkConnectionPhase.CONNECTED,
            protocolVersion = negotiated,
            activePeerId = payload.clientId,
            connectedSinceMs = now,
            reconnectCount = if (isReconnect) _telemetry.value.reconnectCount + 1 else _telemetry.value.reconnectCount,
            lastError = null,
        )

        val welcome = WireEnvelope(
            type = EnvelopeType.res,
            id = env.id,
            method = ProtocolMethods.AUTH_WELCOME,
            payload = ProtocolJson.codec.encodeToJsonElement(
                AuthWelcomePayload(
                    negotiatedVersion = negotiated,
                    peerId = peer.peerId,
                    serverTimeMs = now,
                ),
            ),
        )
        sendEnvelope(peer, welcome)
        onLog("Authenticated Interface Link (${payload.clientId}) on protocol v$negotiated")
    }

    private fun handlePeerEvent(env: WireEnvelope) {
        val payload = env.payload ?: return
        when (env.method) {
            ProtocolMethods.EVENT_INPUT -> {
                runCatching { ProtocolJson.codec.decodeFromJsonElement<InputEventModel>(payload) }
                    .onSuccess { _inputEvents.tryEmit(it) }
            }
            ProtocolMethods.EVENT_LIFECYCLE -> {
                runCatching { ProtocolJson.codec.decodeFromJsonElement<LifecycleEventModel>(payload) }
                    .onSuccess { _lifecycleEvents.tryEmit(it) }
            }
            ProtocolMethods.EVENT_DEVICE_STATUS -> {
                runCatching { ProtocolJson.codec.decodeFromJsonElement<DeviceStatusModel>(payload) }
                    .onSuccess { status ->
                        val cur = _deviceInfo.value ?: DeviceInfoModel()
                        _deviceInfo.value = cur.copy(
                            serialNumber = status.serialNumber.ifBlank { cur.serialNumber },
                            status = status,
                        )
                    }
            }
            ProtocolMethods.EVENT_IMU -> {
                runCatching { ProtocolJson.codec.decodeFromJsonElement<ImuSampleModel>(payload) }
                    .onSuccess { _imuEvents.tryEmit(it) }
            }
            ProtocolMethods.SESSION_SELECT -> {
                runCatching { ProtocolJson.codec.decodeFromJsonElement<SessionSelectEvent>(payload) }
                    .onSuccess { _sessionSelectEvents.tryEmit(it) }
            }
            ProtocolMethods.SESSION_RETURN_LAUNCHER -> {
                _returnLauncherEvents.tryEmit(Unit)
            }
        }
    }

    private fun handlePeerRequest(peer: LocalLinkServer.PeerSocket, env: WireEnvelope) {
        sendErrorResponse(
            peer,
            env.id,
            ProtocolError(ProtocolErrorCode.INVALID_PAYLOAD, "Unknown peer request method ${env.method}"),
        )
    }

    suspend fun pingRttMs(timeoutMs: Long = 3000L): Result<Long> {
        val peer = activePeer ?: return Result.failure(IllegalStateException("Interface Link not connected"))
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<WireEnvelope>()
        pendingRequests[reqId] = deferred
        val sentNs = System.nanoTime()
        val sent = sendEnvelope(
            peer,
            WireEnvelope(type = EnvelopeType.ping, id = reqId, ts = System.currentTimeMillis()),
        )
        if (!sent) {
            pendingRequests.remove(reqId)
            return Result.failure(IllegalStateException("Failed to send ping"))
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
            val rttMs = ((System.nanoTime() - sentNs) / 1_000_000L).coerceAtLeast(0L)
            recordRtt(rttMs)
            Result.success(rttMs)
        } catch (e: Exception) {
            pendingRequests.remove(reqId)
            Result.failure(e)
        }
    }

    suspend fun renderPage(layout: PageLayout): Result<Unit> =
        sendRequest(ProtocolMethods.DISPLAY_RENDER_PAGE, ProtocolJson.codec.encodeToJsonElement(layout)).map { Unit }

    suspend fun updateText(upgrade: TextUpgradeSpec): Result<Unit> =
        sendRequest(ProtocolMethods.DISPLAY_UPDATE_TEXT, ProtocolJson.codec.encodeToJsonElement(upgrade)).map { Unit }

    suspend fun showLauncher(apps: List<LauncherAppItem>, activePackage: String?): Result<Unit> =
        sendRequest(
            ProtocolMethods.DISPLAY_SHOW_LAUNCHER,
            buildJsonObject {
                put("apps", ProtocolJson.codec.encodeToJsonElement(apps))
                if (activePackage != null) put("activePackage", activePackage)
            },
        ).map { Unit }

    suspend fun syncLauncherApps(apps: List<LauncherAppItem>, activePackage: String?): Result<Unit> =
        sendRequest(
            ProtocolMethods.LAUNCHER_SYNC,
            buildJsonObject {
                put("apps", ProtocolJson.codec.encodeToJsonElement(apps))
                if (activePackage != null) put("activePackage", activePackage)
            },
        ).map { Unit }

    suspend fun setAudioEnabled(enabled: Boolean): Result<Boolean> =
        sendRequest(
            ProtocolMethods.AUDIO_CONTROL,
            buildJsonObject {
                put("enabled", enabled)
                put("source", "glasses")
            },
        ).map { res ->
            res.payload?.jsonObject?.get("enabled")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: enabled
        }

    suspend fun setImuEnabled(enabled: Boolean, paceMs: Int = 500): Result<Boolean> =
        sendRequest(
            ProtocolMethods.IMU_CONTROL,
            buildJsonObject {
                put("enabled", enabled)
                put("paceMs", paceMs)
            },
        ).map { res ->
            res.payload?.jsonObject?.get("enabled")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: enabled
        }

    suspend fun queryDeviceInfo(): Result<DeviceInfoModel?> =
        sendRequest(ProtocolMethods.DEVICE_GET_INFO, null).map { res ->
            val el = res.payload ?: return@map null
            val info = runCatching { ProtocolJson.codec.decodeFromJsonElement<DeviceInfoModel>(el) }.getOrNull()
            if (info != null) _deviceInfo.value = info
            info
        }

    suspend fun triggerReconnectTest(delayMs: Long = 200L): Result<Unit> =
        sendRequest(
            ProtocolMethods.RECONNECT_TEST,
            buildJsonObject { put("delayMs", delayMs) },
        ).map { Unit }

    fun sendImageBinary(
        containerId: Int,
        containerName: String,
        encoding: ImageEncoding,
        imageBytes: ByteArray,
    ): Result<Unit> {
        val peer = activePeer ?: return Result.failure(IllegalStateException("Interface Link not connected"))
        val frame = BinaryFrameCodec.encodeImageData(
            containerId = containerId,
            containerName = containerName,
            encoding = encoding,
            imageBytes = imageBytes,
            seq = imageSeq.incrementAndGet() and 0xFFFF,
        )
        val ok = peer.sendBinary(frame)
        if (!ok) {
            return Result.failure(IllegalStateException("Failed to write binary image frame"))
        }
        updateTelemetry {
            it.copy(
                imageFramesTx = it.imageFramesTx + 1,
                imageBytesTx = it.imageBytesTx + frame.size,
            )
        }
        return Result.success(Unit)
    }

    private suspend fun sendRequest(
        method: String,
        payload: JsonElement?,
        timeoutMs: Long = 8000L,
    ): Result<WireEnvelope> {
        val peer = activePeer ?: return Result.failure(IllegalStateException("Interface Link not connected"))
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<WireEnvelope>()
        pendingRequests[reqId] = deferred
        val env = WireEnvelope(
            type = EnvelopeType.req,
            id = reqId,
            method = method,
            ts = System.currentTimeMillis(),
            payload = payload,
        )
        if (!sendEnvelope(peer, env)) {
            pendingRequests.remove(reqId)
            return Result.failure(IllegalStateException("Failed to send $method"))
        }
        return try {
            val response = withTimeout(timeoutMs) { deferred.await() }
            if (response.error != null) {
                Result.failure(ProtocolRemoteException(response.error!!))
            } else {
                Result.success(response)
            }
        } catch (e: Exception) {
            pendingRequests.remove(reqId)
            Result.failure(e)
        }
    }

    private fun sendEnvelope(peer: LocalLinkServer.PeerSocket, env: WireEnvelope): Boolean {
        val json = ProtocolJson.codec.encodeToString(env)
        val ok = peer.sendText(json)
        if (ok) {
            updateTelemetry { it.copy(controlMessagesTx = it.controlMessagesTx + 1) }
        } else {
            updateTelemetry { it.copy(controlMessagesDropped = it.controlMessagesDropped + 1) }
        }
        return ok
    }

    private fun sendErrorResponse(peer: LocalLinkServer.PeerSocket, id: String?, error: ProtocolError) {
        sendEnvelope(
            peer,
            WireEnvelope(
                type = EnvelopeType.res,
                id = id,
                ts = System.currentTimeMillis(),
                error = error,
            ),
        )
    }

    private fun recordRtt(rttMs: Long) {
        synchronized(rttSamples) {
            rttSamples.addLast(rttMs)
            if (rttSamples.size > 30) rttSamples.removeFirst()
            val min = rttSamples.minOrNull()
            val max = rttSamples.maxOrNull()
            val avg = rttSamples.average().toLong()
            updateTelemetry {
                it.copy(lastRttMs = rttMs, minRttMs = min, avgRttMs = avg, maxRttMs = max)
            }
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (server?.isRunning == true) {
                delay(5000L)
                if (isConnected) {
                    pingRttMs(3000L)
                }
            }
        }
    }

    private fun failPendingRequests(reason: String) {
        val keys = pendingRequests.keys.toList()
        for (k in keys) {
            pendingRequests.remove(k)?.completeExceptionally(IllegalStateException(reason))
        }
    }

    private inline fun updateTelemetry(transform: (LinkTelemetrySnapshot) -> LinkTelemetrySnapshot) {
        _telemetry.value = transform(_telemetry.value)
    }
}

class ProtocolRemoteException(val protocolError: ProtocolError) : Exception(
    "${protocolError.code}: ${protocolError.message}",
)

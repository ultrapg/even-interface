package com.eveninterface.connect.core

import com.eveninterface.connect.bridge.LinkSessionManager
import com.eveninterface.protocol.ImageContainerSpec
import com.eveninterface.protocol.ImageEncoding
import com.eveninterface.protocol.ImuSampleModel
import com.eveninterface.protocol.InputEventModel
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.ListContainerSpec
import com.eveninterface.protocol.ListItemSpec
import com.eveninterface.protocol.PageLayout
import com.eveninterface.protocol.ProtocolJson
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.TextContainerSpec
import com.eveninterface.protocol.TextUpgradeSpec
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
enum class DiagnosticStatus {
    NOT_RUN,
    RUNNING,
    PASS,
    FAIL,
    UNSUPPORTED,
    REQUIRES_USER_INTERACTION,
}

@Serializable
enum class DiagnosticTestId(val title: String) {
    CONNECTION("Connection"),
    HANDSHAKE("Protocol Handshake & Version"),
    RTT_LATENCY("Round-Trip Latency"),
    DEVICE_INFO("Device Info & Capabilities"),
    TEXT_RENDER("Text Rendering"),
    DISPLAY_UPDATE("Incremental Display Update"),
    LIST_RENDER("List & Layout Rendering"),
    IMAGE_RENDER("Image Rendering"),
    INPUT_MONITOR("Touch & R1 Input Monitor"),
    MICROPHONE_STREAM("Microphone Streaming"),
    SENSOR_IMU("IMU Sensor Monitor"),
    RECONNECT_STABILITY("Connection Stability & Reconnect"),
    AUDIO_THROUGHPUT("Audio & Event Throughput Stats"),
}

@Serializable
data class DiagnosticResultItem(
    val id: DiagnosticTestId,
    val title: String = id.title,
    val status: DiagnosticStatus = DiagnosticStatus.NOT_RUN,
    val summary: String = "Not run yet",
    val detail: String = "",
    val durationMs: Long? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class LiveMicMetrics(
    val active: Boolean = false,
    val rmsNormalized: Float = 0f,
    val rmsDbfs: Float = -60f,
    val peakNormalized: Float = 0f,
    val framesReceived: Long = 0,
    val droppedFrames: Long = 0,
    val bytesPerSec: Double = 0.0,
    val sampleRateHz: Int = 16000,
)

@Serializable
data class SanitizedDiagnosticReport(
    val generatedAtMs: Long,
    val appVersion: String,
    val protocolVersion: String,
    val linkPhase: LinkConnectionPhase,
    val deviceModel: String?,
    val maskedSerialNumber: String?,
    val batteryLevel: Int?,
    val capabilitiesSummary: String?,
    val results: List<DiagnosticResultItem>,
    val recentSanitizedLogs: List<String>,
)

/**
 * Real diagnostic test runner and live hardware monitor for Interface Connect.
 * Every result reflects actual responses from Interface Link & connected Even hardware —
 * never simulated passes.
 */
class DiagnosticsEngine(
    private val linkManager: LinkSessionManager,
    private val sessionCoordinator: SessionCoordinator,
    private val appVersion: String = "0.1.1",
    private val recentLogsProvider: () -> List<String> = { emptyList() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _results = MutableStateFlow(
        DiagnosticTestId.entries.map { DiagnosticResultItem(id = it) },
    )
    val results: StateFlow<List<DiagnosticResultItem>> = _results.asStateFlow()

    private val _isRunningAll = MutableStateFlow(false)
    val isRunningAll: StateFlow<Boolean> = _isRunningAll.asStateFlow()

    private val _recentInputEvents = MutableStateFlow<List<InputEventModel>>(emptyList())
    val recentInputEvents: StateFlow<List<InputEventModel>> = _recentInputEvents.asStateFlow()

    private val _latestImuSample = MutableStateFlow<ImuSampleModel?>(null)
    val latestImuSample: StateFlow<ImuSampleModel?> = _latestImuSample.asStateFlow()

    private val _imuMonitorActive = MutableStateFlow(false)
    val imuMonitorActive: StateFlow<Boolean> = _imuMonitorActive.asStateFlow()

    private val _liveMicMetrics = MutableStateFlow(LiveMicMetrics())
    val liveMicMetrics: StateFlow<LiveMicMetrics> = _liveMicMetrics.asStateFlow()

    private var micCollectorJob: Job? = null

    init {
        scope.launch {
            linkManager.inputEvents.collect { ev ->
                _recentInputEvents.value = (listOf(ev) + _recentInputEvents.value).take(25)
                updateResult(
                    DiagnosticTestId.INPUT_MONITOR,
                    DiagnosticStatus.PASS,
                    "Observed ${ev.gesture} from ${ev.source}",
                    "container=${ev.containerName ?: "-"} item=${ev.selectedItemName ?: ev.menuItemId ?: "-"}",
                )
            }
        }
        scope.launch {
            linkManager.imuEvents.collect { sample ->
                _latestImuSample.value = sample
                if (_imuMonitorActive.value) {
                    updateResult(
                        DiagnosticTestId.SENSOR_IMU,
                        DiagnosticStatus.PASS,
                        "Streaming IMU samples",
                        "x=${"%.3f".format(sample.x)}, y=${"%.3f".format(sample.y)}, z=${"%.3f".format(sample.z)}",
                    )
                }
            }
        }
    }

    suspend fun runAllTests() {
        if (_isRunningAll.value) return
        _isRunningAll.value = true
        try {
            runConnectionTest()
            runHandshakeTest()
            runRttLatencyTest()
            runDeviceInfoTest()
            runTextRenderTest()
            runDisplayUpdateTest()
            runListRenderTest()
            runImageRenderTest()
            evaluateInputMonitorTest()
            evaluateMicRequirementTest()
            runImuProbeTest()
            runReconnectStabilityTest()
            runThroughputSummaryTest()
        } finally {
            _isRunningAll.value = false
        }
    }

    suspend fun runSingleTest(id: DiagnosticTestId) {
        when (id) {
            DiagnosticTestId.CONNECTION -> runConnectionTest()
            DiagnosticTestId.HANDSHAKE -> runHandshakeTest()
            DiagnosticTestId.RTT_LATENCY -> runRttLatencyTest()
            DiagnosticTestId.DEVICE_INFO -> runDeviceInfoTest()
            DiagnosticTestId.TEXT_RENDER -> runTextRenderTest()
            DiagnosticTestId.DISPLAY_UPDATE -> runDisplayUpdateTest()
            DiagnosticTestId.LIST_RENDER -> runListRenderTest()
            DiagnosticTestId.IMAGE_RENDER -> runImageRenderTest()
            DiagnosticTestId.INPUT_MONITOR -> evaluateInputMonitorTest()
            DiagnosticTestId.MICROPHONE_STREAM -> evaluateMicRequirementTest()
            DiagnosticTestId.SENSOR_IMU -> runImuProbeTest()
            DiagnosticTestId.RECONNECT_STABILITY -> runReconnectStabilityTest()
            DiagnosticTestId.AUDIO_THROUGHPUT -> runThroughputSummaryTest()
        }
    }

    suspend fun startExplicitMicrophoneTest(): Result<Unit> {
        if (!linkManager.isConnected) {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.FAIL,
                "Cannot start mic test: Interface Link is disconnected",
            )
            return Result.failure(IllegalStateException("Interface Link not connected"))
        }
        val caps = linkManager.capabilities.value
        if (caps != null && !caps.supportsGlassesMic) {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.UNSUPPORTED,
                "Glasses microphone unsupported by active bridge",
            )
            return Result.failure(UnsupportedOperationException("Glasses mic unsupported"))
        }

        // Ensure a startup page exists on the glasses before enabling glasses mic
        runTextRenderTest()
        sessionCoordinator.setDiagnosticsMicOwner(true)
        linkManager.resetAudioStats()

        val res = linkManager.setAudioEnabled(true)
        if (res.isFailure) {
            sessionCoordinator.setDiagnosticsMicOwner(false)
            val err = res.exceptionOrNull()?.message ?: "audioControl(true) failed"
            updateResult(DiagnosticTestId.MICROPHONE_STREAM, DiagnosticStatus.FAIL, err)
            return Result.failure(res.exceptionOrNull()!!)
        }

        micCollectorJob?.cancel()
        var frameCount = 0L
        _liveMicMetrics.value = LiveMicMetrics(active = true)
        updateResult(
            DiagnosticTestId.MICROPHONE_STREAM,
            DiagnosticStatus.RUNNING,
            "Recording active (explicit user activation)",
            "Waiting for PCM frames…",
        )

        micCollectorJob = scope.launch {
            linkManager.audioFrames.collect { pkt ->
                frameCount++
                val (rms, peak) = computePcmLevels(pkt.pcmBytes)
                val dbfs = if (rms > 1e-5f) (20f * log10(rms)).coerceAtLeast(-60f) else -60f
                val tel = linkManager.telemetry.value
                _liveMicMetrics.value = LiveMicMetrics(
                    active = true,
                    rmsNormalized = rms,
                    rmsDbfs = dbfs,
                    peakNormalized = peak,
                    framesReceived = frameCount,
                    droppedFrames = tel.audioDroppedFrames,
                    bytesPerSec = tel.audioBytesPerSec,
                    sampleRateHz = pkt.sampleRate,
                )
                updateResult(
                    DiagnosticTestId.MICROPHONE_STREAM,
                    DiagnosticStatus.PASS,
                    "Streaming 16kHz PCM (${frameCount} frames, ${"%.1f".format(dbfs)} dBFS)",
                    "Dropped=${tel.audioDroppedFrames}, rate=${"%.0f".format(tel.audioBytesPerSec)} B/s",
                )
            }
        }
        return Result.success(Unit)
    }

    suspend fun stopExplicitMicrophoneTest() {
        micCollectorJob?.cancel()
        micCollectorJob = null
        linkManager.setAudioEnabled(false)
        sessionCoordinator.setDiagnosticsMicOwner(false)
        val prev = _liveMicMetrics.value
        _liveMicMetrics.value = prev.copy(active = false)
        if (prev.framesReceived > 0) {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.PASS,
                "Stopped cleanly after ${prev.framesReceived} PCM frames",
                "Dropped=${prev.droppedFrames}, rate=${"%.0f".format(prev.bytesPerSec)} B/s",
            )
        } else {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.REQUIRES_USER_INTERACTION,
                "Stopped with 0 PCM frames received (verify mic permission in Even App)",
            )
        }
        runThroughputSummaryTest()
    }

    suspend fun setImuMonitorEnabled(enabled: Boolean): Result<Unit> {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.SENSOR_IMU, DiagnosticStatus.FAIL, "Interface Link not connected")
            return Result.failure(IllegalStateException("Not connected"))
        }
        val res = linkManager.setImuEnabled(enabled, 300)
        if (res.isFailure) {
            _imuMonitorActive.value = false
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                DiagnosticStatus.FAIL,
                res.exceptionOrNull()?.message ?: "IMU control failed",
            )
            return Result.failure(res.exceptionOrNull()!!)
        }
        _imuMonitorActive.value = enabled
        if (!enabled) {
            val sample = _latestImuSample.value
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                if (sample != null) DiagnosticStatus.PASS else DiagnosticStatus.NOT_RUN,
                if (sample != null) "IMU stopped (last sample captured)" else "IMU monitor stopped",
            )
        }
        return Result.success(Unit)
    }

    fun exportSanitizedReport(): SanitizedDiagnosticReport {
        val tel = linkManager.telemetry.value
        val info = linkManager.deviceInfo.value
        val caps = linkManager.capabilities.value
        val maskedSn = info?.serialNumber?.takeIf { it.isNotBlank() }?.let { sn ->
            "****${sn.takeLast(4)}"
        }
        val capSummary = caps?.let {
            "canvas=${it.canvasWidth}x${it.canvasHeight}, depth=${it.colorDepthBits}bit, sdk=${it.evenHubSdkVersion}, sim=${it.simulatorMode}"
        }
        val sanitizedLogs = recentLogsProvider().map { line -> sanitizeText(line, info?.serialNumber) }
        return SanitizedDiagnosticReport(
            generatedAtMs = System.currentTimeMillis(),
            appVersion = appVersion,
            protocolVersion = tel.protocolVersion ?: ProtocolVersion.CURRENT,
            linkPhase = tel.phase,
            deviceModel = info?.model?.name,
            maskedSerialNumber = maskedSn,
            batteryLevel = info?.status?.batteryLevel,
            capabilitiesSummary = capSummary,
            results = _results.value,
            recentSanitizedLogs = sanitizedLogs,
        )
    }

    fun exportSanitizedReportJson(): String =
        ProtocolJson.codec.encodeToString(exportSanitizedReport())

    private fun sanitizeText(input: String, rawSerial: String?): String {
        var out = input
        if (!rawSerial.isNullOrBlank()) {
            out = out.replace(rawSerial, "****${rawSerial.takeLast(4)}")
        }
        // Redact any hex token >= 24 chars
        out = out.replace(Regex("\\b[0-9a-fA-F]{24,}\\b"), "[REDACTED_TOKEN]")
        return out
    }

    private fun runConnectionTest() {
        val tel = linkManager.telemetry.value
        if (linkManager.isConnected) {
            updateResult(
                DiagnosticTestId.CONNECTION,
                DiagnosticStatus.PASS,
                "Connected on 127.0.0.1:${tel.port}",
                "Peer=${tel.activePeerId ?: "unknown"}, reconnects=${tel.reconnectCount}",
            )
        } else {
            updateResult(
                DiagnosticTestId.CONNECTION,
                DiagnosticStatus.FAIL,
                "Link not connected (phase=${tel.phase})",
                tel.lastError ?: "Start Interface Link on glasses/phone and configure pairing token.",
            )
        }
    }

    private fun runHandshakeTest() {
        val tel = linkManager.telemetry.value
        if (!linkManager.isConnected || tel.protocolVersion == null) {
            updateResult(
                DiagnosticTestId.HANDSHAKE,
                DiagnosticStatus.FAIL,
                "No authenticated protocol session",
                tel.lastError ?: "Authenticate Interface Link first.",
            )
            return
        }
        val compatible = ProtocolVersion.isCompatible(tel.protocolVersion)
        updateResult(
            DiagnosticTestId.HANDSHAKE,
            if (compatible) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
            "Negotiated protocol v${tel.protocolVersion} (local v${ProtocolVersion.CURRENT})",
            "HMAC-SHA256 authenticated peer=${tel.activePeerId}",
        )
    }

    private suspend fun runRttLatencyTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.RTT_LATENCY, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        updateResult(DiagnosticTestId.RTT_LATENCY, DiagnosticStatus.RUNNING, "Measuring 5 ping/pong probes…")
        val samples = mutableListOf<Long>()
        val start = System.currentTimeMillis()
        for (i in 0 until 5) {
            val r = linkManager.pingRttMs(2500L)
            if (r.isFailure) {
                updateResult(
                    DiagnosticTestId.RTT_LATENCY,
                    DiagnosticStatus.FAIL,
                    "Ping probe ${i + 1}/5 failed: ${r.exceptionOrNull()?.message}",
                    durationMs = System.currentTimeMillis() - start,
                )
                return
            }
            samples.add(r.getOrThrow())
        }
        val min = samples.min()
        val max = samples.max()
        val avg = samples.average().toLong()
        val sorted = samples.sorted()
        val p95 = sorted[((sorted.size - 1) * 0.95).toInt()]
        updateResult(
            DiagnosticTestId.RTT_LATENCY,
            DiagnosticStatus.PASS,
            "avg=${avg}ms (min=${min}ms, p95=${p95}ms, max=${max}ms)",
            "Probes(ms)=${samples.joinToString(",")}",
            durationMs = System.currentTimeMillis() - start,
        )
    }

    private suspend fun runDeviceInfoTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.DEVICE_INFO, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val start = System.currentTimeMillis()
        val res = linkManager.queryDeviceInfo()
        val caps = linkManager.capabilities.value
        val dur = System.currentTimeMillis() - start
        if (res.isFailure) {
            updateResult(
                DiagnosticTestId.DEVICE_INFO,
                DiagnosticStatus.FAIL,
                res.exceptionOrNull()?.message ?: "device.getInfo failed",
                durationMs = dur,
            )
            return
        }
        val info = res.getOrNull()
        val snMasked = info?.serialNumber?.takeIf { it.isNotBlank() }?.let { "****${it.takeLast(4)}" } ?: "N/A"
        updateResult(
            DiagnosticTestId.DEVICE_INFO,
            DiagnosticStatus.PASS,
            "Model=${info?.model ?: "UNKNOWN"}, Status=${info?.status?.connectType ?: "NONE"}, Bat=${info?.status?.batteryLevel ?: "?"}%",
            "SN=$snMasked, canvas=${caps?.canvasWidth ?: 576}x${caps?.canvasHeight ?: 288}, sdk=${caps?.evenHubSdkVersion ?: "?"}",
            durationMs = dur,
        )
    }

    private suspend fun runTextRenderTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.TEXT_RENDER, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val start = System.currentTimeMillis()
        val layout = PageLayout(
            textContainers = listOf(
                TextContainerSpec(
                    containerId = 1,
                    containerName = "diagHdr",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 54,
                    borderWidth = 1,
                    borderColor = 10,
                    borderRadius = 4,
                    content = "INTERFACE DIAGNOSTICS",
                    textColor = 4,
                    isEventCapture = false,
                ),
                TextContainerSpec(
                    containerId = 2,
                    containerName = "diagBody",
                    x = 0,
                    y = 62,
                    width = 576,
                    height = 226,
                    content = "Text rendering test OK.\nTap or swipe to verify input events.",
                    textColor = 4,
                    isEventCapture = true,
                ),
            ),
        )
        val res = linkManager.renderPage(layout)
        val dur = System.currentTimeMillis() - start
        if (res.isSuccess) {
            updateResult(DiagnosticTestId.TEXT_RENDER, DiagnosticStatus.PASS, "Rendered 576x288 text layout (${dur}ms)", durationMs = dur)
        } else {
            updateResult(DiagnosticTestId.TEXT_RENDER, DiagnosticStatus.FAIL, res.exceptionOrNull()?.message ?: "Render failed", durationMs = dur)
        }
    }

    private suspend fun runDisplayUpdateTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.DISPLAY_UPDATE, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val start = System.currentTimeMillis()
        val res = linkManager.updateText(
            TextUpgradeSpec(
                containerId = 2,
                containerName = "diagBody",
                content = "Incremental textContainerUpgrade OK @ ${System.currentTimeMillis() % 100000}",
                textColor = 3,
            ),
        )
        val dur = System.currentTimeMillis() - start
        if (res.isSuccess) {
            updateResult(DiagnosticTestId.DISPLAY_UPDATE, DiagnosticStatus.PASS, "In-place text upgrade OK (${dur}ms)", durationMs = dur)
        } else {
            updateResult(DiagnosticTestId.DISPLAY_UPDATE, DiagnosticStatus.FAIL, res.exceptionOrNull()?.message ?: "Upgrade failed", durationMs = dur)
        }
    }

    private suspend fun runListRenderTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.LIST_RENDER, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val start = System.currentTimeMillis()
        val layout = PageLayout(
            textContainers = listOf(
                TextContainerSpec(
                    containerId = 1,
                    containerName = "diagListHdr",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 48,
                    borderWidth = 1,
                    borderColor = 8,
                    content = "DIAGNOSTIC LIST LAYOUT",
                    isEventCapture = false,
                ),
            ),
            listContainers = listOf(
                ListContainerSpec(
                    containerId = 2,
                    containerName = "diagList",
                    x = 0,
                    y = 56,
                    width = 576,
                    height = 232,
                    isEventCapture = true,
                    itemContainer = ListItemSpec(
                        items = listOf(
                            "1. Connection & Handshake",
                            "2. Display & Image",
                            "3. Temple & R1 Input",
                            "4. Audio & Sensors",
                        ),
                    ),
                ),
            ),
        )
        val res = linkManager.renderPage(layout)
        val dur = System.currentTimeMillis() - start
        if (res.isSuccess) {
            updateResult(DiagnosticTestId.LIST_RENDER, DiagnosticStatus.PASS, "Rendered 4-item native list (${dur}ms)", durationMs = dur)
        } else {
            updateResult(DiagnosticTestId.LIST_RENDER, DiagnosticStatus.FAIL, res.exceptionOrNull()?.message ?: "List render failed", durationMs = dur)
        }
    }

    private suspend fun runImageRenderTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.IMAGE_RENDER, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val start = System.currentTimeMillis()
        val width = 160
        val height = 80
        val layout = PageLayout(
            textContainers = listOf(
                TextContainerSpec(
                    containerId = 1,
                    containerName = "imgEvt",
                    x = 0,
                    y = 0,
                    width = 576,
                    height = 288,
                    content = "Image pattern 160x80",
                    isEventCapture = true,
                    zOrderIndex = 1,
                ),
            ),
            imageContainers = listOf(
                ImageContainerSpec(
                    containerId = 2,
                    containerName = "diagImg",
                    x = 208,
                    y = 104,
                    width = width,
                    height = height,
                    zOrderIndex = 2,
                ),
            ),
        )
        val pageRes = linkManager.renderPage(layout)
        if (pageRes.isFailure) {
            updateResult(
                DiagnosticTestId.IMAGE_RENDER,
                DiagnosticStatus.FAIL,
                pageRes.exceptionOrNull()?.message ?: "Image container setup failed",
                durationMs = System.currentTimeMillis() - start,
            )
            return
        }
        val pngBytes = generateGreyscalePatternPng(width, height)
        val sendRes = linkManager.sendImageBinary(2, "diagImg", ImageEncoding.PNG, pngBytes)
        val dur = System.currentTimeMillis() - start
        if (sendRes.isSuccess) {
            updateResult(
                DiagnosticTestId.IMAGE_RENDER,
                DiagnosticStatus.PASS,
                "Sent ${pngBytes.size}B 160x80 PNG via binary frame (${dur}ms)",
                durationMs = dur,
            )
        } else {
            updateResult(
                DiagnosticTestId.IMAGE_RENDER,
                DiagnosticStatus.FAIL,
                sendRes.exceptionOrNull()?.message ?: "Binary image send failed",
                durationMs = dur,
            )
        }
    }

    private fun evaluateInputMonitorTest() {
        val events = _recentInputEvents.value
        if (events.isNotEmpty()) {
            val latest = events.first()
            updateResult(
                DiagnosticTestId.INPUT_MONITOR,
                DiagnosticStatus.PASS,
                "Observed ${events.size} event(s); latest=${latest.gesture} (${latest.source})",
            )
        } else {
            updateResult(
                DiagnosticTestId.INPUT_MONITOR,
                DiagnosticStatus.REQUIRES_USER_INTERACTION,
                "Tap, double-tap, or swipe G2 temple or R1 ring to verify input events",
            )
        }
    }

    private fun evaluateMicRequirementTest() {
        val m = _liveMicMetrics.value
        if (m.active) {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.PASS,
                "Recording active (${m.framesReceived} frames)",
            )
        } else if (m.framesReceived > 0) {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.PASS,
                "Last run captured ${m.framesReceived} PCM frames",
            )
        } else {
            updateResult(
                DiagnosticTestId.MICROPHONE_STREAM,
                DiagnosticStatus.REQUIRES_USER_INTERACTION,
                "Explicit user activation required: press Start Microphone Test",
            )
        }
    }

    private suspend fun runImuProbeTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.SENSOR_IMU, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        val caps = linkManager.capabilities.value
        if (caps != null && (!caps.supportsImu || caps.simulatorMode)) {
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                DiagnosticStatus.UNSUPPORTED,
                if (caps.simulatorMode) "IMU unsupported in simulator mode" else "IMU capability absent",
            )
            return
        }
        val start = System.currentTimeMillis()
        val enableRes = linkManager.setImuEnabled(true, 200)
        if (enableRes.isFailure) {
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                DiagnosticStatus.FAIL,
                enableRes.exceptionOrNull()?.message ?: "imuControl(true) failed",
                durationMs = System.currentTimeMillis() - start,
            )
            return
        }
        val sample = withTimeoutOrNull(1800L) { linkManager.imuEvents.first() }
        linkManager.setImuEnabled(false, 200)
        val dur = System.currentTimeMillis() - start
        if (sample != null) {
            _latestImuSample.value = sample
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                DiagnosticStatus.PASS,
                "IMU sample received (${dur}ms)",
                "x=${"%.3f".format(sample.x)}, y=${"%.3f".format(sample.y)}, z=${"%.3f".format(sample.z)}",
                durationMs = dur,
            )
        } else {
            updateResult(
                DiagnosticTestId.SENSOR_IMU,
                DiagnosticStatus.UNSUPPORTED,
                "imuControl accepted but 0 IMU samples arrived within 1.8s (hardware required)",
                durationMs = dur,
            )
        }
    }

    private suspend fun runReconnectStabilityTest() {
        if (!linkManager.isConnected) {
            updateResult(DiagnosticTestId.RECONNECT_STABILITY, DiagnosticStatus.FAIL, "Not connected")
            return
        }
        updateResult(
            DiagnosticTestId.RECONNECT_STABILITY,
            DiagnosticStatus.RUNNING,
            "Triggering controlled disconnect & auto-reconnect…",
        )
        val beforeCount = linkManager.telemetry.value.reconnectCount
        val start = System.currentTimeMillis()
        val triggerRes = linkManager.triggerReconnectTest(150L)
        if (triggerRes.isFailure) {
            updateResult(
                DiagnosticTestId.RECONNECT_STABILITY,
                DiagnosticStatus.FAIL,
                triggerRes.exceptionOrNull()?.message ?: "Reconnect trigger failed",
                durationMs = System.currentTimeMillis() - start,
            )
            return
        }
        val recovered = withTimeoutOrNull(6000L) {
            linkManager.telemetry.first {
                it.phase == LinkConnectionPhase.CONNECTED && it.reconnectCount > beforeCount
            }
        }
        val dur = System.currentTimeMillis() - start
        if (recovered != null) {
            updateResult(
                DiagnosticTestId.RECONNECT_STABILITY,
                DiagnosticStatus.PASS,
                "Recovered in ${dur}ms (reconnect #${recovered.reconnectCount})",
                durationMs = dur,
            )
        } else {
            updateResult(
                DiagnosticTestId.RECONNECT_STABILITY,
                DiagnosticStatus.FAIL,
                "Link did not recover within 6000ms",
                durationMs = dur,
            )
        }
    }

    private fun runThroughputSummaryTest() {
        val t = linkManager.telemetry.value
        updateResult(
            DiagnosticTestId.AUDIO_THROUGHPUT,
            if (linkManager.isConnected || t.audioFramesRx > 0 || t.controlMessagesRx > 0) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
            "Audio RX=${t.audioFramesRx} frames (${t.audioDroppedFrames} dropped), Ctrl RX/TX=${t.controlMessagesRx}/${t.controlMessagesTx}",
            "Audio=${"%.1f".format(t.audioFramesPerSec)} fps (${"%.0f".format(t.audioBytesPerSec)} B/s), Img TX=${t.imageFramesTx}",
        )
    }

    private fun updateResult(
        id: DiagnosticTestId,
        status: DiagnosticStatus,
        summary: String,
        detail: String = "",
        durationMs: Long? = null,
    ) {
        _results.value = _results.value.map { item ->
            if (item.id == id) {
                item.copy(
                    status = status,
                    summary = summary,
                    detail = detail,
                    durationMs = durationMs,
                    updatedAtMs = System.currentTimeMillis(),
                )
            } else {
                item
            }
        }
    }

    private fun computePcmLevels(pcmBytes: ByteArray): Pair<Float, Float> {
        if (pcmBytes.size < 2) return 0f to 0f
        val count = pcmBytes.size / 2
        var sumSq = 0.0
        var peak = 0f
        for (i in 0 until count) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = kotlin.math.abs(sample / 32768f)
            if (norm > peak) peak = norm
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
        return rms to peak.coerceIn(0f, 1f)
    }

    /** Generates a clean 160x80 8-bit greyscale PNG test pattern (gradient + border + crosshairs). */
    internal fun generateGreyscalePatternPng(width: Int, height: Int): ByteArray {
        val raw = ByteArrayOutputStream((width + 1) * height)
        for (y in 0 until height) {
            raw.write(0) // PNG filter None
            for (x in 0 until width) {
                val border = x < 2 || y < 2 || x >= width - 2 || y >= height - 2
                val cross = x == width / 2 || y == height / 2
                val shade = when {
                    border -> 255
                    cross -> 220
                    ((x / 16) + (y / 16)) % 2 == 0 -> ((x * 255) / width)
                    else -> 32
                }
                raw.write(shade and 0xFF)
            }
        }
        val deflater = Deflater(Deflater.BEST_SPEED)
        deflater.setInput(raw.toByteArray())
        deflater.finish()
        val idat = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            idat.write(buf, 0, n)
        }
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        writePngChunk(out, "IHDR", ByteArray(13).apply {
            putIntBE(this, 0, width)
            putIntBE(this, 4, height)
            this[8] = 8 // 8-bit
            this[9] = 0 // Greyscale
        })
        writePngChunk(out, "IDAT", idat.toByteArray())
        writePngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val len = ByteArray(4).also { putIntBE(it, 0, data.size) }
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        val crcBytes = ByteArray(4).also { putIntBE(it, 0, crc) }
        out.write(len)
        out.write(typeBytes)
        out.write(data)
        out.write(crcBytes)
    }

    private fun putIntBE(dst: ByteArray, off: Int, v: Int) {
        dst[off] = ((v ushr 24) and 0xFF).toByte()
        dst[off + 1] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 3] = (v and 0xFF).toByte()
    }
}

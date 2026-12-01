package com.eveninterface.example.micmonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.eveninterface.sdk.InterfaceClient
import com.eveninterface.sdk.InterfacePermission
import com.eveninterface.sdk.InterfaceSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var client: InterfaceClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = InterfaceClient(this)
        setContent {
            MaterialTheme {
                MicMonitorScreen(client)
            }
        }
    }

    override fun onDestroy() {
        client.disconnect()
        super.onDestroy()
    }
}

@Composable
private fun MicMonitorScreen(client: InterfaceClient) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<InterfaceSession?>(null) }
    var micJob by remember { mutableStateOf<Job?>(null) }
    var recording by remember { mutableStateOf(false) }
    var rmsLevel by remember { mutableFloatStateOf(0f) }
    var frameCount by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("Tap Start Recording to explicitly open glasses microphone.") }

    fun stopRecording() {
        micJob?.cancel()
        micJob = null
        recording = false
        scope.launch {
            runCatching { session?.stopMicrophone() }
            runCatching { session?.updateText(2, "body", "Microphone stopped.") }
        }
        status = "Stopped immediately after $frameCount frames."
    }

    DisposableEffect(Unit) {
        onDispose {
            stopRecording()
            session?.close()
        }
    }

    Scaffold { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Microphone Monitor (Interface SDK)", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = if (recording) "RECORDING ACTIVE (16 kHz PCM) • $frameCount frames" else status,
                color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )

            LinearProgressIndicator(
                progress = { rmsLevel.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    enabled = !recording,
                    onClick = {
                        scope.launch {
                            runCatching {
                                client.connect()
                                client.registerApp("Mic Monitor")
                                val auth = client.requestPermissions(
                                    setOf(InterfacePermission.DISPLAY, InterfacePermission.MICROPHONE),
                                )
                                val needed = setOf(InterfacePermission.DISPLAY, InterfacePermission.MICROPHONE)
                                if (!auth.grantedPermissions.containsAll(needed)) {
                                    status = "Approve DISPLAY & MICROPHONE in Interface Connect first."
                                    return@launch
                                }
                                val s = session ?: client.openSession().also { session = it }
                                s.renderText("Listening…", title = "MIC MONITOR")
                                frameCount = 0L
                                recording = true
                                status = "Streaming PCM from G2 microphone…"
                                micJob = launch {
                                    s.startMicrophone().collect { frame ->
                                        frameCount++
                                        val level = frame.rmsAmplitude()
                                        rmsLevel = level
                                        if (frameCount % 8L == 0L) {
                                            val bars = (level * 14).toInt().coerceIn(0, 14)
                                            val meter = "█".repeat(bars) + "─".repeat(14 - bars)
                                            runCatching {
                                                s.updateText(2, "body", "MIC ON [$meter]\nFrames: $frameCount")
                                            }
                                        }
                                    }
                                }
                            }.onFailure {
                                recording = false
                                status = "Error: ${it.message}"
                            }
                        }
                    },
                ) {
                    Text("Start Recording")
                }

                OutlinedButton(
                    enabled = recording,
                    onClick = { stopRecording() },
                ) {
                    Text("Stop Recording")
                }
            }
        }
    }
}

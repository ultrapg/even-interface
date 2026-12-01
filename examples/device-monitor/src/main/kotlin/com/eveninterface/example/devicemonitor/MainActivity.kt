package com.eveninterface.example.devicemonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.eveninterface.sdk.DeviceInfo
import com.eveninterface.sdk.ImuPace
import com.eveninterface.sdk.ImuSample
import com.eveninterface.sdk.InterfaceClient
import com.eveninterface.sdk.InterfacePermission
import com.eveninterface.sdk.InterfaceSession
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var client: InterfaceClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = InterfaceClient(this)
        setContent {
            MaterialTheme {
                DeviceMonitorScreen(client)
            }
        }
    }

    override fun onDestroy() {
        client.disconnect()
        super.onDestroy()
    }
}

@Composable
private fun DeviceMonitorScreen(client: InterfaceClient) {
    val scope = rememberCoroutineScope()
    val connState by client.connectionState.collectAsState()
    val liveDevice by client.deviceInfo.collectAsState()
    val caps by client.capabilities.collectAsState()
    var session by remember { mutableStateOf<InterfaceSession?>(null) }
    var queriedInfo by remember { mutableStateOf<DeviceInfo?>(null) }
    var latestImu by remember { mutableStateOf<ImuSample?>(null) }
    var imuEnabled by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Tap Connect & Inspect") }

    Scaffold { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Device & Connection Monitor", style = MaterialTheme.typography.headlineSmall)
            Text("Service: ${connState.bindingState} • Link: ${connState.linkPhase}", fontFamily = FontFamily.Monospace)
            Text(status)

            val info = liveDevice ?: queriedInfo
            if (info != null) {
                val sn = info.serialNumber.takeIf { it.isNotBlank() }?.let { "****${it.takeLast(4)}" } ?: "N/A"
                Text(
                    text = "Model: ${info.model} | SN: $sn | Battery: ${info.status.batteryLevel ?: "?"}% | Wearing: ${info.status.isWearing}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (caps != null) {
                Text(
                    text = "Canvas ${caps!!.canvasWidth}x${caps!!.canvasHeight} • SDK ${caps!!.evenHubSdkVersion} • IMU=${caps!!.supportsImu}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (latestImu != null) {
                Text(
                    text = "IMU: x=${"%.3f".format(latestImu!!.x)} y=${"%.3f".format(latestImu!!.y)} z=${"%.3f".format(latestImu!!.z)}",
                    fontFamily = FontFamily.Monospace,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            client.connect()
                            client.registerApp("Device Monitor")
                            val auth = client.requestPermissions(
                                setOf(InterfacePermission.DEVICE_INFO, InterfacePermission.SENSORS),
                            )
                            if (!auth.grantedPermissions.contains(InterfacePermission.DEVICE_INFO)) {
                                status = "Approve DEVICE_INFO (and SENSORS) in Interface Connect."
                                return@launch
                            }
                            val s = session ?: client.openSession().also { session = it }
                            queriedInfo = s.getDeviceInfo()
                            status = "Monitoring device info."
                            launch {
                                s.sensorEvents.collect { latestImu = it }
                            }
                        }.onFailure { status = "Error: ${it.message}" }
                    }
                }) {
                    Text("Connect & Inspect")
                }

                OutlinedButton(
                    enabled = session != null,
                    onClick = {
                        scope.launch {
                            runCatching {
                                if (!imuEnabled) {
                                    session?.enableImu(ImuPace.P500)
                                    imuEnabled = true
                                } else {
                                    session?.disableImu()
                                    imuEnabled = false
                                }
                            }.onFailure { status = "IMU error: ${it.message}" }
                        }
                    },
                ) {
                    Text(if (imuEnabled) "Stop IMU" else "Start IMU")
                }
            }
        }
    }
}

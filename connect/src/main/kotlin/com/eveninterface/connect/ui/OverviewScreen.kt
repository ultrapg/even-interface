package com.eveninterface.connect.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eveninterface.connect.bridge.LinkTelemetrySnapshot
import com.eveninterface.protocol.DeviceInfoModel
import com.eveninterface.protocol.LinkConnectionPhase
import com.eveninterface.protocol.ProtocolVersion
import com.eveninterface.protocol.SessionStateModel

@Composable
fun OverviewScreen(
    telemetry: LinkTelemetrySnapshot,
    deviceInfo: DeviceInfoModel?,
    activeSessions: List<SessionStateModel>,
    micOwnerName: String?,
    pairingToken: String,
    tokenFingerprint: String,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onRotateToken: () -> Unit,
    onStopMic: () -> Unit,
    onReturnLauncher: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var revealToken by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (micOwnerName != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Microphone Active",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = "Streaming PCM from glasses for $micOwnerName",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    Button(onClick = onStopMic) {
                        Text("Stop Mic")
                    }
                }
            }
        }

        SectionHeader("Bridge Status")

        ListItem(
            headlineContent = { Text(phaseLabel(telemetry.phase)) },
            supportingContent = {
                Text(
                    buildString {
                        append("Loopback 127.0.0.1:${telemetry.port}")
                        if (telemetry.protocolVersion != null) {
                            append(" • Protocol v${telemetry.protocolVersion}")
                        }
                        if (telemetry.lastRttMs != null) {
                            append(" • RTT ${telemetry.lastRttMs} ms")
                        }
                    },
                )
            },
            trailingContent = {
                if (telemetry.phase == LinkConnectionPhase.STOPPED) {
                    Button(onClick = onStartService) { Text("Start") }
                } else {
                    OutlinedButton(onClick = onStopService) { Text("Stop") }
                }
            },
        )

        if (!telemetry.lastError.isNullOrBlank()) {
            Text(
                text = telemetry.lastError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SectionHeader("Even Hardware")

        ListItem(
            headlineContent = {
                Text(
                    if (deviceInfo != null) {
                        "${deviceInfo.model.name} (${deviceInfo.status.connectType.name})"
                    } else {
                        "No device reported yet"
                    },
                )
            },
            supportingContent = {
                if (deviceInfo != null) {
                    val sn = deviceInfo.serialNumber.takeIf { it.isNotBlank() }?.let { "****${it.takeLast(4)}" } ?: "N/A"
                    val bat = deviceInfo.status.batteryLevel?.let { "$it%" } ?: "N/A"
                    val wear = when (deviceInfo.status.isWearing) {
                        true -> "Wearing"
                        false -> "Not wearing"
                        null -> "Unknown"
                    }
                    Text("SN: $sn • Battery: $bat • $wear")
                } else {
                    Text("Connect Interface Link from the Even Realities app to inspect G2/R1 state.")
                }
            },
        )

        val displayOwner = activeSessions.firstOrNull { it.ownsDisplay }
        ListItem(
            headlineContent = { Text("Active Glasses Display") },
            supportingContent = {
                Text(displayOwner?.let { "${it.displayName} (${it.packageName})" } ?: "Interface Link Launcher")
            },
            trailingContent = {
                if (displayOwner != null) {
                    TextButton(onClick = onReturnLauncher) { Text("Launcher") }
                }
            },
        )

        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        SectionHeader("Local Pairing")

        ListItem(
            headlineContent = { Text("WebSocket Endpoint") },
            supportingContent = {
                Text(
                    text = "ws://127.0.0.1:${telemetry.port}${ProtocolVersion.LINK_PATH}",
                    fontFamily = FontFamily.Monospace,
                )
            },
            trailingContent = {
                TextButton(
                    onClick = {
                        copyToClipboard(
                            context,
                            "Interface Endpoint",
                            "ws://127.0.0.1:${telemetry.port}${ProtocolVersion.LINK_PATH}",
                        )
                    },
                ) { Text("Copy") }
            },
        )

        ListItem(
            headlineContent = { Text("Pairing Token") },
            supportingContent = {
                Column {
                    Text(
                        text = if (revealToken) pairingToken else "Fingerprint: $tokenFingerprint (hidden)",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (copiedNotice) {
                        Text(
                            text = "Copied pairing token to clipboard",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            trailingContent = {
                Row {
                    TextButton(onClick = { revealToken = !revealToken }) {
                        Text(if (revealToken) "Hide" else "Show")
                    }
                    TextButton(
                        onClick = {
                            copyToClipboard(context, "Interface Pairing Token", pairingToken)
                            copiedNotice = true
                        },
                    ) { Text("Copy") }
                }
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onRotateToken) {
                Text("Rotate Token")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
internal fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

private fun phaseLabel(phase: LinkConnectionPhase): String = when (phase) {
    LinkConnectionPhase.STOPPED -> "Service Stopped"
    LinkConnectionPhase.WAITING_FOR_LINK -> "Waiting for Interface Link"
    LinkConnectionPhase.AUTHENTICATING -> "Authenticating Peer"
    LinkConnectionPhase.CONNECTED -> "Connected"
    LinkConnectionPhase.RECONNECTING -> "Reconnecting"
    LinkConnectionPhase.ERROR -> "Error"
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}

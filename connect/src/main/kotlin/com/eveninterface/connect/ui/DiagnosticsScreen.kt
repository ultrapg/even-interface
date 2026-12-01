package com.eveninterface.connect.ui

import android.content.Intent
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.eveninterface.connect.core.DiagnosticResultItem
import com.eveninterface.connect.core.DiagnosticStatus
import com.eveninterface.connect.core.DiagnosticTestId
import com.eveninterface.connect.core.LiveMicMetrics
import com.eveninterface.protocol.ImuSampleModel
import com.eveninterface.protocol.InputEventModel

@Composable
fun DiagnosticsScreen(
    results: List<DiagnosticResultItem>,
    isRunningAll: Boolean,
    micMetrics: LiveMicMetrics,
    recentInputs: List<InputEventModel>,
    imuActive: Boolean,
    latestImu: ImuSampleModel?,
    onRunAll: () -> Unit,
    onRunSingle: (DiagnosticTestId) -> Unit,
    onStartMicTest: () -> Unit,
    onStopMicTest: () -> Unit,
    onToggleImuMonitor: (Boolean) -> Unit,
    exportReportJson: () -> String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onRunAll,
                enabled = !isRunningAll,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (isRunningAll) "Running…" else "Run All Tests")
            }
            OutlinedButton(
                onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_SUBJECT, "Interface Connect Diagnostics Report")
                        putExtra(Intent.EXTRA_TEXT, exportReportJson())
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Export Sanitized Report"))
                },
            ) {
                Text("Export Report")
            }
        }

        HorizontalDivider()
        SectionHeader("Interactive Hardware Tests")

        // Explicit user-activated Microphone Test
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Glasses Microphone Test",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = if (micMetrics.active) {
                            "RECORDING • ${"%.1f".format(micMetrics.rmsDbfs)} dBFS • ${micMetrics.framesReceived} frames (${micMetrics.droppedFrames} dropped)"
                        } else {
                            "Requires explicit user activation • 16 kHz PCM"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (micMetrics.active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (micMetrics.active) {
                    Button(onClick = onStopMicTest) { Text("Stop") }
                } else {
                    OutlinedButton(onClick = onStartMicTest) { Text("Start Mic") }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { micMetrics.rmsNormalized.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            )
            if (micMetrics.framesReceived > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Throughput: ${"%.0f".format(micMetrics.bytesPerSec)} B/s • Peak: ${"%.2f".format(micMetrics.peakNormalized)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        HorizontalDivider()

        // IMU Sensor Live Monitor
        ListItem(
            headlineContent = { Text("IMU Sensor Monitor") },
            supportingContent = {
                Text(
                    text = latestImu?.let {
                        "x=${"%.3f".format(it.x)}  y=${"%.3f".format(it.y)}  z=${"%.3f".format(it.z)}"
                    } ?: "Tap Start to poll G2 IMU samples",
                    fontFamily = FontFamily.Monospace,
                )
            },
            trailingContent = {
                OutlinedButton(onClick = { onToggleImuMonitor(!imuActive) }) {
                    Text(if (imuActive) "Stop" else "Start")
                }
            },
        )

        HorizontalDivider()

        // Touch & R1 Event Live Stream
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text("Touch & R1 Input Monitor", style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(4.dp))
            if (recentInputs.isEmpty()) {
                Text(
                    text = "No touch or ring events observed yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                recentInputs.take(5).forEach { ev ->
                    Text(
                        text = "${ev.source.name} -> ${ev.gesture.name}" +
                            (ev.selectedItemIndex?.let { " [item=$it]" } ?: "") +
                            (ev.menuItemId?.let { " [menu=$it]" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        HorizontalDivider()
        SectionHeader("Diagnostic Suite (${results.count { it.status == DiagnosticStatus.PASS }}/${results.size} passed)")

        results.forEach { item ->
            ListItem(
                headlineContent = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusChip(item.status)
                        Text(item.title, style = MaterialTheme.typography.bodyMedium)
                    }
                },
                supportingContent = {
                    Column {
                        Text(item.summary, style = MaterialTheme.typography.bodySmall)
                        if (item.detail.isNotBlank()) {
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                trailingContent = {
                    TextButton(
                        onClick = { onRunSingle(item.id) },
                        enabled = !isRunningAll,
                    ) {
                        Text("Run")
                    }
                },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun StatusChip(status: DiagnosticStatus) {
    val (bg, fg, label) = when (status) {
        DiagnosticStatus.PASS -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "PASS",
        )
        DiagnosticStatus.FAIL -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "FAIL",
        )
        DiagnosticStatus.UNSUPPORTED -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "UNSUP",
        )
        DiagnosticStatus.REQUIRES_USER_INTERACTION -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "ACTION",
        )
        DiagnosticStatus.RUNNING -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "RUN",
        )
        DiagnosticStatus.NOT_RUN -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "IDLE",
        )
    }

    Surface(color = bg, shape = MaterialTheme.shapes.extraSmall) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

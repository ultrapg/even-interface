package com.eveninterface.example.hellodisplay

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.eveninterface.sdk.ImageContainer
import com.eveninterface.sdk.ImageEncoding
import com.eveninterface.sdk.InterfaceClient
import com.eveninterface.sdk.InterfacePermission
import com.eveninterface.sdk.InterfaceSession
import com.eveninterface.sdk.PageLayout
import com.eveninterface.sdk.TextContainer
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var client: InterfaceClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = InterfaceClient(this)
        setContent {
            MaterialTheme {
                HelloDisplayScreen(client)
            }
        }
    }

    override fun onDestroy() {
        client.disconnect()
        super.onDestroy()
    }
}

@Composable
private fun HelloDisplayScreen(client: InterfaceClient) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<InterfaceSession?>(null) }
    var statusText by remember { mutableStateOf("Disconnected. Tap Connect & Render.") }
    var updateCount by remember { mutableIntStateOf(0) }

    Scaffold { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Hello Display (Interface SDK)", style = MaterialTheme.typography.headlineSmall)
            Text(statusText, style = MaterialTheme.typography.bodyMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            client.connect()
                            client.registerApp("Hello Display")
                            val auth = client.requestPermissions(setOf(InterfacePermission.DISPLAY))
                            if (!auth.grantedPermissions.contains(InterfacePermission.DISPLAY)) {
                                statusText = "Approve Hello Display & DISPLAY permission in Interface Connect, then tap again."
                                return@launch
                            }
                            val s = client.openSession()
                            session = s
                            s.renderPage(
                                PageLayout(
                                    textContainers = listOf(
                                        TextContainer(
                                            containerId = 1,
                                            containerName = "helloHdr",
                                            x = 0,
                                            y = 0,
                                            width = 576,
                                            height = 54,
                                            borderWidth = 1,
                                            content = "HELLO FROM ANDROID",
                                            isEventCapture = false,
                                            zOrderIndex = 1,
                                        ),
                                        TextContainer(
                                            containerId = 2,
                                            containerName = "helloBody",
                                            x = 0,
                                            y = 62,
                                            width = 400,
                                            height = 226,
                                            content = "Rendered natively via Interface SDK!",
                                            isEventCapture = true,
                                            zOrderIndex = 2,
                                        ),
                                    ),
                                    imageContainers = listOf(
                                        ImageContainer(
                                            containerId = 3,
                                            containerName = "badge",
                                            x = 416,
                                            y = 100,
                                            width = 120,
                                            height = 80,
                                            zOrderIndex = 3,
                                        ),
                                    ),
                                ),
                            )
                            s.renderImage(3, "badge", createCheckerPng(120, 80), ImageEncoding.PNG)
                            statusText = "Rendered Hello World + 120x80 badge on glasses."
                        }.onFailure { err ->
                            statusText = "Error: ${err.message}"
                        }
                    }
                }) {
                    Text("Connect & Render")
                }

                OutlinedButton(
                    enabled = session != null,
                    onClick = {
                        scope.launch {
                            updateCount++
                            runCatching {
                                session?.updateText(2, "helloBody", "In-place update #$updateCount OK")
                                statusText = "Sent flicker-free update #$updateCount"
                            }.onFailure { statusText = "Update failed: ${it.message}" }
                        }
                    },
                ) {
                    Text("Update Text")
                }
            }

            OutlinedButton(
                enabled = session != null,
                onClick = {
                    session?.close()
                    session = null
                    statusText = "Session closed."
                },
            ) {
                Text("Close Session")
            }
        }
    }
}

private fun createCheckerPng(width: Int, height: Int): ByteArray {
    val raw = ByteArrayOutputStream()
    for (y in 0 until height) {
        raw.write(0)
        for (x in 0 until width) {
            val border = x < 2 || y < 2 || x >= width - 2 || y >= height - 2
            val checker = ((x / 12) + (y / 12)) % 2 == 0
            raw.write(if (border || checker) 240 else 20)
        }
    }
    val deflater = Deflater(Deflater.BEST_SPEED).apply {
        setInput(raw.toByteArray())
        finish()
    }
    val idat = ByteArrayOutputStream()
    val buf = ByteArray(2048)
    while (!deflater.finished()) idat.write(buf, 0, deflater.deflate(buf))
    deflater.end()

    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(tag: String, data: ByteArray) {
        fun intBE(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val t = tag.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(t); update(data) }.value.toInt()
        out.write(intBE(data.size)); out.write(t); out.write(data); out.write(intBE(crc))
    }
    chunk("IHDR", byteArrayOf(0, 0, 0, width.toByte(), 0, 0, 0, height.toByte(), 8, 0, 0, 0, 0))
    chunk("IDAT", idat.toByteArray())
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}

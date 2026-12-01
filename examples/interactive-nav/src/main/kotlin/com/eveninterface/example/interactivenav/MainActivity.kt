package com.eveninterface.example.interactivenav

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.eveninterface.sdk.InputGesture
import com.eveninterface.sdk.InterfaceClient
import com.eveninterface.sdk.InterfacePermission
import com.eveninterface.sdk.InterfaceSession
import com.eveninterface.sdk.MenuItem
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var client: InterfaceClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = InterfaceClient(this)
        setContent {
            MaterialTheme {
                InteractiveNavScreen(client)
            }
        }
    }

    override fun onDestroy() {
        client.disconnect()
        super.onDestroy()
    }
}

@Composable
private fun InteractiveNavScreen(client: InterfaceClient) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<InterfaceSession?>(null) }
    var status by remember { mutableStateOf("Idle") }
    val events = remember { mutableStateListOf<String>() }
    val items = listOf("Briefing", "Tasks", "Timer", "Notes")
    var screenMode by remember { mutableStateOf("menu") }

    Scaffold { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Interactive Nav (G2 & R1)", style = MaterialTheme.typography.headlineSmall)
            Text(status, style = MaterialTheme.typography.bodyMedium)

            Button(onClick = {
                scope.launch {
                    runCatching {
                        client.connect()
                        client.registerApp("Interactive Nav")
                        val auth = client.requestPermissions(
                            setOf(InterfacePermission.DISPLAY, InterfacePermission.INPUT),
                        )
                        if (!auth.grantedPermissions.containsAll(setOf(InterfacePermission.DISPLAY, InterfacePermission.INPUT))) {
                            status = "Grant DISPLAY & INPUT permissions in Interface Connect."
                            return@launch
                        }
                        val s = client.openSession()
                        session = s
                        s.renderList(
                            items = items,
                            title = "INTERACTIVE NAV (G2 / R1)",
                            menuItems = listOf(MenuItem(1, "Reset Home")),
                        )
                        status = "List rendered. Tap items or use R1 ring!"

                        launch {
                            s.inputEvents.collect { ev ->
                                events.add(0, "${ev.source.name}: ${ev.gesture.name} idx=${ev.selectedItemIndex} menu=${ev.menuItemId}")
                                if (events.size > 30) events.removeAt(events.lastIndex)
                                when (ev.gesture) {
                                    InputGesture.LIST_SELECT -> {
                                        val chosen = items.getOrElse(ev.selectedItemIndex ?: 0) { "Item" }
                                        screenMode = "detail"
                                        s.renderText(
                                            content = "Opened: $chosen\n\nDouble-tap or Menu -> Reset Home to go back.",
                                            title = chosen.uppercase(),
                                            menuItems = listOf(MenuItem(1, "Reset Home")),
                                        )
                                    }
                                    InputGesture.DOUBLE_CLICK,
                                    InputGesture.MENU_CLICK,
                                    -> {
                                        if (screenMode == "detail" || ev.menuItemId == 1) {
                                            screenMode = "menu"
                                            s.renderList(
                                                items = items,
                                                title = "INTERACTIVE NAV (G2 / R1)",
                                                menuItems = listOf(MenuItem(1, "Reset Home")),
                                            )
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }.onFailure { status = "Error: ${it.message}" }
                }
            }) {
                Text("Start Interactive UI")
            }

            Text("Input Events:", style = MaterialTheme.typography.labelLarge)
            events.forEach { line ->
                Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

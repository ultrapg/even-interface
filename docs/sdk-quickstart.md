# Android SDK Quickstart

Add `:sdk` (or the published Maven artifact `com.eveninterface:interface-sdk:0.1.0`) to your Android app module's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.eveninterface:interface-sdk:0.1.0")
}
```

> `:sdk` bundles `<queries>` in its library manifest so Android 11+ package visibility for `com.eveninterface.connect` works automatically.

## Minimal Hello World Integration

```kotlin
val client = InterfaceClient(context)

suspend fun showOnGlasses() {
    // 1. Bind to Interface Connect (throws ConnectNotInstalledException if missing)
    client.connect()

    // 2. Register app metadata & request granular permissions
    client.registerApp(displayName = "My Glasses App")
    val auth = client.requestPermissions(setOf(InterfacePermission.DISPLAY, InterfacePermission.INPUT))
    if (!auth.grantedPermissions.contains(InterfacePermission.DISPLAY)) {
        // Prompt user to tap Approve in Interface Connect -> Apps
        return
    }

    // 3. Open an isolated session and render text
    client.openSession().use { session ->
        session.renderText("Hello from Android!", title = "MY APP")

        // 4. Flicker-free in-place update
        session.updateText(containerId = 2, containerName = "body", content = "Updated cleanly.")

        // 5. Observe temple / R1 ring events
        session.inputEvents.collect { event ->
            println("Gesture=${event.gesture} Source=${event.source}")
        }
    }
}
```

## Streaming Microphone Audio

```kotlin
// Only call after explicit user action!
val micJob = scope.launch {
    session.startMicrophone().collect { frame ->
        val rms = frame.rmsAmplitude() // 16 kHz, 16-bit signed LE mono PCM
    }
}
// Cancelling micJob automatically sends stopMicrophone() to Interface Connect.
```

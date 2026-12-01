# Platform Architecture

```
+------------------------------------------------------------------+
| Third-Party Android Apps (e.g. examples/hello-display)           |
|   -> Uses com.eveninterface:interface-sdk (Kotlin + Flow + AIDL) |
+-------------------------------+----------------------------------+
                                | Android Binder IPC (AIDL)
                                | Verified by Calling UID + Signing Cert
                                v
+------------------------------------------------------------------+
| Interface Connect (com.eveninterface.connect)                    |
|   - Foreground Service + Material 3 System Utility UI            |
|   - Explicit Per-App Authorization & Granular Permissions        |
|   - Display & Microphone Ownership + Session Isolation           |
|   - Built-in Diagnostics Suite (13 checks + sanitized export)    |
|   - Loopback Server (127.0.0.1:17420, HTTP /v1/health + WS)      |
+-------------------------------+----------------------------------+
                                | Local WebSocket (ws://127.0.0.1:17420/v1/link)
                                | HMAC-SHA256 Auth + JSON RPC + Binary Frames
                                v
+------------------------------------------------------------------+
| Interface Link (com.eveninterface.link)                          |
|   - Even Hub WebView Plugin (@evenrealities/even_hub_sdk 0.0.16) |
|   - Serialized Bridge Queue + One-Shot Startup Guard             |
|   - Minimalist 576x288 Glasses Launcher + Contextual Menu        |
+-------------------------------+----------------------------------+
                                | Official Even App Bridge -> BLE
                                v
+------------------------------------------------------------------+
| Even Realities G2 Glasses (576x288 4-bit green) & R1 Ring        |
+------------------------------------------------------------------+
```

## Design Principles

1. **Zero Bluetooth reverse-engineering**: All glasses access goes strictly through the official `@evenrealities/even_hub_sdk` inside Interface Link.
2. **Native Android IPC for third-party apps**: Third-party APKs bind to `com.eveninterface.action.CONNECT_SERVICE` via AIDL and never embed WebSockets, pairing tokens, or Even Hub packages.
3. **App logic lives on Android**: Interface Link stays thin — it renders the glasses launcher, forwards serialized display/audio/IMU calls, and routes temple/R1 events back to Interface Connect.
4. **Local-only transport**: No cloud backend, user accounts, or external servers are required.

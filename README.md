# Interface — Universal Native Android SDK for Even Realities G2 & R1

**Interface** is a native Android development platform for **Even Realities G2** smart glasses and the **R1** ring.
Users install **Interface Connect** on their Android smartphone and **Interface Link** on their glasses once. Any third-party Android application built with **Interface SDK** can then render on the G2 display, receive temple and ring input, read IMU/device status, and stream microphone audio over native Android IPC (AIDL/Binder) — without needing its own Even Hub web app or implementing Bluetooth or WebSockets.

## Monorepo Components

| Component | Path | Package / Artifact | Purpose |
|---|---|---|---|
| **Interface Connect** | [`connect/`](connect/) | `com.eveninterface.connect` | Native Android Jetpack Compose app, foreground service, security/permission manager, session router, local WebSocket bridge, and built-in hardware diagnostics |
| **Interface Link** | [`link/`](link/) | `com.eveninterface.link` (`.ehpk`) | Official Even Hub hardware bridge running in the Even Realities companion WebView |
| **Interface SDK** | [`sdk/`](sdk/) | `com.eveninterface:interface-sdk:0.1.1` | Public Kotlin + Coroutines/Flow Android library over AIDL/Binder |
| **Interface Protocol** | [`protocol/`](protocol/) | `com.eveninterface:interface-protocol:0.1.1` | Versioned v1.0 control & binary framing protocol + HMAC-SHA256 auth |
| **Examples** | [`examples/`](examples/) | 4 standalone Android APKs | Hello Display, Interactive Nav, Mic Monitor, Device Monitor |

## Previews

| Glasses Launcher (Connected) | App Display (Text & Image) |
|---|---|
| ![Glasses Launcher Connected](store-assets/evenhub/previews/01-glasses-launcher-connected.png) | ![App Display Text and Image](store-assets/evenhub/previews/02-glasses-app-hello-display.png) |

| Interactive List & Contextual Menu | Companion WebView (Loopback Bridge) |
|---|---|
| ![Interactive List](store-assets/evenhub/previews/03-glasses-interactive-list.png) | ![Companion WebView Connected](store-assets/evenhub/phone/01-phone-webview-connected.png) |

## Quick Links

- [GitHub Releases (Signed APKs, EHPK, SDK AAR/Maven)](https://github.com/ultrapg/even-interface/releases)
- [Privacy Policy](PRIVACY.md)

- [Platform Architecture](docs/architecture.md)
- [User Installation Guide](docs/installation.md)
- [Pairing Connect & Link](docs/pairing.md)
- [Built-in Hardware Testing](docs/diagnostics.md)
- [Android SDK Quickstart](docs/sdk-quickstart.md)
- [API Reference](docs/api-reference.md)
- [Protocol Specification v1.0](docs/protocol-spec.md)
- [Permissions & Session Handling](docs/permissions-and-sessions.md)
- [Local Development](docs/local-development.md)
- [Android Release Signing](docs/release-signing.md)
- [EHPK Packaging & Private Deployment](docs/ehpk-private-deployment.md)
- [Troubleshooting](docs/troubleshooting.md)
- [Known Platform Limitations](docs/limitations.md)

## Build & Test Commands

```bash
# Android / Kotlin tests, release APKs, and local Maven artifacts
./gradlew test assembleRelease :protocol:publishMavenPublicationToLocalRepoRepository :sdk:publishReleasePublicationToLocalRepoRepository

# Interface Link (TypeScript + Vite + Even Hub CLI)
cd link
npm ci
npm run typecheck
npm test
npm run build
evenhub pack app.json dist -o dist-pkg/interface-link-0.1.1.ehpk --sdk-ver 0.0.16 --json
```

## License

Licensed under the [Apache License, Version 2.0](LICENSE).

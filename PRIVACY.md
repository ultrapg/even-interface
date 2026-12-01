# Privacy Policy — Interface (Interface Link & Interface Connect)

**Last Updated:** 2026-12-01  
**Repository:** https://github.com/ultrapg/even-interface  
**License:** Apache License 2.0  

Interface is an open-source local Android development platform for Even Realities G2 smart glasses and the R1 ring. It is designed to operate entirely locally on your devices without cloud servers, user accounts, telemetry, or advertising.

## 1. Permissions Used by Interface Link (Even Hub)

Interface Link requests only the minimum Even Hub permissions declared in `link/app.json`:

- **`network` (`127.0.0.1:17420`, `localhost:17420`)**
  - Used strictly for local loopback HTTP/WebSocket communication with the **Interface Connect** Android app running on the same smartphone.
  - Connections are authenticated using a locally generated pairing token (`HMAC-SHA256` challenge-response).
  - Interface Link never initiates outbound internet connections, analytics pings, or cloud uploads.

- **`g2-microphone`**
  - Microphone audio streaming from the G2 glasses is disabled by default and requires explicit per-application `MICROPHONE` authorization in **Interface Connect** as well as explicit user/session activation.
  - While active, a persistent Android foreground notification is shown on the phone, and an instant stop control is available in both **Interface Connect** and **Interface Link**.
  - Audio frames (`16 kHz` PCM) are forwarded in-memory solely to the currently authorized active local session (or the local Diagnostics audio level meter).
  - Interface Connect and Interface Link **never** silently record, save to disk, log, transcribe remotely, or upload microphone audio.
  - If **Interface Connect** disconnects or exits, **Interface Link** immediately shuts down hardware audio capture.

## 2. Data Stored Locally on Your Device

- **Interface Link** persists only your local loopback endpoint URL (`ws://127.0.0.1:17420/v1/link`), pairing token, and bridge client ID in Even Hub local storage.
- **Interface Connect** persists locally in private Android app storage:
  - Approved/pending third-party Android app metadata, package names, and SHA-256 signing certificate digests (to detect app tampering).
  - Granular permission grants (`DISPLAY`, `INPUT`, `MICROPHONE`, `SENSORS`, `DEVICE_INFO`).
  - The locally generated pairing token.
- **Diagnostic Reports:** Exporting diagnostics in **Interface Connect -> Diagnostics** is entirely user-initiated and automatically sanitizes pairing tokens, secrets, and full hardware serial identifiers before sharing.

## 3. Third-Party Android Applications

Third-party Android apps that integrate **Interface SDK** run under their own package names and privacy policies. **Interface Connect** isolates sessions, treats third-party callers as untrusted until explicitly approved by you, and only grants access to the specific permissions you approve. You can revoke any app's permissions at any time inside **Interface Connect -> Apps**.

## 4. Contact & Source Code

All source code is publicly auditable at https://github.com/ultrapg/even-interface.  
For privacy questions or security reports, please open an issue at https://github.com/ultrapg/even-interface/issues.

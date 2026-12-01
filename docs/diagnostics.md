# Built-in Hardware Testing & Diagnostics

**Interface Connect** includes a dedicated **Diagnostics** tab that tests the full hardware bridge without installing any third-party Android apps.

## Diagnostic Suite (13 Checks)

| Check | What it verifies | Possible States |
|---|---|---|
| Connection | Active authenticated loopback WebSocket to Interface Link | `PASS`, `FAIL` |
| Protocol Handshake & Version | Negotiated protocol v1.0 compatibility | `PASS`, `FAIL` |
| Round-Trip Latency | 5 consecutive `ping`/`pong` probes (min/avg/p95/max ms) | `PASS`, `FAIL` |
| Device Info & Capabilities | Live `device.getInfo` query + canvas/SDK capabilities | `PASS`, `FAIL` |
| Text Rendering | 576×288 multi-container `createStartUpPageContainer`/`rebuildPageContainer` | `PASS`, `FAIL` |
| Incremental Display Update | Flicker-free `textContainerUpgrade` on container `diagBody` | `PASS`, `FAIL` |
| List & Layout Rendering | 4-item native scrollable `ListContainerProperty` | `PASS`, `FAIL` |
| Image Rendering | Generates 160×80 greyscale PNG and transmits over binary WS frame | `PASS`, `FAIL` |
| Touch & R1 Input Monitor | Live temple/R1 gesture capture | `REQUIRES_USER_INTERACTION` -> `PASS` on real input |
| Microphone Streaming | Explicit user Start/Stop only; live RMS dBFS, peak, throughput, dropped seqs | `REQUIRES_USER_INTERACTION`, `RUNNING`, `PASS`, `FAIL`, `UNSUPPORTED` |
| IMU Sensor Monitor | Polls `imuControl(true)` and awaits `IMU_DATA_REPORT` | `PASS`, `UNSUPPORTED`, `FAIL` |
| Connection Stability & Reconnect | Triggers `link.reconnectTest` and measures actual recovery time | `PASS`, `FAIL` |
| Audio & Event Throughput Stats | Real RX/TX frame counters, byte rate, and dropped-frame counters | `PASS`, `FAIL` |

## Microphone Safety Rules

- `Run All Tests` **never** starts the microphone automatically (`MICROPHONE_STREAM` reports `REQUIRES_USER_INTERACTION`).
- Press **Start Mic** manually to stream 16 kHz PCM from the G2 glasses microphone.
- A high-priority notification and red **Microphone Active** bar appear immediately; tapping **Stop** or **Stop Mic** halts capture immediately (`audioControl(false)`).
- Audio frames are only measured in memory for RMS dBFS/throughput and are never saved or uploaded.

## Exporting Sanitized Reports

Tap **Export Report** on the Diagnostics tab to share a JSON report via the Android share sheet. Pairing tokens are redacted (`[REDACTED_TOKEN]`) and hardware serial numbers are masked (`****<last4>`).

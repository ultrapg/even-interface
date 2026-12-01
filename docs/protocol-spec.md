# Interface Protocol Specification v1.0

Transport: **Authenticated RFC 6455 WebSocket** over loopback `ws://127.0.0.1:<port>/v1/link` (default port `17420`). Health endpoint: `GET http://127.0.0.1:<port>/v1/health` with `Access-Control-Allow-Origin: *` and `Access-Control-Allow-Private-Network: true`.

## 1. Handshake & Authentication

1. Interface Connect accepts a WebSocket connection and immediately sends an `auth.challenge` event with a 128-bit random hex `nonce` and `protocolVersion: "1.0"`.
2. Interface Link computes `proof = HMAC-SHA256(pairingToken, "$nonce:$protocolVersion:$clientId")` as lowercase hex and sends `auth.hello` with `clientId`, `protocolVersion`, `proof`, `capabilities`, and optional `deviceInfo`.
3. Interface Connect verifies `proof` in constant time (`MessageDigest.isEqual`) and negotiates `major.minor` compatibility (`ProtocolVersion.negotiate`). On mismatch or invalid token, it returns an error envelope and closes with `4001` (`AUTH_FAILED`) or `4002` (`VERSION_MISMATCH`).
4. On success, Interface Connect sends `auth.welcome` and syncs the authorized app launcher list (`launcher.sync`).

## 2. JSON Control Envelopes

```json
{
  "v": "1.0",
  "type": "req | res | evt | ping | pong",
  "id": "uuid-for-req-res-ping-pong",
  "method": "display.renderPage",
  "ts": 1700000000000,
  "payload": {},
  "error": { "code": "PERMISSION_DENIED", "message": "...", "retryable": false }
}
```

### Standard Methods

- Control RPCs (Connect -> Link): `display.renderPage`, `display.updateText`, `display.showLauncher`, `launcher.sync`, `audio.control`, `imu.control`, `device.getInfo`, `link.reconnectTest`.
- Events (Link -> Connect): `event.input`, `event.lifecycle`, `event.deviceStatus`, `event.imu`, `event.audioState`, `session.select`, `session.returnLauncher`.
- Heartbeats: `ping` / `pong` every 5 seconds with RTT measurement.

## 3. Binary Framing (`16-byte Big-Endian Header`)

Used for low-overhead PCM audio (Link -> Connect) and greyscale/PNG images (Connect -> Link):

| Offset | Size | Field | Description |
|---|---|---|---|
| `0` | 2 | `magic` | `0x45, 0x49` (`"EI"`) |
| `2` | 1 | `version` | `1` |
| `3` | 1 | `kind` | `0x01` = `AUDIO_PCM`, `0x02` = `IMAGE_DATA`, `0x03` = `FLOW_CONTROL` |
| `4` | 1 | `flags` | Audio format (`0x01` = 16 kHz 16-bit LE mono PCM) or `ImageEncoding` (`0=AUTO, 1=GRAY4, 2=GRAY8, 3=PNG`) |
| `5` | 1 | `channelId` | `0x01` glasses mic, `0x02` phone mic, or image container ID low byte |
| `6` | 2 | `seq` | `uint16` sequence number (used for dropped-frame detection) |
| `8` | 4 | `streamId` | `int32` stream or container ID |
| `12` | 4 | `payloadLength` | `int32` byte count (`<= 2 MiB`) |

`IMAGE_DATA` payload format: `containerId (int32 BE)` + `nameLen (uint16 BE)` + `containerName (UTF-8)` + raw image bytes.

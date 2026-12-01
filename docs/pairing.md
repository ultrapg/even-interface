# Pairing Interface Connect & Interface Link

Interface Link communicates with Interface Connect over an authenticated loopback WebSocket (`ws://127.0.0.1:17420/v1/link`).

## Pairing Steps

1. Open **Interface Connect** on your Android phone and stay on the **Overview** tab.
2. Under **Local Pairing**, tap **Copy** next to **Pairing Token** (a 48-character hex secret generated locally with `SecureRandom`).
3. Open **Interface Link** inside the Even Realities app.
4. On the phone-side WebView screen of Interface Link:
   - Verify **Local Endpoint** is `ws://127.0.0.1:17420/v1/link` (or your custom port if changed in Settings).
   - Paste the **Pairing Token** into the input field.
   - Tap **Save & Connect**.
5. Interface Link persists the configuration in Even Hub `localStorage` and runs an HMAC-SHA256 challenge-response handshake (`auth.challenge` -> `auth.hello` -> `auth.welcome`).
6. On success:
   - Interface Connect shows **Connected**, the negotiated protocol version (`1.0`), RTT latency, and your paired G2/R1 device status.
   - Your glasses display updates to **INTERFACE LINK • CONNECTED** with the list of authorized Android apps.

## Rotating the Pairing Token

Tap **Rotate Token** in **Interface Connect -> Overview** at any time. Interface Connect immediately disconnects the current WebSocket peer with close code `4003`; paste the new token into Interface Link to re-pair.

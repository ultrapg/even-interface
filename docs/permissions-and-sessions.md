# Permissions & Session Handling

## Untrusted Client Model

Interface Connect treats every third-party Android application binding to `InterfaceConnectService` as untrusted:

1. **Caller Identity Verification**: Every registration, permission request, session open, render, and microphone call verifies `Binder.getCallingUid()` against `PackageManager.getPackagesForUid()`. Spoofed `packageName` values are rejected.
2. **Signing Certificate Pinning**: Interface Connect records the SHA-256 digest of the caller's APK signing certificate (`GET_SIGNING_CERTIFICATES`). If an app's signing certificate changes, its authorization and granted permissions are automatically revoked and reset to `PENDING`.
3. **Explicit User Authorization**: Newly registered apps start in `PENDING` state with zero granted permissions. Attempting `openSession()` throws `NotAuthorizedException` until the user taps **Approve** in **Interface Connect -> Apps**.
4. **Granular Permissions**:
   - `DISPLAY`: Render pages, text upgrades, and images on the glasses.
   - `INPUT`: Receive G2 temple and R1 ring input events.
   - `MICROPHONE`: Activate and receive glasses 16 kHz PCM audio frames.
   - `SENSORS`: Enable and receive G2 IMU sensor samples.
   - `DEVICE_INFO`: Read battery, wearing status, model, and device status updates.

## Session Ownership & Cross-App Isolation

- Only **one session** owns the glasses display at a time. Opening or activating another app demotes the previous owner to `BACKGROUNDED` and automatically stops its microphone if active.
- Backgrounded sessions receive `DISPLAY_NOT_OWNED` if they attempt to render or start the microphone.
- Input events, IMU samples, and PCM audio frames are dispatched **only** to the active owner session's callback.
- If a client process crashes or is killed, `IBinder.linkToDeath` triggers immediate cleanup: the session closes, display ownership is released back to the Interface Link Launcher, and any active microphone/IMU stream is halted immediately.

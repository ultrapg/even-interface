# Troubleshooting

## Interface Link shows `WAITING_FOR_LINK` or `Unable to reach Interface Connect on 127.0.0.1`

- Ensure **Interface Connect** is open or its persistent foreground notification is active (`Bridge Status` is not `Service Stopped`).
- Verify the **Local Endpoint** in Interface Link matches the loopback port in **Interface Connect -> Settings** (default `ws://127.0.0.1:17420/v1/link`).
- Check **Interface Connect -> Overview** and re-copy the **Pairing Token** into Interface Link.

## `Authentication failed: invalid pairing token`

- A token rotation or stale `localStorage` entry caused a mismatch. Copy the current token from **Interface Connect -> Overview**, paste it into Interface Link, and tap **Save & Connect**.

## Third-party app gets `NotAuthorizedException` or `PermissionDeniedException`

- Open **Interface Connect -> Apps**. New apps start in **Pending Authorization**. Tap **Approve** and ensure the required permission chips (`display`, `input`, `microphone`, `sensors`, `device info`) are enabled.

## Glasses microphone stays active or cannot be started

- Tap **Stop Mic** in the foreground notification or **Overview** banner in Interface Connect, or open the contextual menu on the glasses (tap then long-press) and choose **Stop Mic** or **Launcher**.
- Confirm the `g2-microphone` permission was granted to Interface Link in the Even Realities phone app.

## Gradle fails with `does not provide the required capabilities: [JAVA_COMPILER]`

- Ensure `JAVA_HOME` points to a full JDK (including `javac`), not a JRE-only runtime.

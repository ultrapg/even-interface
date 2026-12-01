# User Installation Guide

## Prerequisites

- Android smartphone (Android 8.0 / API 26+) with the official **Even Realities** app installed and paired to your **Even Realities G2** glasses (and optional **R1** ring).
- **Developer Mode** enabled in the Even Realities app (for Private Build installation).

## Step 1: Install Interface Connect on Android

1. Download `interface-connect-0.1.0-release.apk` from the private GitHub release (or build locally with `./gradlew :connect:assembleRelease`).
2. Install the APK on your Android phone (`adb install interface-connect-0.1.0-release.apk` or tap the APK in your file manager).
3. Open **Interface Connect**, grant notification permission (Android 13+) so the persistent bridge and active-microphone status notifications remain visible, and confirm the **Bridge Status** shows `Waiting for Interface Link`.

## Step 2: Install Interface Link (Private Build) on Even Hub

Private builds are tied to your Even Hub developer account and are installed from the Even Realities phone app:

1. Open the **Even Realities** app on your smartphone.
2. Enable **Developer Mode** in the Even Hub tab if not already enabled.
3. Navigate to **Me -> Apps -> Private builds**.
4. Locate **Interface Link** (`com.eveninterface.link`) and tap **Install**.
5. Launch **Interface Link** from the phone app.

> **Note:** Per Even Hub policy, *Private builds* are launched from the phone app (`Me -> Apps -> Private builds`). Only *Beta* or *Public* builds appear directly in the glasses menu.

## Step 3: Optional Example Apps

Download any of the signed example APKs (`hello-display`, `interactive-nav`, `mic-monitor`, `device-monitor`), install them on your phone, and approve them inside **Interface Connect -> Apps**.

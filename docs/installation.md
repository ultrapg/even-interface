# User Installation Guide

## Prerequisites

- Android smartphone (Android 8.0 / API 26+) with the official **Even Realities** app installed and paired to your **Even Realities G2** glasses (and optional **R1** ring).
- **Developer Mode** enabled in the Even Realities app (only needed when installing Private Builds before public Even Hub Store availability).

## Step 1: Install Interface Connect on Android

1. Download `interface-connect-0.1.1-release.apk` from [GitHub Releases](https://github.com/ultrapg/even-interface/releases) (or build locally with `./gradlew :connect:assembleRelease`).
2. Install the APK on your Android phone (`adb install interface-connect-0.1.1-release.apk` or tap the APK in your file manager).
3. Open **Interface Connect**, grant notification permission (Android 13+) so the persistent bridge and active-microphone status notifications remain visible, and confirm the **Bridge Status** shows `Waiting for Interface Link`.

## Step 2: Install Interface Link on Even Hub

Install **Interface Link** from the **Even Hub Store** in the Even Realities app, or test Private Builds tied to your developer account:

1. Open the **Even Realities** app on your smartphone.
2. Either install **Interface Link** directly from Even Hub, or enable **Developer Mode** under the Even Hub tab and go to **Me -> Apps -> Private builds**.
3. Locate **Interface Link** (`com.eveninterface.link`) and tap **Install**.
4. Launch **Interface Link** from your phone app or glasses menu.

> **Note:** *Private builds* are launched from the phone app (`Me -> Apps -> Private builds`), while *Beta* / *Public* Store builds appear directly in the glasses menu.

## Step 3: Optional Example Apps

Download any of the signed example APKs (`hello-display`, `interactive-nav`, `mic-monitor`, `device-monitor`), install them on your phone, and approve them inside **Interface Connect -> Apps**.

Interface Link is the official Even Hub hardware bridge for Interface — the open-source, universal native Android SDK for Even Realities G2 smart glasses and the R1 ring.

Install Interface Link once on your glasses and pair it with the Interface Connect Android companion app. Any compatible native Android application built with Interface SDK can then interact with your glasses without needing its own Even Hub web app:

• Display & Layout: Render 576×288 text containers, scrollable lists, contextual menus, and 4-bit greyscale images with flicker-free incremental updates.
• Input & Launcher: Switch active Android apps directly from your glasses or R1 ring, and route temple touch and ring gestures to the active app.
• Telemetry: Inspect live device status (battery, charging, wearing state) and IMU motion sensor data.
• Audio: Stream 16 kHz microphone PCM audio only when explicitly authorized and started by you, with instant one-tap stop on both phone and glasses.

Privacy & Security by Design:
• 100% local loopback communication (127.0.0.1:17420) authenticated with an HMAC-SHA256 pairing token — no cloud relay, accounts, or analytics.
• Per-app approval and granular permissions managed in Interface Connect.
• Microphone audio is streamed in-memory only when active and never recorded, stored, or uploaded.

Source code, Interface Connect APK, Android SDK, examples, documentation, and privacy policy:
https://github.com/ultrapg/even-interface

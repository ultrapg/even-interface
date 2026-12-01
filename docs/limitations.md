# Known Platform Limitations

1. **Android Background WebView Lifecycle**: Interface Link runs inside the Even Realities companion app's Chromium WebView. Under Android memory pressure or prolonged screen-off states, Android may suspend the WebView, closing the loopback WebSocket and stopping active glasses microphone/IMU streams. Interface Link automatically reconnects on resume and stops hardware cleanly on disconnect.
2. **Private Build Launch Surface**: Per Even Hub platform rules, Private Builds are launched from **Me -> Apps -> Private builds** inside the Even Realities mobile app; the glasses-side app menu only lists Beta and Public builds.
3. **Display Hardware Constraints (Even G2)**:
   - Canvas is fixed at 576×288 px, 4-bit monochrome green (16 shades).
   - Max 12 containers per page (max 8 text/list, max 4 image).
   - Fixed firmware LVGL font (no custom font sizes, bold/italic, text alignment, or emoji).
   - Image updates over BLE take ~500–800 ms per full-screen refresh and must run serially.
4. **No Audio Output or Haptics**: Even G2 glasses and the R1 ring have no speaker or haptic actuator exposed through Even Hub SDK `0.0.16`.
5. **Simulator Coverage vs Physical Hardware**: The Even Hub Simulator (`0.9.5`) validates layout rendering, WebView UI, and basic tap/scroll events, but does not emit `onDeviceStatusChanged`, always reports `eventSource = 1` (right temple), and returns `null` for `imuData`. Physical G2 + R1 + Android phone validation is required for hardware BLE timing, R1 ring events, glasses microphone capture, and IMU streaming.

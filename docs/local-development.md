# Local Development

## Prerequisites

- JDK 17+ / 21+ / 25 (`javac` required; if using Android Studio's embedded JBR on Linux, export `JAVA_HOME=/var/lib/flatpak/app/com.google.AndroidStudio/current/active/files/extra/jbr`)
- Android SDK with `platforms;android-35` and `build-tools;35.0.0` (set `sdk.dir=...` in `local.properties`)
- Node.js 20.17+ / 22.13+ / 26+
- `@evenrealities/evenhub-cli` (`0.2.0`) and `@evenrealities/evenhub-simulator` (`0.9.5`)

## Running Android / Protocol / SDK Tests

```bash
./gradlew :protocol:test :sdk:testDebugUnitTest :connect:testDebugUnitTest
```

## Running Interface Link Locally

```bash
cd link
npm install
npm run typecheck
npm test
npm run build
```

## Testing with Even Hub Simulator

```bash
cd link
npm run preview -- --host 127.0.0.1 --port 4173 &
evenhub-simulator http://127.0.0.1:4173 --automation-port 9898
```

Verify the simulator framebuffer renders (`GET http://127.0.0.1:19898/api/screenshot/glasses`) and inspect console logs (`GET http://127.0.0.1:19898/api/console`).

#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
APKSIGNER="$(find "$ANDROID_SDK/build-tools" -name apksigner -type f | sort -V | tail -n 1)"

if [[ -z "$APKSIGNER" || ! -x "$APKSIGNER" ]]; then
  echo "ERROR: apksigner not found under $ANDROID_SDK/build-tools" >&2
  exit 1
fi

APKS=(
  "$ROOT_DIR/connect/build/outputs/apk/release/connect-release.apk"
  "$ROOT_DIR/examples/hello-display/build/outputs/apk/release/hello-display-release.apk"
  "$ROOT_DIR/examples/interactive-nav/build/outputs/apk/release/interactive-nav-release.apk"
  "$ROOT_DIR/examples/mic-monitor/build/outputs/apk/release/mic-monitor-release.apk"
  "$ROOT_DIR/examples/device-monitor/build/outputs/apk/release/device-monitor-release.apk"
)

for apk in "${APKS[@]}"; do
  if [[ ! -f "$apk" ]]; then
    echo "ERROR: Missing signed release APK: $apk" >&2
    exit 1
  fi
  echo "=== Verifying $(basename "$apk") ==="
  "$APKSIGNER" verify --verbose --print-certs "$apk"
done

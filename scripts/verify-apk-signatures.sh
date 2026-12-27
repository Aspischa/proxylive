#!/usr/bin/env bash
set -euo pipefail

APK="${1:?Usage: verify-apk-signatures.sh <apk> [android-sdk-root]}"
SDK_ROOT="${2:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}}"
if [[ ! -d "$SDK_ROOT/build-tools" ]]; then
  echo "Android build-tools directory not found: $SDK_ROOT/build-tools" >&2
  exit 1
fi
APKSIGNER="$(find "$SDK_ROOT/build-tools" -name apksigner -type f | sort -V | tail -n 1)"
if [[ -z "$APKSIGNER" || ! -x "$APKSIGNER" ]]; then
  echo "apksigner not found under $SDK_ROOT/build-tools" >&2
  exit 1
fi
if [[ ! -s "$APK" ]]; then
  echo "APK is missing or empty: $APK" >&2
  exit 1
fi

LOG="$(mktemp)"
trap 'rm -f "$LOG"' EXIT

if ! "$APKSIGNER" verify --verbose --print-certs "$APK" >"$LOG" 2>&1; then
  cat "$LOG"
  exit 1
fi
cat "$LOG"
grep -Eq 'Verified using v2 scheme .*true' "$LOG"
grep -Eq 'Verified using v3 scheme .*true' "$LOG"

# apksigner may report v1 as not applicable for minSdk 24 even when the
# JAR signature is present. Verify the legacy scheme explicitly as well.
if ! "$APKSIGNER" verify --min-sdk-version 23 --verbose "$APK" >"$LOG" 2>&1; then
  cat "$LOG"
  exit 1
fi
cat "$LOG"
grep -Eq 'Verified using v1 scheme .*true' "$LOG"
grep -Eq 'Verified using v2 scheme .*true' "$LOG"

echo "APK Signature Schemes v1, v2 and v3 verified"

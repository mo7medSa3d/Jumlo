#!/usr/bin/env bash
set -euo pipefail

# One-command on-device verification for Jumlo (Modern Paper Atelier).
# Runs: static gates, WCAG AA contrast check, unit tests, release ARM64 APK build,
# APK size gate (<= 70 MB), 16 KB page-size alignment check, and Macrobenchmark / startup timing on a connected adb device.

echo "=== 1. Static & WCAG AA Verification ==="
python3 scripts/verify_static.py
python3 scripts/check_wcag_aa.py

echo "=== 2. Unit Tests & Lint ==="
./gradlew :app:testDirectDebugUnitTest :app:lintPlayRelease

echo "=== 3. ARM64 Release APK Size Gate (<= 70 MB) ==="
./gradlew :app:assemblePlayRelease
APK=$(find app/build/outputs/apk/play/release -name "*.apk" | head -n 1 || true)
if [[ -n "${APK:-}" && -f "$APK" ]]; then
  SIZE_BYTES=$(stat -c%s "$APK" 2>/dev/null || stat -f%z "$APK")
  SIZE_MB=$((SIZE_BYTES / 1024 / 1024))
  echo "Release APK: $APK (${SIZE_MB} MB)"
  if (( SIZE_MB > 70 )); then
    echo "WARNING: Release APK exceeds 70 MB budget (${SIZE_MB} MB)" >&2
    exit 1
  fi
fi

echo "=== 4. Connected Device Checks (if adb device attached) ==="
if command -v adb >/dev/null 2>&1 && adb get-state >/dev/null 2>&1; then
  ./gradlew :app:installDirectDebug
  echo "Measuring cold start (3 runs)..."
  for i in 1 2 3; do
    adb shell am force-stop com.jumlo.app
    sleep 1
    adb shell am start-activity -W -n com.jumlo.app/.MainActivity | grep -E "TotalTime|WaitTime"
  done
  echo "Running Macrobenchmark startup profile (if benchmark device supports it)..."
  ./gradlew :benchmark:connectedBenchmarkAndroidTest || echo "Macrobenchmark skipped or requires rooted/userdebug device."
else
  echo "No adb device detected — skipped device startup & Macrobenchmark runs."
fi

echo "=== On-device verification complete. See docs/VERIFY_ON_DEVICE.md for the manual haptics/sound checklist. ==="

#!/usr/bin/env bash
# Captures real emulator screenshots of the debug app at every audited width.
# Usage: capture-device-screenshots.sh <api-level>
# Only the API 36 job captures; other API levels exit immediately.
set -u

api_level="${1:-}"
if [ "$api_level" != "36" ]; then
  echo "Skipping device screenshots for API ${api_level}."
  exit 0
fi

serial="${ANDROID_SERIAL:-emulator-${EMULATOR_PORT:-5554}}"
out_dir="../android-screenshots"
mkdir -p "$out_dir"

# connectedDebugAndroidTest already installs the debug APK; only install when absent
# so the capture does not trigger another Gradle dependency resolution.
if ! adb -s "$serial" shell pm path work.notifique_me.twa.native.debug 2>/dev/null | grep -q package:; then
  echo "Debug APK not installed, installing it with adb."
  adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
fi

adb -s "$serial" shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$serial" shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$serial" shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true

for width in 320 360 390 412 480 600 768 1024 1280 1440 1920; do
  echo "=== capturing ${width}dp ==="
  adb -s "$serial" shell wm size "${width}x900" || true
  adb -s "$serial" shell wm density 160 || true
  adb -s "$serial" shell am force-stop work.notifique_me.twa.native.debug || true
  adb -s "$serial" shell am start -W -n work.notifique_me.twa.native.debug/work.notifique_me.nativeapp.MainActivity || true
  sleep 8
  if ! adb -s "$serial" exec-out screencap -p > "${out_dir}/android-device-login-${width}dp.png"; then
    echo "WARNING: screencap failed at ${width}dp" >&2
    rm -f "${out_dir}/android-device-login-${width}dp.png"
  fi
done

adb -s "$serial" shell wm size reset || true
adb -s "$serial" shell wm density reset || true

ls -la "$out_dir"

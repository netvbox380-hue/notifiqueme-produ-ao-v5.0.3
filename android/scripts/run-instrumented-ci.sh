#!/usr/bin/env bash
set -uo pipefail

api_level="${1:?Usage: run-instrumented-ci.sh <api-level>}"
portrait_status=0
landscape_status=0
capture_status=0
restore_status=0
rotation_ready=0
size_override_ready=0
display_ready=0
activity_landscape_ready=0
wm_size_output=""
display_frames=""
serial="${ANDROID_SERIAL:-emulator-${EMULATOR_PORT:-5554}}"

# Run the complete Compose suite in the emulator's default portrait viewport.
timeout --signal=TERM --kill-after=30s 20m gradle --no-daemon --console=plain \
  -PnotifiqueMeApiOrigin=https://notifique-me.work \
  :app:connectedDebugAndroidTest || portrait_status=$?
adb shell logcat -d -t 4000 > ../android-portrait-logcat.txt 2>&1 || true
adb shell logcat -c || true

# Request the compact landscape viewport and verify both the size override and
# an API-compatible signal that the display or Activity is actually landscape.
adb shell settings put system accelerometer_rotation 0 || true
adb shell settings put system user_rotation 1 || true
adb shell wm size 640x320 || true
for attempt in $(seq 1 30); do
  wm_size_output="$(adb shell wm size 2>/dev/null || true)"
  if grep -Eq '(Override|Physical) size: 640x320' <<<"$wm_size_output"; then
    size_override_ready=1
  fi
  display_frames="$(adb shell dumpsys window displays 2>/dev/null || true)"
  if grep -Eq 'DisplayFrames w=640 h=320([[:space:]]|$)' <<<"$display_frames"; then
    display_ready=1
  fi
  if adb logcat -d 2>/dev/null | grep -Eq 'w640dp h[0-9]+dp .* land'; then
    activity_landscape_ready=1
  fi
  if [ "$size_override_ready" -eq 1 ] && { [ "$display_ready" -eq 1 ] || [ "$activity_landscape_ready" -eq 1 ]; }; then
    rotation_ready=1
    break
  fi
  sleep 1
done

if [ "$rotation_ready" -eq 1 ]; then
  # Run each Compose test method in its own instrumentation process. This
  # prevents Activity/ComposeTestRule state from leaking between methods when
  # the suite is relaunched against the compact landscape viewport.
  for test_method in \
    originalImageIsAttachedWithoutReencoding \
    rotatedFlippedCroppedImageWithShapesAndTextIsExportedAsSquarePng; do
    timeout --signal=TERM --kill-after=30s 10m gradle --no-daemon --console=plain \
      -PnotifiqueMeApiOrigin=https://notifique-me.work \
      -Pandroid.testInstrumentationRunnerArguments.class=work.notifique_me.nativeapp.NativeComposerImageEditorInstrumentationTest#"$test_method" \
      -Pandroid.testInstrumentationRunnerArguments.viewport=landscape \
      :app:connectedDebugAndroidTest || { landscape_status=$?; break; }
  done
else
  echo "Landscape 640x320 viewport did not become active within 30 seconds (size_override=$size_override_ready, display=$display_ready, activity_landscape=$activity_landscape_ready)." >&2
  echo "$wm_size_output" >&2
  echo "$display_frames" >&2
  landscape_status=1
fi

adb shell wm size reset || restore_status=$?
adb shell settings put system accelerometer_rotation 1 || restore_status=$?
bash scripts/capture-device-screenshots.sh "$api_level" || capture_status=$?

{
  echo "=== API level ==="
  echo "$api_level"
  echo "=== portrait instrumentation status ==="
  echo "$portrait_status"
  echo "=== landscape/short-viewport instrumentation status ==="
  echo "$landscape_status"
  echo "=== landscape viewport confirmed ==="
  echo "$rotation_ready"
  echo "=== 640x320 size override ready ==="
  echo "$size_override_ready"
  echo "=== display ready ==="
  echo "$display_ready"
  echo "=== Activity landscape ready ==="
  echo "$activity_landscape_ready"
  echo "=== display frames ==="
  adb shell dumpsys window displays
  echo "=== emulator serial ==="
  echo "$serial"
  echo "=== adb devices ==="
  adb devices -l
  echo "=== boot state ==="
  adb -s "$serial" shell getprop sys.boot_completed
  echo "=== recent emulator logcat ==="
  adb -s "$serial" logcat -d -t 4000
  echo "=== gradle processes ==="
  ps -ef | grep -E '[g]radle|[k]otlin|[a]apt' || true
  echo "=== screenshot capture status ==="
  echo "$capture_status"
  echo "=== emulator restore status ==="
  echo "$restore_status"
} > ../android-emulator-diagnostics.txt 2>&1

if [ "$portrait_status" -ne 0 ]; then
  exit "$portrait_status"
elif [ "$landscape_status" -ne 0 ]; then
  exit "$landscape_status"
elif [ "$restore_status" -ne 0 ]; then
  exit "$restore_status"
else
  exit "$capture_status"
fi

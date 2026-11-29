#!/bin/sh
# Emulator runtime check for the trim dialog and the MP4 trim export.
# Invoked as one line by android-emulator-runner (the action splits
# `script` on newlines). Drives the trim dialog with real injected
# drags inside TrimDialogTest and asserts from actual screen pixels
# that the preview follows the dragged handle (the 0.1.10 phone bug),
# then checks the MP4 trim's keyframe snap, playability and audio.
# Screenshots and the trimmed clip are pulled as evidence.
# No secrets, no signing.
set -eu

crash_forensics() {
  echo "== crash forensics: system/crash/kernel buffers (URL-stripped) ==" >&2
  adb shell 'logcat -d -b system -b crash -b kernel -t 400' 2>&1 | sed -E 's#https?://[^ ]*#[url]#g' | tail -120 >&2 || true
}

wait_ready() {
  secs="$1"
  deadline=$(( $(date +%s) + secs ))
  while :; do
    boot=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    pmok=$(adb shell pm path android 2>/dev/null | head -1)
    if [ "$boot" = "1" ] && [ -n "$pmok" ]; then
      echo "device ready (boot_completed=1, package service up)"
      return 0
    fi
    if [ "$(date +%s)" -ge "$deadline" ]; then
      echo "device not ready within ${secs}s (boot_completed='$boot', pm='$pmok')" >&2
      crash_forensics
      return 1
    fi
    if adb devices | awk 'NR>1 && $2=="offline" {found=1} END{exit !found}'; then
      echo "device transport offline; reconnecting" >&2
      if ! adb reconnect offline >/dev/null 2>&1; then
        adb kill-server >/dev/null 2>&1 || true
        adb start-server >/dev/null 2>&1 || true
      fi
    fi
    sleep 5
  done
}

install_pair_with_retry() {
  app_apk=app/build/outputs/apk/debug/app-debug.apk
  test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  for attempt in 1 2 3; do
    if adb install -r "$app_apk" && adb install -r "$test_apk"; then
      break
    fi
    echo "install pair failed (attempt $attempt/3); re-waiting for system health" >&2
    [ "$attempt" = 3 ] && return 1
    crash_forensics
    wait_ready 180 || return 1
    sleep 10
  done
  pm_deadline=$(( $(date +%s) + 120 ))
  while ! adb shell pm path com.vanipy.bidik 2>/dev/null | grep -q '^package:'; do
    if [ "$(date +%s)" -ge "$pm_deadline" ]; then
      echo "app package not resolvable 120s after install" >&2
      crash_forensics
      return 1
    fi
    sleep 5
  done
  return 0
}

echo "== wait for device readiness =="
adb wait-for-device
wait_ready 420

# Evidence pull happens even on failure.
mkdir -p recordings
trap 'adb pull /sdcard/Android/data/com.vanipy.bidik/files/recordings-evidence/. recordings >/dev/null 2>&1 || true' EXIT
rm -rf recordings

echo "== build app + test APKs (host, x86_64 emulator variant) =="
./gradlew -PciEmulator assembleDebug assembleDebugAndroidTest --no-daemon

echo "== install =="
install_pair_with_retry

set +e
timeout -k 30 900 adb shell "am instrument -w -e class com.vanipy.bidik.TrimDialogTest com.vanipy.bidik.test/androidx.test.runner.AndroidJUnitRunner" > /tmp/trim-instrument.log 2>&1
irc=$?
set -e
cat /tmp/trim-instrument.log >&2 || true
if [ $irc -ne 0 ] || ! grep -q '^OK (' /tmp/trim-instrument.log; then
  echo "trim dialog test run failed or exceeded its 900s bound; last logcat:" >&2
  adb logcat -d -t 300 >&2 || true
  echo "== on-device diagnostics log ==" >&2
  adb shell 'run-as com.vanipy.bidik cat files/logs/events-prev.log files/logs/events.log' 2>&1 | tail -60 >&2 || true
  exit 1
fi

mkdir -p recordings
adb pull /sdcard/Android/data/com.vanipy.bidik/files/recordings-evidence/. recordings
if ! find recordings -type f -name 'trimmed-sample.mp4' -print -quit | grep -q .; then
  echo "ERROR: no trimmed MP4 evidence was pulled" >&2
  exit 1
fi
if [ ! -s recordings/trim-2-after-end-drag.png ]; then
  echo "ERROR: expected after-drag screenshot evidence was missing or empty" >&2
  exit 1
fi
ls -laR recordings
echo "trim dialog emulator check passed"

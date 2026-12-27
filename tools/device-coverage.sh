#!/bin/sh
# Instrumented coverage: runs each androidTest class in its own instrument
# session with JaCoCo on, pulls the .ec files, and builds the merged report.
# One class per run on purpose: a class that cannot pass in a headless job must
# not throw away the coverage the others earned.
# Invoked as one line by android-emulator-runner (it splits `script` on newlines).
set -u

./gradlew -PciEmulator -PdeviceCoverage assembleDebug assembleDebugAndroidTest --no-daemon || exit 1

adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1

# The game-sound and mic paths need the RECORD_AUDIO runtime grant (Android
# requires it for playback capture too). record-emulator.sh grants it the same
# way; without it ScreenRecordTest fails on every test with "app did not come
# to the front" and the run measures nothing.
adb shell pm grant com.vanipy.bidik android.permission.RECORD_AUDIO || true

mkdir -p app/build/device-coverage
# The device state the screen-record suite expects: awake, unlocked, screen on,
# and the app brought to the front once. Without this, ActivityScenario launches
# MainActivity but the window never comes forward and every test in the class
# fails on "app did not come to the front".
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell svc power stayon true || true
adb shell am start -W -n com.vanipy.bidik/.MainActivity || true
sleep 2

# ScreenRecordTest runs FIRST: it drives the system consent dialog through
# UiAutomator and expects a freshly booted device with the app not already
# running. record-emulator.sh runs it as its first instrumented step for the
# same reason. Every other class here is self-contained and order-free.
# ScreenRecordTest was out of this list for three runs. The cause was not the
# harness: "Screen recording" only opens the options screen, and the test never
# pressed RECORD SCREEN, so the consent intent was never created (run
# 50640295311 photographed the untouched options screen from inside the test).
# It is back in the list, first, as the freshly-booted-device requirement above
# says.
failed=""
for cls in ScreenRecordTest TrimDialogTest Mp4VideoAudioTest Mp4TrimmerTest Mp4ExactTrimmerTest \
    SoundCleanerTest DubMuxerTest AppAudioRecorderTest FrameDecoderTest AudioLoudnessTest \
    MainActivityRealSeamsDeviceTest TeleprompterRealSessionDeviceTest; do
  adb shell am instrument -w \
    -e class "com.vanipy.bidik.$cls" \
    -e coverage true \
    -e coverageFile "/data/data/com.vanipy.bidik/files/$cls.ec" \
    com.vanipy.bidik.test/androidx.test.runner.AndroidJUnitRunner > "/tmp/$cls.log" 2>&1 || true
  echo "== $cls"
  # A failing class is a failing job. The instrument call and its log are kept
  # (the .ec files and the evidence still get pulled, and the merged report
  # still gets built) but the run ends non-zero: a coverage job that stays
  # green over a class reporting failures is the green nobody should trust.
  if grep -qE "FAILURES!!!|Tests run: [0-9]+,  Failures: [1-9]" "/tmp/$cls.log"; then
    failed="$failed $cls"
  fi
  # Name every failure, not just the last one: a class that gets further than the
  # last run can still fail four tests, and a tail -20 shows only the last.
  grep -E "Tests run:|^OK \(|^[0-9]+\) |INSTRUMENTATION_CODE" "/tmp/$cls.log" | head -40 || true
  tail -60 "/tmp/$cls.log" || true
  # The app writes the file into its own data dir; /sdcard is not writable for it
  # on API 34, and the pulled file has to come out through run-as (debuggable build).
  adb exec-out run-as com.vanipy.bidik cat "files/$cls.ec" > "app/build/device-coverage/$cls.ec" 2>/dev/null || true
  # The whole evidence dir, not just the diagnosis shots: the loop test writes
  # loop-analysis.txt (the search's own candidates and bestEffort) and the clip it
  # analyzed, and a failure there cannot be read without them.
  adb pull /sdcard/Android/data/com.vanipy.bidik/files/recordings-evidence "app/build/device-coverage/evidence" || true
done

ls -l app/build/device-coverage || true
./gradlew :app:mergedCoverageReport --no-daemon || exit 1

if [ -n "$failed" ]; then
  echo "instrumented classes failed:$failed" >&2
  exit 1
fi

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

mkdir -p app/build/device-coverage
for cls in TrimDialogTest Mp4VideoAudioTest Mp4TrimmerTest Mp4ExactTrimmerTest SoundCleanerTest DubMuxerTest AppAudioRecorderTest FrameDecoderTest AudioLoudnessTest; do
  adb shell am instrument -w \
    -e class "com.vanipy.bidik.$cls" \
    -e coverage true \
    -e coverageFile "/data/data/com.vanipy.bidik/files/$cls.ec" \
    com.vanipy.bidik.test/androidx.test.runner.AndroidJUnitRunner > "/tmp/$cls.log" 2>&1 || true
  echo "== $cls"
  tail -20 "/tmp/$cls.log" || true
  # The app writes the file into its own data dir; /sdcard is not writable for it
  # on API 34, and the pulled file has to come out through run-as (debuggable build).
  adb exec-out run-as com.vanipy.bidik cat "files/$cls.ec" > "app/build/device-coverage/$cls.ec" 2>/dev/null || true
done

ls -l app/build/device-coverage || true
./gradlew :app:mergedCoverageReport --no-daemon || exit 1

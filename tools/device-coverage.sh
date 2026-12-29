#!/bin/sh
# Instrumented coverage: runs each androidTest class in its own instrument
# session with JaCoCo on, pulls the .ec files, and builds the merged report.
# One class per run on purpose: a class that cannot pass in a headless job must
# not throw away the coverage the others earned.
# Invoked as one line by android-emulator-runner (it splits `script` on newlines).
set -u

# Maven Central rate-limits CI runners - "429 Too Many Requests" on
# org.robolectric:nativeruntime-dist-compat took three of four runs - and a
# dependency that fails to download once takes the whole measurement with it: the
# unit suite never starts, the merged report loses the JVM half, and the gate reads
# a device-only mixture that looks like a regression. Retry a repository fault a
# bounded number of times with a widening pause, and fail loudly rather than
# quietly measuring half the app. A failure that is not a repository fault is not
# retried: re-running a red test only makes the log longer.
retry_gradle() {
  log=$1
  shift
  attempt=1
  while [ "$attempt" -le 3 ]; do
    if ./gradlew "$@" --no-daemon > "$log" 2>&1; then
      return 0
    fi
    if grep -qE 'Could not (download|resolve|GET)|status code 429|429 Too Many Requests|Read timed out|Connection reset' "$log"; then
      echo "gradle attempt $attempt hit a repository fault; retrying in $((attempt * 30))s" >&2
      tail -5 "$log" >&2
      sleep $((attempt * 30))
      attempt=$((attempt + 1))
      continue
    fi
    return 1
  done
  echo "gradle still failing after three attempts; see $log" >&2
  return 1
}

retry_gradle /tmp/assemble.log -PciEmulator -PdeviceCoverage assembleDebug assembleDebugAndroidTest || exit 1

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
# The list stays hard-coded because ScreenRecordTest has to run first, and a
# class added to androidTest without being added here is measured by nothing at
# all: run 52143838158 reported DubActivityRealSeamsDeviceTest's two defaults as
# missed while the class that covers them had never been executed, because this
# list did not name it. The check under the list prints every class on disk that
# the list misses, so the next one to drift is visible in the log instead of in
# a report nobody reads.
classes="ScreenRecordTest TrimDialogTest Mp4VideoAudioTest Mp4TrimmerTest Mp4ExactTrimmerTest \
    SoundCleanerTest DubMuxerTest AppAudioRecorderTest FrameDecoderTest AudioLoudnessTest \
    MainActivityRealSeamsDeviceTest TeleprompterRealSessionDeviceTest \
    DubActivityRealSeamsDeviceTest DubResultAndLandscapeDeviceTest DubRecorderMicTest \
    MainActivityTrimSeamsDeviceTest MainActivityFileUriDeviceTest TeleprompterSeamsDeviceTest \
    ScreenRecordSliderDragDeviceTest DiagnosticsExportDeviceTest"
for f in $(find app/src/androidTest -name '*Test.kt' -o -name '*Test.java' \
    | sed 's#.*/##; s#\.\(kt\|java\)$##'); do
  case " $classes " in
    *" $f "*) ;;
    *) echo "androidTest class not in the list above, so it never runs here: $f" >&2 ;;
  esac
done
failed=""
for cls in $classes; do
  started=$(date +%s)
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
  # The job has an hour for every class in this list; a class that grows to ten
  # minutes has to be visible in the log before the timeout, not after it.
  echo "== $cls took $(( $(date +%s) - started ))s"
done

ls -l app/build/device-coverage || true
# The workflow step after this one reads this file for the gate and the ratchet.
# When it is missing that step fails with a bare traceback, which reads as a
# harness fault and hides the cause. Say here which of the two it was: the gradle
# merge did not finish, or it finished and wrote nothing.
# The merged report needs the JVM half as well as the device half, but the merge
# must not be the thing that runs the unit suite. When it was, one failing unit
# test failed the whole job before the report was written (run 52143838158:
# MainActivityTrimAndDiagnosticsControlsTest), so a nineteen-minute device run
# earned nothing. Run the suite here, name its result, then merge with -x: the
# report is written either way and the failure is reported at the end, with the
# instrumented classes, instead of replacing the coverage with nothing.
retry_gradle /tmp/unit-tests.log testDebugUnitTest
unit_status=$?
grep -E "tests completed|BUILD" /tmp/unit-tests.log | tail -3 || true
if [ "$unit_status" -ne 0 ]; then
  echo "unit tests failed (gradle exit $unit_status); the merged report is still built" >&2
  grep -E "^[a-zA-Z0-9_.]+ > .* FAILED|IllegalArgumentException|Exception" /tmp/unit-tests.log | head -20 >&2
  tail -30 /tmp/unit-tests.log >&2
fi

merged=app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml
retry_gradle /tmp/merged-report.log :app:mergedCoverageReport -x testDebugUnitTest
merge_status=$?
cat /tmp/merged-report.log
if [ ! -f "$merged" ]; then
  if [ "$merge_status" -ne 0 ]; then
    echo "merged report missing: the gradle merge failed with exit $merge_status" >&2
  else
    echo "merged report missing: the gradle merge succeeded and wrote no $merged" >&2
  fi
  exit 1
fi
if [ "$merge_status" -ne 0 ]; then
  echo "the merge wrote $merged but exited $merge_status" >&2
  exit 1
fi

if [ -n "$failed" ]; then
  echo "instrumented classes failed:$failed" >&2
  exit 1
fi
if [ "$unit_status" -ne 0 ]; then
  echo "unit tests failed in this run: gradle exit $unit_status (see /tmp/unit-tests.log)" >&2
  exit 1
fi

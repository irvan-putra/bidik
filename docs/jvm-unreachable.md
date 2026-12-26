# Lines a JVM cannot reach

`MainActivity.kt` is the largest file in the app and the last one to reach the
coverage gate. A handful of its lines cannot be executed by a JVM unit test at
all. This note names each one and says why, so a red number has a stated cause
instead of being an exception nobody remembers agreeing to.

Line numbers drift. The anchors are the code each line belongs to.

## The dub screen's result callback

`dubLauncher`, the `registerForActivityResult` callback that reads
`EXTRA_DUBBED`, `EXTRA_ERROR` and `EXTRA_LEVELS` and refreshes the list.

An activity-result callback runs when a real activity returns a result. Under
Robolectric the launcher records the intent that was started, but nothing ever
delivers a result back, so the callback body never runs. This is the one place
in the file where the answer is the emulator: Irvan approved device coverage for
the sapa work, merged with the unit coverage, and the same route applies here.
It is not on any exclusion list.

## FileProvider

`fileUri`, the seam over `FileProvider.getUriForFile`, and the same call inside
`shareDiagnostics`.

The call itself works in a JVM once per test run. It does not work repeatedly:
the provider resolves its configured roots the first time it is asked and keeps
them, while the test runner hands every test its own data directory. From the
second test onward the call fails with "Failed to find configured root that
contains ...", whatever directory the file is in. `shareDiagnostics` gets away
with it because only one test makes that call; the sharing paths make several,
so they go through the seam and the default stays for the phone.

## Seam defaults whose real call a JVM cannot make

Each seam in this screen wraps a platform call so the screen's behaviour can be
tested. Most defaults are exercised for real by `MainActivitySeamsRealTest`,
which drives them on a file that is not a recording: the frame source reports no
duration, the grid comes back empty, and the exporters and the cleaner refuse.
Three cannot be driven that way, because the work happens inside a decoder or an
encoder that a JVM does not have:

- `AudioLoudness.boost` in `boostLoudness`: the call is reached, and it refuses a
  file with no sound, but the per-frame work behind the refusal never runs.
- `FrameDecoder.frameAt` inside `gifExport`'s `decodeFrameAt`: a file with no
  track fails before the exporter asks for a frame.
- `SoundCleaner.clean` in `cleanSound`: same shape as the boost.

## One compiler branch in DubVideoFit

`DubVideoFit.fit` reports eight branches on its rotation line and one of them
cannot be taken. The line is `rotationDegrees == 90 || rotationDegrees == 270`,
and every rotation a file can report - 0, 90, 180 and 270 - is covered by a
test. The eighth branch is the compiler's own, from the way Kotlin lowers the
two comparisons into one chain; no input reaches it. It is recorded here so the
single missing branch on that line is not mistaken for an untested case.

## What this note is not

It is not an exclusion list, and nothing here is annotated `@Generated` or
skipped in the build. The gate reads the same number for these lines as for any
other; this note exists so that when the number is red, the reason is written
down where the next person will find it.

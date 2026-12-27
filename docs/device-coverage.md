# Lines a JVM cannot reach

There are none, and this note exists to say so rather than to excuse any.

The coverage gate reads the same number for every line in the app. Where a line
can only run on a device - an activity-result callback, a real capture session,
the FileProvider, an encoder - the answer is an instrumented test on the
emulator, not an entry here. The device tests are listed below so a red number
has a stated cause and a place to look.

## What runs on the device instead

- `DubResultAndLandscapeDeviceTest` - the dub screen's activity-result callback,
  which no JVM delivers, and the landscape preview shape.
- `TeleprompterRealSessionDeviceTest` - the real `CameraCaptureSession` callback
  and the `SessionHandle` that wraps it.
- `MainActivityFileUriDeviceTest` - the FileProvider call behind `fileUri`, on a
  device with the real provider and storage. A JVM test covers the same call now
  (`MainActivityShareTest`), so this one is the device-side check rather than the
  only route to it.
- `MainActivityTrimSeamsDeviceTest` - the home screen's five device-only defaults:
  a preview frame, the container's sync points, a coarse grid, the copy-cut export
  and the frame-exact export. Nothing there overrides a seam.
- `DubActivityRealSeamsDeviceTest` - the dub screen's two: the save's real muxer
  (`dubMuxer`, which encodes AAC and copies a real container) and the phone's own
  audio device list (`deviceDetails`). Nothing there overrides a seam either.
- `DubRecorderMicTest` - the recorder's real microphone through `AudioRecordMic`,
  including the two checks a refused microphone hits.
- `TeleprompterSeamsDeviceTest` - the teleprompter's device-only defaults: a real
  microphone measurement, the phone's camera list, a real MediaRecorder, and
  closing a camera the phone opened.
- `DiagnosticsExportDeviceTest` - the diagnostics export written to the cache and
  read back through the app's own provider, which only a device resolves for real.
- `ScreenRecordSliderDragDeviceTest` - the recording screen's sliders as the real
  widget reports a drag, rather than Robolectric's SeekBar.
- `MainActivityRealSeamsDeviceTest` - `AudioLoudness.boost`,
  `GifEncoder`'s frame decoding and `SoundCleaner.clean`, run on a two-second mp4
  the test encodes for itself, so no binary lives in the repo.
- `TrimDialogTest` (already in the repo) - the trim dialog's own views, which the
  emulator's accessibility tree cannot reach.

## Branches the compiler makes

Kotlin sometimes lowers one source condition into more branches than the source
has. When that happens the extra branch is recorded here with the proof that no
input reaches it - and only then. There is one candidate, the rotation line in
`DubVideoFit.fit` (`rotationDegrees == 90 || rotationDegrees == 270`), and with
all four rotations covered by tests the file now measures with no missed branch
at all, so nothing is recorded.

## Reading a line that is partly covered

A line number on a property declaration belongs to the generated accessor, not to
an arm of the screen's logic. `javap -c -l` on the compiled class shows which
methods map to the line; on `MainActivity.kt:49` the getter and the setter are the
whole line, so a partly covered line there means an accessor nothing calls. The
fix is to stop generating it (`private set`) or to leave it and say why - not to
write a test that calls it.

A name in a class file is not a call. The declaring class always carries its own
method names, so searching a `.class` for a getter finds the declaration even when
nothing invokes it. Read the disassembly and count the invokes.

The screen's own reads of an `internal var` go straight to the backing field, so a
getter can have no callers while the property is read on every path.

## What this note is not

It is not an exclusion list, and nothing here is annotated `@Generated` or
skipped in the build. Code a test cannot reach gets restructured so it can, or
deleted when it guards nothing; the seams across the screens exist for exactly
that reason.

# Camera mode with the teleprompter: host verification record

What was checked on a machine with no camera, and what that does and
does not establish.

## Environment

Linux, JDK 17, Gradle 8.5, Android SDK platform 34 and build-tools
34.0.0, `./gradlew :app:testDebugUnitTest`. Robolectric renders with
native graphics, so the PNGs in `app/build/reports/` come from the real
view tree drawn by Skia, not from a mock-up.

## Checked

- **The script is drawn over the preview, large.** `TeleprompterRenderTest`
  puts a 155-character script in the field and asserts the same text is
  on screen as a separate view, at 26sp or more, sitting in the upper
  half of the screen and above the controls, with no overlap between the
  text panel and the control panel. `bidik-teleprompter-screen.png`.
- **It stays readable over a bright scene.** The text layer is drawn over
  a flat light background; the translucent panel behind the words keeps
  white text legible. `bidik-teleprompter-contrast.png`.
- **The countdown is big and does not cover the script.**
  `bidik-teleprompter-countdown.png` shows the numeral below the text
  panel, over the preview area.
- **The screen opens without the camera permission** and still offers
  Back, instead of crashing.
- **The tape arithmetic** (`TeleprompterScriptTest`): no movement for a
  script that fits, a hold at the top, the last pixel of travel reached
  by the 20-second stop, monotonic movement, the 3-2-1 countdown, and the
  seconds-left count rounded up. The script is kept in preferences.
- **The size choice** (`CameraSizesTest`): 16:9 nearest 720p, the
  portrait/landscape listing order, and the empty list.

## Not checked here

- **The camera itself.** No camera exists on the host, so no frame is
  captured in any of these runs: the preview area is empty in the PNGs.
- **A real 20-second recording**: encoder start, the hard stop, the file
  landing in `recordings/` and playing back. This needs a device or the
  repo's emulator profile.
- **Rotation of the saved video** on a phone held upright, and the front
  camera's own orientation.

The emulator check belongs in the `record-check` workflow style: launch
the activity on an API 34 emulator with the virtual camera, tap Start,
wait past 20 seconds, and assert a playable MP4 of about 20 seconds
appears in the recordings folder. Not written yet.

# bidik

An Android app for recording the screen and trimming the recording
into a GIF or a shorter MP4. Everything stays on the phone: no
accounts, no upload.

- Screen recording with per-session system consent, saved as an MP4
  on the phone. Optional game sound, microphone, start delay,
  auto-stop, and on-screen motion markers.
- Trim editor for recordings: looping GIF export with automatic
  loop-point detection, and MP4 export either as a fast keyframe copy
  or an exact frame cut that starts on any frame. Keyframes are
  marked on the trim timeline.
- A Diagnostics button on the main screen shows the on-device event
  log: which stage failed, timings, and bounded error codes.

## Install

Download the signed APK from the latest release on the
[Releases page](../../releases) and open it on the phone.

## Status

Screen recording, GIF loop export and MP4 trim export are verified on
an API 34 emulator. Screen recording is also in daily use on a
physical phone (Samsung A24, Android 14).

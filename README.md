# bidik

An Android app for capturing and reviewing web pages on a real phone,
and for recording and trimming the screen. Open the app, run a queue of
pages from a local file, and it captures each page's screen with the
phone's WebView. Everything stays on the phone: no accounts, no
pairing, no upload.

**Status: prototype.**

- Capture (render, settle, screenshot) with the phone's WebView:
  implemented and checked on an emulator.
- A local-file queue and local results.
- Screen recording with per-session system consent, saved as a silent
  MP4 on the phone.
- Trim editor for recordings: looping GIF export with automatic
  loop-point detection, and MP4 export either as a fast keyframe copy
  or an exact frame cut that re-encodes and starts on any frame.
  Keyframes are marked on the trim timeline so you can see where a
  copy cut would land.
- A Diagnostics button on the main screen shows the on-device event
  log: which stage failed, timings, counters and bounded error codes.
- Not verified yet: capture fidelity on real pages and on a physical
  phone.

Feature status:

| Feature | Status |
| --- | --- |
| WebView capture (viewport + full-page) | implemented; fixture-page pixels verified by an emulator CI run; real-page and physical-phone fidelity not verified |
| Queue list UI | implemented |
| Home screen layout (status first, everyday controls, Diagnostics button) | implemented |
| Local file queue/result handling | implemented |
| Screen recording (system consent prompt each session, local silent MP4, manual per-file share) | implemented; stop/save/stillness verified on an API 34 emulator, not on a physical phone |
| Recording options (start delay, auto-stop, hide system bars) | implemented; emulator verification pending |
| GIF loop export (auto loop-point detection with manual trim fallback) | implemented; verified on an API 34 emulator |
| MP4 trim export (keyframe copy and exact frame re-encode) | implemented; verified on an API 34 emulator, not yet on a physical phone |
| Trim timeline keyframe marks | implemented |
| Real-Chrome capture mode | not planned for v1 |
| Signed test-APK workflow (manual, exact-commit tests first) | implemented |

## Releases

The signed test APK is published as a direct [GitHub release asset](https://github.com/irvan-putra/bidik/releases/download/v0.1.12/bidik-v0.1.12.apk) (`bidik-v0.1.12.apk`, no ZIP); see the [release page](https://github.com/irvan-putra/bidik/releases/tag/v0.1.12). Earlier releases (v0.1.0-v0.1.11) were removed from the Releases page; their tags remain in git history. Opt-in screen recording (per-session system consent, silent local MP4, manual share) is verified on an API 34 emulator - consent accept and deny, stop and save, playable video, and elapsed time kept through stillness (see [docs/verification/screen-recording-runtime.md](docs/verification/screen-recording-runtime.md)) - but not yet on a physical phone. This remains a prototype.

Builds come from the manual `sign test apk` workflow, which tests the exact commit without any secrets before a separate minimal job signs the unsigned APK.

## Capture fidelity

The app renders pages with the phone's system WebView at the phone's real
screen size, density and font scale. WebView and Chrome for Android are
built from the same Chromium engine family, and the app applies layout
settings that approximate Chrome's defaults, but rendering is not
guaranteed identical to Chrome: no Chrome cookies or logins, no Sync or
Data Saver, and some web platform APIs behave differently. Every capture
records the WebView package version in its result metadata so the actual
renderer is always known. The emulator capture check has verified the
pixels of a public fixture page in CI. Fidelity on real pages and on a
physical phone is not verified yet, so no such claim is made.

## Privacy

- Everything stays on the phone. There is no account, no pairing, no
  messaging transport and no upload. Captures and recordings leave the
  phone only through an explicit per-file Share action.
- A capture run starts only from the app's Run capture button.
- There is no background service for the capture queue. Screen recording
  is the one real background component: a foreground service with an
  ongoing notification, started only after the per-session system
  consent prompt, stopped from the notification, the app, the system or
  a ten-minute cap. Capture runs are owned by the activity: its
  coroutine scope is cancelled when the activity is destroyed, not when
  it is stopped, so a run may keep going while the app is paused in the
  background. How that behaves on a real phone is not verified; do not
  rely on foreground-only behavior.
- No page queues, captures or personal data belong in this repo. Tests
  use public fixture URLs only.
- See SECURITY.md for the URL guardrails and resource caps.

## Screen recording

A separate, opt-in tool: the Record screen button shows Android's system
consent prompt every session (no silent capture is possible), then a
foreground service records the real screen - home screen and widgets
included - to a silent MP4 in the app-private files dir. There is no
microphone access and no upload: recordings stay on the phone until you
share one explicitly from the app's list or clear the app's data.
Recording stops from the notification action, the app's stop button, an
optional auto-stop timer, or automatically after ten minutes; a
recording that receives no frames deletes its partial file. An optional
start delay gives time to reach the screen you want before capture
begins, and an optional hide-bars setting crops the status and
navigation bars out of the video entirely (the video itself is shorter,
no black bands). See
[the MediaProjection research note](docs/research/screen-recording-mediaprojection.md).

## Trimming and export

Each recording opens in a trim editor: drag the handles or scrub the
strip to pick a span, with a live preview of the frame under your
finger. White tick marks along the strip show where the video's
keyframes are, so you can see where a fast copy cut would land.

- **GIF export** looks for the loop point where the screen returns to a
  state it showed earlier, requires real motion inside the candidate so
  a static screen cannot pass as a loop, ignores cropped bar rows while
  matching, and falls back to the picked span when no confident loop is
  found.
- **MP4 export** offers two choices, labelled in the dialog: a fast
  **keyframe copy** (no re-encode; the cut snaps to the nearest
  keyframe, which the tick marks show) or an **exact frame cut**
  (re-encodes, slower; starts on exactly the frame you picked).
- The original MP4 is never modified.

Frame decoding in the editor goes through a single app-wide decoder
gate: one decoder session at a time, priority-ordered (preview first,
then exports, the strip, then background analysis). Some phones
(including the Galaxy A24's hardware codecs) fail every decode when two
decoder sessions run side by side; the gate prevents that contention.

## Verification

- `QueueProtocolTest`, `UrlGuardTest`: protocol and URL guard unit tests.
- `MainActivityRenderTest`: renders the queue UI with real Skia at phone
  width; the PNG is uploaded as a CI artifact for pixel inspection.
- `capture-check` workflow (manual): runs the full capture pipeline on an
  Android emulator against a public fixture page and uploads the captured
  PNGs. No real-page fidelity claim is made before those pixels, and
  ultimately a run on a physical phone, are inspected.
- `trim-check` workflow (manual): plays, trims and exports a synthetic
  clip on an emulator, checks pixels, duration and sound of the outputs
  (keyframe copy and exact frame cut), and uploads the results.

## Research notes

- [Capturing how a web page looks on a phone, from an app](docs/research/webview-vs-mediaprojection.md) - compares app WebView rendering with Android screen capture; no device-specific measurements.
- [Recording the screen from an app: MediaProjection](docs/research/screen-recording-mediaprojection.md) - consent, foreground-service and encoding requirements behind the screen recorder; no device-specific measurements.

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.

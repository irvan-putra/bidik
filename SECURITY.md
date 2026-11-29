# Security notes

Threat model and guardrails for bidik. The app runs a page queue from a
local file and keeps the screenshots on the phone. The main risks are a
hostile or malformed queue and accidental leakage of private content
into captures.

## What the app does about it

- **URL allowlist.** Only public `http`/`https` URLs load. Loopback,
  private, link-local, CGNAT, multicast and reserved IP literals, plus
  `localhost`/`.local`/`.internal` hostnames, are refused at queue parse
  time (`UrlGuard`). Before loading, the engine also resolves the host
  and refuses private resolved addresses (loopback, site-local,
  link-local, multicast). Main-frame redirects are re-checked against
  the literal-IP guard on every navigation (`shouldOverrideUrlLoading`).
- **No JS bridges.** The app never calls `addJavascriptInterface`; page
  JavaScript gets no access to app code or files.
- **Resource caps.** A queue is limited to 20 pages, per-page load has a
  30s timeout, settle wait is clamped to 15s, and full-page captures are
  capped at 16000px height to bound memory and runtime. Screen recording
  is capped at ten minutes per session, starts only with at least 200 MB
  of free space, and encodes at a capped bit rate, so one recording is a
  bounded local file.
- **Manual runs only.** A capture run starts only from the app's Run
  capture button, and results stay on the phone.
- **Diagnostics without secrets.** The app keeps an on-device log
  (`filesDir/logs/events.log`, one rotated previous generation) of stage
  names, timings, counters and bounded error categories, so a failing run says
  which step failed. The log stores bounded error categories, bounded
  platform error codes, page ordinals, timings and counters only;
  arbitrary URLs, hostnames, page
  identifiers, exception text and captured page data are omitted. The log leaves the
  phone only via the explicit Share action in the Diagnostics view.
- **Debug-only cleartext exception.** Debug builds carry a network
  security config that permits cleartext HTTP exclusively to loopback
  hosts (127.0.0.1, localhost) so the instrumented fixture's in-process
  test server can load in the real WebView. Release builds never merge
  it: every destination keeps the platform default (cleartext denied),
  and the UrlGuard private-address block is unchanged in all builds.
- **Local capture and recording archive.** Every run writes its
  screenshots to its own `captures/run-*` directory in the app-private
  files dir. Screen recordings are MP4 files in `recordings/` in the
  same private dir; they can show anything visible on the screen while
  recording (notifications, other apps), so treat them as private. Both
  archives are kept, never auto-deleted, and leave the phone only via
  an explicit per-file share action; everything is gone when the app's
  data is cleared.
- **App data stays private.** Everything the app stores lives in the
  app-private files dir with `android:allowBackup="false"`.
- **Repo hygiene.** No queues, captures or
  personal data in source, tests or docs. The signing key exists only in
  GitHub Actions secrets.

## Known limits

- Subresource requests inside an allowed page (images, scripts, XHR) are
  not individually guarded; only main-frame navigations are. A page that
  embeds a private-network subresource could pull it into view.
- DNS is checked before the load, but a hostname that changes answers
  between the check and the actual connect (rebinding) is not defended
  in v1.
- The WebView runs page JavaScript from queued pages. Only queue pages you
  are comfortable rendering on the device.
- WebView rendering is the same Chromium engine family as Chrome but not
  guaranteed identical; treat captures as review evidence, not proof of
  what every Chrome user sees.

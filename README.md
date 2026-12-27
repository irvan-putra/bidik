# bidik

Bidik records your Android screen, or records you to the camera with the script
on screen. A saved clip can be trimmed into a looping GIF or a shorter MP4,
dubbed, made louder and cleaned of background noise. Everything stays on the
phone: no accounts, no upload.

The roadmap is the [Roadmap](#roadmap): one line per item, each pointing at its issue.

## Install

Download the APK from the latest release on the
[Releases page](https://github.com/irvan-putra/bidik/releases) and open it on the phone.

## Use

The home screen is the clips saved on this phone, with **Camera** and
**Screen recording** above them.

**Screen recording.** Start delay, auto-stop, microphone, game sound, the motion
dot, the motion CSV sidecar, handycam shake and hiding the system bars are the
switches on that screen. **Record screen** starts it, Android asks for its
consent, and the notification stops it.

**Camera.** Type or paste the script and press **Record**. Three, two, one
counts down over the picture, the recorder is already listening when you say the
first word, and the take stops itself at the clip length: 20 seconds unless you
type another, 2 to 300. The script scrolls itself, paced to that length. Drag it
to put it where your eyes are, **A- / A+** change its size, **Hide** clears the
controls for a look at the frame the camera sees, and **16:9 / 9:16** switches
it. A level meter under the picture says what the microphone hears, and
**Test mic** asks you to say something for three seconds. When sound is not
allowed, the screen says so and offers **Allow sound** instead of leaving a
silent clip to be discovered later.

**A saved clip.** **Trim** cuts a span and exports a looping GIF or an MP4. The
loop search runs on its own, and **Skip search** picks the span by hand.
**Dub** records a new voice over the clip with the script on screen, and **Hear
the old sound** plays the original as a guide. **Louder** raises the whole
track to just under full scale, up to 24 dB. **Clean up** removes background
noise. Those three each write a new file and leave the original alone. **View**,
**Share** and **Delete** sit under every clip.

Exports and screen recordings keep running in the background, with their
progress in the notification and **Cancel export** while one runs.
**Diagnostics** in the top row exports the app's log, named by the time it was
taken; it carries no keys, messages or page contents.

A browser version of the loop search and the GIF writer is at
[vanipy.com/bidik](https://vanipy.com/bidik/).

## Roadmap

Ideas, not built yet.

- **Recording pill (idea).** While a screen recording runs, show an Android 16 Live Update (promoted ongoing notification): elapsed time as the status-bar chip with a Stop action, so an active recording is visible and stoppable from anywhere. It exists only during a real recording session - screen capture already requires a foreground notification - and below Android 16 it degrades to the normal ongoing notification. Background: [Continue Reading pill](https://vanipy.com/kaji/continue-reading-pill/). Nothing built. Tracked as issue #1.
- **Record only the intended screen (idea).** Ways to start and stop recording only the screen or app you want to share, with the supported capture scope stated plainly. Local privacy and existing features unchanged. Nothing built. Tracked as issue #2.
- **Gameplay capture: tap positions (idea).** The microphone and phone motion are built and off by default: `micEnabled` mixes the mic into the recording's audio track, and `motionEnabled` writes a timestamped accelerometer sidecar (`.motion.csv`) beside the MP4, with the motion dot and the picture shake reading the same stream (`dotEnabled`, `shakeEnabled`). What remains is tap positions: recording where the screen is touched alongside the video, off unless the person turns it on, kept on the phone, with no emotion inference. Tracked as issue #3.
- **Unit-test coverage, measured and gated (planned).** Measure the app's unit tests, then gate them so a
  change that lowers coverage is red. Nothing built. Tracked as issue #4.
- **Coverage from the browser, measured (built).** `tools/coverage.mjs` records a clip inside the page and
  runs the loop search and the GIF export on it in headless Chrome, printing the ranges V8 executed in
  `site/loop.js` and `site/app.js` (97/146). The gate that reads the figure is not built. Tracked as
  issue #5.

- [#4 Unit-test coverage, measured and gated](https://github.com/irvan-putra/bidik/issues/4)
- [#6 Mutation testing: PIT on the JVM unit tests, the gate and the first measurement](https://github.com/irvan-putra/bidik/issues/6)

## License

GNU Affero General Public License v3.0. See
[LICENSE](LICENSE).

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.

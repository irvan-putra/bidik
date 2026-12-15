# bidik

Bidik records your Android screen and trims the recording into a
looping GIF or a shorter MP4. It also records one 20-second clip from the
camera with your script drawn over the preview. Everything stays on the
phone: no accounts, no upload.

The roadmap is the [Roadmap](#roadmap): one line per item, each pointing at its issue.

## Install

Download the APK from the latest release on the
[Releases page](https://github.com/irvan-putra/bidik/releases) and open it on the phone.

## Use

1. Open Bidik and tap **Record screen**. Start delay, auto-stop,
   sound and the other options are switches on the main screen.
2. Do the thing you want to capture, then stop the recording.
3. Tap **Trim** on the recording to cut it and export a looping GIF
   or an MP4.
4. For a short piece to camera, tap **Open the teleprompter**: type or
   paste the script, then **Start recording**. Three numbers count you
   in, the clip runs 20 seconds and stops itself, and the video lands in
   the same recordings list. The script scrolls itself, paced to those
   20 seconds, and stays on this phone. The clip is recorded wide by
   default; **16:9 / 9:16** switches it. The microphone
   is recorded when it is allowed, and when it is not the screen says
   **sound is off** and offers **Allow sound** instead of leaving a silent
   clip to be discovered later. **Script** opens the field to type in and
   **Done** closes it again, so the words are never on screen twice; drag
   the script to put it where your eyes are, **A- / A+** change its size,
   and **Hide** clears the controls for a look at the frame the camera
   sees, with a tap on the preview bringing them back.

## Roadmap

Ideas, not built yet.

- **Recording pill (idea).** While a screen recording runs, show an Android 16 Live Update (promoted ongoing notification): elapsed time as the status-bar chip with a Stop action, so an active recording is visible and stoppable from anywhere. It exists only during a real recording session - screen capture already requires a foreground notification - and below Android 16 it degrades to the normal ongoing notification. Background: [Continue Reading pill](https://vanipy.com/kaji/continue-reading-pill/). Nothing built. Tracked as issue #1.
- **Record only the intended screen (idea).** Ways to start and stop recording only the screen or app you want to share, with the supported capture scope stated plainly. Local privacy and existing features unchanged. Nothing built. Tracked as issue #2.
- **Gameplay capture: tap positions (idea).** The microphone and phone motion are built and off by default: `micEnabled` mixes the mic into the recording's audio track, and `motionEnabled` writes a timestamped accelerometer sidecar (`.motion.csv`) beside the MP4, with the motion dot and the picture shake reading the same stream (`dotEnabled`, `shakeEnabled`). What remains is tap positions: recording where the screen is touched alongside the video, off unless the person turns it on, kept on the phone, with no emotion inference. Tracked as issue #3.

## License

GNU General Public License v3.0. See
[LICENSE](LICENSE).

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.

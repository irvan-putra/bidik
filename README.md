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

Open work, grouped by area. Each line is one issue and the issue holds the detail.

### Recording

- [Recording pill](https://github.com/irvan-putra/bidik/issues/1)
- [Record only the intended screen](https://github.com/irvan-putra/bidik/issues/2)
- [Gameplay capture: tap positions (microphone and motion are built)](https://github.com/irvan-putra/bidik/issues/3)

### Coverage and checks

- [Measure what the page runs when a clip is analysed and exported](https://github.com/irvan-putra/bidik/issues/5)
- [Mutation testing: PIT on the JVM unit tests, the gate and the first measurement](https://github.com/irvan-putra/bidik/issues/6)
- [Feature: a device coverage gate that can subtract a line instead of a file](https://github.com/irvan-putra/bidik/issues/14)

### Device tests

- [The export does not carry the line the test wrote](https://github.com/irvan-putra/bidik/issues/8)
- [The device test waits for a video encoder an emulator does not have](https://github.com/irvan-putra/bidik/issues/9)
- [The trim search test reads the screen before the search answers](https://github.com/irvan-putra/bidik/issues/10)

## License

GNU Affero General Public License v3.0. See
[LICENSE](LICENSE).

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.

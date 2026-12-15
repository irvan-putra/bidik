# Dubbing: record a new voice over a saved recording (0.1.25)

His request, 15 December: "so it seems my phone mic is that bad if it is far
away. Let's build a new feature in bidik: dubbing. Basically a button in a
video file to dub, which means show the video player and after user play it,
it is also recording the new audio."

## What it does

A saved MP4 in the list gets a **Dub** button beside Trim. It opens a screen
with the picture, Play/Pause, Save dub and Close. Pressing Play plays the
recording and records the microphone at the same time. Save writes a new file,
`bidik-<stamp>-dub.mp4`, with the original picture and the new voice. The
original is only ever read: same name, same bytes, still in the list.

## Decisions taken (and why)

- **The new audio replaces the old track.** His reason for asking was that the
  room sound recorded at a distance is bad; he wants his close narration in
  place of it. Mixing is not built and stays open: it needs the original track
  decoded and resampled before it can be summed.
- **The player is the clock.** Each chunk read from the microphone is written
  at the byte offset the player reports for that moment, and a cursor that
  disagrees with the player by more than 150 ms is snapped to it
  (`DubCursor.resync`). Pausing, seeking back and a stalled phone therefore
  cannot leave the voice trailing the picture, and small read jitter is not
  mistaken for a jump.
- **Gaps are silence, not a shifted take.** The spool is a sparse file: audio
  where the picture was playing, zeros elsewhere. Muxing then needs no
  timeline arithmetic.
- **The picture is copied, never re-encoded.** Video samples go from the
  original container to the new one, so rotation, frame timing, quality and
  size cannot change. Only the audio is encoded (AAC 44.1 kHz mono, 128 kbps).
- **Headphones are advised on screen.** The microphone hears the speaker, so
  the old sound can leak into the new take. The screen says so in one line
  instead of hiding it.
- **Two rows of actions.** Trim and Dub on the first row, View/Share/Delete on
  the second: five wide buttons on one line squeezed every label, the way four
  once squeezed the file name.

## Tests

- `DubTimelineTest` - byte offsets, frame/ms conversion, sub-millisecond
  cursor precision, jitter ignored, a seek snapping the cursor, a stall
  snapping it back, the last chunk trimmed at the end of the picture.
- `DubSpoolTest` - audio written at a position reads back there, a gap reads
  as silence, recording over a stretch replaces it, reading past the end is
  silence, a closed spool takes nothing, a unique scratch file per dub.
- `DubRenderTest` - a saved MP4 offers Dub and a GIF does not; the dub screen
  carries Play, Save dub, Close, the file name and the headphones line, with
  Save unavailable until something is recorded. Writes
  `bidik-dub-main.png` and `bidik-dub-screen.png`.

All of these fail against 0.1.24, where the feature does not exist.

## Verified on the host

Layout, the action rows, the state of the buttons, the timeline maths and the
spool's write-and-read-back behaviour. The render PNGs are inspected, not
assumed.

## Not verified: everything that needs a phone

- **Nothing has been recorded or muxed on a device.** The host has no camera,
  no microphone and no video decoder, so `DubRecorder`, `DubMuxer` and the
  AAC encode have never run. The first real dub is the first test of them.
- **Sync on the A24 is unmeasured.** The design resyncs against the player's
  own position every chunk, but MediaPlayer's position granularity, the
  AudioRecord latency and the A24's own timing have not been observed.
- **The dub screen's playback of a rotated clip is unverified.** VideoView's
  handling of the rotation metadata the camera writes is a player question.
  It cannot affect the saved dub, which is a sample copy of the original.
- **Echo.** With the speaker on, the old sound reaches the microphone. Whether
  it is bad enough to need headphones every time is a phone question.
- **Long dubs.** A 10-minute recording means a ~53 MB scratch file and about
  26 M samples through the AAC encoder. Time and memory on the A24 are
  unknown; the screen shows a percentage while it saves.

# The old sound is muted while recording (0.1.26)

His feedback on 0.1.25: "seems like you should disable old sound while
dubbing."

0.1.25 played the old track through the speaker while recording, so the
microphone heard it too and the screen could only advise headphones.
Silencing the player removes the cause: the microphone records him alone.

## What 0.1.26 does

- `DubAudio.playerVolume(recording, hearOldSound)` is the whole rule: silent
  while a take is recorded, full volume otherwise.
- The player is muted the moment a take starts and stays muted through pauses,
  seeks and the save.
- A "Hear the old sound" checkbox, off by default and remembered, brings the
  guide track back for a dub done in headphones. The on-screen note says the
  old sound is muted and when to turn the toggle on.
- The screen now uses a MediaPlayer on a SurfaceView instead of VideoView,
  because VideoView offers no way to set the player's volume.
- Tests: `DubAudioTest` covers the rule itself, the toggle's default, and the
  screen applying 0 to the player while recording with the toggle off (and 1
  with it on, and 1 outside a take). `DubRenderTest` asserts the toggle is on
  screen and unchecked, the note reads "The old sound is muted...", Play is
  usable once the file is open and the length is shown.

## Still not verified

The mute itself on a phone: the host has no audio output, so what is checked
is the rule and the volume the screen hands the player, not the sound coming
out of a speaker on the A24.

# A louder copy, measured (0.1.27)

His question after 0.1.25: "how is mixing could be... good? Or maybe we should
try to increase the sound volume feature". Mixing keeps music or room
atmosphere under a new voice, which is not his case; a boost fits the
measurement (mean -28 dB, peak -13 dB).

## The rule

`AudioGain.gainFor` measures the track's loudest sample and raises the whole
track by the one gain that puts that peak just under full scale (-1 dBFS).
Every sample is scaled by the same amount, so nothing is squashed, and no
sample can clip: the peak defines the ceiling by construction. Two limits:
a track already at the target is left alone (gain never below 1), and the
boost stops at +24 dB so the microphone's hiss cannot be blown up with the
voice. `AudioGain.apply` still clamps, so a bug cannot tear the waveform.

## Where it is used

- **Louder** on a saved MP4 writes `bidik-<stamp>-louder.mp4`: the picture is
  copied unchanged, the audio is decoded, scaled and re-encoded. The original
  is untouched. Before writing anything the screen measures the track and says
  what it found in plain words and in dB, including that hiss comes up too.
- **Make the voice louder**, a checkbox on the dub screen, on by default: a
  dub's take is measured from the spool and raised the same way before it is
  encoded.

## Tests

`AudioGainTest` covers the gain arithmetic (cap, target, never quieter,
silence), the no-clipping guarantee on a synthetic tone whose peak is known,
the clamp for a runaway gain, the level measurement itself, and the plain-word
descriptions. `DubRenderTest` asserts the Louder action exists on a saved MP4
and not on a GIF, and that the dub screen's louder checkbox is there and on.

## Not verified

Nothing here has run on a phone: the host has no audio decoder or encoder, so
`AudioLoudness.measure`, the gain pass and the re-encode are unexercised. The
gain arithmetic and the guarantee are checked; the decoder, the encoder and
how a boosted take actually sounds on the A24 are not.

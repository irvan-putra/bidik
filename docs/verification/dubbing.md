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

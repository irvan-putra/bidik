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

# A black picture and a frozen clock (0.1.28)

His report on 0.1.27: "the video should be playing while recording, and i think
i need the same teleprompter". The screenshot showed a black picture area and
0:00 / 0:14 while the button said Pause.

## The clock: a real bug, from the code

`refreshTime()` was called from one place only, the player's onPrepared
callback. Nothing ticked afterwards, so the label could not advance whatever
the player was doing - the screenshot's 0:00 was the label, not proof that
playback had stopped. 0.1.28 runs a ticker on the main thread every 200 ms
that reads the player's own position and drives both the clock and the script
scroll, and it says so on screen if a playing picture sits at zero for two
seconds (`dub stalled` in the diagnostics, with the surface state and the
video size).

## The picture: a path change, with the evidence to settle it

0.1.25 drew the picture with a VideoView and he never reported a black screen.
0.1.27 replaced it with a SurfaceView, only so the player's volume could be
set for the mute. A SurfaceView is a separate layer punched into the window;
a TextureView draws inside the view hierarchy. The picture is now a
TextureView, the player is given its surface as soon as the texture exists,
and the screen scales the frame to the box and turns it upright with the
file's own rotation metadata (a TextureView does neither by itself).

This is not a reproduced defect: the host has no video decoder, so the black
frame was never seen here. What is proven is the clock bug; the picture fix
removes the layer that changed between the version that worked and the one
that did not, and the new `dub play` line records `surface=ok|none` and the
video size so a second report names the cause instead of narrowing it again.

## The teleprompter, reused

The dub screen now carries the camera screen's script: the same stored text
(`TeleprompterScript.get`), the same size, width share and drag position, and
the same controls - Script, A-, A+, Width, Left, Hide. Sizing and clamping
come from `TeleprompterLayout`. The one new piece is
`TeleprompterScript.scrollOffsetPxFor`, the existing scroll paced to the
video's own length instead of the fixed 20 s clip, because a dub can be any
length. The camera screen and its countdown are untouched.

## Tests

- `DubScreenTest`: the picture is a TextureView and there is no SurfaceView;
  the ticker is running and the label follows an injected player position
  (0:07 / 0:20, then 0:19 / 0:20); the dub screen shows the saved script and
  all six script controls. All three fail against 0.1.27.
- `DubTimelineTest`: the clock and the label.
- `TeleprompterScriptTest`: the scroll paced to a 14 s video, and a script
  that fits not moving.

## Not verified

The picture itself: no decoder on the host, so whether the TextureView shows
the frames on his A24 is still a phone question, narrowed by the new
diagnostics. The script's on-screen position and the drag are checked as
geometry, not on a phone.

# Save dub stayed grey after the clip reached its end (0.1.30)

His screenshot on 0.1.29: a 16 s trimmed clip at 0:16 / 0:16, PLAY and CLOSE
live, SAVE DUB grey, and the status line asking him to press Play.

## What the code did

`refreshStatus` decided the save button from `recorder?.framesWritten`, the
frame count of the live `DubRecorder` object. When the picture reaches its
end, the completion handler calls `stopRecorder`, which deliberately drops
that object (`this.recorder = null`). From then on the frame count read as
zero, so the button disabled itself and the status fell through to "press
Play to start" - while the audio was sitting in the spool the whole time.

So: SAVE DUB required a take that was still being recorded, not a take that
existed. Playing the clip to its end is the normal way to dub, which is why
this hit him immediately.

## What 0.1.30 does

- The save button and the status read `spool.frames`, which is where the take
  actually lives. A finished take stays savable.
- The end of the picture is now a named `onPictureEnded()` with its own
  `dub ended` log line carrying the spool's frame count and the player
  position, so a second report of this shape shows the take's size.
- A recorder that failed mid-take is logged as `dub failed` at the stop
  instead of being silent.
- `DubScreenTest.aTakeThatReachedTheEndOfThePictureCanStillBeSaved` puts a
  chunk of take in the spool, runs the completion path, and asserts Save dub
  is enabled and the status says "recorded...". It fails against 0.1.29.

## Not verified

The same as the rest of dubbing: the host has no microphone, so the take in
the test is written into the spool directly rather than recorded.

# Dubbed audio came out as noise (0.1.32)

His 0.1.29 dub file, 16.36 s, 1280x720 h264 + AAC LC 44100 Hz mono 128 kbps:
a valid audio track, right length, mean -18.1 dB, max -1.1 dB, crest 7.05.
Levels were fine. The waveform showed the audio switching between loud and
quiet every ~100 ms, and the loud stretches had exact-zero samples inside
them, which is what a broken sample stream looks like, not a quiet room.

## What the code did

The spool wrote each chunk at a byte offset worked out from the clip's
millisecond position: offset = ms * bytesPerMs. A 16-bit sample is two bytes
and a millisecond at 44.1 kHz is 44.1 samples, so the offsets came out as
0, 2028, 4057, 6085, 8114 - every other one odd. Each chunk after the first
started half a sample late, so the take decoded as a stream of fragments.

## What 0.1.32 does

- `DubTimeline.byteOffset` is gone; positions are frames.
- `DubCursor` counts frames and derives the byte offset as frames * 2.
- `DubSpool.writeAtBytes` writes at a frame-derived offset only.
- The recorder writes at `cursor.byteOffset`, which is always even.
- `everySpoolOffsetLandsOnTheFrameGrid` walks the offsets the spool produces
  and asserts each is even; `consecutiveChunksAreContiguousAndNeverOverlap`
  asserts the chunks tile the take exactly. Both fail against 0.1.31.

## Not verified

The host has no microphone. The tests write into the spool directly rather
than recording, so they prove the offsets are on the frame grid, not that a
recorded take sounds right. That needs his A24.

# The dub came out silent (0.1.33, and what 0.1.34 does about it)

His 0.1.32 dub: AAC LC 44100 Hz mono, 16.42 s, a valid stream, peak -38.7
dBFS, mean -53.1 dB, 6992 exact zeros out of 723968 samples. No structure
at all - a uniform near-silence rather than a quiet recording of a voice.

The boost could not have caused it: `AudioGain.gainFor` only ever raises,
and stops at +24 dB. -62.7 + 24 = -38.7, so the boost was already at its
ceiling on a take that arrived at about -63 dBFS.

## What the code was checked for

- Cursor and offsets: `DubCursor` counts frames, `advance` moves it after
  each write, `byteOffset` is frames x channels x 2, so a write cannot
  land off the frame grid, and the cursor sits at zero only while the
  player does.
- Take length: nothing downstream uses a millisecond length any more -
  `DubMuxer` requires `spool.frames > 0` and walks `spool.lengthBytes`.
- Boost: cannot produce zero, negative or NaN gain.
- Last chunk: `framesFitting` trims a chunk at the picture's end and
  returns 0 only once the cursor is already past it.

## What his phone then showed (0.1.33, the diagnostics build)

    {"stage":"dub","event":"levels",
     "detail":"mic_peak=26 spool_peak=26 frames=728813 written=728813"}

The microphone handed over a peak of 26 out of 32767 - the noise floor,
about -62 dB - and the spool preserved exactly that. The write path is
innocent, as `DubRecorderLevelTest` says independently. The same export
has the camera path measuring 2211 at 17:08, so the phone's microphone
works.

## Why the app is still the place to fix it

The dub's AudioRecord is 44100 Hz mono PCM 16-bit `AudioSource.MIC`, the
same as the camera path's `buildMicRecord`. The same code recorded a loud
take at 20:40 on 0.1.29; 0.1.30 to 0.1.32 changed the save path, the clip
length and the spool write, none of them the microphone. The difference
between the paths was never the configuration: the camera measures its
microphone sources before recording (MicProbe, written for the silent-clip
bug in 0.1.19) and the dub path never did.

## What 0.1.34 does

- Measures MIC and CAMCORDER at 44100 for 200 ms each before the take,
  records with whichever answers (`MicProbe.chooseSource`), and logs
  `dub mic_probe mic_peak=<mic> camcorder_peak=<camcorder> source=<...>`.
- If both are silent it says so on the screen instead of saving a quiet
  take.
- `DubRecorder` takes the source as a parameter, so the choice is a
  parameter of the recorder and not a constant inside it.

## Not verified

The source choice itself is device behaviour; only his phone can settle
which source answers there. The tests cover the rule (live MIC kept,
silent MIC gives way to a live CAMCORDER, both silent keeps MIC) and the
record-to-spool path with a known tone and a silence gap. The AAC encode
and the mux stay a phone check, because the build machine has no codec.

# The mocked microphone (0.1.34)

The recorder now takes its sound source as an argument, so a test can feed
it a known signal. `DubRecorderLevelTest` sends 1 s of 440 Hz tone at half
scale, half a second of digital silence and 1 s of tone through the real
recorder, cursor and spool, and checks that the peak and the RMS come out
within 0.01 of full scale and that the gap is still exactly zero. A second
test runs the boost: a take at 10% of full scale lands just under full
scale with nothing clamped. That single test covers both of tonight's
defects - the byte-misaligned chunks and a take that arrives quiet.

# Hide on the home screen (0.1.33, corrected in 0.1.34)

0.1.33 hid the whole app. His words: "i meant that Hide button in home
screen to hide the screen recording, not everything". 0.1.34 keeps the
title row, the camera section and the saved clips, and hides only the
status line and the "Screen recording" panel - its header, every option and
the Record/Stop button - with the button reading Show until it is pressed
again. `HideControlsTest` checks both directions and that the rest of the
screen stays usable.

# Diagnostics export (0.1.33)

The export opens with a header - build, versionCode, device, Android
version, time taken, entry count - the file name carries that same minute,
the on-screen list leads every entry with its own clock time, and the dub
recorder writes its `levels` and `mic_probe` lines. `DiagExportHeaderTest`
covers the header, the timed viewer lines and the file name.

# The dub came out silent because of the capture rate (0.1.35)

His 0.1.34 diagnostics settled it, and the evidence was inside one export:
the same probe function, on the same phone, measuring the same two sources.

- camera path, MicProbe at its own 16 kHz: mic_peak 1376, 2211, 1303, mic_test 9559.
- dub path, MicProbe called at the dub's 44.1 kHz: mic_peak 15 and 13, camcorder 24 and 19.

So the microphone works, both sources work, and the write path preserves
whatever it is given. What was broken was the capture configuration: this
phone does not feed a 44.1 kHz mono AudioRecord. It does not fail to
initialise either, which is why the recorder's state check passed and the
take was accepted - it delivers the noise floor.

`DubTimeline.SAMPLE_RATE` is now 16 kHz. The spool, the frame maths, the
cursor and the AAC encoder all take the rate from that one constant, so the
whole chain follows, and 16 kHz mono is the rate a phone call uses.

## What to look for next time

The `dub mic_probe` line in his diagnostics. At 16 kHz it should read in the
thousands. If it reads tens, the rate was not the whole story and the next
thing to check is the phone's capture route while the player runs.

# The home screen is the clips (0.1.35)

He settled the shape after a night of moving sections around: "the home
screen is mostly about the clips we have".

- `MainActivity` is the clip list with two buttons, "Camera with the script"
  and "Record the screen". It renders through `renderClips()` and refreshes
  on resume, so a clip made on either recorder is in the list on the way
  back.
- `ScreenRecordActivity` is new and owns the whole screen recording panel:
  start delay, auto stop, the six switches, the Record/Stop button, the
  status line, the consent and permission flow, and Hide - which takes the
  panel and the status line out of the shot, leaving the title row with Show.
- Each slider's value sits on its own line with its label and slider, in a
  boxed field inside the panel's right edge; switches clear of the edge; the
  Record button is inset; the clip action buttons share the width so none is
  clipped. That was his complaint on 0.1.34: "these are not in same line are
  confusing".

Tests: `HomeScreenTest` covers the home screen, the screen recording screen,
Hide and the one-line value rows; `MainActivityRenderTest` follows the new
home.

# The export dropped every new line, and the input route is logged (0.1.38)

His 0.1.37 export arrived with the dub's new lines logged on the phone and
replaced with "details omitted" on the way out. `DiagLog.sanitize` keeps a
detail only when it matches a known-safe shape, and the new lines had none,
so the measurement he was asked for never reached the file.

The shapes are there now: the source readings, the input list, the probe
peaks with and without a player, and the take's peaks and loud chunks. A
test runs the strings the app itself produces through the same filter, so a
log line added without a pattern fails the build instead of disappearing.

The input route is logged twice per dub - once with no player in the
process, again once the take runs - as numbers and fixed names: how many
input devices the system offers, which one the recorder reports routing
from, whether Bluetooth, wired or USB inputs are present, whether SCO is on,
the audio mode, the system microphone mute, the media volume against its
maximum, and how many other apps are recording and with which sources. His
0.1.38 export carried every one of them.

The system mute is Android's own. Samsung's microphone privacy toggle has no
public API, and the export does not claim to have checked it.

Tests: `DiagLogExportTest` runs the producer's own strings through
`DiagLog.sanitize`.

# Every microphone source the phone will open (0.1.39)

His 0.1.38 route export answered the routing question - the recorder is on
the built-in microphone and nothing else is connected - and left the source
question open: the app picks an AudioSource, the system picks the device,
and the dub's microphone had answered 84 counts of 32767 over sixteen
seconds.

So the dub opens every source the phone will offer, one at a time for 300 ms,
and logs the peak each one answers and the device it actually routed from.
It also lists every input device by type, id and name, with names reduced to
letters, digits, spaces and dashes before they reach the log. His 0.1.39
export read:

- default(0) 53, mic(1) 44, camcorder(5) 69 routed none, voice_recognition(6)
  23, voice_communication(7) 0, unprocessed(9) 2, and the verdict "no
  microphone source carried a signal".
- four input devices: builtin_mic(15) id 13 and id 14, telephony(18) id 17,
  other(25) id 19.
- the takes that followed read mic_peak 14124, 4416 and 3258.

That is what the sweep is for, and why its verdict is not a verdict on the
microphone: 300 ms with nobody speaking measures the room, and at that moment
the room was quiet. The takes, with him speaking, carried signal.

Also in this build: the screen recorder's Hide button is gone, because it hid
the panel holding the Record button and left the header strip in the shot,
and a back arrow to the clips is in its place. A running recording keeps
running when the arrow is used; the notification stops it.

Tests: `DiagLogExportTest` covers the source and input shapes.

# The dub opens first, and every label fits at his size (0.1.40)

His 0.1.39 screenshots showed what a render at the default text scale hid:
TEST MIC broken into columns, WIDTH as WIDT/H, HIDE clipped off the right
edge, buttons of different heights in one row, and the dub header on two
lines. His report on the dub screen: it took too long to open, and the probe
was the cause.

The sweep is off the open path. It starts once the first frame is posted, on
its own thread, and the meter says "checking the microphone..." until it has
an answer. The open logs `ready` with the milliseconds it took to become
interactive, and the sweep logs `probe_done` with what it cost, so his next
export carries both numbers instead of an impression. The idle meter waits
for the sweep, because both open the microphone, and a take tapped during the
sweep waits for it too.

The meter holds no verdict before a reading. It printed "no signal" beside
"checking the microphone...", which is the meter answering a measurement that
had not happened; `LevelMeter.checking()` carries no words and no fill, both
screens start in it, and "no signal" now means what it says.

Labels: every button in a row is 46 dp tall and takes width by its label,
labels are drawn in capitals whatever the host theme says, the dub header is
one line with the file name ellipsised in the middle, and the camera's bottom
row reads back arrow, Record, Clip 20s, Hide with Record still the primary.
The arrow carries "Back to the clips" for a screen reader.

The renders are made at 411 dp and font scale 1.3, his phone's, and assert
one line per label, the row inside its width, and 3 dp of visible space in
every cell. The Clip length dialog is measured the same way; no offscreen
capture of it draws the preset words, so it is verified by measurement only.

Tests: `MeterScreensRenderTest`, `TeleprompterOptionsRowRenderTest`,
`DubOpenTest`, `LevelMeterRenderTest`.

# The microphone can go quiet on its own (open, 0.1.40)

The 0.1.40 export taken 2026-12-18 09:08 holds a silent dub take: mic_peak
77, loud_chunks 0 of 260, over the full sixteen seconds. The same build
family recorded 5248 with 249 of 260 loud at 07:42 that morning, and 0.1.38
recorded 84 with 0 of 260 the night before with no sweep running at all. So
this comes and goes, and it is not one defect that has been fixed.

What that export rules out:

- The sweep. `probe_done` carries ms=3660 measured inside the probe thread,
  and the sweep's last microphone line is `mic_no_player` at 09:07:00.869, so
  it released the microphone 855 ms before the take started at 09:07:01.736.
  The `probe_done` line only appeared 17 ms after the start because it was
  written from the UI thread; 0.1.40 writes it from the probe thread now, so
  the order in the log is the order on the phone.
- The dub's own capture path, as far as this export can: the camera screen's
  Test mic, which shares nothing with the dub but the microphone, read 71 at
  09:05:48, 706 at 09:06:01 and 74 at 09:07:58 in the same session. Whether he
  was speaking during those three checks is not in the log, so they do not
  settle whether the microphone could hear him.

The probe readings in this export are not evidence either way: they are taken
while nobody is speaking, so 20 to 70 there is room tone. The take at 07:42
read 5248 on the same sources, which is the same kind of evidence pointing the
other way, and a sixteen-second take that came back at 77 with 0 of 260 loud
against 249 of 260 that morning is the anomaly to explain.

Android's mute flag reads false and no other recording client is present, and
his Microphone access switch is on, so the system switch was not it either.

## The voice memo settled it: the phone, not the app

He recorded 6.25 seconds in Samsung's own Voice Recorder, outside Bidik
entirely, and it came back at max_volume -51.2 dB and mean -65.3 dB. Speech
sits around -20 to -10 dB, so that is room tone: the phone was not delivering
audio to any app, and no change of ours would have saved the 09:07 take. He is
checking the microphone opening and any case or dust over it.

This is not a defect that was fixed. It is a phone that stopped delivering
audio, on the same build family that recorded 5248 that morning.

What the app keeps from the day, because it is right either way:

- A dub take starts on CAMCORDER, on every phone, until something says
  otherwise, and moves to MIC only when CAMCORDER is silent and MIC answers.
  The three-way test on his A24 is what settled it: Bidik's dub and Samsung's
  Voice Recorder, both on MIC, came back as room tone, while the phone's
  camera, which records through CAMCORDER, recorded his voice. Starting on
  "whichever source the meter last heard something from" failed for the reason
  a bar cannot fix: room tone counts as something, so it kept choosing MIC.
  The camera screen's Test mic measures both sources every time and remembers
  the louder one, which is what a take used to prefer and no longer needs to.
- A take checks itself after about four tenths of a second. When that is
  silent it closes the microphone, measures the other source for 250 ms, and
  reopens on it if that one answers, writing into the same spool, so the loss
  is a fraction of a second rather than the take. Both readings go in the log,
  and a refused switch is logged too.
- The meter releases the microphone when its screen is left, on pause for the
  dub screen and on stop for the camera screen. It used to be released only on
  destroy, so leaving a screen with Home or recents left it opening the
  microphone every 380 ms behind whatever he used next.
- A take that captured almost nothing says so on the status line before he
  saves or exports it, with the reading behind it.

`DubSourceSwitchTest` fails if a take can sit on a silent source while the
other one answers, and fails if it moves to a source that measured nothing.
`DubOpenTest.aSilentTakeSaysSoBeforeHeExportsIt` fails if a silent take ends
without the warning, which is what happened to him: the take was saved and
previewed with 77 of 32767 on it and nothing said.

## 0.1.42: CAMCORDER records a dub on his phone

His first dub on 0.1.42 came back with 16.5 seconds of audio at max_volume
-17.2 dB overall, -18.0 dB in the first two seconds and -17.2 dB after them.
There is no silent head by measurement, so the source was the whole of the
silence: the same take shape on MIC read 77 counts and 0 loud chunks.

# The first word was clipped (0.1.43)

With the source fixed, the next thing he heard was narrower: the opening
syllable was cut off, because the recorder started a beat after the screen
said it had. Nothing was wrong with the level; the take simply was not
listening yet.

The recorder now opens before the countdown rather than after it, and the
countdown runs three, two, one at 700 ms each over the picture, big enough to
read at a glance. Nothing is written during the count: the spool is laid out
on the player's clock and the player has not started, so the head of the
recording cannot be lost by waiting. The count is what gives him time to be
ready; the recorder opening first is what makes being ready enough.

Two lines in the export measure the tap: `take_armed` with the milliseconds
from the tap to the recorder capturing, and `take_start` with the
milliseconds from the tap to the picture running. `DubOpenTest.
theRecorderListensBeforeTheCountEnds` fails if the recorder is not listening
while the count shows, or if the take has written anything before the picture
runs.

# Camera mode: sound and wide format (0.1.19)

What the first real-device clip exposed, what was changed, and what is
still only proven on a machine without a camera.

## The two device findings (2026-12-15, Galaxy A24)

1. **The clip had no audio track at all.** Not a quiet track: the file had
   no audio stream, so the microphone was never configured on the encoder.
2. **The clip was upright but portrait.** The clip is for a video someone
   else will cut, and that video is horizontal.

## What was wrong, from the code

- The microphone state lived in a field that was only ever set from the
  permission dialog's callback, and that dialog was only opened while the
  camera was still missing. A phone that had already allowed the camera
  therefore opened the screen without ever asking for the microphone, and
  `startRecording` skipped `setAudioSource`/`setAudioEncoder` entirely -
  which is exactly a file with no audio stream.
- The activity was locked to portrait in the manifest, so the sensor frame
  was recorded with a rotation hint that made a portrait file, and the
  front-camera hint added the device angle instead of subtracting it: fine
  while the phone is upright, 180 degrees wrong once it is turned.

## What changed

- The microphone is read from the system every time it matters
  (`micGrantedNow()`), never from a remembered flag. The screen asks for
  whatever is missing (camera, microphone, or both) on open, and when the
  microphone is still not allowed it says **sound is off** and shows
  **Allow sound** rather than silently recording video only.
- Recording is horizontal by default, with a **Format: horizontal /
  vertical** toggle that sets the screen orientation and re-lays the script
  panel. The saved clip's rotation is now `sensor - device` for both
  cameras, which is upright in portrait and in either landscape direction.
- The preview keeps the sensor frame's own shape: in a wide frame it fills
  the height instead of being stretched.

## Checked here (no camera on the host)

- `TeleprompterSoundTest`: with only the camera allowed, the screen offers
  **Allow sound** and says the clip would be silent; with the microphone
  allowed there is nothing to fix. These fail against 0.1.18's behaviour.
- `TeleprompterOrientationTest`: the rotation arithmetic for both landscape
  directions, upside down, and a sensor mounted at 0 degrees. The wide-clip
  case fails against 0.1.18's front-camera formula.
- `TeleprompterFormatTest`: horizontal is the default, the toggle switches
  to portrait and back, and a wide frame renders the script at 20sp or more
  with Start, Back and the format toggle on screen
  (`bidik-teleprompter-landscape.png`).

## Not checked here

- A real wide recording: encoder start, the 20-second stop, and the saved
  file's rotation on the phone. Only the phone can show that.
- Whether the microphone reaches the file as audible sound. The test proves
  the encoder is configured with an audio source; it cannot prove the
  phone's microphone actually captured speech.

# The wide clip played upside down (0.1.20)

The 0.1.19 device clip had sound and was wide, but every frame was upside
down - 180 degrees off.

## What was wrong

0.1.19 used one rotation rule for both cameras: the sensor angle minus the
device angle. That is right for the back camera. The front camera adds
instead of subtracting, which is the documented MediaRecorder orientation
for a mirrored camera. Two device results, same phone, pin it:

- 0.1.18 recorded upright in portrait with the front camera. Portrait means
  device angle 0, so the working hint was the sensor angle alone.
- 0.1.19 subtracted in landscape as well, and the clip came out exactly
  180 degrees off.

Adding for the front camera satisfies both; subtracting satisfies only the
first. `TeleprompterOrientationTest` now covers the front camera in
portrait, both landscape directions and upside down, plus the back camera,
and the front landscape cases fail against 0.1.19's arithmetic.

## Diagnostics

Each clip now logs a `geometry` event with the camera's own numbers -
`sensor`, `rotation`, `front` - so a clip that still plays the wrong way up
says exactly which input was wrong instead of needing another guess.

## Still not verified here

- That the wide clip is upright on the phone. Only the phone can show that;
  the arithmetic is pinned by the two device results above and the tests,
  not by a recording on this machine.
- **The preview's own orientation.** The preview is the camera's raw
  surface with no transform applied, so it is not necessarily drawn the
  same way as the file. If the saved clip is upright while the preview
  looks wrong (or the other way round), that is a preview transform issue,
  separate from the saved file, and it needs a device to judge.

## Why the screen's rotation value, not a second sensor read

He asked for the accelerometer. The value already used,
`Display.getRotation()`, is the system's own answer computed from the motion
sensors, and this screen sets itself to `SCREEN_ORIENTATION_SENSOR_LANDSCAPE`,
which follows the sensor in both landscape directions and ignores a user
auto-rotate lock. It is read at the instant recording starts, not when the
screen opened, so turning the phone just before tapping Start is picked up.

0.1.19's 180-degree error came from the front camera's sign, not from where
the device angle came from. Adding a second sensor path would duplicate the
system's own filtering and bring its own sign convention, which can only be
settled on a phone - the next clip would be a coin flip instead of a fix.
The clip's own log now carries `sensor`, `rotation` and `front`, so if a
clip still plays the wrong way up, the next report is decisive.

# The track existed but was digital silence (0.1.20)

The 0.1.19 clip had a real AAC track - 44.1 kHz mono, full length - with a
mean level of -71 dB and a peak of -53 dB: digital silence plus noise floor,
not speech. So the permission, the encoder and the muxer were all fine and
the microphone input was empty.

## What 0.1.20 does about it

- Before each clip the level each candidate source actually delivers is
  measured for 200 ms (`MicProbe.measure`): MIC first, and CAMCORDER when
  MIC measures nothing. The source that has a signal is the one recorded.
- The measurements are logged (`mic_probe` with `mic_peak`, `camcorder_peak`)
  so the next clip's log says whether the phone fed the microphone at all.
- When neither source delivers a signal, the screen says the microphone is
  delivering silence instead of saving another silent clip unexplained.
- `MicProbeTest` pins the measurement, the silence threshold and the source
  choice, including 0.1.19's -53 dB peak as silent.

## Still not verified here

- That the phone now records audible sound. The probe proves whether the
  microphone delivers a signal at record time; if the log shows a healthy
  `mic_peak` and the file is still silent, the fault is downstream of the
  input and the next step is recording audio through AudioRecord +
  MediaCodec instead of MediaRecorder.

# The screen drew the script twice (0.1.21)

The 0.1.20 device screenshot showed the script twice - a large faded copy
behind the editable field - with the "microphone: hearing you" status line
drawn on top of the script.

## What was wrong

The overlay and the field were both live from the moment the screen opened,
and the overlay's height was a fixed 46% of the screen. In landscape that
box ran down over the bottom panel, so the big script copy sat behind the
field and behind the status line.

## What 0.1.21 does

- **One mode at a time.** The field shows while the script is edited and the
  overlay shows otherwise; starting a clip switches to the overlay. A blank
  script opens in editing mode.
- **The overlay is sized from the space that is actually free** above the
  panel, measured after layout, so it can never reach the controls or the
  status line.
- **Drag to move, A- / A+ for size**, both kept for next time, clamped so the
  script cannot be pushed off the screen or under the controls.
- **Hide** clears the controls for a clean look at the preview; a tap on the
  preview brings them back.
- `TeleprompterLayoutTest` pins the size steps, the height and the drag
  clamping; `TeleprompterFormatTest` renders the recording-mode landscape
  screen and asserts the overlay stays clear of the panel and that the field
  and overlay are never visible together.

## Still not verified here

- How it looks on his phone: the panel height, the drag feel and the text
  sizes are checked in a rendered layout, not on the device.
- The preview is still the camera's raw surface with no transform, so what
  he sees when the controls are hidden is the camera's frame, not
  necessarily framed the way the saved file is rotated. The saved file's
  rotation is the part that is pinned by device results.

# The script could not go low enough (0.1.23)

He wanted the script lower, down at the height of the lens on the left edge.
The block was clamped to the strip above the control panel, so the bottom of
the screen was out of reach.

## What 0.1.23 does

- With the controls showing, the block still stops just above the panel, so
  the buttons never cover the words.
- With the controls hidden it can be dragged over the whole picture, down to
  a margin from the bottom edge, always fully on screen.
- Its height does not change when the controls are hidden, so hiding them
  never resizes the script under his hands.
- The stored position is the one he dragged to, so hiding the controls again
  puts the block back where he left it; showing them only pulls it up as far
  as the panel requires.

## Evidence, and what kind

Rendered layout only: `TeleprompterFormatTest` drags the block down twice,
once with the controls showing and once with them hidden, and asserts the
second position is lower and that the block's bottom stays inside the screen.
There is no device evidence for the drag feel or for where the block sits
relative to the lens.

# The countdown vanished with the controls hidden (0.1.24)

He tapped to start a clip with the controls hidden and saw no 3-2-1.

## The cause, from the code

The countdown numeral's top offset was clamped to 56dp above the bottom of
the range, without asking how tall the numeral is. The numeral is 96sp - a
quarter of a 1080px screen. 0.1.22 kept the script block above the panel, so
the clamp never mattered; 0.1.23 let the block go down to the bottom edge, and
from then on a tap with the block low pushed the numerals below the screen.
The countdown was running the whole time and the clip started normally: only
the numerals were off screen, which is exactly "the countdown miss".

## What 0.1.24 does

- `TeleprompterLayout.countdownTop` places the numeral from its own height:
  above the script block when there is room, below it when there is not, and
  pinned inside the screen when neither fits. It can never go off screen.
- The numeral sits at the left edge, where he looks at the lens, instead of
  centred across the picture.
- Tests: `TeleprompterLayoutTest` covers the three placements, and
  `TeleprompterFormatTest` hides the controls, drags the script to the bottom,
  taps to start, and asserts the numeral is visible, fully on screen, clear of
  the script and in the left third. That test fails against 0.1.23.

## What the rendered layout did and did not reproduce

A probe that dragged the script to the bottom and tapped to start did **not**
reproduce a numeral below the screen edge on the rendered layout: the numeral
was on screen there. So the off-screen clamp is a real defect in the maths
(the numeral is 96sp and the old clamp allowed 56dp), but it may not be the
whole story on his phone. The other plausible cause is contrast: the frame he
sent is a bright white ceiling, and the numeral was white text with a shadow.
0.1.24 covers both - the numeral sits in the upper middle of the picture at the
left, wholly on screen, is capped at a fifth of the screen height, and now has
a dark pill behind it. The countdown also logs `top` and `screen` per numeral,
so a countdown he still cannot see says exactly where it was.

## Still rendered-layout evidence

How the numeral reads against a real scene at arm's length is a phone
question; the placement maths and its on-screen guarantee are not.

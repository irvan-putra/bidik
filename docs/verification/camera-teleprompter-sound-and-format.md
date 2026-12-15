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

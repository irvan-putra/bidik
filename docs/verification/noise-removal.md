# Background noise removal with rnnoise (0.1.29)

His request, 15 December: "also add background noise removal for recorded
videos". Asked which way to do it, he answered "1. Yes": the native remover.

## What it does

A saved MP4 gets a **Clean up** button beside Trim, Dub and Louder. It
measures the sound, says what it found in plain words and dB, and on
confirmation writes `bidik-<stamp>-clean.mp4`: the picture copied unchanged,
the sound decoded, cleaned by rnnoise, and encoded again as 48 kHz mono. The
original is only ever read.

## Why a native library

- Android's own `NoiseSuppressor` is an `AudioEffect` bound to an audio
  session (`AudioRecord.getAudioSessionId()`), so it cleans live capture. It
  cannot be applied to a saved file, which is what he asked for.
- A pure-Kotlin spectral gate is the family of estimator rnnoise was built to
  beat: it helps hiss and hum, and does little for other people talking. It
  was the fallback, not the choice.
- rnnoise is Xiph/Mozilla, BSD-3-Clause (vendored `COPYING`), a small
  recurrent network plus a pitch filter, real-time at 48 kHz on a low-power
  CPU by its own paper (Valin, MMSP 2018).

## How it is built

- The C sources are vendored unchanged under `app/src/main/cpp/rnnoise/`
  with a minimal `config.h` (the portable C path: no NEON, no SSE), so the
  build needs no network and what runs on his phone is what is in the repo.
- `rnnoise_jni.c` is the whole bridge: create, process one 480-sample frame
  in place, destroy. The Kotlin side (`Rnnoise`) loads the library and reports
  `available = false` instead of crashing when an ABI is missing.
- `LinearResampler` turns the source's rate and channels into 48 kHz mono
  with linear interpolation, streaming, with a carry so chunk boundaries do
  not click. The cleaned output stays at 48 kHz mono: resampling back would
  add a second resampler for no audible gain.
- The picture and audio are joined by the same `Mp4VideoAudio.copy` the
  louder copy and dubbing use.
- Stripped `libbidikrnnoise.so` for arm64-v8a: 125,408 bytes (measured by the
  native build job).

## Tests

- `SoundCleanTest`: a saved MP4 offers Clean up and a GIF does not; a missing
  native library is reported through `SoundCleaner.plan` and `clean` throws
  instead of crashing (the host is exactly that case); the resampler passes
  the same rate through, turns 4,410 samples at 44.1 kHz into about 4,800 at
  48 kHz without changing a constant level, and averages stereo to mono.
- `AudioGainTest` (already there) covers the level measurement and dB maths
  the screen reports.

## Not verified

- rnnoise has never run: the host has no arm64 library, so `Rnnoise.available`
  is false there and every cleaning path stops at the guard. The first clean
  on his A24 is the first execution of the C code, the JNI bridge, the
  resampler feeding it and the 48 kHz encode.
- How much noise it actually removes, and whether his voice survives it
  intact, is a listening question on his phone.
- Speed: rnnoise is real-time by design, but the decode, resample, clean and
  encode chain on an A24 is unmeasured. A 14 s clip should be a second or
  two; a 10-minute recording is the case to watch.
- The APK grows by the library: about 125 KB stripped, plus the ZIP overhead.

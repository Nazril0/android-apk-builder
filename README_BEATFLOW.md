# BEATFLOW — Native Android Rhythm Game

Built on top of [`wasishah33/android-apk-builder`](https://github.com/wasishah33/android-apk-builder) (Gradle 8.0, AGP 8.1.4, Kotlin 1.9.0, GitHub Actions CI/CD).

## Features Implemented
- **100% Offline Native Kotlin Android App** (`minSdk 26` / Android 8.0+, `targetSdk 34`, locked `sensorLandscape`, no `INTERNET` permission).
- **Premium Futuristic Landscape UI**: Dark navy/almost-black base, electric cyan primary accent, violet/magenta secondary accents, subtle glass panels, animated audio-wave home screen, adaptive vector icon, splash screen, English & Bahasa Indonesia localization.
- **Local Music Library**: Storage Access Framework (`ADD FILE`, `ADD FOLDER`), MediaStore device scanner (`SCAN DEVICE`), MP3/WAV/FLAC/M4A decoding via `MediaExtractor` + `MediaCodec`, search, sort (Title/Artist/Duration/Recent), album artwork, SQLite metadata + JSON beatmap cache, live analysis progress & cancellation.
- **Song Configuration**: 4-lane & 5-lane modes with live visual lane preview, 5 difficulties (`EASY`, `NORMAL`, `HARD`, `EXPERT`, `EXTREME`), and exact 6 speed settings (`SLOW 0.50x`, `SLOW+ 0.75x`, `MEDIUM 1.00x`, `FAST 1.25x`, `FAST+ 1.50x`, `SONIC 2.00x`).
- **Native `SurfaceView` Gameplay Engine (No WebView)**: Perspective note highway, multi-touch piano buttons, `TAP`/`HOLD`/`DOUBLE`/`CHORD` notes, `PERFECT`/`GREAT`/`GOOD`/`MISS` judgments, pre-allocated particle pool, audio-reactive background waves, hit-line glow, animated combo counter, pause/resume/restart.
- **Authoritative Audio Synchronization**: Single monotonic clock anchored to `MediaPlayer` with pitch-preserving `PlaybackParams` speed control (`0.50x`–`2.00x`), drift correction, and configurable Audio Offset + Input Calibration.
- **Beat This! ONNX Runtime Pipeline + DSP Frontend**:
  - Exact verified `CPJKU/beat_this` `LogMelSpect` port (`22050 Hz`, `n_fft=1024`, `hop=441` / `50 fps`, `n_mels=128`, Slaney scale, `power=1`, `ln(1 + 1000 * mel)`).
  - Windowed-sinc FIR resampler (`Resampler.kt`).
  - Chunked ONNX Runtime inference (`1500` frames / 30s, `6`-frame border overlap) via `com.microsoft.onnxruntime:onnxruntime-android:1.17.1`.
  - Pure-Kotlin peak-picking & downbeat alignment (`BeatThisPostprocessor.kt`).
  - Transparent status reporting: uses `Beat This! ONNX` whenever `beat_this.onnx` is bundled in `app/src/main/assets/` or imported in Settings. When no `.onnx` file is installed, falls back transparently to multi-band spectral flux onset detection + autocorrelation beat tracking (`DSP Spectral Flux (No ONNX model loaded)`).
- **Evidence-Driven Chart Generation**: Generates 5 distinct playable charts from the same analyzed song using real beats, downbeats, onsets, spectral centroid, and frequency band energy with anti-jack ergonomics (never random notes).
- **Interactive Beatmap Editor**: Waveform display, timeline, beat (cyan) / downbeat (violet) / onset (magenta) markers, Place / Delete / Shift modes, Undo stack, preview playback synced to audio clock, save & reload locally.
- **Results & Records**: Animated grade reveal (`S+`–`D`), Full Combo & New Record badges, judgment breakdown, persistent SQLite personal records.
- **Settings**: Master/Music/SFX volume, FX toggles, Note Size, Audio Offset, Input Calibration, Performance Mode, Language toggle (`EN`/`ID`), and ONNX Model SAF importer.

## Enabling the Beat This! ONNX Model (25–50 MB INT8 target)
No pre-trained `.onnx` binary is committed to this repo (the upstream `CPJKU/beat_this` FP32 checkpoint is ~79–97 MB). To export and INT8-quantize the real model:

```bash
pip install torch torchaudio onnx onnxruntime beat-this
python scripts/export_beat_this_onnx.py \
  --checkpoint final0 \
  --out app/src/main/assets/beat_this.onnx \
  --quantize-int8
```
You can also copy the exported `.onnx` file onto your Android device and import it offline from **Settings → IMPORT ONNX MODEL**.

## Building the APK via GitHub Actions
Push this repository to GitHub (`main` branch). `.github/workflows/android-build.yml` runs automatically:
1. `./gradlew testDebugUnitTest`
2. `./gradlew assembleDebug`
3. `./gradlew assembleRelease`
4. Uploads `beatflow-debug-apk`, `beatflow-release-apk`, and `beatflow-build-reports` artifacts.

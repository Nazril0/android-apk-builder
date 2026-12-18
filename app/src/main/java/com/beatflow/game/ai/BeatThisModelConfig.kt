package com.beatflow.game.ai

/**
 * Verified model specifications from CPJKU/beat_this (ISMIR 2024):
 *   https://github.com/CPJKU/beat_this
 *
 * LogMelSpect preprocessing:
 *   sample_rate    = 22050 Hz (mono)
 *   n_fft          = 1024
 *   hop_length     = 441  (exact 50.0 fps)
 *   f_min          = 30.0 Hz
 *   f_max          = 11000.0 Hz
 *   n_mels         = 128
 *   mel_scale      = "slaney"
 *   normalized     = "frame_length"
 *   power          = 1 (magnitude)
 *   log_multiplier = 1000.0
 *
 * ONNX tensor contract:
 *   Input:  float32 [1, time_frames, 128]
 *   Output: beat logits float32 [1, time_frames], downbeat logits float32 [1, time_frames]
 *   Chunking: chunk_size = 1500 frames (30s), border_size = 6 frames overlap
 */
object BeatThisModelConfig {
    const val SAMPLE_RATE = 22050
    const val N_FFT = 1024
    const val HOP_LENGTH = 441
    const val F_MIN = 30.0
    const val F_MAX = 11000.0
    const val N_MELS = 128
    const val LOG_MULTIPLIER = 1000.0f
    const val FPS = 50.0f

    const val CHUNK_FRAMES = 1500
    const val BORDER_FRAMES = 6

    const val ASSET_MODEL_FILENAME = "beat_this.onnx"
    const val IMPORTED_MODEL_FILENAME = "beat_this_imported.onnx"
}

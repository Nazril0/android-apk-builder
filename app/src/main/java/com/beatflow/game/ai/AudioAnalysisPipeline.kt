package com.beatflow.game.ai

import android.content.Context
import android.net.Uri
import com.beatflow.game.audio.AudioDecoder
import com.beatflow.game.audio.LogMelSpectrogram
import com.beatflow.game.audio.OnsetAnalyzer
import com.beatflow.game.audio.Resampler
import com.beatflow.game.model.AnalysisSource
import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.SongTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * End-to-end offline audio analysis pipeline:
 *   1. Decode local audio to mono PCM (MediaExtractor + MediaCodec)
 *   2. Resample to 22,050 Hz (windowed-sinc FIR resampler)
 *   3. Compute 128-bin Slaney Log-Mel Spectrogram (50 fps, hop=441, n_fft=1024)
 *   4. Run chunked Beat This! ONNX inference (if model installed) OR transparent DSP fallback
 *   5. Detect multi-band onsets, spectral centroid, and tempo-change segments
 *   6. Extract waveform peaks and energy envelope for editor & reactive visuals
 */
class AudioAnalysisPipeline(private val context: Context) {

    private val onnxEngine = BeatThisOnnxEngine(context)
    private val melFrontend = LogMelSpectrogram(
        sampleRate = BeatThisModelConfig.SAMPLE_RATE,
        nFft = BeatThisModelConfig.N_FFT,
        hopLength = BeatThisModelConfig.HOP_LENGTH,
        fMin = BeatThisModelConfig.F_MIN,
        fMax = BeatThisModelConfig.F_MAX,
        nMels = BeatThisModelConfig.N_MELS,
        logMultiplier = BeatThisModelConfig.LOG_MULTIPLIER
    )

    suspend fun analyze(
        track: SongTrack,
        onStageProgress: (stage: String, progress: Float) -> Unit
    ): AudioAnalysisResult = withContext(Dispatchers.Default) {
        val uri = Uri.parse(track.uriString)

        onStageProgress("Decoding audio…", 0.05f)
        val decoded = AudioDecoder.decodeToMonoFloat(context, uri) { p ->
            onStageProgress("Decoding audio…", 0.05f + p * 0.28f)
        }

        onStageProgress("Resampling to 22,050 Hz…", 0.34f)
        val resampled = Resampler.resample(
            decoded.monoPcm,
            decoded.sampleRate,
            BeatThisModelConfig.SAMPLE_RATE
        )
        val waveformPeaks = OnsetAnalyzer.buildWaveformPeaks(resampled, targetBars = 700)

        onStageProgress("Computing Log-Mel spectrogram…", 0.42f)
        val spec = melFrontend.compute(resampled) { p ->
            onStageProgress("Computing Log-Mel spectrogram…", 0.42f + p * 0.24f)
        }

        onStageProgress("Detecting onsets & accents…", 0.68f)
        val onsets = OnsetAnalyzer.detectOnsets(spec)

        val onnxBeats = if (onnxEngine.checkModelStatus() is BeatThisOnnxEngine.ModelStatus.Ready) {
            onStageProgress("Running Beat This! ONNX…", 0.72f)
            onnxEngine.runInference(spec.data, spec.numFrames, spec.nMels) { p ->
                onStageProgress("Running Beat This! ONNX…", 0.72f + p * 0.20f)
            }
        } else {
            null
        }

        val (source, beats) = if (!onnxBeats.isNullOrEmpty()) {
            AnalysisSource.AI_ONNX_BEAT_THIS to onnxBeats
        } else {
            onStageProgress("Tracking beats (DSP mode)…", 0.85f)
            AnalysisSource.DSP_SPECTRAL_FLUX to OnsetAnalyzer.trackBeatsFallback(spec, onsets)
        }

        onStageProgress("Detecting tempo changes…", 0.94f)
        val (avgBpm, tempoSegments) = OnsetAnalyzer.detectTempoSegments(beats, decoded.durationSec)
        val overallConf = if (beats.isEmpty()) 0f else beats.map { it.confidence }.average().toFloat()

        // Downsample energy envelope to 20 fps for low-memory gameplay reactivity
        val energyStride = (spec.fps / 20f).toInt().coerceAtLeast(1)
        val compactEnergy = FloatArray((spec.frameEnergy.size + energyStride - 1) / energyStride) { i ->
            val idx = (i * energyStride).coerceAtMost(spec.frameEnergy.size - 1)
            spec.frameEnergy[idx]
        }
        val maxE = compactEnergy.maxOrNull()?.coerceAtLeast(1e-5f) ?: 1f
        for (i in compactEnergy.indices) compactEnergy[i] = (compactEnergy[i] / maxE).coerceIn(0f, 1f)

        onStageProgress("Finalizing beatmap…", 1.0f)

        AudioAnalysisResult(
            trackId = track.id,
            durationSec = decoded.durationSec,
            sampleRate = BeatThisModelConfig.SAMPLE_RATE,
            analysisSource = source,
            averageBpm = avgBpm,
            beats = beats,
            onsets = onsets,
            tempoSegments = tempoSegments,
            waveformPeaks = waveformPeaks,
            frameEnergy = compactEnergy,
            energyFps = spec.fps / energyStride,
            overallConfidence = overallConf
        )
    }
}

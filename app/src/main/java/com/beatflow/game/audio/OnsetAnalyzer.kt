package com.beatflow.game.audio

import com.beatflow.game.model.BeatEvent
import com.beatflow.game.model.OnsetEvent
import com.beatflow.game.model.TempoSegment
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Multi-band spectral flux onset detector, tempo-change tracker, and fallback beat tracker
 * (used cleanly alongside Beat This! ONNX, or as a transparently labeled DSP fallback when no
 * .onnx model file is loaded).
 */
object OnsetAnalyzer {

    fun detectOnsets(spec: LogMelSpectrogram.SpectrogramResult): List<OnsetEvent> {
        val frames = spec.numFrames
        if (frames < 4) return emptyList()
        val nMels = spec.nMels

        // SuperFlux-style half-wave rectified spectral flux on log-mel bins
        val flux = FloatArray(frames)
        for (t in 1 until frames) {
            var sum = 0f
            val curOff = t * nMels
            val prevOff = (t - 1) * nMels
            for (m in 0 until nMels) {
                val diff = spec.data[curOff + m] - spec.data[prevOff + m]
                if (diff > 0f) sum += diff
            }
            flux[t] = sum / nMels
        }

        // Normalize flux
        var maxFlux = 1e-6f
        for (f in flux) if (f > maxFlux) maxFlux = f
        for (t in flux.indices) flux[t] /= maxFlux

        // Adaptive local-median/mean peak picking
        val winRadius = (spec.fps * 0.28f).toInt().coerceAtLeast(6)
        val minSpacingFrames = (spec.fps * 0.075f).toInt().coerceAtLeast(3) // 75ms refractory
        val rawOnsets = mutableListOf<OnsetEvent>()
        var lastPeak = -minSpacingFrames

        for (t in 2 until frames - 2) {
            val valCur = flux[t]
            if (valCur < 0.09f) continue
            // Local maximum check (±2 frames)
            if (valCur < flux[t - 1] || valCur < flux[t + 1] ||
                valCur < flux[t - 2] || valCur < flux[t + 2]
            ) continue

            val lo = (t - winRadius).coerceAtLeast(0)
            val hi = (t + winRadius).coerceAtMost(frames - 1)
            var sum = 0f
            var count = 0
            for (k in lo..hi) {
                sum += flux[k]
                count++
            }
            val localMean = sum / count.coerceAtLeast(1)
            val threshold = localMean * 1.48f + 0.045f

            if (valCur > threshold && (t - lastPeak) >= minSpacingFrames) {
                val bOff = t * 3
                val lowE = spec.bandEnergies[bOff]
                val midE = spec.bandEnergies[bOff + 1]
                val highE = spec.bandEnergies[bOff + 2]
                val totalE = (lowE + midE + highE).coerceAtLeast(1e-6f)
                rawOnsets.add(
                    OnsetEvent(
                        timeSec = t / spec.fps,
                        strength = valCur.coerceIn(0f, 1f),
                        spectralCentroid = spec.spectralCentroids[t].coerceIn(0f, 1f),
                        lowEnergy = (lowE / totalE).coerceIn(0f, 1f),
                        midEnergy = (midE / totalE).coerceIn(0f, 1f),
                        highEnergy = (highE / totalE).coerceIn(0f, 1f)
                    )
                )
                lastPeak = t
            }
        }
        return rawOnsets
    }

    /**
     * DSP beat tracker fallback using spectral flux autocorrelation + phase tracking.
     * Used only when the Beat This! ONNX model file is unavailable.
     */
    fun trackBeatsFallback(
        spec: LogMelSpectrogram.SpectrogramResult,
        onsets: List<OnsetEvent>
    ): List<BeatEvent> {
        val frames = spec.numFrames
        val fps = spec.fps
        if (frames < fps.toInt() * 2) return emptyList()

        // Build onset envelope weighted slightly toward bass/mid percussion
        val env = FloatArray(frames)
        for (o in onsets) {
            val idx = (o.timeSec * fps).toInt().coerceIn(0, frames - 1)
            val weight = o.strength * (0.7f + 0.6f * o.lowEnergy)
            env[idx] = max(env[idx], weight)
            if (idx > 0) env[idx - 1] = max(env[idx - 1], weight * 0.45f)
            if (idx + 1 < frames) env[idx + 1] = max(env[idx + 1], weight * 0.45f)
        }

        // Autocorrelation across 60..190 BPM
        val minLag = (fps * 60f / 190f).toInt().coerceAtLeast(10)
        val maxLag = (fps * 60f / 60f).toInt().coerceAtMost(frames / 2)
        var bestLag = (fps * 0.5f).toInt()
        var bestScore = -1f
        for (lag in minLag..maxLag) {
            var score = 0f
            val limit = frames - lag
            var t = 0
            while (t < limit) {
                score += env[t] * env[t + lag]
                t += 2
            }
            // Slight perceptual preference around 120 BPM
            val bpm = fps * 60f / lag
            val prior = 1.0f - 0.18f * abs(bpm - 120f) / 100f
            score *= prior.coerceAtLeast(0.7f)
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        // Find best initial phase in first 2 bars
        var bestPhase = 0
        var bestPhaseScore = -1f
        for (phase in 0 until bestLag) {
            var pScore = 0f
            var t = phase
            while (t < frames) {
                pScore += env[t]
                t += bestLag
            }
            if (pScore > bestPhaseScore) {
                bestPhaseScore = pScore
                bestPhase = phase
            }
        }

        // Snap beat grid to strong nearby onsets within ±80ms to handle subtle rubato/drift
        val snapFrames = (fps * 0.08f).toInt()
        val beats = mutableListOf<BeatEvent>()
        var cursor = bestPhase
        var beatIdx = 0
        while (cursor < frames) {
            var bestIdx = cursor
            var maxVal = env[cursor]
            val lo = (cursor - snapFrames).coerceAtLeast(0)
            val hi = (cursor + snapFrames).coerceAtMost(frames - 1)
            for (k in lo..hi) {
                if (env[k] > maxVal * 1.08f) {
                    maxVal = env[k]
                    bestIdx = k
                }
            }
            val conf = (0.35f + 0.55f * maxVal).coerceIn(0.25f, 0.90f)
            val isDownbeat = (beatIdx % 4 == 0)
            beats.add(BeatEvent(timeSec = bestIdx / fps, confidence = conf, isDownbeat = isDownbeat))
            cursor = bestIdx + bestLag
            beatIdx++
        }
        return beats
    }

    /**
     * Computes sliding-window tempo segments to detect real tempo changes across the track.
     */
    fun detectTempoSegments(beats: List<BeatEvent>, durationSec: Float): Pair<Float, List<TempoSegment>> {
        if (beats.size < 4) return 120f to listOf(TempoSegment(0f, durationSec, 120f))

        val ibis = FloatArray(beats.size - 1) { i ->
            (beats[i + 1].timeSec - beats[i].timeSec).coerceIn(0.20f, 1.50f)
        }
        val sortedIbis = ibis.sorted()
        val medianIbi = sortedIbis[sortedIbis.size / 2]
        val avgBpm = (60f / medianIbi).coerceIn(45f, 240f)

        val windowSize = 8
        val segments = mutableListOf<TempoSegment>()
        var segStart = 0f
        var currentBpm = avgBpm
        var i = 0
        while (i < ibis.size) {
            val end = (i + windowSize).coerceAtMost(ibis.size)
            val slice = ibis.copyOfRange(i, end).sorted()
            val localBpm = (60f / slice[slice.size / 2]).coerceIn(45f, 240f)
            if (segments.isEmpty()) {
                currentBpm = localBpm
                segStart = beats[i].timeSec
            } else if (abs(localBpm - currentBpm) >= 5.0f) {
                segments.add(TempoSegment(segStart, beats[i].timeSec, currentBpm))
                segStart = beats[i].timeSec
                currentBpm = localBpm
            }
            i += windowSize / 2
        }
        segments.add(TempoSegment(segStart, durationSec, currentBpm))
        return avgBpm to segments
    }

    fun buildWaveformPeaks(monoPcm: FloatArray, targetBars: Int = 600): FloatArray {
        if (monoPcm.isEmpty() || targetBars <= 0) return FloatArray(0)
        val out = FloatArray(targetBars)
        val step = (monoPcm.size.toDouble() / targetBars).coerceAtLeast(1.0)
        var maxPeak = 1e-5f
        for (i in 0 until targetBars) {
            val start = (i * step).toInt().coerceIn(0, monoPcm.size - 1)
            val end = ((i + 1) * step).toInt().coerceIn(start + 1, monoPcm.size)
            var peak = 0f
            val stride = max(1, (end - start) / 64)
            var j = start
            while (j < end) {
                val a = abs(monoPcm[j])
                if (a > peak) peak = a
                j += stride
            }
            out[i] = peak
            if (peak > maxPeak) maxPeak = peak
        }
        for (i in out.indices) out[i] /= maxPeak
        return out
    }
}

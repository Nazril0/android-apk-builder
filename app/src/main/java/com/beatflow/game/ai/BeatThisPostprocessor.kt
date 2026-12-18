package com.beatflow.game.ai

import com.beatflow.game.model.BeatEvent
import kotlin.math.abs
import kotlin.math.exp

/**
 * Pure-Kotlin port of CPJKU/beat_this minimal postprocessor:
 * Applies sigmoid to raw logits, finds local maxima across a ±3 frame window (7-frame maxpool),
 * removes adjacent duplicate peaks, and extracts beat/downbeat timestamps with confidence scores.
 */
object BeatThisPostprocessor {

    fun sigmoid(logit: Float): Float =
        when {
            logit >= 16f -> 1f
            logit <= -16f -> 0f
            else -> (1.0 / (1.0 + exp(-logit.toDouble()))).toFloat()
        }

    fun extractBeatsAndDownbeats(
        beatLogits: FloatArray,
        downbeatLogits: FloatArray,
        fps: Float = BeatThisModelConfig.FPS,
        beatThresholdLogit: Float = 0.0f,
        downbeatThresholdLogit: Float = 0.0f
    ): List<BeatEvent> {
        val len = minOf(beatLogits.size, downbeatLogits.size)
        if (len == 0) return emptyList()

        val beatFrames = pickPeaks(beatLogits, len, radius = 3, thresholdLogit = beatThresholdLogit)
        val downbeatFrames = pickPeaks(downbeatLogits, len, radius = 3, thresholdLogit = downbeatThresholdLogit)

        // Deduplicate closely spaced frames (minimum 70ms between beats)
        val minSpacingFrames = (fps * 0.07f).toInt().coerceAtLeast(3)
        val dedupBeats = deduplicateFrames(beatFrames, beatLogits, minSpacingFrames)
        val dedupDownbeats = deduplicateFrames(downbeatFrames, downbeatLogits, minSpacingFrames)

        // Match each downbeat peak to nearest beat within ±70ms (3 frames)
        val matchedDownbeats = HashSet<Int>()
        for (db in dedupDownbeats) {
            var nearestBeat = -1
            var nearestDist = minSpacingFrames + 1
            for (b in dedupBeats) {
                val d = abs(b - db)
                if (d < nearestDist) {
                    nearestDist = d
                    nearestBeat = b
                }
            }
            if (nearestBeat >= 0) matchedDownbeats.add(nearestBeat)
        }

        return dedupBeats.map { frame ->
            BeatEvent(
                timeSec = frame / fps,
                confidence = sigmoid(beatLogits[frame]),
                isDownbeat = matchedDownbeats.contains(frame)
            )
        }
    }

    private fun pickPeaks(
        logits: FloatArray,
        len: Int,
        radius: Int,
        thresholdLogit: Float
    ): List<Int> {
        val peaks = mutableListOf<Int>()
        for (t in 0 until len) {
            val v = logits[t]
            if (v < thresholdLogit) continue
            val lo = (t - radius).coerceAtLeast(0)
            val hi = (t + radius).coerceAtMost(len - 1)
            var isMax = true
            for (k in lo..hi) {
                if (logits[k] > v) {
                    isMax = false
                    break
                }
            }
            if (isMax) peaks.add(t)
        }
        return peaks
    }

    private fun deduplicateFrames(
        frames: List<Int>,
        logits: FloatArray,
        minSpacing: Int
    ): List<Int> {
        if (frames.isEmpty()) return emptyList()
        val result = mutableListOf<Int>()
        var last = frames[0]
        for (i in 1 until frames.size) {
            val cur = frames[i]
            if (cur - last < minSpacing) {
                // Keep the stronger logit peak
                if (logits[cur] > logits[last]) {
                    last = cur
                }
            } else {
                result.add(last)
                last = cur
            }
        }
        result.add(last)
        return result
    }
}

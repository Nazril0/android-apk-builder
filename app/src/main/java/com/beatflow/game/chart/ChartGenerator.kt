package com.beatflow.game.chart

import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.BeatEvent
import com.beatflow.game.model.BeatmapChart
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.NoteEvent
import com.beatflow.game.model.NoteType
import com.beatflow.game.model.OnsetEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Generates five distinct, musically coherent playable charts (EASY -> EXTREME) for both
 * 4-lane and 5-lane modes from the same AudioAnalysisResult.
 *
 * No random filler notes are ever inserted. Every note is grounded in a real detected beat,
 * downbeat, or spectral-flux onset, with lane assignment derived from spectral centroid and
 * low/mid/high band energy plus ergonomic anti-jack smoothing.
 */
object ChartGenerator {

    fun generate(
        analysis: AudioAnalysisResult,
        laneMode: LaneMode,
        difficulty: Difficulty
    ): BeatmapChart {
        val laneCount = laneMode.laneCount
        val candidates = collectCandidates(analysis, difficulty)
        val notes = mutableListOf<NoteEvent>()
        var nextId = 1L
        var lastLane = laneCount / 2
        var lastTimeMs = -10_000L

        for ((idx, c) in candidates.withIndex()) {
            val timeMs = (c.timeSec * 1000f).roundToInt().toLong().coerceAtLeast(300L)
            if (timeMs - lastTimeMs < difficulty.minGapMs) continue

            val primaryLane = assignLane(
                centroid = c.spectralCentroid,
                lowE = c.lowEnergy,
                midE = c.midEnergy,
                highE = c.highEnergy,
                laneCount = laneCount,
                previousLane = lastLane,
                isDownbeat = c.isDownbeat
            )

            // Determine hold duration if energy remains sustained and next event is far enough away
            val nextTimeMs = if (idx + 1 < candidates.size) {
                (candidates[idx + 1].timeSec * 1000f).roundToInt().toLong()
            } else {
                (analysis.durationSec * 1000f).toLong()
            }
            val gapToNextMs = nextTimeMs - timeMs
            val holdDurationMs = if (difficulty.allowHolds && gapToNextMs >= 650L && c.isSustained) {
                ((gapToNextMs * 0.65f).toLong()).coerceIn(280L, 1400L)
            } else {
                0L
            }

            // Determine double/chord notes strictly on high-evidence peaks
            val shouldChord = difficulty.allowChords && c.isDownbeat && c.strength >= 0.78f && holdDurationMs == 0L
            val shouldDouble = !shouldChord && difficulty.allowDoubles &&
                (c.isDownbeat || c.strength >= 0.70f) && c.lowEnergy > 0.25f && c.highEnergy > 0.22f &&
                holdDurationMs == 0L

            when {
                shouldChord -> {
                    val chordLanes = pickChordLanes(primaryLane, laneCount, maxNotes = 3)
                    for (lane in chordLanes) {
                        notes.add(
                            NoteEvent(
                                id = nextId++,
                                timestampMs = timeMs,
                                durationMs = 0L,
                                lane = lane,
                                type = NoteType.CHORD,
                                confidence = c.confidence,
                                energy = c.strength
                            )
                        )
                    }
                    lastLane = chordLanes.last()
                }
                shouldDouble -> {
                    val pairLane = pickDoublePartner(primaryLane, laneCount)
                    notes.add(
                        NoteEvent(
                            id = nextId++,
                            timestampMs = timeMs,
                            durationMs = 0L,
                            lane = primaryLane,
                            type = NoteType.DOUBLE,
                            confidence = c.confidence,
                            energy = c.strength
                        )
                    )
                    notes.add(
                        NoteEvent(
                            id = nextId++,
                            timestampMs = timeMs,
                            durationMs = 0L,
                            lane = pairLane,
                            type = NoteType.DOUBLE,
                            confidence = c.confidence,
                            energy = c.strength
                        )
                    )
                    lastLane = pairLane
                }
                holdDurationMs > 0L -> {
                    notes.add(
                        NoteEvent(
                            id = nextId++,
                            timestampMs = timeMs,
                            durationMs = holdDurationMs,
                            lane = primaryLane,
                            type = NoteType.HOLD,
                            confidence = c.confidence,
                            energy = c.strength
                        )
                    )
                    lastLane = primaryLane
                }
                else -> {
                    notes.add(
                        NoteEvent(
                            id = nextId++,
                            timestampMs = timeMs,
                            durationMs = 0L,
                            lane = primaryLane,
                            type = NoteType.TAP,
                            confidence = c.confidence,
                            energy = c.strength
                        )
                    )
                    lastLane = primaryLane
                }
            }
            lastTimeMs = timeMs
        }

        return BeatmapChart(
            trackId = analysis.trackId,
            laneMode = laneMode,
            difficulty = difficulty,
            notes = notes.sortedWith(compareBy({ it.timestampMs }, { it.lane })),
            isEdited = false,
            analysisSource = analysis.analysisSource.displayLabel,
            averageBpm = analysis.averageBpm
        )
    }

    private data class CandidateEvent(
        val timeSec: Float,
        val strength: Float,
        val confidence: Float,
        val isBeat: Boolean,
        val isDownbeat: Boolean,
        val spectralCentroid: Float,
        val lowEnergy: Float,
        val midEnergy: Float,
        val highEnergy: Float,
        val isSustained: Boolean
    )

    private fun collectCandidates(
        analysis: AudioAnalysisResult,
        difficulty: Difficulty
    ): List<CandidateEvent> {
        val list = mutableListOf<CandidateEvent>()
        val energyFps = analysis.energyFps.coerceAtLeast(1f)
        val energies = analysis.frameEnergy

        fun localEnergy(timeSec: Float): Float {
            if (energies.isEmpty()) return 0.5f
            val idx = (timeSec * energyFps).toInt().coerceIn(0, energies.size - 1)
            return energies[idx]
        }

        fun isSustainedAfter(timeSec: Float): Boolean {
            if (energies.isEmpty()) return false
            val base = localEnergy(timeSec)
            val later = localEnergy(timeSec + 0.35f)
            return base > 0.25f && later > base * 0.55f
        }

        fun nearestOnset(timeSec: Float): OnsetEvent? {
            var best: OnsetEvent? = null
            var bestDist = 0.09f
            for (o in analysis.onsets) {
                val d = abs(o.timeSec - timeSec)
                if (d < bestDist) {
                    bestDist = d
                    best = o
                }
            }
            return best
        }

        // Compute median onset strength to filter intelligently per difficulty
        val onsetStrengths = analysis.onsets.map { it.strength }.sorted()
        val medianOnset = if (onsetStrengths.isNotEmpty()) onsetStrengths[onsetStrengths.size / 2] else 0.4f
        val minOnsetStrength = (medianOnset * difficulty.onsetThresholdFactor).coerceIn(0.10f, 0.90f)

        // 1. Add beat / downbeat anchors based on difficulty
        for ((beatIdx, b) in analysis.beats.withIndex()) {
            val includeBeat = when (difficulty) {
                Difficulty.EASY -> b.isDownbeat || (beatIdx % 2 == 0 && b.confidence >= 0.45f)
                Difficulty.NORMAL -> b.isDownbeat || b.confidence >= 0.38f
                Difficulty.HARD, Difficulty.EXPERT, Difficulty.EXTREME -> true
            }
            if (!includeBeat) continue
            val matched = nearestOnset(b.timeSec)
            list.add(
                CandidateEvent(
                    timeSec = b.timeSec,
                    strength = matched?.strength ?: (0.55f + 0.35f * b.confidence).coerceIn(0f, 1f),
                    confidence = b.confidence,
                    isBeat = true,
                    isDownbeat = b.isDownbeat,
                    spectralCentroid = matched?.spectralCentroid ?: if (b.isDownbeat) 0.18f else 0.48f,
                    lowEnergy = matched?.lowEnergy ?: if (b.isDownbeat) 0.65f else 0.38f,
                    midEnergy = matched?.midEnergy ?: 0.35f,
                    highEnergy = matched?.highEnergy ?: 0.25f,
                    isSustained = isSustainedAfter(b.timeSec)
                )
            )
        }

        // 2. Add non-duplicate musical onsets for NORMAL and above
        if (difficulty != Difficulty.EASY) {
            val dedupSec = 0.085f
            for (o in analysis.onsets) {
                if (o.strength < minOnsetStrength) continue
                val nearBeat = analysis.beats.any { abs(it.timeSec - o.timeSec) < dedupSec }
                if (nearBeat) continue
                if (difficulty == Difficulty.NORMAL && o.strength < minOnsetStrength * 1.15f) continue
                list.add(
                    CandidateEvent(
                        timeSec = o.timeSec,
                        strength = o.strength,
                        confidence = (0.55f + 0.40f * o.strength).coerceIn(0f, 1f),
                        isBeat = false,
                        isDownbeat = false,
                        spectralCentroid = o.spectralCentroid,
                        lowEnergy = o.lowEnergy,
                        midEnergy = o.midEnergy,
                        highEnergy = o.highEnergy,
                        isSustained = isSustainedAfter(o.timeSec)
                    )
                )
            }
        }

        return list.sortedBy { it.timeSec }
    }

    private fun assignLane(
        centroid: Float,
        lowE: Float,
        midE: Float,
        highE: Float,
        laneCount: Int,
        previousLane: Int,
        isDownbeat: Boolean
    ): Int {
        // Spectral position mapped across piano lanes (bass left -> treble right)
        val spectralScore = (centroid * 0.55f + highE * 0.35f + (1f - lowE) * 0.10f).coerceIn(0f, 0.999f)
        var lane = (spectralScore * laneCount).toInt().coerceIn(0, laneCount - 1)

        // Downbeats favor outer/anchor lanes on bass-heavy tracks
        if (isDownbeat && lowE > midE && lowE > highE) {
            lane = if (previousLane == 0 && laneCount >= 4) 1 else 0
        }

        // Ergonomic anti-jack: avoid spamming the exact same lane repeatedly unless necessary
        if (lane == previousLane && laneCount > 1) {
            lane = when {
                midE >= highE && lane > 0 -> lane - 1
                lane + 1 < laneCount -> lane + 1
                else -> lane - 1
            }
        }
        return lane.coerceIn(0, laneCount - 1)
    }

    private fun pickDoublePartner(primary: Int, laneCount: Int): Int {
        return when {
            primary == 0 -> laneCount - 1
            primary == laneCount - 1 -> 0
            primary < laneCount / 2 -> (primary + 2).coerceAtMost(laneCount - 1)
            else -> (primary - 2).coerceAtLeast(0)
        }
    }

    private fun pickChordLanes(primary: Int, laneCount: Int, maxNotes: Int): List<Int> {
        val set = sortedSetOf(primary)
        val candidates = if (laneCount == 5) {
            listOf(0, 2, 4, 1, 3)
        } else {
            listOf(0, 3, 1, 2)
        }
        for (c in candidates) {
            if (set.size >= maxNotes.coerceAtMost(laneCount)) break
            set.add(c)
        }
        return set.toList()
    }
}

package com.beatflow.game.model

data class BeatEvent(
    val timeSec: Float,
    val confidence: Float,
    val isDownbeat: Boolean
)

data class OnsetEvent(
    val timeSec: Float,
    val strength: Float,
    val spectralCentroid: Float,
    val lowEnergy: Float,
    val midEnergy: Float,
    val highEnergy: Float
)

data class TempoSegment(
    val startSec: Float,
    val endSec: Float,
    val bpm: Float
)

data class AudioAnalysisResult(
    val trackId: String,
    val durationSec: Float,
    val sampleRate: Int,
    val analysisSource: AnalysisSource,
    val averageBpm: Float,
    val beats: List<BeatEvent>,
    val onsets: List<OnsetEvent>,
    val tempoSegments: List<TempoSegment>,
    val waveformPeaks: FloatArray,
    val frameEnergy: FloatArray,
    val energyFps: Float,
    val overallConfidence: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioAnalysisResult) return false
        return trackId == other.trackId && durationSec == other.durationSec &&
            analysisSource == other.analysisSource && averageBpm == other.averageBpm
    }

    override fun hashCode(): Int {
        var result = trackId.hashCode()
        result = 31 * result + durationSec.hashCode()
        result = 31 * result + analysisSource.hashCode()
        return result
    }
}

data class BeatmapChart(
    val trackId: String,
    val laneMode: LaneMode,
    val difficulty: Difficulty,
    val notes: List<NoteEvent>,
    val isEdited: Boolean = false,
    val analysisSource: String = "",
    val averageBpm: Float = 0f,
    val updatedAtMs: Long = System.currentTimeMillis()
)

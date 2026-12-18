package com.beatflow.game.model

enum class AnalysisStatus {
    PENDING,
    ANALYZING,
    AI_READY,
    DSP_READY,
    EDITED,
    ERROR
}

enum class AnalysisSource(val displayLabel: String) {
    AI_ONNX_BEAT_THIS("Beat This! ONNX"),
    DSP_SPECTRAL_FLUX("DSP Spectral Flux (No ONNX model loaded)")
}

data class SongTrack(
    val id: String,
    val uriString: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val albumArtUri: String? = null,
    val mimeType: String = "audio/*",
    val fileSizeBytes: Long = 0L,
    val lastPlayedMs: Long = 0L,
    val analysisStatus: AnalysisStatus = AnalysisStatus.PENDING,
    val estimatedBpm: Float = 0f,
    val analysisSource: String = ""
) {
    fun formattedDuration(): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format("%d:%02d", mins, secs)
    }
}

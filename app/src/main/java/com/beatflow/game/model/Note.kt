package com.beatflow.game.model

enum class NoteType {
    TAP,
    HOLD,
    DOUBLE,
    CHORD
}

data class NoteEvent(
    val id: Long,
    val timestampMs: Long,
    val durationMs: Long = 0L,
    val lane: Int,
    val type: NoteType = NoteType.TAP,
    val confidence: Float = 1.0f,
    val energy: Float = 1.0f
)

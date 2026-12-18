package com.beatflow.game.model

enum class Difficulty(
    val displayName: String,
    val level: Int,
    val minGapMs: Long,
    val onsetThresholdFactor: Float,
    val allowChords: Boolean,
    val allowDoubles: Boolean,
    val allowHolds: Boolean,
    val maxNotesPerSecond: Float,
    val colorHex: Int
) {
    EASY(
        displayName = "EASY",
        level = 1,
        minGapMs = 420L,
        onsetThresholdFactor = 1.45f,
        allowChords = false,
        allowDoubles = false,
        allowHolds = true,
        maxNotesPerSecond = 2.0f,
        colorHex = 0xFF00F5A0.toInt()
    ),
    NORMAL(
        displayName = "NORMAL",
        level = 2,
        minGapMs = 260L,
        onsetThresholdFactor = 1.10f,
        allowChords = false,
        allowDoubles = false,
        allowHolds = true,
        maxNotesPerSecond = 3.6f,
        colorHex = 0xFF00E5FF.toInt()
    ),
    HARD(
        displayName = "HARD",
        level = 3,
        minGapMs = 175L,
        onsetThresholdFactor = 0.85f,
        allowChords = false,
        allowDoubles = true,
        allowHolds = true,
        maxNotesPerSecond = 5.5f,
        colorHex = 0xFF8B5CF6.toInt()
    ),
    EXPERT(
        displayName = "EXPERT",
        level = 4,
        minGapMs = 120L,
        onsetThresholdFactor = 0.62f,
        allowChords = true,
        allowDoubles = true,
        allowHolds = true,
        maxNotesPerSecond = 7.8f,
        colorHex = 0xFFE040FB.toInt()
    ),
    EXTREME(
        displayName = "EXTREME",
        level = 5,
        minGapMs = 85L,
        onsetThresholdFactor = 0.45f,
        allowChords = true,
        allowDoubles = true,
        allowHolds = true,
        maxNotesPerSecond = 11.0f,
        colorHex = 0xFFFF3B6B.toInt()
    )
}

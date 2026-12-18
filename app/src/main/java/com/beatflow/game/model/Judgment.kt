package com.beatflow.game.model

enum class Judgment(
    val label: String,
    val baseWindowMs: Long,
    val scoreValue: Int,
    val accuracyWeight: Double,
    val colorHex: Int,
    val keepsCombo: Boolean
) {
    PERFECT("PERFECT", 45L, 300, 1.00, 0xFF00E5FF.toInt(), true),
    GREAT("GREAT", 90L, 200, 0.75, 0xFF00F5A0.toInt(), true),
    GOOD("GOOD", 135L, 100, 0.45, 0xFFFFD166.toInt(), true),
    MISS("MISS", 180L, 0, 0.00, 0xFFFF3B6B.toInt(), false);

    companion object {
        /**
         * Evaluate timing error in song-timeline milliseconds.
         * Since song-timeline delta is compared directly against authoritative audio time,
         * timing windows stay fair and musically accurate across playback speeds.
         */
        fun evaluate(absDeltaMs: Long): Judgment? {
            return when {
                absDeltaMs <= PERFECT.baseWindowMs -> PERFECT
                absDeltaMs <= GREAT.baseWindowMs -> GREAT
                absDeltaMs <= GOOD.baseWindowMs -> GOOD
                absDeltaMs <= MISS.baseWindowMs -> MISS
                else -> null
            }
        }
    }
}

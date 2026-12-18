package com.beatflow.game.model

enum class GameSpeed(
    val label: String,
    val multiplier: Float
) {
    SLOW("SLOW", 0.50f),
    SLOW_PLUS("SLOW+", 0.75f),
    MEDIUM("MEDIUM", 1.00f),
    FAST("FAST", 1.25f),
    FAST_PLUS("FAST+", 1.50f),
    SONIC("SONIC", 2.00f);

    fun formatDisplay(): String = String.format("%s %.2fx", label, multiplier)
}

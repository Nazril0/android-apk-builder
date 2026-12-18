package com.beatflow.game.model

data class GameResult(
    val trackId: String,
    val trackTitle: String,
    val trackArtist: String,
    val laneMode: LaneMode,
    val difficulty: Difficulty,
    val speed: GameSpeed,
    val score: Int,
    val accuracyPercent: Double,
    val maxCombo: Int,
    val totalNotes: Int,
    val perfectCount: Int,
    val greatCount: Int,
    val goodCount: Int,
    val missCount: Int,
    val isFullCombo: Boolean,
    val grade: String,
    val playedAtMs: Long = System.currentTimeMillis()
)

enum class PerformanceTier(val label: String, val maxParticles: Int, val targetFps: Int) {
    HIGH("HIGH (60+ FPS)", 96, 60),
    BALANCED("BALANCED", 48, 60),
    BATTERY("ECO", 20, 45)
}

data class AppSettings(
    val masterVolume: Float = 1.0f,
    val musicVolume: Float = 0.90f,
    val sfxVolume: Float = 0.70f,
    val hitEffectsEnabled: Boolean = true,
    val laneEffectsEnabled: Boolean = true,
    val backgroundEffectsEnabled: Boolean = true,
    val noteSizeScale: Float = 1.0f,
    val audioOffsetMs: Int = 0,
    val inputCalibrationMs: Int = 0,
    val performanceTier: PerformanceTier = PerformanceTier.HIGH,
    val languageCode: String = "en"
)

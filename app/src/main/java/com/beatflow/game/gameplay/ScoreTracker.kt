package com.beatflow.game.gameplay

import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameResult
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.Judgment
import com.beatflow.game.model.LaneMode

/**
 * Pure-Kotlin rhythm scoring, combo, accuracy, Full Combo, and grade calculator.
 */
class ScoreTracker(private val totalNotes: Int) {

    var score: Int = 0
        private set
    var combo: Int = 0
        private set
    var maxCombo: Int = 0
        private set
    var perfectCount: Int = 0
        private set
    var greatCount: Int = 0
        private set
    var goodCount: Int = 0
        private set
    var missCount: Int = 0
        private set

    fun registerJudgment(judgment: Judgment) {
        when (judgment) {
            Judgment.PERFECT -> perfectCount++
            Judgment.GREAT -> greatCount++
            Judgment.GOOD -> goodCount++
            Judgment.MISS -> missCount++
        }

        if (judgment.keepsCombo) {
            combo++
            if (combo > maxCombo) maxCombo = combo
            val multiplier = when {
                combo >= 50 -> 4
                combo >= 30 -> 3
                combo >= 10 -> 2
                else -> 1
            }
            score += judgment.scoreValue * multiplier
        } else {
            combo = 0
        }
    }

    fun judgedCount(): Int = perfectCount + greatCount + goodCount + missCount

    fun accuracyPercent(): Double {
        val judged = judgedCount()
        if (judged == 0) return 100.0
        val weighted = (perfectCount * Judgment.PERFECT.accuracyWeight) +
            (greatCount * Judgment.GREAT.accuracyWeight) +
            (goodCount * Judgment.GOOD.accuracyWeight)
        return ((weighted / judged) * 100.0).coerceIn(0.0, 100.0)
    }

    fun isFullCombo(): Boolean = totalNotes > 0 && missCount == 0 && judgedCount() >= totalNotes

    fun grade(): String {
        val acc = accuracyPercent()
        return when {
            acc >= 98.0 && missCount == 0 -> "S+"
            acc >= 94.0 -> "S"
            acc >= 88.0 -> "A"
            acc >= 78.0 -> "B"
            acc >= 65.0 -> "C"
            else -> "D"
        }
    }

    fun toResult(
        trackId: String,
        trackTitle: String,
        trackArtist: String,
        laneMode: LaneMode,
        difficulty: Difficulty,
        speed: GameSpeed
    ): GameResult {
        return GameResult(
            trackId = trackId,
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            laneMode = laneMode,
            difficulty = difficulty,
            speed = speed,
            score = score,
            accuracyPercent = accuracyPercent(),
            maxCombo = maxCombo,
            totalNotes = totalNotes,
            perfectCount = perfectCount,
            greatCount = greatCount,
            goodCount = goodCount,
            missCount = missCount,
            isFullCombo = isFullCombo(),
            grade = grade()
        )
    }
}

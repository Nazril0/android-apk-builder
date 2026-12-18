package com.beatflow.game

import com.beatflow.game.ai.BeatThisModelConfig
import com.beatflow.game.ai.BeatThisPostprocessor
import com.beatflow.game.audio.LogMelSpectrogram
import com.beatflow.game.chart.ChartGenerator
import com.beatflow.game.gameplay.ScoreTracker
import com.beatflow.game.model.AnalysisSource
import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.BeatEvent
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.Judgment
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.OnsetEvent
import com.beatflow.game.model.TempoSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class BeatflowCoreTest {

    @Test
    fun scoreTracker_fullComboAndGradeSPlus() {
        val tracker = ScoreTracker(totalNotes = 4)
        repeat(4) { tracker.registerJudgment(Judgment.PERFECT) }
        assertTrue(tracker.isFullCombo())
        assertEquals(100.0, tracker.accuracyPercent(), 0.001)
        assertEquals("S+", tracker.grade())
        assertEquals(4, tracker.maxCombo)
        assertEquals(1200, tracker.score)
    }

    @Test
    fun scoreTracker_missBreaksComboAndFullCombo() {
        val tracker = ScoreTracker(totalNotes = 3)
        tracker.registerJudgment(Judgment.PERFECT)
        tracker.registerJudgment(Judgment.MISS)
        tracker.registerJudgment(Judgment.GREAT)
        assertFalse(tracker.isFullCombo())
        assertEquals(1, tracker.maxCombo)
        assertEquals(1, tracker.combo)
        assertEquals(1, tracker.missCount)
    }

    @Test
    fun gameSpeed_hasExactSixLevels() {
        val speeds = GameSpeed.values().map { it.label to it.multiplier }
        assertEquals(
            listOf(
                "SLOW" to 0.50f,
                "SLOW+" to 0.75f,
                "MEDIUM" to 1.00f,
                "FAST" to 1.25f,
                "FAST+" to 1.50f,
                "SONIC" to 2.00f
            ),
            speeds
        )
    }

    @Test
    fun beatThisPostprocessor_extractsPeaksAndDownbeats() {
        val beats = FloatArray(150) { -5f }
        val downbeats = FloatArray(150) { -5f }
        // Place peaks at 0.5s (25), 1.0s (50), 1.5s (75), 2.0s (100)
        beats[25] = 4.0f
        beats[50] = 3.5f
        beats[75] = 3.8f
        beats[100] = 4.2f
        downbeats[25] = 5.0f

        val result = BeatThisPostprocessor.extractBeatsAndDownbeats(beats, downbeats, fps = 50f)
        assertEquals(4, result.size)
        assertEquals(0.5f, result[0].timeSec, 0.02f)
        assertTrue(result[0].isDownbeat)
        assertFalse(result[1].isDownbeat)
        assertTrue(result[0].confidence > 0.9f)
    }

    @Test
    fun chartGenerator_producesDistinctChartsAcrossFiveDifficulties() {
        val beats = (0 until 32).map { i ->
            BeatEvent(timeSec = 0.5f + i * 0.5f, confidence = 0.9f, isDownbeat = (i % 4 == 0))
        }
        val onsets = (0 until 64).map { i ->
            OnsetEvent(
                timeSec = 0.35f + i * 0.25f,
                strength = if (i % 3 == 0) 0.90f else 0.58f,
                spectralCentroid = (i % 5) / 5f,
                lowEnergy = if (i % 4 == 0) 0.7f else 0.3f,
                midEnergy = 0.4f,
                highEnergy = if (i % 2 == 0) 0.6f else 0.2f
            )
        }
        val analysis = AudioAnalysisResult(
            trackId = "test-track",
            durationSec = 18f,
            sampleRate = 22050,
            analysisSource = AnalysisSource.AI_ONNX_BEAT_THIS,
            averageBpm = 120f,
            beats = beats,
            onsets = onsets,
            tempoSegments = listOf(TempoSegment(0f, 18f, 120f)),
            waveformPeaks = FloatArray(100) { 0.5f },
            frameEnergy = FloatArray(360) { 0.6f },
            energyFps = 20f,
            overallConfidence = 0.9f
        )

        val easy = ChartGenerator.generate(analysis, LaneMode.FOUR, Difficulty.EASY)
        val normal = ChartGenerator.generate(analysis, LaneMode.FOUR, Difficulty.NORMAL)
        val hard = ChartGenerator.generate(analysis, LaneMode.FOUR, Difficulty.HARD)
        val expert = ChartGenerator.generate(analysis, LaneMode.FIVE, Difficulty.EXPERT)
        val extreme = ChartGenerator.generate(analysis, LaneMode.FIVE, Difficulty.EXTREME)

        assertTrue("EASY < NORMAL", easy.notes.size <= normal.notes.size)
        assertTrue("NORMAL < HARD", normal.notes.size <= hard.notes.size)
        assertTrue("HARD < EXPERT", hard.notes.size <= expert.notes.size)
        assertTrue("EXPERT <= EXTREME", expert.notes.size <= extreme.notes.size)
        assertTrue(easy.notes.all { it.lane in 0..3 })
        assertTrue(extreme.notes.all { it.lane in 0..4 })
    }

    @Test
    fun logMelSpectrogram_matchesBeatThisShapeAndRate() {
        val sr = BeatThisModelConfig.SAMPLE_RATE
        val pcm = FloatArray(sr) { i -> sin(2.0 * PI * 440.0 * i / sr).toFloat() * 0.5f }
        val frontend = LogMelSpectrogram(
            sampleRate = sr,
            nFft = BeatThisModelConfig.N_FFT,
            hopLength = BeatThisModelConfig.HOP_LENGTH,
            nMels = BeatThisModelConfig.N_MELS
        )
        val spec = frontend.compute(pcm)
        assertEquals(128, spec.nMels)
        assertEquals(50.0f, spec.fps, 0.01f)
        assertEquals(spec.numFrames * 128, spec.data.size)
        assertTrue(spec.data.all { it.isFinite() && it >= 0f })
    }
}

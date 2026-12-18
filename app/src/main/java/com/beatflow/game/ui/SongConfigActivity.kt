package com.beatflow.game.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.beatflow.game.BeatflowApp
import com.beatflow.game.R
import com.beatflow.game.chart.ChartGenerator
import com.beatflow.game.databinding.ActivitySongConfigBinding
import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.SongTrack

class SongConfigActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySongConfigBinding
    private var track: SongTrack? = null
    private var analysis: AudioAnalysisResult? = null
    private var selectedLaneMode = LaneMode.FOUR
    private var selectedDifficulty = Difficulty.NORMAL
    private var selectedSpeed = GameSpeed.MEDIUM

    private val diffButtons = mutableMapOf<Difficulty, Button>()
    private val speedButtons = mutableMapOf<GameSpeed, Button>()

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySongConfigBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        val trackId = intent.getStringExtra(EXTRA_TRACK_ID)
        if (trackId == null) {
            finish()
            return
        }

        val app = BeatflowApp.instance
        track = app.database.getTrackById(trackId)
        analysis = app.cacheStore.loadAnalysis(trackId)
        if (track == null) {
            finish()
            return
        }

        binding.tvSongTitle.text = track!!.title
        val bpmText = if (analysis != null) "${analysis!!.averageBpm.toInt()} BPM" else "-- BPM"
        val srcText = analysis?.analysisSource?.displayLabel ?: "Not Analyzed"
        binding.tvSongMeta.text = "${track!!.artist}  ·  $bpmText  ·  $srcText"

        binding.btnBack.setOnClickListener { finish() }
        binding.btnLane4.setOnClickListener { setLaneMode(LaneMode.FOUR) }
        binding.btnLane5.setOnClickListener { setLaneMode(LaneMode.FIVE) }

        buildDifficultyButtons()
        buildSpeedButtons()

        binding.btnEditChart.setOnClickListener {
            if (analysis == null) {
                Toast.makeText(this, "Analyze this track in Music Library first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(this, EditorActivity::class.java).apply {
                putExtra(EditorActivity.EXTRA_TRACK_ID, trackId)
                putExtra(EditorActivity.EXTRA_LANE_COUNT, selectedLaneMode.laneCount)
                putExtra(EditorActivity.EXTRA_DIFFICULTY, selectedDifficulty.name)
            })
        }

        binding.btnStartSong.setOnClickListener {
            if (analysis == null) {
                Toast.makeText(this, "Analyze this track in Music Library first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(this, GameplayActivity::class.java).apply {
                putExtra(GameplayActivity.EXTRA_TRACK_ID, trackId)
                putExtra(GameplayActivity.EXTRA_LANE_COUNT, selectedLaneMode.laneCount)
                putExtra(GameplayActivity.EXTRA_DIFFICULTY, selectedDifficulty.name)
                putExtra(GameplayActivity.EXTRA_SPEED, selectedSpeed.name)
            })
        }

        renderLanePreview()
        updateChartPreviewStats()
    }

    private fun buildDifficultyButtons() {
        binding.difficultyRow.removeAllViews()
        for (diff in Difficulty.values()) {
            val btn = Button(this).apply {
                text = diff.displayName
                textSize = 11f
                isAllCaps = true
                val marginPx = UiHelpers.dpToPx(this, 4f).toInt()
                layoutParams = LinearLayout.LayoutParams(0, UiHelpers.dpToPx(this, 44f).toInt(), 1f).apply {
                    marginEnd = marginPx
                    marginStart = marginPx
                }
                setOnClickListener { setDifficulty(diff) }
            }
            diffButtons[diff] = btn
            binding.difficultyRow.addView(btn)
        }
        setDifficulty(selectedDifficulty)
    }

    private fun buildSpeedButtons() {
        binding.speedRowTop.removeAllViews()
        binding.speedRowBottom.removeAllViews()
        val speeds = GameSpeed.values()
        speeds.forEachIndexed { idx, spd ->
            val btn = Button(this).apply {
                text = "${spd.label}\n${String.format("%.2fx", spd.multiplier)}"
                textSize = 11f
                isAllCaps = false
                val marginPx = UiHelpers.dpToPx(this, 4f).toInt()
                layoutParams = LinearLayout.LayoutParams(0, UiHelpers.dpToPx(this, 50f).toInt(), 1f).apply {
                    marginEnd = marginPx
                    marginStart = marginPx
                }
                setOnClickListener { setSpeed(spd) }
            }
            speedButtons[spd] = btn
            if (idx < 3) binding.speedRowTop.addView(btn) else binding.speedRowBottom.addView(btn)
        }
        setSpeed(selectedSpeed)
    }

    private fun setLaneMode(mode: LaneMode) {
        selectedLaneMode = mode
        val fourActive = mode == LaneMode.FOUR
        binding.btnLane4.setBackgroundResource(if (fourActive) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
        binding.btnLane4.setTextColor(ContextCompat.getColor(this, if (fourActive) R.color.accent_cyan else R.color.text_secondary))
        binding.btnLane5.setBackgroundResource(if (!fourActive) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
        binding.btnLane5.setTextColor(ContextCompat.getColor(this, if (!fourActive) R.color.accent_cyan else R.color.text_secondary))
        renderLanePreview()
        updateChartPreviewStats()
    }

    private fun setDifficulty(diff: Difficulty) {
        selectedDifficulty = diff
        for ((d, btn) in diffButtons) {
            val active = d == diff
            btn.setBackgroundResource(if (active) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
            btn.setTextColor(if (active) d.colorHex else Color.parseColor("#99A8C7"))
        }
        updateChartPreviewStats()
    }

    private fun setSpeed(speed: GameSpeed) {
        selectedSpeed = speed
        for ((s, btn) in speedButtons) {
            val active = s == speed
            btn.setBackgroundResource(if (active) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
            btn.setTextColor(ContextCompat.getColor(this, if (active) R.color.accent_cyan else R.color.text_secondary))
        }
    }

    private fun renderLanePreview() {
        val container = binding.lanePreviewContainer
        container.removeAllViews()
        val colors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF8B5CF6.toInt(),
            0xFFE040FB.toInt(),
            0xFF8B5CF6.toInt(),
            0xFF00E5FF.toInt()
        )
        for (i in 0 until selectedLaneMode.laneCount) {
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = 6
                    marginEnd = 6
                }
                setBackgroundColor((colors[i] and 0x00FFFFFF) or 0x55000000)
            }
            container.addView(bar)
        }
    }

    private fun updateChartPreviewStats() {
        val an = analysis ?: return
        val existing = BeatflowApp.instance.cacheStore.loadChart(an.trackId, selectedLaneMode, selectedDifficulty)
        val chart = existing ?: ChartGenerator.generate(an, selectedLaneMode, selectedDifficulty)
        val nps = if (an.durationSec > 1f) chart.notes.size / an.durationSec else 0f
        val editedTag = if (chart.isEdited) " · EDITED" else ""
        binding.tvChartPreviewInfo.text = String.format(
            "%d Notes  ·  %.1f notes/sec%s  ·  Conf %.0f%%",
            chart.notes.size,
            nps,
            editedTag,
            an.overallConfidence * 100f
        )
    }

    companion object {
        const val EXTRA_TRACK_ID = "extra_track_id"
    }
}

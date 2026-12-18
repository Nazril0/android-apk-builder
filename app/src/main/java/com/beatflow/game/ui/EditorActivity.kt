package com.beatflow.game.ui

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.beatflow.game.BeatflowApp
import com.beatflow.game.R
import com.beatflow.game.audio.PlaybackEngine
import com.beatflow.game.chart.ChartGenerator
import com.beatflow.game.databinding.ActivityEditorBinding
import com.beatflow.game.model.AnalysisStatus
import com.beatflow.game.model.BeatmapChart
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.NoteEvent
import java.util.ArrayDeque

class EditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorBinding
    private lateinit var playbackEngine: PlaybackEngine
    private val uiHandler = Handler(Looper.getMainLooper())
    private val undoStack = ArrayDeque<List<NoteEvent>>()

    private var trackId: String = ""
    private var laneMode = LaneMode.FOUR
    private var difficulty = Difficulty.NORMAL
    private var currentChart: BeatmapChart? = null

    private val playheadRunnable = object : Runnable {
        override fun run() {
            if (playbackEngine.isPlaying()) {
                binding.waveformEditor.playheadMs = playbackEngine.getRawPositionMs()
                uiHandler.postDelayed(this, 16L)
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        trackId = intent.getStringExtra(EXTRA_TRACK_ID) ?: ""
        laneMode = LaneMode.fromCount(intent.getIntExtra(EXTRA_LANE_COUNT, 4))
        difficulty = runCatching {
            Difficulty.valueOf(intent.getStringExtra(EXTRA_DIFFICULTY) ?: Difficulty.NORMAL.name)
        }.getOrDefault(Difficulty.NORMAL)

        val app = BeatflowApp.instance
        val track = app.database.getTrackById(trackId)
        val analysis = app.cacheStore.loadAnalysis(trackId)
        if (track == null || analysis == null) {
            Toast.makeText(this, "Analyze a track in Music Library first.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        currentChart = app.cacheStore.loadChart(trackId, laneMode, difficulty)
            ?: ChartGenerator.generate(analysis, laneMode, difficulty)

        binding.tvEditorHeader.text =
            "${track.title}  ·  ${laneMode.label}  ·  ${difficulty.displayName}  ·  ${analysis.analysisSource.displayLabel}"

        binding.waveformEditor.analysis = analysis
        binding.waveformEditor.laneCount = laneMode.laneCount
        binding.waveformEditor.notes = currentChart!!.notes.toMutableList()

        binding.waveformEditor.onNoteAdded = { pushUndo() }
        binding.waveformEditor.onNoteDeleted = { pushUndo() }
        binding.waveformEditor.onNoteShifted = { _, _ -> }
        binding.waveformEditor.onSeekRequested = { ms ->
            playbackEngine.seekTo(ms)
            binding.waveformEditor.playheadMs = ms
        }

        playbackEngine = PlaybackEngine(this)
        val settings = app.settingsStore.load()
        playbackEngine.load(
            uri = Uri.parse(track.uriString),
            speed = GameSpeed.MEDIUM,
            volume = settings.musicVolume * settings.masterVolume,
            offsetMs = 0
        ) {}

        binding.btnBack.setOnClickListener { finish() }
        binding.btnModePlace.setOnClickListener { setMode(WaveformEditorView.EditMode.PLACE) }
        binding.btnModeDelete.setOnClickListener { setMode(WaveformEditorView.EditMode.DELETE) }
        binding.btnModeShift.setOnClickListener { setMode(WaveformEditorView.EditMode.SHIFT) }

        binding.btnUndo.setOnClickListener {
            val prev = undoStack.pollLast()
            if (prev != null) {
                binding.waveformEditor.notes = prev.toMutableList()
            }
        }

        binding.btnPlayPreview.setOnClickListener {
            if (playbackEngine.isPlaying()) {
                playbackEngine.pause()
                binding.btnPlayPreview.setText(R.string.editor_play)
                uiHandler.removeCallbacks(playheadRunnable)
            } else {
                playbackEngine.start()
                binding.btnPlayPreview.setText(R.string.editor_pause)
                uiHandler.post(playheadRunnable)
            }
        }

        binding.btnSaveChart.setOnClickListener {
            val updated = currentChart!!.copy(
                notes = binding.waveformEditor.notes.sortedWith(compareBy({ it.timestampMs }, { it.lane })),
                isEdited = true,
                updatedAtMs = System.currentTimeMillis()
            )
            currentChart = updated
            app.cacheStore.saveChart(updated)
            app.database.updateTrackAnalysis(
                trackId = trackId,
                status = AnalysisStatus.EDITED,
                bpm = analysis.averageBpm,
                source = "Custom Edited"
            )
            Toast.makeText(this, getString(R.string.editor_saved), Toast.LENGTH_SHORT).show()
        }
    }

    private fun pushUndo() {
        if (undoStack.size >= 25) undoStack.pollFirst()
        undoStack.addLast(binding.waveformEditor.notes.map { it.copy() })
    }

    private fun setMode(mode: WaveformEditorView.EditMode) {
        binding.waveformEditor.editMode = mode
        val buttons = listOf(
            WaveformEditorView.EditMode.PLACE to binding.btnModePlace,
            WaveformEditorView.EditMode.DELETE to binding.btnModeDelete,
            WaveformEditorView.EditMode.SHIFT to binding.btnModeShift
        )
        for ((m, btn) in buttons) {
            val active = m == mode
            btn.setBackgroundResource(if (active) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
            btn.setTextColor(ContextCompat.getColor(this, if (active) R.color.accent_cyan else R.color.text_secondary))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(playheadRunnable)
        playbackEngine.release()
    }

    companion object {
        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_LANE_COUNT = "extra_lane_count"
        const val EXTRA_DIFFICULTY = "extra_difficulty"
    }
}

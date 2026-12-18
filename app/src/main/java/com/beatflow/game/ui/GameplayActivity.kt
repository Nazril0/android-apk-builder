package com.beatflow.game.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.beatflow.game.BeatflowApp
import com.beatflow.game.audio.PlaybackEngine
import com.beatflow.game.audio.SfxEngine
import com.beatflow.game.chart.ChartGenerator
import com.beatflow.game.databinding.ActivityGameplayBinding
import com.beatflow.game.model.BeatmapChart
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.SongTrack

class GameplayActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameplayBinding
    private lateinit var playbackEngine: PlaybackEngine
    private val sfxEngine = SfxEngine()

    private var track: SongTrack? = null
    private var chart: BeatmapChart? = null
    private var laneMode = LaneMode.FOUR
    private var difficulty = Difficulty.NORMAL
    private var gameSpeed = GameSpeed.MEDIUM
    private var finishedNaturally = false

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameplayBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        val app = BeatflowApp.instance
        val settings = app.settingsStore.load()

        val trackId = intent.getStringExtra(EXTRA_TRACK_ID)
        laneMode = LaneMode.fromCount(intent.getIntExtra(EXTRA_LANE_COUNT, 4))
        difficulty = runCatching {
            Difficulty.valueOf(intent.getStringExtra(EXTRA_DIFFICULTY) ?: Difficulty.NORMAL.name)
        }.getOrDefault(Difficulty.NORMAL)
        gameSpeed = runCatching {
            GameSpeed.valueOf(intent.getStringExtra(EXTRA_SPEED) ?: GameSpeed.MEDIUM.name)
        }.getOrDefault(GameSpeed.MEDIUM)

        if (trackId == null) {
            finish()
            return
        }

        track = app.database.getTrackById(trackId)
        val analysis = app.cacheStore.loadAnalysis(trackId)
        if (track == null || analysis == null) {
            Toast.makeText(this, "Track analysis missing.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Load edited chart if present, otherwise generate from cached analysis
        chart = app.cacheStore.loadChart(trackId, laneMode, difficulty)
            ?: ChartGenerator.generate(analysis, laneMode, difficulty).also {
                app.cacheStore.saveChart(it)
            }

        binding.tvHudSongInfo.text =
            "${track!!.title}  ·  ${laneMode.label}  ·  ${difficulty.displayName}  ·  ${gameSpeed.formatDisplay()}"

        playbackEngine = PlaybackEngine(this)
        sfxEngine.setVolume(settings.sfxVolume * settings.masterVolume)

        binding.gameplayView.configure(
            chart = chart!!,
            playbackEngine = playbackEngine,
            sfxEngine = sfxEngine,
            settings = settings,
            speed = gameSpeed,
            energyEnvelope = analysis.frameEnergy,
            energyFps = analysis.energyFps
        )

        binding.gameplayView.onHudUpdate = { score, _, acc, progress ->
            runOnUiThread {
                binding.tvScore.text = String.format("%06d", score)
                binding.tvAccuracy.text = String.format("%.1f%%", acc)
                binding.pbSongProgress.progress = (progress * 1000).toInt().coerceIn(0, 1000)
            }
        }

        playbackEngine.onCompletion = {
            finishedNaturally = true
            runOnUiThread { openResults() }
        }
        playbackEngine.onError = { msg ->
            runOnUiThread {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish()
            }
        }

        binding.btnPause.setOnClickListener { pauseGame() }
        binding.btnResume.setOnClickListener { resumeGame() }
        binding.btnRestart.setOnClickListener { restartGame() }
        binding.btnQuit.setOnClickListener { finish() }

        app.database.markTrackPlayed(trackId)

        playbackEngine.load(
            uri = Uri.parse(track!!.uriString),
            speed = gameSpeed,
            volume = settings.musicVolume * settings.masterVolume,
            offsetMs = settings.audioOffsetMs
        ) {
            playbackEngine.start()
        }
    }

    private fun pauseGame() {
        playbackEngine.pause()
        binding.gameplayView.setPaused(true)
        binding.pauseOverlay.visibility = View.VISIBLE
    }

    private fun resumeGame() {
        binding.pauseOverlay.visibility = View.GONE
        binding.gameplayView.setPaused(false)
        playbackEngine.start()
    }

    private fun restartGame() {
        binding.pauseOverlay.visibility = View.GONE
        binding.gameplayView.resetForRestart()
        binding.gameplayView.setPaused(false)
        playbackEngine.seekTo(0L)
        playbackEngine.start()
    }

    private fun openResults() {
        val t = track ?: return
        val st = binding.gameplayView.scoreTracker ?: return
        val result = st.toResult(
            trackId = t.id,
            trackTitle = t.title,
            trackArtist = t.artist,
            laneMode = laneMode,
            difficulty = difficulty,
            speed = gameSpeed
        )
        val isNewRecord = BeatflowApp.instance.database.saveResult(result)
        startActivity(Intent(this, ResultsActivity::class.java).apply {
            putExtra(ResultsActivity.EXTRA_TRACK_ID, result.trackId)
            putExtra(ResultsActivity.EXTRA_TITLE, result.trackTitle)
            putExtra(ResultsActivity.EXTRA_ARTIST, result.trackArtist)
            putExtra(ResultsActivity.EXTRA_LANE_COUNT, result.laneMode.laneCount)
            putExtra(ResultsActivity.EXTRA_DIFFICULTY, result.difficulty.name)
            putExtra(ResultsActivity.EXTRA_SPEED, result.speed.name)
            putExtra(ResultsActivity.EXTRA_SCORE, result.score)
            putExtra(ResultsActivity.EXTRA_ACC, result.accuracyPercent)
            putExtra(ResultsActivity.EXTRA_MAX_COMBO, result.maxCombo)
            putExtra(ResultsActivity.EXTRA_PERFECT, result.perfectCount)
            putExtra(ResultsActivity.EXTRA_GREAT, result.greatCount)
            putExtra(ResultsActivity.EXTRA_GOOD, result.goodCount)
            putExtra(ResultsActivity.EXTRA_MISS, result.missCount)
            putExtra(ResultsActivity.EXTRA_FC, result.isFullCombo)
            putExtra(ResultsActivity.EXTRA_GRADE, result.grade)
            putExtra(ResultsActivity.EXTRA_NEW_RECORD, isNewRecord)
        })
        finish()
    }

    override fun onPause() {
        super.onPause()
        if (!finishedNaturally && playbackEngine.isPlaying()) {
            pauseGame()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        playbackEngine.release()
        sfxEngine.release()
    }

    companion object {
        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_LANE_COUNT = "extra_lane_count"
        const val EXTRA_DIFFICULTY = "extra_difficulty"
        const val EXTRA_SPEED = "extra_speed"
    }
}

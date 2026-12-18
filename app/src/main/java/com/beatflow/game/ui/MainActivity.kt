package com.beatflow.game.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.beatflow.game.BeatflowApp
import com.beatflow.game.ai.BeatThisOnnxEngine
import com.beatflow.game.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        binding.btnPlay.setOnClickListener {
            val app = BeatflowApp.instance
            val lastId = app.settingsStore.getLastSelectedTrackId()
            val track = lastId?.let { app.database.getTrackById(it) }
                ?: app.database.getAllTracks().firstOrNull()
            if (track != null) {
                startActivity(Intent(this, SongConfigActivity::class.java).apply {
                    putExtra(SongConfigActivity.EXTRA_TRACK_ID, track.id)
                })
            } else {
                startActivity(Intent(this, LibraryActivity::class.java))
            }
        }

        binding.btnLibrary.setOnClickListener {
            startActivity(Intent(this, LibraryActivity::class.java))
        }
        binding.btnEditor.setOnClickListener {
            val app = BeatflowApp.instance
            val lastId = app.settingsStore.getLastSelectedTrackId()
            val track = lastId?.let { app.database.getTrackById(it) }
                ?: app.database.getAllTracks().firstOrNull()
            if (track != null) {
                startActivity(Intent(this, EditorActivity::class.java).apply {
                    putExtra(EditorActivity.EXTRA_TRACK_ID, track.id)
                })
            } else {
                startActivity(Intent(this, LibraryActivity::class.java))
            }
        }
        binding.btnRecords.setOnClickListener {
            startActivity(Intent(this, RecordsActivity::class.java))
        }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.enableImmersiveLandscape(this)
        refreshHeader()
    }

    private fun refreshHeader() {
        val app = BeatflowApp.instance
        val lastId = app.settingsStore.getLastSelectedTrackId()
        val track = lastId?.let { app.database.getTrackById(it) }
        if (track != null) {
            binding.tvActiveTrackTitle.text = track.title
            val bpm = if (track.estimatedBpm > 0f) "${track.estimatedBpm.toInt()} BPM · " else ""
            binding.tvActiveTrackMeta.text = "${track.artist} · $bpm${track.formattedDuration()}"
        } else {
            binding.tvActiveTrackTitle.setText(com.beatflow.game.R.string.home_no_song)
            binding.tvActiveTrackMeta.text = "OFFLINE · 4/5 LANES"
        }

        val modelStatus = BeatThisOnnxEngine(this).checkModelStatus()
        binding.tvModelBadge.text = when (modelStatus) {
            is BeatThisOnnxEngine.ModelStatus.Ready -> "AI ENGINE: BEAT THIS! ONNX READY"
            is BeatThisOnnxEngine.ModelStatus.Missing -> "AI ENGINE: DSP MODE (IMPORT beat_this.onnx IN SETTINGS)"
        }
    }
}

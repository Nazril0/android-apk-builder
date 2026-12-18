package com.beatflow.game.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.appcompat.app.AppCompatActivity
import com.beatflow.game.BeatflowApp
import com.beatflow.game.databinding.ActivityResultsBinding

class ResultsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityResultsBinding

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityResultsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        val trackId = intent.getStringExtra(EXTRA_TRACK_ID) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Track"
        val laneCount = intent.getIntExtra(EXTRA_LANE_COUNT, 4)
        val diff = intent.getStringExtra(EXTRA_DIFFICULTY) ?: "NORMAL"
        val speed = intent.getStringExtra(EXTRA_SPEED) ?: "MEDIUM"
        val score = intent.getIntExtra(EXTRA_SCORE, 0)
        val acc = intent.getDoubleExtra(EXTRA_ACC, 0.0)
        val maxCombo = intent.getIntExtra(EXTRA_MAX_COMBO, 0)
        val perfect = intent.getIntExtra(EXTRA_PERFECT, 0)
        val great = intent.getIntExtra(EXTRA_GREAT, 0)
        val good = intent.getIntExtra(EXTRA_GOOD, 0)
        val miss = intent.getIntExtra(EXTRA_MISS, 0)
        val isFc = intent.getBooleanExtra(EXTRA_FC, false)
        val grade = intent.getStringExtra(EXTRA_GRADE) ?: "C"
        val isNewRecord = intent.getBooleanExtra(EXTRA_NEW_RECORD, false)

        binding.tvResultTrackTitle.text = "$title  ·  ${laneCount}K $diff"
        binding.tvGrade.text = grade
        binding.tvFinalScore.text = String.format("%,d", score)
        binding.tvFinalAccuracy.text = String.format("%.1f%%", acc)
        binding.tvMaxCombo.text = "$maxCombo"
        binding.tvPerfectCount.text = "PERFECT\n$perfect"
        binding.tvGreatCount.text = "GREAT\n$great"
        binding.tvGoodCount.text = "GOOD\n$good"
        binding.tvMissCount.text = "MISS\n$miss"

        binding.tvFullComboBadge.visibility = if (isFc) View.VISIBLE else View.GONE
        binding.tvNewRecordBadge.visibility = if (isNewRecord) View.VISIBLE else View.GONE

        // Polished results reveal animation
        binding.tvGrade.scaleX = 0.25f
        binding.tvGrade.scaleY = 0.25f
        binding.tvGrade.alpha = 0f
        binding.tvGrade.animate()
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(480L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()

        binding.btnResultsRetry.setOnClickListener {
            startActivity(Intent(this, GameplayActivity::class.java).apply {
                putExtra(GameplayActivity.EXTRA_TRACK_ID, trackId)
                putExtra(GameplayActivity.EXTRA_LANE_COUNT, laneCount)
                putExtra(GameplayActivity.EXTRA_DIFFICULTY, diff)
                putExtra(GameplayActivity.EXTRA_SPEED, speed)
            })
            finish()
        }
        binding.btnResultsLibrary.setOnClickListener {
            startActivity(Intent(this, LibraryActivity::class.java))
            finish()
        }
        binding.btnResultsHome.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
            finish()
        }
    }

    companion object {
        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTIST = "extra_artist"
        const val EXTRA_LANE_COUNT = "extra_lane_count"
        const val EXTRA_DIFFICULTY = "extra_difficulty"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_SCORE = "extra_score"
        const val EXTRA_ACC = "extra_acc"
        const val EXTRA_MAX_COMBO = "extra_max_combo"
        const val EXTRA_PERFECT = "extra_perfect"
        const val EXTRA_GREAT = "extra_great"
        const val EXTRA_GOOD = "extra_good"
        const val EXTRA_MISS = "extra_miss"
        const val EXTRA_FC = "extra_fc"
        const val EXTRA_GRADE = "extra_grade"
        const val EXTRA_NEW_RECORD = "extra_new_record"
    }
}

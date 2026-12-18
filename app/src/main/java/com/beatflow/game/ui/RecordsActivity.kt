package com.beatflow.game.ui

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.beatflow.game.BeatflowApp
import com.beatflow.game.databinding.ActivityRecordsBinding
import com.beatflow.game.databinding.ItemRecordBinding
import com.beatflow.game.model.GameResult

class RecordsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordsBinding

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        binding.btnBack.setOnClickListener { finish() }

        val records = BeatflowApp.instance.database.getAllRecords(limit = 100)
        binding.rvRecords.layoutManager = LinearLayoutManager(this)
        binding.rvRecords.adapter = RecordAdapter(records)
        binding.tvEmptyRecords.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
    }

    private class RecordAdapter(private val items: List<GameResult>) :
        RecyclerView.Adapter<RecordAdapter.VH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemRecordBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val r = items[position]
            val b = holder.binding
            b.tvRecordGrade.text = r.grade
            b.tvRecordSong.text = r.trackTitle
            b.tvRecordMeta.text = "${r.laneMode.label}  ·  ${r.difficulty.displayName}  ·  ${r.speed.formatDisplay()}  ·  Max ${r.maxCombo}"
            b.tvRecordFC.text = if (r.isFullCombo) "FC" else ""
            b.tvRecordAcc.text = String.format("%.1f%%", r.accuracyPercent)
            b.tvRecordScore.text = String.format("%,d", r.score)
        }

        override fun getItemCount(): Int = items.size

        class VH(val binding: ItemRecordBinding) : RecyclerView.ViewHolder(binding.root)
    }
}

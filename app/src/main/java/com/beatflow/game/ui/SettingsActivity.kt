package com.beatflow.game.ui

import android.content.Context
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.beatflow.game.BeatflowApp
import com.beatflow.game.ai.BeatThisOnnxEngine
import com.beatflow.game.databinding.ActivitySettingsBinding
import com.beatflow.game.model.AppSettings
import com.beatflow.game.model.PerformanceTier

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: AppSettings
    private lateinit var onnxEngine: BeatThisOnnxEngine

    private val importOnnxLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val ok = onnxEngine.importModelFromUri(uri)
                if (ok) {
                    Toast.makeText(this, "Beat This! ONNX model imported successfully.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Failed to import ONNX model file.", Toast.LENGTH_LONG).show()
                }
                refreshModelStatus()
            }
        }

    override fun attachBaseContext(newBase: Context) {
        val lang = runCatching { BeatflowApp.instance.settingsStore.load().languageCode }.getOrDefault("en")
        super.attachBaseContext(UiHelpers.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelpers.enableImmersiveLandscape(this)

        onnxEngine = BeatThisOnnxEngine(this)
        settings = BeatflowApp.instance.settingsStore.load()

        binding.btnBack.setOnClickListener { finish() }

        bindSeekBar(binding.sbMasterVol, (settings.masterVolume * 100).toInt()) { p ->
            settings = settings.copy(masterVolume = p / 100f)
            saveAndLabel()
        }
        bindSeekBar(binding.sbMusicVol, (settings.musicVolume * 100).toInt()) { p ->
            settings = settings.copy(musicVolume = p / 100f)
            saveAndLabel()
        }
        bindSeekBar(binding.sbSfxVol, (settings.sfxVolume * 100).toInt()) { p ->
            settings = settings.copy(sfxVolume = p / 100f)
            saveAndLabel()
        }
        bindSeekBar(binding.sbAudioOffset, settings.audioOffsetMs + 250) { p ->
            settings = settings.copy(audioOffsetMs = p - 250)
            saveAndLabel()
        }
        bindSeekBar(binding.sbInputCal, settings.inputCalibrationMs + 250) { p ->
            settings = settings.copy(inputCalibrationMs = p - 250)
            saveAndLabel()
        }
        bindSeekBar(binding.sbNoteSize, ((settings.noteSizeScale - 0.7f) * 100f).toInt()) { p ->
            settings = settings.copy(noteSizeScale = 0.7f + p / 100f)
            saveAndLabel()
        }

        binding.cbHitFx.isChecked = settings.hitEffectsEnabled
        binding.cbLaneFx.isChecked = settings.laneEffectsEnabled
        binding.cbBgFx.isChecked = settings.backgroundEffectsEnabled

        binding.cbHitFx.setOnCheckedChangeListener { _, checked ->
            settings = settings.copy(hitEffectsEnabled = checked)
            saveAndLabel()
        }
        binding.cbLaneFx.setOnCheckedChangeListener { _, checked ->
            settings = settings.copy(laneEffectsEnabled = checked)
            saveAndLabel()
        }
        binding.cbBgFx.setOnCheckedChangeListener { _, checked ->
            settings = settings.copy(backgroundEffectsEnabled = checked)
            saveAndLabel()
        }

        binding.btnPerfCycle.setOnClickListener {
            val tiers = PerformanceTier.values()
            val next = tiers[(settings.performanceTier.ordinal + 1) % tiers.size]
            settings = settings.copy(performanceTier = next)
            saveAndLabel()
        }

        binding.btnLangToggle.setOnClickListener {
            val nextLang = if (settings.languageCode == "en") "id" else "en"
            settings = settings.copy(languageCode = nextLang)
            BeatflowApp.instance.settingsStore.save(settings)
            recreate()
        }

        binding.btnImportModel.setOnClickListener {
            importOnnxLauncher.launch(arrayOf("application/octet-stream", "*/*"))
        }

        saveAndLabel()
        refreshModelStatus()
    }

    private fun saveAndLabel() {
        BeatflowApp.instance.settingsStore.save(settings)
        binding.tvMasterVol.text = "Master Volume: ${(settings.masterVolume * 100).toInt()}%"
        binding.tvMusicVol.text = "Music Volume: ${(settings.musicVolume * 100).toInt()}%"
        binding.tvSfxVol.text = "SFX Volume: ${(settings.sfxVolume * 100).toInt()}%"
        binding.tvAudioOffset.text = "Audio Offset: ${settings.audioOffsetMs} ms"
        binding.tvInputCal.text = "Input Calibration: ${settings.inputCalibrationMs} ms"
        binding.tvNoteSize.text = "Note Size: ${(settings.noteSizeScale * 100).toInt()}%"
        binding.btnPerfCycle.text = settings.performanceTier.label
        binding.btnLangToggle.text = if (settings.languageCode == "id") "BAHASA ID" else "ENGLISH"
    }

    private fun refreshModelStatus() {
        when (val st = onnxEngine.checkModelStatus()) {
            is BeatThisOnnxEngine.ModelStatus.Ready -> {
                val mb = if (st.sizeBytes > 0) String.format(" (%.1f MB)", st.sizeBytes / 1_000_000f) else ""
                binding.tvModelStatus.text = "Status: READY$mb\nSource: ${if (st.isImported) "Imported ONNX" else "Bundled Asset"}"
            }
            is BeatThisOnnxEngine.ModelStatus.Missing -> {
                binding.tvModelStatus.text = st.message
            }
        }
    }

    private fun bindSeekBar(sb: SeekBar, initial: Int, onChange: (Int) -> Unit) {
        sb.progress = initial.coerceIn(0, sb.max)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }
}

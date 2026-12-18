package com.beatflow.game.persistence

import android.content.Context
import com.beatflow.game.model.AppSettings
import com.beatflow.game.model.PerformanceTier

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val perfName = prefs.getString(KEY_PERF_TIER, PerformanceTier.HIGH.name) ?: PerformanceTier.HIGH.name
        val perfTier = runCatching { PerformanceTier.valueOf(perfName) }.getOrDefault(PerformanceTier.HIGH)
        return AppSettings(
            masterVolume = prefs.getFloat(KEY_MASTER_VOL, 1.0f).coerceIn(0f, 1f),
            musicVolume = prefs.getFloat(KEY_MUSIC_VOL, 0.9f).coerceIn(0f, 1f),
            sfxVolume = prefs.getFloat(KEY_SFX_VOL, 0.7f).coerceIn(0f, 1f),
            hitEffectsEnabled = prefs.getBoolean(KEY_HIT_FX, true),
            laneEffectsEnabled = prefs.getBoolean(KEY_LANE_FX, true),
            backgroundEffectsEnabled = prefs.getBoolean(KEY_BG_FX, true),
            noteSizeScale = prefs.getFloat(KEY_NOTE_SIZE, 1.0f).coerceIn(0.7f, 1.4f),
            audioOffsetMs = prefs.getInt(KEY_AUDIO_OFFSET, 0).coerceIn(-250, 250),
            inputCalibrationMs = prefs.getInt(KEY_INPUT_CAL, 0).coerceIn(-250, 250),
            performanceTier = perfTier,
            languageCode = prefs.getString(KEY_LANG, "en") ?: "en"
        )
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putFloat(KEY_MASTER_VOL, settings.masterVolume.coerceIn(0f, 1f))
            .putFloat(KEY_MUSIC_VOL, settings.musicVolume.coerceIn(0f, 1f))
            .putFloat(KEY_SFX_VOL, settings.sfxVolume.coerceIn(0f, 1f))
            .putBoolean(KEY_HIT_FX, settings.hitEffectsEnabled)
            .putBoolean(KEY_LANE_FX, settings.laneEffectsEnabled)
            .putBoolean(KEY_BG_FX, settings.backgroundEffectsEnabled)
            .putFloat(KEY_NOTE_SIZE, settings.noteSizeScale.coerceIn(0.7f, 1.4f))
            .putInt(KEY_AUDIO_OFFSET, settings.audioOffsetMs.coerceIn(-250, 250))
            .putInt(KEY_INPUT_CAL, settings.inputCalibrationMs.coerceIn(-250, 250))
            .putString(KEY_PERF_TIER, settings.performanceTier.name)
            .putString(KEY_LANG, settings.languageCode)
            .apply()
    }

    fun getLastSelectedTrackId(): String? = prefs.getString(KEY_LAST_TRACK, null)

    fun setLastSelectedTrackId(trackId: String) {
        prefs.edit().putString(KEY_LAST_TRACK, trackId).apply()
    }

    companion object {
        private const val PREFS_NAME = "beatflow_settings"
        private const val KEY_MASTER_VOL = "master_vol"
        private const val KEY_MUSIC_VOL = "music_vol"
        private const val KEY_SFX_VOL = "sfx_vol"
        private const val KEY_HIT_FX = "hit_fx"
        private const val KEY_LANE_FX = "lane_fx"
        private const val KEY_BG_FX = "bg_fx"
        private const val KEY_NOTE_SIZE = "note_size"
        private const val KEY_AUDIO_OFFSET = "audio_offset_ms"
        private const val KEY_INPUT_CAL = "input_cal_ms"
        private const val KEY_PERF_TIER = "perf_tier"
        private const val KEY_LANG = "language_code"
        private const val KEY_LAST_TRACK = "last_track_id"
    }
}

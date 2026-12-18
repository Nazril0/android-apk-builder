package com.beatflow.game

import android.app.Application
import com.beatflow.game.persistence.BeatflowDatabase
import com.beatflow.game.persistence.BeatmapCacheStore
import com.beatflow.game.persistence.SettingsStore

class BeatflowApp : Application() {

    lateinit var settingsStore: SettingsStore
        private set
    lateinit var database: BeatflowDatabase
        private set
    lateinit var cacheStore: BeatmapCacheStore
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsStore = SettingsStore(this)
        database = BeatflowDatabase(this)
        cacheStore = BeatmapCacheStore(this)
    }

    companion object {
        lateinit var instance: BeatflowApp
            private set
    }
}

package com.beatflow.game.persistence

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.beatflow.game.model.AnalysisStatus
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.GameResult
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.SongTrack

class BeatflowDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE tracks (
                id TEXT PRIMARY KEY,
                uri TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                duration_ms INTEGER NOT NULL,
                album_art_uri TEXT,
                mime_type TEXT,
                file_size INTEGER,
                last_played_ms INTEGER DEFAULT 0,
                analysis_status TEXT DEFAULT 'PENDING',
                estimated_bpm REAL DEFAULT 0,
                analysis_source TEXT DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE records (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id TEXT NOT NULL,
                track_title TEXT NOT NULL,
                track_artist TEXT NOT NULL,
                lane_count INTEGER NOT NULL,
                difficulty TEXT NOT NULL,
                speed TEXT NOT NULL,
                score INTEGER NOT NULL,
                accuracy REAL NOT NULL,
                max_combo INTEGER NOT NULL,
                total_notes INTEGER NOT NULL,
                perfect_count INTEGER NOT NULL,
                great_count INTEGER NOT NULL,
                good_count INTEGER NOT NULL,
                miss_count INTEGER NOT NULL,
                is_full_combo INTEGER NOT NULL,
                grade TEXT NOT NULL,
                played_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS tracks")
        db.execSQL("DROP TABLE IF EXISTS records")
        onCreate(db)
    }

    fun upsertTrack(track: SongTrack) {
        val db = writableDatabase
        val existing = getTrackById(track.id)
        val cv = ContentValues().apply {
            put("id", track.id)
            put("uri", track.uriString)
            put("title", track.title)
            put("artist", track.artist)
            put("duration_ms", track.durationMs)
            put("album_art_uri", track.albumArtUri)
            put("mime_type", track.mimeType)
            put("file_size", track.fileSizeBytes)
            put("last_played_ms", maxOf(track.lastPlayedMs, existing?.lastPlayedMs ?: 0L))
            if (existing != null && track.analysisStatus == AnalysisStatus.PENDING) {
                put("analysis_status", existing.analysisStatus.name)
                put("estimated_bpm", existing.estimatedBpm)
                put("analysis_source", existing.analysisSource)
            } else {
                put("analysis_status", track.analysisStatus.name)
                put("estimated_bpm", track.estimatedBpm)
                put("analysis_source", track.analysisSource)
            }
        }
        db.insertWithOnConflict("tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateTrackAnalysis(
        trackId: String,
        status: AnalysisStatus,
        bpm: Float,
        source: String
    ) {
        val cv = ContentValues().apply {
            put("analysis_status", status.name)
            put("estimated_bpm", bpm)
            put("analysis_source", source)
        }
        writableDatabase.update("tracks", cv, "id = ?", arrayOf(trackId))
    }

    fun markTrackPlayed(trackId: String, timestampMs: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply {
            put("last_played_ms", timestampMs)
        }
        writableDatabase.update("tracks", cv, "id = ?", arrayOf(trackId))
    }

    fun getTrackById(trackId: String): SongTrack? {
        readableDatabase.rawQuery("SELECT * FROM tracks WHERE id = ? LIMIT 1", arrayOf(trackId)).use { c ->
            return if (c.moveToFirst()) cursorToTrack(c) else null
        }
    }

    fun getAllTracks(): List<SongTrack> {
        val list = mutableListOf<SongTrack>()
        readableDatabase.rawQuery("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC", null).use { c ->
            while (c.moveToNext()) list.add(cursorToTrack(c))
        }
        return list
    }

    fun saveResult(result: GameResult): Boolean {
        val best = getBestScore(result.trackId, result.laneMode, result.difficulty)
        val isNewRecord = result.score > best
        val cv = ContentValues().apply {
            put("track_id", result.trackId)
            put("track_title", result.trackTitle)
            put("track_artist", result.trackArtist)
            put("lane_count", result.laneMode.laneCount)
            put("difficulty", result.difficulty.name)
            put("speed", result.speed.name)
            put("score", result.score)
            put("accuracy", result.accuracyPercent)
            put("max_combo", result.maxCombo)
            put("total_notes", result.totalNotes)
            put("perfect_count", result.perfectCount)
            put("great_count", result.greatCount)
            put("good_count", result.goodCount)
            put("miss_count", result.missCount)
            put("is_full_combo", if (result.isFullCombo) 1 else 0)
            put("grade", result.grade)
            put("played_at_ms", result.playedAtMs)
        }
        writableDatabase.insert("records", null, cv)
        return isNewRecord
    }

    fun getBestScore(trackId: String, laneMode: LaneMode, difficulty: Difficulty): Int {
        readableDatabase.rawQuery(
            "SELECT MAX(score) FROM records WHERE track_id = ? AND lane_count = ? AND difficulty = ?",
            arrayOf(trackId, laneMode.laneCount.toString(), difficulty.name)
        ).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else 0
        }
    }

    fun getAllRecords(limit: Int = 100): List<GameResult> {
        val list = mutableListOf<GameResult>()
        readableDatabase.rawQuery(
            "SELECT * FROM records ORDER BY score DESC, played_at_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val laneCount = c.getInt(c.getColumnIndexOrThrow("lane_count"))
                val diffName = c.getString(c.getColumnIndexOrThrow("difficulty"))
                val speedName = c.getString(c.getColumnIndexOrThrow("speed"))
                list.add(
                    GameResult(
                        trackId = c.getString(c.getColumnIndexOrThrow("track_id")),
                        trackTitle = c.getString(c.getColumnIndexOrThrow("track_title")),
                        trackArtist = c.getString(c.getColumnIndexOrThrow("track_artist")),
                        laneMode = LaneMode.fromCount(laneCount),
                        difficulty = runCatching { Difficulty.valueOf(diffName) }.getOrDefault(Difficulty.NORMAL),
                        speed = runCatching { GameSpeed.valueOf(speedName) }.getOrDefault(GameSpeed.MEDIUM),
                        score = c.getInt(c.getColumnIndexOrThrow("score")),
                        accuracyPercent = c.getDouble(c.getColumnIndexOrThrow("accuracy")),
                        maxCombo = c.getInt(c.getColumnIndexOrThrow("max_combo")),
                        totalNotes = c.getInt(c.getColumnIndexOrThrow("total_notes")),
                        perfectCount = c.getInt(c.getColumnIndexOrThrow("perfect_count")),
                        greatCount = c.getInt(c.getColumnIndexOrThrow("great_count")),
                        goodCount = c.getInt(c.getColumnIndexOrThrow("good_count")),
                        missCount = c.getInt(c.getColumnIndexOrThrow("miss_count")),
                        isFullCombo = c.getInt(c.getColumnIndexOrThrow("is_full_combo")) == 1,
                        grade = c.getString(c.getColumnIndexOrThrow("grade")),
                        playedAtMs = c.getLong(c.getColumnIndexOrThrow("played_at_ms"))
                    )
                )
            }
        }
        return list
    }

    private fun cursorToTrack(c: android.database.Cursor): SongTrack {
        val statusName = c.getString(c.getColumnIndexOrThrow("analysis_status")) ?: "PENDING"
        return SongTrack(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            uriString = c.getString(c.getColumnIndexOrThrow("uri")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            artist = c.getString(c.getColumnIndexOrThrow("artist")),
            durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms")),
            albumArtUri = c.getString(c.getColumnIndexOrThrow("album_art_uri")),
            mimeType = c.getString(c.getColumnIndexOrThrow("mime_type")) ?: "audio/*",
            fileSizeBytes = c.getLong(c.getColumnIndexOrThrow("file_size")),
            lastPlayedMs = c.getLong(c.getColumnIndexOrThrow("last_played_ms")),
            analysisStatus = runCatching { AnalysisStatus.valueOf(statusName) }.getOrDefault(AnalysisStatus.PENDING),
            estimatedBpm = c.getFloat(c.getColumnIndexOrThrow("estimated_bpm")),
            analysisSource = c.getString(c.getColumnIndexOrThrow("analysis_source")) ?: ""
        )
    }

    companion object {
        private const val DB_NAME = "beatflow.db"
        private const val DB_VERSION = 1
    }
}

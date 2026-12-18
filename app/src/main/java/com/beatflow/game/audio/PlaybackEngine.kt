package com.beatflow.game.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.SystemClock
import com.beatflow.game.model.GameSpeed

/**
 * Single authoritative musical playback clock for BEATFLOW.
 *
 * Uses MediaPlayer with pitch-preserving PlaybackParams speed scaling (0.50x - 2.00x).
 * Interpolates smoothly between MediaPlayer position anchors using monotonic elapsedRealtimeNanos()
 * scaled by the active playback speed, compensated for user audioOffsetMs + inputCalibrationMs.
 */
class PlaybackEngine(private val context: Context) {

    private var player: MediaPlayer? = null
    private var isPrepared = false
    private var isPlayingState = false

    @Volatile
    private var speedMultiplier: Float = 1.0f

    @Volatile
    private var musicVolume: Float = 0.9f

    @Volatile
    private var audioOffsetMs: Int = 0

    // Clock anchor state
    @Volatile
    private var anchorSongMs: Long = 0L

    @Volatile
    private var anchorWallNs: Long = 0L

    @Volatile
    private var lastReportedSongMs: Long = 0L

    var durationMs: Long = 0L
        private set

    var onCompletion: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun load(
        uri: Uri,
        speed: GameSpeed,
        volume: Float,
        offsetMs: Int,
        onReady: () -> Unit
    ) {
        release()
        speedMultiplier = speed.multiplier
        musicVolume = volume.coerceIn(0f, 1f)
        audioOffsetMs = offsetMs

        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .build()
            )
            setDataSource(context, uri)
            setVolume(musicVolume, musicVolume)
            setOnPreparedListener { prepared ->
                isPrepared = true
                durationMs = prepared.duration.toLong().coerceAtLeast(1L)
                applySpeed(speedMultiplier, playIfReady = false)
                resetAnchor(0L)
                onReady()
            }
            setOnCompletionListener {
                isPlayingState = false
                onCompletion?.invoke()
            }
            setOnErrorListener { _, what, extra ->
                isPlayingState = false
                onError?.invoke("Audio playback error ($what / $extra)")
                true
            }
            prepareAsync()
        }
        player = mp
    }

    private fun applySpeed(speed: Float, playIfReady: Boolean) {
        val mp = player ?: return
        if (!isPrepared) return
        runCatching {
            val params = PlaybackParams().apply {
                this.speed = speed.coerceIn(0.50f, 2.00f)
                this.pitch = 1.0f // Pitch-preserving tempo change
            }
            mp.playbackParams = params
            if (!playIfReady && !isPlayingState) {
                mp.pause()
            }
        }
    }

    fun start() {
        val mp = player ?: return
        if (!isPrepared) return
        applySpeed(speedMultiplier, playIfReady = true)
        mp.start()
        isPlayingState = true
        resetAnchor(mp.currentPosition.toLong())
    }

    fun pause() {
        val mp = player ?: return
        if (!isPrepared || !isPlayingState) return
        val pos = mp.currentPosition.toLong()
        mp.pause()
        isPlayingState = false
        anchorSongMs = pos
        lastReportedSongMs = pos
        anchorWallNs = SystemClock.elapsedRealtimeNanos()
    }

    fun seekTo(songMs: Long) {
        val mp = player ?: return
        if (!isPrepared) return
        val clamped = songMs.coerceIn(0L, durationMs)
        mp.seekTo(clamped.toInt())
        resetAnchor(clamped)
    }

    fun setVolume(volume: Float) {
        musicVolume = volume.coerceIn(0f, 1f)
        player?.setVolume(musicVolume, musicVolume)
    }

    fun isPlaying(): Boolean = isPrepared && isPlayingState

    /**
     * Returns the authoritative song-timeline timestamp in milliseconds.
     * Adjusted by audioOffsetMs so notes align precisely with perceived audio output.
     */
    fun getAuthoritativeSongTimeMs(): Long {
        val mp = player ?: return 0L
        if (!isPrepared) return 0L
        if (!isPlayingState) return (anchorSongMs - audioOffsetMs).coerceAtLeast(0L)

        val nowNs = SystemClock.elapsedRealtimeNanos()
        val elapsedWallMs = (nowNs - anchorWallNs) / 1_000_000.0
        val predictedMs = anchorSongMs + (elapsedWallMs * speedMultiplier).toLong()

        // Periodically resync anchor against MediaPlayer hardware clock if drift > 18ms
        val hwMs = mp.currentPosition.toLong()
        val drift = hwMs - predictedMs
        val rawMs = if (kotlin.math.abs(drift) > 18L) {
            anchorSongMs = hwMs
            anchorWallNs = nowNs
            hwMs
        } else {
            predictedMs
        }

        lastReportedSongMs = rawMs.coerceAtLeast(lastReportedSongMs)
        return rawMs - audioOffsetMs
    }

    fun getRawPositionMs(): Long {
        val mp = player ?: return 0L
        return if (isPrepared) mp.currentPosition.toLong() else 0L
    }

    private fun resetAnchor(songMs: Long) {
        anchorSongMs = songMs
        lastReportedSongMs = songMs
        anchorWallNs = SystemClock.elapsedRealtimeNanos()
    }

    fun release() {
        isPrepared = false
        isPlayingState = false
        runCatching { player?.stop() }
        runCatching { player?.reset() }
        runCatching { player?.release() }
        player = null
    }
}

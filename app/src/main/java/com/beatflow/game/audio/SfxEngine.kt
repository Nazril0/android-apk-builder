package com.beatflow.game.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Low-latency synthesized hit sound effects (no external audio assets required).
 */
class SfxEngine {

    private var track: AudioTrack? = null
    private val sampleRate = 22050
    private val hitClick = generateClick(freq = 1040.0, durationMs = 28, decay = 95.0)
    private val missThud = generateClick(freq = 160.0, durationMs = 45, decay = 65.0)

    @Volatile
    private var volume = 0.7f

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
    }

    fun playHit() {
        if (volume <= 0.01f) return
        playBuffer(hitClick, volume * 0.45f)
    }

    fun playMiss() {
        if (volume <= 0.01f) return
        playBuffer(missThud, volume * 0.35f)
    }

    private fun playBuffer(samples: ShortArray, gain: Float) {
        runCatching {
            val scaled = ShortArray(samples.size) { i ->
                (samples[i] * gain).toInt().coerceIn(-32767, 32767).toShort()
            }
            val at = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(scaled.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            at.write(scaled, 0, scaled.size)
            at.setNotificationMarkerPosition(scaled.size)
            at.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack?) {
                    runCatching { t?.release() }
                }
                override fun onPeriodicNotification(t: AudioTrack?) {}
            })
            at.play()
        }
    }

    private fun generateClick(freq: Double, durationMs: Int, decay: Double): ShortArray {
        val count = (sampleRate * durationMs) / 1000
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-decay * t)
            val s = sin(2.0 * PI * freq * t) * env
            (s * 28000.0).toInt().toShort()
        }
    }

    fun release() {
        runCatching { track?.release() }
        track = null
    }
}

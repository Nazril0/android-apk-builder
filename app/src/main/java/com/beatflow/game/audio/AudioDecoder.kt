package com.beatflow.game.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Decodes local Android audio files (MP3, WAV, FLAC, M4A) into mono FloatArray PCM using
 * hardware-accelerated MediaExtractor + MediaCodec with progress reporting and cancellation.
 */
object AudioDecoder {

    data class DecodedAudio(
        val monoPcm: FloatArray,
        val sampleRate: Int,
        val durationSec: Float
    )

    suspend fun decodeToMonoFloat(
        context: Context,
        uri: Uri,
        maxDurationSec: Float = 900f, // 15 min safeguard for mobile RAM
        onProgress: ((Float) -> Unit)? = null
    ): DecodedAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IllegalArgumentException("Unsupported or missing audio track in selected file.")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSamples = (sampleRate * maxDurationSec).toInt()
            var outputBuffer = FloatArray(min(maxSamples, sampleRate * 120))
            var written = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L

            while (!outputDone && written < maxSamples) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(timeoutUs)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                                if (durationUs > 0) {
                                    onProgress?.invoke((pts.toFloat() / durationUs).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            val shortBuf = outBuf.asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frames = totalShorts / channels.coerceAtLeast(1)

                            // Grow dynamically as needed
                            if (written + frames > outputBuffer.size) {
                                val newCap = min(maxSamples, maxOf(outputBuffer.size * 2, written + frames))
                                outputBuffer = outputBuffer.copyOf(newCap)
                            }

                            val copyFrames = min(frames, outputBuffer.size - written)
                            val inv32768 = 1.0f / 32768.0f
                            for (f in 0 until copyFrames) {
                                var mono = 0f
                                for (ch in 0 until channels) {
                                    mono += shortBuf.get().toFloat()
                                }
                                outputBuffer[written++] = (mono / channels) * inv32768
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                }
            }

            onProgress?.invoke(1f)
            val finalPcm = if (written == outputBuffer.size) outputBuffer else outputBuffer.copyOf(written)
            return DecodedAudio(
                monoPcm = finalPcm,
                sampleRate = sampleRate,
                durationSec = finalPcm.size.toFloat() / sampleRate.toFloat()
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}

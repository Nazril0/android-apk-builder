package com.beatflow.game.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import com.beatflow.game.model.BeatEvent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * Offline ONNX Runtime inference engine for CPJKU/beat_this.
 *
 * Looks for the model in:
 *   1. User-imported model: filesDir/models/beat_this_imported.onnx
 *   2. Bundled asset:       assets/beat_this.onnx
 *
 * Processes long audio in 30-second chunks (1500 frames) with 6-frame overlapping borders
 * matching CPJKU/beat_this's reference split_piece / aggregate_prediction logic.
 */
class BeatThisOnnxEngine(private val context: Context) {

    sealed class ModelStatus {
        data class Ready(val path: String, val sizeBytes: Long, val isImported: Boolean) : ModelStatus()
        data class Missing(val message: String) : ModelStatus()
    }

    private val importedModelFile: File
        get() = File(context.filesDir, "models/${BeatThisModelConfig.IMPORTED_MODEL_FILENAME}")
            .also { it.parentFile?.mkdirs() }

    fun checkModelStatus(): ModelStatus {
        if (importedModelFile.exists() && importedModelFile.length() > 1_000_000L) {
            return ModelStatus.Ready(
                path = importedModelFile.absolutePath,
                sizeBytes = importedModelFile.length(),
                isImported = true
            )
        }
        val assetPresent = runCatching {
            context.assets.open(BeatThisModelConfig.ASSET_MODEL_FILENAME).use { it.available() > 0 }
        }.getOrDefault(false)
        if (assetPresent) {
            return ModelStatus.Ready(
                path = "assets/${BeatThisModelConfig.ASSET_MODEL_FILENAME}",
                sizeBytes = 0L,
                isImported = false
            )
        }
        return ModelStatus.Missing(
            "No Beat This! ONNX model found. Import an exported INT8/FP32 beat_this.onnx in Settings " +
                "(see scripts/export_beat_this_onnx.py), or BEATFLOW will use DSP Spectral Flux analysis."
        )
    }

    fun importModelFromUri(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val temp = File(importedModelFile.parentFile, "import_tmp.onnx")
                temp.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
                if (temp.length() < 500_000L) {
                    temp.delete()
                    return false
                }
                if (importedModelFile.exists()) importedModelFile.delete()
                temp.renameTo(importedModelFile)
            } ?: false
        }.getOrDefault(false)
    }

    /**
     * Runs chunked ONNX inference on a flattened [numFrames * 128] log-mel spectrogram.
     * Returns null if no model is installed.
     */
    suspend fun runInference(
        spectrogramData: FloatArray,
        numFrames: Int,
        nMels: Int = BeatThisModelConfig.N_MELS,
        onProgress: ((Float) -> Unit)? = null
    ): List<BeatEvent>? {
        val status = checkModelStatus()
        if (status !is ModelStatus.Ready || numFrames <= 0) return null

        val env = OrtEnvironment.getEnvironment()
        val sessionOptions = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        val session: OrtSession = if (status.isImported) {
            env.createSession(status.path, sessionOptions)
        } else {
            val bytes = context.assets.open(BeatThisModelConfig.ASSET_MODEL_FILENAME).use { it.readBytes() }
            env.createSession(bytes, sessionOptions)
        }

        val beatLogits = FloatArray(numFrames) { -10f }
        val downbeatLogits = FloatArray(numFrames) { -10f }

        try {
            val inputName = session.inputNames.firstOrNull() ?: "input_spectrogram"
            val outputNames = session.outputNames.toList()

            val chunkSize = BeatThisModelConfig.CHUNK_FRAMES
            val border = BeatThisModelConfig.BORDER_FRAMES
            val step = chunkSize - 2 * border

            val starts = mutableListOf<Int>()
            var s = -border
            while (s < numFrames - border) {
                starts.add(s)
                s += step
            }
            if (starts.isNotEmpty() && numFrames > step) {
                starts[starts.lastIndex] = numFrames - (chunkSize - border)
            }

            val chunkLen = min(chunkSize, numFrames + 2 * border)
            val chunkBuffer = FloatArray(chunkLen * nMels)

            for ((chunkIdx, start) in starts.withIndex()) {
                currentCoroutineContext().ensureActive()

                chunkBuffer.fill(0f)
                for (t in 0 until chunkLen) {
                    val srcFrame = start + t
                    if (srcFrame in 0 until numFrames) {
                        System.arraycopy(
                            spectrogramData,
                            srcFrame * nMels,
                            chunkBuffer,
                            t * nMels,
                            nMels
                        )
                    }
                }

                val shape = longArrayOf(1L, chunkLen.toLong(), nMels.toLong())
                OnnxTensor.createTensor(env, FloatBuffer.wrap(chunkBuffer), shape).use { inputTensor ->
                    session.run(mapOf(inputName to inputTensor)).use { result ->
                        val bOut = extract1DLogits(result.get(0).value, chunkLen)
                        val dOut = if (outputNames.size >= 2) {
                            extract1DLogits(result.get(1).value, chunkLen)
                        } else {
                            FloatArray(chunkLen) { -10f }
                        }

                        // Copy interior frames (discard border frames) into global output
                        val copyStart = if (chunkIdx == 0) border else border
                        val copyEnd = (chunkLen - border).coerceAtLeast(copyStart)
                        for (t in copyStart until copyEnd) {
                            val dstFrame = start + t
                            if (dstFrame in 0 until numFrames) {
                                beatLogits[dstFrame] = bOut[t]
                                downbeatLogits[dstFrame] = dOut[t]
                            }
                        }
                    }
                }

                onProgress?.invoke((chunkIdx + 1).toFloat() / starts.size.coerceAtLeast(1))
            }

            return BeatThisPostprocessor.extractBeatsAndDownbeats(
                beatLogits = beatLogits,
                downbeatLogits = downbeatLogits,
                fps = BeatThisModelConfig.FPS
            )
        } finally {
            runCatching { session.close() }
            runCatching { sessionOptions.close() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extract1DLogits(value: Any?, expectedLen: Int): FloatArray {
        val out = FloatArray(expectedLen) { -10f }
        when (value) {
            is Array<*> -> {
                val inner = value.firstOrNull()
                if (inner is FloatArray) {
                    System.arraycopy(inner, 0, out, 0, min(inner.size, expectedLen))
                }
            }
            is FloatArray -> {
                System.arraycopy(value, 0, out, 0, min(value.size, expectedLen))
            }
        }
        return out
    }
}

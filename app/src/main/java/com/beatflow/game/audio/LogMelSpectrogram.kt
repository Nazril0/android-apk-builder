package com.beatflow.game.audio

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Exact Kotlin port of CPJKU/beat_this LogMelSpect preprocessing:
 *   sample_rate = 22050
 *   n_fft       = 1024
 *   hop_length  = 441   (exact 50 fps)
 *   f_min       = 30.0
 *   f_max       = 11000.0
 *   n_mels      = 128
 *   mel_scale   = "slaney"
 *   normalized  = "frame_length" (STFT magnitude / sqrt(n_fft) or window energy)
 *   power       = 1     (magnitude spectrum)
 *   output      = ln(1 + 1000.0 * mel) of shape [numFrames, 128]
 */
class LogMelSpectrogram(
    val sampleRate: Int = 22050,
    val nFft: Int = 1024,
    val hopLength: Int = 441,
    val fMin: Double = 30.0,
    val fMax: Double = 11000.0,
    val nMels: Int = 128,
    val logMultiplier: Float = 1000.0f
) {
    private val nBins = nFft / 2 + 1
    private val fft = Fft(nFft)
    private val window = Fft.hannWindow(nFft)
    private val normFactor = sqrt(window.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)

    // Precomputed sparse Slaney Mel filterbank for fast inference on mid-range Android devices
    private val melStartBin = IntArray(nMels)
    private val melWeights = Array(nMels) { FloatArray(0) }

    init {
        buildSlaneyFilterbank()
    }

    private fun hzToMelSlaney(freq: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (freq < minLogHz) {
            freq / fSp
        } else {
            minLogMel + ln(freq / minLogHz) / logStep
        }
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel < minLogMel) {
            fSp * mel
        } else {
            minLogHz * kotlin.math.exp(logStep * (mel - minLogMel))
        }
    }

    private fun buildSlaneyFilterbank() {
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)
        val melPoints = DoubleArray(nMels + 2) { i ->
            melMin + (melMax - melMin) * i / (nMels + 1)
        }
        val hzPoints = DoubleArray(nMels + 2) { i -> melToHzSlaney(melPoints[i]) }
        val fftFreqs = DoubleArray(nBins) { i -> i * sampleRate.toDouble() / nFft.toDouble() }

        for (m in 0 until nMels) {
            val fLeft = hzPoints[m]
            val fCenter = hzPoints[m + 1]
            val fRight = hzPoints[m + 2]
            val enorm = (2.0 / (fRight - fLeft)).toFloat()

            var start = nBins
            var end = 0
            val tmp = FloatArray(nBins)
            for (k in 0 until nBins) {
                val f = fftFreqs[k]
                val w = when {
                    f < fLeft || f > fRight -> 0.0
                    f <= fCenter -> (f - fLeft) / (fCenter - fLeft).coerceAtLeast(1e-9)
                    else -> (fRight - f) / (fRight - fCenter).coerceAtLeast(1e-9)
                }
                if (w > 0.0) {
                    tmp[k] = (w * enorm).toFloat()
                    if (k < start) start = k
                    if (k > end) end = k
                }
            }
            if (start <= end) {
                melStartBin[m] = start
                melWeights[m] = tmp.copyOfRange(start, end + 1)
            } else {
                melStartBin[m] = 0
                melWeights[m] = FloatArray(0)
            }
        }
    }

    /**
     * Computes flattened [numFrames * nMels] row-major log-mel spectrogram matching Beat This!
     */
    fun compute(
        monoPcm: FloatArray,
        onProgress: ((Float) -> Unit)? = null
    ): SpectrogramResult {
        val pad = nFft / 2
        val numFrames = if (monoPcm.isEmpty()) 0 else (monoPcm.size / hopLength) + 1
        val output = FloatArray(numFrames * nMels)
        val magnitudes = FloatArray(numFrames * 3) // low, mid, high band energies per frame for DSP/charting
        val spectralCentroids = FloatArray(numFrames)
        val frameEnergy = FloatArray(numFrames)

        val real = FloatArray(nFft)
        val imag = FloatArray(nFft)
        val mag = FloatArray(nBins)

        val lowEnd = (200.0 * nFft / sampleRate).toInt().coerceIn(1, nBins - 1)
        val midEnd = (2000.0 * nFft / sampleRate).toInt().coerceIn(lowEnd + 1, nBins - 1)

        for (frame in 0 until numFrames) {
            val center = frame * hopLength
            val start = center - pad
            var sumSq = 0f
            for (i in 0 until nFft) {
                val sampleIdx = reflectIndex(start + i, monoPcm.size)
                val s = monoPcm[sampleIdx]
                val ws = s * window[i]
                real[i] = ws
                imag[i] = 0f
                sumSq += s * s
            }
            frameEnergy[frame] = sqrt(sumSq / nFft)

            fft.forward(real, imag)
            fft.magnitudeSpectrum(real, imag, mag)

            // STFT frame-length normalization (power = 1)
            var lowE = 0f
            var midE = 0f
            var highE = 0f
            var weightedFreqSum = 0f
            var magSum = 0f
            for (k in 0 until nBins) {
                val m = mag[k] / normFactor
                mag[k] = m
                if (k <= lowEnd) lowE += m
                else if (k <= midEnd) midE += m
                else highE += m
                weightedFreqSum += k * m
                magSum += m
            }
            val mOff = frame * 3
            magnitudes[mOff] = lowE
            magnitudes[mOff + 1] = midE
            magnitudes[mOff + 2] = highE
            spectralCentroids[frame] = if (magSum > 1e-7f) {
                (weightedFreqSum / magSum) / nBins.toFloat()
            } else 0f

            // Apply sparse Slaney Mel filterbank + log1p(1000 * mel)
            val rowOffset = frame * nMels
            for (m in 0 until nMels) {
                val w = melWeights[m]
                val sb = melStartBin[m]
                var acc = 0f
                for (j in w.indices) {
                    acc += mag[sb + j] * w[j]
                }
                output[rowOffset + m] = ln(1.0f + logMultiplier * acc)
            }

            if (frame % 250 == 0) {
                onProgress?.invoke(frame.toFloat() / numFrames.coerceAtLeast(1))
            }
        }

        return SpectrogramResult(
            data = output,
            numFrames = numFrames,
            nMels = nMels,
            fps = sampleRate.toFloat() / hopLength.toFloat(),
            bandEnergies = magnitudes,
            spectralCentroids = spectralCentroids,
            frameEnergy = frameEnergy
        )
    }

    private fun reflectIndex(idx: Int, length: Int): Int {
        if (length <= 1) return 0
        var i = idx
        while (i < 0 || i >= length) {
            i = if (i < 0) -i else 2 * length - 2 - i
        }
        return i
    }

    data class SpectrogramResult(
        val data: FloatArray,
        val numFrames: Int,
        val nMels: Int,
        val fps: Float,
        val bandEnergies: FloatArray,
        val spectralCentroids: FloatArray,
        val frameEnergy: FloatArray
    )
}

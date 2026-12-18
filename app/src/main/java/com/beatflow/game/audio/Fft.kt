package com.beatflow.game.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * In-place radix-2 Cooley-Tukey FFT optimized for Beat This! (N=1024) with zero allocations per frame.
 */
class Fft(val size: Int) {
    init {
        require(size > 0 && (size and (size - 1)) == 0) { "FFT size must be a power of 2" }
    }

    private val cosTable = FloatArray(size / 2)
    private val sinTable = FloatArray(size / 2)
    private val bitReverse = IntArray(size)

    init {
        for (i in 0 until size / 2) {
            val angle = -2.0 * PI * i / size
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) {
            var rev = 0
            var x = i
            for (b in 0 until bits) {
                rev = (rev shl 1) or (x and 1)
                x = x shr 1
            }
            bitReverse[i] = rev
        }
    }

    fun forward(real: FloatArray, imag: FloatArray) {
        // Bit-reversal permutation
        for (i in 0 until size) {
            val j = bitReverse[i]
            if (j > i) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= size) {
            val half = len shr 1
            val step = size / len
            var i = 0
            while (i < size) {
                var k = 0
                for (j in 0 until half) {
                    val twiddleIdx = k * step
                    val wr = cosTable[twiddleIdx]
                    val wi = sinTable[twiddleIdx]
                    val idx1 = i + j
                    val idx2 = idx1 + half
                    val vr = wr * real[idx2] - wi * imag[idx2]
                    val vi = wr * imag[idx2] + wi * real[idx2]
                    real[idx2] = real[idx1] - vr
                    imag[idx2] = imag[idx1] - vi
                    real[idx1] += vr
                    imag[idx1] += vi
                    k++
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun magnitudeSpectrum(real: FloatArray, imag: FloatArray, outMag: FloatArray) {
        val bins = size / 2 + 1
        for (i in 0 until bins) {
            val r = real[i]
            val im = imag[i]
            outMag[i] = sqrt(r * r + im * im)
        }
    }

    companion object {
        fun hannWindow(size: Int): FloatArray {
            // Periodic Hann window matching PyTorch / torchaudio default
            return FloatArray(size) { i ->
                (0.5 * (1.0 - cos(2.0 * PI * i / size))).toFloat()
            }
        }
    }
}

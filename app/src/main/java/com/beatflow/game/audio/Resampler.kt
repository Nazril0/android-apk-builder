package com.beatflow.game.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Windowed-sinc FIR resampler to downsample decoded PCM to Beat This!'s exact 22,050 Hz target.
 */
object Resampler {

    fun resample(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (srcRate == dstRate || input.isEmpty()) return input
        val ratio = dstRate.toDouble() / srcRate.toDouble()
        val outLen = floor(input.size * ratio).toInt().coerceAtLeast(1)
        val output = FloatArray(outLen)

        if (dstRate > srcRate) {
            // Linear interpolation for upsampling
            val invRatio = 1.0 / ratio
            for (i in 0 until outLen) {
                val srcPos = i * invRatio
                val idx = srcPos.toInt().coerceIn(0, input.size - 1)
                val frac = (srcPos - idx).toFloat()
                val next = if (idx + 1 < input.size) input[idx + 1] else input[idx]
                output[i] = input[idx] + frac * (next - input[idx])
            }
            return output
        }

        // Low-pass windowed-sinc FIR downsampling (anti-aliased)
        val cutoff = 0.45 * ratio // Slightly below new Nyquist
        val halfTaps = 12
        val invRatio = srcRate.toDouble() / dstRate.toDouble()
        val windowDenom = 2.0 * halfTaps

        for (i in 0 until outLen) {
            val center = i * invRatio
            val centerInt = floor(center).toInt()
            var sum = 0.0
            var weightSum = 0.0

            for (k in -halfTaps..halfTaps) {
                val idx = centerInt + k
                if (idx < 0 || idx >= input.size) continue
                val x = (idx - center)
                val sinc = if (x == 0.0) {
                    2.0 * cutoff
                } else {
                    val pix = 2.0 * PI * cutoff * x
                    sin(pix) / (PI * x)
                }
                // Blackman-style smooth taper
                val winArg = (k + halfTaps) / windowDenom
                val window = 0.42 - 0.5 * cos(2.0 * PI * winArg) + 0.08 * cos(4.0 * PI * winArg)
                val w = sinc * window
                sum += input[idx] * w
                weightSum += w
            }
            output[i] = if (weightSum > 1e-8) (sum / weightSum).toFloat() else 0f
        }
        return output
    }
}

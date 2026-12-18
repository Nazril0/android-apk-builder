package com.beatflow.game.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/**
 * Subtle animated moving audio-wave background for the BEATFLOW Home Screen.
 */
class AudioWaveBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val path = Path()
    private var phase = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        bgPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xFF05070D.toInt(), 0xFF0B1124.toInt(), 0xFF060810.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        drawWave(canvas, w, h, h * 0.56f, h * 0.055f, 0.0085f, 1.0f, 0x4400E5FF, 3.0f)
        drawWave(canvas, w, h, h * 0.62f, h * 0.075f, 0.0062f, -0.75f, 0x3A8B5CF6, 2.5f)
        drawWave(canvas, w, h, h * 0.68f, h * 0.042f, 0.0110f, 1.35f, 0x2AE040FB, 2.0f)

        phase += 0.032f
        postInvalidateOnAnimation()
    }

    private fun drawWave(
        canvas: Canvas,
        w: Float,
        h: Float,
        baseY: Float,
        amp: Float,
        freq: Float,
        speed: Float,
        color: Int,
        strokeWidth: Float
    ) {
        path.reset()
        val step = 12f
        var x = 0f
        var first = true
        while (x <= w + step) {
            val env = sin((x / w.coerceAtLeast(1f)) * Math.PI).toFloat()
            val y = baseY + sin(x * freq + phase * speed) * amp * env
            if (first) {
                path.moveTo(x, y)
                first = false
            } else {
                path.lineTo(x, y)
            }
            x += step
        }
        glowPaint.strokeWidth = strokeWidth * 3.5f
        glowPaint.color = (color and 0x00FFFFFF) or 0x18000000
        canvas.drawPath(path, glowPaint)

        wavePaint.strokeWidth = strokeWidth
        wavePaint.color = color
        canvas.drawPath(path, wavePaint)
    }
}

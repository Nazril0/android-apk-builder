package com.beatflow.game.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.NoteEvent
import com.beatflow.game.model.NoteType
import kotlin.math.abs

/**
 * Interactive beatmap editor canvas featuring:
 *   - Audio waveform bars
 *   - Timeline grid
 *   - Beat markers (cyan), downbeat markers (violet), onset ticks (magenta)
 *   - Place, delete, and timestamp-shift note modes
 *   - Live synced playback cursor
 */
class WaveformEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class EditMode { PLACE, DELETE, SHIFT }

    private val laneColors = intArrayOf(
        0xFF00E5FF.toInt(),
        0xFF8B5CF6.toInt(),
        0xFFE040FB.toInt(),
        0xFF8B5CF6.toInt(),
        0xFF00E5FF.toInt()
    )

    var analysis: AudioAnalysisResult? = null
        set(value) { field = value; invalidate() }
    var laneCount: Int = 4
        set(value) { field = value; invalidate() }
    var notes: MutableList<NoteEvent> = mutableListOf()
        set(value) { field = value; invalidate() }
    var editMode: EditMode = EditMode.PLACE
    var playheadMs: Long = 0L
        set(value) { field = value; invalidate() }
    var windowSpanMs: Long = 6000L // 6 seconds visible across width

    var onNoteAdded: ((NoteEvent) -> Unit)? = null
    var onNoteDeleted: ((NoteEvent) -> Unit)? = null
    var onNoteShifted: ((NoteEvent, Long) -> Unit)? = null
    var onSeekRequested: ((Long) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var nextId = 100_000L
    private var draggingNoteIdx = -1
    private var lastTouchX = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Dark canvas base
        canvas.drawColor(0xFF070B15.toInt())

        val startMs = (playheadMs - windowSpanMs / 3L).coerceAtLeast(0L)
        val endMs = startMs + windowSpanMs
        val pxPerMs = w / windowSpanMs.toFloat()

        val waveTop = 12f
        val waveBottom = h * 0.28f
        val gridTop = waveBottom + 10f
        val gridBottom = h - 18f
        val laneH = (gridBottom - gridTop) / laneCount

        // 1. Waveform peaks
        val an = analysis
        if (an != null && an.waveformPeaks.isNotEmpty() && an.durationSec > 0f) {
            val totalMs = an.durationSec * 1000f
            val peaks = an.waveformPeaks
            val midY = (waveTop + waveBottom) * 0.5f
            val halfH = (waveBottom - waveTop) * 0.48f
            paint.color = 0xFF1F3B63.toInt()
            paint.strokeWidth = 2.5f
            for (i in peaks.indices) {
                val tMs = (i.toFloat() / peaks.size) * totalMs
                if (tMs < startMs || tMs > endMs) continue
                val x = (tMs - startMs) * pxPerMs
                val bh = peaks[i] * halfH
                canvas.drawLine(x, midY - bh, x, midY + bh, paint)
            }

            // Onset markers (magenta ticks)
            paint.color = 0x88E040FB.toInt()
            paint.strokeWidth = 1.8f
            for (o in an.onsets) {
                val tMs = o.timeSec * 1000f
                if (tMs < startMs || tMs > endMs) continue
                val x = (tMs - startMs) * pxPerMs
                canvas.drawLine(x, waveBottom - 10f, x, waveBottom, paint)
            }

            // Beat & downbeat vertical markers
            for (b in an.beats) {
                val tMs = b.timeSec * 1000f
                if (tMs < startMs || tMs > endMs) continue
                val x = (tMs - startMs) * pxPerMs
                paint.color = if (b.isDownbeat) 0xCC8B5CF6.toInt() else 0x5500E5FF.toInt()
                paint.strokeWidth = if (b.isDownbeat) 3.0f else 1.5f
                canvas.drawLine(x, waveTop, x, gridBottom, paint)
            }
        }

        // 2. Lane horizontal dividers
        for (l in 0..laneCount) {
            val y = gridTop + l * laneH
            paint.color = if (l == 0 || l == laneCount) 0xFF00E5FF.toInt() else 0x442E436E.toInt()
            paint.strokeWidth = if (l == 0 || l == laneCount) 2f else 1f
            canvas.drawLine(0f, y, w, y, paint)
        }

        // 3. Draw Notes
        for (n in notes) {
            if (n.timestampMs + n.durationMs < startMs || n.timestampMs > endMs) continue
            val x = (n.timestampMs - startMs) * pxPerMs
            val yCenter = gridTop + (n.lane + 0.5f) * laneH
            val color = laneColors[n.lane.coerceIn(0, laneColors.lastIndex)]
            if (n.durationMs > 0L) {
                val xEnd = (n.timestampMs + n.durationMs - startMs) * pxPerMs
                paint.color = (color and 0x00FFFFFF) or 0x88000000.toInt()
                rect.set(x, yCenter - laneH * 0.20f, xEnd, yCenter + laneH * 0.20f)
                canvas.drawRoundRect(rect, 4f, 4f, paint)
            }
            paint.color = if (n.type == NoteType.CHORD) 0xFFE040FB.toInt() else color
            rect.set(x - 10f, yCenter - laneH * 0.34f, x + 10f, yCenter + laneH * 0.34f)
            canvas.drawRoundRect(rect, 6f, 6f, paint)
        }

        // 4. Playhead cursor
        val cursorX = (playheadMs - startMs) * pxPerMs
        paint.color = 0xFFFFFFFF.toInt()
        paint.strokeWidth = 3f
        canvas.drawLine(cursorX, 0f, cursorX, h, paint)

        // Timeline ms stamp
        paint.color = 0xFF99A8C7.toInt()
        paint.textSize = 22f
        val sec = startMs / 1000f
        canvas.drawText(String.format("%.1fs", sec), 8f, h - 4f, paint)
        canvas.drawText(String.format("%.1fs", endMs / 1000f), w - 68f, h - 4f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val startMs = (playheadMs - windowSpanMs / 3L).coerceAtLeast(0L)
        val pxPerMs = w / windowSpanMs.toFloat()
        val waveBottom = h * 0.28f
        val gridTop = waveBottom + 10f
        val gridBottom = h - 18f
        val laneH = (gridBottom - gridTop) / laneCount

        val touchTimeMs = (startMs + (event.x / pxPerMs)).toLong().coerceAtLeast(0L)
        val touchLane = ((event.y - gridTop) / laneH).toInt().coerceIn(0, laneCount - 1)

        // Tapping the waveform strip seeks playback
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y <= waveBottom) {
            onSeekRequested?.invoke(touchTimeMs)
            return true
        }

        when (editMode) {
            EditMode.PLACE -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y >= gridTop) {
                    val newNote = NoteEvent(
                        id = nextId++,
                        timestampMs = touchTimeMs,
                        durationMs = 0L,
                        lane = touchLane,
                        type = NoteType.TAP
                    )
                    notes.add(newNote)
                    notes.sortWith(compareBy({ it.timestampMs }, { it.lane }))
                    onNoteAdded?.invoke(newNote)
                    invalidate()
                    return true
                }
            }
            EditMode.DELETE -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y >= gridTop) {
                    val idx = findNearestNote(touchTimeMs, touchLane)
                    if (idx >= 0) {
                        val removed = notes.removeAt(idx)
                        onNoteDeleted?.invoke(removed)
                        invalidate()
                        return true
                    }
                }
            }
            EditMode.SHIFT -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        draggingNoteIdx = findNearestNote(touchTimeMs, touchLane)
                        lastTouchX = event.x
                        return draggingNoteIdx >= 0
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (draggingNoteIdx in notes.indices) {
                            val n = notes[draggingNoteIdx]
                            val deltaMs = ((event.x - lastTouchX) / pxPerMs).toLong()
                            lastTouchX = event.x
                            val updatedMs = (n.timestampMs + deltaMs).coerceAtLeast(0L)
                            notes[draggingNoteIdx] = n.copy(timestampMs = updatedMs)
                            onNoteShifted?.invoke(n, updatedMs)
                            invalidate()
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        draggingNoteIdx = -1
                        notes.sortWith(compareBy({ it.timestampMs }, { it.lane }))
                        invalidate()
                        return true
                    }
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun findNearestNote(timeMs: Long, lane: Int): Int {
        var bestIdx = -1
        var bestDist = 140L // ±140ms tap hit box
        for (i in notes.indices) {
            val n = notes[i]
            if (n.lane != lane) continue
            val d = abs(n.timestampMs - timeMs)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }
}

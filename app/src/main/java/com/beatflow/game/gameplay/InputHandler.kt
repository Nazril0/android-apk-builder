package com.beatflow.game.gameplay

import android.view.MotionEvent

/**
 * Multi-touch pointer-to-lane input dispatcher supporting simultaneous chords and hold releases.
 */
class InputHandler(
    private val laneCount: Int,
    private val onLaneDown: (lane: Int) -> Unit,
    private val onLaneUp: (lane: Int) -> Unit
) {
    private val pointerToLane = HashMap<Int, Int>()
    private val lanePressCount = IntArray(5)

    fun isLanePressed(lane: Int): Boolean = lane in 0 until laneCount && lanePressCount[lane] > 0

    fun handleTouchEvent(event: MotionEvent, width: Float): Boolean {
        val w = width.coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val lane = mapXToLane(event.getX(idx), w)
                pointerToLane[pointerId] = lane
                lanePressCount[lane]++
                onLaneDown(lane)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val lane = pointerToLane.remove(pointerId)
                if (lane != null) {
                    lanePressCount[lane] = (lanePressCount[lane] - 1).coerceAtLeast(0)
                    if (lanePressCount[lane] == 0) {
                        onLaneUp(lane)
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                for (lane in 0 until laneCount) {
                    if (lanePressCount[lane] > 0) {
                        lanePressCount[lane] = 0
                        onLaneUp(lane)
                    }
                }
                pointerToLane.clear()
                return true
            }
        }
        return false
    }

    private fun mapXToLane(x: Float, width: Float): Int {
        // Leave slight side padding matching the bottom piano deck geometry
        val deckLeft = width * 0.10f
        val deckRight = width * 0.90f
        val normalized = ((x - deckLeft) / (deckRight - deckLeft)).coerceIn(0f, 0.9999f)
        return (normalized * laneCount).toInt().coerceIn(0, laneCount - 1)
    }
}

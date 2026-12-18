package com.beatflow.game.model

enum class LaneMode(val laneCount: Int, val label: String) {
    FOUR(4, "4 LANES"),
    FIVE(5, "5 LANES");

    companion object {
        fun fromCount(count: Int): LaneMode = if (count == 5) FIVE else FOUR
    }
}

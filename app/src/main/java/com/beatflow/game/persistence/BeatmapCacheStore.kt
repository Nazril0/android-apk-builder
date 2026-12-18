package com.beatflow.game.persistence

import android.content.Context
import com.beatflow.game.model.AnalysisSource
import com.beatflow.game.model.AudioAnalysisResult
import com.beatflow.game.model.BeatEvent
import com.beatflow.game.model.BeatmapChart
import com.beatflow.game.model.Difficulty
import com.beatflow.game.model.LaneMode
import com.beatflow.game.model.NoteEvent
import com.beatflow.game.model.NoteType
import com.beatflow.game.model.OnsetEvent
import com.beatflow.game.model.TempoSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class BeatmapCacheStore(context: Context) {

    private val analysisDir = File(context.filesDir, "analysis_cache").apply { mkdirs() }
    private val chartsDir = File(context.filesDir, "beatmap_charts").apply { mkdirs() }
    val modelsDir = File(context.filesDir, "models").apply { mkdirs() }

    private fun safeKey(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)

    fun saveAnalysis(result: AudioAnalysisResult) {
        val file = File(analysisDir, "${safeKey(result.trackId)}.json")
        val root = JSONObject().apply {
            put("trackId", result.trackId)
            put("durationSec", result.durationSec.toDouble())
            put("sampleRate", result.sampleRate)
            put("analysisSource", result.analysisSource.name)
            put("averageBpm", result.averageBpm.toDouble())
            put("energyFps", result.energyFps.toDouble())
            put("overallConfidence", result.overallConfidence.toDouble())

            val beatsArr = JSONArray()
            for (b in result.beats) {
                beatsArr.put(JSONObject().apply {
                    put("t", b.timeSec.toDouble())
                    put("c", b.confidence.toDouble())
                    put("d", b.isDownbeat)
                })
            }
            put("beats", beatsArr)

            val onsetsArr = JSONArray()
            for (o in result.onsets) {
                onsetsArr.put(JSONObject().apply {
                    put("t", o.timeSec.toDouble())
                    put("s", o.strength.toDouble())
                    put("sc", o.spectralCentroid.toDouble())
                    put("l", o.lowEnergy.toDouble())
                    put("m", o.midEnergy.toDouble())
                    put("h", o.highEnergy.toDouble())
                })
            }
            put("onsets", onsetsArr)

            val tempoArr = JSONArray()
            for (seg in result.tempoSegments) {
                tempoArr.put(JSONObject().apply {
                    put("a", seg.startSec.toDouble())
                    put("b", seg.endSec.toDouble())
                    put("bpm", seg.bpm.toDouble())
                })
            }
            put("tempos", tempoArr)

            val peaksArr = JSONArray()
            for (p in result.waveformPeaks) peaksArr.put(p.toDouble())
            put("peaks", peaksArr)

            val energyArr = JSONArray()
            for (e in result.frameEnergy) energyArr.put(e.toDouble())
            put("energy", energyArr)
        }
        file.writeText(root.toString())
    }

    fun loadAnalysis(trackId: String): AudioAnalysisResult? {
        val file = File(analysisDir, "${safeKey(trackId)}.json")
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val sourceName = root.optString("analysisSource", AnalysisSource.DSP_SPECTRAL_FLUX.name)
            val source = runCatching { AnalysisSource.valueOf(sourceName) }
                .getOrDefault(AnalysisSource.DSP_SPECTRAL_FLUX)

            val beats = mutableListOf<BeatEvent>()
            val beatsArr = root.getJSONArray("beats")
            for (i in 0 until beatsArr.length()) {
                val obj = beatsArr.getJSONObject(i)
                beats.add(BeatEvent(obj.getDouble("t").toFloat(), obj.getDouble("c").toFloat(), obj.getBoolean("d")))
            }

            val onsets = mutableListOf<OnsetEvent>()
            val onsetsArr = root.getJSONArray("onsets")
            for (i in 0 until onsetsArr.length()) {
                val obj = onsetsArr.getJSONObject(i)
                onsets.add(
                    OnsetEvent(
                        timeSec = obj.getDouble("t").toFloat(),
                        strength = obj.getDouble("s").toFloat(),
                        spectralCentroid = obj.getDouble("sc").toFloat(),
                        lowEnergy = obj.getDouble("l").toFloat(),
                        midEnergy = obj.getDouble("m").toFloat(),
                        highEnergy = obj.getDouble("h").toFloat()
                    )
                )
            }

            val tempos = mutableListOf<TempoSegment>()
            val tempoArr = root.getJSONArray("tempos")
            for (i in 0 until tempoArr.length()) {
                val obj = tempoArr.getJSONObject(i)
                tempos.add(TempoSegment(obj.getDouble("a").toFloat(), obj.getDouble("b").toFloat(), obj.getDouble("bpm").toFloat()))
            }

            val peaksArr = root.getJSONArray("peaks")
            val peaks = FloatArray(peaksArr.length()) { peaksArr.getDouble(it).toFloat() }

            val energyArr = root.getJSONArray("energy")
            val energy = FloatArray(energyArr.length()) { energyArr.getDouble(it).toFloat() }

            AudioAnalysisResult(
                trackId = root.getString("trackId"),
                durationSec = root.getDouble("durationSec").toFloat(),
                sampleRate = root.getInt("sampleRate"),
                analysisSource = source,
                averageBpm = root.getDouble("averageBpm").toFloat(),
                beats = beats,
                onsets = onsets,
                tempoSegments = tempos,
                waveformPeaks = peaks,
                frameEnergy = energy,
                energyFps = root.optDouble("energyFps", 50.0).toFloat(),
                overallConfidence = root.optDouble("overallConfidence", 0.5).toFloat()
            )
        }.getOrNull()
    }

    fun saveChart(chart: BeatmapChart) {
        val file = chartFile(chart.trackId, chart.laneMode, chart.difficulty)
        val root = JSONObject().apply {
            put("trackId", chart.trackId)
            put("laneCount", chart.laneMode.laneCount)
            put("difficulty", chart.difficulty.name)
            put("isEdited", chart.isEdited)
            put("analysisSource", chart.analysisSource)
            put("averageBpm", chart.averageBpm.toDouble())
            put("updatedAtMs", chart.updatedAtMs)
            val notesArr = JSONArray()
            for (n in chart.notes) {
                notesArr.put(JSONObject().apply {
                    put("id", n.id)
                    put("t", n.timestampMs)
                    put("d", n.durationMs)
                    put("l", n.lane)
                    put("type", n.type.name)
                    put("c", n.confidence.toDouble())
                    put("e", n.energy.toDouble())
                })
            }
            put("notes", notesArr)
        }
        file.writeText(root.toString())
    }

    fun loadChart(trackId: String, laneMode: LaneMode, difficulty: Difficulty): BeatmapChart? {
        val file = chartFile(trackId, laneMode, difficulty)
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val notesArr = root.getJSONArray("notes")
            val notes = mutableListOf<NoteEvent>()
            for (i in 0 until notesArr.length()) {
                val obj = notesArr.getJSONObject(i)
                val typeName = obj.optString("type", NoteType.TAP.name)
                notes.add(
                    NoteEvent(
                        id = obj.getLong("id"),
                        timestampMs = obj.getLong("t"),
                        durationMs = obj.optLong("d", 0L),
                        lane = obj.getInt("l"),
                        type = runCatching { NoteType.valueOf(typeName) }.getOrDefault(NoteType.TAP),
                        confidence = obj.optDouble("c", 1.0).toFloat(),
                        energy = obj.optDouble("e", 1.0).toFloat()
                    )
                )
            }
            BeatmapChart(
                trackId = root.getString("trackId"),
                laneMode = LaneMode.fromCount(root.getInt("laneCount")),
                difficulty = Difficulty.valueOf(root.getString("difficulty")),
                notes = notes.sortedBy { it.timestampMs },
                isEdited = root.optBoolean("isEdited", false),
                analysisSource = root.optString("analysisSource", ""),
                averageBpm = root.optDouble("averageBpm", 0.0).toFloat(),
                updatedAtMs = root.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }.getOrNull()
    }

    private fun chartFile(trackId: String, laneMode: LaneMode, difficulty: Difficulty): File =
        File(chartsDir, "${safeKey(trackId)}_${laneMode.laneCount}k_${difficulty.name}.json")
}

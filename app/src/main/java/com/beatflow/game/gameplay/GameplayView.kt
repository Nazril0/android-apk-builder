package com.beatflow.game.gameplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.beatflow.game.audio.PlaybackEngine
import com.beatflow.game.audio.SfxEngine
import com.beatflow.game.model.AppSettings
import com.beatflow.game.model.BeatmapChart
import com.beatflow.game.model.GameSpeed
import com.beatflow.game.model.Judgment
import com.beatflow.game.model.NoteEvent
import com.beatflow.game.model.NoteType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Native SurfaceView perspective note highway renderer (no WebView).
 *
 * All note positions are derived directly from the single authoritative PlaybackEngine clock
 * in song-timeline milliseconds. Because PlaybackEngine applies pitch-preserving speed scaling
 * to the audio, notes and audio stay locked together across SLOW (0.50x) through SONIC (2.00x).
 */
class GameplayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback, Runnable {

    private val laneColors = intArrayOf(
        0xFF00E5FF.toInt(), // Electric Cyan
        0xFF8B5CF6.toInt(), // Violet
        0xFFE040FB.toInt(), // Magenta
        0xFF8B5CF6.toInt(), // Violet
        0xFF00E5FF.toInt()  // Electric Cyan
    )

    private var renderThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var paused = false

    private var chart: BeatmapChart? = null
    private var playbackEngine: PlaybackEngine? = null
    private var sfxEngine: SfxEngine? = null
    private var settings: AppSettings = AppSettings()
    private var gameSpeed: GameSpeed = GameSpeed.MEDIUM
    private var energyEnvelope: FloatArray = FloatArray(0)
    private var energyFps: Float = 20f

    private var laneCount = 4
    private var inputHandler: InputHandler? = null
    var scoreTracker: ScoreTracker? = null
        private set

    // Mutable runtime state for notes (pre-allocated parallel arrays for zero GC)
    private var notes: List<NoteEvent> = emptyList()
    private var noteState: ByteArray = ByteArray(0) // 0=pending, 1=holding, 2=hit, 3=missed
    private var holdEndMs: LongArray = LongArray(0)

    // Visual feedback state (zero allocations in draw loop)
    private val laneFlash = FloatArray(5)
    private val hitLineFlash = FloatArray(5)
    @Volatile private var activeJudgmentLabel = ""
    @Volatile private var activeJudgmentColor = Color.CYAN
    @Volatile private var activeJudgmentAlpha = 0f
    @Volatile private var activeJudgmentScale = 1f
    @Volatile private var comboPulse = 0f

    // Pre-allocated particle pool
    private val maxParticles = 96
    private val pActive = BooleanArray(maxParticles)
    private val pX = FloatArray(maxParticles)
    private val pY = FloatArray(maxParticles)
    private val pVx = FloatArray(maxParticles)
    private val pVy = FloatArray(maxParticles)
    private val pLife = FloatArray(maxParticles)
    private val pColor = IntArray(maxParticles)
    private val pSize = FloatArray(maxParticles)

    // Reusable paints & paths
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highwayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val noteCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hitLinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pianoKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    // Approach window in real-time wall milliseconds (constant visual reading feel regardless of speed)
    private val visualApproachWallMs = 1550.0

    // Callbacks
    var onHudUpdate: ((score: Int, combo: Int, accuracy: Double, progress: Float) -> Unit)? = null
    private var lastHudCallbackNs = 0L

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun configure(
        chart: BeatmapChart,
        playbackEngine: PlaybackEngine,
        sfxEngine: SfxEngine,
        settings: AppSettings,
        speed: GameSpeed,
        energyEnvelope: FloatArray = FloatArray(0),
        energyFps: Float = 20f
    ) {
        this.chart = chart
        this.notes = chart.notes
        this.laneCount = chart.laneMode.laneCount
        this.playbackEngine = playbackEngine
        this.sfxEngine = sfxEngine
        this.settings = settings
        this.gameSpeed = speed
        this.energyEnvelope = energyEnvelope
        this.energyFps = energyFps.coerceAtLeast(1f)

        this.noteState = ByteArray(notes.size)
        this.holdEndMs = LongArray(notes.size) { i -> notes[i].timestampMs + notes[i].durationMs }
        this.scoreTracker = ScoreTracker(notes.size)
        this.inputHandler = InputHandler(
            laneCount = laneCount,
            onLaneDown = { lane -> onLanePressed(lane) },
            onLaneUp = { lane -> onLaneReleased(lane) }
        )
        resetVisuals()
    }

    fun resetForRestart() {
        noteState.fill(0)
        scoreTracker = ScoreTracker(notes.size)
        resetVisuals()
    }

    private fun resetVisuals() {
        laneFlash.fill(0f)
        hitLineFlash.fill(0f)
        pActive.fill(false)
        activeJudgmentAlpha = 0f
        activeJudgmentLabel = ""
        comboPulse = 0f
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    private fun onLanePressed(lane: Int) {
        if (paused) return
        laneFlash[lane] = 1.0f
        val engine = playbackEngine ?: return
        val songMs = engine.getAuthoritativeSongTimeMs() + settings.inputCalibrationMs

        // Find closest pending note in this lane within judgment window
        var bestIdx = -1
        var bestAbsDelta = Long.MAX_VALUE
        for (i in notes.indices) {
            if (noteState[i] != 0.toByte()) continue
            val n = notes[i]
            if (n.lane != lane) continue
            val delta = n.timestampMs - songMs
            if (delta > Judgment.MISS.baseWindowMs) break // notes are sorted by timestamp
            val absD = abs(delta)
            if (absD <= Judgment.MISS.baseWindowMs && absD < bestAbsDelta) {
                bestAbsDelta = absD
                bestIdx = i
            }
        }

        if (bestIdx >= 0) {
            val judgment = Judgment.evaluate(bestAbsDelta) ?: Judgment.MISS
            val n = notes[bestIdx]
            if (n.type == NoteType.HOLD && n.durationMs > 0L && judgment.keepsCombo) {
                noteState[bestIdx] = 1 // actively holding
            } else {
                noteState[bestIdx] = if (judgment == Judgment.MISS) 3 else 2
            }
            registerFeedback(lane, judgment, n.type)
        }
    }

    private fun onLaneReleased(lane: Int) {
        if (paused) return
        val engine = playbackEngine ?: return
        val songMs = engine.getAuthoritativeSongTimeMs() + settings.inputCalibrationMs

        for (i in notes.indices) {
            if (noteState[i] != 1.toByte()) continue
            val n = notes[i]
            if (n.lane != lane) continue
            val remaining = holdEndMs[i] - songMs
            if (remaining <= 160L) {
                // Completed hold successfully
                noteState[i] = 2
                spawnHitParticles(lane, colorForLane(lane), 10)
            } else {
                // Released early -> partial complete or good
                noteState[i] = 2
            }
        }
    }

    private fun registerFeedback(lane: Int, judgment: Judgment, type: NoteType) {
        scoreTracker?.registerJudgment(judgment)
        activeJudgmentLabel = judgment.label
        activeJudgmentColor = judgment.colorHex
        activeJudgmentAlpha = 1.0f
        activeJudgmentScale = if (judgment == Judgment.PERFECT) 1.28f else 1.12f

        if (judgment.keepsCombo) {
            hitLineFlash[lane] = 1.0f
            comboPulse = 1.0f
            sfxEngine?.playHit()
            if (settings.hitEffectsEnabled) {
                val count = when {
                    type == NoteType.CHORD -> 14
                    judgment == Judgment.PERFECT -> 12
                    else -> 7
                }
                spawnHitParticles(lane, judgment.colorHex, count)
            }
        } else {
            sfxEngine?.playMiss()
        }
    }

    private fun spawnHitParticles(lane: Int, color: Int, count: Int) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val hitY = h * 0.77f
        val botLeft = w * 0.10f
        val botRight = w * 0.90f
        val laneW = (botRight - botLeft) / laneCount
        val cx = botLeft + laneW * (lane + 0.5f)
        val limit = settings.performanceTier.maxParticles

        var spawned = 0
        for (i in 0 until minOf(maxParticles, limit)) {
            if (pActive[i]) continue
            pActive[i] = true
            pX[i] = cx + (Random.nextFloat() - 0.5f) * laneW * 0.45f
            pY[i] = hitY
            val angle = -Math.PI * (0.15 + Random.nextDouble() * 0.70)
            val speed = 180f + Random.nextFloat() * 340f
            pVx[i] = (cos(angle) * speed).toFloat()
            pVy[i] = (sin(angle) * speed).toFloat()
            pLife[i] = 1.0f
            pColor[i] = color
            pSize[i] = 4f + Random.nextFloat() * 5f
            spawned++
            if (spawned >= count) break
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = inputHandler?.handleTouchEvent(event, width.toFloat()) ?: false
        return handled || super.onTouchEvent(event)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        running = true
        renderThread = Thread(this, "BeatflowRenderThread").apply { start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        runCatching { renderThread?.join(500L) }
        renderThread = null
    }

    override fun run() {
        var lastNs = System.nanoTime()
        while (running) {
            val nowNs = System.nanoTime()
            val dtSec = ((nowNs - lastNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
            lastNs = nowNs

            if (!paused) {
                updateSimulation(dtSec, nowNs)
            }

            val canvas: Canvas? = try {
                holder.lockCanvas()
            } catch (_: Exception) {
                null
            }
            if (canvas != null) {
                try {
                    drawFrame(canvas)
                } finally {
                    runCatching { holder.unlockCanvasAndPost(canvas) }
                }
            }
        }
    }

    private fun updateSimulation(dtSec: Float, nowNs: Long) {
        val engine = playbackEngine ?: return
        val songMs = engine.getAuthoritativeSongTimeMs() + settings.inputCalibrationMs

        // Detect missed notes past the late timing window
        for (i in notes.indices) {
            val st = noteState[i]
            if (st == 0.toByte()) {
                if (songMs - notes[i].timestampMs > Judgment.MISS.baseWindowMs) {
                    noteState[i] = 3
                    registerFeedback(notes[i].lane, Judgment.MISS, notes[i].type)
                }
            } else if (st == 1.toByte()) {
                if (songMs >= holdEndMs[i]) {
                    noteState[i] = 2
                    spawnHitParticles(notes[i].lane, colorForLane(notes[i].lane), 8)
                }
            }
        }

        // Decay flashes & animations
        val flashDecay = dtSec * 4.5f
        for (l in 0 until laneCount) {
            laneFlash[l] = (laneFlash[l] - flashDecay).coerceAtLeast(0f)
            hitLineFlash[l] = (hitLineFlash[l] - dtSec * 3.8f).coerceAtLeast(0f)
        }
        if (activeJudgmentAlpha > 0f) {
            activeJudgmentAlpha = (activeJudgmentAlpha - dtSec * 2.1f).coerceAtLeast(0f)
            activeJudgmentScale = 1f + (activeJudgmentScale - 1f) * (1f - dtSec * 8f).coerceAtLeast(0f)
        }
        if (comboPulse > 0f) {
            comboPulse = (comboPulse - dtSec * 5.0f).coerceAtLeast(0f)
        }

        // Update particle pool
        for (i in 0 until maxParticles) {
            if (!pActive[i]) continue
            pX[i] += pVx[i] * dtSec
            pY[i] += pVy[i] * dtSec
            pVy[i] += 540f * dtSec
            pLife[i] -= dtSec * 2.6f
            if (pLife[i] <= 0f) pActive[i] = false
        }

        // Throttle HUD updates to ~20 Hz so UI thread stays ultra-smooth
        if (nowNs - lastHudCallbackNs > 50_000_000L) {
            lastHudCallbackNs = nowNs
            val st = scoreTracker
            if (st != null) {
                val dur = engine.durationMs.coerceAtLeast(1L)
                val progress = (engine.getRawPositionMs().toFloat() / dur).coerceIn(0f, 1f)
                onHudUpdate?.invoke(st.score, st.combo, st.accuracyPercent(), progress)
            }
        }
    }

    private fun drawFrame(canvas: Canvas) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        val songMs = (playbackEngine?.getAuthoritativeSongTimeMs() ?: 0L) + settings.inputCalibrationMs

        val energy = sampleEnergy(songMs)

        // 1. Background (dark navy + reactive horizon pulse)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF05070D.toInt(), 0xFF0B1124.toInt(), 0xFF05070D.toInt()),
            floatArrayOf(0f, 0.25f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        val topY = h * 0.14f
        val hitY = h * 0.77f
        val topLeft = w * 0.34f
        val topRight = w * 0.66f
        val botLeft = w * 0.10f
        val botRight = w * 0.90f

        if (settings.backgroundEffectsEnabled) {
            drawReactiveBackground(canvas, w, h, topY, energy)
        }

        // 2. Perspective Highway Base
        path.reset()
        path.moveTo(topLeft, topY)
        path.lineTo(topRight, topY)
        path.lineTo(botRight, hitY)
        path.lineTo(botLeft, hitY)
        path.close()
        highwayPaint.color = 0xE6080D1B.toInt()
        canvas.drawPath(path, highwayPaint)

        // Subtle lane illumination on press/hit
        if (settings.laneEffectsEnabled) {
            for (lane in 0 until laneCount) {
                val f0 = lane.toFloat() / laneCount
                val f1 = (lane + 1).toFloat() / laneCount
                val flash = maxOf(laneFlash[lane], hitLineFlash[lane] * 0.85f)
                if (flash > 0.02f) {
                    val tx0 = lerp(topLeft, topRight, f0)
                    val tx1 = lerp(topLeft, topRight, f1)
                    val bx0 = lerp(botLeft, botRight, f0)
                    val bx1 = lerp(botLeft, botRight, f1)
                    path.reset()
                    path.moveTo(tx0, topY)
                    path.lineTo(tx1, topY)
                    path.lineTo(bx1, hitY)
                    path.lineTo(bx0, hitY)
                    path.close()
                    glowPaint.color = withAlpha(colorForLane(lane), (flash * 75).toInt())
                    canvas.drawPath(path, glowPaint)
                }
            }
        }

        // 3. Perspective Lane Dividers
        railPaint.strokeWidth = 2f
        for (i in 0..laneCount) {
            val f = i.toFloat() / laneCount
            val tx = lerp(topLeft, topRight, f)
            val bx = lerp(botLeft, botRight, f)
            railPaint.color = if (i == 0 || i == laneCount) 0xFF00E5FF.toInt() else 0x552E436E
            railPaint.strokeWidth = if (i == 0 || i == laneCount) 3.5f else 1.8f
            canvas.drawLine(tx, topY, bx, hitY, railPaint)
        }

        // Moving horizontal beat guide lines (synced to song timeline)
        val beatMs = (60_000.0 / (chart?.averageBpm?.takeIf { it > 30f } ?: 120f)).toLong()
        val approachSongMs = visualApproachWallMs * gameSpeed.multiplier
        if (beatMs > 150L) {
            val firstBeat = ((songMs / beatMs) * beatMs)
            var t = firstBeat
            railPaint.strokeWidth = 1.3f
            while (t <= songMs + approachSongMs) {
                val p = depthProgress(t - songMs, approachSongMs)
                if (p in 0f..1f) {
                    val y = lerp(topY, hitY, p)
                    val lx = lerp(topLeft, botLeft, p)
                    val rx = lerp(topRight, botRight, p)
                    railPaint.color = withAlpha(0xFF47639C.toInt(), (45 + 75 * p).toInt())
                    canvas.drawLine(lx, y, rx, y, railPaint)
                }
                t += beatMs
            }
        }

        // 4. Fixed Hit Line
        hitLinePaint.color = withAlpha(0xFF00E5FF.toInt(), (180 + 70 * energy).toInt())
        hitLinePaint.strokeWidth = 5f
        canvas.drawLine(botLeft, hitY, botRight, hitY, hitLinePaint)
        hitLinePaint.color = 0xFFFFFFFF.toInt()
        hitLinePaint.strokeWidth = 2f
        canvas.drawLine(botLeft, hitY, botRight, hitY, hitLinePaint)

        // 5. Render Notes (back-to-front in perspective)
        drawNotes(canvas, topY, hitY, topLeft, topRight, botLeft, botRight, songMs, approachSongMs)

        // 6. Bottom Touch-Friendly Piano Lane Buttons
        drawPianoButtons(canvas, h, hitY, botLeft, botRight)

        // 7. Hit Particles
        for (i in 0 until maxParticles) {
            if (!pActive[i]) continue
            glowPaint.color = withAlpha(pColor[i], (pLife[i] * 255).toInt().coerceIn(0, 255))
            canvas.drawCircle(pX[i], pY[i], pSize[i] * pLife[i], glowPaint)
        }

        // 8. Center Judgment & Animated Combo
        drawFeedbackOverlays(canvas, w, h)
    }

    private fun drawReactiveBackground(
        canvas: Canvas,
        w: Float,
        h: Float,
        horizonY: Float,
        energy: Float
    ) {
        glowPaint.color = withAlpha(0xFF00E5FF.toInt(), (18 + 48 * energy).toInt())
        canvas.drawRect(0f, horizonY - 4f - energy * 18f, w, horizonY + 4f + energy * 18f, glowPaint)

        // Subtle wing equalizer bars flanking the highway
        val bars = 12
        val maxBarH = h * (0.14f + 0.16f * energy)
        for (i in 0 until bars) {
            val phase = (i * 0.55f + (System.nanoTime() / 4e8).toFloat())
            val amp = (0.35f + 0.65f * abs(sin(phase))) * (0.4f + 0.6f * energy)
            val bh = maxBarH * amp
            val bxLeft = w * 0.03f + i * (w * 0.017f)
            val bxRight = w * 0.97f - i * (w * 0.017f)
            glowPaint.color = withAlpha(if (i % 2 == 0) 0xFF00E5FF.toInt() else 0xFF8B5CF6.toInt(), 52)
            canvas.drawRect(bxLeft, horizonY + h * 0.25f - bh * 0.5f, bxLeft + 6f, horizonY + h * 0.25f + bh * 0.5f, glowPaint)
            canvas.drawRect(bxRight - 6f, horizonY + h * 0.25f - bh * 0.5f, bxRight, horizonY + h * 0.25f + bh * 0.5f, glowPaint)
        }
    }

    private fun drawNotes(
        canvas: Canvas,
        topY: Float,
        hitY: Float,
        topLeft: Float,
        topRight: Float,
        botLeft: Float,
        botRight: Float,
        songMs: Long,
        approachSongMs: Double
    ) {
        val noteScale = settings.noteSizeScale
        for (i in notes.indices) {
            val st = noteState[i]
            if (st == 2.toByte() || st == 3.toByte()) continue
            val n = notes[i]
            val headDelta = n.timestampMs - songMs
            val tailDelta = (n.timestampMs + n.durationMs) - songMs

            if (headDelta > approachSongMs) break
            if (tailDelta < -Judgment.MISS.baseWindowMs) continue

            val laneColor = colorForLane(n.lane)
            val f0 = n.lane.toFloat() / laneCount
            val f1 = (n.lane + 1).toFloat() / laneCount

            // Hold ribbon tail
            if (n.type == NoteType.HOLD && n.durationMs > 0L) {
                val pHead = depthProgress(headDelta.coerceAtLeast(0L), approachSongMs)
                val pTail = depthProgress(tailDelta.coerceAtLeast(0L), approachSongMs)
                val yHead = lerp(topY, hitY, pHead)
                val yTail = lerp(topY, hitY, pTail)
                val pad = 0.20f
                val hf0 = f0 + (f1 - f0) * pad
                val hf1 = f1 - (f1 - f0) * pad
                val hx0 = lerp(lerp(topLeft, topRight, hf0), lerp(botLeft, botRight, hf0), pHead)
                val hx1 = lerp(lerp(topLeft, topRight, hf1), lerp(botLeft, botRight, hf1), pHead)
                val tx0 = lerp(lerp(topLeft, topRight, hf0), lerp(botLeft, botRight, hf0), pTail)
                val tx1 = lerp(lerp(topLeft, topRight, hf1), lerp(botLeft, botRight, hf1), pTail)

                path.reset()
                path.moveTo(tx0, yTail)
                path.lineTo(tx1, yTail)
                path.lineTo(hx1, yHead)
                path.lineTo(hx0, yHead)
                path.close()
                notePaint.color = withAlpha(laneColor, if (st == 1.toByte()) 220 else 145)
                canvas.drawPath(path, notePaint)
            }

            // Note head block
            val p = depthProgress(headDelta.coerceAtLeast(0L), approachSongMs)
            val y = lerp(topY, hitY, p)
            val lx = lerp(lerp(topLeft, topRight, f0), lerp(botLeft, botRight, f0), p)
            val rx = lerp(lerp(topLeft, topRight, f1), lerp(botLeft, botRight, f1), p)
            val padPx = (rx - lx) * 0.08f
            val halfH = (6f + 16f * p) * noteScale

            rect.set(lx + padPx, y - halfH, rx - padPx, y + halfH)

            // Outer neon halo
            glowPaint.color = withAlpha(
                if (n.type == NoteType.CHORD) 0xFFE040FB.toInt() else laneColor,
                (115 + 110 * p).toInt().coerceIn(0, 255)
            )
            canvas.drawRoundRect(
                rect.left - 3f, rect.top - 3f, rect.right + 3f, rect.bottom + 3f,
                8f, 8f, glowPaint
            )

            // Main body
            notePaint.color = if (n.type == NoteType.CHORD) 0xFFE040FB.toInt() else laneColor
            canvas.drawRoundRect(rect, 7f, 7f, notePaint)

            // Bright crisp top highlight bar (piano tile look)
            noteCorePaint.color = 0xE6FFFFFF.toInt()
            canvas.drawRoundRect(
                rect.left + 4f, rect.top + 3f, rect.right - 4f, rect.top + (rect.height() * 0.34f),
                4f, 4f, noteCorePaint
            )
        }
    }

    private fun drawPianoButtons(
        canvas: Canvas,
        h: Float,
        hitY: Float,
        botLeft: Float,
        botRight: Float
    ) {
        val deckTop = hitY + 6f
        val deckBot = h - 10f
        val laneW = (botRight - botLeft) / laneCount

        for (lane in 0 until laneCount) {
            val left = botLeft + lane * laneW + 4f
            val right = botLeft + (lane + 1) * laneW - 4f
            val pressed = inputHandler?.isLanePressed(lane) == true
            val flash = maxOf(laneFlash[lane], hitLineFlash[lane])
            val color = colorForLane(lane)

            rect.set(left, deckTop, right, deckBot)
            pianoKeyPaint.color = if (pressed) withAlpha(color, 185) else withAlpha(0xFF0E1629.toInt(), 235)
            canvas.drawRoundRect(rect, 10f, 10f, pianoKeyPaint)

            railPaint.strokeWidth = if (pressed) 4f else 2f
            railPaint.color = if (pressed || flash > 0.1f) color else withAlpha(color, 130)
            canvas.drawRoundRect(rect, 10f, 10f, railPaint)

            // Inner glowing key cap bar
            glowPaint.color = withAlpha(color, if (pressed) 245 else 95)
            canvas.drawRoundRect(left + 12f, deckTop + 10f, right - 12f, deckTop + 20f, 5f, 5f, glowPaint)
        }
    }

    private fun drawFeedbackOverlays(canvas: Canvas, w: Float, h: Float) {
        val st = scoreTracker ?: return
        val cx = w * 0.5f

        if (st.combo >= 2) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textSize = (36f + comboPulse * 12f)
            textPaint.color = withAlpha(0xFF00E5FF.toInt(), 225)
            canvas.drawText("${st.combo}", cx, h * 0.34f, textPaint)

            textPaint.textSize = 14f
            textPaint.color = 0xAA99A8C7.toInt()
            canvas.drawText("COMBO", cx, h * 0.375f, textPaint)
        }

        if (activeJudgmentAlpha > 0.02f && activeJudgmentLabel.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textSize = 30f * activeJudgmentScale
            textPaint.color = withAlpha(activeJudgmentColor, (activeJudgmentAlpha * 255).toInt())
            canvas.drawText(activeJudgmentLabel, cx, h * 0.45f, textPaint)
        }
    }

    /**
     * Nonlinear perspective curve so notes accelerate visually toward the hit line
     * while remaining mathematically exact at delta=0 (hit line) and delta=approach (horizon).
     */
    private fun depthProgress(deltaSongMs: Long, approachSongMs: Double): Float {
        val linear = (1.0 - (deltaSongMs / approachSongMs)).coerceIn(0.0, 1.15)
        return (linear * linear).toFloat()
    }

    private fun sampleEnergy(songMs: Long): Float {
        if (energyEnvelope.isEmpty()) return 0.25f
        val idx = ((songMs / 1000f) * energyFps).toInt().coerceIn(0, energyEnvelope.size - 1)
        return energyEnvelope[idx]
    }

    private fun colorForLane(lane: Int): Int = laneColors[lane.coerceIn(0, laneColors.lastIndex)]

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}

package com.example.pianotiles

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

class GameView(context: Context) : View(context) {
    var audio: AudioOut? = null
    var onExit: (() -> Unit)? = null
    var onResult: ((songIndex: Int, tiles: Int) -> Unit)? = null

    private enum class State { IDLE, LOADING, READY, PLAYING, LOST, WON }
    private var state = State.IDLE
    private var song: Song? = null
    private var index = 0
    private var speedMul = 1f
    private var clips: Array<ShortArray> = emptyArray()
    // Positions are in rows, counted upwards from the bottom of the screen.
    private var start = FloatArray(0)
    private var len = FloatArray(0)
    private var held = FloatArray(0)
    private var cols = IntArray(0)
    private var next = 0
    private var tapTime = LongArray(0)
    private var bg: Shader? = null
    private var ink: Shader? = null
    private var bonus = 0
    private var scroll = 0f
    private var holdIdx = -1
    private var holdPointer = -1
    private var holdY = 0f
    private var lastNs = 0L
    private var endTime = 0f
    private var wrong: RectF? = null
    private var best = 0
    private var token = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val retry = RectF()
    private val menu = RectF()

    fun start(i: Int, s: Song, speed: Float, bestSoFar: Int) {
        index = i; song = s; speedMul = speed; best = bestSoFar
        state = State.LOADING
        val mine = ++token
        // Hold only where the score itself holds or rests: nothing else starts for
        // at least two beats and twice the piece's usual note spacing.
        val usual = s.notes.map { it.dur }.sorted()[s.notes.size / 2]
        val long = maxOf(2f, usual * 2)
        val lengths = FloatArray(s.notes.size) {
            val d = s.notes[it].dur
            if (d >= long * 2) 3f else if (d >= long) 2f else 1f
        }
        Thread {
            // One buffer per distinct note, so long pieces don't run out of memory.
            val local = HashMap<Int, ShortArray>()
            val built = Array(s.notes.size) {
                val midi = s.notes[it].midi
                val beats = if (lengths[it] > 1f) 3f else 1f
                local.getOrPut(midi * 10 + beats.toInt()) { NoteBank.get(midi, beats) }
            }
            post {
                if (mine == token) {
                    clips = built
                    len = lengths
                    reset()
                }
            }
        }.start()
        invalidate()
    }

    fun stop() {
        token++
        state = State.IDLE
    }

    private fun reset() {
        val n = clips.size
        start = FloatArray(n)
        for (i in 1 until n) start[i] = start[i - 1] + len[i - 1]
        held = FloatArray(n)
        tapTime = LongArray(n)
        // Never the same column twice in a row.
        cols = IntArray(n)
        var c = Random.nextInt(4)
        for (i in 0 until n) {
            cols[i] = c
            c = (c + 1 + Random.nextInt(3)) % 4
        }
        next = 0; bonus = 0; scroll = 0f; holdIdx = -1; wrong = null; endTime = 0f
        state = State.READY
        lastNs = System.nanoTime()
        invalidate()
    }

    private fun tileRect(col: Int, from: Float, length: Float): RectF {
        val rowH = height / 4f
        val colW = width / 4f
        val bottom = height - (from - scroll) * rowH
        return RectF(col * colW + 3, bottom - length * rowH + 3, (col + 1) * colW - 3, bottom - 3)
    }

    private fun finish(won: Boolean) {
        state = if (won) State.WON else State.LOST
        holdIdx = -1
        endTime = 0f
        if (!won) audio?.play(NoteBank.errorClip())
        onResult?.invoke(index, next)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> tap(e.getX(i), e.getY(i), e.getPointerId(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                if (e.getPointerId(i) == holdPointer) holdIdx = -1
            MotionEvent.ACTION_CANCEL -> holdIdx = -1
        }
        return true
    }

    private fun tap(x: Float, y: Float, pointer: Int) {
        if (state == State.LOST || state == State.WON) {
            if (endTime < 0.9f) return
            if (retry.contains(x, y)) reset() else if (menu.contains(x, y)) onExit?.invoke()
            return
        }
        if (state != State.READY && state != State.PLAYING) return
        val u = scroll + (height - y) / (height / 4f)
        val col = (x / (width / 4f)).toInt().coerceIn(0, 3)
        var i = maxOf(0, next - 4)
        while (i < start.size && u >= start[i] + len[i]) i++
        if (i < next || i >= start.size) return
        if (i == next && cols[i] == col) {
            audio?.play(clips[i])
            tapTime[i] = System.nanoTime()
            next++
            state = State.PLAYING
            if (len[i] > 1f) {
                holdIdx = i; holdPointer = pointer; holdY = y
            }
        } else if (cols[i] != col && state == State.PLAYING) {
            wrong = tileRect(col, start[i], 1f)
            finish(false)
        }
    }

    private fun update(dt: Float) {
        if (state == State.LOST || state == State.WON) endTime += dt
        if (state != State.PLAYING) return
        val n = start.size
        // Gentle ramp: full speed only near the end of a long piece (at least 400 tiles).
        scroll += (2.0f + 3.0f * minOf(1f, next / maxOf(400f, n.toFloat()))) * speedMul * dt
        val h = holdIdx
        if (h >= 0) {
            held[h] = (scroll + (height - holdY) / (height / 4f) - start[h]).coerceIn(0f, len[h])
            if (held[h] >= len[h] - 0.2f) {
                held[h] = len[h]
                bonus += 2
                holdIdx = -1
            }
        }
        if (next < n && scroll - start[next] >= len[next]) {
            scroll = start[next]
            wrong = tileRect(cols[next], start[next], len[next])
            finish(false)
        } else if (next >= n && holdIdx < 0) finish(true)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bg = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFFF8F9FF.toInt(), 0xFFDCE1F8.toInt(), Shader.TileMode.CLAMP)
        ink = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF363D70.toInt(), 0xFF101226.toInt(), Shader.TileMode.CLAMP)
    }

    private fun text(c: Canvas, s: String, y: Float, size: Float, color: Int) {
        paint.color = color
        paint.textSize = width * size
        c.drawText(s, width / 2f, y, paint)
    }

    private fun box(c: Canvas, r: RectF, color: Int, radius: Float = width * 0.035f, shader: Shader? = null) {
        paint.color = color
        paint.shader = shader
        c.drawRoundRect(r, radius, radius, paint)
        paint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = now
        val w = width.toFloat()
        val h = height.toFloat()
        box(canvas, RectF(0f, 0f, w, h), Color.BLACK, 0f, bg)
        if (state == State.IDLE) return
        val wave = sin((now / 1_000_000L % 100_000L) / 160f)
        if (state == State.LOADING) {
            for (k in 0..2) {
                paint.color = 0xFF363D70.toInt()
                val bounce = sin((now / 1_000_000L % 100_000L) / 160f - k * 0.9f)
                canvas.drawCircle(w / 2 + (k - 1) * w * 0.08f, h / 2 - bounce * w * 0.02f, w * 0.022f, paint)
            }
            text(canvas, song?.title ?: "", h * 0.58f, 0.045f, 0xFF363D70.toInt())
            postInvalidateOnAnimation()
            return
        }
        update(dt)
        paint.color = 0x22363D70
        for (k in 1..3) canvas.drawRect(w * k / 4 - 1, 0f, w * k / 4 + 1, h, paint)

        val gap = w * 0.01f
        var i = maxOf(0, next - 8)
        while (i < start.size && start[i] < scroll + 4) {
            val r = tileRect(cols[i], start[i], len[i])
            r.inset(gap, 2f)
            if (i < next && i != holdIdx) {
                // A tapped tile flashes teal, shrinks a little and settles into a faint ghost.
                val t = ((now - tapTime[i]) / 2.5e8f).coerceIn(0f, 1f)
                r.inset(gap * 2 * t, gap * 2 * t)
                box(canvas, r, ((210 - 170 * t).toInt() shl 24) or 0x2DD4BF)
            } else {
                box(canvas, r, Color.BLACK, shader = ink)
                val cx = r.centerX()
                if (len[i] > 1f) {
                    val base = r.bottom - h / 8
                    box(canvas, RectF(cx - w * 0.008f, r.top + w * 0.04f, cx + w * 0.008f, base), 0x665EEAD4, w * 0.008f)
                    if (held[i] > 0f) {
                        val done = tileRect(cols[i], start[i], held[i])
                        done.inset(gap, 2f)
                        box(canvas, done, 0xCC2DD4BF.toInt())
                        paint.color = 0x88FFFFFF.toInt()
                        canvas.drawCircle(cx, done.top, w * (0.035f + 0.008f * wave), paint)
                    } else {
                        paint.color = 0xFF5EEAD4.toInt()
                        canvas.drawCircle(cx, base, w * 0.04f, paint)
                    }
                }
                if (i == 0 && state == State.READY) text2(canvas, "TAP", cx, r.centerY() + w * 0.025f, 0.07f + 0.004f * wave)
            }
            i++
        }
        wrong?.let {
            if (endTime > 0.5f || sin(endTime * 25f) > -0.3f) box(canvas, it, 0xFFF43F5E.toInt())
        }

        // Progress bar, then the score on a soft pill so it stays readable over tiles.
        box(canvas, RectF(w * 0.05f, h * 0.012f, w * 0.95f, h * 0.02f), 0x33363D70, h * 0.004f)
        val done = next / maxOf(1f, start.size.toFloat())
        box(canvas, RectF(w * 0.05f, h * 0.012f, w * (0.05f + 0.9f * done), h * 0.02f), 0xFF14B8A6.toInt(), h * 0.004f)
        val pop = if (next > 0) 1f - ((now - tapTime[next - 1]) / 1.6e8f).coerceIn(0f, 1f) else 0f
        box(canvas, RectF(w * 0.35f, h * 0.035f, w * 0.65f, h * 0.11f), 0xE6FFFFFF.toInt(), h * 0.04f)
        text(canvas, "${next + bonus}", h * 0.072f + w * 0.033f, 0.095f * (1f + 0.18f * pop), 0xFF1E2250.toInt())

        if (state == State.READY) {
            box(canvas, RectF(w * 0.08f, h * 0.14f, w * 0.92f, h * 0.25f), 0xF2FFFFFF.toInt())
            text(canvas, song?.title ?: "", h * 0.19f, 0.048f, 0xFF1E2250.toInt())
            text(canvas, "Tap to start · hold the long tiles", h * 0.225f, 0.035f, 0xFF6B7194.toInt())
        }
        if ((state == State.LOST || state == State.WON) && endTime > 0.5f) drawResult(canvas, w, h)
        postInvalidateOnAnimation()
    }

    private fun text2(c: Canvas, s: String, x: Float, y: Float, size: Float) {
        paint.color = Color.WHITE
        paint.textSize = width * size
        c.drawText(s, x, y, paint)
    }

    private fun drawResult(canvas: Canvas, w: Float, h: Float) {
        val p = ((endTime - 0.5f) / 0.35f).coerceIn(0f, 1f)
        val ease = 1f - (1f - p) * (1f - p) * (1f - p)
        canvas.drawColor(((170 * ease).toInt() shl 24) or 0x0F1226)
        canvas.save()
        canvas.translate(0f, (1f - ease) * h * 0.3f)
        box(canvas, RectF(w * 0.08f, h * 0.23f, w * 0.92f, h * 0.80f), Color.WHITE, w * 0.07f)
        val navy = 0xFF1E2250.toInt()
        val grey = 0xFF6B7194.toInt()
        text(canvas, if (state == State.WON) "Song complete!" else "Game over", h * 0.31f, 0.075f, navy)
        text(canvas, song?.title ?: "", h * 0.355f, 0.038f, grey)
        text(canvas, "${next + bonus}", h * 0.47f, 0.17f, 0xFF14B8A6.toInt())
        text(canvas, "${next * 100 / maxOf(1, start.size)}% of the piece", h * 0.515f, 0.04f, navy)
        text(canvas, "Hold bonus +$bonus · Best ${maxOf(best, next)} tiles", h * 0.555f, 0.035f, grey)
        retry.set(w * 0.18f, h * 0.61f, w * 0.82f, h * 0.68f)
        menu.set(w * 0.18f, h * 0.70f, w * 0.82f, h * 0.77f)
        box(canvas, retry, 0xFF14B8A6.toInt(), h * 0.035f)
        box(canvas, menu, 0xFFEEF0FA.toInt(), h * 0.035f)
        text(canvas, "Retry", retry.centerY() + w * 0.018f, 0.05f, Color.WHITE)
        text(canvas, "Menu", menu.centerY() + w * 0.018f, 0.05f, navy)
        canvas.restore()
    }
}

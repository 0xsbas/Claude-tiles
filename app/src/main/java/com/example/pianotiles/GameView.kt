package com.example.pianotiles

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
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
        // Hold tiles: on notes longer than usual, and at least one every 18 tiles.
        val usual = s.notes.map { it.dur }.sorted()[s.notes.size / 2]
        var last = 0
        val lengths = FloatArray(s.notes.size) { k ->
            val d = s.notes[k].dur
            if ((d > usual && k - last >= 6) || k - last >= 18) {
                last = k
                if (d >= usual * 3) 3f else 2f
            } else 1f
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

    private fun text(c: Canvas, s: String, y: Float, size: Float, color: Int) {
        paint.color = color
        paint.textSize = width * size
        c.drawText(s, width / 2f, y, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = now
        canvas.drawColor(Color.WHITE)
        if (state == State.IDLE) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (state == State.LOADING) {
            text(canvas, "Loading…", h / 2, 0.06f, Color.GRAY)
            return
        }
        update(dt)
        paint.color = Color.LTGRAY
        for (k in 1..3) canvas.drawLine(w * k / 4, 0f, w * k / 4, h, paint)

        var i = maxOf(0, next - 8)
        while (i < start.size && start[i] < scroll + 4) {
            val r = tileRect(cols[i], start[i], len[i])
            paint.color = if (i < next && i != holdIdx) 0xFFC9CED3.toInt() else 0xFF14181D.toInt()
            canvas.drawRect(r, paint)
            if (len[i] > 1f) {
                // Guide line and ring mark a hold tile; teal fill shows how far it was held.
                paint.color = 0xFF4DD0B8.toInt()
                if (held[i] > 0f) canvas.drawRect(tileRect(cols[i], start[i], held[i]), paint)
                else {
                    val cy = r.bottom - h / 8
                    canvas.drawRect(r.centerX() - 4, r.top + 30, r.centerX() + 4, cy, paint)
                    canvas.drawCircle(r.centerX(), cy, w * 0.045f, paint)
                }
            }
            i++
        }
        wrong?.let {
            paint.color = 0xFFE53935.toInt()
            canvas.drawRect(it, paint)
        }
        text(canvas, "${next + bonus}", h * 0.11f, 0.13f, 0xCC1E88E5.toInt())
        paint.color = 0xFF26A69A.toInt()
        canvas.drawRect(0f, 0f, w * next / maxOf(1, start.size), h * 0.008f, paint)
        if (state == State.READY) text(canvas, "Tap to start. Hold the long tiles.", h * 0.17f, 0.045f, Color.GRAY)

        if ((state == State.LOST || state == State.WON) && endTime > 0.5f) {
            canvas.drawColor(0xDD101418.toInt())
            text(canvas, if (state == State.WON) "Song complete!" else "Game over", h * 0.30f, 0.09f, Color.WHITE)
            text(canvas, song?.title ?: "", h * 0.36f, 0.045f, Color.LTGRAY)
            text(canvas, "$next / ${start.size} tiles", h * 0.46f, 0.07f, Color.WHITE)
            text(canvas, "Hold bonus +$bonus · Best ${maxOf(best, next)}", h * 0.52f, 0.045f, 0xFF4DD0B8.toInt())
            retry.set(w * 0.19f, h * 0.60f, w * 0.81f, h * 0.68f)
            menu.set(w * 0.19f, h * 0.71f, w * 0.81f, h * 0.79f)
            paint.color = 0xFF26A69A.toInt()
            canvas.drawRect(retry, paint)
            paint.color = 0xFF2A323B.toInt()
            canvas.drawRect(menu, paint)
            text(canvas, "Retry", h * 0.652f, 0.05f, Color.WHITE)
            text(canvas, "Menu", h * 0.762f, 0.05f, Color.WHITE)
        }
        postInvalidateOnAnimation()
    }
}

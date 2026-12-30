package com.example.pianotiles

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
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
    private class Pop(val x: Float, val y: Float, val born: Long)
    private var extras: Array<List<Pair<Float, ShortArray>>> = emptyArray()
    private val pending = ArrayList<Pair<Float, ShortArray>>()
    private val pops = ArrayList<Pop>()
    private var holdX = 0f
    private val matrix = Matrix()
    // Each song has its own family of three top/bottom colour pairs that it drifts through.
    private val schemes = arrayOf(
        intArrayOf(0xFF9F86F5.toInt(), 0xFF1B1F5E.toInt(), 0xFF7E9BFF.toInt(), 0xFF1E1A6B.toInt(), 0xFFB57BEA.toInt(), 0xFF2C1257.toInt()),
        intArrayOf(0xFFF2955C.toInt(), 0xFF6E1C45.toInt(), 0xFFEE6B6E.toInt(), 0xFF4C1650.toInt(), 0xFFE0A33B.toInt(), 0xFF7A2E1D.toInt()),
        intArrayOf(0xFF2FB7C4.toInt(), 0xFF0B3F55.toInt(), 0xFF4C9BF0.toInt(), 0xFF142A6E.toInt(), 0xFF35B89A.toInt(), 0xFF0E2F52.toInt()),
        intArrayOf(0xFF5DBB63.toInt(), 0xFF124230.toInt(), 0xFF34B38A.toInt(), 0xFF0D3B45.toInt(), 0xFF8DAA3C.toInt(), 0xFF2E3B14.toInt()),
        intArrayOf(0xFFF0679E.toInt(), 0xFF4A1248.toInt(), 0xFFE2557A.toInt(), 0xFF5E0F2B.toInt(), 0xFFC65BD0.toInt(), 0xFF3B1470.toInt()),
        intArrayOf(0xFFF08C3A.toInt(), 0xFF6B1620.toInt(), 0xFFE55B4D.toInt(), 0xFF47102F.toInt(), 0xFFD9777F.toInt(), 0xFF571A33.toInt()),
        intArrayOf(0xFF4FC3E8.toInt(), 0xFF101B4A.toInt(), 0xFF6F8CF5.toInt(), 0xFF131238.toInt(), 0xFFA08BE8.toInt(), 0xFF1D1B3C.toInt())
    )
    private var holdVoice: AudioOut.Voice? = null

    /** Ends a hold early and damps its note. */
    private fun letGo() {
        if (holdIdx >= 0) holdVoice?.damped = true
        holdIdx = -1
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
    private val ink = 0xFF2B2440.toInt()
    private val coral = 0xFFFF6B6B.toInt()
    private val mustard = 0xFFFFC145.toInt()
    private val teal = 0xFF2EC4B6.toInt()
    private val violet = 0xFF7B61FF.toInt()
    private val cream = 0xFFFFF3E0.toInt()
    private val grey = 0xFF7A7291.toInt()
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
        val pulse = s.notes.filter { !it.hold }.map { it.dur }.sorted().let { if (it.isEmpty()) 1f else it[it.size / 2] }
        val lengths = FloatArray(s.notes.size) {
            val n = s.notes[it]
            if (n.hold) (n.dur / pulse).coerceIn(2f, 4f) else 1f
        }
        Thread {
            val local = HashMap<Int, ShortArray>()
            fun clip(midi: Int, beats: Float) = local.getOrPut(midi * 10 + beats.toInt()) { NoteBank.get(midi, beats) }
            val built = Array(s.notes.size) { clip(s.notes[it].midi, if (s.notes[it].hold) 3f else 1f) }
            val under = Array(s.notes.size) { k -> s.notes[k].extras.map { it.first to clip(it.second, 1f) } }
            post {
                if (mine == token) {
                    clips = built
                    extras = under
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
        pending.clear()
        pops.clear()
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
                if (e.getPointerId(i) == holdPointer) letGo()
            MotionEvent.ACTION_CANCEL -> letGo()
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
            val voice = audio?.play(clips[i])
            tapTime[i] = System.nanoTime()
            next++
            // The accompaniment under a held note plays on by itself, so the music never stalls.
            pending.clear()
            extras[i].forEach { pending.add(scroll + it.first * len[i] to it.second) }
            pops.add(Pop(x, y, System.nanoTime()))
            holdX = x
            state = State.PLAYING
            if (len[i] > 1f) {
                holdIdx = i; holdPointer = pointer; holdY = y; holdVoice = voice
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
        while (pending.isNotEmpty() && scroll >= pending[0].first) {
            audio?.play(pending.removeAt(0).second)
            if (holdIdx >= 0) pops.add(Pop(holdX, holdY, System.nanoTime()))
        }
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
        } else if (next >= n && holdIdx < 0 && pending.isEmpty()) finish(true)
    }

    private fun text(c: Canvas, s: String, y: Float, size: Float, color: Int, x: Float = width / 2f) {
        paint.color = color
        paint.textSize = width * size
        c.drawText(s, x, y, paint)
    }

    /** A rounded block with a darker bottom lip, like a real key. */
    private fun chunky(c: Canvas, r: RectF, face: Int, lip: Int, depth: Float = width * 0.022f, shader: Shader? = null) {
        val rad = width * 0.045f
        paint.color = lip
        c.drawRoundRect(r.left, r.top + depth, r.right, r.bottom, rad, rad, paint)
        paint.color = face
        paint.shader = shader
        c.drawRoundRect(r.left, r.top, r.right, r.bottom - depth, rad, rad, paint)
        paint.shader = null
    }

    private fun star(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val path = Path()
        for (k in 0..9) {
            val a = Math.PI * (k / 5.0 - 0.5)
            val d = if (k % 2 == 0) r else r * 0.5f
            val px = x + (cos(a) * d).toFloat()
            val py = y + (sin(a) * d).toFloat()
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        paint.color = color
        c.drawPath(path, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = now
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(cream)
        if (state == State.IDLE) return
        val clock = (now / 1_000_000L % 100_000L) / 160f
        val hues = intArrayOf(coral, mustard, teal, violet)
        if (state == State.LOADING) {
            for (k in 0..3) {
                paint.color = hues[k]
                canvas.drawCircle(w / 2 + (k - 1.5f) * w * 0.09f, h / 2 - sin(clock - k * 0.8f) * w * 0.035f, w * 0.03f, paint)
            }
            text(canvas, "Tuning up…", h * 0.59f, 0.05f, ink)
            postInvalidateOnAnimation()
            return
        }
        update(dt)
        val stage = next / 120f
        val a = stage.toInt()
        val scheme = schemes[index % schemes.size]
        val p = a % 3 * 2
        val q = (a + 1) % 3 * 2
        val hi = mix(scheme[p], scheme[q], stage - a)
        val lo = mix(scheme[p + 1], scheme[q + 1], stage - a)
        canvas.drawColor(0xFFFCFBF9.toInt()) // the same clean, light backdrop for every song
        val tileShader = LinearGradient(0f, 0f, 0f, 1f, hi, lo, Shader.TileMode.CLAMP)
        paint.color = 0x09000000
        canvas.drawRect(w * 0.25f, 0f, w * 0.5f, h, paint)
        canvas.drawRect(w * 0.75f, 0f, w, h, paint)

        val gap = w * 0.012f
        var i = maxOf(0, next - 8)
        while (i < start.size && start[i] < scroll + 4) {
            val r = tileRect(cols[i], start[i], len[i])
            r.inset(gap, 2f)
            val cx = r.centerX()
            val long = len[i] > 1f
            if (i < next && i != holdIdx) {
                // Pressed keys sink and fade away.
                val t = ((now - tapTime[i]) / 3e8f).coerceIn(0f, 1f)
                r.top += w * 0.022f * t
                chunky(canvas, r, ((220 - 180 * t).toInt() shl 24) or (hi and 0xFFFFFF), 0x22000000, w * 0.006f)
            } else {
                matrix.setScale(1f, r.height())
                matrix.postTranslate(0f, r.top)
                tileShader.setLocalMatrix(matrix)
                chunky(canvas, r, Color.BLACK, mix(lo, Color.BLACK, 0.45f), shader = tileShader)
                paint.color = 0x26FFFFFF
                canvas.drawRoundRect(r.left + w * 0.03f, r.top + w * 0.025f, r.right - w * 0.03f, r.top + w * 0.045f, w, w, paint)
                if (long) {
                    val base = r.bottom - h / 9
                    paint.color = 0xB3FFFFFF.toInt()
                    canvas.drawRoundRect(cx - w * 0.007f, r.top + w * 0.08f, cx + w * 0.007f, base, w, w, paint)
                    if (held[i] > 0f) {
                        val done = tileRect(cols[i], start[i], held[i])
                        done.inset(gap, 2f)
                        chunky(canvas, done, 0x73FFFFFF, 0x00000000)
                        paint.color = Color.WHITE
                        canvas.drawCircle(cx, done.top, w * (0.04f + 0.008f * sin(clock * 1.5f)), paint)
                    } else {
                        paint.color = Color.WHITE
                        canvas.drawCircle(cx, base, w * 0.055f, paint)
                        text(canvas, "♪", base + w * 0.022f, 0.065f, lo, cx)
                    }
                }
                if (i == 0 && state == State.READY) text(canvas, "TAP", r.centerY() + w * 0.025f, 0.07f + 0.005f * sin(clock), Color.WHITE, cx)
            }
            i++
        }
        wrong?.let {
            val shake = sin(endTime * 60f) * w * 0.025f * maxOf(0f, 1f - endTime * 2)
            chunky(canvas, RectF(it.left + shake, it.top, it.right + shake, it.bottom), 0xFFE5383B.toInt(), 0xFF9E1F22.toInt())
        }

        pops.removeAll { now - it.born > 600_000_000L }
        for ((k, p) in pops.withIndex()) {
            val t = ((now - p.born) / 6e8f).coerceIn(0f, 1f)
            val color = ((255 * (1 - t)).toInt() shl 24) or (hues[(k + next) % 4] and 0xFFFFFF)
            text(canvas, "♪", p.y - t * w * 0.22f, 0.09f, color, p.x + sin(t * 6f) * w * 0.02f)
        }

        chunky(canvas, RectF(w * 0.06f, h * 0.012f, w * 0.94f, h * 0.03f), Color.WHITE, 0x332B2440, h * 0.003f)
        paint.color = mix(hi, lo, 0.35f)
        canvas.drawRoundRect(w * 0.065f, h * 0.0145f, w * (0.065f + 0.87f * next / maxOf(1, start.size)), h * 0.0245f, w, w, paint)
        val pop = if (next > 0) 1f - ((now - tapTime[next - 1]) / 1.6e8f).coerceIn(0f, 1f) else 0f
        chunky(canvas, RectF(w * 0.36f, h * 0.042f, w * 0.64f, h * 0.118f), Color.WHITE, 0xFFD9CDB8.toInt())
        text(canvas, "${next + bonus}", h * 0.075f + w * 0.033f, 0.095f * (1f + 0.2f * pop), ink)
        if (state == State.PLAYING && next >= 50 && next % 50 < 5) {
            val words = arrayOf("Nice!", "Lovely!", "Bravo!", "Encore!")
            text(canvas, words[(next / 50 - 1) % 4], h * 0.17f, 0.085f, hues[(next / 50) % 4])
        }
        if (state == State.READY) {
            chunky(canvas, RectF(w * 0.07f, h * 0.15f, w * 0.93f, h * 0.27f), Color.WHITE, violet)
            text(canvas, song?.title ?: "", h * 0.202f, 0.048f, ink)
            text(canvas, "Tap tiles  ·  hold the lined ones", h * 0.242f, 0.038f, grey)
        }
        if ((state == State.LOST || state == State.WON) && endTime > 0.5f) drawResult(canvas, w, h)
        postInvalidateOnAnimation()
    }

    private fun drawResult(canvas: Canvas, w: Float, h: Float) {
        val p = ((endTime - 0.5f) / 0.35f).coerceIn(0f, 1f)
        val ease = 1f - (1f - p) * (1f - p) * (1f - p)
        canvas.drawColor(((165 * ease).toInt() shl 24) or 0x2B2440)
        canvas.save()
        canvas.translate(0f, (1f - ease) * h * 0.3f)
        chunky(canvas, RectF(w * 0.08f, h * 0.21f, w * 0.92f, h * 0.81f), cream, violet, w * 0.035f)
        val percent = next * 100 / maxOf(1, start.size)
        text(canvas, if (state == State.WON) "Bravo!" else "Oops!", h * 0.285f, 0.11f, ink)
        text(canvas, song?.title ?: "", h * 0.325f, 0.038f, grey)
        // Up to three stars, popping in one after another.
        val earned = if (percent >= 100) 3 else if (percent >= 60) 2 else if (percent >= 25) 1 else 0
        for (k in 0..2) {
            val t = ((endTime - 0.85f - k * 0.18f) / 0.25f).coerceIn(0f, 1f)
            val x = w / 2 + (k - 1) * w * 0.21f
            val y = h * 0.39f - if (k == 1) w * 0.03f else 0f
            star(canvas, x, y, w * 0.085f, 0x22000000)
            if (k < earned && t > 0f) star(canvas, x, y, w * 0.085f * (t + 0.35f * sin(t * 3.1416f)), mustard)
        }
        text(canvas, "${next + bonus}", h * 0.50f, 0.16f, coral)
        text(canvas, "$percent% of the piece  ·  hold bonus +$bonus", h * 0.54f, 0.035f, ink)
        text(canvas, "Best: ${maxOf(best, next)} tiles", h * 0.575f, 0.035f, grey)
        retry.set(w * 0.17f, h * 0.61f, w * 0.83f, h * 0.69f)
        menu.set(w * 0.17f, h * 0.71f, w * 0.83f, h * 0.78f)
        chunky(canvas, retry, teal, 0xFF1D8F85.toInt())
        chunky(canvas, menu, Color.WHITE, 0xFFD9CDB8.toInt())
        text(canvas, "Play again", retry.centerY() + w * 0.012f, 0.052f, Color.WHITE)
        text(canvas, "Song list", menu.centerY() + w * 0.012f, 0.048f, ink)
        canvas.restore()
    }
}

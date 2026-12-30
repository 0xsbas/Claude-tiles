package com.example.pianotiles

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.LayerDrawable
import android.content.Context
import android.content.res.ColorStateList
import android.view.MotionEvent
import android.widget.ScrollView
import android.widget.TextView

private val BG = 0xFFFFF3E0.toInt()
private val ROW = 0xFFFFFFFF.toInt()
private val MUTED = 0xFF7A7291.toInt()
private val INK = 0xFF2B2440.toInt()
private val ACCENT = 0xFFFF6B6B.toInt()

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var menu: LinearLayout
    private lateinit var songList: LinearLayout
    private val segments = ArrayList<TextView>()
    private val cards = ArrayList<View>()
    private lateinit var game: GameView
    private val bestViews = ArrayList<TextView>()
    private var audio: AudioOut? = null

    private val speedNames = arrayOf("Chill", "Groovy", "Zippy")
    private val speedMult = floatArrayOf(0.8f, 1f, 1.3f)
    private var speedIdx = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("tiles", MODE_PRIVATE)
        speedIdx = prefs.getInt("speed", 1).coerceIn(0, 2)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.statusBarColor = INK
        window.navigationBarColor = INK

        root = FrameLayout(this)
        root.setBackgroundColor(BG)

        game = GameView(this)
        game.onExit = { showMenu() }
        game.onResult = { idx, tiles ->
            if (tiles > prefs.getInt("best_$idx", 0)) {
                prefs.edit().putInt("best_$idx", tiles).apply()
            }
        }

        buildMenu()
        root.addView(menu, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(game, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
        showMenu()
    }

    override fun onResume() {
        super.onResume()
        audio = AudioOut()
        game.audio = audio
    }

    override fun onPause() {
        super.onPause()
        if (game.visibility == View.VISIBLE) showMenu()
        game.audio = null
        audio?.release()
        audio = null
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (game.visibility == View.VISIBLE) showMenu() else super.onBackPressed()
    }

    // ------------------------------------------------------------------ screens

    private fun showMenu() {
        game.stop()
        game.visibility = View.GONE
        menu.visibility = View.VISIBLE
        showSystemUi()
        refreshBests()
    }

    private fun startGame(index: Int) {
        menu.visibility = View.GONE
        game.visibility = View.VISIBLE
        game.alpha = 0f
        game.animate().alpha(1f).setDuration(250).start()
        hideSystemUi()
        game.start(index, SONGS[index], speedMult[speedIdx], prefs.getInt("best_$index", 0))
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    @Suppress("DEPRECATION")
    private fun showSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.show(WindowInsets.Type.systemBars())
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    // ------------------------------------------------------------------ menu

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun chunk(face: Int, lip: Int, radius: Int) =
        LayerDrawable(arrayOf(round(lip, radius), round(face, radius))).apply {
            setLayerInset(1, dp(2), dp(2), dp(2), dp(6))
        }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private val hues = intArrayOf(0xFFFF6B6B.toInt(), 0xFF7B61FF.toInt(), 0xFFFFC145.toInt(), 0xFF2EC4B6.toInt())

    private fun buildMenu() {
        menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(18), dp(18), dp(18), 0)
            fitsSystemWindows = true
        }
        menu.addView(label("Classic Tiles", 36f, INK).apply { typeface = Typeface.create("sans-serif-black", Typeface.NORMAL) })
        menu.addView(label("Old masters. Quick fingers.", 14f, MUTED))
        menu.addView(KeysView(this, hues), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(12) })

        val speeds = LinearLayout(this)
        speedNames.forEachIndexed { i, name ->
            val seg = label(name, 15f, INK, true).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    speedIdx = i
                    prefs.edit().putInt("speed", i).apply()
                    updateSpeedLabel()
                }
            }
            segments.add(seg)
            speeds.addView(seg, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        updateSpeedLabel()
        menu.addView(speeds, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
            bottomMargin = dp(14)
        })

        songList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }
        SONGS.forEachIndexed { i, s ->
            val hue = hues[i % hues.size]
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = chunk(Color.WHITE, hue, 20)
                setPadding(dp(14), dp(13), dp(14), dp(17))
                setOnClickListener { startGame(i) }
                setOnTouchListener { v, e ->
                    // Cards press down like keys.
                    val down = when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> dp(4).toFloat()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0f
                        else -> null
                    }
                    if (down != null) v.animate().translationY(down).setStartDelay(0).setDuration(80).start()
                    false
                }
            }
            val badge = label(s.composer.substringAfterLast(' ').take(1), 21f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                background = round(hue, 14)
                rotation = if (i % 2 == 0) -6f else 6f
            }
            card.addView(badge, LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(14) })
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label(s.title, 16f, INK, true))
            info.addView(label(s.composer, 12f, MUTED))
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val stars = label("", 17f, 0xFFF2A900.toInt()).apply { setPadding(dp(8), 0, 0, 0) }
            bestViews.add(stars)
            card.addView(stars)
            cards.add(card)
            songList.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })
        }
        val scroller = ScrollView(this)
        scroller.addView(songList)
        menu.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun updateSpeedLabel() {
        val colors = intArrayOf(0xFF2EC4B6.toInt(), 0xFF7B61FF.toInt(), 0xFFFF6B6B.toInt())
        segments.forEachIndexed { i, seg ->
            val on = i == speedIdx
            seg.background = if (on) chunk(colors[i], INK, 16) else chunk(Color.WHITE, 0xFFD9CDB8.toInt(), 16)
            seg.setTextColor(if (on) Color.WHITE else INK)
            seg.setPadding(0, 0, 0, dp(4))
        }
    }

    private fun refreshBests() {
        bestViews.forEachIndexed { i, tv ->
            val percent = prefs.getInt("best_$i", 0) * 100 / SONGS[i].notes.size
            val earned = if (percent >= 100) 3 else if (percent >= 60) 2 else if (percent >= 25) 1 else 0
            tv.text = "\u2605".repeat(earned) + "\u2606".repeat(3 - earned)
        }
        cards.forEachIndexed { i, card ->
            card.animate().cancel()
            card.alpha = 0f
            card.translationY = dp(30).toFloat()
            card.animate().alpha(1f).translationY(0f).setStartDelay(45L * minOf(i, 8)).setDuration(300).start()
        }
    }
}

/** A little keyboard where a colored note hops along. */
private class KeysView(context: Context, private val hues: IntArray) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val keys = 14
        val kw = width / keys.toFloat()
        val h = height.toFloat()
        val step = (System.currentTimeMillis() / 260L % 1000L).toInt()
        val lit = step * 5 % keys
        for (k in 0 until keys) {
            paint.color = 0xFF2B2440.toInt()
            canvas.drawRoundRect(k * kw + 1, 0f, (k + 1) * kw - 1, h, kw / 4, kw / 4, paint)
            paint.color = if (k == lit) hues[step % hues.size] else Color.WHITE
            canvas.drawRoundRect(k * kw + 4, 3f, (k + 1) * kw - 4, h - if (k == lit) 4f else 12f, kw / 5, kw / 5, paint)
        }
        paint.color = 0xFF2B2440.toInt()
        for (k in 1 until keys) if (k % 7 != 3 && k % 7 != 0) {
            canvas.drawRoundRect(k * kw - kw * 0.28f, 0f, k * kw + kw * 0.28f, h * 0.55f, 6f, 6f, paint)
        }
        postInvalidateDelayed(260)
    }
}

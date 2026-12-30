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
import android.widget.ProgressBar
import android.content.res.ColorStateList
import android.view.MotionEvent
import android.widget.ScrollView
import android.widget.TextView

private val BG = 0xFF0F1226.toInt()
private val ROW = 0xFF1D2147.toInt()
private val MUTED = 0xFF9AA7B4.toInt()
private val ACCENT = 0xFF5EEAD4.toInt()

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var menu: LinearLayout
    private lateinit var songList: LinearLayout
    private val segments = ArrayList<TextView>()
    private val cards = ArrayList<View>()
    private val bars = ArrayList<ProgressBar>()
    private lateinit var game: GameView
    private val bestViews = ArrayList<TextView>()
    private var audio: AudioOut? = null

    private val speedNames = arrayOf("Easy", "Normal", "Fast")
    private val speedMult = floatArrayOf(0.8f, 1f, 1.3f)
    private var speedIdx = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("tiles", MODE_PRIVATE)
        speedIdx = prefs.getInt("speed", 1).coerceIn(0, 2)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.statusBarColor = BG
        window.navigationBarColor = BG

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

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun buildMenu() {
        menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(BG, 0xFF2A2356.toInt())
            )
            setPadding(dp(18), dp(20), dp(18), 0)
            fitsSystemWindows = true
        }
        menu.addView(label("Classic Tiles", 32f, Color.WHITE, true))
        menu.addView(label("Play the masters, one tile at a time", 14f, MUTED))

        val speeds = LinearLayout(this).apply {
            background = round(ROW, 22)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        speedNames.forEachIndexed { i, name ->
            val seg = label(name, 14f, MUTED, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(9), 0, dp(9))
                setOnClickListener {
                    speedIdx = i
                    prefs.edit().putInt("speed", i).apply()
                    updateSpeedLabel()
                }
            }
            segments.add(seg)
            speeds.addView(seg, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        updateSpeedLabel()
        menu.addView(speeds, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
            bottomMargin = dp(14)
        })

        songList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }
        val hues = intArrayOf(0xFF5EEAD4.toInt(), 0xFFA78BFA.toInt(), 0xFFFBBF24.toInt(), 0xFFFB7185.toInt())
        SONGS.forEachIndexed { i, s ->
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(16), dp(14))
                background = round(ROW, 18)
                setOnClickListener { startGame(i) }
                setOnTouchListener { v, e ->
                    val scale = when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> 0.96f
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                        else -> null
                    }
                    if (scale != null) v.animate().scaleX(scale).scaleY(scale).setStartDelay(0).setDuration(110).start()
                    false
                }
            }
            val badge = label("\u266A", 20f, BG, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(hues[i % hues.size])
                }
            }
            card.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(14) })
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label(s.title, 16f, Color.WHITE, true))
            info.addView(label("${s.composer}  ·  ${s.notes.size} tiles", 12f, MUTED))
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = s.notes.size
                progressTintList = ColorStateList.valueOf(hues[i % hues.size])
                progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
            }
            bars.add(bar)
            info.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(6) })
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val bestTv = label("", 13f, ACCENT, true).apply { setPadding(dp(10), 0, 0, 0) }
            bestViews.add(bestTv)
            card.addView(bestTv)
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
        segments.forEachIndexed { i, seg ->
            val on = i == speedIdx
            seg.background = if (on) round(ACCENT, 18) else null
            seg.setTextColor(if (on) BG else MUTED)
        }
    }

    private fun refreshBests() {
        bestViews.forEachIndexed { i, tv ->
            val total = SONGS[i].notes.size
            val b = prefs.getInt("best_$i", 0).coerceAtMost(total)
            tv.text = if (b > 0) "${b * 100 / total}%" else "\u25B6"
            bars[i].progress = b
        }
        // Cards slide up one after another.
        cards.forEachIndexed { i, card ->
            card.animate().cancel()
            card.scaleX = 1f
            card.scaleY = 1f
            card.alpha = 0f
            card.translationY = dp(24).toFloat()
            card.animate().alpha(1f).translationY(0f).setStartDelay(40L * minOf(i, 8)).setDuration(280).start()
        }
    }
}

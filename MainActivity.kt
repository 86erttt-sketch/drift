package com.example.shutoku

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var gl: GLSurfaceView
    private lateinit var hud: TextView
    private val renderer = GameRenderer()
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            hud.text = renderer.hud
            handler.postDelayed(this, 60)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        root.isMotionEventSplittingEnabled = true

        gl = GLSurfaceView(this)
        gl.setEGLContextClientVersion(3)
        gl.preserveEGLContextOnPause = true
        gl.setRenderer(renderer)
        root.addView(gl)

        hud = TextView(this)
        hud.setTextColor(Color.WHITE)
        hud.textSize = 18f
        hud.typeface = Typeface.MONOSPACE
        hud.setShadowLayer(6f, 0f, 0f, Color.BLACK)
        hud.setPadding(dp(16), dp(10), 0, 0)
        root.addView(hud, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START))

        val bl = Gravity.BOTTOM or Gravity.START
        val br = Gravity.BOTTOM or Gravity.END
        button(root, "◀", 90, 90, bl, intArrayOf(24, 0, 0, 24)) { Input.left = it }
        button(root, "▶", 90, 90, bl, intArrayOf(130, 0, 0, 24)) { Input.right = it }
        button(root, "ГАЗ", 110, 110, br, intArrayOf(0, 0, 24, 24)) { Input.gas = it }
        button(root, "ТОРМОЗ", 100, 90, br, intArrayOf(0, 0, 150, 24)) { Input.brake = it }
        button(root, "ДРИФТ", 100, 70, br, intArrayOf(0, 0, 150, 130)) { Input.drift = it }
        button(root, "↺", 60, 60, Gravity.TOP or Gravity.END, intArrayOf(0, 16, 16, 0)) { if (it) Input.reset = true }

        setContentView(root)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun button(root: FrameLayout, label: String, w: Int, h: Int, gravity: Int,
                       m: IntArray, set: (Boolean) -> Unit) {
        val tv = TextView(this)
        tv.text = label
        tv.gravity = Gravity.CENTER
        tv.setTextColor(Color.WHITE)
        tv.textSize = 16f
        tv.typeface = Typeface.DEFAULT_BOLD
        val bg = GradientDrawable()
        bg.setColor(0x44FFFFFF)
        bg.cornerRadius = dp(18).toFloat()
        bg.setStroke(dp(2), 0x88FFFFFF.toInt())
        tv.background = bg
        tv.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> set(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> set(false)
            }
            true
        }
        val lp = FrameLayout.LayoutParams(dp(w), dp(h), gravity)
        lp.leftMargin = dp(m[0]); lp.topMargin = dp(m[1]); lp.rightMargin = dp(m[2]); lp.bottomMargin = dp(m[3])
        root.addView(tv, lp)
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onResume() {
        super.onResume()
        gl.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        gl.onPause()
        Input.left = false; Input.right = false; Input.gas = false; Input.brake = false; Input.drift = false
    }
}

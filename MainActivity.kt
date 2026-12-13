package com.example.shutoku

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
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private lateinit var hudView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val hudUpdater = object : Runnable {
        override fun run() {
            hudView.text = renderer.hud
            handler.postDelayed(this, 80)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        val root = FrameLayout(this)

        glView = GLSurfaceView(this)
        glView.setEGLContextClientVersion(3)
        renderer = GameRenderer(this)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        root.addView(glView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        hudView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        root.addView(hudView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ))

        fun makeBtn(label: String, w: Int, h: Int, color: Int, onChange: (Boolean) -> Unit): TextView {
            val bg = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(120, 255, 255, 255))
            }
            return TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = bg
                layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)).apply {
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                }
                setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                            onChange(true)
                            alpha = 1f
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            onChange(false)
                            alpha = 0.72f
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            if (ev.pointerCount <= 1) {
                                onChange(false)
                                alpha = 0.72f
                            }
                        }
                    }
                    true
                }
                alpha = 0.72f
            }
        }

        var fxBtnRef: TextView? = null
        val fxBtn = makeBtn(GraphicsSettings.quality.label, 74, 44, Color.argb(130, 34, 48, 84)) { down ->
            if (down) {
                val next = GraphicsSettings.cycleQuality()
                fxBtnRef?.text = next.label
            }
        }
        fxBtnRef = fxBtn
        val resetBtn = makeBtn("R", 52, 44, Color.argb(130, 80, 30, 30)) { down ->
            if (down) Input.reset = true
        }
        val topRightBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(fxBtn)
            addView(resetBtn)
        }
        root.addView(topRightBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(8), dp(10), 0) })

        val leftBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("<", 82, 74, Color.argb(120, 20, 24, 38)) { Input.left = it })
            addView(makeBtn(">", 82, 74, Color.argb(120, 20, 24, 38)) { Input.right = it })
        }
        root.addView(leftBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(14), 0, 0, dp(14)) })

        val rightBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("DRIFT", 78, 74, Color.argb(130, 120, 40, 140)) { Input.drift = it })
            addView(makeBtn("BRK", 74, 74, Color.argb(130, 140, 30, 30)) { Input.brake = it })
            addView(makeBtn("GAS", 86, 86, Color.argb(130, 30, 120, 60)) { Input.gas = it })
        }
        root.addView(rightBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(14), dp(14)) })

        setContentView(root)
    }

    private fun hideSystemUI() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        )
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        glView.onResume()
        renderer.resumeSound()
        handler.post(hudUpdater)
    }

    override fun onPause() {
        super.onPause()
        Input.clearAll()
        handler.removeCallbacks(hudUpdater)
        renderer.pauseSound()
        glView.onPause()
    }
}

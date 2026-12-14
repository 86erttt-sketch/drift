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
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private lateinit var hudView: TextView
    private lateinit var touchRoot: TouchControlLayer
    private lateinit var camBtn: TextView
    private lateinit var drvBtn: TextView
    private lateinit var fxBtn: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val hudUpdater = object : Runnable {
        override fun run() {
            hudView.text = renderer.hud
            val mode = renderer.orbitalCamera.mode
            camBtn.text = if (mode == CameraMode.CHASE) "CAM" else mode.label
            drvBtn.visibility = if (mode == CameraMode.CHASE) View.GONE else View.VISIBLE
            handler.postDelayed(this, 80)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        val prefs = getSharedPreferences("shutoku_diag", MODE_PRIVATE)
        val prevCrash = prefs.getString("last_crash", null)
        if (prevCrash != null) {
            prefs.edit().remove("last_crash").apply()
        }
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val msg = "${throwable.javaClass.simpleName}: ${throwable.message}"
            prefs.edit().putString("last_crash", msg).commit()
            prevHandler?.uncaughtException(thread, throwable)
        }

        renderer = GameRenderer(this)
        if (prevCrash != null) {
            renderer.reportExternalError("PREV CRASH: $prevCrash")
        }

        touchRoot = TouchControlLayer(this, renderer.orbitalCamera) { action ->
            when (action) {
                ControlAction.CAM_PRESET -> {
                    val next = renderer.orbitalCamera.cyclePreset()
                    camBtn.text = if (next == CameraMode.CHASE) "CAM" else next.label
                    drvBtn.visibility = if (next == CameraMode.CHASE) View.GONE else View.VISIBLE
                }
                ControlAction.CAM_DRIVE -> {
                    renderer.orbitalCamera.resetToDriving()
                    camBtn.text = "CAM"
                    drvBtn.visibility = View.GONE
                }
                ControlAction.FX_CYCLE -> {
                    val next = GraphicsSettings.cycleQuality()
                    fxBtn.text = next.label
                }
                ControlAction.RESET -> {
                    Input.reset = true
                }
                else -> {}
            }
        }

        glView = GLSurfaceView(this)
        glView.setEGLContextClientVersion(3)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        touchRoot.addView(glView, FrameLayout.LayoutParams(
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
        touchRoot.addView(hudView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ))

        fun makeBtn(label: String, w: Int, h: Int, color: Int, action: ControlAction): TextView {
            val bg = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(120, 255, 255, 255))
            }
            return TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = if (h <= 46) 13f else 16f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = bg
                layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)).apply {
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                }
                alpha = 0.74f
            }.also { touchRoot.registerButton(action, it) }
        }

        drvBtn = makeBtn("DRV", 56, 44, Color.argb(150, 28, 108, 72), ControlAction.CAM_DRIVE).apply {
            visibility = View.GONE
        }
        camBtn = makeBtn("CAM", 70, 44, Color.argb(135, 36, 66, 98), ControlAction.CAM_PRESET)
        fxBtn = makeBtn(GraphicsSettings.quality.label, 76, 44, Color.argb(130, 30, 48, 86), ControlAction.FX_CYCLE)
        val resetBtn = makeBtn("R", 50, 44, Color.argb(130, 80, 30, 30), ControlAction.RESET)

        val topRightBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(drvBtn)
            addView(camBtn)
            addView(fxBtn)
            addView(resetBtn)
        }
        touchRoot.addView(topRightBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(8), dp(10), 0) })

        val leftBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("<", 82, 74, Color.argb(120, 20, 24, 38), ControlAction.LEFT))
            addView(makeBtn(">", 82, 74, Color.argb(120, 20, 24, 38), ControlAction.RIGHT))
        }
        touchRoot.addView(leftBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(14), 0, 0, dp(14)) })

        val rightBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("DRIFT", 78, 74, Color.argb(130, 120, 40, 140), ControlAction.DRIFT))
            addView(makeBtn("BRK", 74, 74, Color.argb(130, 140, 30, 30), ControlAction.BRAKE))
            addView(makeBtn("GAS", 86, 86, Color.argb(130, 30, 120, 60), ControlAction.GAS))
        }
        touchRoot.addView(rightBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(14), dp(14)) })

        setContentView(touchRoot)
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && ::touchRoot.isInitialized) {
            touchRoot.resetAll()
        } else if (hasFocus) {
            hideSystemUI()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::touchRoot.isInitialized) touchRoot.resetAll()
        Input.clearAll()
        hideSystemUI()
        glView.onResume()
        renderer.resumeSound()
        handler.post(hudUpdater)
    }

    override fun onPause() {
        super.onPause()
        if (::touchRoot.isInitialized) touchRoot.resetAll()
        Input.clearAll()
        handler.removeCallbacks(hudUpdater)
        renderer.pauseSound()
        glView.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (::touchRoot.isInitialized) touchRoot.resetAll()
        Input.clearAll()
    }
}

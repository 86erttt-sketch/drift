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
    private lateinit var topRightDriveBox: LinearLayout
    private lateinit var leftSteerBox: LinearLayout
    private lateinit var rightPedalBox: LinearLayout

    private lateinit var garageInfoCard: LinearLayout
    private lateinit var garageTitleView: TextView
    private lateinit var garageSubView: TextView
    private lateinit var garageSpecLineView: TextView
    private lateinit var garageHintView: TextView
    private lateinit var barPowerFill: View
    private lateinit var barTorqueFill: View
    private lateinit var barHandlingFill: View
    private lateinit var barDriftFill: View
    private lateinit var valPowerTxt: TextView
    private lateinit var valTorqueTxt: TextView
    private lateinit var valWeightTxt: TextView
    private lateinit var valDriveTxt: TextView
    private lateinit var garagePrevBtn: TextView
    private lateinit var garageNextBtn: TextView
    private lateinit var garageBottomBox: LinearLayout
    private lateinit var garageIndexView: TextView
    private lateinit var garageDriveBtn: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var lastUiMode: GameMode? = null
    private var lastUiCarId: CarId? = null

    private val hudUpdater = object : Runnable {
        override fun run() {
            val gMode = renderer.gameMode
            if (gMode != lastUiMode) {
                applyModeUi(gMode)
                lastUiMode = gMode
            }
            val prof = renderer.selectedProfile
            if (prof.id != lastUiCarId) {
                updateGarageCard(prof)
                lastUiCarId = prof.id
            }
            hudView.text = renderer.hud
            if (gMode == GameMode.DRIVING) {
                val cMode = renderer.orbitalCamera.mode
                camBtn.text = if (cMode == CameraMode.CHASE) "CAM" else cMode.label
                drvBtn.visibility = if (cMode == CameraMode.CHASE) View.GONE else View.VISIBLE
            }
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
                ControlAction.GARAGE_OPEN -> {
                    touchRoot.resetAll()
                    renderer.enterGarageMode()
                    applyModeUi(GameMode.GARAGE)
                    lastUiMode = GameMode.GARAGE
                }
                ControlAction.GARAGE_PREV -> {
                    val prof = renderer.selectPrevCar()
                    updateGarageCard(prof)
                    lastUiCarId = prof.id
                }
                ControlAction.GARAGE_NEXT -> {
                    val prof = renderer.selectNextCar()
                    updateGarageCard(prof)
                    lastUiCarId = prof.id
                }
                ControlAction.GARAGE_DRIVE -> {
                    touchRoot.resetAll()
                    renderer.startDrivingMode()
                    applyModeUi(GameMode.DRIVING)
                    lastUiMode = GameMode.DRIVING
                }
                else -> {}
            }
        }

        glView = GLSurfaceView(this)
        glView.setEGLContextClientVersion(3)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        touchRoot.addView(
            glView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        hudView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        touchRoot.addView(
            hudView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )

        fun makeBtn(
            label: String,
            w: Int,
            h: Int,
            color: Int,
            action: ControlAction,
            strokeColor: Int = Color.argb(120, 255, 255, 255),
            alphaVal: Float = 0.74f,
            txtSize: Float? = null
        ): TextView {
            val bg = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), strokeColor)
            }
            return TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = txtSize ?: if (h <= 46) 13f else 16f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = bg
                layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)).apply {
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                }
                alpha = alphaVal
            }.also { touchRoot.registerButton(action, it) }
        }

        // Кнопки режима заезда
        val garOpenBtn = makeBtn("GAR", 56, 44, Color.argb(145, 76, 54, 118), ControlAction.GARAGE_OPEN)
        drvBtn = makeBtn("DRV", 56, 44, Color.argb(150, 28, 108, 72), ControlAction.CAM_DRIVE).apply {
            visibility = View.GONE
        }
        camBtn = makeBtn("CAM", 70, 44, Color.argb(135, 36, 66, 98), ControlAction.CAM_PRESET)
        fxBtn = makeBtn(GraphicsSettings.quality.label, 76, 44, Color.argb(130, 30, 48, 86), ControlAction.FX_CYCLE)
        val resetBtn = makeBtn("R", 50, 44, Color.argb(130, 80, 30, 30), ControlAction.RESET)

        topRightDriveBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(garOpenBtn)
            addView(drvBtn)
            addView(camBtn)
            addView(fxBtn)
            addView(resetBtn)
        }
        touchRoot.addView(
            topRightDriveBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(8), dp(10), 0) }
        )

        leftSteerBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("<", 82, 74, Color.argb(120, 20, 24, 38), ControlAction.LEFT))
            addView(makeBtn(">", 82, 74, Color.argb(120, 20, 24, 38), ControlAction.RIGHT))
        }
        touchRoot.addView(
            leftSteerBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply { setMargins(dp(14), 0, 0, dp(14)) }
        )

        rightPedalBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("DRIFT", 78, 74, Color.argb(130, 120, 40, 140), ControlAction.DRIFT))
            addView(makeBtn("BRK", 74, 74, Color.argb(130, 140, 30, 30), ControlAction.BRAKE))
            addView(makeBtn("GAS", 86, 86, Color.argb(130, 30, 120, 60), ControlAction.GAS))
        }
        touchRoot.addView(
            rightPedalBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(14), dp(14)) }
        )

        // Компактный интерфейс 3D-гаража
        val cardBg = GradientDrawable().apply {
            setColor(Color.argb(168, 12, 16, 26))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.argb(90, 180, 205, 255))
        }
        garageInfoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        garageTitleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        garageSubView = TextView(this).apply {
            setTextColor(Color.rgb(165, 195, 235))
            textSize = 12f
        }
        garageSpecLineView = TextView(this).apply {
            setTextColor(Color.rgb(218, 224, 236))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(6))
        }
        garageInfoCard.addView(garageTitleView)
        garageInfoCard.addView(garageSubView)
        garageInfoCard.addView(garageSpecLineView)

        fun addStatRow(label: String, barColor: Int): Pair<View, TextView> {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2), 0, dp(2)) }
            }
            val lbl = TextView(this).apply {
                text = label
                setTextColor(Color.rgb(185, 194, 212))
                textSize = 11f
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(dp(86), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val trackBg = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(Color.argb(120, 42, 48, 66))
                    cornerRadius = dp(4).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(dp(110), dp(7)).apply {
                    setMargins(dp(4), 0, dp(8), 0)
                }
            }
            val fill = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(barColor)
                    cornerRadius = dp(4).toFloat()
                }
                layoutParams = FrameLayout.LayoutParams(dp(60), FrameLayout.LayoutParams.MATCH_PARENT)
            }
            trackBg.addView(fill)
            val valTxt = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.MONOSPACE
            }
            row.addView(lbl)
            row.addView(trackBg)
            row.addView(valTxt)
            garageInfoCard.addView(row)
            return Pair(fill, valTxt)
        }

        val pRow = addStatRow("МОЩНОСТЬ", Color.rgb(236, 92, 68))
        barPowerFill = pRow.first; valPowerTxt = pRow.second
        val tRow = addStatRow("МОМЕНТ", Color.rgb(238, 168, 56))
        barTorqueFill = tRow.first; valTorqueTxt = tRow.second
        val hRow = addStatRow("УПРАВЛ.", Color.rgb(74, 178, 242))
        barHandlingFill = hRow.first; valWeightTxt = hRow.second
        val dRow = addStatRow("ДРИФТ", Color.rgb(174, 108, 242))
        barDriftFill = dRow.first; valDriveTxt = dRow.second

        garageHintView = TextView(this).apply {
            text = "360° осмотр: 1 палец — вращение, 2 — зум"
            setTextColor(Color.argb(175, 195, 210, 232))
            textSize = 10.5f
            setPadding(0, dp(6), 0, 0)
        }
        garageInfoCard.addView(garageHintView)

        touchRoot.addView(
            garageInfoCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(14), dp(12), 0, 0) }
        )

        garagePrevBtn = makeBtn("<", 54, 66, Color.argb(155, 22, 28, 44), ControlAction.GARAGE_PREV, alphaVal = 0.85f, txtSize = 22f)
        touchRoot.addView(
            garagePrevBtn,
            FrameLayout.LayoutParams(dp(54), dp(66), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                setMargins(dp(14), 0, 0, 0)
            }
        )

        garageNextBtn = makeBtn(">", 54, 66, Color.argb(155, 22, 28, 44), ControlAction.GARAGE_NEXT, alphaVal = 0.85f, txtSize = 22f)
        touchRoot.addView(
            garageNextBtn,
            FrameLayout.LayoutParams(dp(54), dp(66), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                setMargins(0, 0, dp(14), 0)
            }
        )

        garageIndexView = TextView(this).apply {
            setTextColor(Color.rgb(205, 218, 238))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        garageDriveBtn = makeBtn(
            "ВЫЕХАТЬ",
            190,
            52,
            Color.argb(215, 28, 138, 82),
            ControlAction.GARAGE_DRIVE,
            strokeColor = Color.argb(190, 150, 255, 195),
            alphaVal = 0.94f,
            txtSize = 16f
        )

        garageBottomBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(garageIndexView)
            addView(garageDriveBtn)
        }
        touchRoot.addView(
            garageBottomBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(0, 0, 0, dp(16)) }
        )

        updateGarageCard(renderer.selectedProfile)
        applyModeUi(renderer.gameMode)
        lastUiMode = renderer.gameMode
        lastUiCarId = renderer.selectedProfile.id

        setContentView(touchRoot)
    }

    private fun applyModeUi(mode: GameMode) {
        val inGarage = (mode == GameMode.GARAGE)
        val driveVis = if (inGarage) View.GONE else View.VISIBLE
        val garVis = if (inGarage) View.VISIBLE else View.GONE

        topRightDriveBox.visibility = driveVis
        leftSteerBox.visibility = driveVis
        rightPedalBox.visibility = driveVis
        hudView.visibility = driveVis

        garageInfoCard.visibility = garVis
        garagePrevBtn.visibility = garVis
        garageNextBtn.visibility = garVis
        garageBottomBox.visibility = garVis
    }

    private fun updateGarageCard(profile: VehicleProfile) {
        val density = resources.displayMetrics.density
        fun setBar(v: View, pct: Int) {
            val lp = v.layoutParams
            lp.width = ((110f * (pct.coerceIn(10, 100) / 100f)) * density).toInt()
            v.layoutParams = lp
        }
        garageTitleView.text = profile.displayName
        garageSubView.text = "${profile.subtitle} (${profile.year})"
        garageSpecLineView.text = "${profile.engineSpec} • ${profile.driveType.shortLabel}"

        setBar(barPowerFill, profile.statPower)
        valPowerTxt.text = "${profile.maxPowerHp} л.с."

        setBar(barTorqueFill, profile.statTorque)
        valTorqueTxt.text = "${profile.peakTorqueNm.toInt()} Нм"

        setBar(barHandlingFill, profile.statHandling)
        valWeightTxt.text = "${profile.massKg.toInt()} кг"

        setBar(barDriftFill, profile.statDrift)
        valDriveTxt.text = "${(profile.frontWeightBias * 100).toInt()}/${((1f - profile.frontWeightBias) * 100).toInt()}"

        garageIndexView.text = "АВТО ${profile.id.index + 1} / ${CarCatalog.ALL.size}"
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

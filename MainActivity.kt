package com.example.shutoku

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private lateinit var errorView: TextView
    private lateinit var touchRoot: TouchControlLayer

    private lateinit var topLeftHudBox: LinearLayout
    private lateinit var minimapView: MinimapView
    private lateinit var speedometerView: SpeedometerView

    private lateinit var camBtn: HudIconButton
    private lateinit var drvBtn: HudIconButton
    private lateinit var fxBtn: HudIconButton
    private lateinit var topRightDriveBox: LinearLayout
    private lateinit var leftSteerBox: LinearLayout
    private lateinit var rightPedalBox: LinearLayout

    private lateinit var garageInfoCard: LinearLayout
    private lateinit var garageTitleView: TextView
    private lateinit var garageSubView: TextView
    private lateinit var garageSpecView: TextView
    private lateinit var garageStatsView: TextView
    private lateinit var garageHintView: TextView
    private lateinit var garagePrevBtn: TextView
    private lateinit var garageNextBtn: TextView
    private lateinit var garageBottomBox: LinearLayout
    private lateinit var garageIndexView: TextView
    private lateinit var garageMapBtn: TextView
    private lateinit var garageDriveBtn: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var lastUiMode: GameMode? = null
    private var lastUiCarId: CarId? = null
    private var lastUiMapId: MapId? = null
    private var lastUiCamMode: CameraMode? = null
    private var lastTrackVersion: Int = -1
    private var lastErrorText: String? = null

    private val hudUpdater = object : Runnable {
        override fun run() {
            val gMode = renderer.gameMode
            if (gMode != lastUiMode) {
                applyModeUi(gMode)
                lastUiMode = gMode
                lastUiCamMode = null
            }
            val spec = renderer.selectedCar
            if (spec.id != lastUiCarId) {
                updateGarageCard(spec)
                lastUiCarId = spec.id
            }
            val mapId = renderer.selectedMap
            if (mapId != lastUiMapId) {
                updateGarageMapButton(mapId)
                lastUiMapId = mapId
            }

            val errTxt = renderer.hudError
            if (errTxt != lastErrorText) {
                lastErrorText = errTxt
                if (errTxt != null) {
                    errorView.text = errTxt
                    errorView.visibility = View.VISIBLE
                } else {
                    errorView.visibility = View.GONE
                }
            }

            if (gMode == GameMode.DRIVING) {
                val tVer = renderer.hudTrackVersion
                if (tVer != lastTrackVersion) {
                    val (xs, zs) = renderer.copyTrackPoints2D()
                    minimapView.setTrackPolyline(xs, zs)
                    lastTrackVersion = tVer
                }
                minimapView.updateCar(
                    renderer.hudCarX,
                    renderer.hudCarZ,
                    renderer.hudCarHeading,
                    renderer.hudNearestIdx
                )
                speedometerView.updateTelemetry(
                    speedKmh = renderer.hudSpeedKmh,
                    rpmNorm = renderer.hudRpmNorm,
                    gear = renderer.hudGear,
                    reversing = renderer.hudReversing,
                    driftDeg = renderer.hudDriftDeg,
                    lap = renderer.hudLap,
                    lapTimeSec = renderer.hudLapTimeSec,
                    bestTimeSec = renderer.hudBestTimeSec
                )

                val cMode = renderer.orbitalCamera.mode
                if (cMode != lastUiCamMode) {
                    camBtn.setBadge(if (cMode == CameraMode.CHASE) "" else cMode.label)
                    drvBtn.visibility = if (cMode == CameraMode.CHASE) View.GONE else View.VISIBLE
                    lastUiCamMode = cMode
                }
                handler.postDelayed(this, 33)
            } else {
                handler.postDelayed(this, 100)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lockDisplayTo60Hz()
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
                    camBtn.setBadge(if (next == CameraMode.CHASE) "" else next.label)
                    drvBtn.visibility = if (next == CameraMode.CHASE) View.GONE else View.VISIBLE
                }
                ControlAction.CAM_DRIVE -> {
                    renderer.orbitalCamera.resetToDriving()
                    camBtn.setBadge("")
                    drvBtn.visibility = View.GONE
                }
                ControlAction.FX_CYCLE -> {
                    val next = GraphicsSettings.cycleQuality()
                    fxBtn.setBadge(next.label)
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
                    val spec = renderer.selectPrevCar()
                    updateGarageCard(spec)
                    lastUiCarId = spec.id
                }
                ControlAction.GARAGE_NEXT -> {
                    val spec = renderer.selectNextCar()
                    updateGarageCard(spec)
                    lastUiCarId = spec.id
                }
                ControlAction.GARAGE_MAP -> {
                    val nextMap = renderer.cycleMap()
                    updateGarageMapButton(nextMap)
                    lastUiMapId = nextMap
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
        glView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                applySurface60FpsLock(holder.surface)
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                applySurface60FpsLock(holder.surface)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
        touchRoot.addView(
            glView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        // Диагностическая строка ошибок (скрыта в обычном режиме)
        errorView = TextView(this).apply {
            setTextColor(Color.rgb(255, 110, 110))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }
        touchRoot.addView(
            errorView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(0, dp(6), 0, 0) }
        )

        // Компактный верхний левый HUD: полупрозрачная GPS мини-карта (86dp) + минималистичный спидометр (106x94dp)
        minimapView = MinimapView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(86), dp(86)).apply {
                setMargins(0, dp(2), dp(8), 0)
            }
        }
        speedometerView = SpeedometerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(108), dp(96))
        }
        topLeftHudBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            addView(minimapView)
            addView(speedometerView)
        }
        touchRoot.addView(
            topLeftHudBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(12), dp(10), 0, 0) }
        )

        // Хелпер для текстовых кнопок 3D-гаража (без изменений!)
        fun makeBtn(
            label: String,
            w: Int,
            h: Int,
            color: Int,
            action: ControlAction,
            strokeColor: Int = Color.argb(120, 255, 255, 255),
            alphaVal: Float = 0.86f,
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

        // Хелпер для компактных круглых минималистичных векторных кнопок заезда
        fun makeHudIconBtn(
            iconType: HudIconType,
            sizeDp: Int,
            action: ControlAction,
            marginLeft: Int = 4,
            marginTop: Int = 4,
            marginRight: Int = 4,
            marginBottom: Int = 4,
            initialBadge: String = ""
        ): HudIconButton {
            return HudIconButton(this, iconType, initialBadge).apply {
                layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
                    setMargins(dp(marginLeft), dp(marginTop), dp(marginRight), dp(marginBottom))
                }
            }.also { touchRoot.registerButton(action, it) }
        }

        // Верхние правые компактные полупрозрачные кнопки (38dp круги в едином стиле)
        val resetBtn = makeHudIconBtn(HudIconType.RESTART, 38, ControlAction.RESET, marginLeft = 4, marginRight = 4)
        camBtn = makeHudIconBtn(HudIconType.CAMERA, 38, ControlAction.CAM_PRESET, marginLeft = 4, marginRight = 4)
        drvBtn = makeHudIconBtn(HudIconType.DRIVE_CAM, 38, ControlAction.CAM_DRIVE, marginLeft = 4, marginRight = 4).apply {
            visibility = View.GONE
        }
        fxBtn = makeHudIconBtn(
            HudIconType.QUALITY, 38, ControlAction.FX_CYCLE,
            marginLeft = 4, marginRight = 4,
            initialBadge = GraphicsSettings.quality.label
        )
        val garOpenBtn = makeHudIconBtn(HudIconType.GARAGE, 38, ControlAction.GARAGE_OPEN, marginLeft = 4, marginRight = 4)

        topRightDriveBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(resetBtn)
            addView(drvBtn)
            addView(camBtn)
            addView(fxBtn)
            addView(garOpenBtn)
        }
        touchRoot.addView(
            topRightDriveBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(10), dp(12), 0) }
        )

        // Нижние левые компактные круглые стрелки руля (62dp)
        leftSteerBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(makeHudIconBtn(HudIconType.STEER_LEFT, 62, ControlAction.LEFT, marginLeft = 0, marginTop = 0, marginRight = 12, marginBottom = 0))
            addView(makeHudIconBtn(HudIconType.STEER_RIGHT, 62, ControlAction.RIGHT, marginLeft = 0, marginTop = 0, marginRight = 0, marginBottom = 0))
        }
        touchRoot.addView(
            leftSteerBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply { setMargins(dp(16), 0, 0, dp(16)) }
        )

        // Нижний правый L-кластер: Тормоз слева (58dp), Ручник над Газом (54dp) и Газ справа внизу (66dp)
        val brakeBtn = makeHudIconBtn(HudIconType.BRAKE, 58, ControlAction.BRAKE, marginLeft = 0, marginTop = 0, marginRight = 12, marginBottom = 2)
        val handbrakeBtn = makeHudIconBtn(HudIconType.HANDBRAKE, 54, ControlAction.DRIFT, marginLeft = 0, marginTop = 0, marginRight = 0, marginBottom = 12)
        val gasBtn = makeHudIconBtn(HudIconType.GAS, 66, ControlAction.GAS, marginLeft = 0, marginTop = 0, marginRight = 0, marginBottom = 0)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(handbrakeBtn)
            addView(gasBtn)
        }
        rightPedalBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(brakeBtn)
            addView(rightCol)
        }
        touchRoot.addView(
            rightPedalBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(16), dp(16)) }
        )

        // Компактный интерфейс 3D-гаража (Skyline R34 / Mazda RX-7 FD3S)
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
        garageSpecView = TextView(this).apply {
            setTextColor(Color.rgb(218, 224, 236))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(4))
        }
        garageStatsView = TextView(this).apply {
            setTextColor(Color.rgb(236, 240, 248))
            textSize = 12f
            typeface = Typeface.MONOSPACE
        }
        garageHintView = TextView(this).apply {
            text = "360° осмотр: 1 палец — вращение, 2 — зум"
            setTextColor(Color.argb(175, 195, 210, 232))
            textSize = 10.5f
            setPadding(0, dp(6), 0, 0)
        }
        garageInfoCard.addView(garageTitleView)
        garageInfoCard.addView(garageSubView)
        garageInfoCard.addView(garageSpecView)
        garageInfoCard.addView(garageStatsView)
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
        garageMapBtn = makeBtn(
            "ТРАССА: ГОРОД",
            224,
            40,
            Color.argb(195, 26, 48, 72),
            ControlAction.GARAGE_MAP,
            strokeColor = Color.argb(175, 130, 195, 245),
            alphaVal = 0.92f,
            txtSize = 12.5f
        )
        garageDriveBtn = makeBtn(
            "ВЫЕХАТЬ",
            224,
            50,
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
            addView(garageMapBtn)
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

        updateGarageCard(renderer.selectedCar)
        updateGarageMapButton(renderer.selectedMap)
        applyModeUi(renderer.gameMode)
        lastUiMode = renderer.gameMode
        lastUiCarId = renderer.selectedCar.id
        lastUiMapId = renderer.selectedMap

        setContentView(touchRoot)
    }

    private fun applyModeUi(mode: GameMode) {
        val inGarage = (mode == GameMode.GARAGE)
        val driveVis = if (inGarage) View.GONE else View.VISIBLE
        val garVis = if (inGarage) View.VISIBLE else View.GONE

        topRightDriveBox.visibility = driveVis
        leftSteerBox.visibility = driveVis
        rightPedalBox.visibility = driveVis
        topLeftHudBox.visibility = driveVis

        garageInfoCard.visibility = garVis
        garagePrevBtn.visibility = garVis
        garageNextBtn.visibility = garVis
        garageBottomBox.visibility = garVis
    }

    private fun updateGarageCard(spec: CarSpec) {
        garageTitleView.text = spec.displayName
        garageSubView.text = "${spec.subtitle} (${spec.year})"
        garageSpecView.text = "${spec.engineSpec} • ${spec.driveLabel}"
        garageStatsView.text = "${spec.powerHp} л.с.  |  ${spec.torqueNm} Нм  |  ${spec.weightKg} кг"
        garageIndexView.text = "АВТО ${spec.id.index + 1} / ${CarCatalog.ALL.size}"
    }

    private fun updateGarageMapButton(mapId: MapId) {
        garageMapBtn.text = "ТРАССА: ${mapId.shortLabel} ▸"
    }

    /** Жёсткая фиксация экрана и SurfaceFlinger на 60 Гц (снимает паразитную работу 120/144 Гц и снижает нагрев!). */
    @Suppress("DEPRECATION")
    private fun lockDisplayTo60Hz() {
        try {
            val lp = window.attributes
            lp.preferredRefreshRate = 60f
            val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
            if (disp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val curMode = disp.mode
                var bestModeId = 0
                var bestDiff = Float.MAX_VALUE
                for (m in disp.supportedModes) {
                    if (m.physicalWidth == curMode.physicalWidth && m.physicalHeight == curMode.physicalHeight) {
                        val diff = kotlin.math.abs(m.refreshRate - 60f)
                        if (diff < bestDiff && m.refreshRate <= 61.5f) {
                            bestDiff = diff
                            bestModeId = m.modeId
                        }
                    }
                }
                if (bestModeId != 0) {
                    lp.preferredDisplayModeId = bestModeId
                }
            }
            window.attributes = lp
        } catch (_: Throwable) {
        }
    }

    private fun applySurface60FpsLock(surface: Surface?) {
        if (surface == null || !surface.isValid) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    60f,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        } catch (_: Throwable) {
        }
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
        lockDisplayTo60Hz()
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

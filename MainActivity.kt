package com.example.shutoku

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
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
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private lateinit var errorView: TextView
    private lateinit var touchRoot: TouchControlLayer

    private lateinit var minimapView: MinimapView
    private lateinit var speedometerView: SpeedometerView

    private lateinit var camBtn: HudIconButton
    private lateinit var drvBtn: HudIconButton
    private lateinit var fxBtn: HudIconButton
    private lateinit var hudLayoutStore: HudLayoutStore
    private lateinit var hudElementViews: LinkedHashMap<HudElementId, View>
    private lateinit var hudEditorOverlay: HudEditorOverlay
    private var hudEditingActive: Boolean = false
    private var lastHudLayoutW: Int = 0
    private var lastHudLayoutH: Int = 0

    private lateinit var garageInfoCard: LinearLayout
    private lateinit var garageTitleView: TextView
    private lateinit var garageSubView: TextView
    private lateinit var garageSpecView: TextView
    private lateinit var garageHpPill: TextView
    private lateinit var garageNmPill: TextView
    private lateinit var garageKgPill: TextView
    private lateinit var garageDriveTagPill: TextView
    private lateinit var garagePrevBtn: HudIconButton
    private lateinit var garageNextBtn: HudIconButton
    private lateinit var garageTopRightBox: LinearLayout
    private lateinit var garagePaintBtn: HudIconButton
    private lateinit var garageHudBtn: HudIconButton
    private lateinit var carPaintPanel: CarPaintPanel
    private var paintPanelOpen: Boolean = false
    private val uiPaintTmp = CarPaintConfig()
    private lateinit var garageBottomBox: LinearLayout
    private lateinit var garageIndexView: TextView
    private lateinit var garageMapBtn: TextView
    private lateinit var garageLanBtn: TextView
    private lateinit var garageDriveBtn: TextView
    private lateinit var lanHudPill: TextView

    private val tmpRemoteX = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val tmpRemoteZ = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private var lastLanBtnLabel: String? = null
    private var lastLanPillText: String? = null
    private var lanDialog: AlertDialog? = null
    private var lanDialogStatusView: TextView? = null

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

            syncLanStatusUi(gMode)

            if (gMode == GameMode.DRIVING) {
                val tVer = renderer.hudTrackVersion
                if (tVer != lastTrackVersion) {
                    val (xs, zs) = renderer.copyTrackPoints2D()
                    minimapView.setTrackPolyline(xs, zs)
                    lastTrackVersion = tVer
                }
                val peerCnt = renderer.copyRemoteMarkers(tmpRemoteX, tmpRemoteZ)
                minimapView.updateCar(
                    renderer.hudCarX,
                    renderer.hudCarZ,
                    renderer.hudCarHeading,
                    renderer.hudNearestIdx,
                    peerCount = peerCnt,
                    peerXs = tmpRemoteX,
                    peerZs = tmpRemoteZ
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

                if (!hudEditingActive) {
                    val cMode = renderer.orbitalCamera.mode
                    if (cMode != lastUiCamMode) {
                        camBtn.setBadge(if (cMode == CameraMode.CHASE) "" else cMode.label)
                        drvBtn.visibility = if (cMode == CameraMode.CHASE) View.GONE else View.VISIBLE
                        lastUiCamMode = cMode
                    }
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
            val inGarage = (renderer.gameMode == GameMode.GARAGE)
            when (action) {
                ControlAction.CAM_PRESET -> if (!inGarage) {
                    val next = renderer.orbitalCamera.cyclePreset()
                    camBtn.setBadge(if (next == CameraMode.CHASE) "" else next.label)
                    drvBtn.visibility = if (next == CameraMode.CHASE) View.GONE else View.VISIBLE
                }
                ControlAction.CAM_DRIVE -> if (!inGarage) {
                    renderer.orbitalCamera.resetToDriving()
                    camBtn.setBadge("")
                    drvBtn.visibility = View.GONE
                }
                ControlAction.FX_CYCLE -> if (!inGarage) {
                    val next = GraphicsSettings.cycleQuality()
                    fxBtn.setBadge(next.label)
                }
                ControlAction.RESET -> if (!inGarage) {
                    Input.reset = true
                }
                ControlAction.GARAGE_OPEN -> if (!inGarage) {
                    touchRoot.resetAll()
                    renderer.enterGarageMode()
                    applyModeUi(GameMode.GARAGE)
                    lastUiMode = GameMode.GARAGE
                }
                ControlAction.GARAGE_PREV -> if (inGarage) {
                    val spec = renderer.selectPrevCar()
                    updateGarageCard(spec)
                    lastUiCarId = spec.id
                }
                ControlAction.GARAGE_NEXT -> if (inGarage) {
                    val spec = renderer.selectNextCar()
                    updateGarageCard(spec)
                    lastUiCarId = spec.id
                }
                ControlAction.GARAGE_MAP -> if (inGarage) {
                    if (renderer.lan.mode == LanMode.CLIENT) {
                        Toast.makeText(this, "Карту выбирает хост комнаты", Toast.LENGTH_SHORT).show()
                    } else {
                        val nextMap = renderer.cycleMap()
                        updateGarageMapButton(nextMap)
                        lastUiMapId = nextMap
                    }
                }
                ControlAction.GARAGE_LAN -> if (inGarage) {
                    closePaintPanel(save = true)
                    touchRoot.resetAll()
                    showLanDialog()
                }
                ControlAction.GARAGE_PAINT -> if (inGarage) {
                    touchRoot.resetAll()
                    openPaintPanel()
                }
                ControlAction.GARAGE_DRIVE -> if (inGarage) {
                    closePaintPanel(save = true)
                    lanDialog?.dismiss()
                    lanDialog = null
                    touchRoot.resetAll()
                    renderer.startDrivingMode()
                    applyModeUi(GameMode.DRIVING)
                    lastUiMode = GameMode.DRIVING
                }
                ControlAction.HUD_EDIT -> {
                    enterHudEditMode()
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

        // Компактный полупрозрачный бейдж LAN в заезде (показывается только при активной комнате)
        val lanPillBg = GradientDrawable().apply {
            setColor(Color.argb(122, 18, 22, 32))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.argb(110, 118, 232, 255))
        }
        lanHudPill = TextView(this).apply {
            setTextColor(Color.rgb(218, 244, 255))
            textSize = 11f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            background = lanPillBg
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        touchRoot.addView(
            lanHudPill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(0, dp(10), 0, 0) }
        )

        // Хранилище пользовательской раскладки HUD (позиция, размер, прозрачность каждой кнопки)
        hudLayoutStore = HudLayoutStore(this)
        hudElementViews = LinkedHashMap(HudElementId.values().size)

        minimapView = MinimapView(this)
        speedometerView = SpeedometerView(this)

        // Хелпер для полупрозрачных стеклянных кнопок 3D-гаража в едином стиле с управлением
        fun makeGlassPillBtn(
            label: String,
            w: Int,
            h: Int,
            action: ControlAction,
            topColor: Int = Color.argb(136, 48, 52, 60),
            midColor: Int = Color.argb(148, 24, 26, 32),
            botColor: Int = Color.argb(164, 12, 14, 18),
            strokeColor: Int = Color.argb(122, 214, 220, 232),
            txtSize: Float = 12.5f,
            italic: Boolean = false
        ): TextView {
            val bg = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topColor, midColor, botColor)
            ).apply {
                cornerRadius = dp(h / 2).toFloat()
                setStroke(dp(1), strokeColor)
            }
            return TextView(this).apply {
                text = label
                setTextColor(Color.argb(242, 240, 244, 250))
                textSize = txtSize
                typeface = Typeface.create("sans-serif-condensed", if (italic) Typeface.BOLD_ITALIC else Typeface.BOLD)
                if (italic) paint.textSkewX = -0.14f
                gravity = Gravity.CENTER
                background = bg
                setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.argb(140, 0, 0, 0))
                layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)).apply {
                    setMargins(dp(4), dp(3), dp(4), dp(3))
                }
                alpha = 0.94f
            }.also { touchRoot.registerButton(action, it) }
        }

        // Хелпер для свободно размещаемых круглых векторных кнопок режима езды
        fun addEditableHudBtn(
            elId: HudElementId,
            iconType: HudIconType,
            action: ControlAction,
            initialBadge: String = ""
        ): HudIconButton {
            val btn = HudIconButton(this, iconType, initialBadge)
            touchRoot.registerButton(action, btn)
            touchRoot.addView(
                btn,
                FrameLayout.LayoutParams(dp(elId.baseWdp.toInt()), dp(elId.baseHdp.toInt()), Gravity.TOP or Gravity.START)
            )
            hudElementViews[elId] = btn
            return btn
        }

        touchRoot.addView(
            minimapView,
            FrameLayout.LayoutParams(dp(86), dp(86), Gravity.TOP or Gravity.START)
        )
        hudElementViews[HudElementId.MINIMAP] = minimapView

        touchRoot.addView(
            speedometerView,
            FrameLayout.LayoutParams(dp(108), dp(96), Gravity.TOP or Gravity.START)
        )
        hudElementViews[HudElementId.SPEEDO] = speedometerView

        // Верхние правые компактные полупрозрачные кнопки (каждая настраивается по позиции, размеру и прозрачности!)
        drvBtn = addEditableHudBtn(HudElementId.DRIVE_CAM, HudIconType.DRIVE_CAM, ControlAction.CAM_DRIVE).apply {
            visibility = View.GONE
        }
        addEditableHudBtn(HudElementId.RESTART, HudIconType.RESTART, ControlAction.RESET)
        camBtn = addEditableHudBtn(HudElementId.CAMERA, HudIconType.CAMERA, ControlAction.CAM_PRESET)
        fxBtn = addEditableHudBtn(
            HudElementId.QUALITY, HudIconType.QUALITY, ControlAction.FX_CYCLE,
            initialBadge = GraphicsSettings.quality.label
        )
        addEditableHudBtn(HudElementId.HUD_EDIT, HudIconType.HUD_EDIT, ControlAction.HUD_EDIT)
        addEditableHudBtn(HudElementId.GARAGE, HudIconType.GARAGE, ControlAction.GARAGE_OPEN)

        // Нижние кнопки управления (руль + педали + ручник)
        addEditableHudBtn(HudElementId.STEER_LEFT, HudIconType.STEER_LEFT, ControlAction.LEFT)
        addEditableHudBtn(HudElementId.STEER_RIGHT, HudIconType.STEER_RIGHT, ControlAction.RIGHT)
        addEditableHudBtn(HudElementId.BRAKE, HudIconType.BRAKE, ControlAction.BRAKE)
        addEditableHudBtn(HudElementId.HANDBRAKE, HudIconType.HANDBRAKE, ControlAction.DRIFT)
        addEditableHudBtn(HudElementId.GAS, HudIconType.GAS, ControlAction.GAS)

        // Минималистичный полупрозрачный интерфейс 3D-гаража в едином стиле с управлением
        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(118, 42, 46, 54),
                Color.argb(136, 20, 22, 28),
                Color.argb(152, 10, 12, 16)
            )
        ).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(98, 218, 224, 236))
        }
        garageInfoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(13), dp(9), dp(13), dp(9))
        }

        garageTitleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
            paint.textSkewX = -0.15f
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.argb(175, 0, 0, 0))
        }
        garageSubView = TextView(this).apply {
            setTextColor(Color.argb(205, 198, 208, 224))
            textSize = 11f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val divider = View(this).apply {
            setBackgroundColor(Color.argb(46, 225, 232, 245))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, max(1, dp(1))).apply {
                setMargins(0, dp(5), 0, dp(5))
            }
        }
        garageSpecView = TextView(this).apply {
            setTextColor(Color.argb(215, 218, 224, 234))
            textSize = 10.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(5))
        }

        fun makeStatChip(accent: Boolean = false): TextView {
            return TextView(this).apply {
                setTextColor(if (accent) Color.argb(236, 220, 212, 255) else Color.argb(232, 234, 238, 246))
                textSize = 10.5f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                background = GradientDrawable().apply {
                    setColor(if (accent) Color.argb(95, 78, 62, 128) else Color.argb(84, 255, 255, 255).let { Color.argb(72, 14, 16, 22) })
                    cornerRadius = dp(7).toFloat()
                    setStroke(dp(1), if (accent) Color.argb(120, 196, 174, 255) else Color.argb(70, 215, 222, 236))
                }
                setPadding(dp(7), dp(2), dp(7), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(5), 0) }
            }
        }
        garageHpPill = makeStatChip()
        garageNmPill = makeStatChip()
        garageKgPill = makeStatChip()
        garageDriveTagPill = makeStatChip(accent = true)

        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(garageHpPill)
            addView(garageNmPill)
            addView(garageKgPill)
            addView(garageDriveTagPill)
        }

        garageInfoCard.addView(garageTitleView)
        garageInfoCard.addView(garageSubView)
        garageInfoCard.addView(divider)
        garageInfoCard.addView(garageSpecView)
        garageInfoCard.addView(statsRow)

        touchRoot.addView(
            garageInfoCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(14), dp(12), 0, 0) }
        )

        // Круглые полупрозрачные стрелки переключения авто (в одном стиле со стрелками управления)
        garagePrevBtn = HudIconButton(this, HudIconType.STEER_LEFT).also {
            touchRoot.registerButton(ControlAction.GARAGE_PREV, it)
        }
        touchRoot.addView(
            garagePrevBtn,
            FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                setMargins(dp(14), 0, 0, 0)
            }
        )

        garageNextBtn = HudIconButton(this, HudIconType.STEER_RIGHT).also {
            touchRoot.registerButton(ControlAction.GARAGE_NEXT, it)
        }
        touchRoot.addView(
            garageNextBtn,
            FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                setMargins(0, 0, dp(14), 0)
            }
        )

        // Нижняя минималистичная стеклянная панель выбора карты, LAN и выезда
        garageIndexView = TextView(this).apply {
            setTextColor(Color.argb(214, 224, 230, 240))
            textSize = 11f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
            setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.argb(180, 0, 0, 0))
        }
        garageMapBtn = makeGlassPillBtn(
            label = "ТРАССА • ГОРОД ▸",
            w = 162,
            h = 42,
            action = ControlAction.GARAGE_MAP,
            txtSize = 12f
        )
        garageLanBtn = makeGlassPillBtn(
            label = "LAN ▸",
            w = 118,
            h = 42,
            action = ControlAction.GARAGE_LAN,
            txtSize = 12f
        )
        garageDriveBtn = makeGlassPillBtn(
            label = "ВЫЕХАТЬ ▸",
            w = 144,
            h = 42,
            action = ControlAction.GARAGE_DRIVE,
            topColor = Color.argb(166, 34, 126, 80),
            midColor = Color.argb(176, 20, 88, 56),
            botColor = Color.argb(190, 12, 54, 36),
            strokeColor = Color.argb(186, 142, 244, 192),
            txtSize = 14f,
            italic = true
        )

        val garageDockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(garageMapBtn)
            addView(garageLanBtn)
            addView(garageDriveBtn)
        }
        garageBottomBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(garageIndexView)
            addView(garageDockRow)
        }
        touchRoot.addView(
            garageBottomBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { setMargins(0, 0, 0, dp(14)) }
        )

        // Верхние правые круглые полупрозрачные кнопки 3D-гаража: покраска (капля цвета) + настройка HUD (ползунки)
        garagePaintBtn = HudIconButton(this, HudIconType.PAINT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
        }.also { touchRoot.registerButton(ControlAction.GARAGE_PAINT, it) }

        garageHudBtn = HudIconButton(this, HudIconType.HUD_EDIT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
        }.also { touchRoot.registerButton(ControlAction.HUD_EDIT, it) }

        garageTopRightBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(garagePaintBtn)
            addView(garageHudBtn)
        }
        touchRoot.addView(
            garageTopRightBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(10), dp(12), 0) }
        )

        // Вкладки цвета, стенса, деталей и технического тюнинга в 3D-гараже (слева машина остаётся свободной для обзора 360°!)
        carPaintPanel = CarPaintPanel(
            context = this,
            onLiveChange = { cId, cfg ->
                renderer.carCustomization.updateConfig(cId, cfg)
                renderer.notifyCarTuningChanged()
                syncGaragePaintAccent(cId, cfg)
            },
            onTechChange = { id, tech ->
                renderer.carCustomization.updateTech(id, tech)
                renderer.notifyTechTuningChanged()
                if (id == renderer.selectedCar.id) updatePowerChips(CarCatalog.byId(id), tech.powerPct)
            },
            onDone = {
                closePaintPanel(save = true)
            }
        )
        touchRoot.addView(
            carPaintPanel,
            FrameLayout.LayoutParams(dp(256), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END).apply {
                setMargins(0, dp(10), dp(12), dp(10))
            }
        )
        touchRoot.setPassthroughView(carPaintPanel)

        // Интерактивный оверлей редактора раскладки HUD (поверх всех элементов при редактировании)
        hudEditorOverlay = HudEditorOverlay(
            context = this,
            store = hudLayoutStore,
            elementViews = hudElementViews,
            onApplyAll = { applyAllHudLayouts(touchRoot.width, touchRoot.height) },
            onFinish = { saved -> exitHudEditMode(saved) }
        )
        touchRoot.addView(
            hudEditorOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        touchRoot.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l
            val h = b - t
            if (w > 0 && h > 0 && (w != lastHudLayoutW || h != lastHudLayoutH)) {
                lastHudLayoutW = w
                lastHudLayoutH = h
                touchRoot.post { applyAllHudLayouts(w, h) }
            }
        }

        updateGarageCard(renderer.selectedCar)
        updateGarageMapButton(renderer.selectedMap)
        applyModeUi(renderer.gameMode)
        lastUiMode = renderer.gameMode
        lastUiCarId = renderer.selectedCar.id
        lastUiMapId = renderer.selectedMap

        setContentView(touchRoot)
    }

    private fun applyAllHudLayouts(screenW: Int, screenH: Int) {
        if (screenW <= 0 || screenH <= 0) return
        val d = resources.displayMetrics.density
        for ((id, v) in hudElementViews) {
            hudLayoutStore.applyToView(id, v, screenW, screenH, d)
        }
    }

    private fun openPaintPanel() {
        if (paintPanelOpen || renderer.gameMode != GameMode.GARAGE) return
        paintPanelOpen = true
        val cId = renderer.selectedCar.id
        renderer.carCustomization.copyConfig(cId, uiPaintTmp)
        carPaintPanel.bindCar(cId, uiPaintTmp)
        carPaintPanel.visibility = View.VISIBLE
        garageTopRightBox.visibility = View.GONE
        garageNextBtn.visibility = View.GONE
        garageBottomBox.visibility = View.GONE
    }

    private fun closePaintPanel(save: Boolean) {
        if (!paintPanelOpen) return
        paintPanelOpen = false
        if (save) {
            renderer.carCustomization.save()
        }
        carPaintPanel.visibility = View.GONE
        applyModeUi(renderer.gameMode)
        hideSystemUI()
    }

    private fun enterHudEditMode() {
        if (hudEditingActive) return
        closePaintPanel(save = true)
        hudEditingActive = true
        touchRoot.editMode = true
        renderer.hudEditPaused = true

        // Скрываем интерфейс гаража (если редактор открыт из гаража) и показываем все 13 элементов HUD
        garageInfoCard.visibility = View.GONE
        garagePrevBtn.visibility = View.GONE
        garageNextBtn.visibility = View.GONE
        garageBottomBox.visibility = View.GONE
        garageTopRightBox.visibility = View.GONE
        lanHudPill.visibility = View.GONE

        for ((_, v) in hudElementViews) {
            v.visibility = View.VISIBLE
        }
        applyAllHudLayouts(touchRoot.width, touchRoot.height)
        hudEditorOverlay.openEditor()
    }

    private fun exitHudEditMode(saved: Boolean) {
        hudEditingActive = false
        hudEditorOverlay.closeEditor()
        touchRoot.editMode = false
        renderer.hudEditPaused = false
        lastUiCamMode = null
        applyModeUi(renderer.gameMode)
        applyAllHudLayouts(touchRoot.width, touchRoot.height)
        if (saved) {
            Toast.makeText(this, "Раскладка HUD сохранена", Toast.LENGTH_SHORT).show()
        }
        hideSystemUI()
    }

    private fun applyModeUi(mode: GameMode) {
        if (hudEditingActive) return
        val inGarage = (mode == GameMode.GARAGE)
        val driveVis = if (inGarage) View.GONE else View.VISIBLE
        val garVis = if (inGarage) View.VISIBLE else View.GONE

        val isChase = (renderer.orbitalCamera.mode == CameraMode.CHASE)
        for ((id, v) in hudElementViews) {
            v.visibility = if (id == HudElementId.DRIVE_CAM) {
                if (!inGarage && !isChase) View.VISIBLE else View.GONE
            } else {
                driveVis
            }
        }
        lanHudPill.visibility = if (!inGarage && renderer.lan.isActive) View.VISIBLE else View.GONE

        garageInfoCard.visibility = garVis
        garagePrevBtn.visibility = garVis
        garageNextBtn.visibility = if (inGarage && !paintPanelOpen) View.VISIBLE else View.GONE
        garageTopRightBox.visibility = if (inGarage && !paintPanelOpen) View.VISIBLE else View.GONE
        garageBottomBox.visibility = if (inGarage && !paintPanelOpen) View.VISIBLE else View.GONE
        carPaintPanel.visibility = if (inGarage && paintPanelOpen) View.VISIBLE else View.GONE
    }

    private fun syncGaragePaintAccent(carId: CarId, cfg: CarPaintConfig) {
        val col = if (cfg.isStock) {
            when (carId) {
                CarId.SKYLINE_R34 -> Color.rgb(186, 28, 38)
                CarId.TOYOTA_SUPRA -> Color.rgb(122, 66, 184)
                CarId.DODGE_CHALLENGER -> Color.rgb(42, 46, 56)
            }
        } else {
            cfg.toSrgbColorInt()
        }
        garagePaintBtn.setAccentColor(col)
    }

    private fun updatePowerChips(spec: CarSpec, powerPct: Int) {
        val hp = (spec.powerHp * powerPct / 100f).roundToInt()
        val nm = (spec.torqueNm * powerPct / 100f).roundToInt()
        garageHpPill.text = "$hp л.с."
        garageNmPill.text = "$nm Нм"
    }

    private fun updateGarageCard(spec: CarSpec) {
        renderer.carCustomization.copyConfig(spec.id, uiPaintTmp)
        syncGaragePaintAccent(spec.id, uiPaintTmp)
        if (paintPanelOpen) {
            carPaintPanel.bindCar(spec.id, uiPaintTmp)
        }
        garageTitleView.text = spec.displayName
        garageSubView.text = "${spec.subtitle}  •  ${spec.year}"
        garageSpecView.text = spec.engineSpec
        updatePowerChips(spec, uiPaintTmp.tech.powerPct)
        garageKgPill.text = "${spec.weightKg} кг"
        garageDriveTagPill.text = spec.driveLabel

        val dots = StringBuilder()
        for (i in 0 until CarCatalog.ALL.size) {
            if (i > 0) dots.append("  ")
            dots.append(if (i == spec.id.index) "●" else "○")
        }
        garageIndexView.text = "$dots   ${spec.id.index + 1}/${CarCatalog.ALL.size}  •  360°"
    }

    private fun updateGarageMapButton(mapId: MapId) {
        garageMapBtn.text = "ТРАССА • ${mapId.shortLabel} ▸"
    }

    private fun syncLanStatusUi(gMode: GameMode) {
        val lan = renderer.lan
        val btnText = when (lan.mode) {
            LanMode.OFF -> "LAN ▸"
            LanMode.HOST -> "LAN ${lan.roomCode} (${lan.playerCount}/4)"
            LanMode.CLIENT -> if (lan.connectedToHost) {
                "LAN ${lan.roomCode} (${lan.playerCount}/4)"
            } else {
                "LAN ${lan.roomCode}..."
            }
        }
        if (btnText != lastLanBtnLabel) {
            garageLanBtn.text = btnText
            lastLanBtnLabel = btnText
        }

        val showPill = (gMode == GameMode.DRIVING && lan.isActive)
        lanHudPill.visibility = if (showPill) View.VISIBLE else View.GONE
        if (showPill) {
            val pill = if (lan.mode == LanMode.HOST || lan.connectedToHost) {
                "LAN ${lan.roomCode}  •  ${lan.playerCount}/${LocalMultiplayer.MAX_PLAYERS}"
            } else {
                "LAN ${lan.roomCode}  •  ПОИСК..."
            }
            if (pill != lastLanPillText) {
                lanHudPill.text = pill
                lastLanPillText = pill
            }
        }

        lanDialogStatusView?.let { tv ->
            val ip = lan.getLocalIpAddress()
            tv.text = "${lan.statusText}\nВаш IP в сети: $ip"
        }
    }

    private fun showLanDialog() {
        lanDialog?.dismiss()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
            setBackgroundColor(Color.rgb(18, 22, 32))
        }

        val title = TextView(this).apply {
            text = "ЛОКАЛЬНЫЙ МУЛЬТИПЛЕЕР (WI-FI / ТОЧКА ДОСТУПА)"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        val statusTv = TextView(this).apply {
            text = "${renderer.lan.statusText}\nВаш IP в сети: ${renderer.lan.getLocalIpAddress()}"
            setTextColor(Color.rgb(156, 226, 248))
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(10))
        }
        lanDialogStatusView = statusTv

        val codeInput = EditText(this).apply {
            hint = "Код комнаты (4 цифры, напр. 4821)"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(4))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(140, 200, 210, 226))
            textSize = 14f
            if (renderer.lan.roomCode > 0) setText(renderer.lan.roomCode.toString())
        }
        val ipInput = EditText(this).apply {
            hint = "IP хоста (необязательно, если автопоиск не нашёл)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(130, 190, 200, 220))
            textSize = 12.5f
        }

        fun makeDlgBtn(label: String, bgCol: Int, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply {
                    setColor(bgCol)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.argb(120, 220, 235, 255))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { setMargins(0, dp(6), 0, 0) }
                setOnClickListener { onClick() }
            }
        }

        val hostBtn = makeDlgBtn("СОЗДАТЬ КОМНАТУ (${renderer.selectedMap.shortLabel})", Color.rgb(26, 118, 76)) {
            val code = renderer.startLanHost()
            codeInput.setText(code.toString())
            syncLanStatusUi(renderer.gameMode)
            Toast.makeText(this, "Комната $code создана! Передай код друзьям", Toast.LENGTH_SHORT).show()
        }
        val joinBtn = makeDlgBtn("ВОЙТИ ПО КОДУ", Color.rgb(34, 86, 138)) {
            val codeStr = codeInput.text?.toString()?.trim() ?: ""
            val code = codeStr.toIntOrNull()
            if (code == null || code !in 1000..9999) {
                Toast.makeText(this, "Введи 4-значный код комнаты (1000–9999)", Toast.LENGTH_SHORT).show()
            } else {
                val manualIp = ipInput.text?.toString()?.trim() ?: ""
                renderer.joinLanRoom(code, manualIp)
                syncLanStatusUi(renderer.gameMode)
                Toast.makeText(this, "Ищем комнату $code...", Toast.LENGTH_SHORT).show()
            }
        }
        val leaveBtn = makeDlgBtn("ОТКЛЮЧИТЬСЯ (ОФЛАЙН)", Color.rgb(120, 42, 46)) {
            renderer.disconnectLan()
            syncLanStatusUi(renderer.gameMode)
            lanDialog?.dismiss()
        }

        root.addView(title)
        root.addView(statusTv)
        root.addView(hostBtn)
        root.addView(codeInput)
        root.addView(ipInput)
        root.addView(joinBtn)
        if (renderer.lan.isActive) {
            root.addView(leaveBtn)
        }

        val dlg = AlertDialog.Builder(this)
            .setView(root)
            .setNegativeButton("Закрыть") { d, _ -> d.dismiss() }
            .create()
        dlg.setOnDismissListener {
            lanDialogStatusView = null
            lanDialog = null
            hideSystemUI()
        }
        lanDialog = dlg
        dlg.show()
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
        if (paintPanelOpen) {
            closePaintPanel(save = true)
        }
        if (hudEditingActive) {
            hudLayoutStore.restoreBackup()
            exitHudEditMode(saved = false)
        }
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

    override fun onDestroy() {
        lanDialog?.dismiss()
        lanDialog = null
        if (::renderer.isInitialized) {
            renderer.disconnectLan()
        }
        super.onDestroy()
    }
}

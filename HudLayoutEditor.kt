package com.example.shutoku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Все настраиваемые элементы HUD режима езды (положение, размер, прозрачность).
 */
enum class HudElementId(
    val key: String,
    val title: String,
    val baseWdp: Float,
    val baseHdp: Float,
    val minScale: Float = 0.55f,
    val maxScale: Float = 1.65f
) {
    STEER_LEFT("steer_left", "ВЛЕВО (<)", 62f, 62f),
    STEER_RIGHT("steer_right", "ВПРАВО (>)", 62f, 62f),
    GAS("gas", "ГАЗ", 66f, 66f),
    BRAKE("brake", "ТОРМОЗ", 58f, 58f),
    HANDBRAKE("handbrake", "РУЧНИК", 54f, 54f),
    MINIMAP("minimap", "МИНИ-КАРТА", 86f, 86f, 0.60f, 1.60f),
    SPEEDO("speedo", "СПИДОМЕТР", 108f, 96f, 0.65f, 1.55f),
    DRIVE_CAM("drive_cam", "ВИД ЕЗДЫ", 38f, 38f, 0.70f, 1.70f),
    RESTART("restart", "РЕСТАРТ", 38f, 38f, 0.70f, 1.70f),
    CAMERA("camera", "КАМЕРА", 38f, 38f, 0.70f, 1.70f),
    QUALITY("quality", "ГРАФИКА", 38f, 38f, 0.70f, 1.70f),
    HUD_EDIT("hud_edit", "НАСТРОЙКА HUD", 38f, 38f, 0.70f, 1.70f),
    GARAGE("garage", "ГАРАЖ", 38f, 38f, 0.70f, 1.70f)
}

class HudElementState(
    var hasCustomPos: Boolean = false,
    var cxNorm: Float = 0.5f,
    var cyNorm: Float = 0.5f,
    var scale: Float = 1.0f,
    var opacity: Float = 1.0f
) {
    fun copyFrom(other: HudElementState) {
        hasCustomPos = other.hasCustomPos
        cxNorm = other.cxNorm
        cyNorm = other.cyNorm
        scale = other.scale
        opacity = other.opacity
    }

    fun reset() {
        hasCustomPos = false
        cxNorm = 0.5f
        cyNorm = 0.5f
        scale = 1.0f
        opacity = 1.0f
    }
}

/**
 * Хранилище и расчёт раскладки HUD (SharedPreferences + адаптивные дефолтные координаты под любое соотношение экрана).
 */
class HudLayoutStore(context: Context) {
    companion object {
        private const val PREFS_NAME = "shutoku_hud_layout_v1"
        const val MIN_OPACITY = 0.20f
        const val MAX_OPACITY = 1.00f
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val states = Array(HudElementId.values().size) { HudElementState() }
    private val backup = Array(HudElementId.values().size) { HudElementState() }

    init {
        load()
    }

    fun get(id: HudElementId): HudElementState = states[id.ordinal]

    fun load() {
        for (id in HudElementId.values()) {
            val st = states[id.ordinal]
            val p = id.key
            st.hasCustomPos = prefs.getBoolean("${p}_c", false)
            st.cxNorm = prefs.getFloat("${p}_x", 0.5f).coerceIn(0.01f, 0.99f)
            st.cyNorm = prefs.getFloat("${p}_y", 0.5f).coerceIn(0.01f, 0.99f)
            st.scale = prefs.getFloat("${p}_s", 1.0f).coerceIn(id.minScale, id.maxScale)
            st.opacity = prefs.getFloat("${p}_a", 1.0f).coerceIn(MIN_OPACITY, MAX_OPACITY)
        }
    }

    fun save() {
        val ed = prefs.edit()
        for (id in HudElementId.values()) {
            val st = states[id.ordinal]
            val p = id.key
            ed.putBoolean("${p}_c", st.hasCustomPos)
            ed.putFloat("${p}_x", st.cxNorm)
            ed.putFloat("${p}_y", st.cyNorm)
            ed.putFloat("${p}_s", st.scale)
            ed.putFloat("${p}_a", st.opacity)
        }
        ed.apply()
    }

    fun takeBackup() {
        for (i in states.indices) backup[i].copyFrom(states[i])
    }

    fun restoreBackup() {
        for (i in states.indices) states[i].copyFrom(backup[i])
    }

    fun resetAllToDefaults() {
        for (st in states) st.reset()
    }

    fun setOpacityForAll(opacity: Float) {
        val clamped = opacity.coerceIn(MIN_OPACITY, MAX_OPACITY)
        for (st in states) st.opacity = clamped
    }

    /** Вычисляет эталонный центр (cx, cy) элемента при дефолтной раскладке (100% совпадает с v2.29). */
    fun defaultCenterPx(
        id: HudElementId,
        wPx: Int,
        hPx: Int,
        screenW: Int,
        screenH: Int,
        density: Float
    ): Pair<Float, Float> {
        fun dp(v: Float) = v * density
        val halfW = wPx * 0.5f
        val halfH = hPx * 0.5f

        val cx: Float
        val cy: Float
        when (id) {
            HudElementId.STEER_LEFT -> {
                cx = dp(16f) + halfW
                cy = screenH - dp(16f) - halfH
            }
            HudElementId.STEER_RIGHT -> {
                cx = dp(16f + 62f + 12f) + halfW
                cy = screenH - dp(16f) - halfH
            }
            HudElementId.GAS -> {
                cx = screenW - dp(16f) - halfW
                cy = screenH - dp(16f) - halfH
            }
            HudElementId.HANDBRAKE -> {
                cx = screenW - dp(16f + 33f)
                cy = screenH - dp(16f + 66f + 12f) - halfH
            }
            HudElementId.BRAKE -> {
                cx = screenW - dp(16f + 66f + 12f) - halfW
                cy = screenH - dp(18f) - halfH
            }
            HudElementId.MINIMAP -> {
                cx = dp(12f) + halfW
                cy = dp(12f) + halfH
            }
            HudElementId.SPEEDO -> {
                cx = dp(12f + 86f + 8f) + halfW
                cy = dp(10f) + halfH
            }
            HudElementId.GARAGE -> {
                cx = screenW - dp(12f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
            HudElementId.HUD_EDIT -> {
                cx = screenW - dp(12f + 46f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
            HudElementId.QUALITY -> {
                cx = screenW - dp(12f + 92f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
            HudElementId.CAMERA -> {
                cx = screenW - dp(12f + 138f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
            HudElementId.RESTART -> {
                cx = screenW - dp(12f + 184f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
            HudElementId.DRIVE_CAM -> {
                cx = screenW - dp(12f + 230f) - dp(19f)
                cy = dp(10f) + dp(19f)
            }
        }
        return Pair(cx, cy)
    }

    /** Применяет размер, позицию (с защитой от выхода за экран) и прозрачность к View внутри FrameLayout. */
    fun applyToView(id: HudElementId, view: View, screenW: Int, screenH: Int, density: Float) {
        if (screenW <= 0 || screenH <= 0) return
        val st = states[id.ordinal]
        val minPx = (24f * density).roundToInt()
        val wPx = (id.baseWdp * st.scale * density).roundToInt().coerceAtLeast(minPx)
        val hPx = (id.baseHdp * st.scale * density).roundToInt().coerceAtLeast(minPx)

        val rawCenter = if (st.hasCustomPos) {
            Pair(st.cxNorm * screenW, st.cyNorm * screenH)
        } else {
            defaultCenterPx(id, wPx, hPx, screenW, screenH, density)
        }

        val pad = 4f * density
        val minCx = wPx * 0.5f + pad
        val maxCx = max(minCx, screenW - wPx * 0.5f - pad)
        val minCy = hPx * 0.5f + pad
        val maxCy = max(minCy, screenH - hPx * 0.5f - pad)
        val cx = rawCenter.first.coerceIn(minCx, maxCx)
        val cy = rawCenter.second.coerceIn(minCy, maxCy)

        val lp = (view.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(wPx, hPx)
        lp.width = wPx
        lp.height = hPx
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = (cx - wPx * 0.5f).roundToInt()
        lp.topMargin = (cy - hPx * 0.5f).roundToInt()
        lp.rightMargin = 0
        lp.bottomMargin = 0
        view.layoutParams = lp

        if (view is HudIconButton) {
            view.setBaseOpacity(st.opacity)
        } else {
            view.alpha = st.opacity
        }
    }
}

/**
 * Интерактивный визуальный редактор раскладки HUD (в стиле PUBG / CarX):
 * - Перетаскивание любой кнопки и виджета (мини-карта, спидометр, педали, руль, верхние кнопки) прямо пальцем
 * - Плавное магнитное выравнивание (4dp) по осям соседних кнопок и центру экрана с подсветкой линий
 * - Ползунки «Размер» и «Прозрачность» для выбранного элемента + кнопка «Всем прозр.»
 * - Перекидывание панели настроек вверх/вниз (↕), чтобы она не мешала двигать кнопки
 */
class HudEditorOverlay(
    context: Context,
    private val store: HudLayoutStore,
    private val elementViews: Map<HudElementId, View>,
    private val onApplyAll: () -> Unit,
    private val onFinish: (saved: Boolean) -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()

    private var selectedId: HudElementId = HudElementId.GAS
    private var dragging = false
    private var dragOffX = 0f
    private var dragOffY = 0f
    private var snapLineX: Float = -1f
    private var snapLineY: Float = -1f
    private var panelAtTop = true
    private var updatingSliders = false

    private val editorPanel: LinearLayout
    private val titleTv: TextView
    private val sizeLabelTv: TextView
    private val sizeSeek: SeekBar
    private val alphaLabelTv: TextView
    private val alphaSeek: SeekBar

    private val dimPaint = Paint().apply {
        color = Color.argb(68, 8, 12, 20)
        style = Paint.Style.FILL
    }
    private val centerGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 200, 220, 255)
        style = Paint.Style.STROKE
        strokeWidth = density * 1.0f
        pathEffect = DashPathEffect(floatArrayOf(density * 6f, density * 6f), 0f)
    }
    private val snapGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 110, 232, 255)
        style = Paint.Style.STROKE
        strokeWidth = density * 1.2f
    }
    private val itemOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 220, 230, 245)
        style = Paint.Style.STROKE
        strokeWidth = density * 1.0f
        pathEffect = DashPathEffect(floatArrayOf(density * 4f, density * 3f), 0f)
    }
    private val selectedGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 96, 224, 255)
        style = Paint.Style.STROKE
        strokeWidth = density * 5.0f
    }
    private val selectedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(245, 130, 236, 255)
        style = Paint.Style.STROKE
        strokeWidth = density * 1.8f
    }
    private val tmpRect = RectF()

    init {
        setWillNotDraw(false)
        visibility = View.GONE

        val panelBg = GradientDrawable().apply {
            setColor(Color.argb(214, 14, 18, 28))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(135, 130, 215, 255))
        }

        editorPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
        }

        // Верхняя строка панели: выбранный элемент + подсказка + кнопка переворота ↕
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleTv = TextView(context).apply {
            setTextColor(Color.rgb(142, 234, 255))
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val flipBtn = makePanelBtn("↕", Color.argb(175, 42, 54, 76), minWdp = 34) {
            panelAtTop = !panelAtTop
            updatePanelGravity()
        }
        headerRow.addView(titleTv)
        headerRow.addView(flipBtn)
        editorPanel.addView(headerRow)

        // Строка 1: Ползунок РАЗМЕРА
        val sizeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        sizeLabelTv = TextView(context).apply {
            setTextColor(Color.rgb(228, 234, 244))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        sizeSeek = SeekBar(context).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (updatingSliders || !fromUser) return
                    val id = selectedId
                    val st = store.get(id)
                    ensureCustomPosLocked(id)
                    st.scale = id.minScale + (id.maxScale - id.minScale) * (progress / 100f)
                    applySingleElement(id)
                    updateSliderTexts()
                    invalidate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sizeRow.addView(sizeLabelTv)
        sizeRow.addView(sizeSeek)
        editorPanel.addView(sizeRow)

        // Строка 2: Ползунок ПРОЗРАЧНОСТИ
        val alphaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        alphaLabelTv = TextView(context).apply {
            setTextColor(Color.rgb(228, 234, 244))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        alphaSeek = SeekBar(context).apply {
            max = 80 // 20% .. 100%
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (updatingSliders || !fromUser) return
                    val st = store.get(selectedId)
                    st.opacity = (HudLayoutStore.MIN_OPACITY + progress / 100f).coerceIn(
                        HudLayoutStore.MIN_OPACITY, HudLayoutStore.MAX_OPACITY
                    )
                    applySingleElement(selectedId)
                    updateSliderTexts()
                    invalidate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        alphaRow.addView(alphaLabelTv)
        alphaRow.addView(alphaSeek)
        editorPanel.addView(alphaRow)

        // Строка 3: Кнопки действий (Всем прозр. / Сброс / Отмена / Сохранить)
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        }
        val applyAllAlphaBtn = makePanelBtn("Всем прозр.", Color.argb(185, 34, 66, 98), weight = 1.15f) {
            val op = store.get(selectedId).opacity
            store.setOpacityForAll(op)
            onApplyAll()
            invalidate()
        }
        val resetBtn = makePanelBtn("Сброс", Color.argb(185, 112, 42, 46), weight = 0.85f) {
            store.resetAllToDefaults()
            onApplyAll()
            syncPanelToSelected()
            invalidate()
        }
        val cancelBtn = makePanelBtn("Отмена", Color.argb(185, 52, 58, 72), weight = 0.90f) {
            store.restoreBackup()
            onApplyAll()
            onFinish(false)
        }
        val saveBtn = makePanelBtn("Сохранить", Color.argb(215, 28, 134, 80), weight = 1.10f) {
            store.save()
            onApplyAll()
            onFinish(true)
        }
        btnRow.addView(applyAllAlphaBtn)
        btnRow.addView(resetBtn)
        btnRow.addView(cancelBtn)
        btnRow.addView(saveBtn)
        editorPanel.addView(btnRow)

        addView(
            editorPanel,
            FrameLayout.LayoutParams(dp(344), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { setMargins(0, dp(10), 0, dp(10)) }
        )
    }

    private fun makePanelBtn(
        label: String,
        bgColor: Int,
        weight: Float = 0f,
        minWdp: Int = 0,
        onClick: () -> Unit
    ): TextView {
        val bg = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), Color.argb(105, 225, 235, 255))
        }
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = bg
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = if (weight > 0f) {
                LinearLayout.LayoutParams(0, dp(30), weight).apply { setMargins(dp(3), 0, dp(3), 0) }
            } else {
                LinearLayout.LayoutParams(dp(minWdp), dp(26)).apply { setMargins(dp(4), 0, 0, 0) }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updatePanelGravity() {
        val lp = editorPanel.layoutParams as FrameLayout.LayoutParams
        lp.gravity = (if (panelAtTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        editorPanel.layoutParams = lp
    }

    fun openEditor() {
        store.takeBackup()
        selectedId = HudElementId.GAS
        dragging = false
        snapLineX = -1f
        snapLineY = -1f
        panelAtTop = true
        updatePanelGravity()
        visibility = View.VISIBLE
        syncPanelToSelected()
        invalidate()
    }

    fun closeEditor() {
        dragging = false
        snapLineX = -1f
        snapLineY = -1f
        visibility = View.GONE
    }

    private fun ensureCustomPosLocked(id: HudElementId) {
        val st = store.get(id)
        if (!st.hasCustomPos && width > 0 && height > 0) {
            val v = elementViews[id] ?: return
            val cx = (v.left + v.right) * 0.5f
            val cy = (v.top + v.bottom) * 0.5f
            st.cxNorm = (cx / width.toFloat()).coerceIn(0.01f, 0.99f)
            st.cyNorm = (cy / height.toFloat()).coerceIn(0.01f, 0.99f)
            st.hasCustomPos = true
        }
    }

    private fun applySingleElement(id: HudElementId) {
        val v = elementViews[id] ?: return
        if (width > 0 && height > 0) {
            store.applyToView(id, v, width, height, density)
        }
    }

    private fun syncPanelToSelected() {
        updatingSliders = true
        val id = selectedId
        val st = store.get(id)
        val scaleFrac = ((st.scale - id.minScale) / (id.maxScale - id.minScale)).coerceIn(0f, 1f)
        sizeSeek.progress = (scaleFrac * 100f).roundToInt()
        alphaSeek.progress = ((st.opacity - HudLayoutStore.MIN_OPACITY) * 100f).roundToInt().coerceIn(0, 80)
        updatingSliders = false
        updateSliderTexts()
    }

    private fun updateSliderTexts() {
        val id = selectedId
        val st = store.get(id)
        val sPct = (st.scale * 100f).roundToInt()
        val aPct = (st.opacity * 100f).roundToInt()
        titleTv.text = "НАСТРОЙКА HUD  •  ${id.title} (тащи пальцем)"
        sizeLabelTv.text = "Размер $sPct%"
        alphaLabelTv.text = "Прозр. $aPct%"
    }

    private fun hitTestElement(x: Float, y: Float): HudElementId? {
        val pad = 10f * density
        var best: HudElementId? = null
        var bestD2 = Float.MAX_VALUE
        for ((id, v) in elementViews) {
            if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) continue
            if (x >= v.left - pad && x <= v.right + pad && y >= v.top - pad && y <= v.bottom + pad) {
                val cx = (v.left + v.right) * 0.5f
                val cy = (v.top + v.bottom) * 0.5f
                val dx = x - cx
                val dy = y - cy
                val d2 = dx * dx + dy * dy
                if (d2 < bestD2) {
                    bestD2 = d2
                    best = id
                }
            }
        }
        return best
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (visibility != View.VISIBLE || width <= 0 || height <= 0) return false
        val x = ev.x
        val y = ev.y

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTestElement(x, y)
                if (hit != null) {
                    selectedId = hit
                    ensureCustomPosLocked(hit)
                    val v = elementViews[hit]
                    if (v != null) {
                        val cx = (v.left + v.right) * 0.5f
                        val cy = (v.top + v.bottom) * 0.5f
                        dragOffX = x - cx
                        dragOffY = y - cy
                        dragging = true
                    }
                    syncPanelToSelected()
                    invalidate()
                } else {
                    dragging = false
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    val id = selectedId
                    val v = elementViews[id] ?: return true
                    val st = store.get(id)
                    var targetCx = x - dragOffX
                    var targetCy = y - dragOffY

                    // Лёгкое магнитное выравнивание (4.5dp) по осям соседних кнопок и центру экрана
                    val snapPx = 4.5f * density
                    var bestSnapX = snapPx
                    var bestSnapY = snapPx
                    var foundX = -1f
                    var foundY = -1f

                    val midX = width * 0.5f
                    val midY = height * 0.5f
                    if (abs(targetCx - midX) < bestSnapX) {
                        bestSnapX = abs(targetCx - midX)
                        foundX = midX
                    }
                    if (abs(targetCy - midY) < bestSnapY) {
                        bestSnapY = abs(targetCy - midY)
                        foundY = midY
                    }
                    for ((otherId, ov) in elementViews) {
                        if (otherId == id || ov.visibility != View.VISIBLE || ov.width <= 0) continue
                        val ocx = (ov.left + ov.right) * 0.5f
                        val ocy = (ov.top + ov.bottom) * 0.5f
                        val dx = abs(targetCx - ocx)
                        if (dx < bestSnapX) {
                            bestSnapX = dx
                            foundX = ocx
                        }
                        val dy = abs(targetCy - ocy)
                        if (dy < bestSnapY) {
                            bestSnapY = dy
                            foundY = ocy
                        }
                    }
                    if (foundX >= 0f) targetCx = foundX
                    if (foundY >= 0f) targetCy = foundY
                    snapLineX = foundX
                    snapLineY = foundY

                    val pad = 4f * density
                    val minCx = v.width * 0.5f + pad
                    val maxCx = max(minCx, width - v.width * 0.5f - pad)
                    val minCy = v.height * 0.5f + pad
                    val maxCy = max(minCy, height - v.height * 0.5f - pad)
                    val clampedCx = targetCx.coerceIn(minCx, maxCx)
                    val clampedCy = targetCy.coerceIn(minCy, maxCy)

                    st.hasCustomPos = true
                    st.cxNorm = (clampedCx / width.toFloat()).coerceIn(0.01f, 0.99f)
                    st.cyNorm = (clampedCy / height.toFloat()).coerceIn(0.01f, 0.99f)
                    applySingleElement(id)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                snapLineX = -1f
                snapLineY = -1f
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Лёгкое затемнение фона (3D-сцена остаётся хорошо видна для оценки прозрачности!)
        canvas.drawRect(0f, 0f, w, h, dimPaint)

        // 2. Тонкие центральные направляющие
        canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h, centerGuidePaint)
        canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, centerGuidePaint)

        // 3. Линии магнитного выравнивания при перетаскивании
        if (snapLineX >= 0f) canvas.drawLine(snapLineX, 0f, snapLineX, h, snapGuidePaint)
        if (snapLineY >= 0f) canvas.drawLine(0f, snapLineY, w, snapLineY, snapGuidePaint)

        // 4. Пунктирные контуры всех элементов (чтобы даже при 20% прозрачности было легко их схватить)
        val pad = density * 2.5f
        for ((id, v) in elementViews) {
            if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) continue
            tmpRect.set(v.left - pad, v.top - pad, v.right + pad, v.bottom + pad)
            if (id == selectedId) {
                val cr = if (id == HudElementId.MINIMAP || id == HudElementId.SPEEDO) dp(12).toFloat() else min(tmpRect.width(), tmpRect.height()) * 0.5f
                canvas.drawRoundRect(tmpRect, cr, cr, selectedGlowPaint)
                canvas.drawRoundRect(tmpRect, cr, cr, selectedBorderPaint)
            } else {
                val cr = if (id == HudElementId.MINIMAP || id == HudElementId.SPEEDO) dp(10).toFloat() else min(tmpRect.width(), tmpRect.height()) * 0.5f
                canvas.drawRoundRect(tmpRect, cr, cr, itemOutlinePaint)
            }
        }
    }
}

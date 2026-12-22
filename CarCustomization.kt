package com.example.shutoku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.content.res.ColorStateList
import android.widget.TextView
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class PaintFinish(val id: Int, val label: String) {
    METALLIC(0, "Метал"),
    GLOSS(1, "Глянец"),
    SATIN(2, "Сатин"),
    MATTE(3, "Мат");

    companion object {
        fun fromId(id: Int): PaintFinish = values().firstOrNull { it.id == id } ?: METALLIC
    }
}

// Целые шаги совпадают с дискретностью ползунков и форматом LAN.
class CarStance {
    var rideHeightMm = 0
        private set
    var frontSteps = 0
        private set
    var rearSteps = 0
        private set
    var frontOffsetMm = 0
        private set
    var rearOffsetMm = 0
        private set
    val frontCamberDeg get() = frontSteps * -0.5f
    val rearCamberDeg get() = rearSteps * -0.5f
    val rideHeightM get() = rideHeightMm * 0.001f
    val frontOffsetM get() = frontOffsetMm * 0.001f
    val rearOffsetM get() = rearOffsetMm * 0.001f

    fun set(ride: Int, front: Int, rear: Int, frontMm: Int, rearMm: Int) {
        rideHeightMm = ride.coerceIn(-55, 35)
        frontSteps = front.coerceIn(0, 24)
        rearSteps = rear.coerceIn(0, 24)
        frontOffsetMm = frontMm.coerceIn(-15, 35)
        rearOffsetMm = rearMm.coerceIn(-15, 35)
    }

    fun copyFrom(src: CarStance) {
        set(src.rideHeightMm, src.frontSteps, src.rearSteps, src.frontOffsetMm, src.rearOffsetMm)
    }

    fun applyTo(assembly: CarAssembly) {
        assembly.applyStance(rideHeightM, frontCamberDeg, rearCamberDeg, frontOffsetM, rearOffsetM)
    }
}

class CarDetails {
    var rimColorIdx = 0
        private set
    var caliperColorIdx = 0
        private set
    var windowTintPct = STOCK_TINT
        private set

    fun set(rim: Int, caliper: Int, tint: Int) {
        rimColorIdx = if (rim in 0..10) rim else 0
        caliperColorIdx = if (caliper in 0..8) caliper else 0
        windowTintPct = if (tint in 0..100 && tint % 5 == 0) tint else STOCK_TINT
    }

    fun copyFrom(other: CarDetails) {
        set(other.rimColorIdx, other.caliperColorIdx, other.windowTintPct)
    }

    companion object {
        const val STOCK_TINT = 255
    }
}

// Цвет интерфейса и линейные компоненты PBR рассчитываются один раз.
internal class DetailFinish(
    val label: String, rgb: Int, val metal: Float = 0.18f,
    val rough: Float = 0.20f, val coat: Float = 0.90f, val coatRough: Float = 0.055f
) {
    val swatch = rgb or Color.BLACK
    val red = CarPaintConfig.srgbByteToLinear(rgb ushr 16)
    val green = CarPaintConfig.srgbByteToLinear(rgb ushr 8)
    val blue = CarPaintConfig.srgbByteToLinear(rgb)
}

internal object DetailPalette {
    private val stock = DetailFinish("Сток", 0x526071)
    val rims = arrayOf(
        stock,
        DetailFinish("Полированный хром", 0xEBF4FF, 0.99f, 0.065f, 0.40f, 0.035f),
        DetailFinish("Серебро металлик", 0xBCC5CF, 0.88f, 0.23f, 0.38f),
        DetailFinish("Титан / графит", 0x666E79, 0.86f, 0.27f, 0.32f),
        DetailFinish("Чёрный глянец", 0x171A20, 0.28f, 0.14f, 0.96f),
        DetailFinish("Чёрный мат", 0x27292D, 0.10f, 0.78f, 0.04f, 0.52f),
        DetailFinish("Белый глянец", 0xFAFAF8, 0.10f, 0.17f, 0.95f),
        DetailFinish("TE37 Bronze", 0xAD7444, 0.84f, 0.32f, 0.30f, 0.12f),
        DetailFinish("BBS Gold", 0xF5BA43, 0.94f, 0.18f, 0.56f),
        DetailFinish("Красный металлик", 0xE42A36, 0.68f, 0.21f, 0.80f),
        DetailFinish("Синий металлик", 0x2662EF, 0.70f, 0.20f, 0.82f)
    )
    val calipers = arrayOf(
        stock, DetailFinish("Brembo красный", 0xFF2025), DetailFinish("Ярко-жёлтый", 0xFFEA16),
        DetailFinish("Оранжевый", 0xFF740D), DetailFinish("Кислотно-зелёный", 0xA1FF16),
        DetailFinish("Синий", 0x186AFF), DetailFinish("Фиолетовый", 0xAD43FF),
        DetailFinish("Белый", 0xFFFFFF), DetailFinish("Чёрный глянец", 0x191B20)
    )
}

private enum class TechPreset(
    val title: String, val power: Int, val stiffness: Int, val steer: Int, val lsd: Int, val bias: Int
) {
    STOCK("СТОК", 100, 100, 0, 100, 0),
    STREET("СТРИТ", 115, 115, 4, 115, 68),
    DRIFT("ДРИФТ", 125, 125, 10, 145, 72)
}

class CarTechConfig {
    var powerPct = 100
        private set
    var stiffnessPct = 100
        private set
    var extraSteerDeg = 0
        private set
    var lsdPct = 100
        private set
    var brakeBiasPct = 0
        private set

    fun set(power: Int, stiffness: Int, steer: Int, lsd: Int, bias: Int) {
        powerPct = (power.coerceIn(80, 135) + 2) / 5 * 5
        stiffnessPct = (stiffness.coerceIn(75, 140) + 2) / 5 * 5
        extraSteerDeg = steer.coerceIn(0, 14)
        lsdPct = (lsd.coerceIn(60, 160) + 2) / 5 * 5
        brakeBiasPct = if (bias <= 0) 0 else bias.coerceIn(55, 78)
    }

    fun copyFrom(src: CarTechConfig) {
        powerPct = src.powerPct
        stiffnessPct = src.stiffnessPct
        extraSteerDeg = src.extraSteerDeg
        lsdPct = src.lsdPct
        brakeBiasPct = src.brakeBiasPct
    }
}

class CarPaintConfig(
    var isStock: Boolean = true,
    var hue: Float = 216f,
    var sat: Float = 0.86f,
    var value: Float = 0.84f,
    var finish: PaintFinish = PaintFinish.METALLIC
) {
    val stance = CarStance()
    val details = CarDetails()
    val tech = CarTechConfig()
    private val tmpHsv = FloatArray(3)

    fun copyFrom(other: CarPaintConfig) {
        isStock = other.isStock
        hue = other.hue
        sat = other.sat
        value = other.value
        finish = other.finish
        stance.copyFrom(other.stance)
        details.copyFrom(other.details)
        tech.copyFrom(other.tech)
    }

    fun toSrgbColorInt(): Int {
        tmpHsv[0] = hue.coerceIn(0f, 360f)
        tmpHsv[1] = sat.coerceIn(0f, 1f)
        tmpHsv[2] = value.coerceIn(0.04f, 1f)
        return Color.HSVToColor(tmpHsv)
    }

    fun toLinearRgb(out: FloatArray) {
        val c = toSrgbColorInt()
        val sr = Color.red(c) / 255f
        val sg = Color.green(c) / 255f
        val sb = Color.blue(c) / 255f
        out[0] = sr.toDouble().pow(2.2).toFloat().coerceIn(0.008f, 0.94f)
        out[1] = sg.toDouble().pow(2.2).toFloat().coerceIn(0.008f, 0.94f)
        out[2] = sb.toDouble().pow(2.2).toFloat().coerceIn(0.008f, 0.94f)
    }

    fun setFromColorInt(colorInt: Int, newFinish: PaintFinish = finish) {
        Color.colorToHSV(colorInt, tmpHsv)
        hue = tmpHsv[0].coerceIn(0f, 360f)
        sat = tmpHsv[1].coerceIn(0f, 1f)
        value = tmpHsv[2].coerceIn(0.04f, 1f)
        finish = newFinish
        isStock = false
    }

    fun toHexString(): String {
        val c = toSrgbColorInt()
        return String.format(Locale.US, "#%02X%02X%02X", Color.red(c), Color.green(c), Color.blue(c))
    }

    companion object {
        fun srgbByteToLinear(b: Int): Float {
            val s = (b and 0xFF) / 255f
            return s.toDouble().pow(2.2).toFloat().coerceIn(0.008f, 0.94f)
        }
    }
}

/**
 * Потокобезопасное хранилище покраски кузова для каждого автомобиля (SharedPreferences).
 */
class CarCustomizationStore(context: Context) {
    companion object {
        private const val PREFS_NAME = "shutoku_car_paint_v1"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val configs = Array(CarId.values().size) { idx -> defaultConfigFor(CarId.values()[idx]) }

    init {
        load()
    }

    private fun defaultConfigFor(carId: CarId): CarPaintConfig = when (carId) {
        CarId.SKYLINE_R34 -> CarPaintConfig(true, 214f, 0.88f, 0.86f, PaintFinish.METALLIC) // Bayside Blue старт при выборе своего цвета
        CarId.TOYOTA_SUPRA -> CarPaintConfig(true, 272f, 0.72f, 0.68f, PaintFinish.METALLIC) // Midnight Purple
        CarId.DODGE_CHALLENGER -> CarPaintConfig(true, 355f, 0.86f, 0.74f, PaintFinish.METALLIC) // Hellcat Crimson
    }

    fun load() {
        synchronized(lock) {
            for (carId in CarId.values()) {
                val def = defaultConfigFor(carId)
                val p = carId.name.lowercase()
                val cfg = configs[carId.index]
                cfg.tech.set(
                    prefs.getInt("${p}_power_pct", 100),
                    prefs.getInt("${p}_stiffness_pct", 100),
                    prefs.getInt("${p}_steer_deg", 0),
                    prefs.getInt("${p}_lsd_pct", 100),
                    prefs.getInt("${p}_brake_bias_pct", 0)
                )
                cfg.details.set(
                    prefs.getInt("${p}_rim", 0),
                    prefs.getInt("${p}_caliper", 0),
                    prefs.getInt("${p}_tint", CarDetails.STOCK_TINT)
                )
                cfg.stance.set(
                    prefs.getInt("${p}_ride_mm", 0),
                    prefs.getInt("${p}_front_half_deg", 0),
                    prefs.getInt("${p}_rear_half_deg", 0),
                    prefs.getInt("${p}_front_mm", 0),
                    prefs.getInt("${p}_rear_mm", 0)
                )
                cfg.isStock = prefs.getBoolean("${p}_stock", true)
                cfg.hue = prefs.getFloat("${p}_h", def.hue).coerceIn(0f, 360f)
                cfg.sat = prefs.getFloat("${p}_s", def.sat).coerceIn(0f, 1f)
                cfg.value = prefs.getFloat("${p}_v", def.value).coerceIn(0.04f, 1f)
                cfg.finish = PaintFinish.fromId(prefs.getInt("${p}_f", def.finish.id))
            }
        }
    }

    fun save() {
        val ed = prefs.edit()
        synchronized(lock) {
            for (carId in CarId.values()) {
                val p = carId.name.lowercase()
                val cfg = configs[carId.index]
                ed.putInt("${p}_power_pct", cfg.tech.powerPct)
                ed.putInt("${p}_stiffness_pct", cfg.tech.stiffnessPct)
                ed.putInt("${p}_steer_deg", cfg.tech.extraSteerDeg)
                ed.putInt("${p}_lsd_pct", cfg.tech.lsdPct)
                ed.putInt("${p}_brake_bias_pct", cfg.tech.brakeBiasPct)
                ed.putInt("${p}_rim", cfg.details.rimColorIdx)
                ed.putInt("${p}_caliper", cfg.details.caliperColorIdx)
                ed.putInt("${p}_tint", cfg.details.windowTintPct)
                ed.putInt("${p}_ride_mm", cfg.stance.rideHeightMm)
                ed.putInt("${p}_front_half_deg", cfg.stance.frontSteps)
                ed.putInt("${p}_rear_half_deg", cfg.stance.rearSteps)
                ed.putInt("${p}_front_mm", cfg.stance.frontOffsetMm)
                ed.putInt("${p}_rear_mm", cfg.stance.rearOffsetMm)
                ed.putBoolean("${p}_stock", cfg.isStock)
                ed.putFloat("${p}_h", cfg.hue)
                ed.putFloat("${p}_s", cfg.sat)
                ed.putFloat("${p}_v", cfg.value)
                ed.putInt("${p}_f", cfg.finish.id)
            }
        }
        ed.apply()
    }

    fun copyTech(carId: CarId, out: CarTechConfig) {
        synchronized(lock) { out.copyFrom(configs[carId.index].tech) }
    }

    fun updateTech(carId: CarId, src: CarTechConfig) {
        synchronized(lock) { configs[carId.index].tech.copyFrom(src) }
    }

    fun copyConfig(carId: CarId, out: CarPaintConfig) {
        synchronized(lock) {
            out.copyFrom(configs[carId.index])
        }
    }

    fun updateConfig(carId: CarId, src: CarPaintConfig) {
        synchronized(lock) {
            configs[carId.index].copyFrom(src)
        }
    }
}

/**
 * 2D-квадрат выбора насыщенности (X: 0..100%) и яркости (Y: 100%..4%) для выбранного оттенка Hue.
 * Позволяет подобрать любой оттенок — от белоснежного и пастели до глубоких тёмных тонов и чистого чёрного.
 */
class SatValSquareView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private var hue = 216f
    private var sat = 0.85f
    private var value = 0.80f
    private val hsv = floatArrayOf(216f, 1f, 1f)

    private val rect = RectF()
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.1f
        color = Color.argb(120, 225, 232, 244)
    }
    private val thumbOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 2.2f
        color = Color.WHITE
    }
    private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.2f
        color = Color.argb(200, 12, 16, 24)
    }

    var onColorChanged: ((sat: Float, value: Float) -> Unit)? = null

    fun setHsv(h: Float, s: Float, v: Float) {
        val hueChanged = (h != hue)
        hue = h.coerceIn(0f, 360f)
        sat = s.coerceIn(0f, 1f)
        value = v.coerceIn(0.04f, 1f)
        if (hueChanged) rebuildSatShader()
        invalidate()
    }

    private fun rebuildSatShader() {
        if (width <= 0 || height <= 0) return
        hsv[0] = hue; hsv[1] = 1f; hsv[2] = 1f
        val pureHueColor = Color.HSVToColor(hsv)
        satPaint.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            Color.WHITE, pureHueColor,
            Shader.TileMode.CLAMP
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = density * 7.5f
        rect.set(pad, pad, w - pad, h - pad)
        rebuildSatShader()
        valPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            Color.TRANSPARENT, Color.BLACK,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cr = density * 8f
        canvas.drawRoundRect(rect, cr, cr, satPaint)
        canvas.drawRoundRect(rect, cr, cr, valPaint)
        canvas.drawRoundRect(rect, cr, cr, borderPaint)

        val cx = rect.left + sat * rect.width()
        val cy = rect.top + (1f - ((value - 0.04f) / 0.96f).coerceIn(0f, 1f)) * rect.height()
        val tr = density * 6.5f
        canvas.drawCircle(cx, cy, tr, thumbOuterPaint)
        canvas.drawCircle(cx, cy, tr - density * 1.8f, thumbInnerPaint)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (rect.width() <= 1f || rect.height() <= 1f) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val ns = ((ev.x - rect.left) / rect.width()).coerceIn(0f, 1f)
                val ny = ((ev.y - rect.top) / rect.height()).coerceIn(0f, 1f)
                val nv = (0.04f + (1f - ny) * 0.96f).coerceIn(0.04f, 1f)
                sat = ns
                value = nv
                onColorChanged?.invoke(sat, value)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
}

/**
 * Радужная шкала оттенка (Hue 0°..360°) для выбора любого базового цвета спектра.
 */
class HueSliderView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private var hue = 216f
    private val rect = RectF()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.0f
        color = Color.argb(120, 225, 232, 244)
    }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.4f
        color = Color.argb(210, 14, 18, 28)
    }

    var onHueChanged: ((hue: Float) -> Unit)? = null

    fun setHue(h: Float) {
        hue = h.coerceIn(0f, 360f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val padX = density * 6f
        val padY = density * 4f
        rect.set(padX, padY, w - padX, h - padY)
        barPaint.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cr = rect.height() * 0.5f
        canvas.drawRoundRect(rect, cr, cr, barPaint)
        canvas.drawRoundRect(rect, cr, cr, borderPaint)

        val cx = rect.left + (hue / 360f).coerceIn(0f, 1f) * rect.width()
        val cy = rect.centerY()
        val tr = min(height * 0.44f, density * 8.5f)
        canvas.drawCircle(cx, cy, tr, thumbFillPaint)
        canvas.drawCircle(cx, cy, tr, thumbStrokePaint)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (rect.width() <= 1f) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val nh = (((ev.x - rect.left) / rect.width()).coerceIn(0f, 1f)) * 360f
                hue = nh
                onHueChanged?.invoke(hue)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
}

/**
 * Компактная боковая панель покраски кузова в 3D-гараже (полупрозрачное стекло,
 * оставляет левую часть экрана свободной для вращения автомобиля на 360° и зума).
 */
class CarPaintPanel(
    context: Context,
    private val onLiveChange: (CarId, CarPaintConfig) -> Unit,
    private val onTechChange: (CarId, CarTechConfig) -> Unit,
    private val onDone: () -> Unit
) : ScrollView(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).roundToInt()

    private var activeCarId: CarId = CarId.SKYLINE_R34
    private val editCfg = CarPaintConfig()

    private val rimLabel = TextView(context)
    private val caliperLabel = TextView(context)
    private val tintLabel = TextView(context)
    private val tintBar = SeekBar(context)
    private val rimDots = Array(DetailPalette.rims.size) { TextView(context) }
    private val caliperDots = Array(DetailPalette.calipers.size) { TextView(context) }
    private val techPresets = TechPreset.values()
    private val presetRow = LinearLayout(context)
    private val techBars = Array(5) { SeekBar(context) }
    private val techLabels = Array(5) { TextView(context) }
    private val stanceBars = Array(5) { SeekBar(context) }
    private val stanceLabels = Array(5) { TextView(context) }
    private val previewSwatch: View
    private val hexLabel: TextView
    private val satValView: SatValSquareView
    private val hueSlider: HueSliderView
    private val finishButtons = ArrayList<Pair<PaintFinish, TextView>>(4)

    private val quickPresetColors = intArrayOf(
        Color.rgb(240, 242, 246), // Жемчужный белый
        Color.rgb(22, 102, 228),  // Bayside Blue
        Color.rgb(112, 42, 196),  // Midnight Purple
        Color.rgb(208, 24, 38),   // Nismo Crimson
        Color.rgb(26, 186, 98),   // Изумрудный JDM
        Color.rgb(235, 168, 28),  // Золотой / Солнечный
        Color.rgb(142, 152, 166), // Титановый металлик
        Color.rgb(18, 20, 26)     // Глубокий чёрный
    )

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        visibility = View.GONE

        isClickable = true
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(158, 38, 42, 50),
                Color.argb(176, 18, 20, 26),
                Color.argb(190, 10, 12, 16)
            )
        ).apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.argb(118, 214, 220, 232))
        }
        background = bg

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
        }

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val stancePage = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tabs = LinearLayout(context).apply { setPadding(0, 0, 0, dp(6)) }
        val detailsPage = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val techPage = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val pages = arrayOf(content, stancePage, detailsPage, techPage)
        val titles = arrayOf("ЦВЕТ", "СТЕНС", "ДЕТАЛИ", "ТЮНИНГ")
        column.addView(tabs)
        for (i in pages.indices) {
            val button = makeActionBtn(titles[i], 0x92334758.toInt(), 0x98131c26.toInt(), 0x99bcdbef.toInt(), 1f) {
                for (j in pages.indices) {
                    pages[j].visibility = if (j == i) View.VISIBLE else View.GONE
                    tabs.getChildAt(j).alpha = if (j == i) 1f else 0.55f
                }
                scrollTo(0, 0)
            }
            button.textSize = 10.5f
            button.setSingleLine(true)
            button.layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                setMargins(dp(1), 0, dp(1), 0)
            }
            button.alpha = if (i == 0) 1f else 0.55f
            tabs.addView(button)
            pages[i].visibility = if (i == 0) View.VISIBLE else View.GONE
            column.addView(pages[i])
        }
        buildDetailsPage(detailsPage)
        buildTechPage(techPage)
        val names = arrayOf("Посадка", "Развал П", "Развал З", "Вылет П", "Вылет З")
        val tint = ColorStateList.valueOf(Color.rgb(171, 222, 252))
        for (i in names.indices) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(context).apply {
                text = names[i]
                textSize = 12f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(stanceLabels[i].apply {
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(tint)
            })
            stancePage.addView(row)
            val bar = stanceBars[i]
            bar.max = when (i) { 0 -> 90; 1, 2 -> 24; else -> 50 }
            bar.contentDescription = names[i]
            bar.progressTintList = tint
            bar.thumbTintList = tint
            bar.setOnTouchListener { view, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    editCfg.stance.set(stanceBars[0].progress - 55, stanceBars[1].progress,
                        stanceBars[2].progress, stanceBars[3].progress - 15, stanceBars[4].progress - 15)
                    updateStanceLabel(i)
                    onLiveChange(activeCarId, editCfg)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
            stancePage.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(29)))
        }

        // 1. Заголовок + живой индикатор цвета и HEX
        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val titleTv = TextView(context).apply {
            text = "ЦВЕТ КУЗОВА"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        previewSwatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                setMargins(0, 0, dp(5), 0)
            }
        }
        hexLabel = TextView(context).apply {
            setTextColor(Color.rgb(182, 224, 252))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        headRow.addView(titleTv)
        headRow.addView(previewSwatch)
        headRow.addView(hexLabel)
        content.addView(headRow)

        // 2. 2D-квадрат оттенков (насыщенность x яркость)
        satValView = SatValSquareView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(108))
            onColorChanged = { s, v ->
                editCfg.isStock = false
                editCfg.sat = s
                editCfg.value = v
                notifyLive()
            }
        }
        content.addView(satValView)

        // 3. Радужная шкала Hue (0..360°)
        hueSlider = HueSliderView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24)).apply {
                setMargins(0, dp(6), 0, dp(6))
            }
            onHueChanged = { h ->
                editCfg.isStock = false
                editCfg.hue = h
                satValView.setHsv(editCfg.hue, editCfg.sat, editCfg.value)
                notifyLive()
            }
        }
        content.addView(hueSlider)

        // 4. Быстрые пресеты (8 популярных цветов)
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(7))
        }
        for (cInt in quickPresetColors) {
            val dot = View(context).apply {
                isClickable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(cInt)
                    setStroke(dp(1), Color.argb(190, 235, 240, 248))
                }
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    editCfg.setFromColorInt(cInt, editCfg.finish)
                    notifyLive()
                }
            }
            swatchRow.addView(dot)
        }
        content.addView(swatchRow)

        // 5. Тип покрытия: Металлик / Глянец / Сатин / Мат
        val finishRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(7))
        }
        for (fin in PaintFinish.values()) {
            val fBtn = TextView(context).apply {
                text = fin.label
                textSize = 10.5f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(4), dp(2), dp(4))
                layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    editCfg.isStock = false
                    editCfg.finish = fin
                    syncControlsFromCfg()
                    notifyLive()
                }
            }
            finishButtons.add(Pair(fin, fBtn))
            finishRow.addView(fBtn)
        }
        content.addView(finishRow)

        // 6. Нижняя строка: СТОК (заводской цвет/ливрея) + ГОТОВО
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val stockBtn = makeActionBtn(
            label = "СТОК",
            topCol = Color.argb(148, 56, 60, 70),
            botCol = Color.argb(168, 20, 22, 28),
            strokeCol = Color.argb(118, 212, 218, 230),
            weight = 0.9f
        ) {
            if (techPage.visibility == View.VISIBLE) {
                selectTechPreset(TechPreset.STOCK)
            } else if (detailsPage.visibility == View.VISIBLE) {
                editCfg.details.set(0, 0, CarDetails.STOCK_TINT)
                syncDetails()
                onLiveChange(activeCarId, editCfg)
            } else if (stancePage.visibility == View.VISIBLE) {
                editCfg.stance.set(0, 0, 0, 0, 0)
                syncStance()
                onLiveChange(activeCarId, editCfg)
            } else {
                editCfg.isStock = true
                notifyLive()
            }
        }
        val doneBtn = makeActionBtn(
            label = "ГОТОВО",
            topCol = Color.argb(168, 32, 118, 76),
            botCol = Color.argb(184, 16, 64, 42),
            strokeCol = Color.argb(175, 138, 238, 186),
            weight = 1.1f
        ) {
            onDone()
        }
        bottomRow.addView(stockBtn)
        bottomRow.addView(doneBtn)
        column.addView(bottomRow)
        addView(column)
    }

    private fun makeActionBtn(
        label: String,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        weight: Float,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            isClickable = true
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topCol, botCol)
            ).apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), strokeCol)
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(32), weight).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener { onClick() }
        }
    }

    fun bindCar(carId: CarId, currentCfg: CarPaintConfig) {
        activeCarId = carId
        editCfg.copyFrom(currentCfg)
        scrollTo(0, 0)
        syncStance()
        syncDetails()
        syncTech()
        syncControlsFromCfg()
    }

    private fun buildTechPage(page: LinearLayout) {
        presetRow.setPadding(0, 0, 0, dp(4))
        for (preset in techPresets) {
            val button = makeActionBtn(preset.title, 0x98415E72.toInt(), 0xAD142332.toInt(),
                0xC19BD9FA.toInt(), 1f) { selectTechPreset(preset) }
            button.textSize = 11f
            button.setSingleLine(true)
            presetRow.addView(button)
        }
        page.addView(presetRow)
        val titles = arrayOf("Мощность", "Подвеска", "Выворот", "Дифф LSD", "Тормоза П")
        val steps = intArrayOf(11, 13, 14, 20, 23)
        val accent = ColorStateList.valueOf(Color.rgb(171, 222, 252))
        for (i in techBars.indices) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(context).apply {
                text = titles[i]
                textSize = 12f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(techLabels[i].apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                setTextColor(accent)
            })
            page.addView(row)
            val bar = techBars[i]
            bar.max = steps[i]
            bar.keyProgressIncrement = 1
            bar.contentDescription = titles[i]
            bar.progressTintList = accent
            bar.thumbTintList = accent
            bar.setOnTouchListener { v, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val tech = editCfg.tech
                    // Нулевой маркер заводского баланса не теряется при настройке других узлов.
                    val bias = if (i == 4) 55 + progress else tech.brakeBiasPct
                    tech.set(80 + techBars[0].progress * 5, 75 + techBars[1].progress * 5,
                        techBars[2].progress, 60 + techBars[3].progress * 5, bias)
                    updateTechLabels()
                    onTechChange(activeCarId, tech)
                }
            })
            page.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(25)))
        }
    }

    private fun selectTechPreset(preset: TechPreset) {
        editCfg.tech.set(preset.power, preset.stiffness, preset.steer, preset.lsd, preset.bias)
        syncTech()
        onTechChange(activeCarId, editCfg.tech)
    }

    private fun effectiveBrakePct(): Int {
        val bias = editCfg.tech.brakeBiasPct
        return if (bias > 0) bias else (CarCatalog.byId(activeCarId).physicsProfile.frontBrakeBias * 100f).roundToInt()
    }

    private fun syncTech() {
        val t = editCfg.tech
        techBars[0].progress = (t.powerPct - 80) / 5
        techBars[1].progress = (t.stiffnessPct - 75) / 5
        techBars[2].progress = t.extraSteerDeg
        techBars[3].progress = (t.lsdPct - 60) / 5
        techBars[4].progress = effectiveBrakePct() - 55
        updateTechLabels()
    }

    private fun updateTechLabels() {
        val t = editCfg.tech
        techLabels[0].text = "${t.powerPct}%"
        techLabels[1].text = "${t.stiffnessPct}%"
        techLabels[2].text = if (t.extraSteerDeg == 0) "0°" else "+${t.extraSteerDeg}°"
        techLabels[3].text = "${t.lsdPct}%"
        val bias = effectiveBrakePct()
        techLabels[4].text = if (t.brakeBiasPct == 0) "Сток · $bias%" else "$bias%"
        for (i in techPresets.indices) {
            val p = techPresets[i]
            val active = p.power == t.powerPct && p.stiffness == t.stiffnessPct &&
                p.steer == t.extraSteerDeg && p.lsd == t.lsdPct && p.bias == t.brakeBiasPct
            val button = presetRow.getChildAt(i)
            button.isSelected = active
            button.alpha = if (active) 1f else 0.58f
        }
    }

    private fun buildDetailsPage(page: LinearLayout) {
        val accent = Color.rgb(171, 222, 252)
        fun heading(title: String, value: TextView) {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), dp(4), dp(3), dp(3))
            }
            row.addView(TextView(context).apply {
                text = title
                textSize = 11f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            value.setTextColor(accent)
            value.textSize = 11.5f
            value.gravity = Gravity.END
            value.typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            row.addView(value, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            page.addView(row)
        }
        fun grid(dots: Array<TextView>, palette: Array<DetailFinish>, rims: Boolean) {
            val cols = (dots.size + 1) / 2
            for (r in 0..1) {
                val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
                for (i in r * cols until min(dots.size, (r + 1) * cols)) {
                    val dot = dots[i]
                    dot.contentDescription = palette[i].label
                    dot.gravity = Gravity.CENTER
                    dot.setTextColor(Color.WHITE)
                    dot.textSize = 13f
                    if (i == 0) dot.text = "↺"
                    dot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(palette[i].swatch)
                    }
                    val cell = android.widget.FrameLayout(context)
                    cell.addView(dot, android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                    cell.contentDescription = palette[i].label
                    cell.setOnClickListener {
                        val d = editCfg.details
                        if (rims) d.set(i, d.caliperColorIdx, d.windowTintPct)
                        else d.set(d.rimColorIdx, i, d.windowTintPct)
                        syncDetails()
                        onLiveChange(activeCarId, editCfg)
                    }
                    row.addView(cell, LinearLayout.LayoutParams(dp(36), dp(34)))
                }
                page.addView(row)
            }
        }
        heading("ДИСКИ", rimLabel)
        grid(rimDots, DetailPalette.rims, true)
        heading("СУППОРТЫ", caliperLabel)
        grid(caliperDots, DetailPalette.calipers, false)
        heading("ТОНИРОВКА", tintLabel)
        tintBar.max = 20
        tintBar.contentDescription = "Тонировка"
        tintBar.progressTintList = ColorStateList.valueOf(accent)
        tintBar.thumbTintList = tintBar.progressTintList
        tintBar.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        tintBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {
                if (editCfg.details.windowTintPct == CarDetails.STOCK_TINT) changeTint(bar.progress)
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) changeTint(progress)
            }
        })
        page.addView(tintBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)))
    }

    private fun changeTint(progress: Int) {
        val d = editCfg.details
        d.set(d.rimColorIdx, d.caliperColorIdx, progress * 5)
        tintLabel.text = "${d.windowTintPct}%"
        onLiveChange(activeCarId, editCfg)
    }

    private fun syncDetails() {
        val d = editCfg.details
        fun highlight(dots: Array<TextView>, index: Int) {
            for (i in dots.indices) {
                val active = i == index
                dots[i].isSelected = active
                if (i != 0) {
                    val swatch = if (dots === rimDots) DetailPalette.rims[i] else DetailPalette.calipers[i]
                    dots[i].setTextColor(if (swatch.green > 0.4f) Color.BLACK else Color.WHITE)
                    dots[i].text = if (active) "✓" else ""
                }
                (dots[i].background as GradientDrawable).setStroke(
                    dp(if (active) 3 else 1), if (active) Color.WHITE else 0x777C8D9D
                )
            }
        }
        highlight(rimDots, d.rimColorIdx)
        highlight(caliperDots, d.caliperColorIdx)
        rimLabel.text = DetailPalette.rims[d.rimColorIdx].label
        caliperLabel.text = DetailPalette.calipers[d.caliperColorIdx].label
        val stock = d.windowTintPct == CarDetails.STOCK_TINT
        tintBar.progress = if (stock) 12 else d.windowTintPct / 5
        tintLabel.text = if (stock) "Сток" else "${d.windowTintPct}%"
    }

    private fun syncStance() {
        val st = editCfg.stance
        stanceBars[0].progress = st.rideHeightMm + 55
        stanceBars[1].progress = st.frontSteps
        stanceBars[2].progress = st.rearSteps
        stanceBars[3].progress = st.frontOffsetMm + 15
        stanceBars[4].progress = st.rearOffsetMm + 15
        for (i in stanceBars.indices) updateStanceLabel(i)
    }

    private fun updateStanceLabel(i: Int) {
        val value = stanceBars[i].progress
        stanceLabels[i].text = if (i == 1 || i == 2) {
            if (value == 0) "0.0°" else "-${value * 0.5f}°"
        } else {
            val mm = value - (if (i == 0) 55 else 15)
            if (mm > 0) "+$mm мм" else "$mm мм"
        }
    }

    private fun syncControlsFromCfg() {
        satValView.setHsv(editCfg.hue, editCfg.sat, editCfg.value)
        hueSlider.setHue(editCfg.hue)

        val previewCol = if (editCfg.isStock) {
            when (activeCarId) {
                CarId.SKYLINE_R34 -> Color.rgb(172, 24, 34)
                CarId.TOYOTA_SUPRA -> Color.rgb(108, 58, 162)
                CarId.DODGE_CHALLENGER -> Color.rgb(20, 22, 28)
            }
        } else {
            editCfg.toSrgbColorInt()
        }
        previewSwatch.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(previewCol)
            setStroke(dp(1), Color.argb(210, 245, 248, 255))
        }
        hexLabel.text = if (editCfg.isStock) "СТОК" else editCfg.toHexString()

        for ((fin, btn) in finishButtons) {
            val active = (!editCfg.isStock && editCfg.finish == fin)
            btn.setTextColor(if (active) Color.WHITE else Color.rgb(198, 204, 214))
            btn.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (active) {
                    intArrayOf(Color.argb(186, 86, 94, 112), Color.argb(198, 44, 48, 60))
                } else {
                    intArrayOf(Color.argb(122, 42, 46, 54), Color.argb(142, 16, 18, 24))
                }
            ).apply {
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), if (active) Color.argb(230, 232, 238, 252) else Color.argb(85, 205, 212, 224))
            }
        }
    }

    private fun notifyLive() {
        syncControlsFromCfg()
        onLiveChange(activeCarId, editCfg)
    }
}

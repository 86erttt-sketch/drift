package com.example.shutoku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class HudIconType {
    GAS,
    BRAKE,
    HANDBRAKE,
    STEER_LEFT,
    STEER_RIGHT,
    RESTART,
    CAMERA,
    DRIVE_CAM,
    GARAGE,
    QUALITY,
    HUD_EDIT,
    PAINT
}

/**
 * Минималистичная полупрозрачная круглая кнопка управления в едином стиле:
 * - Матовый тёмный градиент + тонкая светлая обводка + мягкий отклик нажатия
 * - Все иконки рисуются чистым вектором (идеальная чёткость на любом DPI, 0 аллокаций в onDraw)
 */
class HudIconButton(
    context: Context,
    private val iconType: HudIconType,
    initialBadge: String = ""
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var pressedVisual = false
    private var badgeText: String = initialBadge
    private var accentColor: Int = Color.rgb(180, 152, 255)
    var baseOpacity: Float = 1.0f
        private set

    fun setAccentColor(colorInt: Int) {
        if (accentColor != colorInt) {
            accentColor = colorInt
            invalidate()
        }
    }

    fun setBaseOpacity(value: Float) {
        baseOpacity = value.coerceIn(0.20f, 1.0f)
        if (!pressedVisual) {
            alpha = baseOpacity
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val innerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(232, 224, 228, 234)
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(236, 228, 232, 238)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        color = Color.argb(226, 236, 240, 248)
    }

    private val workPath = Path()
    private val cutPath = Path()
    private val workRect = RectF()

    private var normalBgShader: Shader? = null
    private var pressedBgShader: Shader? = null

    fun setPressedVisual(pressed: Boolean) {
        if (pressedVisual != pressed) {
            pressedVisual = pressed
            scaleX = if (pressed) 0.93f else 1.0f
            scaleY = if (pressed) 0.93f else 1.0f
            invalidate()
        }
    }

    fun setBadge(text: String) {
        if (badgeText != text) {
            badgeText = text
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = min(w, h) * 0.5f
        if (r <= 1f) return

        // Мягкий полупрозрачный тёмный градиент в стиле эталонной круглой педали (без глухой черноты)
        normalBgShader = LinearGradient(
            0f, cy - r, 0f, cy + r,
            intArrayOf(
                Color.argb(136, 48, 52, 58),
                Color.argb(148, 24, 26, 30),
                Color.argb(162, 12, 14, 18)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        pressedBgShader = RadialGradient(
            cx, cy, r,
            intArrayOf(
                Color.argb(196, 82, 88, 102),
                Color.argb(182, 34, 38, 46)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = min(w, h) * 0.5f - density * 1.0f
        if (r <= 2f) return

        // 1. Полупрозрачный круглый корпус
        bgPaint.shader = if (pressedVisual) pressedBgShader else normalBgShader
        canvas.drawCircle(cx, cy, r, bgPaint)

        // Тонкий внутренний стеклянный блик по контуру
        innerGlowPaint.strokeWidth = density * 0.9f
        innerGlowPaint.color = if (pressedVisual) Color.argb(88, 220, 228, 255) else Color.argb(34, 255, 255, 255)
        canvas.drawCircle(cx, cy, r - density * 1.4f, innerGlowPaint)

        // Чёткая тонкая внешняя рамка
        borderPaint.strokeWidth = density * (if (pressedVisual) 1.55f else 1.15f)
        borderPaint.color = if (pressedVisual) Color.argb(228, 232, 238, 255) else Color.argb(122, 210, 216, 226)
        canvas.drawCircle(cx, cy, r, borderPaint)

        val fgAlpha = if (pressedVisual) 255 else 224
        iconFillPaint.color = Color.argb(fgAlpha, 226, 230, 236)
        iconStrokePaint.color = Color.argb(fgAlpha, 230, 234, 240)

        when (iconType) {
            HudIconType.GAS -> drawGasPedalIcon(canvas, cx, cy, r)
            HudIconType.BRAKE -> drawBrakePedalIcon(canvas, cx, cy, r)
            HudIconType.HANDBRAKE -> drawHandbrakeIcon(canvas, cx, cy, r)
            HudIconType.STEER_LEFT -> drawChevronIcon(canvas, cx, cy, r, left = true)
            HudIconType.STEER_RIGHT -> drawChevronIcon(canvas, cx, cy, r, left = false)
            HudIconType.RESTART -> drawRestartIcon(canvas, cx, cy, r)
            HudIconType.CAMERA -> drawCameraIcon(canvas, cx, cy, r)
            HudIconType.DRIVE_CAM -> drawDriveCamIcon(canvas, cx, cy, r)
            HudIconType.GARAGE -> drawGarageIcon(canvas, cx, cy, r)
            HudIconType.QUALITY -> drawQualityBadge(canvas, cx, cy, r)
            HudIconType.HUD_EDIT -> drawHudEditIcon(canvas, cx, cy, r)
            HudIconType.PAINT -> drawPaintIcon(canvas, cx, cy, r)
        }
    }

    /**
     * Спортивная педаль газа — переработанный вектор по эталонной иконке:
     * скошенный верхний правый край, скруглённые углы и сквозные диагональные прорези (EVEN_ODD).
     */
    private fun drawGasPedalIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val pw = r * 0.56f
        val ph = r * 1.14f
        val left = cx - pw * 0.50f
        val right = cx + pw * 0.50f
        val top = cy - ph * 0.50f
        val bot = cy + ph * 0.50f
        val cr = pw * 0.16f
        val bevelX = right - pw * 0.28f
        val bevelY = top + ph * 0.36f

        workPath.reset()
        workPath.fillType = Path.FillType.EVEN_ODD
        workPath.moveTo(left + cr, top)
        workPath.lineTo(bevelX - cr * 0.5f, top)
        workPath.quadTo(bevelX + cr * 0.25f, top, bevelX + cr * 0.55f, top + cr * 0.7f)
        workPath.lineTo(right - cr * 0.2f, bevelY - cr * 0.45f)
        workPath.quadTo(right, bevelY, right, bevelY + cr * 0.65f)
        workPath.lineTo(right, bot - cr)
        workPath.quadTo(right, bot, right - cr, bot)
        workPath.lineTo(left + cr, bot)
        workPath.quadTo(left, bot, left, bot - cr)
        workPath.lineTo(left, top + cr)
        workPath.quadTo(left, top, left + cr, top)
        workPath.close()

        // 5 аккуратных диагональных прорезей (сквозной вырез EVEN_ODD — фон круга красиво просвечивает!)
        val slotHalfT = pw * 0.068f
        val slots = arrayOf(
            floatArrayOf(0.24f, 0.20f, 0.46f, 0.11f),
            floatArrayOf(0.22f, 0.37f, 0.60f, 0.22f),
            floatArrayOf(0.22f, 0.54f, 0.74f, 0.35f),
            floatArrayOf(0.22f, 0.71f, 0.76f, 0.51f),
            floatArrayOf(0.24f, 0.86f, 0.76f, 0.67f)
        )
        for (s in slots) {
            val x0 = left + pw * s[0]
            val y0 = top + ph * s[1]
            val x1 = left + pw * s[2]
            val y1 = top + ph * s[3]
            addCapsuleToPath(workPath, x0, y0, x1, y1, slotHalfT)
        }
        canvas.drawPath(workPath, iconFillPaint)
    }

    /** Широкая минималистичная педаль тормоза с 3 сквозными горизонтальными прорезями в едином стиле с газом. */
    private fun drawBrakePedalIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val pw = r * 0.90f
        val ph = r * 0.62f
        val left = cx - pw * 0.5f
        val top = cy - ph * 0.5f
        val cr = ph * 0.26f

        workPath.reset()
        workPath.fillType = Path.FillType.EVEN_ODD
        workRect.set(left, top, left + pw, top + ph)
        workPath.addRoundRect(workRect, cr, cr, Path.Direction.CW)

        val slotHalfT = ph * 0.072f
        val padX = pw * 0.17f
        for (k in 0 until 3) {
            val sy = top + ph * (0.27f + k * 0.23f)
            addCapsuleToPath(workPath, left + padX, sy, left + pw - padX, sy, slotHalfT)
        }
        canvas.drawPath(workPath, iconFillPaint)
    }

    /** Минималистичная иконка рычага ручного тормоза (дрифт-ручник) в едином стиле. */
    private fun drawHandbrakeIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Основание крепления
        val baseY = cy + r * 0.28f
        val baseL = cx - r * 0.42f
        val baseR = cx + r * 0.42f
        val baseH = r * 0.13f
        workRect.set(baseL, baseY, baseR, baseY + baseH)
        canvas.drawRoundRect(workRect, baseH * 0.45f, baseH * 0.45f, iconFillPaint)

        // Ось вращения (шарнир)
        val pivotX = cx - r * 0.24f
        val pivotY = baseY - r * 0.04f
        canvas.drawCircle(pivotX, pivotY, r * 0.12f, iconFillPaint)

        // Наклонный рычаг + утолщённая рукоятка
        iconStrokePaint.strokeWidth = r * 0.13f
        val midX = cx - r * 0.02f
        val midY = cy + r * 0.02f
        canvas.drawLine(pivotX, pivotY, midX, midY, iconStrokePaint)

        iconStrokePaint.strokeWidth = r * 0.21f
        val gripX = cx + r * 0.29f
        val gripY = cy - r * 0.29f
        canvas.drawLine(midX, midY, gripX, gripY, iconStrokePaint)

        // Кнопка фиксатора на торце ручника
        iconStrokePaint.strokeWidth = r * 0.09f
        canvas.drawLine(gripX + r * 0.06f, gripY - r * 0.06f, gripX + r * 0.12f, gripY - r * 0.12f, iconStrokePaint)
    }

    /** Чистые минималистичные стрелки поворота руля < и >. */
    private fun drawChevronIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, left: Boolean) {
        val dir = if (left) -1f else 1f
        val dx = r * 0.24f
        val dy = r * 0.36f
        val shiftX = -dir * r * 0.04f
        workPath.reset()
        workPath.moveTo(cx + shiftX - dir * dx, cy - dy)
        workPath.lineTo(cx + shiftX + dir * dx, cy)
        workPath.lineTo(cx + shiftX - dir * dx, cy + dy)
        iconStrokePaint.strokeWidth = max(density * 2.2f, r * 0.125f)
        canvas.drawPath(workPath, iconStrokePaint)
    }

    /** Круглая стрелка рестарта (Restart). */
    private fun drawRestartIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val ar = r * 0.44f
        workRect.set(cx - ar, cy - ar, cx + ar, cy + ar)
        iconStrokePaint.strokeWidth = max(density * 1.7f, r * 0.115f)
        canvas.drawArc(workRect, -52f, 290f, false, iconStrokePaint)

        // Наконечник стрелки на -52°
        val ang = Math.toRadians(-52.0)
        val tx = cx + (cos(ang) * ar).toFloat()
        val ty = cy + (sin(ang) * ar).toFloat()
        val head = ar * 0.44f
        workPath.reset()
        workPath.moveTo(tx - head * 0.95f, ty - head * 0.05f)
        workPath.lineTo(tx + head * 0.15f, ty + head * 0.15f)
        workPath.lineTo(tx + head * 0.05f, ty - head * 0.92f)
        canvas.drawPath(workPath, iconStrokePaint)
    }

    /** Минималистичная иконка видеокамеры + компактный бейдж режима (если не стандартный CHASE). */
    private fun drawCameraIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val hasTag = badgeText.isNotEmpty()
        val iconCy = if (hasTag) cy - r * 0.13f else cy
        val bw = r * 0.56f
        val bh = r * 0.40f
        val bLeft = cx - r * 0.42f
        val bTop = iconCy - bh * 0.5f

        iconStrokePaint.strokeWidth = max(density * 1.55f, r * 0.095f)
        workRect.set(bLeft, bTop, bLeft + bw, bTop + bh)
        canvas.drawRoundRect(workRect, bh * 0.24f, bh * 0.24f, iconStrokePaint)

        // Объектив/конус справа
        val coneL = bLeft + bw + r * 0.04f
        val coneR = coneL + r * 0.24f
        workPath.reset()
        workPath.moveTo(coneL, iconCy - bh * 0.20f)
        workPath.lineTo(coneR, iconCy - bh * 0.44f)
        workPath.lineTo(coneR, iconCy + bh * 0.44f)
        workPath.lineTo(coneL, iconCy + bh * 0.20f)
        workPath.close()
        canvas.drawPath(workPath, iconStrokePaint)

        if (hasTag) {
            badgePaint.textSize = r * 0.38f
            badgePaint.color = Color.argb(235, 224, 212, 255)
            canvas.drawText(badgeText, cx, cy + r * 0.60f, badgePaint)
        }
    }

    /** Компактная иконка возврата к камере заезда (руль). */
    private fun drawDriveCamIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val wr = r * 0.44f
        iconStrokePaint.strokeWidth = max(density * 1.65f, r * 0.105f)
        canvas.drawCircle(cx, cy, wr, iconStrokePaint)
        canvas.drawCircle(cx, cy, wr * 0.20f, iconFillPaint)
        canvas.drawLine(cx - wr * 0.92f, cy - wr * 0.05f, cx + wr * 0.92f, cy - wr * 0.05f, iconStrokePaint)
        canvas.drawLine(cx, cy + wr * 0.12f, cx, cy + wr * 0.94f, iconStrokePaint)
    }

    /** Минималистичная иконка гаража (крыша бокса + силуэт кузова внутри). */
    private fun drawGarageIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        iconStrokePaint.strokeWidth = max(density * 1.55f, r * 0.095f)
        // Крыша и стены бокса
        workPath.reset()
        workPath.moveTo(cx - r * 0.48f, cy - r * 0.08f)
        workPath.lineTo(cx, cy - r * 0.46f)
        workPath.lineTo(cx + r * 0.48f, cy - r * 0.08f)
        workPath.moveTo(cx - r * 0.36f, cy - r * 0.14f)
        workPath.lineTo(cx - r * 0.36f, cy + r * 0.40f)
        workPath.moveTo(cx + r * 0.36f, cy - r * 0.14f)
        workPath.lineTo(cx + r * 0.36f, cy + r * 0.40f)
        canvas.drawPath(workPath, iconStrokePaint)

        // Компактный силуэт машины внутри
        workRect.set(cx - r * 0.22f, cy + r * 0.14f, cx + r * 0.22f, cy + r * 0.36f)
        canvas.drawRoundRect(workRect, r * 0.07f, r * 0.07f, iconFillPaint)
    }

    /** Компактный круглый переключатель пресета графики (LOW / MED / HIGH / ULT). */
    private fun drawQualityBadge(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val label = if (badgeText == "ULTRA") "ULT" else badgeText.ifEmpty { "HIGH" }
        badgePaint.textSize = r * 0.50f
        badgePaint.color = Color.argb(if (pressedVisual) 255 else 232, 232, 236, 244)
        val fm = badgePaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, cx, baseline, badgePaint)
    }

    /** Минималистичная иконка настройки HUD (три ползунка). */
    private fun drawHudEditIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val halfW = r * 0.44f
        val dy = r * 0.28f
        val knobR = r * 0.115f
        iconStrokePaint.strokeWidth = max(density * 1.45f, r * 0.088f)

        val rows = floatArrayOf(cy - dy, cy, cy + dy)
        val knobPos = floatArrayOf(cx - halfW * 0.35f, cx + halfW * 0.40f, cx - halfW * 0.12f)
        for (i in 0 until 3) {
            val ry = rows[i]
            val kx = knobPos[i]
            canvas.drawLine(cx - halfW, ry, kx - knobR * 1.15f, ry, iconStrokePaint)
            canvas.drawLine(kx + knobR * 1.15f, ry, cx + halfW, ry, iconStrokePaint)
            canvas.drawCircle(kx, ry, knobR, iconFillPaint)
        }
    }

    /** Минималистичная иконка покраски кузова (капля автолака с живым цветом выбранного авто). */
    private fun drawPaintIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val topY = cy - r * 0.46f
        val botY = cy + r * 0.46f
        val midY = cy + r * 0.12f
        val halfW = r * 0.34f

        workPath.reset()
        workPath.moveTo(cx, topY)
        workPath.cubicTo(
            cx + halfW * 0.55f, cy - r * 0.12f,
            cx + halfW, midY - r * 0.08f,
            cx + halfW, midY
        )
        workPath.cubicTo(
            cx + halfW, botY,
            cx - halfW, botY,
            cx - halfW, midY
        )
        workPath.cubicTo(
            cx - halfW, midY - r * 0.08f,
            cx - halfW * 0.55f, cy - r * 0.12f,
            cx, topY
        )
        workPath.close()

        // Живая заливка капли текущим цветом автомобиля + тонкий светлый контур
        val savedFill = iconFillPaint.color
        iconFillPaint.color = Color.argb(if (pressedVisual) 245 else 215, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        canvas.drawPath(workPath, iconFillPaint)
        iconFillPaint.color = savedFill

        iconStrokePaint.strokeWidth = max(density * 1.5f, r * 0.095f)
        canvas.drawPath(workPath, iconStrokePaint)

        // Глянцевый блик внутри капли
        iconStrokePaint.strokeWidth = max(density * 1.2f, r * 0.068f)
        workRect.set(cx - halfW * 0.55f, midY - halfW * 0.42f, cx + halfW * 0.55f, midY + halfW * 0.62f)
        canvas.drawArc(workRect, 128f, 68f, false, iconStrokePaint)
    }

    private fun addCapsuleToPath(path: Path, x0: Float, y0: Float, x1: Float, y1: Float, halfT: Float) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = max(0.001f, sqrt(dx * dx + dy * dy))
        val nx = -dy / len * halfT
        val ny = dx / len * halfT
        val tx = dx / len * halfT * 0.55f
        val ty = dy / len * halfT * 0.55f

        cutPath.reset()
        cutPath.moveTo(x0 + nx, y0 + ny)
        cutPath.lineTo(x1 + nx, y1 + ny)
        cutPath.quadTo(x1 + tx, y1 + ty, x1 - nx, y1 - ny)
        cutPath.lineTo(x0 - nx, y0 - ny)
        cutPath.quadTo(x0 - tx, y0 - ty, x0 + nx, y0 + ny)
        cutPath.close()
        path.addPath(cutPath)
    }
}

/**
 * Компактная полупрозрачная GPS мини-карта (навигатор в верхнем левом углу):
 * - Ориентирована по курсу автомобиля (heading-up), как в современных гонках
 * - Работает на ОБЕИХ локациях (Shutoku C1 Night и Hakone Touge Pass) по реальной трассе Track
 * - Мягкое свечение маршрута впереди машины, вращающийся указатель севера (N) и чёткая стрелка игрока
 * - 0 аллокаций в onDraw()
 */
class MinimapView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density

    private var trackX = FloatArray(0)
    private var trackZ = FloatArray(0)
    private var trackN = 0

    private var carX = 0f
    private var carZ = 0f
    private var carHeading = 0f
    private var nearestIdx = 0

    private var remoteCount = 0
    private val remoteX = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val remoteZ = FloatArray(LocalMultiplayer.MAX_PLAYERS)

    private val bgRect = RectF()
    private val clipPath = Path()
    private val trackPath = Path()
    private val aheadPath = Path()
    private val arrowPath = Path()
    private val northPath = Path()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(104, 16, 18, 24)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.05f
        color = Color.argb(92, 225, 232, 244)
    }
    private val roadOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(72, 10, 12, 16)
    }
    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(145, 160, 168, 180)
    }
    private val aheadGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(82, 180, 152, 255)
    }
    private val aheadCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(232, 228, 218, 255)
    }
    private val arrowShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(150, 20, 14, 34)
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(248, 244, 240, 255)
    }
    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(220, 118, 92, 196)
    }
    private val northTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        color = Color.argb(218, 236, 240, 248)
    }
    private val northTriPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(225, 236, 240, 248)
    }
    private val peerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(95, 76, 224, 255)
    }
    private val peerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(245, 118, 238, 255)
    }
    private val peerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.0f
        color = Color.argb(230, 255, 255, 255)
    }

    fun setTrackPolyline(xs: FloatArray, zs: FloatArray) {
        trackX = xs
        trackZ = zs
        trackN = min(xs.size, zs.size)
        invalidate()
    }

    fun updateCar(
        x: Float, z: Float, headingRad: Float, segIdx: Int,
        peerCount: Int = 0, peerXs: FloatArray? = null, peerZs: FloatArray? = null
    ) {
        carX = x
        carZ = z
        carHeading = headingRad
        nearestIdx = segIdx
        val clamped = peerCount.coerceIn(0, remoteX.size)
        remoteCount = clamped
        if (peerXs != null && peerZs != null) {
            for (i in 0 until clamped) {
                remoteX[i] = peerXs[i]
                remoteZ[i] = peerZs[i]
            }
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = density * 0.8f
        bgRect.set(pad, pad, w - pad, h - pad)
        val cr = min(w, h) * 0.16f
        clipPath.reset()
        clipPath.addRoundRect(bgRect, cr, cr, Path.Direction.CW)

        val scaleRef = min(w, h)
        roadOuterPaint.strokeWidth = scaleRef * 0.068f
        roadPaint.strokeWidth = scaleRef * 0.044f
        aheadGlowPaint.strokeWidth = scaleRef * 0.095f
        aheadCorePaint.strokeWidth = scaleRef * 0.042f
        arrowStrokePaint.strokeWidth = max(density * 1.1f, scaleRef * 0.015f)
        northTextPaint.textSize = scaleRef * 0.115f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return
        val cr = min(w, h) * 0.16f

        // 1. Полупрозрачная подложка навигатора
        canvas.drawRoundRect(bgRect, cr, cr, bgPaint)

        // 2. Внутренний слой карты (обрезан скруглённой рамкой)
        canvas.save()
        canvas.clipPath(clipPath)

        val anchorX = w * 0.50f
        val anchorY = h * 0.60f // Машина чуть ниже центра — видно больше поворотов впереди!
        val worldRangeM = 138f // Охват ~138м вокруг машины
        val pxPerM = (min(w, h) * 0.5f) / worldRangeM

        // Вектор вперёд машины: (sin(h), cos(h)); вектор вправо: (-cos(h), sin(h))
        // В мировой системе Shutoku: forward = (sin(h), cos(h)), left = (cos(h), -sin(h)), значит right = (-cos(h), sin(h))!
        val fwdX = sin(carHeading)
        val fwdZ = cos(carHeading)
        val rightX = -fwdZ
        val rightZ = fwdX

        if (trackN >= 4) {
            // Строим замкнутый контур всей трассы (шаг 4 сегмента -> 240 вершин, идеально плавно и мгновенно!)
            trackPath.reset()
            var first = true
            val step = max(1, trackN / 240)
            var idx = 0
            while (idx < trackN) {
                val dx = trackX[idx] - carX
                val dz = trackZ[idx] - carZ
                val sx = anchorX + (dx * rightX + dz * rightZ) * pxPerM
                val sy = anchorY - (dx * fwdX + dz * fwdZ) * pxPerM
                if (first) {
                    trackPath.moveTo(sx, sy)
                    first = false
                } else {
                    trackPath.lineTo(sx, sy)
                }
                idx += step
            }
            trackPath.close()
            canvas.drawPath(trackPath, roadOuterPaint)
            canvas.drawPath(trackPath, roadPaint)

            // Подсветка ближайшего маршрута впереди машины (~65 сегментов = ~185м)
            aheadPath.reset()
            val startSeg = ((nearestIdx % trackN) + trackN) % trackN
            val aheadSegs = min(68, trackN / 3)
            for (k in 0..aheadSegs step 2) {
                val sIdx = (startSeg + k) % trackN
                val dx = trackX[sIdx] - carX
                val dz = trackZ[sIdx] - carZ
                val sx = anchorX + (dx * rightX + dz * rightZ) * pxPerM
                val sy = anchorY - (dx * fwdX + dz * fwdZ) * pxPerM
                if (k == 0) aheadPath.moveTo(sx, sy) else aheadPath.lineTo(sx, sy)
            }
            canvas.drawPath(aheadPath, aheadGlowPaint)
            canvas.drawPath(aheadPath, aheadCorePaint)
        }

        // 2B. Маркеры соперников в LAN-комнате (голубые точки + привязка к краю карты, если напарник далеко)
        if (remoteCount > 0) {
            val dotR = min(w, h) * 0.044f
            val padEdge = dotR + density * 3.0f
            for (pIdx in 0 until remoteCount) {
                val dx = remoteX[pIdx] - carX
                val dz = remoteZ[pIdx] - carZ
                val rawX = anchorX + (dx * rightX + dz * rightZ) * pxPerM
                val rawY = anchorY - (dx * fwdX + dz * fwdZ) * pxPerM
                val px = rawX.coerceIn(padEdge, w - padEdge)
                val py = rawY.coerceIn(padEdge, h - padEdge)
                canvas.drawCircle(px, py, dotR * 1.9f, peerGlowPaint)
                canvas.drawCircle(px, py, dotR, peerDotPaint)
                canvas.drawCircle(px, py, dotR, peerRingPaint)
            }
        }

        // 3. Чёткая стрелка автомобиля в центре навигатора
        val aSz = min(w, h) * 0.088f
        arrowPath.reset()
        arrowPath.moveTo(anchorX, anchorY - aSz * 1.25f)
        arrowPath.lineTo(anchorX + aSz * 0.88f, anchorY + aSz * 0.92f)
        arrowPath.lineTo(anchorX, anchorY + aSz * 0.45f)
        arrowPath.lineTo(anchorX - aSz * 0.88f, anchorY + aSz * 0.92f)
        arrowPath.close()

        canvas.save()
        canvas.translate(0f, density * 1.1f)
        canvas.drawPath(arrowPath, arrowShadowPaint)
        canvas.restore()
        canvas.drawPath(arrowPath, arrowFillPaint)
        canvas.drawPath(arrowPath, arrowStrokePaint)

        // 4. Компактный указатель Севера (+Z) на краю карты
        val nDirX = rightZ // dot((0,1), right) = rightZ
        val nDirY = -fwdZ  // -dot((0,1), fwd) = -fwdZ
        val nLen = max(0.001f, sqrt(nDirX * nDirX + nDirY * nDirY))
        val ux = nDirX / nLen
        val uy = nDirY / nLen
        val rimDist = min(w, h) * 0.38f
        val nCx = (w * 0.5f + ux * rimDist).coerceIn(w * 0.16f, w * 0.84f)
        val nCy = (h * 0.5f + uy * rimDist).coerceIn(h * 0.19f, h * 0.84f)
        val triR = min(w, h) * 0.042f
        val px = -uy
        val py = ux
        northPath.reset()
        northPath.moveTo(nCx + ux * triR * 1.3f, nCy + uy * triR * 1.3f)
        northPath.lineTo(nCx - ux * triR * 0.7f + px * triR * 0.75f, nCy - uy * triR * 0.7f + py * triR * 0.75f)
        northPath.lineTo(nCx - ux * triR * 0.7f - px * triR * 0.75f, nCy - uy * triR * 0.7f - py * triR * 0.75f)
        northPath.close()
        canvas.drawPath(northPath, northTriPaint)
        canvas.drawText("N", nCx - ux * triR * 2.1f, nCy - uy * triR * 2.1f + northTextPaint.textSize * 0.35f, northTextPaint)

        canvas.restore()

        // 5. Тонкая внешняя рамка навигатора
        canvas.drawRoundRect(bgRect, cr, cr, borderPaint)
    }
}

/**
 * Компактный минималистичный спидометр + дуга тахометра с красивым гоночным шрифтом:
 * - Полупрозрачная дуга + мягко светящаяся шкала оборотов (светло-сиреневый -> красный у отсечки)
 * - Стильный наклонный жирный шрифт скорости, компактная плашка передачи и аккуратная строка круга снизу
 * - 0 аллокаций в onDraw()
 */
class SpeedometerView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density

    private var speedKmh: Int = 0
    private var rpmNorm: Float = 0f
    private var gearLabel: String = "1"
    private var isReversing: Boolean = false
    private var driftDeg: Int = 0
    private var lapSummary: String = "LAP 1 • 00:00.0"

    private val arcRect = RectF()
    private val gearRect = RectF()

    private val arcBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(66, 220, 226, 236)
    }
    private val arcGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(190, 238, 242, 248)
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
        textSkewX = -0.22f
        color = Color.WHITE
        setShadowLayer(density * 3.5f, 0f, density * 1.2f, Color.argb(165, 10, 12, 20))
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.ITALIC)
        color = Color.argb(200, 214, 220, 230)
    }
    private val gearBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(122, 18, 20, 28)
    }
    private val gearBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(115, 220, 226, 240)
    }
    private val gearTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
        textSkewX = -0.15f
        color = Color.WHITE
    }
    private val lapTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        color = Color.argb(212, 224, 230, 240)
        setShadowLayer(density * 2.0f, 0f, density * 0.8f, Color.argb(175, 0, 0, 0))
    }
    private val driftBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
        color = Color.argb(242, 218, 196, 255)
        setShadowLayer(density * 2.5f, 0f, 0f, Color.argb(180, 145, 98, 255))
    }

    fun updateTelemetry(
        speedKmh: Int,
        rpmNorm: Float,
        gear: Int,
        reversing: Boolean,
        driftDeg: Int,
        lap: Int,
        lapTimeSec: Float,
        bestTimeSec: Float
    ) {
        this.speedKmh = speedKmh.coerceAtLeast(0)
        this.rpmNorm = rpmNorm.coerceIn(0f, 1f)
        this.isReversing = reversing
        this.gearLabel = if (reversing || gear <= 0) "R" else gear.toString()
        this.driftDeg = driftDeg
        val curStr = fmtTime(lapTimeSec)
        this.lapSummary = if (bestTimeSec > 0f) {
            "LAP $lap • $curStr • BEST ${fmtTime(bestTimeSec)}"
        } else {
            "LAP $lap • $curStr"
        }
        invalidate()
    }

    private fun fmtTime(sec: Float): String {
        val m = (sec / 60f).toInt()
        val s = sec - m * 60f
        val sInt = s.toInt()
        val tenths = ((s - sInt) * 10f).toInt().coerceIn(0, 9)
        val mStr = if (m < 10) "0$m" else "$m"
        val sStr = if (sInt < 10) "0$sInt" else "$sInt"
        return "$mStr:$sStr.$tenths"
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dialSize = min(w * 0.86f, h * 0.84f)
        val r = dialSize * 0.455f
        arcBgPaint.strokeWidth = max(density * 1.4f, r * 0.058f)
        arcGlowPaint.strokeWidth = max(density * 3.5f, r * 0.155f)
        arcCorePaint.strokeWidth = max(density * 1.8f, r * 0.074f)
        tickPaint.strokeWidth = max(density * 1.0f, r * 0.036f)
        gearBorderPaint.strokeWidth = max(density * 0.8f, r * 0.026f)

        val cx = w * 0.50f
        val cy = r + max(density * 3.5f, arcGlowPaint.strokeWidth * 0.80f)
        arcRect.set(cx - r, cy - r, cx + r, cy + r)

        speedPaint.textSize = r * 0.72f
        unitPaint.textSize = r * 0.25f
        gearTextPaint.textSize = r * 0.30f
        lapTextPaint.textSize = max(density * 6.5f, r * 0.225f)
        driftBadgePaint.textSize = max(density * 7.5f, r * 0.28f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val cx = arcRect.centerX()
        val cy = arcRect.centerY()
        val r = arcRect.width() * 0.5f

        val startDeg = 138f
        val totalSweep = 264f

        // 1. Полупрозрачная базовая дуга шкалы тахометра
        canvas.drawArc(arcRect, startDeg, totalSweep, false, arcBgPaint)

        // 2. Светящаяся динамическая дуга RPM (светло-лавандовый/белый -> янтарно-красный у отсечки)
        val sweep = max(4f, totalSweep * rpmNorm)
        val redT = ((rpmNorm - 0.80f) / 0.20f).coerceIn(0f, 1f)
        val coreR = (232 + (255 - 232) * redT).toInt()
        val coreG = (224 + (88 - 224) * redT).toInt()
        val coreB = (255 + (76 - 255) * redT).toInt()
        val glowR = (182 + (255 - 182) * redT).toInt()
        val glowG = (154 + (72 - 154) * redT).toInt()
        val glowB = (255 + (64 - 255) * redT).toInt()

        arcGlowPaint.color = Color.argb(92, glowR, glowG, glowB)
        arcCorePaint.color = Color.argb(245, coreR, coreG, coreB)
        canvas.drawArc(arcRect, startDeg, sweep, false, arcGlowPaint)
        canvas.drawArc(arcRect, startDeg, sweep, false, arcCorePaint)

        // 3. Риска отсечки (84% дуги)
        val redAng = Math.toRadians((startDeg + totalSweep * 0.84f).toDouble())
        val rc = cos(redAng).toFloat()
        val rs = sin(redAng).toFloat()
        canvas.drawLine(
            cx + rc * (r - density * 3.8f), cy + rs * (r - density * 3.8f),
            cx + rc * (r + density * 2.2f), cy + rs * (r + density * 2.2f),
            tickPaint
        )

        // 4. Скорость красивым наклонным гоночным шрифтом + "km/h"
        canvas.drawText(speedKmh.toString(), cx - density * 1.0f, cy + r * 0.14f, speedPaint)
        canvas.drawText("km/h", cx, cy + r * 0.42f, unitPaint)

        // 5. Компактная плашка текущей передачи в нижней части дуги
        val gHalfW = r * 0.34f
        val gHalfH = r * 0.185f
        val gCy = cy + r * 0.78f
        gearRect.set(cx - gHalfW, gCy - gHalfH, cx + gHalfW, gCy + gHalfH)
        gearBgPaint.color = if (isReversing) Color.argb(148, 128, 34, 34) else Color.argb(122, 18, 20, 28)
        canvas.drawRoundRect(gearRect, gHalfH, gHalfH, gearBgPaint)
        canvas.drawRoundRect(gearRect, gHalfH, gHalfH, gearBorderPaint)
        val gFm = gearTextPaint.fontMetrics
        canvas.drawText(gearLabel, cx, gCy - (gFm.ascent + gFm.descent) * 0.5f, gearTextPaint)

        // 6. Угол дрифта (появляется мягко рядом с плашкой, когда машина в заносе >= 12°)
        if (driftDeg >= 12) {
            canvas.drawText("${driftDeg}°", cx + gHalfW + density * 5f, gCy + gHalfH * 0.55f, driftBadgePaint)
        }

        // 7. Компактная строка круга и лучшего времени под спидометром
        canvas.drawText(lapSummary, cx, h - density * 2.5f, lapTextPaint)
    }
}

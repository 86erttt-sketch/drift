package com.example.shutoku

import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Потокобезопасный неизменяемый снимок геометрии активной трассы для 2D/3D мини-карты
 * (пересоздаётся только при переключении карты Город <-> Touge, 0 аллокаций в кадре).
 */
class MinimapTrackSnapshot(
    val mapId: MapId,
    val count: Int,
    val cx: FloatArray,
    val cz: FloatArray,
    val halfWidth: FloatArray,
    val isBridge: BooleanArray,
    val isTunnel: BooleanArray,
    val minX: Float,
    val maxX: Float,
    val minZ: Float,
    val maxZ: Float,
    val avgRoadHalfW: Float,
    val startDirX: Float,
    val startDirZ: Float
) {
    companion object {
        fun fromTrack(t: Track): MinimapTrackSnapshot {
            // Берём каждый 2-й сегмент (480 узлов на круг — плавность шпилек 100%, вдвое быстрее Canvas)
            val step = 2
            val cnt = t.n / step
            val sx = FloatArray(cnt)
            val sz = FloatArray(cnt)
            val sw = FloatArray(cnt)
            val br = BooleanArray(cnt)
            val tn = BooleanArray(cnt)
            var mnX = Float.POSITIVE_INFINITY
            var mxX = Float.NEGATIVE_INFINITY
            var mnZ = Float.POSITIVE_INFINITY
            var mxZ = Float.NEGATIVE_INFINITY
            var wSum = 0f

            for (k in 0 until cnt) {
                val i = k * step
                val x = t.cx[i]
                val z = t.cz[i]
                sx[k] = x
                sz[k] = z
                sw[k] = t.halfWidth[i]
                br[k] = t.isBridge[i]
                tn[k] = t.isTunnel[i]
                if (x < mnX) mnX = x
                if (x > mxX) mxX = x
                if (z < mnZ) mnZ = z
                if (z > mxZ) mxZ = z
                wSum += t.halfWidth[i]
            }
            return MinimapTrackSnapshot(
                mapId = t.mapId,
                count = cnt,
                cx = sx,
                cz = sz,
                halfWidth = sw,
                isBridge = br,
                isTunnel = tn,
                minX = mnX,
                maxX = mxX,
                minZ = mnZ,
                maxZ = mxZ,
                avgRoadHalfW = wSum / max(1, cnt),
                startDirX = t.tx[0],
                startDirZ = t.tz[0]
            )
        }
    }
}

/**
 * Полупрозрачная мини-карта в стиле GTA 6 для Shutoku Drift:
 * - Матовый полупрозрачный тёмный фон с тонкой ледяной рамкой и лёгкой виньеткой
 * - 3 режима по тапу на саму мини-карту:
 *   1) GPS 3D (по умолчанию): наклонённый вперёд 3D-радар по направлению взгляда, адаптивный зум от скорости
 *   2) 2D RADAR: плоский расширенный радар по курсу движения
 *   3) FULL MAP: обзор всей трассы целиком (север сверху) с вращающейся стрелкой игрока
 * - Неоновая GPS-подсветка предстоящих ~420 м трассы (фиолетово-бирюзовый градиент в духе Vice City / GTA 6),
 *   отдельная индикация тоннелей и мостов, линия старта/финиша, конус обзора, индикатор севера (N) по кромке
 * - Две тонкие полупрозрачные полосы телеметрии снизу в стиле GTA (левая — обороты RPM, правая — интенсивность дрифта)
 * - 0 аллокаций в onDraw() и 0 лишних OpenGL draw calls
 */
class GtaMinimapView(context: Context) : View(context) {
    companion object {
        private const val MODE_GPS_3D = 0
        private const val MODE_RADAR_2D = 1
        private const val MODE_FULL_MAP = 2
    }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private var radarMode = MODE_GPS_3D
    private var trackSnap: MinimapTrackSnapshot? = null

    private var carX = 0f
    private var carZ = 0f
    private var carHeading = 0f
    private var camHeading = 0f
    private var carSpeed = 0f
    private var rpmNorm = 0f
    private var driftNorm = 0f
    private var nearestIdx = 0

    // Плавно сглаженный зум и полосы, чтобы радар не дёргался при резких перекладках
    private var smoothZoomMeters = 135f
    private var smoothRpm = 0f
    private var smoothDrift = 0f
    private var modeLabelFade = 0f

    // Предвыделенные объекты отрисовки (0 GC-нагрузки в игровом цикле!)
    private val mapRect = RectF()
    private val barLeftRect = RectF()
    private val barRightRect = RectF()
    private val clipPath = Path()
    private val fullRoadPath = Path()
    private val bridgePath = Path()
    private val tunnelPath = Path()
    private val gpsPath = Path()
    private val arrowPath = Path()
    private val visionPath = Path()
    private val camera3d = Camera()
    private val tiltMatrix = Matrix()

    private var bgShader: LinearGradient? = null
    private var vignetteShader: RadialGradient? = null
    private var visionShader: RadialGradient? = null
    private var gpsShader: LinearGradient? = null
    private var cachedW = 0
    private var cachedH = 0
    private var cachedTrackRef: MinimapTrackSnapshot? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vigPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.75f)
    }
    private val roadCasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(175, 5, 8, 14)
    }
    private val roadFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val bridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.BUTT
        color = Color.argb(170, 210, 232, 255)
    }
    private val tunnelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.BUTT
        color = Color.argb(155, 52, 68, 92)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)
    }
    private val gpsGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(72, 168, 85, 247)
    }
    private val gpsCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val startLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        color = Color.argb(235, 255, 232, 160)
    }
    private val visionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arrowBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
        strokeWidth = dp(2.0f)
        color = Color.argb(225, 6, 10, 16)
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(248, 246, 250, 255)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.1f)
        color = Color.argb(96, 214, 232, 255)
    }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.0f)
        color = Color.argb(46, 0, 0, 0)
    }
    private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(115, 8, 12, 20)
    }
    private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val northBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(190, 10, 15, 24)
    }
    private val northStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = Color.argb(145, 205, 228, 255)
    }
    private val northTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 244, 248, 255)
        textSize = dp(8.5f)
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 198, 224, 255)
        textSize = dp(8.0f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    init {
        isClickable = false
        isFocusable = false
        setWillNotDraw(false)
    }

    fun cycleMode() {
        radarMode = (radarMode + 1) % 3
        modeLabelFade = 1.0f
        invalidate()
    }

    fun updateFromRenderer(renderer: GameRenderer) {
        val snap = renderer.minimapTrack
        if (snap !== cachedTrackRef) {
            trackSnap = snap
            cachedTrackRef = snap
            rebuildStaticTrackPaths(snap)
        }
        carX = renderer.mapCarX
        carZ = renderer.mapCarZ
        carHeading = renderer.mapCarHeading
        camHeading = renderer.mapCamHeading
        carSpeed = renderer.mapCarSpeed
        rpmNorm = renderer.mapRpmNorm
        driftNorm = renderer.mapDriftNorm
        nearestIdx = renderer.mapNearestIdx

        val speedNorm = (carSpeed / 65f).coerceIn(0f, 1f)
        val targetZoom = when (radarMode) {
            MODE_GPS_3D -> 118f + speedNorm * 95f
            MODE_RADAR_2D -> 168f + speedNorm * 115f
            else -> 200f
        }
        smoothZoomMeters += (targetZoom - smoothZoomMeters) * 0.14f
        smoothRpm += (rpmNorm - smoothRpm) * 0.28f
        smoothDrift += (driftNorm - smoothDrift) * 0.24f
        if (modeLabelFade > 0f) {
            modeLabelFade = max(0f, modeLabelFade - 0.025f)
        }
        invalidate()
    }

    private fun rebuildStaticTrackPaths(snap: MinimapTrackSnapshot?) {
        fullRoadPath.reset()
        bridgePath.reset()
        tunnelPath.reset()
        if (snap == null || snap.count < 3) return

        // Мировая система OpenGL ES в Shutoku правосторонняя (+Z вперёд, -X вправо, +X влево).
        // В координатах карты X_map = -worldX, Y_map = -worldZ (+Z вверх, -X вправо — 0% зеркалирования!).
        fullRoadPath.moveTo(-snap.cx[0], -snap.cz[0])
        for (k in 1 until snap.count) {
            fullRoadPath.lineTo(-snap.cx[k], -snap.cz[k])
        }
        fullRoadPath.close()

        var inBridge = false
        var inTunnel = false
        for (k in 0 until snap.count) {
            val mx = -snap.cx[k]
            val mz = -snap.cz[k]
            if (snap.isBridge[k]) {
                if (!inBridge) {
                    bridgePath.moveTo(mx, mz)
                    inBridge = true
                } else {
                    bridgePath.lineTo(mx, mz)
                }
            } else {
                inBridge = false
            }

            if (snap.isTunnel[k]) {
                if (!inTunnel) {
                    tunnelPath.moveTo(mx, mz)
                    inTunnel = true
                } else {
                    tunnelPath.lineTo(mx, mz)
                }
            } else {
                inTunnel = false
            }
        }
    }

    private fun rebuildSizeShaders(w: Int, h: Int) {
        cachedW = w
        cachedH = h
        val pad = dp(1.5f)
        val barH = dp(4.5f)
        val barGap = dp(3.5f)
        val mapBottom = h - pad - barH - barGap

        mapRect.set(pad, pad, w - pad, mapBottom)
        val midX = w * 0.5f
        val barHalfGap = dp(2.0f)
        barLeftRect.set(pad, mapBottom + barGap, midX - barHalfGap, h - pad)
        barRightRect.set(midX + barHalfGap, mapBottom + barGap, w - pad, h - pad)

        clipPath.reset()
        val corner = dp(9f)
        clipPath.addRoundRect(mapRect, corner, corner, Path.Direction.CW)

        // Полупрозрачная матовая стеклянная подложка в стиле GTA 6
        bgShader = LinearGradient(
            0f, mapRect.top, 0f, mapRect.bottom,
            intArrayOf(
                Color.argb(104, 12, 18, 30),
                Color.argb(122, 9, 14, 24),
                Color.argb(148, 6, 10, 18)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        bgPaint.shader = bgShader

        vignetteShader = RadialGradient(
            mapRect.centerX(), mapRect.centerY(), max(mapRect.width(), mapRect.height()) * 0.68f,
            intArrayOf(Color.TRANSPARENT, Color.argb(56, 4, 7, 13)),
            floatArrayOf(0.58f, 1.0f),
            Shader.TileMode.CLAMP
        )
        vigPaint.shader = vignetteShader

        val coneR = dp(34f)
        visionShader = RadialGradient(
            0f, 0f, coneR,
            intArrayOf(Color.argb(72, 170, 224, 255), Color.argb(18, 120, 200, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        visionPaint.shader = visionShader

        // Неоновый GPS-маршрут в духе GTA 6 (фиолетовый -> бирюзовый)
        gpsShader = LinearGradient(
            mapRect.left, mapRect.bottom, mapRect.right, mapRect.top,
            Color.argb(225, 192, 92, 255),
            Color.argb(230, 56, 224, 255),
            Shader.TileMode.CLAMP
        )
        gpsCorePaint.shader = gpsShader
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 4 || h <= 4) return
        if (w != cachedW || h != cachedH) {
            rebuildSizeShaders(w, h)
        }
        val snap = trackSnap ?: return

        val corner = dp(9f)
        canvas.drawRoundRect(mapRect, corner, corner, bgPaint)

        canvas.save()
        canvas.clipPath(clipPath)

        val anchorX = mapRect.centerX()
        val anchorY = when (radarMode) {
            MODE_GPS_3D -> mapRect.top + mapRect.height() * 0.72f
            MODE_RADAR_2D -> mapRect.top + mapRect.height() * 0.64f
            else -> mapRect.centerY()
        }

        val pxPerMeter: Float
        val viewHeading: Float
        val centerMapX: Float
        val centerMapY: Float

        if (radarMode == MODE_FULL_MAP) {
            val spanX = max(40f, snap.maxX - snap.minX)
            val spanZ = max(40f, snap.maxZ - snap.minZ)
            val padPx = dp(14f)
            val sx = (mapRect.width() - padPx * 2f) / spanX
            val sz = (mapRect.height() - padPx * 2f) / spanZ
            pxPerMeter = min(sx, sz)
            viewHeading = 0f
            centerMapX = -0.5f * (snap.minX + snap.maxX)
            centerMapY = -0.5f * (snap.minZ + snap.maxZ)
        } else {
            pxPerMeter = mapRect.height() / max(50f, smoothZoomMeters)
            viewHeading = camHeading
            centerMapX = -carX
            centerMapY = -carZ
        }

        canvas.save()
        if (radarMode == MODE_GPS_3D) {
            camera3d.save()
            camera3d.setLocation(0f, 0f, -14f)
            camera3d.rotateX(24f)
            camera3d.getMatrix(tiltMatrix)
            camera3d.restore()
            tiltMatrix.preTranslate(-anchorX, -anchorY)
            tiltMatrix.postTranslate(anchorX, anchorY)
            canvas.concat(tiltMatrix)
        }

        val rotDeg = (viewHeading * (180.0 / PI)).toFloat()
        canvas.translate(anchorX, anchorY)
        canvas.rotate(rotDeg)
        canvas.scale(pxPerMeter, pxPerMeter)
        canvas.translate(-centerMapX, -centerMapY)

        drawWorldGrid(canvas, snap, centerMapX, centerMapY, pxPerMeter)

        val roadWWorld = max(snap.avgRoadHalfW * 2.15f, dp(5.4f) / pxPerMeter)
        val casingExtra = dp(2.4f) / pxPerMeter

        roadCasePaint.strokeWidth = roadWWorld + casingExtra
        canvas.drawPath(fullRoadPath, roadCasePaint)

        roadFillPaint.color = if (snap.mapId == MapId.TOUGE_PASS) {
            Color.argb(148, 178, 202, 220)
        } else {
            Color.argb(156, 190, 204, 224)
        }
        roadFillPaint.strokeWidth = roadWWorld
        canvas.drawPath(fullRoadPath, roadFillPaint)

        if (!bridgePath.isEmpty) {
            bridgePaint.strokeWidth = roadWWorld * 0.96f
            canvas.drawPath(bridgePath, bridgePaint)
        }
        if (!tunnelPath.isEmpty) {
            tunnelPaint.strokeWidth = roadWWorld * 0.84f
            canvas.drawPath(tunnelPath, tunnelPaint)
        }

        buildUpcomingGpsPath(snap, nearestIdx)
        if (!gpsPath.isEmpty) {
            gpsGlowPaint.strokeWidth = roadWWorld * 0.88f + dp(3.0f) / pxPerMeter
            canvas.drawPath(gpsPath, gpsGlowPaint)
            gpsCorePaint.strokeWidth = max(roadWWorld * 0.44f, dp(2.2f) / pxPerMeter)
            canvas.drawPath(gpsPath, gpsCorePaint)
        }

        val sLx = snap.startDirZ
        val sLz = -snap.startDirX
        val sHalf = snap.halfWidth[0] * 1.15f
        val s0x = -snap.cx[0]; val s0y = -snap.cz[0]
        startLinePaint.strokeWidth = max(2.4f, dp(2.2f) / pxPerMeter)
        canvas.drawLine(
            s0x - sLx * sHalf, s0y - sLz * sHalf,
            s0x + sLx * sHalf, s0y + sLz * sHalf,
            startLinePaint
        )

        canvas.restore()

        val playerScreenX: Float
        val playerScreenY: Float
        val arrowRotDeg: Float
        if (radarMode == MODE_FULL_MAP) {
            playerScreenX = anchorX + (-carX - centerMapX) * pxPerMeter
            playerScreenY = anchorY + (-carZ - centerMapY) * pxPerMeter
            arrowRotDeg = (-carHeading * (180.0 / PI)).toFloat()
        } else {
            playerScreenX = anchorX
            playerScreenY = anchorY
            var dH = carHeading - viewHeading
            while (dH > PI) dH -= (2.0 * PI).toFloat()
            while (dH < -PI) dH += (2.0 * PI).toFloat()
            arrowRotDeg = (-dH * (180.0 / PI)).toFloat()
        }

        canvas.save()
        canvas.translate(playerScreenX, playerScreenY)
        canvas.rotate(arrowRotDeg)

        if (radarMode != MODE_FULL_MAP) {
            val coneR = dp(32f)
            val coneW = dp(17f)
            visionPath.reset()
            visionPath.moveTo(0f, 0f)
            visionPath.lineTo(-coneW, -coneR)
            visionPath.lineTo(coneW, -coneR)
            visionPath.close()
            canvas.drawPath(visionPath, visionPaint)
        }

        val sz = if (radarMode == MODE_FULL_MAP) dp(5.8f) else dp(7.0f)
        arrowPath.reset()
        arrowPath.moveTo(0f, -sz * 1.25f)
        arrowPath.lineTo(sz * 0.92f, sz * 0.95f)
        arrowPath.lineTo(0f, sz * 0.42f)
        arrowPath.lineTo(-sz * 0.92f, sz * 0.95f)
        arrowPath.close()
        canvas.drawPath(arrowPath, arrowBorderPaint)
        canvas.drawPath(arrowPath, arrowFillPaint)
        canvas.restore()

        canvas.drawRect(mapRect, vigPaint)

        if (modeLabelFade > 0.02f) {
            val lbl = when (radarMode) {
                MODE_GPS_3D -> "GPS 3D"
                MODE_RADAR_2D -> "RADAR 2D"
                else -> "FULL MAP"
            }
            tagTextPaint.alpha = (modeLabelFade * 215f).toInt().coerceIn(0, 215)
            canvas.drawText(lbl, mapRect.right - dp(6f), mapRect.top + dp(11f), tagTextPaint)
        }

        canvas.restore()

        canvas.drawRoundRect(mapRect, corner, corner, innerRimPaint)
        canvas.drawRoundRect(mapRect, corner, corner, borderPaint)

        drawNorthBadge(canvas, viewHeading)
        drawBottomTelemetryBars(canvas)
    }

    private fun drawWorldGrid(
        canvas: Canvas,
        snap: MinimapTrackSnapshot,
        centerMapX: Float,
        centerMapY: Float,
        pxPerMeter: Float
    ) {
        val gridStepM = if (radarMode == MODE_FULL_MAP) 160f else 80f
        val halfSpanM = max(mapRect.width(), mapRect.height()) / max(pxPerMeter, 0.01f) * 1.15f
        gridPaint.strokeWidth = dp(0.75f) / max(pxPerMeter, 0.01f)
        gridPaint.color = if (snap.mapId == MapId.TOUGE_PASS) {
            Color.argb(26, 132, 198, 214)
        } else {
            Color.argb(28, 165, 192, 232)
        }

        val startX = floor((centerMapX - halfSpanM) / gridStepM) * gridStepM
        val endX = centerMapX + halfSpanM
        var gx = startX
        while (gx <= endX) {
            canvas.drawLine(gx, centerMapY - halfSpanM, gx, centerMapY + halfSpanM, gridPaint)
            gx += gridStepM
        }

        val startY = floor((centerMapY - halfSpanM) / gridStepM) * gridStepM
        val endY = centerMapY + halfSpanM
        var gy = startY
        while (gy <= endY) {
            canvas.drawLine(centerMapX - halfSpanM, gy, centerMapX + halfSpanM, gy, gridPaint)
            gy += gridStepM
        }
    }

    private fun buildUpcomingGpsPath(snap: MinimapTrackSnapshot, rawNearestIdx: Int) {
        gpsPath.reset()
        val cnt = snap.count
        if (cnt < 4) return
        val startK = ((rawNearestIdx / 2) % cnt + cnt) % cnt
        val aheadNodes = min(74, cnt - 1)
        gpsPath.moveTo(-snap.cx[startK], -snap.cz[startK])
        for (step in 1..aheadNodes) {
            val k = (startK + step) % cnt
            gpsPath.lineTo(-snap.cx[k], -snap.cz[k])
        }
    }

    private fun drawNorthBadge(canvas: Canvas, viewHeading: Float) {
        val dx = sin(viewHeading)
        val dy = -cos(viewHeading)
        val hw = mapRect.width() * 0.5f - dp(2f)
        val hh = mapRect.height() * 0.5f - dp(2f)
        val tX = if (abs(dx) > 1e-4f) hw / abs(dx) else 1e6f
        val tY = if (abs(dy) > 1e-4f) hh / abs(dy) else 1e6f
        val t = min(tX, tY)
        val bx = mapRect.centerX() + dx * t
        val by = mapRect.centerY() + dy * t

        val r = dp(6.8f)
        canvas.drawCircle(bx, by, r, northBgPaint)
        canvas.drawCircle(bx, by, r, northStrokePaint)
        val textY = by - (northTextPaint.descent() + northTextPaint.ascent()) * 0.5f
        canvas.drawText("N", bx, textY, northTextPaint)
    }

    private fun drawBottomTelemetryBars(canvas: Canvas) {
        val barCorner = dp(2.2f)
        canvas.drawRoundRect(barLeftRect, barCorner, barCorner, barBgPaint)
        canvas.drawRoundRect(barRightRect, barCorner, barCorner, barBgPaint)

        val rpmFrac = smoothRpm.coerceIn(0f, 1f)
        if (rpmFrac > 0.01f) {
            barFillPaint.color = when {
                rpmFrac > 0.86f -> Color.argb(225, 255, 68, 92)
                rpmFrac > 0.68f -> Color.argb(215, 255, 178, 66)
                else -> Color.argb(210, 64, 224, 255)
            }
            val fillR = barLeftRect.left + barLeftRect.width() * rpmFrac
            canvas.drawRoundRect(
                barLeftRect.left, barLeftRect.top, fillR, barLeftRect.bottom,
                barCorner, barCorner, barFillPaint
            )
        }

        val driftFrac = smoothDrift.coerceIn(0f, 1f)
        if (driftFrac > 0.01f) {
            barFillPaint.color = if (driftFrac > 0.65f) {
                Color.argb(225, 255, 92, 205)
            } else {
                Color.argb(210, 180, 96, 255)
            }
            val fillR = barRightRect.left + barRightRect.width() * driftFrac
            canvas.drawRoundRect(
                barRightRect.left, barRightRect.top, fillR, barRightRect.bottom,
                barCorner, barCorner, barFillPaint
            )
        }
    }
}

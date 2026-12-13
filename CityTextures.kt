package com.example.shutoku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Набор текстурных карт GPU для Этапа 2.1 Graphics Polish / ULTRA:
 * - Асфальт (3 карты): Albedo (512/1024/2048), Macro Wet/Roughness/Variation (256/512/1024),
 *   и выделенная Tangent-Space Micro-Aggregate Normal + Mineral Sparkle карта (256/512/1024)
 * - 6 архитектурных пар фасадов Токио (Albedo + Emissive) с глубиной рам и разным светом помещений
 * - Бетон, облицовка тоннелей, 16 неоновых вывесок и 8 японских дорожных знаков
 * - Двухслойная тень под Silvia S15 (128/256/512px) с затенением 4 колёс и объёмный fBM-спрайт дыма
 */
class CityTextures(
    private val tex: TextureManager,
    val resolutionTier: Int,
    val shadowTexSize: Int
) {
    val roadAlbedo: Int
    val roadWetMacro: Int
    val roadNormalDetail: Int
    val concreteAlbedo: Int
    val tunnelWallAlbedo: Int

    val glassFacadeAlbedo: Int
    val glassFacadeEmissive: Int

    val commercialFacadeAlbedo: Int
    val commercialFacadeEmissive: Int

    val residentialFacadeAlbedo: Int
    val residentialFacadeEmissive: Int

    val techFacadeAlbedo: Int
    val techFacadeEmissive: Int

    val showaFacadeAlbedo: Int
    val showaFacadeEmissive: Int

    val brutalistFacadeAlbedo: Int
    val brutalistFacadeEmissive: Int

    val neonSignAtlas: Int
    val gantrySignAtlas: Int

    val smokeSprite: Int
    val carShadowTex: Int

    private val ownedIds = ArrayList<Int>(24)

    init {
        val maxGpu = tex.maxTexSize
        val roadSz = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; else -> 2048 })
        val auxSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; else -> 1024 })
        val concSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; else -> 1024 })
        val facadeSz = min(maxGpu, when (resolutionTier) { 0 -> 512; else -> 1024 })
        val signSz = min(maxGpu, when (resolutionTier) { 0 -> 512; else -> 1024 })
        val shSz = min(maxGpu, shadowTexSize.coerceIn(128, 512))

        fun up(bmp: Bitmap, repeat: Boolean = true, mip: Boolean = true): Int {
            val id = tex.uploadBitmap(bmp, repeatWrap = repeat, generateMipmaps = mip, recycleAfter = true)
            ownedIds.add(id)
            return id
        }

        roadAlbedo = up(buildRoadAlbedo(roadSz))
        roadWetMacro = up(buildRoadWetMacro(auxSz))
        roadNormalDetail = up(buildRoadNormalDetail(auxSz))
        concreteAlbedo = up(buildConcreteBarrier(concSz))
        tunnelWallAlbedo = up(buildTunnelWall(concSz))

        val (ga, ge) = buildGlassSkyscraperPair(facadeSz)
        glassFacadeAlbedo = up(ga); glassFacadeEmissive = up(ge)

        val (ca, ce) = buildCommercialTowerPair(facadeSz)
        commercialFacadeAlbedo = up(ca); commercialFacadeEmissive = up(ce)

        val (ra, re) = buildResidentialTowerPair(facadeSz)
        residentialFacadeAlbedo = up(ra); residentialFacadeEmissive = up(re)

        val (ta, te) = buildTechTowerPair(facadeSz)
        techFacadeAlbedo = up(ta); techFacadeEmissive = up(te)

        val (sa, se) = buildShowaBlockPair(facadeSz)
        showaFacadeAlbedo = up(sa); showaFacadeEmissive = up(se)

        val (ba, be) = buildBrutalistTowerPair(facadeSz)
        brutalistFacadeAlbedo = up(ba); brutalistFacadeEmissive = up(be)

        neonSignAtlas = up(buildNeonSignAtlas(signSz), repeat = false)
        gantrySignAtlas = up(buildGantrySignAtlas(signSz), repeat = false)

        smokeSprite = up(buildSmokeSprite(256), repeat = false)
        carShadowTex = up(buildCarShadowTexture(shSz), repeat = false, mip = false)
    }

    fun release() {
        for (i in 0 until ownedIds.size) {
            tex.deleteTexture(ownedIds[i])
        }
        ownedIds.clear()
    }

    private fun hash2(ix: Int, iy: Int, seed: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0x7FFFFFFF) / 2147483647f
    }

    private fun tileableNoise(u: Float, v: Float, periodX: Int, periodY: Int, seed: Int): Float {
        val x = u * periodX
        val y = v * periodY
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        val x0 = ((ix % periodX) + periodX) % periodX
        val x1 = (x0 + 1) % periodX
        val y0 = ((iy % periodY) + periodY) % periodY
        val y1 = (y0 + 1) % periodY
        val a = hash2(x0, y0, seed)
        val b = hash2(x1, y0, seed)
        val c = hash2(x0, y1, seed)
        val d = hash2(x1, y1, seed)
        val ab = a + (b - a) * sx
        val cd = c + (d - c) * sx
        return ab + (cd - ab) * sy
    }

    /**
     * ПРИОРИТЕТ №1 — РЕАЛИСТИЧНЫЙ АСФАЛЬТ SHUTOKU:
     * - Плотная мелкая каменная крошка (минеральный агрегат с естественным разбросом оттенков камня)
     * - Накаты шин в 4 полосах + тонкий тёмный масляный след по центру полос
     * - Продольные швы укладки и тонкие трещины (без заметного повторяющегося поперечного стыка!)
     * - Реалистичная изношенная японская разметка с микрозерном световозвращающей краски
     */
    private fun buildRoadAlbedo(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        val rnd = Random(101)
        val laneCenters = floatArrayOf(0.15f, 0.38f, 0.62f, 0.85f)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val nMacro = tileableNoise(u, v, 4, 4, 11)
                val nMid = tileableNoise(u, v, 18, 18, 23)
                val nFine = tileableNoise(u, v, 72, 72, 37)
                val nMicro = tileableNoise(u, v, 192, 192, 59)

                // Многомасштабный минеральный агрегат: мелкие зёрна тёмного базальта + редкие светлые вкрапления кварца
                val r1 = rnd.nextFloat()
                val grit = (r1 - 0.5f) * 0.088f
                val pebble = when {
                    r1 > 0.962f -> 0.068f
                    r1 < 0.065f -> -0.042f
                    else -> 0f
                }

                // Накаты колёс (более гладкий и тёмный асфальт) + лёгкий масляный центр полосы
                var wear = 0f
                var oilCenter = 0f
                for (lc in laneCenters) {
                    val d1 = (u - (lc - 0.036f)) / 0.025f
                    val d2 = (u - (lc + 0.036f)) / 0.025f
                    val dc = (u - lc) / 0.022f
                    wear += max(0f, 1f - d1 * d1) * 0.14f + max(0f, 1f - d2 * d2) * 0.14f
                    oilCenter += max(0f, 1f - dc * dc) * 0.08f
                }

                // Лёгкий пыльный налёт и грязь у бетонных обочин
                val edgeDist = min(u, 1f - u)
                val shoulderDust = max(0f, 1f - edgeDist / 0.052f) * 0.11f
                val gutterDark = max(0f, 1f - edgeDist / 0.014f) * 0.09f

                // Реалистичный нейтральный графит (микро-сдвиги тёплый/холодный по зёрнам камня)
                val base = (
                    0.155f +
                        nMacro * 0.034f +
                        nMid * 0.030f +
                        nFine * 0.026f +
                        nMicro * 0.022f +
                        grit +
                        pebble -
                        wear * 0.040f -
                        oilCenter * 0.025f +
                        shoulderDust -
                        gutterDark
                    ).coerceIn(0.055f, 0.36f)

                val warmTint = (nFine - 0.5f) * 0.025f
                val r = ((base * (0.985f + warmTint)) * 255f).toInt().coerceIn(0, 255)
                val g = ((base * 1.000f) * 255f).toInt().coerceIn(0, 255)
                val b = ((base * (1.022f - warmTint)) * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 1024f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Тонкие продольные битумные швы укладки полос
        p.color = Color.argb(110, 14, 15, 17)
        p.strokeWidth = 2.4f * sc
        for (seamU in floatArrayOf(0.258f, 0.742f)) {
            canvas.drawLine(seamU * sz, 0f, seamU * sz, sz.toFloat(), p)
        }

        // Тонкие неровные битумные заливки трещин (естественные микродефекты)
        p.color = Color.argb(95, 13, 14, 16)
        p.strokeWidth = 1.8f * sc
        val crRnd = Random(309)
        for (c in 0 until 20) {
            var cx = crRnd.nextFloat() * sz
            var cy = crRnd.nextFloat() * sz
            for (s in 0 until 6) {
                val nx = cx + (crRnd.nextFloat() - 0.5f) * 24f * sc
                val ny = cy + crRnd.nextFloat() * 24f * sc
                canvas.drawLine(cx, cy, nx, ny, p)
                cx = nx; cy = ny
            }
        }

        // Двойная янтарная осевая линия (реалистичный оттенок термопластика)
        p.style = Paint.Style.FILL
        p.color = Color.argb(226, 214, 154, 40)
        canvas.drawRect(sz * 0.490f, 0f, sz * 0.496f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.504f, 0f, sz * 0.510f, sz.toFloat(), p)

        // Краевые белые линии обочины
        p.color = Color.argb(222, 214, 218, 224)
        canvas.drawRect(sz * 0.032f, 0f, sz * 0.042f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.958f, 0f, sz * 0.968f, sz.toFloat(), p)

        // Пунктиры между полосами
        for (dashU in floatArrayOf(0.256f, 0.744f)) {
            val x0 = sz * (dashU - 0.0052f)
            val x1 = sz * (dashU + 0.0052f)
            canvas.drawRect(x0, 72f * sc, x1, 368f * sc, p)
            canvas.drawRect(x0, 584f * sc, x1, 880f * sc, p)
        }

        // Реалистичные потёртости и просвечивание зерна асфальта сквозь краску разметки
        p.color = Color.argb(62, 34, 35, 38)
        for (k in 0 until 220) {
            val rx = crRnd.nextFloat() * sz
            val ry = crRnd.nextFloat() * sz
            canvas.drawRect(rx, ry, rx + (4f + crRnd.nextFloat() * 12f) * sc, ry + (2f + crRnd.nextFloat() * 4f) * sc, p)
        }

        return bmp
    }

    /**
     * Карта макро-неоднородности и локальной влажности в мировых координатах (без повторения!):
     * R = естественные локальные влажные пятна (~18-22% дороги, плавные рваные границы)
     * G = макро-вариация оттенка асфальта (заплатки, выцветание, свежий битум — убирает однородность!)
     * B = базовая шероховатость (сухой асфальт 0.78..0.94, влажный 0.16..0.34)
     */
    private fun buildRoadWetMacro(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                // Органическая форма локальных влажных участков (не сплошные круги и не зеркало!)
                val p1 = tileableNoise(u, v, 4, 6, 71)
                val p2 = tileableNoise(u, v, 11, 15, 83)
                val p3 = tileableNoise(u, v, 29, 29, 97)
                val rawWet = p1 * 0.50f + p2 * 0.34f + p3 * 0.16f
                val wetLin = ((rawWet - 0.59f) / 0.21f).coerceIn(0f, 1f)
                val wetSmooth = wetLin * wetLin * (3f - 2f * wetLin) * 0.86f

                // Макро-вариация тона асфальта (разные партии укладки, заплатки, износ)
                val m1 = tileableNoise(u, v, 3, 5, 163)
                val m2 = tileableNoise(u, v, 9, 13, 179)
                val macroTone = (m1 * 0.62f + m2 * 0.38f).coerceIn(0f, 1f)

                val rough = (0.86f - wetSmooth * 0.64f + (m2 - 0.5f) * 0.14f).coerceIn(0.16f, 0.94f)
                pixels[y * sz + x] = Color.argb(
                    255,
                    (wetSmooth * 255f).toInt().coerceIn(0, 255),
                    (macroTone * 255f).toInt().coerceIn(0, 255),
                    (rough * 255f).toInt().coerceIn(0, 255)
                )
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * Выделенная Tangent-Space карта микрорельефа асфальта:
     * R = нормаль X (0.5 = ровно), G = нормаль Z (0.5 = ровно),
     * B = маска микрограней каменной крошки (реалистичное едва заметное поблёскивание кварца в фарах).
     */
    private fun buildRoadNormalDetail(sz: Int): Bitmap {
        val height = FloatArray(sz * sz)
        val sparkle = FloatArray(sz * sz)
        val rnd = Random(547)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 16, 16, 311)
                val n2 = tileableNoise(u, v, 48, 48, 331)
                val n3 = tileableNoise(u, v, 128, 128, 353)
                val grain = rnd.nextFloat()
                height[y * sz + x] = n1 * 0.34f + n2 * 0.30f + n3 * 0.20f + grain * 0.16f
                // Редкие яркие микрофасетки минерального заполнителя
                sparkle[y * sz + x] = if (grain > 0.935f) ((grain - 0.935f) / 0.065f) else 0f
            }
        }

        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        val strength = 3.2f
        for (y in 0 until sz) {
            val ym = (y + sz - 1) % sz
            val yp = (y + 1) % sz
            for (x in 0 until sz) {
                val xm = (x + sz - 1) % sz
                val xp = (x + 1) % sz
                val dx = (height[y * sz + xp] - height[y * sz + xm]) * strength
                val dz = (height[yp * sz + x] - height[ym * sz + x]) * strength
                val len = sqrt(dx * dx + 1f + dz * dz)
                val nx = ((-dx / len) * 0.5f + 0.5f).coerceIn(0f, 1f)
                val nz = ((-dz / len) * 0.5f + 0.5f).coerceIn(0f, 1f)
                val sp = sparkle[y * sz + x].coerceIn(0f, 1f)
                pixels[y * sz + x] = Color.argb(
                    255,
                    (nx * 255f).toInt(),
                    (nz * 255f).toInt(),
                    (sp * 255f).toInt()
                )
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    private fun buildConcreteBarrier(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 6, 6, 211)
                val n2 = tileableNoise(u, v, 24, 24, 227)
                val n3 = tileableNoise(u, v, 64, 64, 239)
                val streak = tileableNoise(u, v * 0.25f, 36, 4, 251)
                val grime = (1f - v) * 0.20f + streak * 0.08f
                val lum = (0.41f + n1 * 0.14f + n2 * 0.08f + n3 * 0.05f - grime).coerceIn(0.13f, 0.68f)
                val r = (lum * 0.98f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.99f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.02f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(150, 22, 24, 28)
        p.strokeWidth = 3f * sc
        for (i in 0 until 4) {
            val px = i * (sz / 4f)
            canvas.drawLine(px, 0f, px, sz.toFloat(), p)
        }
        canvas.drawLine(0f, sz * 0.5f, sz.toFloat(), sz * 0.5f, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(125, 18, 20, 24)
        for (row in intArrayOf(128, 384)) {
            for (col in intArrayOf(64, 192, 320, 448)) {
                canvas.drawCircle(col * sc, row * sc, 4.2f * sc, p)
            }
        }
        return bmp
    }

    private fun buildTunnelWall(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        canvas.drawColor(Color.rgb(36, 40, 46))
        p.color = Color.rgb(26, 29, 34)
        for (i in 0 until 8) {
            val x = i * (sz / 8f)
            canvas.drawRect(x, 0f, x + 5f * sc, sz * 0.52f, p)
        }

        val tileTop = sz * 0.52f
        p.color = Color.rgb(122, 126, 130)
        canvas.drawRect(0f, tileTop, sz.toFloat(), sz * 0.90f, p)

        p.color = Color.argb(105, 42, 46, 52)
        p.strokeWidth = 1.6f * sc
        for (r in 0 until 8) {
            val ry = tileTop + r * ((sz * 0.38f) / 8f)
            canvas.drawLine(0f, ry, sz.toFloat(), ry, p)
        }
        for (c in 0 until 16) {
            val cx = c * (sz / 16f)
            canvas.drawLine(cx, tileTop, cx, sz * 0.90f, p)
        }

        p.style = Paint.Style.FILL
        p.color = Color.rgb(198, 152, 44)
        canvas.drawRect(0f, sz * 0.68f, sz.toFloat(), sz * 0.705f, p)
        p.color = Color.rgb(44, 46, 50)
        canvas.drawRect(0f, sz * 0.90f, sz.toFloat(), sz.toFloat(), p)
        return bmp
    }

    /** Фасад 1: современный стеклянный небоскрёб (Синдзюку) с глубокими рамами и потолочными светильниками. */
    private fun buildGlassSkyscraperPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(18, 23, 32)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(701)
        val cols = 16; val rows = 16
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val isMechFloor = (r == 7 || r == 15)
            val floorActivity = if (isMechFloor) 0.03f else 0.14f + rnd.nextFloat() * 0.44f
            val y0 = r * ch
            pa.color = Color.rgb(28, 34, 44)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.23f, pa)
            // Тёмный карниз под перекрытием для имитации глубины
            pa.color = Color.rgb(12, 16, 22)
            ca.drawRect(0f, y0 + ch * 0.23f, sz.toFloat(), y0 + ch * 0.27f, pa)

            var c = 0
            while (c < cols) {
                val span = 2 + rnd.nextInt(4)
                val lit = rnd.nextFloat() < floorActivity
                val intensity = if (lit) 0.28f + rnd.nextFloat() * 0.65f else 0f
                val toneChoice = rnd.nextFloat()
                val baseColor = when {
                    toneChoice < 0.56f -> Color.rgb(206, 224, 246)
                    toneChoice < 0.84f -> Color.rgb(236, 224, 198)
                    else -> Color.rgb(168, 212, 238)
                }

                for (k in 0 until span) {
                    val col = c + k
                    if (col >= cols) break
                    val x0 = col * cw
                    val wx0 = x0 + 3.5f * sc; val wy0 = y0 + ch * 0.27f
                    val wx1 = x0 + cw - 3.5f * sc; val wy1 = y0 + ch - 3.5f * sc

                    pa.color = if (isMechFloor) Color.rgb(24, 28, 34) else Color.rgb(15, 22, 34)
                    ca.drawRect(wx0, wy0, wx1, wy1, pa)
                    pa.color = Color.rgb(42, 48, 60)
                    ca.drawRect(x0, y0, x0 + 3.5f * sc, y0 + ch, pa)

                    if (lit && !isMechFloor && rnd.nextFloat() < 0.85f) {
                        val b = (intensity * (0.72f + rnd.nextFloat() * 0.28f)).coerceIn(0.18f, 0.95f)
                        val cr = (Color.red(baseColor) * b).toInt()
                        val cg = (Color.green(baseColor) * b).toInt()
                        val cb = (Color.blue(baseColor) * b).toInt()
                        pe.shader = LinearGradient(
                            wx0, wy0, wx0, wy1,
                            Color.rgb(cr, cg, cb),
                            Color.rgb((cr * 0.30f).toInt(), (cg * 0.30f).toInt(), (cb * 0.30f).toInt()),
                            Shader.TileMode.CLAMP
                        )
                        ce.drawRect(wx0 + sc, wy0 + sc, wx1 - sc, wy1 - sc, pe)
                        pe.shader = null
                        // Яркая полоска потолочного светильника внутри офиса (эффект глубины комнаты)
                        pe.color = Color.argb(165, min(255, cr + 35), min(255, cg + 35), min(255, cb + 35))
                        ce.drawRect(wx0 + 6f * sc, wy0 + 3f * sc, wx1 - 6f * sc, wy0 + 6.5f * sc, pe)

                        if (rnd.nextFloat() < 0.42f) {
                            pe.color = Color.argb(125, 12, 16, 22)
                            ce.drawRect(wx0, wy0, wx1, wy0 + (wy1 - wy0) * (0.22f + rnd.nextFloat() * 0.36f), pe)
                        }
                        if (rnd.nextFloat() < 0.55f) {
                            pe.color = Color.argb(150, 10, 12, 16)
                            ce.drawRect(wx0 + 4f * sc, wy1 - 9f * sc, wx1 - 4f * sc, wy1, pe)
                        }
                    }
                }
                c += span
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 2: коммерческая башня Сибуи с колоннами, блоками кондиционеров и двухстворчатыми окнами. */
    private fun buildCommercialTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(44, 46, 52)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(809)
        val cols = 10; val rows = 14
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(58, 60, 66)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.27f, pa)
            pa.color = Color.rgb(22, 24, 28)
            ca.drawRect(0f, y0 + ch * 0.27f, sz.toFloat(), y0 + ch * 0.34f, pa)

            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(62, 64, 70)
                ca.drawRect(x0, y0, x0 + 10f * sc, y0 + ch, pa)

                val wx0 = x0 + 12f * sc; val wy0 = y0 + ch * 0.34f
                val wx1 = x0 + cw - 8f * sc; val wy1 = y0 + ch - 6f * sc
                pa.color = Color.rgb(18, 22, 28)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)
                val midX = (wx0 + wx1) * 0.5f
                pa.color = Color.rgb(38, 42, 48)
                ca.drawRect(midX - 2f * sc, wy0, midX + 2f * sc, wy1, pa)

                val roll = rnd.nextFloat()
                if (roll < 0.34f) {
                    val b = 0.28f + rnd.nextFloat() * 0.65f
                    val colRgb = when {
                        roll < 0.16f -> Color.rgb((236 * b).toInt(), (210 * b).toInt(), (168 * b).toInt())
                        roll < 0.29f -> Color.rgb((218 * b).toInt(), (232 * b).toInt(), (248 * b).toInt())
                        else -> Color.rgb((205 * b).toInt(), (226 * b).toInt(), (235 * b).toInt())
                    }
                    pe.shader = LinearGradient(
                        wx0, wy0, wx0, wy1,
                        colRgb,
                        Color.rgb((Color.red(colRgb) * 0.4f).toInt(), (Color.green(colRgb) * 0.4f).toInt(), (Color.blue(colRgb) * 0.4f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, midX - 2f * sc, wy1 - 2f * sc, pe)
                    if (rnd.nextFloat() < 0.72f) {
                        ce.drawRect(midX + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                    }
                    pe.shader = null
                }

                if (rnd.nextFloat() < 0.38f) {
                    pa.color = Color.rgb(70, 72, 78)
                    ca.drawRect(wx0 + 4f * sc, y0 + 5f * sc, wx0 + 28f * sc, y0 + 18f * sc, pa)
                    pa.color = Color.rgb(22, 24, 28)
                    ca.drawCircle(wx0 + 16f * sc, y0 + 11.5f * sc, 4.5f * sc, pa)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 3: японская жилая многоэтажка (Mansion) с глубокими балконами, перилами и шторами. */
    private fun buildResidentialTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(62, 58, 56)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(919)
        val cols = 8; val rows = 14
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        pa.color = Color.argb(38, 26, 24, 24)
        for (i in 0 until 64) ca.drawLine(0f, i * (sz / 64f), sz.toFloat(), i * (sz / 64f), pa)

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                // Глубокая теневая ниша балкона
                pa.color = Color.rgb(18, 20, 24)
                ca.drawRect(x0 + 8f * sc, y0 + 10f * sc, x0 + cw - 8f * sc, y0 + ch - 4f * sc, pa)

                val gx0 = x0 + 16f * sc; val gy0 = y0 + 14f * sc
                val gx1 = x0 + cw - 16f * sc; val gy1 = y0 + ch * 0.66f
                pa.color = Color.rgb(16, 20, 26)
                ca.drawRect(gx0, gy0, gx1, gy1, pa)

                if (rnd.nextFloat() < 0.26f) {
                    val b = 0.28f + rnd.nextFloat() * 0.60f
                    val warm = rnd.nextFloat() < 0.80f
                    val cr = ((if (warm) 238 else 206) * b).toInt()
                    val cg = ((if (warm) 208 else 222) * b).toInt()
                    val cb = ((if (warm) 162 else 240) * b).toInt()
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx1 - 2f * sc, gy1, pe)
                    if (rnd.nextFloat() < 0.58f) {
                        pe.color = Color.argb(132, 28, 22, 18)
                        ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx0 + (gx1 - gx0) * 0.46f, gy1, pe)
                    }
                }

                val railTop = y0 + ch * 0.62f
                pa.color = Color.rgb(74, 72, 74)
                ca.drawRect(x0 + 6f * sc, railTop, x0 + cw - 6f * sc, y0 + ch - 3f * sc, pa)
                pa.color = Color.rgb(102, 104, 112)
                ca.drawRect(x0 + 6f * sc, railTop - 4f * sc, x0 + cw - 6f * sc, railTop, pa)
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 4: хай-тек башня Роппонги / Гинза (ленточное остекление и алюминиевые пояса). */
    private fun buildTechTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(28, 32, 38)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1103)
        val rows = 18
        val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(46, 50, 58)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.36f, pa)
            pa.color = Color.rgb(30, 34, 42)
            ca.drawRect(0f, y0 + ch * 0.16f, sz.toFloat(), y0 + ch * 0.22f, pa)

            val gy0 = y0 + ch * 0.38f; val gy1 = y0 + ch * 0.94f
            pa.color = Color.rgb(12, 18, 28)
            ca.drawRect(0f, gy0, sz.toFloat(), gy1, pa)

            val segs = 12
            val sw = sz.toFloat() / segs
            val floorLit = rnd.nextFloat() < 0.44f
            for (s in 0 until segs) {
                val x0 = s * sw
                pa.color = Color.rgb(38, 44, 54)
                ca.drawRect(x0, gy0, x0 + 3f * sc, gy1, pa)
                if (floorLit && rnd.nextFloat() < 0.62f) {
                    val b = 0.26f + rnd.nextFloat() * 0.62f
                    val cool = rnd.nextFloat() < 0.68f
                    val cr = ((if (cool) 196 else 236) * b).toInt()
                    val cg = ((if (cool) 224 else 218) * b).toInt()
                    val cb = ((if (cool) 248 else 184) * b).toInt()
                    pe.shader = LinearGradient(
                        x0, gy0, x0, gy1,
                        Color.rgb(cr, cg, cb),
                        Color.rgb((cr * 0.32f).toInt(), (cg * 0.32f).toInt(), (cb * 0.32f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(x0 + 4f * sc, gy0 + 2f * sc, x0 + sw - 2f * sc, gy1 - 2f * sc, pe)
                    pe.shader = null
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 5: плотный городской квартал Showa / Izakaya (тёплые витрины и мелкая плитка). */
    private fun buildShowaBlockPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(54, 48, 46)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1237)
        val cols = 10; val rows = 10
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            val isGround = (r == rows - 1 || r == rows - 2)
            for (c in 0 until cols) {
                val x0 = c * cw
                val shade = 44 + rnd.nextInt(18)
                pa.color = Color.rgb(shade + 6, shade + 2, shade)
                ca.drawRect(x0 + 2f * sc, y0 + 2f * sc, x0 + cw - 2f * sc, y0 + ch - 2f * sc, pa)

                val pad = if (isGround) 8f * sc else 18f * sc
                val wx0 = x0 + pad; val wy0 = y0 + pad
                val wx1 = x0 + cw - pad; val wy1 = y0 + ch - pad * 0.8f
                pa.color = Color.rgb(16, 18, 22)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)

                val litChance = if (isGround) 0.72f else 0.36f
                if (rnd.nextFloat() < litChance) {
                    val b = (if (isGround) 0.55f else 0.28f) + rnd.nextFloat() * 0.42f
                    val cr = (238 * b).toInt().coerceAtMost(255)
                    val cg = ((if (isGround) 206 else 214) * b).toInt().coerceAtMost(255)
                    val cb = ((if (isGround) 158 else 188) * b).toInt().coerceAtMost(255)
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 6: японский модернизм / брутализм Тораномон (глубокие бетонные кессоны и утопленные окна). */
    private fun buildBrutalistTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(66, 68, 72)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1453)
        val cols = 6; val rows = 12
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                // Рельефный бетонный кессон (светлый верхний откос + глубокая тень внутри)
                pa.color = Color.rgb(80, 82, 86)
                ca.drawRect(x0 + 4f * sc, y0 + 4f * sc, x0 + cw - 4f * sc, y0 + ch - 4f * sc, pa)
                pa.color = Color.rgb(34, 36, 40)
                ca.drawRect(x0 + 14f * sc, y0 + 12f * sc, x0 + cw - 14f * sc, y0 + ch - 10f * sc, pa)

                val wx0 = x0 + 22f * sc; val wy0 = y0 + 20f * sc
                val wx1 = x0 + cw - 22f * sc; val wy1 = y0 + ch - 14f * sc
                pa.color = Color.rgb(14, 18, 24)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)

                if (rnd.nextFloat() < 0.42f) {
                    val b = 0.25f + rnd.nextFloat() * 0.65f
                    val warm = rnd.nextFloat() < 0.60f
                    val cr = ((if (warm) 235 else 208) * b).toInt()
                    val cg = ((if (warm) 212 else 224) * b).toInt()
                    val cb = ((if (warm) 174 else 244) * b).toInt()
                    pe.shader = LinearGradient(
                        wx0, wy0, wx0, wy1,
                        Color.rgb(cr, cg, cb),
                        Color.rgb((cr * 0.35f).toInt(), (cg * 0.35f).toInt(), (cb * 0.35f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                    pe.shader = null
                    // Вертикальные импосты окна
                    val third = (wx1 - wx0) / 3f
                    pe.color = Color.rgb(22, 24, 28)
                    ce.drawRect(wx0 + third - 2f * sc, wy0, wx0 + third + 2f * sc, wy1, pe)
                    ce.drawRect(wx0 + third * 2f - 2f * sc, wy0, wx0 + third * 2f + 2f * sc, wy1, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    private fun buildNeonSignAtlas(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(8, 10, 14))
        val sc = sz / 1024f

        data class SignSpec(
            val line1: String,
            val line2: String,
            val bgColor: Int,
            val borderColor: Int,
            val textColor: Int,
            val vertical: Boolean
        )

        val specs = arrayOf(
            SignSpec("渋谷", "SHIBUYA", Color.rgb(30, 8, 18), Color.rgb(248, 52, 112), Color.rgb(255, 210, 228), false),
            SignSpec("新宿", "SHINJUKU", Color.rgb(8, 20, 38), Color.rgb(42, 205, 250), Color.rgb(212, 246, 255), false),
            SignSpec("ラーメン", "RAMEN 24H", Color.rgb(38, 14, 6), Color.rgb(252, 148, 30), Color.rgb(255, 236, 178), false),
            SignSpec("カラオケ", "KARAOKE", Color.rgb(18, 12, 36), Color.rgb(168, 92, 250), Color.rgb(236, 220, 255), false),

            SignSpec("ドリフト", "DRIFT CLUB", Color.rgb(36, 8, 10), Color.rgb(248, 48, 56), Color.rgb(255, 222, 215), false),
            SignSpec("湾岸", "WANGAN GT", Color.rgb(6, 26, 34), Color.rgb(34, 232, 204), Color.rgb(215, 252, 246), false),
            SignSpec("居酒屋", "IZAKAYA", Color.rgb(42, 22, 6), Color.rgb(250, 188, 46), Color.rgb(255, 244, 202), false),
            SignSpec("ゲーム", "ARCADE 24H", Color.rgb(10, 18, 44), Color.rgb(78, 152, 252), Color.rgb(220, 238, 255), false),

            SignSpec("銀座", "GINZA", Color.rgb(34, 24, 10), Color.rgb(250, 208, 98), Color.rgb(255, 248, 224), true),
            SignSpec("チューン", "APEX GARAGE", Color.rgb(36, 8, 14), Color.rgb(248, 56, 88), Color.rgb(255, 232, 236), true),
            SignSpec("深夜", "MIDNIGHT", Color.rgb(10, 16, 38), Color.rgb(68, 178, 252), Color.rgb(224, 242, 255), true),
            SignSpec("ターボ", "SR20 TURBO", Color.rgb(34, 12, 24), Color.rgb(245, 76, 162), Color.rgb(255, 224, 240), true),

            SignSpec("首都高", "SHUTO C1", Color.rgb(6, 30, 20), Color.rgb(48, 228, 134), Color.rgb(224, 252, 236), false),
            SignSpec("東京", "TOKYO NIGHT", Color.rgb(36, 10, 22), Color.rgb(248, 62, 138), Color.rgb(255, 228, 240), false),
            SignSpec("ホテル", "HOTEL", Color.rgb(12, 22, 42), Color.rgb(92, 198, 252), Color.rgb(232, 246, 255), true),
            SignSpec("営業中", "OPEN 24H", Color.rgb(38, 18, 6), Color.rgb(252, 162, 38), Color.rgb(255, 242, 202), true)
        )

        val cell = sz / 4f
        val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        for (idx in specs.indices) {
            val sp = specs[idx]
            val col = idx % 4; val row = idx / 4
            val x0 = col * cell + 8f * sc; val y0 = row * cell + 8f * sc
            val x1 = (col + 1) * cell - 8f * sc; val y1 = (row + 1) * cell - 8f * sc
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = sp.bgColor
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pFill)
            pStroke.color = Color.argb(100, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
            pStroke.strokeWidth = 10f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)
            pStroke.color = sp.borderColor
            pStroke.strokeWidth = 4.2f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)

            val cx = (x0 + x1) * 0.5f; val cy = (y0 + y1) * 0.5f
            if (!sp.vertical) {
                pText.textSize = 52f * sc
                pText.color = Color.argb(115, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
                canvas.drawText(sp.line1, cx, cy - 8f * sc, pText)
                pText.color = sp.textColor
                canvas.drawText(sp.line1, cx, cy - 10f * sc, pText)
                pText.textSize = 26f * sc
                pText.color = sp.borderColor
                canvas.drawText(sp.line2, cx, cy + 46f * sc, pText)
            } else {
                pText.textSize = 42f * sc
                val chars = sp.line1.toCharArray()
                val startY = y0 + 52f * sc
                val stepY = min(42f * sc, 126f * sc / max(1, chars.size))
                for (ci in chars.indices) {
                    val chStr = chars[ci].toString()
                    pText.color = sp.borderColor
                    canvas.drawText(chStr, cx + 1.5f * sc, startY + ci * stepY + 1.5f * sc, pText)
                    pText.color = sp.textColor
                    canvas.drawText(chStr, cx, startY + ci * stepY, pText)
                }
                pText.textSize = 21f * sc
                pText.color = sp.borderColor
                canvas.drawText(sp.line2, cx, y1 - 20f * sc, pText)
            }
        }
        return bmp
    }

    private fun buildGantrySignAtlas(sz: Int): Bitmap {
        val w = sz; val h = sz
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(8, 56, 32))
        val sc = sz / 1024f

        val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val cw = w / 2f; val ch = h / 4f
        val gantries = arrayOf(
            arrayOf("C1", "新宿  銀座", "SHINJUKU / GINZA", "↓        ↓"),
            arrayOf("B", "湾岸線  羽田", "WANGAN / HANEDA", "↓        ↓"),
            arrayOf("3", "渋谷  用賀", "SHIBUYA / YOGA", "↓        ↘"),
            arrayOf("C1", "都心環状  出口", "INNER LOOP / EXIT", "↓        ↓")
        )
        for (i in 0 until 4) {
            val x0 = (i % 2) * cw + 12f * sc; val y0 = (i / 2) * ch + 10f * sc
            val x1 = x0 + cw - 24f * sc; val y1 = y0 + ch - 20f * sc
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = Color.rgb(9, 74, 42)
            canvas.drawRoundRect(rect, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(212, 224, 218)
            pStroke.strokeWidth = 6f * sc
            canvas.drawRoundRect(rect, 10f * sc, 10f * sc, pStroke)

            val badge = RectF(x0 + 20f * sc, y0 + 22f * sc, x0 + 92f * sc, y0 + 84f * sc)
            pFill.color = Color.rgb(18, 68, 148)
            canvas.drawRoundRect(badge, 8f * sc, 8f * sc, pFill)
            pStroke.strokeWidth = 2.8f * sc
            canvas.drawRoundRect(badge, 8f * sc, 8f * sc, pStroke)

            pText.color = Color.rgb(230, 238, 234)
            pText.textSize = 34f * sc
            canvas.drawText(gantries[i][0], badge.centerX(), badge.centerY() + 12f * sc, pText)

            val cx = (x0 + 98f * sc + x1) * 0.5f
            pText.textSize = 40f * sc
            canvas.drawText(gantries[i][1], cx, y0 + 72f * sc, pText)
            pText.textSize = 24f * sc
            pText.color = Color.rgb(200, 216, 208)
            canvas.drawText(gantries[i][2], cx, y0 + 116f * sc, pText)
            pText.textSize = 42f * sc
            pText.color = Color.rgb(230, 238, 234)
            canvas.drawText(gantries[i][3], (x0 + x1) * 0.5f, y1 - 22f * sc, pText)
        }

        fun cellRect(slot: Int): RectF {
            val x0 = (slot % 2) * cw + 12f * sc; val y0 = (slot / 2) * ch + 10f * sc
            return RectF(x0, y0, x0 + cw - 24f * sc, y0 + ch - 20f * sc)
        }

        for (pair in arrayOf(Pair(4, "80"), Pair(5, "60"))) {
            val r = cellRect(pair.first)
            pFill.color = Color.rgb(24, 28, 34)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            val rad = min(r.width(), r.height()) * 0.40f
            pFill.color = Color.rgb(220, 224, 228)
            canvas.drawCircle(r.centerX(), r.centerY(), rad, pFill)
            pStroke.color = Color.rgb(196, 36, 36)
            pStroke.strokeWidth = 18f * sc
            canvas.drawCircle(r.centerX(), r.centerY(), rad - 9f * sc, pStroke)
            pText.color = Color.rgb(24, 48, 128)
            pText.textSize = 72f * sc
            canvas.drawText(pair.second, r.centerX(), r.centerY() + 25f * sc, pText)
        }

        run {
            val r = cellRect(6)
            pFill.color = Color.rgb(12, 66, 40)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(218, 228, 222)
            pStroke.strokeWidth = 6f * sc
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pStroke)
            pText.color = Color.rgb(230, 238, 234)
            pText.textSize = 44f * sc
            canvas.drawText("トンネル  点灯", r.centerX(), r.centerY() - 6f * sc, pText)
            pText.textSize = 28f * sc
            pText.color = Color.rgb(206, 222, 214)
            canvas.drawText("TUNNEL  HEADLIGHTS ON", r.centerX(), r.centerY() + 44f * sc, pText)
        }

        run {
            val r = cellRect(7)
            pFill.color = Color.rgb(214, 152, 24)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(22, 22, 24)
            pStroke.strokeWidth = 8f * sc
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pStroke)
            pText.color = Color.rgb(20, 20, 22)
            pText.textSize = 96f * sc
            canvas.drawText("<<<", r.centerX(), r.centerY() + 34f * sc, pText)
        }
        return bmp
    }

    /**
     * Органический объёмный спрайт дыма резины на базе fBM-турбулентности:
     * гарантированно нулевая альфа у краёв (0% квадратных границ!) + мягкий внутренний объём.
     */
    private fun buildSmokeSprite(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / (sz - 1f)
            val dy = v * 2f - 1f
            for (x in 0 until sz) {
                val u = x.toFloat() / (sz - 1f)
                val dx = u * 2f - 1f
                val r = sqrt(dx * dx + dy * dy)
                if (r >= 0.98f) {
                    pixels[y * sz + x] = 0
                    continue
                }
                val n1 = tileableNoise(u, v, 4, 4, 601)
                val n2 = tileableNoise(u, v, 9, 9, 613)
                val n3 = tileableNoise(u, v, 20, 20, 631)
                val fbm = n1 * 0.52f + n2 * 0.32f + n3 * 0.16f

                // Мягкая радиальная маска с гарантированным нулём на r -> 0.95
                val edge = (1f - (r / 0.95f)).coerceIn(0f, 1f)
                val radial = edge * edge * (3f - 2f * edge)
                val cloud = (radial * (0.45f + 0.85f * fbm) - 0.08f).coerceIn(0f, 1f)
                val alpha = (cloud * cloud * (3f - 2f * cloud) * 0.92f).coerceIn(0f, 1f)

                // Лёгкое внутреннее затенение клубов дыма для ощущения 3D-объёма
                val shade = (0.76f + 0.24f * (1f - dy * 0.45f) * (0.65f + 0.35f * fbm)).coerceIn(0.55f, 1.0f)
                val c = (shade * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb((alpha * 255f).toInt(), c, c, (min(1f, shade * 1.03f) * 255f).toInt())
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * Двухслойная контактная тень под Silvia S15 (128 / 256 / 512px):
     * мягкая полутень кузова + плотное контактное затенение (AO) в точках касания всех 4 колёс.
     */
    private fun buildCarShadowTexture(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        // Нормализованные координаты 4 колёс внутри квадрата тени 2.32м x 4.84м
        val wx = 0.63f
        val wzF = 0.52f
        val wzR = -0.525f

        for (y in 0 until sz) {
            val ny = (y / (sz - 1f)) * 2f - 1f
            for (x in 0 until sz) {
                val nx = (x / (sz - 1f)) * 2f - 1f
                // 1. Внешняя мягкая полутень кузова
                val dxOut = max(0f, abs(nx) - 0.44f) / 0.56f
                val dyOut = max(0f, abs(ny) - 0.58f) / 0.42f
                val dOut = sqrt(dxOut * dxOut + dyOut * dyOut)
                val softCore = (1f - dOut).coerceIn(0f, 1f)
                val softA = softCore * softCore * (3f - 2f * softCore) * 0.54f

                // 2. Плотное тёмное ядро под днищем
                val dxIn = max(0f, abs(nx) - 0.40f) / 0.32f
                val dyIn = max(0f, abs(ny) - 0.56f) / 0.24f
                val dIn = sqrt(dxIn * dxIn + dyIn * dyIn)
                val coreIn = (1f - dIn).coerceIn(0f, 1f)
                val coreA = coreIn * coreIn * 0.48f

                // 3. Контактное затенение 4 колёс (особенно чётко на 512px ULTRA)
                var wheelA = 0f
                for (sx in floatArrayOf(-wx, wx)) {
                    for (szp in floatArrayOf(wzF, wzR)) {
                        val wd = sqrt(((nx - sx) / 0.16f) * ((nx - sx) / 0.16f) + ((ny - szp) / 0.13f) * ((ny - szp) / 0.13f))
                        val wc = (1f - wd).coerceIn(0f, 1f)
                        wheelA = max(wheelA, wc * wc * 0.65f)
                    }
                }

                val alpha = min(0.94f, softA + coreA + wheelA * 0.55f)
                pixels[y * sz + x] = Color.argb((alpha * 255f).toInt(), 0, 0, 0)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }
}

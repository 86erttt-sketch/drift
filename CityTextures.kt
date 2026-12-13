package com.example.shutoku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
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
 * Набор текстурных карт GPU для Этапа 2.1 с поддержкой реальных профилей разрешения:
 * - tier 0 (LOW/MED): 512px
 * - tier 1 (HIGH): 1024px
 * - tier 2 (ULTRA): 2048px (асфальт и фасады) / 1024px (карты влажности, вывески, знаки)
 */
class CityTextures(private val tex: TextureManager, val resolutionTier: Int) {
    val roadAlbedo: Int
    val roadWetBump: Int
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

    val neonSignAtlas: Int
    val gantrySignAtlas: Int

    val smokeSprite: Int
    val carShadowTex: Int

    private val ownedIds = ArrayList<Int>(20)

    init {
        val maxGpu = tex.maxTexSize
        val roadSz = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; else -> 2048 })
        val wetSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; else -> 1024 })
        val concSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; else -> 1024 })
        val facadeSz = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; else -> 1024 })
        val signSz = min(maxGpu, when (resolutionTier) { 0 -> 512; else -> 1024 })

        fun up(bmp: Bitmap, repeat: Boolean = true, mip: Boolean = true): Int {
            val id = tex.uploadBitmap(bmp, repeatWrap = repeat, generateMipmaps = mip, recycleAfter = true)
            ownedIds.add(id)
            return id
        }

        roadAlbedo = up(buildRoadAlbedo(roadSz))
        roadWetBump = up(buildRoadWetBump(wetSz))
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

        neonSignAtlas = up(buildNeonSignAtlas(signSz), repeat = false)
        gantrySignAtlas = up(buildGantrySignAtlas(signSz), repeat = false)

        smokeSprite = up(buildSmokeSprite(), repeat = false)
        carShadowTex = up(buildCarShadowTexture(), repeat = false, mip = false)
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
     * Реалистичный японский асфальт Shutoku:
     * нейтральный тёмно-графитовый камень, многоуровневое зерно, накаты колёс,
     * локальные заплатки битума, швы, микротрещины и реалистично притёртая разметка.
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
                val nMacro = tileableNoise(u, v, 6, 6, 11)
                val nMid = tileableNoise(u, v, 24, 24, 23)
                val nFine = tileableNoise(u, v, 96, 96, 37)
                // Тонкая каменная крошка (минеральный агрегат асфальта)
                val speckle = (rnd.nextFloat() - 0.5f) * 0.085f
                val brightStone = if (rnd.nextFloat() > 0.965f) 0.055f else 0f

                // Реалистичные тёмные накаты шин в каждой полосе
                var wear = 0f
                for (lc in laneCenters) {
                    val d1 = (u - (lc - 0.036f)) / 0.026f
                    val d2 = (u - (lc + 0.036f)) / 0.026f
                    wear += max(0f, 1f - d1 * d1) * 0.16f + max(0f, 1f - d2 * d2) * 0.16f
                }

                // Лёгкая пыль и светлая обочина у отбойников
                val edgeDist = min(u, 1f - u)
                val shoulderDust = max(0f, 1f - edgeDist / 0.055f) * 0.12f

                // Локальные свежие заплатки асфальта (чуть темнее)
                val patchMask = ((tileableNoise(u, v, 5, 3, 53) - 0.66f) * 5.0f).coerceIn(0f, 1f)

                val base = (
                    0.165f +
                        nMacro * 0.038f +
                        nMid * 0.032f +
                        nFine * 0.028f +
                        speckle +
                        brightStone -
                        wear * 0.042f -
                        patchMask * 0.035f +
                        shoulderDust
                    ).coerceIn(0.065f, 0.36f)

                // Строго нейтрально-графитовый тон (без фиолетового и кислотных оттенков)
                val r = (base * 0.98f * 255f).toInt().coerceIn(0, 255)
                val g = (base * 1.00f * 255f).toInt().coerceIn(0, 255)
                val b = (base * 1.03f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 1024f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Поперечный металлический деформационный шов секций эстакады
        p.color = Color.argb(180, 20, 22, 25)
        canvas.drawRect(0f, 507f * sc, sz.toFloat(), 517f * sc, p)
        p.color = Color.argb(105, 86, 90, 96)
        canvas.drawRect(0f, 510f * sc, sz.toFloat(), 513.5f * sc, p)

        // Продольные битумные швы укладки
        p.color = Color.argb(120, 15, 16, 18)
        p.strokeWidth = 2.6f * sc
        for (seamU in floatArrayOf(0.258f, 0.742f)) {
            canvas.drawLine(seamU * sz, 0f, seamU * sz, sz.toFloat(), p)
        }

        // Битумные заливки трещин (естественные дефекты)
        p.color = Color.argb(105, 14, 15, 17)
        p.strokeWidth = 2.0f * sc
        val crRnd = Random(303)
        for (c in 0 until 24) {
            var cx = crRnd.nextFloat() * sz
            var cy = crRnd.nextFloat() * sz
            for (s in 0 until 7) {
                val nx = cx + (crRnd.nextFloat() - 0.5f) * 28f * sc
                val ny = cy + crRnd.nextFloat() * 26f * sc
                canvas.drawLine(cx, cy, nx, ny, p)
                cx = nx; cy = ny
            }
        }

        // Двойная янтарная осевая линия (приглушённая реалистичная краска)
        p.style = Paint.Style.FILL
        p.color = Color.argb(220, 212, 154, 42)
        canvas.drawRect(sz * 0.490f, 0f, sz * 0.496f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.504f, 0f, sz * 0.510f, sz.toFloat(), p)

        // Краевые сплошные белые линии
        p.color = Color.argb(218, 212, 216, 222)
        canvas.drawRect(sz * 0.032f, 0f, sz * 0.042f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.958f, 0f, sz * 0.968f, sz.toFloat(), p)

        // Пунктиры между полосами
        for (dashU in floatArrayOf(0.256f, 0.744f)) {
            val x0 = sz * (dashU - 0.0052f)
            val x1 = sz * (dashU + 0.0052f)
            canvas.drawRect(x0, 74f * sc, x1, 368f * sc, p)
            canvas.drawRect(x0, 586f * sc, x1, 880f * sc, p)
        }

        // Износ и потёртости разметки
        p.color = Color.argb(56, 36, 37, 40)
        for (k in 0 until 160) {
            val rx = crRnd.nextFloat() * sz
            val ry = crRnd.nextFloat() * sz
            canvas.drawRect(rx, ry, rx + (6f + crRnd.nextFloat() * 14f) * sc, ry + (2f + crRnd.nextFloat() * 5f) * sc, p)
        }

        return bmp
    }

    /**
     * Карта локальной влажности и микрорельефа асфальта:
     * R = локальные влажные пятна (~22% площади, рваные естественные края — дорога НЕ зеркальная целиком!)
     * G = микронеровность высоты для bump-нормали
     * B = шероховатость (сухой асфальт 0.80..0.92, влажный 0.16..0.32)
     */
    private fun buildRoadWetBump(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val p1 = tileableNoise(u, v, 5, 7, 71)
                val p2 = tileableNoise(u, v, 13, 17, 83)
                val p3 = tileableNoise(u, v, 31, 31, 97)
                // Вытянутые естественные влажные следы, покрывающие только ~22% дороги
                val rawWet = p1 * 0.52f + p2 * 0.33f + p3 * 0.15f
                val wetLin = ((rawWet - 0.58f) / 0.22f).coerceIn(0f, 1f)
                val wetSmooth = wetLin * wetLin * (3f - 2f * wetLin) * 0.85f

                val b1 = tileableNoise(u, v, 36, 36, 131)
                val b2 = tileableNoise(u, v, 112, 112, 149)
                val bump = (b1 * 0.55f + b2 * 0.45f).coerceIn(0f, 1f)

                val rough = (0.86f - wetSmooth * 0.62f + (b1 - 0.5f) * 0.10f).coerceIn(0.16f, 0.94f)
                pixels[y * sz + x] = Color.argb(
                    255,
                    (wetSmooth * 255f).toInt().coerceIn(0, 255),
                    (bump * 255f).toInt().coerceIn(0, 255),
                    (rough * 255f).toInt().coerceIn(0, 255)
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
                val grime = (1f - v) * 0.18f + streak * 0.08f
                val lum = (0.40f + n1 * 0.14f + n2 * 0.08f + n3 * 0.05f - grime).coerceIn(0.13f, 0.68f)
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
        p.color = Color.argb(145, 24, 26, 30)
        p.strokeWidth = 3f * sc
        for (i in 0 until 4) {
            val px = i * (sz / 4f)
            canvas.drawLine(px, 0f, px, sz.toFloat(), p)
        }
        canvas.drawLine(0f, sz * 0.5f, sz.toFloat(), sz * 0.5f, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(120, 18, 20, 24)
        for (row in intArrayOf(128, 384)) {
            for (col in intArrayOf(64, 192, 320, 448)) {
                canvas.drawCircle(col * sc, row * sc, 4.2f * sc, p)
            }
        }
        return bmp
    }

    /**
     * Текстура стен японских тоннелей Shutoku C1:
     * тёмный верхний бетонный свод, светлая облицовочная плитка в нижней части и предупредительная полоса.
     */
    private fun buildTunnelWall(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Верхняя часть — тёмный структурный бетон свода
        canvas.drawColor(Color.rgb(38, 42, 48))
        p.color = Color.rgb(28, 31, 36)
        for (i in 0 until 8) {
            val x = i * (sz / 8f)
            canvas.drawRect(x, 0f, x + 5f * sc, sz * 0.52f, p)
        }

        // Нижняя облицовка светло-серой плиткой (отражает фары как в реальных тоннелях Токио)
        val tileTop = sz * 0.52f
        p.color = Color.rgb(122, 126, 130)
        canvas.drawRect(0f, tileTop, sz.toFloat(), sz * 0.90f, p)

        // Швы плитки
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

        // Тонкая отражающая жёлто-белая полоса безопасности по центру плитки
        p.style = Paint.Style.FILL
        p.color = Color.rgb(198, 152, 44)
        canvas.drawRect(0f, sz * 0.68f, sz.toFloat(), sz * 0.705f, p)

        // Тёмный нижний бордюр
        p.color = Color.rgb(44, 46, 50)
        canvas.drawRect(0f, sz * 0.90f, sz.toFloat(), sz.toFloat(), p)

        return bmp
    }

    /** Фасад 1: современный стеклянный небоскрёб (Синдзюку). */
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
            val floorActivity = if (isMechFloor) 0.05f else 0.22f + rnd.nextFloat() * 0.62f
            val y0 = r * ch
            pa.color = Color.rgb(26, 32, 42)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.24f, pa)

            var c = 0
            while (c < cols) {
                val span = 2 + rnd.nextInt(4)
                val lit = rnd.nextFloat() < floorActivity
                val intensity = if (lit) 0.28f + rnd.nextFloat() * 0.65f else 0f
                val toneChoice = rnd.nextFloat()
                val baseColor = when {
                    toneChoice < 0.48f -> Color.rgb(208, 228, 250)
                    toneChoice < 0.85f -> Color.rgb(252, 218, 162)
                    else -> Color.rgb(168, 225, 248)
                }

                for (k in 0 until span) {
                    val col = c + k
                    if (col >= cols) break
                    val x0 = col * cw
                    val wx0 = x0 + 3.5f * sc; val wy0 = y0 + ch * 0.25f
                    val wx1 = x0 + cw - 3.5f * sc; val wy1 = y0 + ch - 3.5f * sc

                    pa.color = if (isMechFloor) Color.rgb(24, 28, 34) else Color.rgb(15, 23, 35)
                    ca.drawRect(wx0, wy0, wx1, wy1, pa)
                    pa.color = Color.rgb(40, 46, 58)
                    ca.drawRect(x0, y0, x0 + 3.5f * sc, y0 + ch, pa)

                    if (lit && !isMechFloor && rnd.nextFloat() < 0.85f) {
                        val b = (intensity * (0.72f + rnd.nextFloat() * 0.28f)).coerceIn(0.18f, 0.95f)
                        val cr = (Color.red(baseColor) * b).toInt()
                        val cg = (Color.green(baseColor) * b).toInt()
                        val cb = (Color.blue(baseColor) * b).toInt()
                        pe.shader = LinearGradient(
                            wx0, wy0, wx0, wy1,
                            Color.rgb(cr, cg, cb),
                            Color.rgb((cr * 0.34f).toInt(), (cg * 0.34f).toInt(), (cb * 0.34f).toInt()),
                            Shader.TileMode.CLAMP
                        )
                        ce.drawRect(wx0 + sc, wy0 + sc, wx1 - sc, wy1 - sc, pe)
                        pe.shader = null
                        if (rnd.nextFloat() < 0.42f) {
                            pe.color = Color.argb(120, 12, 16, 22)
                            ce.drawRect(wx0, wy0, wx1, wy0 + (wy1 - wy0) * (0.22f + rnd.nextFloat() * 0.36f), pe)
                        }
                        if (rnd.nextFloat() < 0.55f) {
                            pe.color = Color.argb(145, 10, 12, 16)
                            ce.drawRect(wx0 + 4f * sc, wy1 - 9f * sc, wx1 - 4f * sc, wy1, pe)
                        }
                    }
                }
                c += span
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 2: коммерческая башня Сибуи с колоннами, блоками кондиционеров и витринами. */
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
            pa.color = Color.rgb(56, 58, 64)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.27f, pa)
            pa.color = Color.rgb(24, 26, 30)
            ca.drawRect(0f, y0 + ch * 0.27f, sz.toFloat(), y0 + ch * 0.33f, pa)

            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(60, 62, 68)
                ca.drawRect(x0, y0, x0 + 10f * sc, y0 + ch, pa)

                val wx0 = x0 + 12f * sc; val wy0 = y0 + ch * 0.34f
                val wx1 = x0 + cw - 8f * sc; val wy1 = y0 + ch - 6f * sc
                pa.color = Color.rgb(18, 22, 28)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)
                val midX = (wx0 + wx1) * 0.5f
                pa.color = Color.rgb(38, 42, 48)
                ca.drawRect(midX - 2f * sc, wy0, midX + 2f * sc, wy1, pa)

                val roll = rnd.nextFloat()
                if (roll < 0.44f) {
                    val b = 0.28f + rnd.nextFloat() * 0.65f
                    val colRgb = when {
                        roll < 0.24f -> Color.rgb((250 * b).toInt(), (194 * b).toInt(), (116 * b).toInt())
                        roll < 0.39f -> Color.rgb((230 * b).toInt(), (238 * b).toInt(), (250 * b).toInt())
                        else -> Color.rgb((240 * b).toInt(), (155 * b).toInt(), (125 * b).toInt())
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
                    pa.color = Color.rgb(68, 70, 76)
                    ca.drawRect(wx0 + 4f * sc, y0 + 5f * sc, wx0 + 28f * sc, y0 + 18f * sc, pa)
                    pa.color = Color.rgb(22, 24, 28)
                    ca.drawCircle(wx0 + 16f * sc, y0 + 11.5f * sc, 4.5f * sc, pa)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 3: японская жилая многоэтажка (Mansion) с глубокими балконами и шторами. */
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

        pa.color = Color.argb(36, 26, 24, 24)
        for (i in 0 until 64) ca.drawLine(0f, i * (sz / 64f), sz.toFloat(), i * (sz / 64f), pa)

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(20, 22, 26)
                ca.drawRect(x0 + 8f * sc, y0 + 10f * sc, x0 + cw - 8f * sc, y0 + ch - 4f * sc, pa)

                val gx0 = x0 + 16f * sc; val gy0 = y0 + 14f * sc
                val gx1 = x0 + cw - 16f * sc; val gy1 = y0 + ch * 0.66f
                pa.color = Color.rgb(16, 20, 26)
                ca.drawRect(gx0, gy0, gx1, gy1, pa)

                if (rnd.nextFloat() < 0.34f) {
                    val b = 0.28f + rnd.nextFloat() * 0.60f
                    val warm = rnd.nextFloat() < 0.80f
                    val cr = ((if (warm) 252 else 210) * b).toInt()
                    val cg = ((if (warm) 192 else 224) * b).toInt()
                    val cb = ((if (warm) 114 else 242) * b).toInt()
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx1 - 2f * sc, gy1, pe)
                    if (rnd.nextFloat() < 0.58f) {
                        pe.color = Color.argb(130, 28, 22, 18)
                        ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx0 + (gx1 - gx0) * 0.46f, gy1, pe)
                    }
                }

                val railTop = y0 + ch * 0.62f
                pa.color = Color.rgb(74, 72, 74)
                ca.drawRect(x0 + 6f * sc, railTop, x0 + cw - 6f * sc, y0 + ch - 3f * sc, pa)
                pa.color = Color.rgb(98, 100, 108)
                ca.drawRect(x0 + 6f * sc, railTop - 4f * sc, x0 + cw - 6f * sc, railTop, pa)
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 4: хай-тек башня Роппонги / Гинза (ленточное панорамное остекление и металлические жалюзи). */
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
            // Металлическая панель с горизонтальной рёберной текстурой
            pa.color = Color.rgb(44, 48, 56)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.36f, pa)
            pa.color = Color.rgb(32, 36, 44)
            ca.drawRect(0f, y0 + ch * 0.16f, sz.toFloat(), y0 + ch * 0.22f, pa)

            // Сплошная лента стекла
            val gy0 = y0 + ch * 0.38f
            val gy1 = y0 + ch * 0.94f
            pa.color = Color.rgb(12, 18, 28)
            ca.drawRect(0f, gy0, sz.toFloat(), gy1, pa)

            // Секции света вдоль ленточного окна
            val segs = 12
            val sw = sz.toFloat() / segs
            val floorLit = rnd.nextFloat() < 0.58f
            for (s in 0 until segs) {
                val x0 = s * sw
                pa.color = Color.rgb(36, 42, 52)
                ca.drawRect(x0, gy0, x0 + 3f * sc, gy1, pa)
                if (floorLit && rnd.nextFloat() < 0.62f) {
                    val b = 0.26f + rnd.nextFloat() * 0.62f
                    val cool = rnd.nextFloat() < 0.68f
                    val cr = ((if (cool) 195 else 252) * b).toInt()
                    val cg = ((if (cool) 228 else 212) * b).toInt()
                    val cb = ((if (cool) 252 else 150) * b).toInt()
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

    /** Фасад 5: плотная японская городская застройка (плитка, маленькие окна, тёплые витрины первых этажей). */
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
                // Разнооттеночная плитка секций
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
                    val cr = (255 * b).toInt().coerceAtMost(255)
                    val cg = ((if (isGround) 198 else 210) * b).toInt().coerceAtMost(255)
                    val cb = ((if (isGround) 110 else 155) * b).toInt().coerceAtMost(255)
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Атлас 16 неоновых вывесок (сетка 4x4) на японском и английском языках. */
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
            val col = idx % 4
            val row = idx / 4
            val x0 = col * cell + 8f * sc
            val y0 = row * cell + 8f * sc
            val x1 = (col + 1) * cell - 8f * sc
            val y1 = (row + 1) * cell - 8f * sc
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = sp.bgColor
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pFill)
            pStroke.color = Color.argb(110, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
            pStroke.strokeWidth = 11f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)
            pStroke.color = sp.borderColor
            pStroke.strokeWidth = 4.5f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)

            val cx = (x0 + x1) * 0.5f
            val cy = (y0 + y1) * 0.5f
            if (!sp.vertical) {
                pText.textSize = 52f * sc
                pText.color = Color.argb(120, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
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

    /**
     * Атлас дорожных указателей и знаков Японии (2 колонки x 4 ряда):
     * - Ряды 0-1 (индексы 0..3): фирменные тёмно-изумрудные магистральные указатели Shutoku C1
     * - Ряды 2-3 (индексы 4..7): знаки ограничения скорости 60/80, знак тоннеля и знак крутого поворота
     */
    private fun buildGantrySignAtlas(sz: Int): Bitmap {
        val w = sz
        val h = sz
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(8, 58, 34))
        val sc = sz / 1024f

        val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val cw = w / 2f
        val ch = h / 4f

        // 4 верхних щита Shutoku (реалистичный глубокий изумрудный цвет — не засвечивается в bloom!)
        val gantries = arrayOf(
            arrayOf("C1", "新宿  銀座", "SHINJUKU / GINZA", "↓        ↓"),
            arrayOf("B", "湾岸線  羽田", "WANGAN / HANEDA", "↓        ↓"),
            arrayOf("3", "渋谷  用賀", "SHIBUYA / YOGA", "↓        ↘"),
            arrayOf("C1", "都心環状  出口", "INNER LOOP / EXIT", "↓        ↓")
        )
        for (i in 0 until 4) {
            val x0 = (i % 2) * cw + 12f * sc
            val y0 = (i / 2) * ch + 10f * sc
            val x1 = x0 + cw - 24f * sc
            val y1 = y0 + ch - 20f * sc
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = Color.rgb(9, 76, 44)
            canvas.drawRoundRect(rect, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(212, 224, 218)
            pStroke.strokeWidth = 6f * sc
            canvas.drawRoundRect(rect, 10f * sc, 10f * sc, pStroke)

            val badge = RectF(x0 + 20f * sc, y0 + 22f * sc, x0 + 92f * sc, y0 + 84f * sc)
            pFill.color = Color.rgb(18, 68, 148)
            canvas.drawRoundRect(badge, 8f * sc, 8f * sc, pFill)
            pStroke.strokeWidth = 2.8f * sc
            canvas.drawRoundRect(badge, 8f * sc, 8f * sc, pStroke)

            pText.color = Color.rgb(232, 240, 236)
            pText.textSize = 34f * sc
            canvas.drawText(gantries[i][0], badge.centerX(), badge.centerY() + 12f * sc, pText)

            val cx = (x0 + 98f * sc + x1) * 0.5f
            pText.textSize = 40f * sc
            canvas.drawText(gantries[i][1], cx, y0 + 72f * sc, pText)
            pText.textSize = 24f * sc
            pText.color = Color.rgb(202, 218, 210)
            canvas.drawText(gantries[i][2], cx, y0 + 116f * sc, pText)
            pText.textSize = 42f * sc
            pText.color = Color.rgb(232, 240, 236)
            canvas.drawText(gantries[i][3], (x0 + x1) * 0.5f, y1 - 22f * sc, pText)
        }

        // 4 нижних дорожных знака Японии (слоты 4..7):
        // 4 = знак "80", 5 = знак "60", 6 = знак "ТОННЕЛЬ / TUNNEL", 7 = жёлтый шеврон "<<< CURVE"
        fun cellRect(slot: Int): RectF {
            val x0 = (slot % 2) * cw + 12f * sc
            val y0 = (slot / 2) * ch + 10f * sc
            return RectF(x0, y0, x0 + cw - 24f * sc, y0 + ch - 20f * sc)
        }

        // Слот 4 и 5: японские круглые знаки скорости 80 и 60 на тёмном щите
        for (pair in arrayOf(Pair(4, "80"), Pair(5, "60"))) {
            val r = cellRect(pair.first)
            pFill.color = Color.rgb(24, 28, 34)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            val rad = min(r.width(), r.height()) * 0.40f
            pFill.color = Color.rgb(222, 226, 230)
            canvas.drawCircle(r.centerX(), r.centerY(), rad, pFill)
            pStroke.color = Color.rgb(196, 36, 36)
            pStroke.strokeWidth = 18f * sc
            canvas.drawCircle(r.centerX(), r.centerY(), rad - 9f * sc, pStroke)
            pText.color = Color.rgb(24, 48, 128)
            pText.textSize = 72f * sc
            canvas.drawText(pair.second, r.centerX(), r.centerY() + 25f * sc, pText)
        }

        // Слот 6: указатель тоннеля
        run {
            val r = cellRect(6)
            pFill.color = Color.rgb(14, 68, 42)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(218, 228, 222)
            pStroke.strokeWidth = 6f * sc
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pStroke)
            pText.color = Color.rgb(232, 240, 236)
            pText.textSize = 44f * sc
            canvas.drawText("トンネル  点灯", r.centerX(), r.centerY() - 6f * sc, pText)
            pText.textSize = 28f * sc
            pText.color = Color.rgb(206, 222, 214)
            canvas.drawText("TUNNEL  HEADLIGHTS ON", r.centerX(), r.centerY() + 44f * sc, pText)
        }

        // Слот 7: жёлто-чёрный знак резкого поворота (шевроны)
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

    private fun buildSmokeSprite(): Bitmap {
        val sz = 256
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val lobes = arrayOf(
            floatArrayOf(128f, 128f, 114f, 0.42f),
            floatArrayOf(96f, 114f, 84f, 0.34f),
            floatArrayOf(158f, 120f, 80f, 0.32f),
            floatArrayOf(124f, 156f, 78f, 0.30f),
            floatArrayOf(134f, 94f, 72f, 0.28f)
        )
        for (l in lobes) {
            val aCenter = (l[3] * 255f).toInt().coerceIn(0, 255)
            p.shader = RadialGradient(
                l[0], l[1], l[2],
                intArrayOf(
                    Color.argb(aCenter, 242, 245, 252),
                    Color.argb((aCenter * 0.45f).toInt(), 214, 220, 232),
                    Color.argb(0, 195, 202, 215)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(l[0], l[1], l[2], p)
        }
        return bmp
    }

    private fun buildCarShadowTexture(): Bitmap {
        val sz = 256
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val ny = (y / (sz - 1f)) * 2f - 1f
            for (x in 0 until sz) {
                val nx = (x / (sz - 1f)) * 2f - 1f
                val dx = max(0f, abs(nx) - 0.52f) / 0.48f
                val dy = max(0f, abs(ny) - 0.64f) / 0.36f
                val d = sqrt(dx * dx + dy * dy)
                val core = (1f - d).coerceIn(0f, 1f)
                val alpha = (core * core * (3f - 2f * core) * 0.88f).coerceIn(0f, 1f)
                pixels[y * sz + x] = Color.argb((alpha * 255f).toInt(), 0, 0, 0)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }
}

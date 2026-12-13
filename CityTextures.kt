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
 * Набор текстурных карт GPU для этапа 2 (генерируются один раз при создании контекста OpenGL
 * с мипмапами и анизотропной фильтрацией):
 * - Асфальт 4-полосного шоссе (albedo + разметка) и карта влажности/неровностей (wet/bump/roughness)
 * - Бетон эстакад и отбойников Shutoku
 * - 3 архитектурных фасада Токио (стеклянная башня, коммерческая башня, жилой дом) с отдельными emissive-картами
 * - Атлас 16 неоновых вывесок на японском и английском языках
 * - Атлас двуязычных дорожных указателей Shutoku C1
 * - Мягкий спрайт дыма резины и мягкая контактная тень под автомобиль
 */
class CityTextures(tex: TextureManager) {
    val roadAlbedo: Int
    val roadWetBump: Int
    val concreteAlbedo: Int

    val glassFacadeAlbedo: Int
    val glassFacadeEmissive: Int

    val commercialFacadeAlbedo: Int
    val commercialFacadeEmissive: Int

    val residentialFacadeAlbedo: Int
    val residentialFacadeEmissive: Int

    val neonSignAtlas: Int
    val gantrySignAtlas: Int

    val smokeSprite: Int
    val carShadowTex: Int

    init {
        roadAlbedo = tex.uploadBitmap(buildRoadAlbedo(), repeatWrap = true, generateMipmaps = true, recycleAfter = true)
        roadWetBump = tex.uploadBitmap(buildRoadWetBump(), repeatWrap = true, generateMipmaps = true, recycleAfter = true)
        concreteAlbedo = tex.uploadBitmap(buildConcreteBarrier(), repeatWrap = true, generateMipmaps = true, recycleAfter = true)

        val (ga, ge) = buildGlassSkyscraperPair()
        glassFacadeAlbedo = tex.uploadBitmap(ga, repeatWrap = true, generateMipmaps = true, recycleAfter = true)
        glassFacadeEmissive = tex.uploadBitmap(ge, repeatWrap = true, generateMipmaps = true, recycleAfter = true)

        val (ca, ce) = buildCommercialTowerPair()
        commercialFacadeAlbedo = tex.uploadBitmap(ca, repeatWrap = true, generateMipmaps = true, recycleAfter = true)
        commercialFacadeEmissive = tex.uploadBitmap(ce, repeatWrap = true, generateMipmaps = true, recycleAfter = true)

        val (ra, re) = buildResidentialTowerPair()
        residentialFacadeAlbedo = tex.uploadBitmap(ra, repeatWrap = true, generateMipmaps = true, recycleAfter = true)
        residentialFacadeEmissive = tex.uploadBitmap(re, repeatWrap = true, generateMipmaps = true, recycleAfter = true)

        neonSignAtlas = tex.uploadBitmap(buildNeonSignAtlas(), repeatWrap = false, generateMipmaps = true, recycleAfter = true)
        gantrySignAtlas = tex.uploadBitmap(buildGantrySignAtlas(), repeatWrap = false, generateMipmaps = true, recycleAfter = true)

        smokeSprite = tex.uploadBitmap(buildSmokeSprite(), repeatWrap = false, generateMipmaps = true, recycleAfter = true)
        carShadowTex = tex.uploadBitmap(buildCarShadowTexture(), repeatWrap = false, generateMipmaps = false, recycleAfter = true)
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

    private fun buildRoadAlbedo(): Bitmap {
        val w = 1024
        val h = 1024
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        val rnd = Random(101)
        val laneCenters = floatArrayOf(0.145f, 0.375f, 0.625f, 0.855f)

        for (y in 0 until h) {
            val v = y.toFloat() / h
            for (x in 0 until w) {
                val u = x.toFloat() / w
                val nLow = tileableNoise(u, v, 8, 8, 11)
                val nMid = tileableNoise(u, v, 32, 32, 23)
                val nFine = tileableNoise(u, v, 128, 128, 37)
                val grain = (rnd.nextFloat() - 0.5f) * 0.08f

                var wear = 0f
                for (lc in laneCenters) {
                    val d1 = (u - (lc - 0.035f)) / 0.028f
                    val d2 = (u - (lc + 0.035f)) / 0.028f
                    wear += max(0f, 1f - d1 * d1) * 0.14f + max(0f, 1f - d2 * d2) * 0.14f
                }

                val edgeDist = min(u, 1f - u)
                val shoulderDust = max(0f, 1f - edgeDist / 0.06f) * 0.14f

                val base = (0.145f + nLow * 0.045f + nMid * 0.035f + nFine * 0.028f + grain - wear * 0.045f + shoulderDust)
                    .coerceIn(0.06f, 0.36f)
                val r = (base * 0.96f * 255f).toInt().coerceIn(0, 255)
                val g = (base * 0.99f * 255f).toInt().coerceIn(0, 255)
                val b = (base * 1.07f * 255f).toInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)

        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Поперечный деформационный шов эстакады
        p.color = Color.argb(175, 22, 24, 28)
        canvas.drawRect(0f, 506f, w.toFloat(), 518f, p)
        p.color = Color.argb(110, 88, 94, 102)
        canvas.drawRect(0f, 510f, w.toFloat(), 514f, p)

        // Продольные битумные швы укладки асфальта
        p.color = Color.argb(115, 16, 17, 20)
        p.strokeWidth = 3f
        for (seamU in floatArrayOf(0.258f, 0.742f)) {
            val sx = seamU * w
            canvas.drawLine(sx, 0f, sx, h.toFloat(), p)
        }

        // Битумные микротрещины
        p.color = Color.argb(95, 18, 19, 22)
        p.strokeWidth = 2f
        val crRnd = Random(303)
        for (c in 0 until 26) {
            var cx = crRnd.nextFloat() * w
            var cy = crRnd.nextFloat() * h
            for (s in 0 until 7) {
                val nx = cx + (crRnd.nextFloat() - 0.5f) * 28f
                val ny = cy + crRnd.nextFloat() * 26f
                canvas.drawLine(cx, cy, nx, ny, p)
                cx = nx; cy = ny
            }
        }

        // Двойная янтарная осевая линия
        p.style = Paint.Style.FILL
        p.color = Color.argb(232, 232, 168, 42)
        canvas.drawRect(w * 0.489f, 0f, w * 0.496f, h.toFloat(), p)
        canvas.drawRect(w * 0.504f, 0f, w * 0.511f, h.toFloat(), p)

        // Краевые белые линии обочины
        p.color = Color.argb(228, 224, 230, 236)
        canvas.drawRect(w * 0.032f, 0f, w * 0.043f, h.toFloat(), p)
        canvas.drawRect(w * 0.957f, 0f, w * 0.968f, h.toFloat(), p)

        // Пунктиры между полосами
        for (dashU in floatArrayOf(0.256f, 0.744f)) {
            val x0 = w * (dashU - 0.0055f)
            val x1 = w * (dashU + 0.0055f)
            canvas.drawRect(x0, 70f, x1, 370f, p)
            canvas.drawRect(x0, 582f, x1, 882f, p)
        }

        // Лёгкий износ разметки
        p.color = Color.argb(46, 36, 38, 44)
        for (k in 0 until 140) {
            val rx = crRnd.nextFloat() * w
            val ry = crRnd.nextFloat() * h
            canvas.drawRect(rx, ry, rx + 6f + crRnd.nextFloat() * 14f, ry + 2f + crRnd.nextFloat() * 5f, p)
        }
        return bmp
    }

    private fun buildRoadWetBump(): Bitmap {
        val sz = 512
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val p1 = tileableNoise(u, v, 4, 4, 71)
                val p2 = tileableNoise(u, v, 10, 10, 83)
                val p3 = tileableNoise(u, v, 24, 24, 97)
                val rawWet = p1 * 0.58f + p2 * 0.28f + p3 * 0.14f
                val wet = ((rawWet - 0.44f) / 0.24f).coerceIn(0f, 1f)
                val wetSmooth = wet * wet * (3f - 2f * wet)

                val b1 = tileableNoise(u, v, 32, 32, 131)
                val b2 = tileableNoise(u, v, 96, 96, 149)
                val bump = (b1 * 0.55f + b2 * 0.45f).coerceIn(0f, 1f)

                val rough = (0.78f - wetSmooth * 0.66f + (b1 - 0.5f) * 0.12f).coerceIn(0.08f, 0.92f)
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

    private fun buildConcreteBarrier(): Bitmap {
        val sz = 512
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
                val grime = (1f - v) * 0.16f + streak * 0.08f
                val lum = (0.42f + n1 * 0.14f + n2 * 0.08f + n3 * 0.05f - grime).coerceIn(0.14f, 0.72f)
                val r = (lum * 0.97f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.99f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.04f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(140, 28, 30, 34)
        p.strokeWidth = 3f
        for (i in 0 until 4) {
            val px = i * (sz / 4f)
            canvas.drawLine(px, 0f, px, sz.toFloat(), p)
        }
        canvas.drawLine(0f, sz * 0.5f, sz.toFloat(), sz * 0.5f, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(120, 20, 22, 26)
        for (row in intArrayOf(128, 384)) {
            for (col in intArrayOf(64, 192, 320, 448)) {
                canvas.drawCircle(col.toFloat(), row.toFloat(), 4.5f, p)
            }
        }
        return bmp
    }

    private fun buildGlassSkyscraperPair(): Pair<Bitmap, Bitmap> {
        val sz = 1024
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo)
        val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(18, 22, 30))
        ce.drawColor(Color.BLACK)

        val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(701)

        val cols = 16
        val rows = 16
        val cw = sz.toFloat() / cols
        val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val floorActivity = 0.25f + rnd.nextFloat() * 0.65f
            val floorWarmth = rnd.nextFloat()
            val y0 = r * ch
            pa.color = Color.rgb(26, 30, 40)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.24f, pa)

            var c = 0
            while (c < cols) {
                val span = 2 + rnd.nextInt(4)
                val lit = rnd.nextFloat() < floorActivity
                val intensity = if (lit) 0.35f + rnd.nextFloat() * 0.65f else 0f
                val toneChoice = rnd.nextFloat()
                val baseColor = when {
                    toneChoice < 0.45f -> Color.rgb(210, 232, 255)
                    toneChoice < 0.80f -> Color.rgb(255, 222, 165)
                    else -> Color.rgb(145, 225, 255)
                }

                for (k in 0 until span) {
                    val col = c + k
                    if (col >= cols) break
                    val x0 = col * cw
                    val wx0 = x0 + 4f
                    val wy0 = y0 + ch * 0.25f
                    val wx1 = x0 + cw - 4f
                    val wy1 = y0 + ch - 4f

                    pa.color = Color.rgb(16 + (floorWarmth * 10).toInt(), 24, 38)
                    ca.drawRect(wx0, wy0, wx1, wy1, pa)
                    pa.color = Color.rgb(38, 44, 56)
                    ca.drawRect(x0, y0, x0 + 3.5f, y0 + ch, pa)

                    if (lit && rnd.nextFloat() < 0.86f) {
                        val b = (intensity * (0.75f + rnd.nextFloat() * 0.25f)).coerceIn(0.2f, 1.0f)
                        val cr = (Color.red(baseColor) * b).toInt().coerceIn(0, 255)
                        val cg = (Color.green(baseColor) * b).toInt().coerceIn(0, 255)
                        val cb = (Color.blue(baseColor) * b).toInt().coerceIn(0, 255)

                        pe.shader = LinearGradient(
                            wx0, wy0, wx0, wy1,
                            Color.rgb(cr, cg, cb),
                            Color.rgb((cr * 0.35f).toInt(), (cg * 0.35f).toInt(), (cb * 0.35f).toInt()),
                            Shader.TileMode.CLAMP
                        )
                        ce.drawRect(wx0 + 1f, wy0 + 1f, wx1 - 1f, wy1 - 1f, pe)
                        pe.shader = null

                        if (rnd.nextFloat() < 0.45f) {
                            pe.color = Color.argb(110, 12, 16, 24)
                            val blindH = (wy1 - wy0) * (0.25f + rnd.nextFloat() * 0.35f)
                            ce.drawRect(wx0, wy0, wx1, wy0 + blindH, pe)
                        }
                        if (rnd.nextFloat() < 0.6f) {
                            pe.color = Color.argb(135, 10, 12, 18)
                            ce.drawRect(wx0 + 4f, wy1 - 10f, wx1 - 4f, wy1, pe)
                        }
                    }
                }
                c += span
            }
        }
        return Pair(albedo, emissive)
    }

    private fun buildCommercialTowerPair(): Pair<Bitmap, Bitmap> {
        val sz = 1024
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo)
        val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(42, 44, 52))
        ce.drawColor(Color.BLACK)

        val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(809)

        val cols = 10
        val rows = 14
        val cw = sz.toFloat() / cols
        val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(54, 56, 64)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.28f, pa)
            pa.color = Color.rgb(24, 26, 32)
            ca.drawRect(0f, y0 + ch * 0.28f, sz.toFloat(), y0 + ch * 0.33f, pa)

            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(58, 60, 68)
                ca.drawRect(x0, y0, x0 + 10f, y0 + ch, pa)

                val wx0 = x0 + 12f
                val wy0 = y0 + ch * 0.34f
                val wx1 = x0 + cw - 8f
                val wy1 = y0 + ch - 6f

                pa.color = Color.rgb(18, 22, 30)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)

                pa.color = Color.rgb(36, 40, 48)
                val midX = (wx0 + wx1) * 0.5f
                ca.drawRect(midX - 2f, wy0, midX + 2f, wy1, pa)

                val roll = rnd.nextFloat()
                if (roll < 0.48f) {
                    val b = 0.30f + rnd.nextFloat() * 0.70f
                    val colRgb = when {
                        roll < 0.22f -> Color.rgb((255 * b).toInt(), (195 * b).toInt(), (115 * b).toInt())
                        roll < 0.38f -> Color.rgb((235 * b).toInt(), (242 * b).toInt(), (255 * b).toInt())
                        else -> Color.rgb((255 * b).toInt(), (130 * b).toInt(), (175 * b).toInt())
                    }
                    pe.shader = LinearGradient(
                        wx0, wy0, wx0, wy1,
                        colRgb,
                        Color.rgb(
                            (Color.red(colRgb) * 0.42f).toInt(),
                            (Color.green(colRgb) * 0.42f).toInt(),
                            (Color.blue(colRgb) * 0.42f).toInt()
                        ),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(wx0 + 2f, wy0 + 2f, midX - 2f, wy1 - 2f, pe)
                    if (rnd.nextFloat() < 0.75f) {
                        ce.drawRect(midX + 2f, wy0 + 2f, wx1 - 2f, wy1 - 2f, pe)
                    }
                    pe.shader = null
                }

                if (rnd.nextFloat() < 0.35f) {
                    pa.color = Color.rgb(66, 68, 74)
                    ca.drawRect(wx0 + 4f, y0 + 5f, wx0 + 28f, y0 + 18f, pa)
                    pa.color = Color.rgb(22, 24, 28)
                    ca.drawCircle(wx0 + 16f, y0 + 11.5f, 4.5f, pa)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    private fun buildResidentialTowerPair(): Pair<Bitmap, Bitmap> {
        val sz = 1024
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo)
        val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(58, 56, 60))
        ce.drawColor(Color.BLACK)

        val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(919)

        val cols = 8
        val rows = 14
        val cw = sz.toFloat() / cols
        val ch = sz.toFloat() / rows

        pa.color = Color.argb(35, 25, 25, 30)
        for (i in 0 until 64) {
            val y = i * (sz / 64f)
            ca.drawLine(0f, y, sz.toFloat(), y, pa)
        }

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(20, 22, 28)
                ca.drawRect(x0 + 8f, y0 + 10f, x0 + cw - 8f, y0 + ch - 4f, pa)

                val gx0 = x0 + 16f
                val gy0 = y0 + 14f
                val gx1 = x0 + cw - 16f
                val gy1 = y0 + ch * 0.66f
                pa.color = Color.rgb(16, 20, 28)
                ca.drawRect(gx0, gy0, gx1, gy1, pa)

                if (rnd.nextFloat() < 0.34f) {
                    val b = 0.32f + rnd.nextFloat() * 0.62f
                    val warm = rnd.nextFloat() < 0.78f
                    val cr = ((if (warm) 255 else 210) * b).toInt()
                    val cg = ((if (warm) 196 else 226) * b).toInt()
                    val cb = ((if (warm) 118 else 245) * b).toInt()
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(gx0 + 2f, gy0 + 2f, gx1 - 2f, gy1, pe)
                    if (rnd.nextFloat() < 0.6f) {
                        pe.color = Color.argb(125, 30, 24, 20)
                        ce.drawRect(gx0 + 2f, gy0 + 2f, gx0 + (gx1 - gx0) * 0.45f, gy1, pe)
                    }
                }

                val railTop = y0 + ch * 0.62f
                pa.color = Color.rgb(72, 72, 78)
                ca.drawRect(x0 + 6f, railTop, x0 + cw - 6f, y0 + ch - 3f, pa)
                pa.color = Color.rgb(96, 98, 108)
                ca.drawRect(x0 + 6f, railTop - 4f, x0 + cw - 6f, railTop, pa)
            }
        }
        return Pair(albedo, emissive)
    }

    private fun buildNeonSignAtlas(): Bitmap {
        val sz = 1024
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(8, 8, 14))

        data class SignSpec(
            val line1: String,
            val line2: String,
            val bgColor: Int,
            val borderColor: Int,
            val textColor: Int,
            val vertical: Boolean
        )

        val specs = arrayOf(
            SignSpec("渋谷", "SHIBUYA", Color.rgb(34, 6, 20), Color.rgb(255, 36, 118), Color.rgb(255, 195, 225), false),
            SignSpec("新宿", "SHINJUKU", Color.rgb(8, 22, 42), Color.rgb(35, 215, 255), Color.rgb(205, 248, 255), false),
            SignSpec("ラーメン", "RAMEN 24H", Color.rgb(42, 14, 6), Color.rgb(255, 145, 25), Color.rgb(255, 232, 165), false),
            SignSpec("カラオケ", "KARAOKE", Color.rgb(28, 8, 44), Color.rgb(195, 55, 255), Color.rgb(240, 205, 255), false),

            SignSpec("ドリフト", "DRIFT CLUB", Color.rgb(40, 8, 10), Color.rgb(255, 42, 52), Color.rgb(255, 218, 210), false),
            SignSpec("湾岸", "WANGAN GT", Color.rgb(6, 28, 36), Color.rgb(25, 245, 210), Color.rgb(210, 255, 248), false),
            SignSpec("居酒屋", "IZAKAYA", Color.rgb(46, 24, 6), Color.rgb(255, 190, 40), Color.rgb(255, 244, 195), false),
            SignSpec("ゲーム", "ARCADE 24H", Color.rgb(12, 18, 48), Color.rgb(80, 145, 255), Color.rgb(215, 235, 255), false),

            SignSpec("銀座", "GINZA", Color.rgb(36, 26, 10), Color.rgb(255, 210, 95), Color.rgb(255, 248, 220), true),
            SignSpec("チューン", "APEX GARAGE", Color.rgb(38, 6, 14), Color.rgb(255, 48, 88), Color.rgb(255, 230, 235), true),
            SignSpec("深夜", "MIDNIGHT", Color.rgb(10, 14, 42), Color.rgb(70, 175, 255), Color.rgb(220, 240, 255), true),
            SignSpec("ターボ", "SR20 TURBO", Color.rgb(32, 10, 38), Color.rgb(255, 65, 215), Color.rgb(255, 215, 248), true),

            SignSpec("首都高", "SHUTO C1", Color.rgb(6, 36, 22), Color.rgb(45, 245, 130), Color.rgb(220, 255, 235), false),
            SignSpec("東京", "TOKYO NIGHT", Color.rgb(42, 8, 26), Color.rgb(255, 40, 140), Color.rgb(255, 225, 240), false),
            SignSpec("ホテル", "HOTEL", Color.rgb(14, 24, 46), Color.rgb(95, 200, 255), Color.rgb(230, 246, 255), true),
            SignSpec("営業中", "OPEN 24H", Color.rgb(40, 18, 6), Color.rgb(255, 165, 35), Color.rgb(255, 240, 195), true)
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
            val x0 = col * cell + 8f
            val y0 = row * cell + 8f
            val x1 = (col + 1) * cell - 8f
            val y1 = (row + 1) * cell - 8f
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = sp.bgColor
            canvas.drawRoundRect(rect, 14f, 14f, pFill)

            pStroke.color = Color.argb(120, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
            pStroke.strokeWidth = 14f
            canvas.drawRoundRect(rect, 14f, 14f, pStroke)

            pStroke.color = sp.borderColor
            pStroke.strokeWidth = 5f
            canvas.drawRoundRect(rect, 14f, 14f, pStroke)

            val cx = (x0 + x1) * 0.5f
            val cy = (y0 + y1) * 0.5f

            if (!sp.vertical) {
                pText.textSize = 54f
                pText.color = Color.argb(145, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
                canvas.drawText(sp.line1, cx, cy - 8f, pText)
                pText.color = sp.textColor
                canvas.drawText(sp.line1, cx, cy - 10f, pText)

                pText.textSize = 27f
                pText.color = sp.borderColor
                canvas.drawText(sp.line2, cx, cy + 48f, pText)
            } else {
                pText.textSize = 44f
                val chars = sp.line1.toCharArray()
                val startY = y0 + 54f
                val stepY = min(44f, 130f / max(1, chars.size))
                for (ci in chars.indices) {
                    val chStr = chars[ci].toString()
                    pText.color = sp.borderColor
                    canvas.drawText(chStr, cx + 1.5f, startY + ci * stepY + 1.5f, pText)
                    pText.color = sp.textColor
                    canvas.drawText(chStr, cx, startY + ci * stepY, pText)
                }
                pText.textSize = 22f
                pText.color = sp.borderColor
                canvas.drawText(sp.line2, cx, y1 - 22f, pText)
            }
        }
        return bmp
    }

    private fun buildGantrySignAtlas(): Bitmap {
        val w = 1024
        val h = 512
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(8, 72, 42))

        val signs = arrayOf(
            arrayOf("C1", "新宿  銀座", "SHINJUKU / GINZA", "↓        ↓"),
            arrayOf("B", "湾岸線  羽田", "WANGAN / HANEDA", "↓        ↓"),
            arrayOf("3", "渋谷  用賀", "SHIBUYA / YOGA", "↓        ↘"),
            arrayOf("C1", "都心環状  出口", "INNER LOOP / EXIT", "↓        ↓")
        )

        val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.rgb(235, 245, 240)
            strokeWidth = 7f
        }
        val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val cw = w / 2f
        val ch = h / 2f
        for (i in 0 until 4) {
            val x0 = (i % 2) * cw + 12f
            val y0 = (i / 2) * ch + 12f
            val x1 = x0 + cw - 24f
            val y1 = y0 + ch - 24f
            val rect = RectF(x0, y0, x1, y1)

            pFill.color = Color.rgb(10, 96, 54)
            canvas.drawRoundRect(rect, 12f, 12f, pFill)
            canvas.drawRoundRect(rect, 12f, 12f, pStroke)

            val badge = RectF(x0 + 22f, y0 + 26f, x0 + 96f, y0 + 92f)
            pFill.color = Color.rgb(18, 78, 168)
            canvas.drawRoundRect(badge, 10f, 10f, pFill)
            pStroke.strokeWidth = 3f
            canvas.drawRoundRect(badge, 10f, 10f, pStroke)
            pStroke.strokeWidth = 7f

            pText.textSize = 36f
            canvas.drawText(signs[i][0], badge.centerX(), badge.centerY() + 13f, pText)

            val cx = (x0 + 100f + x1) * 0.5f
            pText.textSize = 42f
            canvas.drawText(signs[i][1], cx, y0 + 78f, pText)

            pText.textSize = 26f
            pText.color = Color.rgb(220, 236, 228)
            canvas.drawText(signs[i][2], cx, y0 + 126f, pText)

            pText.textSize = 44f
            pText.color = Color.WHITE
            canvas.drawText(signs[i][3], (x0 + x1) * 0.5f, y1 - 24f, pText)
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
                    Color.argb(aCenter, 245, 248, 255),
                    Color.argb((aCenter * 0.45f).toInt(), 220, 226, 238),
                    Color.argb(0, 200, 208, 222)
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
                val alpha = (core * core * (3f - 2f * core) * 0.86f).coerceIn(0f, 1f)
                pixels[y * sz + x] = Color.argb((alpha * 255f).toInt(), 0, 0, 0)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }
}

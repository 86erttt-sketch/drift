package com.example.shutoku

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Набор текстурных карт GPU для GRAPHICS POLISH 2:
 * - Дорога (3 карты): Albedo (512/1024/2048px с мелкой каменной крошкой и полосным износом),
 *   Macro Wet/Tone/Roughness и выделенная Micro-Aggregate Normal + Grit/Sparkle карта
 * - Отдельный реалистичный бетон отбойников (холодный дорожный бетон, швы секций, сколы, следы шин, грязь снизу)
 * - Архитектурный бетон зданий/эстакад + облицовка тоннелей
 * - 8 разных пар фасадов Токио (Albedo + Emissive) с отражающим стеклом (без провалов в чёрный)
 * - Атлас 16 неоновых вывесок, 8 японских дорожных знаков, fBM-спрайт дыма и тень с AO 4 колёс
 */
class CityTextures(
    private val assets: AssetManager,
    private val tex: TextureManager,
    val resolutionTier: Int,
    val shadowTexSize: Int
) {
    val roadAlbedo: Int
    val roadWetMacro: Int
    val roadNormalDetail: Int
    val roadPbrNormal: Int
    val roadPbrRough: Int
    val hasRoadPbrTextures: Boolean
    val concreteAlbedo: Int
    val barrierConcreteAlbedo: Int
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

    val terracottaFacadeAlbedo: Int
    val terracottaFacadeEmissive: Int

    val curtainFacadeAlbedo: Int
    val curtainFacadeEmissive: Int

    val sidewalkAlbedo: Int
    val streetPropAtlas: Int
    val foliageAlbedo: Int
    val curveChevronAlbedo: Int
    val roadMarkingAlbedo: Int
    val mountainRockAlbedo: Int
    val mountainRockNormal: Int

    val neonSignAtlas: Int
    val gantrySignAtlas: Int

    val smokeSprite: Int
    val carShadowTex: Int
    val carEnvCube: Int
    val carEnvMaxMip: Float
    val tougeEnvCube: Int

    private val ownedIds = ArrayList<Int>(32)
    private var scratchPixels = IntArray(0)

    private fun obtainScratch(count: Int): IntArray {
        if (scratchPixels.size < count) scratchPixels = IntArray(count)
        return scratchPixels
    }

    init {
        val maxGpu = tex.maxTexSize
        val roadSz = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; 2 -> 1024; else -> 2048 })
        val auxSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; 2 -> 512; else -> 1024 })
        val concSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; 2 -> 512; else -> 1024 })
        val facadeSz = min(maxGpu, when (resolutionTier) { 0 -> 256; else -> 512 })
        val signSz = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 512; else -> 1024 })
        val smokeSz = min(maxGpu, when (resolutionTier) { 0 -> 256; else -> 512 })
        val shSz = min(maxGpu, shadowTexSize.coerceIn(128, 512))

        fun up(bmp: Bitmap, repeat: Boolean = true, mip: Boolean = true): Int {
            val id = tex.uploadBitmap(bmp, repeatWrap = repeat, generateMipmaps = mip, recycleAfter = true)
            if (id != 0 && id != tex.whiteTexId && id != tex.blackTexId) {
                ownedIds.add(id)
            }
            return id
        }

        fun loadRoadAsset(path: String, targetDim: Int): Int {
            return try {
                val sampleSize = when {
                    targetDim <= 512 -> 4
                    targetDim <= 1024 -> 2
                    else -> 1
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inScaled = false
                    inPremultiplied = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inDither = false
                }
                val bmp = assets.open(path).use { BitmapFactory.decodeStream(it, null, opts) } ?: return 0
                up(bmp, repeat = true, mip = true)
            } catch (_: Throwable) {
                0
            }
        }

        val roadPbrAlbDim = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; else -> 2048 })
        val roadPbrDataDim = min(maxGpu, when (resolutionTier) { 0 -> 512; 1 -> 1024; 2 -> 1024; else -> 2048 })

        val loadedRoadAlb = loadRoadAsset("textures/asphalt_wet_albedo.jpg", roadPbrAlbDim)
        val loadedRoadNrm = loadRoadAsset("textures/asphalt_wet_normal.jpg", roadPbrDataDim)
        val loadedRoadRgh = loadRoadAsset("textures/asphalt_wet_roughness.jpg", roadPbrDataDim)

        roadWetMacro = up(buildRoadWetMacro(auxSz))
        roadNormalDetail = up(buildRoadNormalDetail(auxSz))

        if (loadedRoadAlb != 0 && loadedRoadNrm != 0 && loadedRoadRgh != 0) {
            roadAlbedo = loadedRoadAlb
            roadPbrNormal = loadedRoadNrm
            roadPbrRough = loadedRoadRgh
            hasRoadPbrTextures = true
        } else {
            if (loadedRoadAlb != 0) { tex.deleteTexture(loadedRoadAlb); ownedIds.remove(loadedRoadAlb) }
            if (loadedRoadNrm != 0) { tex.deleteTexture(loadedRoadNrm); ownedIds.remove(loadedRoadNrm) }
            if (loadedRoadRgh != 0) { tex.deleteTexture(loadedRoadRgh); ownedIds.remove(loadedRoadRgh) }
            roadAlbedo = up(buildRoadAlbedo(roadSz))
            roadPbrNormal = roadNormalDetail
            roadPbrRough = tex.whiteTexId
            hasRoadPbrTextures = false
        }
        concreteAlbedo = up(buildArchConcrete(concSz))
        barrierConcreteAlbedo = up(buildJerseyBarrierConcrete(concSz))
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

        val (tera, tere) = buildTerracottaTowerPair(facadeSz)
        terracottaFacadeAlbedo = up(tera); terracottaFacadeEmissive = up(tere)

        val (cura, cure) = buildCurtainWallPair(facadeSz)
        curtainFacadeAlbedo = up(cura); curtainFacadeEmissive = up(cure)

        sidewalkAlbedo = up(buildSidewalkConcrete(concSz))
        streetPropAtlas = up(buildStreetPropAtlas(signSz), repeat = false)
        foliageAlbedo = up(buildFoliageTexture(256))
        curveChevronAlbedo = up(buildCurveChevronTexture(256))
        roadMarkingAlbedo = up(buildRoadMarkingTexture(256))
        val rockSz = min(maxGpu, when (resolutionTier) { 0 -> 256; 1 -> 512; else -> 1024 })
        val (rockAlbBmp, rockNrmBmp) = buildMountainRockPair(rockSz)
        mountainRockAlbedo = up(rockAlbBmp)
        mountainRockNormal = up(rockNrmBmp)

        neonSignAtlas = up(buildNeonSignAtlas(signSz), repeat = false)
        gantrySignAtlas = up(buildGantrySignAtlas(signSz), repeat = false)

        smokeSprite = up(buildSmokeSprite(smokeSz), repeat = false)
        carShadowTex = up(buildCarShadowTexture(shSz), repeat = false, mip = false)

        val envCubeSz = when (resolutionTier) {
            0 -> 64
            1, 2 -> 128
            else -> 256
        }
        val (envMips, usableMaxMip) = buildTokyoNightEnvCubemapMipChain(envCubeSz)
        carEnvMaxMip = usableMaxMip
        val envId = tex.uploadCubemapMipChain(envMips, recycleAfter = true)
        if (envId != 0 && envId != tex.fallbackCubeTexId) {
            ownedIds.add(envId)
        }
        carEnvCube = envId

        val (tougeMips, _) = buildTougeMountainEnvCubemapMipChain(envCubeSz)
        val tougeId = tex.uploadCubemapMipChain(tougeMips, recycleAfter = true)
        if (tougeId != 0 && tougeId != tex.fallbackCubeTexId) {
            ownedIds.add(tougeId)
        }
        tougeEnvCube = tougeId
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
     * ВЫСОКОДЕТАЛИЗИРОВАННЫЙ АСФАЛЬТ SHUTOKU:
     * - Плотная мелкая фактура щебня (4 октавы шума + контрастная каменная крошка)
     * - Разные по износу полосы (разная партия укладки асфальта между левой, центральной и правой полосами)
     * - Тёмные накаты колёс, продольные битумные швы и микротрещины
     * - Чёткая, контрастная японская дорожная разметка
     */
    private fun buildRoadAlbedo(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val rnd = Random(107)
        val laneCenters = floatArrayOf(0.15f, 0.38f, 0.62f, 0.85f)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val nMacro = tileableNoise(u, v, 5, 5, 11)
                val nMid = tileableNoise(u, v, 22, 22, 23)
                val nFine = tileableNoise(u, v, 84, 84, 37)
                val nMicro = tileableNoise(u, v, 220, 220, 59)

                // Мелкая минеральная крошка (щебень разных оттенков серого/базальта)
                val r1 = rnd.nextFloat()
                val grit = (r1 - 0.5f) * 0.115f
                val pebble = when {
                    r1 > 0.945f -> 0.082f
                    r1 < 0.085f -> -0.052f
                    else -> 0f
                }

                // Небольшой реалистичный перепад оттенка между полосами (перекладка асфальта полосами)
                val laneBatch = when {
                    u < 0.258f -> -0.012f
                    u < 0.500f -> 0.010f
                    u < 0.742f -> -0.008f
                    else -> 0.014f
                }

                // Накаты шин + лёгкий масляный центр в каждой полосе
                var wear = 0f
                var oilCenter = 0f
                for (lc in laneCenters) {
                    val d1 = (u - (lc - 0.036f)) / 0.024f
                    val d2 = (u - (lc + 0.036f)) / 0.024f
                    val dc = (u - lc) / 0.022f
                    wear += max(0f, 1f - d1 * d1) * 0.16f + max(0f, 1f - d2 * d2) * 0.16f
                    oilCenter += max(0f, 1f - dc * dc) * 0.08f
                }

                val edgeDist = min(u, 1f - u)
                val shoulderDust = max(0f, 1f - edgeDist / 0.050f) * 0.11f
                val gutterDark = max(0f, 1f - edgeDist / 0.015f) * 0.09f

                val base = (
                    0.162f +
                        laneBatch +
                        nMacro * 0.036f +
                        nMid * 0.032f +
                        nFine * 0.030f +
                        nMicro * 0.028f +
                        grit +
                        pebble -
                        wear * 0.044f -
                        oilCenter * 0.024f +
                        shoulderDust -
                        gutterDark
                    ).coerceIn(0.055f, 0.39f)

                val warmTint = (nFine - 0.5f) * 0.020f
                val r = ((base * (0.980f + warmTint)) * 255f).toInt().coerceIn(0, 255)
                val g = ((base * 0.996f) * 255f).toInt().coerceIn(0, 255)
                val b = ((base * (1.032f - warmTint)) * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 1024f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Тонкие технологические швы укладки полос (мягкие, без жирных чёрных линий)
        p.style = Paint.Style.STROKE
        p.color = Color.argb(52, 26, 28, 32)
        p.strokeWidth = 1.3f * sc
        for (seamU in floatArrayOf(0.258f, 0.742f)) {
            canvas.drawLine(seamU * sz, 0f, seamU * sz, sz.toFloat(), p)
        }

        val crRnd = Random(309)

        // 1. Деликатные участки перекладки асфальта (едва заметный перепад тона, без грубых чёрных рамок)
        p.style = Paint.Style.FILL
        for (pt in 0 until 5) {
            val px0 = (0.08f + crRnd.nextFloat() * 0.72f) * sz
            val py0 = crRnd.nextFloat() * (sz * 0.76f)
            val pw = (68f + crRnd.nextFloat() * 120f) * sc
            val ph = (85f + crRnd.nextFloat() * 165f) * sc
            val darker = crRnd.nextBoolean()
            p.color = if (darker) Color.argb(28, 24, 26, 30) else Color.argb(24, 68, 70, 76)
            canvas.drawRect(px0, py0, px0 + pw, py0 + ph, p)
            p.style = Paint.Style.STROKE
            p.color = Color.argb(46, 26, 28, 32)
            p.strokeWidth = 1.2f * sc
            canvas.drawRect(px0, py0, px0 + pw, py0 + ph, p)
            p.style = Paint.Style.FILL
        }

        // 2. Естественные тонкие волосяные трещины асфальта (без чрезмерно чёрных и грубых полос!)
        p.style = Paint.Style.STROKE
        for (c in 0 until 18) {
            var cx = (0.07f + crRnd.nextFloat() * 0.86f) * sz
            var cy = crRnd.nextFloat() * sz
            val mainThick = (0.85f + crRnd.nextFloat() * 0.85f) * sc
            val segs = 5 + crRnd.nextInt(6)
            for (s in 0 until segs) {
                val nx = cx + (crRnd.nextFloat() - 0.5f) * 26f * sc
                val ny = cy + (9f + crRnd.nextFloat() * 20f) * sc
                p.color = Color.argb(30, 58, 60, 64)
                p.strokeWidth = mainThick + 1.1f * sc
                canvas.drawLine(cx, cy, nx, ny, p)
                p.color = Color.argb(76, 26, 28, 32)
                p.strokeWidth = mainThick
                canvas.drawLine(cx, cy, nx, ny, p)
                if (crRnd.nextFloat() < 0.28f) {
                    p.strokeWidth = mainThick * 0.65f
                    p.color = Color.argb(54, 28, 30, 34)
                    canvas.drawLine(nx, ny, nx + (crRnd.nextFloat() - 0.5f) * 20f * sc, ny + (crRnd.nextFloat() - 0.2f) * 16f * sc, p)
                }
                cx = nx; cy = ny
            }
        }

        // 3. Ливневые решётки вдоль обочин и чугунный канализационный люк (японская городская улица)
        p.style = Paint.Style.FILL
        for (grY in floatArrayOf(0.18f, 0.68f)) {
            for (sideU in floatArrayOf(0.015f, 0.985f)) {
                val gx = sideU * sz; val gy = grY * sz
                p.color = Color.argb(210, 18, 20, 24)
                canvas.drawRect(gx - 12f * sc, gy - 26f * sc, gx + 12f * sc, gy + 26f * sc, p)
                p.color = Color.argb(180, 62, 66, 74)
                for (bar in -3..3) {
                    canvas.drawRect(gx - 10f * sc, gy + bar * 6.5f * sc, gx + 10f * sc, gy + bar * 6.5f * sc + 2.4f * sc, p)
                }
            }
        }
        // Чугунный круглый люк ближе к правой полосе
        val mx = sz * 0.84f; val my = sz * 0.42f
        p.color = Color.argb(200, 32, 34, 38)
        canvas.drawCircle(mx, my, 19f * sc, p)
        p.style = Paint.Style.STROKE
        p.color = Color.argb(170, 56, 60, 66)
        p.strokeWidth = 2.6f * sc
        canvas.drawCircle(mx, my, 17f * sc, p)
        canvas.drawCircle(mx, my, 10f * sc, p)

        // Чёткая японская двойная оранжево-янтарная осевая линия (запрет пересечения)
        p.style = Paint.Style.FILL
        p.color = Color.argb(242, 228, 158, 38)
        canvas.drawRect(sz * 0.4895f, 0f, sz * 0.4958f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.5042f, 0f, sz * 0.5105f, sz.toFloat(), p)

        // Чёткие белые краевые линии проезжей части
        p.color = Color.argb(238, 228, 232, 236)
        canvas.drawRect(sz * 0.032f, 0f, sz * 0.042f, sz.toFloat(), p)
        canvas.drawRect(sz * 0.958f, 0f, sz * 0.968f, sz.toFloat(), p)

        // Ровные японские белые пунктирные разделители полос (правильный шаг 50/50 без разрывов на стыках тайла)
        for (dashU in floatArrayOf(0.256f, 0.744f)) {
            val x0 = sz * (dashU - 0.0048f)
            val x1 = sz * (dashU + 0.0048f)
            canvas.drawRect(x0, 64f * sc, x1, 320f * sc, p)
            canvas.drawRect(x0, 576f * sc, x1, 832f * sc, p)
        }

        // Лёгкие естественные потёртости краски (без размытия чёткости)
        p.color = Color.argb(44, 34, 35, 38)
        for (k in 0 until 150) {
            val rx = crRnd.nextFloat() * sz
            val ry = crRnd.nextFloat() * sz
            canvas.drawRect(rx, ry, rx + (4f + crRnd.nextFloat() * 10f) * sc, ry + (2f + crRnd.nextFloat() * 3.5f) * sc, p)
        }

        return bmp
    }

    /**
     * Мировая макро-карта дороги:
     * R = органические локальные влажные участки (~16-20% дороги)
     * G = макро-вариация оттенка / заплатки переукладки асфальта (убирает однородность!)
     * B = шероховатость (сухой асфальт 0.78..0.94, влажный 0.18..0.34)
     */
    private fun buildRoadWetMacro(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val p1 = tileableNoise(u, v, 4, 6, 71)
                val p2 = tileableNoise(u, v, 11, 15, 83)
                val p3 = tileableNoise(u, v, 29, 29, 97)
                val rawWet = p1 * 0.48f + p2 * 0.34f + p3 * 0.18f
                val poolLin = ((rawWet - 0.46f) / 0.20f).coerceIn(0f, 1f)
                val poolSmooth = poolLin * poolLin * (3f - 2f * poolLin) * 0.96f
                val dampFilm = (0.16f + p2 * 0.16f + p3 * 0.08f).coerceIn(0.14f, 0.38f)
                val wetSmooth = max(dampFilm, poolSmooth)

                // Выразительные естественные вариации тона асфальта и ремонтные полосы
                val m1 = tileableNoise(u, v, 3, 5, 163)
                val m2 = tileableNoise(u, v, 10, 14, 179)
                val m3 = tileableNoise(u, v, 24, 24, 193)
                val macroTone = (m1 * 0.52f + m2 * 0.32f + m3 * 0.16f).coerceIn(0f, 1f)

                val rough = (0.86f - wetSmooth * 0.62f + (m2 - 0.5f) * 0.16f).coerceIn(0.18f, 0.94f)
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
     * Tangent-Space карта микрорельефа камня/асфальта/бетона:
     * R = нормаль X, G = нормаль Z, B = микровысота / фактура зерна (используется и для микро-альбедо, и для блеска кварца).
     */
    private fun buildRoadNormalDetail(sz: Int): Bitmap {
        val height = FloatArray(sz * sz)
        val rnd = Random(547)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 18, 18, 311)
                val n2 = tileableNoise(u, v, 54, 54, 331)
                val n3 = tileableNoise(u, v, 148, 148, 353)
                val grain = rnd.nextFloat()
                height[y * sz + x] = (n1 * 0.30f + n2 * 0.30f + n3 * 0.22f + grain * 0.18f).coerceIn(0f, 1f)
            }
        }

        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val strength = 3.8f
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
                val hVal = height[y * sz + x]
                pixels[y * sz + x] = Color.argb(
                    255,
                    (nx * 255f).toInt(),
                    (nz * 255f).toInt(),
                    (hVal * 255f).toInt()
                )
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * РЕАЛИСТИЧНЫЙ ДОРОЖНЫЙ БЕТОН ОТБОЙНИКОВ JERSEY (БЕЗ КОРИЧНЕВОГО ОТТЕНКА!):
     * - Прохладный нейтрально-серый сборный бетон (как на реальной Shutoku C1)
     * - Чёткие вертикальные деформационные швы между секциями (каждые 4м) со светлой фаской и тёмной щелью
     * - Технологические отверстия опалубки, мелкая пористость бетона
     * - Дорожная грязь строго СНИЗУ (v -> 1.0) и реальные чёрные чиркаши от шин/бамперов в рабочей зоне!
     */
    private fun buildJerseyBarrierConcrete(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val rnd = Random(419)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz // v = 0.0 ВЕРХ отбойника, v = 1.0 НИЗ у асфальта!
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 8, 4, 211)
                val n2 = tileableNoise(u, v, 28, 16, 227)
                val n3 = tileableNoise(u, v, 80, 48, 239)
                val pores = (rnd.nextFloat() - 0.5f) * 0.055f

                // Вертикальные потёки дождя сверху вниз от кромки парапета
                val drip = tileableNoise(u, v * 0.25f, 42, 3, 257) * (1f - v) * 0.07f
                // Дорожная грязь и брызги асфальта строго внизу (v = 0.72..1.0)
                val bottomSplash = max(0f, (v - 0.68f) / 0.32f)
                val splashGrime = bottomSplash * bottomSplash * (0.24f + 0.10f * n2)

                // Лёгкая разница тона между соседними 4-метровыми бетонными секциями
                val panelTint = if (u < 0.5f) 0.018f else -0.016f

                val lum = (0.56f + panelTint + (n1 - 0.5f) * 0.11f + (n2 - 0.5f) * 0.07f + (n3 - 0.5f) * 0.05f + pores - drip - splashGrime)
                    .coerceIn(0.18f, 0.78f)

                // Строго чистый прохладно-нейтральный серый бетон (B слегка выше R — 0% коричневизны!)
                val r = (lum * 0.965f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.992f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.038f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // 2 глубоких вертикальных шва между 4-метровыми секциями отбойника (на u = 0.0 и u = 0.5)
        for (px in floatArrayOf(0f, sz * 0.5f)) {
            // Светлая бетонная фаска слева/справа от шва
            p.color = Color.argb(95, 195, 202, 210)
            p.strokeWidth = 3.5f * sc
            canvas.drawLine(px + 4.5f * sc, 0f, px + 4.5f * sc, sz.toFloat(), p)
            // Глубокая тёмная щель шва
            p.color = Color.argb(205, 24, 26, 30)
            p.strokeWidth = 5.0f * sc
            canvas.drawLine(px + 1.5f * sc, 0f, px + 1.5f * sc, sz.toFloat(), p)
        }

        // Тонкая горизонтальная линия излома профиля Jersey (на v = 0.65)
        p.color = Color.argb(90, 32, 35, 40)
        p.strokeWidth = 2.5f * sc
        canvas.drawLine(0f, sz * 0.65f, sz.toFloat(), sz * 0.65f, p)

        // Технологические отверстия опалубки с лёгкими потёками под ними
        p.style = Paint.Style.FILL
        for (col in floatArrayOf(0.12f, 0.38f, 0.62f, 0.88f)) {
            for (row in floatArrayOf(0.24f, 0.50f)) {
                val cx = col * sz; val cy = row * sz
                p.color = Color.argb(145, 26, 28, 32)
                canvas.drawCircle(cx, cy, 4.0f * sc, p)
                p.color = Color.argb(55, 36, 38, 42)
                canvas.drawRect(cx - 2.2f * sc, cy + 3f * sc, cx + 2.2f * sc, cy + 28f * sc, p)
            }
        }

        // Реалистичные следы эксплуатации: чёрные чиркаши шин и потёртости вдоль отбойника
        val sRnd = Random(733)
        for (k in 0 until 10) {
            val sx = sRnd.nextFloat() * sz * 0.8f
            val sy = (0.34f + sRnd.nextFloat() * 0.44f) * sz
            val len = (36f + sRnd.nextFloat() * 88f) * sc
            p.color = Color.argb(42 + sRnd.nextInt(46), 18, 20, 22)
            p.strokeWidth = (4f + sRnd.nextFloat() * 9f) * sc
            canvas.drawLine(sx, sy, sx + len, sy + (sRnd.nextFloat() - 0.5f) * 14f * sc, p)
        }

        return bmp
    }

    /** Архитектурный бетон колонн, балконов, опор, мостов и эстакад (чистый нейтрально-холодный серый). */
    private fun buildArchConcrete(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 6, 6, 211)
                val n2 = tileableNoise(u, v, 24, 24, 227)
                val n3 = tileableNoise(u, v, 64, 64, 239)
                val streak = tileableNoise(u, v * 0.25f, 36, 4, 251)
                val grime = v * 0.14f + streak * 0.06f
                val lum = (0.48f + (n1 - 0.5f) * 0.13f + (n2 - 0.5f) * 0.08f + (n3 - 0.5f) * 0.05f - grime)
                    .coerceIn(0.20f, 0.72f)
                val r = (lum * 0.965f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.990f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.035f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(135, 24, 26, 30)
        p.strokeWidth = 2.8f * sc
        for (i in 0 until 4) {
            val px = i * (sz / 4f)
            canvas.drawLine(px, 0f, px, sz.toFloat(), p)
        }
        canvas.drawLine(0f, sz * 0.5f, sz.toFloat(), sz * 0.5f, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(115, 20, 22, 26)
        for (row in intArrayOf(128, 384)) {
            for (col in intArrayOf(64, 192, 320, 448)) {
                canvas.drawCircle(col * sc, row * sc, 3.8f * sc, p)
            }
        }
        return bmp
    }

    private fun buildTunnelWall(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        canvas.drawColor(Color.rgb(42, 46, 52))
        p.color = Color.rgb(30, 34, 40)
        for (i in 0 until 8) {
            val x = i * (sz / 8f)
            canvas.drawRect(x, 0f, x + 5f * sc, sz * 0.52f, p)
        }

        val tileTop = sz * 0.52f
        p.color = Color.rgb(126, 130, 136)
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
        p.color = Color.rgb(48, 50, 56)
        canvas.drawRect(0f, sz * 0.90f, sz.toFloat(), sz.toFloat(), p)
        return bmp
    }

    /** Фасад 1: современный стеклянный небоскрёб Синдзюку (отражающее стекло без чёрных провалов). */
    private fun buildGlassSkyscraperPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(32, 40, 54)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(701)
        val cols = 16; val rows = 16
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val isMechFloor = (r == 7 || r == 15)
            val floorActivity = if (isMechFloor) 0.03f else 0.18f + rnd.nextFloat() * 0.48f
            val y0 = r * ch
            pa.color = Color.rgb(44, 52, 66)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.23f, pa)
            pa.color = Color.rgb(22, 28, 38)
            ca.drawRect(0f, y0 + ch * 0.23f, sz.toFloat(), y0 + ch * 0.27f, pa)

            var c = 0
            while (c < cols) {
                val span = 2 + rnd.nextInt(4)
                val lit = rnd.nextFloat() < floorActivity
                val intensity = if (lit) 0.30f + rnd.nextFloat() * 0.62f else 0f
                val toneChoice = rnd.nextFloat()
                val baseColor = when {
                    toneChoice < 0.56f -> Color.rgb(206, 224, 246)
                    toneChoice < 0.84f -> Color.rgb(236, 224, 198)
                    else -> Color.rgb(172, 214, 238)
                }

                for (k in 0 until span) {
                    val col = c + k
                    if (col >= cols) break
                    val x0 = col * cw
                    val wx0 = x0 + 3.5f * sc; val wy0 = y0 + ch * 0.27f
                    val wx1 = x0 + cw - 3.5f * sc; val wy1 = y0 + ch - 3.5f * sc

                    pa.color = if (isMechFloor) Color.rgb(34, 40, 48) else Color.rgb(28, 38, 54)
                    ca.drawRect(wx0, wy0, wx1, wy1, pa)
                    pa.color = Color.rgb(54, 62, 76)
                    ca.drawRect(x0, y0, x0 + 3.5f * sc, y0 + ch, pa)

                    if (lit && !isMechFloor && rnd.nextFloat() < 0.85f) {
                        val b = (intensity * (0.72f + rnd.nextFloat() * 0.28f)).coerceIn(0.20f, 0.92f)
                        val cr = (Color.red(baseColor) * b).toInt()
                        val cg = (Color.green(baseColor) * b).toInt()
                        val cb = (Color.blue(baseColor) * b).toInt()
                        pe.shader = LinearGradient(
                            wx0, wy0, wx0, wy1,
                            Color.rgb(cr, cg, cb),
                            Color.rgb((cr * 0.32f).toInt(), (cg * 0.32f).toInt(), (cb * 0.32f).toInt()),
                            Shader.TileMode.CLAMP
                        )
                        ce.drawRect(wx0 + sc, wy0 + sc, wx1 - sc, wy1 - sc, pe)
                        pe.shader = null
                        pe.color = Color.argb(160, min(255, cr + 32), min(255, cg + 32), min(255, cb + 32))
                        ce.drawRect(wx0 + 6f * sc, wy0 + 3f * sc, wx1 - 6f * sc, wy0 + 6.5f * sc, pe)

                        if (rnd.nextFloat() < 0.42f) {
                            pe.color = Color.argb(125, 16, 20, 28)
                            ce.drawRect(wx0, wy0, wx1, wy0 + (wy1 - wy0) * (0.22f + rnd.nextFloat() * 0.36f), pe)
                        }
                        if (rnd.nextFloat() < 0.55f) {
                            pe.color = Color.argb(145, 14, 16, 22)
                            ce.drawRect(wx0 + 4f * sc, wy1 - 9f * sc, wx1 - 4f * sc, wy1, pe)
                        }
                    }
                }
                c += span
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 2: коммерческая башня Сибуи. */
    private fun buildCommercialTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(58, 62, 70)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(809)
        val cols = 10; val rows = 14
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(72, 76, 84)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.27f, pa)
            pa.color = Color.rgb(34, 38, 44)
            ca.drawRect(0f, y0 + ch * 0.27f, sz.toFloat(), y0 + ch * 0.34f, pa)

            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(78, 82, 90)
                ca.drawRect(x0, y0, x0 + 10f * sc, y0 + ch, pa)

                val wx0 = x0 + 12f * sc; val wy0 = y0 + ch * 0.34f
                val wx1 = x0 + cw - 8f * sc; val wy1 = y0 + ch - 6f * sc
                pa.color = Color.rgb(30, 38, 50)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)
                val midX = (wx0 + wx1) * 0.5f
                pa.color = Color.rgb(52, 58, 66)
                ca.drawRect(midX - 2f * sc, wy0, midX + 2f * sc, wy1, pa)

                val roll = rnd.nextFloat()
                if (roll < 0.38f) {
                    val b = 0.28f + rnd.nextFloat() * 0.64f
                    val colRgb = when {
                        roll < 0.16f -> Color.rgb((236 * b).toInt(), (212 * b).toInt(), (172 * b).toInt())
                        roll < 0.31f -> Color.rgb((218 * b).toInt(), (232 * b).toInt(), (248 * b).toInt())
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
                    pa.color = Color.rgb(84, 88, 94)
                    ca.drawRect(wx0 + 4f * sc, y0 + 5f * sc, wx0 + 28f * sc, y0 + 18f * sc, pa)
                    pa.color = Color.rgb(30, 34, 40)
                    ca.drawCircle(wx0 + 16f * sc, y0 + 11.5f * sc, 4.5f * sc, pa)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 3: японский жилой дом (Mansion). */
    private fun buildResidentialTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(78, 76, 78)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(919)
        val cols = 8; val rows = 14
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        pa.color = Color.argb(38, 34, 34, 38)
        for (i in 0 until 64) ca.drawLine(0f, i * (sz / 64f), sz.toFloat(), i * (sz / 64f), pa)

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(36, 40, 46)
                ca.drawRect(x0 + 8f * sc, y0 + 10f * sc, x0 + cw - 8f * sc, y0 + ch - 4f * sc, pa)

                val gx0 = x0 + 16f * sc; val gy0 = y0 + 14f * sc
                val gx1 = x0 + cw - 16f * sc; val gy1 = y0 + ch * 0.66f
                pa.color = Color.rgb(28, 36, 48)
                ca.drawRect(gx0, gy0, gx1, gy1, pa)

                if (rnd.nextFloat() < 0.30f) {
                    val b = 0.28f + rnd.nextFloat() * 0.58f
                    val warm = rnd.nextFloat() < 0.72f
                    val cr = ((if (warm) 238 else 206) * b).toInt()
                    val cg = ((if (warm) 210 else 222) * b).toInt()
                    val cb = ((if (warm) 166 else 240) * b).toInt()
                    pe.color = Color.rgb(cr, cg, cb)
                    ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx1 - 2f * sc, gy1, pe)
                    if (rnd.nextFloat() < 0.58f) {
                        pe.color = Color.argb(128, 30, 26, 24)
                        ce.drawRect(gx0 + 2f * sc, gy0 + 2f * sc, gx0 + (gx1 - gx0) * 0.46f, gy1, pe)
                    }
                }

                val railTop = y0 + ch * 0.62f
                pa.color = Color.rgb(92, 94, 100)
                ca.drawRect(x0 + 6f * sc, railTop, x0 + cw - 6f * sc, y0 + ch - 3f * sc, pa)
                pa.color = Color.rgb(116, 120, 128)
                ca.drawRect(x0 + 6f * sc, railTop - 4f * sc, x0 + cw - 6f * sc, railTop, pa)
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 4: хай-тек башня Роппонги / Гинза (ленточное остекление). */
    private fun buildTechTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(42, 48, 58)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1103)
        val rows = 18
        val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(62, 68, 78)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.36f, pa)
            pa.color = Color.rgb(44, 50, 60)
            ca.drawRect(0f, y0 + ch * 0.16f, sz.toFloat(), y0 + ch * 0.22f, pa)

            val gy0 = y0 + ch * 0.38f; val gy1 = y0 + ch * 0.94f
            pa.color = Color.rgb(26, 36, 52)
            ca.drawRect(0f, gy0, sz.toFloat(), gy1, pa)

            val segs = 12
            val sw = sz.toFloat() / segs
            val floorLit = rnd.nextFloat() < 0.46f
            for (s in 0 until segs) {
                val x0 = s * sw
                pa.color = Color.rgb(52, 60, 72)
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

    /** Фасад 5: плотный городской квартал Showa / Izakaya. */
    private fun buildShowaBlockPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(74, 70, 68)); ce.drawColor(Color.BLACK)
        val sc = sz / 512f
        val rnd = Random(701)
        val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        val pe = Paint(Paint.ANTI_ALIAS_FLAG)

        // Мелкая японская фасадная плитка и штукатурка + мягкие подтёки после дождя
        val cols = 10; val rows = 10
        val cw = sz / cols.toFloat(); val ch = sz / rows.toFloat()
        for (r in 0 until rows) {
            val y0 = r * ch
            // Межэтажный карнизный шов
            pa.color = Color.rgb(52, 50, 52)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + 4f * sc, pa)
            for (c in 0 until cols) {
                val x0 = c * cw
                val shade = 68 + rnd.nextInt(24)
                val warmShift = if (rnd.nextBoolean()) 4 else -2
                pa.color = Color.rgb(shade + 4 + warmShift, shade + 2, shade - warmShift)
                ca.drawRect(x0 + 2f * sc, y0 + 4f * sc, x0 + cw - 2f * sc, y0 + ch - 2f * sc, pa)

                // Горизонтальные швы японской фасадной плитки внутри панели
                pa.color = Color.argb(55, 36, 36, 40)
                ca.drawRect(x0 + 2f * sc, y0 + ch * 0.34f, x0 + cw - 2f * sc, y0 + ch * 0.34f + 1.5f * sc, pa)
                ca.drawRect(x0 + 2f * sc, y0 + ch * 0.68f, x0 + cw - 2f * sc, y0 + ch * 0.68f + 1.5f * sc, pa)

                // Металлическая рама японского раздвижного окна (引き違い窓) + подоконник
                val wx0 = x0 + 6f * sc; val wy0 = y0 + 11f * sc
                val wx1 = x0 + cw - 6f * sc; val wy1 = y0 + ch - 8f * sc
                pa.color = Color.rgb(42, 46, 52)
                ca.drawRect(wx0 - 2f * sc, wy0 - 2f * sc, wx1 + 2f * sc, wy1 + 3f * sc, pa)
                pa.color = Color.rgb(24, 30, 38)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)
                // Центральная стойка раздвижной рамы
                val midX = (wx0 + wx1) * 0.5f
                pa.color = Color.rgb(58, 62, 70)
                ca.drawRect(midX - 1.5f * sc, wy0, midX + 1.5f * sc, wy1, pa)
                // Подоконник и едва заметный след дождя под окном
                pa.color = Color.rgb(92, 90, 90)
                ca.drawRect(wx0 - 3f * sc, wy1 + 1f * sc, wx1 + 3f * sc, wy1 + 4f * sc, pa)
                pa.color = Color.argb(38, 22, 24, 28)
                ca.drawRect(wx0, wy1 + 4f * sc, wx1, y0 + ch - 1f * sc, pa)

                // Разнообразный живой ночной свет комнат (тёплый вольфрам, мягкий дневной, шторы/жалюзи)
                val litRoll = rnd.nextFloat()
                if (litRoll < 0.42f) {
                    val b = 0.32f + rnd.nextFloat() * 0.62f
                    val warm = litRoll < 0.28f
                    val cr = ((if (warm) 252 else 218) * b).toInt()
                    val cg = ((if (warm) 204 else 230) * b).toInt()
                    val cb = ((if (warm) 138 else 244) * b).toInt()
                    pe.shader = LinearGradient(
                        wx0, wy0, wx0, wy1,
                        Color.rgb(cr, cg, cb),
                        Color.rgb((cr * 0.45f).toInt(), (cg * 0.42f).toInt(), (cb * 0.40f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                    pe.shader = null
                    // Полузакрытая штора на части окон для реализма
                    if (rnd.nextFloat() < 0.42f) {
                        pe.color = Color.rgb((cr * 0.28f).toInt(), (cg * 0.26f).toInt(), (cb * 0.24f).toInt())
                        ce.drawRect(midX, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                    }
                    // Тёмная перекладина рамы поверх света
                    pe.color = Color.rgb(24, 26, 30)
                    ce.drawRect(midX - 1.5f * sc, wy0, midX + 1.5f * sc, wy1, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 6: японский брутализм Тораномон (глубокие бетонные кессоны). */
    private fun buildBrutalistTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(80, 84, 90)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1453)
        val cols = 6; val rows = 12
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        for (r in 0 until rows) {
            val y0 = r * ch
            for (c in 0 until cols) {
                val x0 = c * cw
                pa.color = Color.rgb(94, 98, 104)
                ca.drawRect(x0 + 4f * sc, y0 + 4f * sc, x0 + cw - 4f * sc, y0 + ch - 4f * sc, pa)
                pa.color = Color.rgb(46, 50, 56)
                ca.drawRect(x0 + 14f * sc, y0 + 12f * sc, x0 + cw - 14f * sc, y0 + ch - 10f * sc, pa)

                val wx0 = x0 + 22f * sc; val wy0 = y0 + 20f * sc
                val wx1 = x0 + cw - 22f * sc; val wy1 = y0 + ch - 14f * sc
                pa.color = Color.rgb(26, 34, 46)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)

                if (rnd.nextFloat() < 0.42f) {
                    val b = 0.25f + rnd.nextFloat() * 0.64f
                    val warm = rnd.nextFloat() < 0.56f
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
                    val third = (wx1 - wx0) / 3f
                    pe.color = Color.rgb(28, 32, 38)
                    ce.drawRect(wx0 + third - 2f * sc, wy0, wx0 + third + 2f * sc, wy1, pe)
                    ce.drawRect(wx0 + third * 2f - 2f * sc, wy0, wx0 + third * 2f + 2f * sc, wy1, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 7 (НОВЫЙ): классический токийский камень/плитка Гинза — узкие высокие окна и каменные пилястры. */
    private fun buildTerracottaTowerPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(92, 86, 82)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1621)
        val cols = 12; val rows = 10
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        // Горизонтальная рустовка каменных блоков
        pa.color = Color.argb(48, 36, 34, 34)
        for (i in 0 until 40) ca.drawLine(0f, i * (sz / 40f), sz.toFloat(), i * (sz / 40f), pa)

        for (r in 0 until rows) {
            val y0 = r * ch
            // Каменный пояс между этажами
            pa.color = Color.rgb(108, 102, 98)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.22f, pa)

            for (c in 0 until cols) {
                val x0 = c * cw
                // Высокий узкий оконный проём с тёмным откосом
                val wx0 = x0 + 14f * sc; val wy0 = y0 + ch * 0.26f
                val wx1 = x0 + cw - 14f * sc; val wy1 = y0 + ch - 8f * sc
                pa.color = Color.rgb(42, 42, 46)
                ca.drawRect(wx0 - 4f * sc, wy0 - 3f * sc, wx1 + 4f * sc, wy1 + 3f * sc, pa)
                pa.color = Color.rgb(28, 36, 48)
                ca.drawRect(wx0, wy0, wx1, wy1, pa)

                if (rnd.nextFloat() < 0.36f) {
                    val b = 0.26f + rnd.nextFloat() * 0.60f
                    val warm = rnd.nextFloat() < 0.68f
                    val cr = ((if (warm) 238 else 208) * b).toInt()
                    val cg = ((if (warm) 216 else 224) * b).toInt()
                    val cb = ((if (warm) 180 else 242) * b).toInt()
                    pe.shader = LinearGradient(
                        wx0, wy0, wx0, wy1,
                        Color.rgb(cr, cg, cb),
                        Color.rgb((cr * 0.34f).toInt(), (cg * 0.34f).toInt(), (cb * 0.34f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(wx0 + 2f * sc, wy0 + 2f * sc, wx1 - 2f * sc, wy1 - 2f * sc, pe)
                    pe.shader = null
                    // Поперечная рама окна
                    pe.color = Color.rgb(34, 36, 42)
                    val my = (wy0 + wy1) * 0.52f
                    ce.drawRect(wx0, my - 2f * sc, wx1, my + 2f * sc, pe)
                }
            }
        }
        return Pair(albedo, emissive)
    }

    /** Фасад 8 (НОВЫЙ): асимметричная стеклянная стена Midtown / Toranomon с двусветными атриумами (разбивает сетку!). */
    private fun buildCurtainWallPair(sz: Int): Pair<Bitmap, Bitmap> {
        val albedo = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val emissive = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val ca = Canvas(albedo); val ce = Canvas(emissive)
        ca.drawColor(Color.rgb(30, 38, 52)); ce.drawColor(Color.BLACK)

        val sc = sz / 1024f
        val pa = Paint(Paint.ANTI_ALIAS_FLAG); val pe = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(1847)
        val cols = 12; val rows = 16
        val cw = sz.toFloat() / cols; val ch = sz.toFloat() / rows

        // Матовые спандрельные пояса перекрытий
        for (r in 0 until rows) {
            val y0 = r * ch
            pa.color = Color.rgb(46, 56, 72)
            ca.drawRect(0f, y0, sz.toFloat(), y0 + ch * 0.16f, pa)
        }
        // Тонкая алюминиевая сетка навесного фасада
        pa.color = Color.rgb(66, 76, 92)
        for (c in 0 until cols) {
            ca.drawRect(c * cw, 0f, c * cw + 3f * sc, sz.toFloat(), pa)
        }

        // Крупные нерегулярные кластеры освещённых офисных этажей и двусветных атриумов
        var r = 0
        while (r < rows) {
            val isAtrium = (r % 5 == 2 && r + 1 < rows)
            val rowSpan = if (isAtrium) 2 else 1
            var c = 0
            while (c < cols) {
                val colSpan = 2 + rnd.nextInt(4)
                val endC = min(cols, c + colSpan)
                if (rnd.nextFloat() < (if (isAtrium) 0.55f else 0.34f)) {
                    val b = 0.24f + rnd.nextFloat() * 0.62f
                    val cool = rnd.nextFloat() < 0.72f
                    val cr = ((if (cool) 198 else 234) * b).toInt()
                    val cg = ((if (cool) 224 else 220) * b).toInt()
                    val cb = ((if (cool) 248 else 192) * b).toInt()
                    val x0 = c * cw + 4f * sc
                    val y0 = r * ch + ch * 0.18f
                    val x1 = endC * cw - 4f * sc
                    val y1 = (r + rowSpan) * ch - 3f * sc
                    pe.shader = LinearGradient(
                        x0, y0, x0, y1,
                        Color.rgb(cr, cg, cb),
                        Color.rgb((cr * 0.30f).toInt(), (cg * 0.30f).toInt(), (cb * 0.30f).toInt()),
                        Shader.TileMode.CLAMP
                    )
                    ce.drawRect(x0, y0, x1, y1, pe)
                    pe.shader = null
                    // Тёмные внутренние колонны и рамы поверх света
                    pe.color = Color.rgb(24, 30, 40)
                    for (cc in (c + 1) until endC) {
                        ce.drawRect(cc * cw - 1.5f * sc, y0, cc * cw + 3.5f * sc, y1, pe)
                    }
                }
                c = endC
            }
            r += rowSpan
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
            SignSpec("ラーメン", "RAMEN", Color.rgb(46, 14, 8), Color.rgb(232, 72, 36), Color.rgb(255, 242, 214), false),
            SignSpec("居酒屋", "IZAKAYA", Color.rgb(40, 20, 8), Color.rgb(236, 166, 44), Color.rgb(255, 245, 212), false),
            SignSpec("珈琲", "KISSATEN", Color.rgb(30, 20, 14), Color.rgb(222, 174, 96), Color.rgb(252, 240, 214), false),
            SignSpec("駐車場", "PARKING 24H", Color.rgb(12, 30, 62), Color.rgb(58, 146, 236), Color.rgb(232, 244, 255), false),

            SignSpec("焼鳥", "YAKITORI", Color.rgb(44, 12, 10), Color.rgb(224, 58, 42), Color.rgb(255, 236, 218), false),
            SignSpec("整備工場", "AUTO GARAGE", Color.rgb(16, 28, 42), Color.rgb(92, 168, 224), Color.rgb(232, 244, 252), false),
            SignSpec("寿司", "SUSHI BAR", Color.rgb(26, 20, 14), Color.rgb(232, 194, 112), Color.rgb(255, 248, 226), false),
            SignSpec("カラオケ", "KARAOKE", Color.rgb(16, 26, 48), Color.rgb(72, 164, 242), Color.rgb(230, 244, 255), false),

            SignSpec("中華そば", "NOODLES", Color.rgb(44, 14, 8), Color.rgb(238, 96, 36), Color.rgb(255, 240, 210), true),
            SignSpec("定食", "DINER", Color.rgb(38, 26, 12), Color.rgb(236, 192, 86), Color.rgb(255, 248, 226), true),
            SignSpec("酒処", "SAKE BAR", Color.rgb(34, 14, 12), Color.rgb(218, 62, 46), Color.rgb(255, 238, 224), true),
            SignSpec("営業中", "OPEN 24H", Color.rgb(42, 22, 8), Color.rgb(242, 158, 42), Color.rgb(255, 244, 210), true),

            SignSpec("首都高", "SHUTO C1", Color.rgb(10, 42, 26), Color.rgb(54, 196, 118), Color.rgb(232, 252, 240), false),
            SignSpec("渋谷", "SHIBUYA", Color.rgb(28, 16, 22), Color.rgb(228, 76, 86), Color.rgb(255, 236, 240), false),
            SignSpec("喫茶店", "CAFE", Color.rgb(34, 22, 14), Color.rgb(228, 178, 92), Color.rgb(255, 245, 220), true),
            SignSpec("薬局", "DRUGSTORE", Color.rgb(10, 38, 32), Color.rgb(52, 188, 146), Color.rgb(230, 252, 246), true)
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
            pStroke.color = Color.argb(95, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
            pStroke.strokeWidth = 9f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)
            pStroke.color = sp.borderColor
            pStroke.strokeWidth = 4.0f * sc
            canvas.drawRoundRect(rect, 12f * sc, 12f * sc, pStroke)

            val cx = (x0 + x1) * 0.5f; val cy = (y0 + y1) * 0.5f
            if (!sp.vertical) {
                pText.textSize = 52f * sc
                pText.color = Color.argb(110, Color.red(sp.borderColor), Color.green(sp.borderColor), Color.blue(sp.borderColor))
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
            // Чёткий японский круглый знак ограничения скорости (белый световозвращающий фон, красная кайма, тёмно-синие цифры)
            val rad = min(r.width(), r.height()) * 0.46f
            pFill.color = Color.rgb(236, 240, 244)
            canvas.drawCircle(r.centerX(), r.centerY(), rad, pFill)
            pStroke.color = Color.rgb(212, 34, 34)
            pStroke.strokeWidth = 22f * sc
            canvas.drawCircle(r.centerX(), r.centerY(), rad - 13f * sc, pStroke)
            pText.color = Color.rgb(18, 42, 126)
            pText.textSize = 86f * sc
            canvas.drawText(pair.second, r.centerX(), r.centerY() + 30f * sc, pText)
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
            pFill.color = Color.rgb(232, 168, 22)
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pFill)
            pStroke.color = Color.rgb(18, 18, 20)
            pStroke.strokeWidth = 10f * sc
            canvas.drawRoundRect(r, 10f * sc, 10f * sc, pStroke)
            pText.color = Color.rgb(16, 16, 18)
            pText.textSize = 112f * sc
            canvas.drawText("<<<", r.centerX(), r.centerY() + 38f * sc, pText)
        }
        return bmp
    }

    /** Японский тротуар из бетонной плитки, гранитного бордюра и жёлтой тактильной полосы (Tenji blocks). */
    private fun buildSidewalkConcrete(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz // v = 0 у бордюра, v = 1 у фасадов зданий
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 8, 8, 401)
                val n2 = tileableNoise(u, v, 32, 32, 419)
                val damp = (1f - v) * 0.12f
                val lum = (0.48f + (n1 - 0.5f) * 0.10f + (n2 - 0.5f) * 0.06f - damp).coerceIn(0.20f, 0.72f)
                val r = (lum * 0.96f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.98f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.03f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        val canvas = Canvas(bmp)
        val sc = sz / 512f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Гранитный бордюрный камень вдоль дороги (v = 0..0.11)
        p.color = Color.argb(190, 140, 146, 154)
        canvas.drawRect(0f, 0f, sz.toFloat(), sz * 0.10f, p)
        p.color = Color.argb(170, 28, 30, 36)
        p.strokeWidth = 3f * sc
        canvas.drawLine(0f, sz * 0.105f, sz.toFloat(), sz * 0.105f, p)

        // Сетка бетонной тротуарной плитки (8x8)
        p.color = Color.argb(115, 24, 26, 30)
        p.strokeWidth = 2.0f * sc
        for (i in 0 until 8) {
            val pos = i * (sz / 8f)
            canvas.drawLine(pos, 0f, pos, sz.toFloat(), p)
            if (i > 0) canvas.drawLine(0f, pos, sz.toFloat(), pos, p)
        }

        // Характерная японская жёлтая тактильная плитка (v = 0.24..0.35)
        p.style = Paint.Style.FILL
        p.color = Color.argb(215, 198, 162, 42)
        canvas.drawRect(0f, sz * 0.24f, sz.toFloat(), sz * 0.34f, p)
        p.color = Color.argb(95, 128, 102, 22)
        for (row in 0 until 4) {
            val ry = sz * (0.255f + row * 0.022f)
            canvas.drawRect(0f, ry, sz.toFloat(), ry + 3.2f * sc, p)
        }
        return bmp
    }

    /**
     * Атлас 4x2 (1024x1024) детализированных японских уличных объектов и витрин:
     * 0: Автомат Jihanki (синий/белый) | 1: Автомат Jihanki (красный/белый)
     * 2: Витрина Konbini (24H)         | 3: Фасад Раменной / Изакаи с занавесками Норен
     * 4: Рольставни гаража (сталь)     | 5: Панель японского светофора (3 линзы)
     * 6: Японские знаки (止まれ / 50)  | 7: Японская кирпичная кладка / плитка фасада
     */
    private fun buildStreetPropAtlas(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(22, 24, 28))
        val cw = sz / 4f
        val ch = sz / 2f
        val sc = sz / 1024f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val pTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        fun drawVendingSlot(slot: Int, bodyCol: Int, accentCol: Int) {
            val x0 = slot * cw; val y0 = 0f
            p.style = Paint.Style.FILL
            p.color = bodyCol
            canvas.drawRect(x0 + 4f * sc, y0 + 4f * sc, x0 + cw - 4f * sc, y0 + ch - 4f * sc, p)
            // Светящаяся витрина с 3 полками цветных банок и бутылок
            val wx0 = x0 + 18f * sc; val wx1 = x0 + cw - 18f * sc
            val wy0 = y0 + 28f * sc; val wy1 = y0 + ch * 0.62f
            p.color = Color.rgb(228, 238, 248)
            canvas.drawRect(wx0, wy0, wx1, wy1, p)
            val canCols = intArrayOf(
                Color.rgb(212, 42, 46), Color.rgb(42, 138, 218), Color.rgb(66, 168, 72),
                Color.rgb(232, 162, 34), Color.rgb(186, 112, 48), Color.rgb(240, 240, 245)
            )
            for (shelf in 0 until 3) {
                val sy = wy0 + 14f * sc + shelf * ((wy1 - wy0) / 3f)
                // Полка и сине-красная полоска "холодный / горячий"
                p.color = Color.rgb(36, 44, 58)
                canvas.drawRect(wx0 + 4f * sc, sy + 52f * sc, wx1 - 4f * sc, sy + 60f * sc, p)
                p.color = if (shelf == 2) Color.rgb(220, 56, 48) else Color.rgb(38, 128, 224)
                canvas.drawRect(wx0 + 6f * sc, sy + 61f * sc, wx1 - 6f * sc, sy + 69f * sc, p)
                for (can in 0 until 8) {
                    val cx = wx0 + 10f * sc + can * ((wx1 - wx0 - 20f * sc) / 8f)
                    p.color = canCols[(can + shelf * 2 + slot) % canCols.size]
                    canvas.drawRect(cx, sy + 8f * sc, cx + 17f * sc, sy + 50f * sc, p)
                    p.color = Color.argb(120, 255, 255, 255)
                    canvas.drawRect(cx + 3f * sc, sy + 12f * sc, cx + 7f * sc, sy + 44f * sc, p)
                }
            }
            // Полоса бренда + монетоприёмник + лоток выдачи
            p.color = accentCol
            canvas.drawRect(x0 + 14f * sc, wy1 + 12f * sc, x0 + cw - 14f * sc, wy1 + 50f * sc, p)
            pTxt.color = Color.WHITE; pTxt.textSize = 22f * sc
            canvas.drawText(if (slot == 0) "DRINKS 24H" else "COFFEE / TEA", x0 + cw * 0.5f, wy1 + 38f * sc, pTxt)
            p.color = Color.rgb(24, 28, 34)
            canvas.drawRect(x0 + 26f * sc, y0 + ch * 0.78f, x0 + cw - 26f * sc, y0 + ch * 0.92f, p)
        }

        // Слоты 0 и 1: автоматы Jihanki
        drawVendingSlot(0, Color.rgb(218, 224, 232), Color.rgb(28, 92, 186))
        drawVendingSlot(1, Color.rgb(186, 34, 40), Color.rgb(220, 48, 52))

        // Слот 2: Витрина Konbini (24H) с яркими полосами и полками внутри
        run {
            val x0 = 2f * cw; val y0 = 0f
            p.color = Color.rgb(220, 228, 234)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch * 0.24f, p)
            p.color = Color.rgb(24, 152, 82)
            canvas.drawRect(x0, y0 + ch * 0.05f, x0 + cw, y0 + ch * 0.10f, p)
            p.color = Color.rgb(32, 118, 206)
            canvas.drawRect(x0, y0 + ch * 0.14f, x0 + cw, y0 + ch * 0.19f, p)
            pTxt.color = Color.rgb(28, 36, 48); pTxt.textSize = 24f * sc
            canvas.drawText("24H MART", x0 + cw * 0.5f, y0 + ch * 0.225f, pTxt)
            // Светлый интерьер за стеклянной витриной
            p.color = Color.rgb(225, 236, 244)
            canvas.drawRect(x0 + 10f * sc, y0 + ch * 0.26f, x0 + cw - 10f * sc, y0 + ch - 12f * sc, p)
            // Полки с товарами внутри магазина
            for (r in 0 until 4) {
                val ry = y0 + ch * (0.40f + r * 0.14f)
                p.color = Color.rgb(156, 174, 192)
                canvas.drawRect(x0 + 14f * sc, ry, x0 + cw - 14f * sc, ry + 26f * sc, p)
                p.color = Color.rgb(72, 86, 102)
                canvas.drawRect(x0 + 14f * sc, ry + 26f * sc, x0 + cw - 14f * sc, ry + 32f * sc, p)
            }
            // Алюминиевые переплёты витрины
            p.color = Color.rgb(44, 50, 60)
            for (m in 1..2) {
                val mx = x0 + m * (cw / 3f)
                canvas.drawRect(mx - 4f * sc, y0 + ch * 0.25f, mx + 4f * sc, y0 + ch, p)
            }
        }

        // Слот 3: Фасад Раменной / Изакаи (тёплые деревянные рамы + занавески Норен + свет изнутри)
        run {
            val x0 = 3f * cw; val y0 = 0f
            p.color = Color.rgb(46, 32, 24)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch, p)
            // Тёплый внутренний свет ресторана сквозь деревянную решётку Сёдзи
            p.shader = LinearGradient(
                x0, y0 + ch * 0.34f, x0, y0 + ch,
                Color.rgb(248, 196, 118), Color.rgb(150, 86, 38), Shader.TileMode.CLAMP
            )
            canvas.drawRect(x0 + 12f * sc, y0 + ch * 0.34f, x0 + cw - 12f * sc, y0 + ch - 14f * sc, p)
            p.shader = null
            // Тёмные деревянные решётки раздвижных дверей Хикидо
            p.color = Color.rgb(38, 24, 16)
            for (c in 0..6) {
                val rx = x0 + 12f * sc + c * ((cw - 24f * sc) / 6f)
                canvas.drawRect(rx - 3f * sc, y0 + ch * 0.34f, rx + 3f * sc, y0 + ch, p)
            }
            for (r in 0..4) {
                val ry = y0 + ch * (0.38f + r * 0.14f)
                canvas.drawRect(x0 + 10f * sc, ry, x0 + cw - 10f * sc, ry + 5f * sc, p)
            }
            // Занавески Норен (тёмно-красные/индиго) с японскими иероглифами
            val norenW = (cw - 24f * sc) / 4f
            for (n in 0 until 4) {
                val nx = x0 + 12f * sc + n * norenW
                p.color = Color.rgb(148, 28, 30)
                canvas.drawRect(nx + 3f * sc, y0 + ch * 0.10f, nx + norenW - 3f * sc, y0 + ch * 0.36f, p)
                pTxt.color = Color.rgb(246, 238, 218); pTxt.textSize = 30f * sc
                val chs = arrayOf("ら", "ー", "め", "ん")
                canvas.drawText(chs[n], nx + norenW * 0.5f, y0 + ch * 0.27f, pTxt)
            }
        }

        // Слот 4: Гофрированные металлические рольставни гаража (нижний ряд, колонка 0)
        run {
            val x0 = 0f; val y0 = ch
            p.color = Color.rgb(74, 80, 88)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch, p)
            for (slat in 0 until 24) {
                val sy = y0 + slat * (ch / 24f)
                val shade = (68 + (slat % 2) * 14 - slat).coerceIn(32, 102)
                p.color = Color.rgb(shade, shade + 4, shade + 10)
                canvas.drawRect(x0 + 6f * sc, sy + 2f * sc, x0 + cw - 6f * sc, sy + (ch / 24f) - 2f * sc, p)
                p.color = Color.rgb(28, 30, 36)
                canvas.drawRect(x0 + 6f * sc, sy, x0 + cw - 6f * sc, sy + 2.2f * sc, p)
            }
            // Жёлто-чёрная полоса безопасности внизу рольставни
            p.color = Color.rgb(190, 148, 34)
            canvas.drawRect(x0 + 8f * sc, y0 + ch - 26f * sc, x0 + cw - 8f * sc, y0 + ch - 8f * sc, p)
        }

        // Слот 5: Панель японского светофора (3 линзы: красная, жёлтая, сине-зелёная)
        run {
            val x0 = cw; val y0 = ch
            p.color = Color.rgb(24, 28, 34)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch, p)
            val cols = intArrayOf(Color.rgb(235, 42, 34), Color.rgb(120, 92, 24), Color.rgb(26, 224, 152))
            for (k in 0 until 3) {
                val cy = y0 + ch * (0.20f + k * 0.30f)
                val cx = x0 + cw * 0.5f
                p.color = Color.rgb(12, 14, 18)
                canvas.drawCircle(cx, cy, 56f * sc, p)
                p.color = cols[k]
                canvas.drawCircle(cx, cy, 46f * sc, p)
                p.color = Color.argb(110, 255, 255, 255)
                canvas.drawCircle(cx - 12f * sc, cy - 12f * sc, 14f * sc, p)
            }
        }

        // Слот 6: Японские дорожные знаки (止まれ STOP + синий P 24H)
        run {
            val x0 = 2f * cw; val y0 = ch
            p.color = Color.rgb(28, 32, 38)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch, p)
            // Красный японский знак 止まれ
            p.color = Color.rgb(206, 36, 36)
            canvas.drawRoundRect(RectF(x0 + 24f * sc, y0 + 24f * sc, x0 + cw - 24f * sc, y0 + ch * 0.48f), 16f * sc, 16f * sc, p)
            pTxt.color = Color.WHITE; pTxt.textSize = 42f * sc
            canvas.drawText("止まれ", x0 + cw * 0.5f, y0 + ch * 0.28f, pTxt)
            pTxt.textSize = 24f * sc
            canvas.drawText("STOP", x0 + cw * 0.5f, y0 + ch * 0.40f, pTxt)
            // Синий знак парковки P 24H
            p.color = Color.rgb(22, 82, 178)
            canvas.drawRoundRect(RectF(x0 + 24f * sc, y0 + ch * 0.54f, x0 + cw - 24f * sc, y0 + ch - 24f * sc), 16f * sc, 16f * sc, p)
            pTxt.color = Color.WHITE; pTxt.textSize = 72f * sc
            canvas.drawText("P", x0 + cw * 0.5f, y0 + ch * 0.80f, pTxt)
            pTxt.textSize = 24f * sc
            canvas.drawText("24H COIN", x0 + cw * 0.5f, y0 + ch * 0.91f, pTxt)
        }

        // Слот 7: Японское ночное кафе / кофейня Kissaten & Bakery
        run {
            val x0 = 3f * cw; val y0 = ch
            p.color = Color.rgb(58, 42, 34)
            canvas.drawRect(x0, y0, x0 + cw, y0 + ch, p)
            p.color = Color.rgb(34, 24, 18)
            canvas.drawRect(x0 + 8f * sc, y0 + 10f * sc, x0 + cw - 8f * sc, y0 + ch * 0.22f, p)
            pTxt.color = Color.rgb(246, 214, 146); pTxt.textSize = 30f * sc
            canvas.drawText("珈琲  CAFE", x0 + cw * 0.5f, y0 + ch * 0.14f, pTxt)
            pTxt.color = Color.rgb(214, 174, 108); pTxt.textSize = 18f * sc
            canvas.drawText("COFFEE & BAKERY", x0 + cw * 0.5f, y0 + ch * 0.20f, pTxt)
            val wx0 = x0 + 12f * sc; val wx1 = x0 + cw - 12f * sc
            val wy0 = y0 + ch * 0.24f; val wy1 = y0 + ch * 0.80f
            p.shader = LinearGradient(
                wx0, wy0, wx0, wy1,
                Color.rgb(252, 212, 136), Color.rgb(168, 104, 48), Shader.TileMode.CLAMP
            )
            canvas.drawRect(wx0, wy0, wx1, wy1, p)
            p.shader = null
            for (k in 0 until 3) {
                val lx = wx0 + (wx1 - wx0) * (0.20f + k * 0.30f)
                p.color = Color.rgb(42, 28, 20)
                canvas.drawRect(lx - 2f * sc, wy0, lx + 2f * sc, wy0 + 38f * sc, p)
                p.color = Color.rgb(255, 244, 204)
                canvas.drawCircle(lx, wy0 + 48f * sc, 15f * sc, p)
            }
            p.color = Color.rgb(74, 46, 28)
            canvas.drawRect(wx0, wy1 - 58f * sc, wx1, wy1, p)
            p.color = Color.rgb(44, 28, 20)
            for (m in 1..2) {
                val mx = wx0 + (wx1 - wx0) * (m / 3f)
                canvas.drawRect(mx - 4f * sc, wy0, mx + 4f * sc, y0 + ch, p)
            }
            canvas.drawRect(wx0, wy1 - 6f * sc, wx1, wy1 + 6f * sc, p)
            p.color = Color.rgb(48, 34, 26)
            canvas.drawRect(wx0, wy1 + 6f * sc, wx1, y0 + ch - 8f * sc, p)
        }
        return bmp
    }

    /** Текстура тёмной ночной листвы японских уличных деревьев (вдохновлено референсами). */
    private fun buildFoliageTexture(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val rnd = Random(773)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 8, 8, 701)
                val n2 = tileableNoise(u, v, 24, 24, 719)
                val leaf = (n1 * 0.55f + n2 * 0.45f + (rnd.nextFloat() - 0.5f) * 0.14f).coerceIn(0f, 1f)
                val r = ((0.06f + leaf * 0.12f) * 255f).toInt().coerceIn(0, 255)
                val g = ((0.11f + leaf * 0.22f) * 255f).toInt().coerceIn(0, 255)
                val b = ((0.07f + leaf * 0.13f) * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /** Бесшовный клеточный (Worley F2-F1) шум для острых сколов и граней натуральной горной породы. */
    private fun tileableWorleyEdge(u: Float, v: Float, periodX: Int, periodY: Int, seed: Int): Float {
        val x = u * periodX
        val y = v * periodY
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        var d1 = 9f
        var d2 = 9f
        for (oy in -1..1) {
            for (ox in -1..1) {
                val cx = ix + ox
                val cy = iy + oy
                val wx = ((cx % periodX) + periodX) % periodX
                val wy = ((cy % periodY) + periodY) % periodY
                val px = cx + 0.14f + 0.72f * hash2(wx, wy, seed)
                val py = cy + 0.14f + 0.72f * hash2(wx, wy, seed + 53)
                val dx = x - px
                val dy = y - py
                val d = dx * dx + dy * dy
                if (d < d1) {
                    d2 = d1
                    d1 = d
                } else if (d < d2) {
                    d2 = d
                }
            }
        }
        return (sqrt(d2) - sqrt(d1)).coerceIn(0f, 1f)
    }

    /**
     * Высокодетализированная бесшовная PBR-пара (1024px на HIGH/ULTRA) колотого японского андезита/базальта и мха:
     * - Угловатые грани горных блоков (Worley F2-F1) + слоистые сколы + мелкое зерно гранита
     * - Чёткие узкие щели без размытых чёрных разводов и без швов тайлинга
     * - Контрастная карта нормалей (Sobel 3x3) с чётким микрорельефом в свете фар и фонарей
     */
    private fun buildMountainRockPair(sz: Int): Pair<Bitmap, Bitmap> {
        val height = FloatArray(sz * sz)
        val creviceArr = FloatArray(sz * sz)
        val mossArr = FloatArray(sz * sz)
        val mineralArr = FloatArray(sz * sz)
        val rnd = Random(947)

        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val wu = (u + (tileableNoise(u, v, 5, 5, 907) - 0.5f) * 0.085f + 1f) % 1f
                val wv = (v + (tileableNoise(u, v, 5, 5, 919) - 0.5f) * 0.110f + 1f) % 1f

                // Крупные угловатые каменные блоки + средние сколы (Worley F2-F1 даёт реальные острые рёбра скал!)
                val blockBig = tileableWorleyEdge(wu, wv, 5, 7, 929)
                val blockMid = tileableWorleyEdge(wu, wv, 11, 13, 941)
                val strata = tileableNoise(wu, wv, 4, 14, 953)
                val detail = tileableNoise(u, v, 24, 24, 967)
                val fineGrit = tileableNoise(u, v, 64, 64, 977)
                val microGrain = (rnd.nextFloat() - 0.5f) * 0.065f

                // Чёткие узкие трещины между каменными блоками (ширина ~0.075, без тёмных клякс!)
                val seam1 = (1f - (blockBig / 0.095f).coerceIn(0f, 1f))
                val seam2 = (1f - (blockMid / 0.080f).coerceIn(0f, 1f))
                val crevice = max(seam1 * seam1, seam2 * seam2 * 0.72f)

                val facetH = (0.34f * min(1f, blockBig * 1.45f) + 0.22f * min(1f, blockMid * 1.35f) +
                    0.22f * strata + 0.14f * detail + 0.08f * fineGrit + microGrain - crevice * 0.26f)
                    .coerceIn(0.10f, 1.0f)

                val idx = y * sz + x
                height[idx] = facetH
                creviceArr[idx] = crevice
                val mPatch = tileableNoise(u, v, 7, 7, 991) * 0.62f + tileableNoise(u, v, 22, 22, 997) * 0.38f
                mossArr[idx] = ((mPatch - 0.52f) * 2.1f + crevice * 0.55f).coerceIn(0f, 0.68f)
                mineralArr[idx] = tileableNoise(u, v, 10, 10, 1009)
            }
        }

        val albBmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val nrmBmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)

        // 1. Albedo: натуральный колотый японский андезит/гранит + минеральные грани + влажный мох в трещинах
        for (i in 0 until sz * sz) {
            val h = height[i]
            val crv = creviceArr[i]
            val m = mossArr[i]
            val minT = mineralArr[i]
            // Сбалансированный диапазон 0.27..0.72 sRGB — живой контраст рёбер камня без чёрных провалов
            val edgeHi = ((h - 0.55f) * 0.24f).coerceIn(0f, 0.12f)
            val baseVal = (0.28f + h * 0.36f + edgeHi - crv * 0.12f).coerceIn(0.22f, 0.74f)

            val stoneR = baseVal * (0.91f + minT * 0.13f)
            val stoneG = baseVal * (0.92f + minT * 0.07f)
            val stoneB = baseVal * (0.97f - minT * 0.08f)

            val mossR = baseVal * 0.44f
            val mossG = baseVal * 0.72f
            val mossB = baseVal * 0.46f

            val r = ((stoneR + (mossR - stoneR) * m) * 255f).toInt().coerceIn(44, 218)
            val g = ((stoneG + (mossG - stoneG) * m) * 255f).toInt().coerceIn(48, 222)
            val b = ((stoneB + (mossB - stoneB) * m) * 255f).toInt().coerceIn(50, 226)
            pixels[i] = Color.argb(255, r, g, b)
        }
        albBmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)

        // 2. Tangent-Space Normal Map (циклический 3x3 Sobel — чёткие острые сколы и трещины породы)
        val nStr = 3.8f
        for (y in 0 until sz) {
            val ym = (y + sz - 1) % sz
            val yp = (y + 1) % sz
            val rM = ym * sz; val r0 = y * sz; val rP = yp * sz
            for (x in 0 until sz) {
                val xm = (x + sz - 1) % sz
                val xp = (x + 1) % sz
                val gx = ((height[rM + xp] + 2f * height[r0 + xp] + height[rP + xp]) -
                    (height[rM + xm] + 2f * height[r0 + xm] + height[rP + xm])) * (0.25f * nStr)
                val gy = ((height[rP + xm] + 2f * height[rP + x] + height[rP + xp]) -
                    (height[rM + xm] + 2f * height[rM + x] + height[rM + xp])) * (0.25f * nStr)
                var nx = -gx
                var ny = -gy
                var nz = 1.0f
                val invL = 1f / sqrt(nx * nx + ny * ny + nz * nz)
                nx *= invL; ny *= invL; nz *= invL
                val cr = ((nx * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                val cg = ((ny * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                val cb = ((nz * 0.5f + 0.5f) * 255f).toInt().coerceIn(128, 255)
                pixels[r0 + x] = Color.argb(255, cr, cg, cb)
            }
        }
        nrmBmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return Pair(albBmp, nrmBmp)
    }

    /** Потёртая жёлто-чёрная диагональная разметка крутых поворотов (как в видеореференсах!). */
    private fun buildCurveChevronTexture(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(28, 30, 34))
        val sc = sz / 256f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(198, 146, 38)
        p.strokeWidth = 34f * sc
        for (k in -4..6) {
            val y0 = k * 72f * sc
            canvas.drawLine(-20f * sc, y0, sz + 20f * sc, y0 + 120f * sc, p)
        }
        // Тонкий износ краски от колёс
        val rnd = Random(512)
        p.style = Paint.Style.FILL
        p.color = Color.argb(64, 26, 28, 32)
        for (k in 0 until 90) {
            val rx = rnd.nextFloat() * sz; val ry = rnd.nextFloat() * sz
            canvas.drawRect(rx, ry, rx + (6f + rnd.nextFloat() * 14f) * sc, ry + (4f + rnd.nextFloat() * 10f) * sc, p)
        }
        return bmp
    }

    /** Текстура белой японской термопластиковой дорожной краски (зебра, стоп-линия, старт) с лёгким износом от шин. */
    private fun buildRoadMarkingTexture(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val rnd = Random(642)
        for (y in 0 until sz) {
            val v = y.toFloat() / sz
            for (x in 0 until sz) {
                val u = x.toFloat() / sz
                val n1 = tileableNoise(u, v, 8, 8, 601)
                val n2 = tileableNoise(u, v, 28, 28, 619)
                val grit = (rnd.nextFloat() - 0.5f) * 0.08f
                // Лёгкая потёртость по краям и мелкая фактура проступающего асфальта
                val edgeSoft = min(min(u, 1f - u), min(v, 1f - v))
                val edgeWear = if (edgeSoft < 0.06f) (edgeSoft / 0.06f) * 0.14f else 0.14f
                val lum = (0.76f + (n1 - 0.5f) * 0.12f + (n2 - 0.5f) * 0.08f + grit + edgeWear - 0.06f).coerceIn(0.45f, 0.94f)
                val r = (lum * 0.98f * 255f).toInt().coerceIn(0, 255)
                val g = (lum * 0.99f * 255f).toInt().coerceIn(0, 255)
                val b = (lum * 1.00f * 255f).toInt().coerceIn(0, 255)
                pixels[y * sz + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * 2x2 текстурный атлас (512x512) из 4 разных объёмных клубов дыма шин:
     * - Domain-warped 4-октавный fBM в каждой ячейке с собственным сидом (никаких одинаковых штампованных кругов!)
     * - R / G = запечённый 2D-градиент объёмных долей облака (для 3D-освещения от фонарей и стоп-сигналов)
     * - B = внутренняя плотность клуба (мягкие светлые края и более плотное ядро)
     * - A = мягкая рваная прозрачность со строгим обнулением за 12% до края ячейки (0% швов и перетекания на мипмапах)
     */
    private fun buildSmokeSprite(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        val half = sz / 2
        val seeds = intArrayOf(601, 733, 881, 1019)

        for (cellY in 0 until 2) {
            for (cellX in 0 until 2) {
                val cellIdx = cellY * 2 + cellX
                val seed = seeds[cellIdx]
                val ox = cellX * half
                val oy = cellY * half
                val invCell = 1f / (half - 1f)

                // Разная асимметрия долей для каждого из 4 клубов дыма
                val lobeAx = if (cellIdx % 2 == 0) -0.18f else 0.16f
                val lobeAy = if (cellIdx < 2) -0.14f else 0.12f
                val lobeBx = -lobeAx * 0.85f
                val lobeBy = -lobeAy * 0.70f

                for (ly in 0 until half) {
                    val v = ly * invCell
                    val dy = v * 2f - 1f
                    for (lx in 0 until half) {
                        val u = lx * invCell
                        val dx = u * 2f - 1f
                        val r = sqrt(dx * dx + dy * dy)
                        val dst = (oy + ly) * sz + (ox + lx)
                        if (r >= 0.88f) {
                            pixels[dst] = 0
                            continue
                        }

                        // Domain warping создаёт живые завихрения и рваные языки дыма
                        val wx = tileableNoise(u, v, 3, 3, seed + 17) - 0.5f
                        val wy = tileableNoise(u, v, 3, 3, seed + 43) - 0.5f
                        val wu = (u + wx * 0.22f + 1f) % 1f
                        val wv = (v + wy * 0.22f + 1f) % 1f

                        val n1 = tileableNoise(wu, wv, 4, 4, seed)
                        val n2 = tileableNoise(wu, wv, 8, 8, seed + 71)
                        val n3 = tileableNoise(wu, wv, 16, 16, seed + 131)
                        val n4 = tileableNoise(u, v, 28, 28, seed + 211)
                        val fbm = n1 * 0.44f + n2 * 0.28f + n3 * 0.18f + n4 * 0.10f

                        // Двухдольный силуэт облака + мягкое радиальное затухание строго до границы ячейки
                        val rA = sqrt((dx - lobeAx) * (dx - lobeAx) + (dy - lobeAy) * (dy - lobeAy))
                        val rB = sqrt((dx - lobeBx) * (dx - lobeBx) + (dy - lobeBy) * (dy - lobeBy))
                        val lobeShape = max(
                            (1f - rA / 0.74f).coerceIn(0f, 1f),
                            (1f - rB / 0.68f).coerceIn(0f, 1f) * 0.90f
                        )
                        val outerFade = (1f - (r / 0.87f)).coerceIn(0f, 1f)
                        val smoothOuter = outerFade * outerFade * (3f - 2f * outerFade)

                        val rawDensity = (smoothOuter * (0.34f + 0.66f * lobeShape) * (0.48f + 0.96f * fbm) - 0.05f).coerceIn(0f, 1f)
                        val alpha = (rawDensity * rawDensity * (3f - 2f * rawDensity) * 0.94f).coerceIn(0f, 1f)
                        if (alpha < 0.004f) {
                            pixels[dst] = 0
                            continue
                        }

                        // Объёмные псевдонормали долей для направленного света фонарей и красного отсвета стопов
                        val nxLobe = ((dx * 0.62f + (n2 - 0.5f) * 0.55f + (n3 - 0.5f) * 0.25f) * 0.5f + 0.5f).coerceIn(0f, 1f)
                        val nyLobe = ((-dy * 0.62f + (n1 - 0.5f) * 0.50f + (n3 - 0.5f) * 0.25f) * 0.5f + 0.5f).coerceIn(0f, 1f)
                        val coreDepth = (0.52f + 0.48f * fbm * (0.75f + 0.25f * (1f - dy * 0.5f))).coerceIn(0.35f, 1f)

                        pixels[dst] = Color.argb(
                            (alpha * 255f).toInt().coerceIn(0, 255),
                            (nxLobe * 255f).toInt().coerceIn(0, 255),
                            (nyLobe * 255f).toInt().coerceIn(0, 255),
                            (coreDepth * 255f).toInt().coerceIn(0, 255)
                        )
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * Многослойная мягкая контактная тень под автомобилем (AO днища + пятна контакта 4 шин + широкая полутень):
     * - Учитывает сужение силуэта к переднему и заднему бамперам
     * - Плавное гауссово затухание к краям квада (без видимых прямоугольных границ на мокром асфальте)
     * - Глубокие контактные пятна под каждым колесом для ощущения реального веса автомобиля
     */
    private fun buildCarShadowTexture(sz: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val pixels = obtainScratch(sz * sz)
        // Координаты в пространстве расширенного квада (hw=1.48м, hl=2.95м)
        val wx = 0.555f
        val wzF = 0.450f
        val wzR = -0.455f

        for (y in 0 until sz) {
            val ny = (y / (sz - 1f)) * 2f - 1f
            // Лёгкое сужение силуэта кузова на свесах бамперов (перед/зад)
            val bumperTaper = 1f - 0.12f * ((abs(ny) - 0.42f) / 0.36f).coerceIn(0f, 1f)
            for (x in 0 until sz) {
                val nx = (x / (sz - 1f)) * 2f - 1f
                val ax = abs(nx)
                val ay = abs(ny)

                // 1. Широкая мягкая полутень рассеянного ночного неба (плавное гауссово затухание к краям квада)
                val dxPen = max(0f, ax - 0.44f * bumperTaper) / 0.52f
                val dyPen = max(0f, ay - 0.56f) / 0.42f
                val dPen2 = dxPen * dxPen + dyPen * dyPen
                val edgeFade = (1f - max(0f, (max(ax, ay) - 0.82f) / 0.18f)).coerceIn(0f, 1f)
                val edgeSmooth = edgeFade * edgeFade * (3f - 2f * edgeFade)
                val penumbra = exp(-dPen2 * 2.85f) * 0.48f * edgeSmooth

                // 2. Плотная центральная тень под днищем, порогами и диффузором
                val dxCore = max(0f, ax - 0.41f * bumperTaper) / 0.22f
                val dyCore = max(0f, ay - 0.55f) / 0.19f
                val dCore = sqrt(dxCore * dxCore + dyCore * dyCore)
                val coreS = (1f - dCore).coerceIn(0f, 1f)
                val underbodyCore = coreS * coreS * (3f - 2f * coreS) * 0.66f

                // 3. Глубокие контактные тени прямо под пятнами 4 шин
                var tireContact = 0f
                for (sx in floatArrayOf(-wx, wx)) {
                    for (szp in floatArrayOf(wzF, wzR)) {
                        val tdx = max(0f, abs(nx - sx) - 0.042f) / 0.110f
                        val tdy = max(0f, abs(ny - szp) - 0.052f) / 0.110f
                        val td2 = tdx * tdx + tdy * tdy
                        val tc = exp(-td2 * 3.4f) * 0.78f
                        tireContact = max(tireContact, tc)
                    }
                }

                // 4. Комбинируем слои с естественным мягким насыщением
                val combined = 1f - (1f - penumbra) * (1f - underbodyCore) * (1f - tireContact)
                val alpha = combined.coerceIn(0f, 0.95f)
                pixels[y * sz + x] = Color.argb((alpha * 255f).toInt(), 0, 0, 0)
            }
        }
        bmp.setPixels(pixels, 0, sz, 0, 0, sz, sz)
        return bmp
    }

    /**
     * Линейно-HDR (диапазон 4.0x) предфильтрованная GGX-кубмапа ночного Токио / Shutoku (mip 0..1x1):
     * - Mip 0: чёткое зеркальное окружение для верхнего слоя лака Clearcoat и стёкол
     * - Mip 1..usableMaxMip: настоящая сферическая GGX-свёртка (UE4 split-sum) в линейном HDR через границы всех 6 граней!
     *   Даёт идеально плавные широкие отражения на металлической базе кузова без швов, ступенек и затемнения sRGB-бокс-фильтра.
     * - Выравнена вдоль коридора трассы (±Z), в шейдере поворачивается по реальному касательному вектору дороги.
     */
    private fun sampleLinearCube(
        faces: Array<FloatArray>,
        sz: Int,
        dx: Float,
        dy: Float,
        dz: Float,
        outRgb: FloatArray
    ) {
        val ax = abs(dx)
        val ay = abs(dy)
        val az = abs(dz)
        val face: Int
        val u: Float
        val v: Float
        if (ax >= ay && ax >= az) {
            val inv = 1f / max(ax, 1e-6f)
            if (dx >= 0f) { face = 0; u = -dz * inv; v = -dy * inv }
            else          { face = 1; u =  dz * inv; v = -dy * inv }
        } else if (ay >= ax && ay >= az) {
            val inv = 1f / max(ay, 1e-6f)
            if (dy >= 0f) { face = 2; u =  dx * inv; v =  dz * inv }
            else          { face = 3; u =  dx * inv; v = -dz * inv }
        } else {
            val inv = 1f / max(az, 1e-6f)
            if (dz >= 0f) { face = 4; u =  dx * inv; v = -dy * inv }
            else          { face = 5; u = -dx * inv; v = -dy * inv }
        }
        val fx = (u * 0.5f + 0.5f) * sz - 0.5f
        val fy = (v * 0.5f + 0.5f) * sz - 0.5f
        val x0 = floor(fx).toInt().coerceIn(0, sz - 1)
        val y0 = floor(fy).toInt().coerceIn(0, sz - 1)
        val x1 = min(sz - 1, x0 + 1)
        val y1 = min(sz - 1, y0 + 1)
        val tx = (fx - x0).coerceIn(0f, 1f)
        val ty = (fy - y0).coerceIn(0f, 1f)
        val arr = faces[face]
        val i00 = (y0 * sz + x0) * 3
        val i10 = (y0 * sz + x1) * 3
        val i01 = (y1 * sz + x0) * 3
        val i11 = (y1 * sz + x1) * 3
        val w00 = (1f - tx) * (1f - ty)
        val w10 = tx * (1f - ty)
        val w01 = (1f - tx) * ty
        val w11 = tx * ty
        outRgb[0] = arr[i00] * w00 + arr[i10] * w10 + arr[i01] * w01 + arr[i11] * w11
        outRgb[1] = arr[i00 + 1] * w00 + arr[i10 + 1] * w10 + arr[i01 + 1] * w01 + arr[i11 + 1] * w11
        outRgb[2] = arr[i00 + 2] * w00 + arr[i10 + 2] * w10 + arr[i01 + 2] * w01 + arr[i11 + 2] * w11
    }

    private fun faceUvToDir(face: Int, u: Float, v: Float, outDir: FloatArray) {
        val dx: Float; val dy: Float; val dz: Float
        when (face) {
            0 -> { dx =  1f; dy = -v; dz = -u }
            1 -> { dx = -1f; dy = -v; dz =  u }
            2 -> { dx =  u;  dy =  1f; dz =  v }
            3 -> { dx =  u;  dy = -1f; dz = -v }
            4 -> { dx =  u;  dy = -v; dz =  1f }
            else -> { dx = -u; dy = -v; dz = -1f }
        }
        val inv = 1f / sqrt(dx * dx + dy * dy + dz * dz)
        outDir[0] = dx * inv
        outDir[1] = dy * inv
        outDir[2] = dz * inv
    }

    private fun encodeHdrFacesToBitmaps(faces: Array<FloatArray>, sz: Int, hdrRange: Float): Array<Bitmap> {
        val invHdr = 1f / hdrRange
        val invGamma = 1.0 / 2.2
        val bitmaps = Array(6) { Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888) }
        val pixels = obtainScratch(sz * sz)
        for (face in 0 until 6) {
            val src = faces[face]
            var p = 0
            for (i in 0 until sz * sz) {
                val r = src[p]; val g = src[p + 1]; val b = src[p + 2]
                p += 3
                val cr = ((r * invHdr).coerceIn(0f, 1f).toDouble().pow(invGamma) * 255.0).toInt().coerceIn(0, 255)
                val cg = ((g * invHdr).coerceIn(0f, 1f).toDouble().pow(invGamma) * 255.0).toInt().coerceIn(0, 255)
                val cb = ((b * invHdr).coerceIn(0f, 1f).toDouble().pow(invGamma) * 255.0).toInt().coerceIn(0, 255)
                pixels[i] = Color.argb(255, cr, cg, cb)
            }
            bitmaps[face].setPixels(pixels, 0, sz, 0, 0, sz, sz)
        }
        return bitmaps
    }

    private fun buildTokyoNightEnvCubemapMipChain(baseSz: Int): Pair<List<Array<Bitmap>>, Float> {
        val hdrRange = 4.0f
        val baseFaces = Array(6) { FloatArray(baseSz * baseSz * 3) }
        val dirBuf = FloatArray(3)

        // Профиль ночного горизонта Токио: контрастные тёмные башни по сторонам трассы и открытый просвет вдоль ±Z
        val bldCount = 96
        val bldHeight = FloatArray(bldCount)
        val bldWarm = FloatArray(bldCount)
        val bldAccent = FloatArray(bldCount)
        for (i in 0 until bldCount) {
            val h1 = hash2(i, 11, 701)
            val h2 = hash2(i, 23, 709)
            val ang = (i.toFloat() / bldCount) * 6.2831853f
            val roadCorridor = abs(sin(ang))
            bldHeight[i] = 0.042f + (0.055f + 0.22f * h1 * h1) * (0.34f + 0.66f * roadCorridor)
            bldWarm[i] = h2
            bldAccent[i] = hash2(i, 37, 719)
        }

        // 1. Генерируем Mip 0 (зеркально-чистый линейный HDR для верхнего слоя лака Clearcoat и стёкол)
        for (face in 0 until 6) {
            val dst = baseFaces[face]
            var p = 0
            for (py in 0 until baseSz) {
                val v = (py + 0.5f) / baseSz * 2f - 1f
                for (px in 0 until baseSz) {
                    val u = (px + 0.5f) / baseSz * 2f - 1f
                    faceUvToDir(face, u, v, dirBuf)
                    val nx = dirBuf[0]; val ny = dirBuf[1]; val nz = dirBuf[2]

                    val az = atan2(nx.toDouble(), nz.toDouble()).toFloat()
                    val azNorm = (az / 6.2831853f + 1f) % 1f
                    val bIdx = (azNorm * bldCount).toInt().coerceIn(0, bldCount - 1)
                    val bLocalU = (azNorm * bldCount) - bIdx

                    var r: Float
                    var g: Float
                    var b: Float

                    if (ny >= 0f) {
                        // Ночное небо Токио: глубокий тёмно-синий зенит + мягкое городское зарево над горизонтом
                        val skyT = ny.toDouble().pow(0.42).toFloat()
                        r = 0.042f + (0.0040f - 0.042f) * skyT
                        g = 0.054f + (0.0068f - 0.054f) * skyT
                        b = 0.088f + (0.0165f - 0.088f) * skyT

                        val horGlow = exp(-ny * 8.2f)
                        r += 0.068f * horGlow
                        g += 0.064f * horGlow
                        b += 0.082f * horGlow

                        // Силуэты небоскрёбов и мягкие полосы окон (создают читаемый архитектурный контраст в отражениях дверей и крыльев!)
                        val bh = bldHeight[bIdx]
                        if (ny < bh) {
                            val hFrac = ny / max(bh, 0.01f)
                            r = 0.009f + 0.012f * hFrac
                            g = 0.012f + 0.015f * hFrac
                            b = 0.022f + 0.024f * hFrac

                            val colF = bLocalU * 4f
                            val rowF = ny * 42f
                            val cIdx = floor(colF).toInt()
                            val rIdx = floor(rowF).toInt()
                            val cf = colF - cIdx
                            val rf = rowF - rIdx
                            val winMaskX = (1f - ((abs(cf - 0.5f) - 0.17f) / 0.23f).coerceIn(0f, 1f))
                            val winMaskY = (1f - ((abs(rf - 0.5f) - 0.15f) / 0.23f).coerceIn(0f, 1f))
                            val winSoft = winMaskX * winMaskY
                            if (winSoft > 0.01f) {
                                val wSeed = hash2(bIdx * 13 + cIdx, rIdx, 733)
                                val flSeed = hash2(bIdx, rIdx, 743)
                                if (wSeed > 0.53f && flSeed > 0.20f) {
                                    val wInt = (0.36f + 0.64f * hash2(bIdx + cIdx * 7, rIdx * 3, 751)) *
                                        (1f - 0.28f * hFrac) * winSoft
                                    val warm = bldWarm[bIdx]
                                    val wr = 0.70f + 0.42f * warm
                                    val wg = 0.84f + 0.08f * warm
                                    val wb = 1.10f - 0.46f * warm
                                    r += wr * wInt * 0.68f
                                    g += wg * wInt * 0.68f
                                    b += wb * wInt * 0.68f
                                }
                            }
                            // Вывески и витрины нижних этажей Токио (натуральный тёплый янтарь, холодный белый/циан, токийский красный)
                            if (ny < 0.070f && bldAccent[bIdx] > 0.68f && bLocalU > 0.14f && bLocalU < 0.86f) {
                                val signKind = hash2(bIdx, 5, 761)
                                val sr: Float; val sg: Float; val sb: Float
                                when {
                                    signKind < 0.36f -> { sr = 1.35f; sg = 0.64f; sb = 0.20f }
                                    signKind < 0.74f -> { sr = 0.38f; sg = 0.88f; sb = 1.28f }
                                    else -> { sr = 1.18f; sg = 0.18f; sb = 0.24f }
                                }
                                val edgeY = (1f - abs(ny - 0.035f) / 0.035f).coerceIn(0f, 1f)
                                val edgeX = (1f - abs(bLocalU - 0.5f) / 0.36f).coerceIn(0f, 1f)
                                val signMask = edgeY * edgeY * edgeX
                                r += sr * signMask * 0.82f
                                g += sg * signMask * 0.82f
                                b += sb * signMask * 0.82f
                            }
                        }

                        // Две плавные продольные линии освещения эстакады Shutoku (ориентированы вдоль дороги ±Z):
                        // формируют широкие, текучие блики вдоль капота, стоек крыши, крыльев и плеч дверей!
                        val sideBand = exp(-((abs(nx) - 0.44f) / 0.18f).let { it * it })
                        val elevBand = exp(-((ny - 0.46f) / 0.20f).let { it * it })
                        val zWave = 0.58f + 0.42f * cos(nz * 4.2f)
                        val highwayRibbon = sideBand * elevBand * zWave
                        r += 1.65f * highwayRibbon
                        g += 1.38f * highwayRibbon
                        b += 1.12f * highwayRibbon

                        // Широкий мягкий свод городского ночного света над крышей (без жёстких полос)
                        val overheadSoft = exp(-((ny - 0.72f) / 0.24f).let { it * it }) *
                            exp(-((nx) / 0.38f).let { it * it }) *
                            (0.68f + 0.32f * cos(nz * 3.2f))
                        r += 0.44f * overheadSoft
                        g += 0.52f * overheadSoft
                        b += 0.68f * overheadSoft
                    } else {
                        // Нижняя полусфера: глубокий тёмный мокрый асфальт (создаёт фирменный тёмный перелом на дверях и порогах!)
                        val downT = (-ny).coerceIn(0f, 1f)
                        val horizSoft = exp(-downT * 9.0f)
                        r = 0.005f + 0.022f * horizSoft
                        g = 0.006f + 0.026f * horizSoft
                        b = 0.009f + 0.042f * horizSoft

                        // Мягкий отблеск мокрой дороги снизу на нижние кромки порогов и дверей
                        val wetSide = exp(-((abs(nx) - 0.45f) / 0.22f).let { it * it })
                        val wetElev = exp(-((downT - 0.24f) / 0.22f).let { it * it })
                        val wetZ = 0.55f + 0.45f * cos(nz * 5.0f)
                        val roadRefl = wetSide * wetElev * wetZ * 0.22f
                        r += 0.96f * roadRefl
                        g += 0.80f * roadRefl
                        b += 0.66f * roadRefl
                    }

                    dst[p++] = r
                    dst[p++] = g
                    dst[p++] = b
                }
            }
        }

        return convolveEnvCubemapMipChain(baseFaces, baseSz, hdrRange)
    }

    /**
     * Кубическая HDR-карта отражений для горного перевала HAKONE TOUGE PASS:
     * тёплое золотисто-оранжевое зарево у горизонта, холодный сине-серый сумеречный туман,
     * тёмные силуэты кедровых лесов и мягкие янтарные блики горных фонарей на кузове авто.
     */
    private fun buildTougeMountainEnvCubemapMipChain(baseSz: Int): Pair<List<Array<Bitmap>>, Float> {
        val hdrRange = 4.0f
        val baseFaces = Array(6) { FloatArray(baseSz * baseSz * 3) }
        val dirBuf = FloatArray(3)
        val sunDirX = -0.58f
        val sunDirZ = 0.81f

        for (face in 0 until 6) {
            val dst = baseFaces[face]
            var p = 0
            for (py in 0 until baseSz) {
                val v = (py + 0.5f) / baseSz * 2f - 1f
                for (px in 0 until baseSz) {
                    val u = (px + 0.5f) / baseSz * 2f - 1f
                    faceUvToDir(face, u, v, dirBuf)
                    val nx = dirBuf[0]; val ny = dirBuf[1]; val nz = dirBuf[2]

                    var r: Float
                    var g: Float
                    var b: Float

                    if (ny >= 0f) {
                        // Холодное сумеречное небо перевала (без звёзд) + тёплое закатное золото у горизонта
                        val skyT = ny.toDouble().pow(0.45).toFloat()
                        r = 0.055f + (0.008f - 0.055f) * skyT
                        g = 0.115f + (0.020f - 0.115f) * skyT
                        b = 0.175f + (0.042f - 0.175f) * skyT

                        val sunAlign = ((nx * sunDirX + nz * sunDirZ) * 0.5f + 0.5f).coerceIn(0f, 1f)
                        val warmBand = exp(-ny * 7.2f) * (0.28f + 0.72f * sunAlign * sunAlign)
                        r += 0.56f * warmBand
                        g += 0.25f * warmBand
                        b += 0.07f * warmBand

                        // Силуэты горных хребтов и верхушек кедров по бокам от дороги
                        val az = atan2(nx.toDouble(), nz.toDouble()).toFloat()
                        val ridgeH = 0.07f + 0.12f * (0.5f + 0.35f * sin(az * 4f + 0.8f) + 0.15f * cos(az * 11f)) * (0.35f + 0.65f * abs(nx))
                        if (ny < ridgeH) {
                            val mistT = (ny / max(ridgeH, 0.01f)).coerceIn(0f, 1f)
                            r = 0.012f + 0.025f * mistT
                            g = 0.026f + 0.048f * mistT
                            b = 0.042f + 0.068f * mistT
                        }

                        // Тёплые янтарные блики горных дорожных фонарей вдоль полотна (формируют живые блики на лаке!)
                        val sideBand = exp(-((abs(nx) - 0.42f) / 0.20f).let { it * it })
                        val elevBand = exp(-((ny - 0.36f) / 0.20f).let { it * it })
                        val zWave = 0.35f + 0.65f * max(0f, cos(nz * 5.0f))
                        val lampRibbon = sideBand * elevBand * zWave
                        r += 1.45f * lampRibbon
                        g += 0.82f * lampRibbon
                        b += 0.30f * lampRibbon
                    } else {
                        // Тёмный мокрый горный асфальт и сине-серый туман у обочины
                        val downT = (-ny).coerceIn(0f, 1f)
                        val horizMist = exp(-downT * 7.5f)
                        r = 0.006f + 0.032f * horizMist
                        g = 0.011f + 0.056f * horizMist
                        b = 0.018f + 0.082f * horizMist

                        val wetSide = exp(-((abs(nx) - 0.42f) / 0.24f).let { it * it })
                        val wetElev = exp(-((downT - 0.22f) / 0.22f).let { it * it })
                        val roadAmber = wetSide * wetElev * (0.45f + 0.55f * cos(nz * 4.5f)) * 0.22f
                        r += 1.05f * roadAmber
                        g += 0.58f * roadAmber
                        b += 0.22f * roadAmber
                    }

                    dst[p++] = r
                    dst[p++] = g
                    dst[p++] = b
                }
            }
        }
        return convolveEnvCubemapMipChain(baseFaces, baseSz, hdrRange)
    }

    private fun convolveEnvCubemapMipChain(
        baseFaces: Array<FloatArray>,
        baseSz: Int,
        hdrRange: Float
    ): Pair<List<Array<Bitmap>>, Float> {
        val dirBuf = FloatArray(3)
        // Считаем число mip-уровней до 1x1 (полная mip-цепочка OpenGL ES 3.0)
        val mipSizes = ArrayList<Int>(9)
        var s = baseSz
        while (s >= 1) {
            mipSizes.add(s)
            if (s == 1) break
            s /= 2
        }
        val maxLevel = mipSizes.size - 1
        // Последние 2 уровня (2x2 и 1x1) служат для полноты цепочки; рабочая шкала roughness [0..1] ложится на 0..usableMaxMip (до 4x4)
        val usableMaxMip = max(1, maxLevel - 2)

        val resultBitmaps = ArrayList<Array<Bitmap>>(mipSizes.size)
        resultBitmaps.add(encodeHdrFacesToBitmaps(baseFaces, baseSz, hdrRange))

        // 2. Сферическая GGX-свёртка (UE4 split-sum) в линейном HDR для каждого следующего mip-уровня
        // Для 256 -> 128 сначала делаем 64x64 линейный рабочий буфер для быстрой свёртки высоких уровней
        var prevFaces = baseFaces
        var prevSz = baseSz
        val sampleRgb = FloatArray(3)

        for (lv in 1..maxLevel) {
            val curSz = mipSizes[lv]
            val curFaces = Array(6) { FloatArray(curSz * curSz * 3) }
            val levelRough = (lv.toFloat() / usableMaxMip.toFloat()).coerceIn(0.08f, 0.96f)

            // Для очень крупного mip 1 (128x128 на ULTRA) используем лёгкий 5-точечный сферический GGX-фильтр,
            // для 64..4 — полноценную важностную GGX-выборку (12..24 лучей) по сфере с весом dot(N, L)
            val tapCount = when {
                curSz >= 128 -> 6
                curSz >= 64 -> 12
                curSz >= 32 -> 16
                curSz >= 4 -> 24
                else -> 12
            }
            val a = max(0.025f, levelRough * levelRough)
            val a2 = a * a
            val hX = FloatArray(tapCount)
            val hY = FloatArray(tapCount)
            val hZ = FloatArray(tapCount)
            for (k in 0 until tapCount) {
                val u1 = (k + 0.5f) / tapCount
                val u2 = (k * 0.61803399f) % 1f
                val phi = 6.2831853f * u2
                val cosT = sqrt(((1f - u1) / (1f + (a2 - 1f) * u1)).coerceIn(0f, 1f))
                val sinT = sqrt(max(0f, 1f - cosT * cosT))
                hX[k] = sinT * cos(phi)
                hY[k] = sinT * sin(phi)
                hZ[k] = cosT
            }

            // Источник для свёртки: для mip 1..usableMaxMip берём prevFaces (прогрессивная фильтрация гасит алиасинг окон!)
            val srcFaces = prevFaces
            val srcSz = prevSz

            for (face in 0 until 6) {
                val dst = curFaces[face]
                var p = 0
                for (py in 0 until curSz) {
                    val v = (py + 0.5f) / curSz * 2f - 1f
                    for (px in 0 until curSz) {
                        val u = (px + 0.5f) / curSz * 2f - 1f
                        faceUvToDir(face, u, v, dirBuf)
                        val nx = dirBuf[0]; val ny = dirBuf[1]; val nz = dirBuf[2]

                        // Локальный ортонормированный базис (T, B, N) вокруг направления N
                        val upX: Float; val upY: Float; val upZ: Float
                        if (abs(ny) < 0.99f) { upX = 0f; upY = 1f; upZ = 0f }
                        else                 { upX = 1f; upY = 0f; upZ = 0f }
                        var tx = upY * nz - upZ * ny
                        var ty = upZ * nx - upX * nz
                        var tz = upX * ny - upY * nx
                        val tInv = 1f / max(1e-6f, sqrt(tx * tx + ty * ty + tz * tz))
                        tx *= tInv; ty *= tInv; tz *= tInv
                        val bx = ny * tz - nz * ty
                        val by = nz * tx - nx * tz
                        val bz = nx * ty - ny * tx

                        var accR = 0f; var accG = 0f; var accB = 0f; var accW = 0f
                        for (k in 0 until tapCount) {
                            val hx = tx * hX[k] + bx * hY[k] + nx * hZ[k]
                            val hy = ty * hX[k] + by * hY[k] + ny * hZ[k]
                            val hz = tz * hX[k] + bz * hY[k] + nz * hZ[k]
                            val ndh = nx * hx + ny * hy + nz * hz
                            // L = reflect(-N, H) = 2 * dot(N, H) * H - N
                            val lx = 2f * ndh * hx - nx
                            val ly = 2f * ndh * hy - ny
                            val lz = 2f * ndh * hz - nz
                            val ndl = nx * lx + ny * ly + nz * lz
                            if (ndl > 0.001f) {
                                sampleLinearCube(srcFaces, srcSz, lx, ly, lz, sampleRgb)
                                accR += sampleRgb[0] * ndl
                                accG += sampleRgb[1] * ndl
                                accB += sampleRgb[2] * ndl
                                accW += ndl
                            }
                        }
                        if (accW > 1e-5f) {
                            val invW = 1f / accW
                            dst[p++] = accR * invW
                            dst[p++] = accG * invW
                            dst[p++] = accB * invW
                        } else {
                            sampleLinearCube(srcFaces, srcSz, nx, ny, nz, sampleRgb)
                            dst[p++] = sampleRgb[0]
                            dst[p++] = sampleRgb[1]
                            dst[p++] = sampleRgb[2]
                        }
                    }
                }
            }

            resultBitmaps.add(encodeHdrFacesToBitmaps(curFaces, curSz, hdrRange))
            prevFaces = curFaces
            prevSz = curSz
        }

        return Pair(resultBitmaps, usableMaxMip.toFloat())
    }
}

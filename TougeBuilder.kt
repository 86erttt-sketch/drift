package com.example.shutoku

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Построитель японского горного перевала HAKONE TOUGE PASS (v2.26 World Polish):
 * - Дорожное полотно 100% повторяет технологию, UV, разметку и PBR мокрого асфальта первой карты (WorldMaterialType.ROAD)
 * - Реалистичные круглые 3D-знаки ограничения скорости (20-гранный диск с металлической задней стенкой,
 *   тонкой оцинкованной стойкой и точным круглым UV без чёрных прямоугольников!) + единый стиль всех знаков
 * - Непрерывный 7-полосный придорожный рельеф + единая 360°-панорама горных хребтов (до 1780 м) без обрывов и пустот
 * - Единая функция рельефа sampleTerrainYAtWorld() для склонов, посадки камней и тысяч GLB-сосен
 * - Каждый валун привязан к земле по всем 8 вершинам своего контура с заглублением 0.9..1.5 м (0% парящих камней!)
 */
object TougeBuilder {
    private const val NUM_CHUNKS = 32
    private const val ROAD_GRID_CELL = 24f

    // 7 поперечных полос придорожного склона от кромки обочины до 94 м (плавно переходят в 360°-массив гор)
    private val TERRAIN_OFFSETS = floatArrayOf(1.05f, 2.80f, 7.2f, 15.5f, 28.5f, 47.0f, 69.0f, 94.0f)

    /** Пространственный индекс сегментов трассы для мгновенной 100%-точной проверки дистанции до дороги. */
    class RoadSpatialGrid(val track: Track) {
        private val cells = HashMap<Long, IntArray>(512)

        init {
            val tmp = HashMap<Long, ArrayList<Int>>(512)
            for (i in 0 until track.n) {
                val gx = floor(track.cx[i] / ROAD_GRID_CELL).toInt()
                val gz = floor(track.cz[i] / ROAD_GRID_CELL).toInt()
                val key = cellKey(gx, gz)
                tmp.getOrPut(key) { ArrayList(6) }.add(i)
            }
            for ((k, list) in tmp) {
                val arr = IntArray(list.size)
                for (m in 0 until list.size) arr[m] = list[m]
                cells[k] = arr
            }
        }

        private fun cellKey(gx: Int, gz: Int): Long = (gx.toLong() shl 32) xor (gz.toLong() and 0xFFFFFFFFL)

        /** Возвращает true, если точка (wx, wz) строго дальше (halfWidth + extraMargin) от КАЖДОГО сегмента трассы. */
        fun isClearOfAllRoadSegments(wx: Float, wz: Float, extraMargin: Float): Boolean {
            val gx = floor(wx / ROAD_GRID_CELL).toInt()
            val gz = floor(wz / ROAD_GRID_CELL).toInt()
            val span = if (extraMargin > 12f) 2 else 1
            for (ox in -span..span) {
                for (oz in -span..span) {
                    val bucket = cells[cellKey(gx + ox, gz + oz)] ?: continue
                    for (k in 0 until bucket.size) {
                        val seg = bucket[k]
                        val dx = wx - track.cx[seg]
                        val dz = wz - track.cz[seg]
                        val minClear = track.halfWidth[seg] + extraMargin
                        if (dx * dx + dz * dz < minClear * minClear) return false
                    }
                }
            }
            return true
        }

        /** Находит ближайший сегмент трассы и квадрат расстояния до осевой линии (для защиты склонов на шпильках). */
        fun nearestOtherSegmentDistSq(wx: Float, wz: Float, ignoreSeg: Int, outInfo: FloatArray): Boolean {
            val gx = floor(wx / ROAD_GRID_CELL).toInt()
            val gz = floor(wz / ROAD_GRID_CELL).toInt()
            var bestD2 = Float.MAX_VALUE
            var bestSeg = -1
            for (ox in -1..1) {
                for (oz in -1..1) {
                    val bucket = cells[cellKey(gx + ox, gz + oz)] ?: continue
                    for (k in 0 until bucket.size) {
                        val seg = bucket[k]
                        val diff = abs(seg - ignoreSeg)
                        val wrapDiff = min(diff, track.n - diff)
                        if (wrapDiff <= 22) continue
                        val dx = wx - track.cx[seg]
                        val dz = wz - track.cz[seg]
                        val d2 = dx * dx + dz * dz
                        if (d2 < bestD2) {
                            bestD2 = d2
                            bestSeg = seg
                        }
                    }
                }
            }
            if (bestSeg < 0) return false
            outInfo[0] = bestSeg.toFloat()
            outInfo[1] = bestD2
            return true
        }
    }

    /** Плавный профиль горного склона для стороны side (+1 = левая, -1 = правая) в сегменте segIdx. */
    fun sideElevationBias(t: Track, segIdx: Int, side: Float): Float {
        val phase = (segIdx.toFloat() / t.n.toFloat()) * (2.0 * PI)
        val primary = sin(phase + 0.65).toFloat() * side
        val canyonBoost = 0.30f + 0.22f * cos(phase * 3.0 - 0.5).toFloat()
        return (primary * 0.84f + canyonBoost).coerceIn(-0.68f, 1.05f)
    }

    /** Многооктавный хребтовый рельеф для 360°-горных массивов Хаконе (без плоских треугольных пиков). */
    private fun ridgedMountainNoise(wx: Float, wz: Float): Float {
        val v1 = 1f - abs(sin(wx * 0.0042f + wz * 0.0031f + 0.5f))
        val v2 = 1f - abs(sin(wx * 0.0079f - wz * 0.0063f + 1.9f))
        val v3 = 1f - abs(cos(wx * 0.0145f + wz * 0.0121f - 0.7f))
        val v4 = 0.5f + 0.5f * sin(wx * 0.0023f - wz * 0.0029f + 2.4f)
        return v1 * v1 * 0.44f + v2 * v2 * 0.30f + v3 * 0.16f + v4 * 0.10f
    }

    /**
     * Единая детерминированная функция высоты придорожного горного склона на расстоянии latFromRoadEdge (>= 1.05м)
     * от кромки асфальта в точке (wx, wz) со стороны side (+1 / -1).
     * Если передан spatialGrid — автоматически пригибает склон при приближении к соседней петле шпильки,
     * чтобы рельеф никогда не перекрывал дорогу на соседнем ярусе серпантина.
     */
    fun sampleTerrainY(
        t: Track,
        segIdx: Int,
        side: Float,
        latFromRoadEdge: Float,
        spatialGrid: RoadSpatialGrid? = null
    ): Float {
        val i = ((segIdx % t.n) + t.n) % t.n
        val baseY = t.cy[i]
        val d = max(0f, latFromRoadEdge - 1.05f)
        if (d <= 0.001f) return baseY + 0.02f

        val bias = sideElevationBias(t, i, side)
        val wx = t.cx[i] + t.lx(i) * side * (t.halfWidth[i] + latFromRoadEdge)
        val wz = t.cz[i] + t.lz(i) * side * (t.halfWidth[i] + latFromRoadEdge)

        val macroNoise = sin(wx * 0.021f + wz * 0.017f) * 0.55f + cos(wx * 0.013f - wz * 0.027f) * 0.45f
        val cragNoise = sin(wx * 0.075f - wz * 0.062f) * 0.55f + cos(wx * 0.115f + wz * 0.088f) * 0.45f
        val ledgeStep = sin(d * 0.30f + macroNoise * 1.3f) * 0.38f

        val vergeBlend = min(1f, d / 2.2f)
        val slopeDelta = if (bias >= 0f) {
            val climbRate = 0.24f + bias * 0.40f
            val baseClimb = d * climbRate + sqrt(d) * (0.42f + bias * 0.85f)
            val relief = (macroNoise * (0.12f * d) + cragNoise * min(2.2f, d * 0.14f) + ledgeStep) * vergeBlend
            baseClimb + relief
        } else {
            // Спуск в туманную долину: мягко переходит в лесистую лощину (без резкого обрыва в бездну!)
            val dropRate = 0.12f + (-bias) * 0.26f
            val baseDrop = -(min(d, 44f) * dropRate + max(0f, d - 44f) * 0.06f)
            val relief = (macroNoise * (0.09f * d) + cragNoise * min(1.6f, d * 0.10f)) * vergeBlend
            baseDrop + relief
        }

        var y = baseY + 0.02f + slopeDelta
        // Защита шпилек: если дальняя кромка склона приближается к другой петле дороги, плавно опускаем её ниже полотна
        if (spatialGrid != null && latFromRoadEdge > 14f) {
            val info = FloatArray(2)
            if (spatialGrid.nearestOtherSegmentDistSq(wx, wz, i, info)) {
                val otherSeg = info[0].toInt()
                val dist = sqrt(info[1])
                val safeDist = t.halfWidth[otherSeg] + 15f
                if (dist < safeDist) {
                    val blend = ((safeDist - dist) / 14f).coerceIn(0f, 1f)
                    val sBlend = blend * blend * (3f - 2f * blend)
                    val capY = t.cy[otherSeg] - 3.5f
                    if (y > capY) {
                        y += (capY - y) * sBlend
                    }
                }
            }
        }
        return y
    }

    /**
     * Вычисляет точную высоту придорожного склона в произвольной точке (wx, wz) возле сегмента hintSeg
     * (используется для точной посадки каждой вершины валунов и каждого ствола GLB-сосны без висения в воздухе!).
     */
    fun sampleTerrainYAtWorld(
        t: Track,
        wx: Float,
        wz: Float,
        hintSeg: Int,
        side: Float,
        spatialGrid: RoadSpatialGrid? = null
    ): Float {
        // Ищем точный ближайший сегмент в локальном окне ±6 вокруг hintSeg
        var bestSeg = ((hintSeg % t.n) + t.n) % t.n
        var bestD2 = Float.MAX_VALUE
        for (off in -6..6) {
            var idx = hintSeg + off
            if (idx < 0) idx += t.n else if (idx >= t.n) idx -= t.n
            val dx = wx - t.cx[idx]
            val dz = wz - t.cz[idx]
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                bestSeg = idx
            }
        }
        val li = t.lx(bestSeg); val lzi = t.lz(bestSeg)
        val signedLat = (wx - t.cx[bestSeg]) * li + (wz - t.cz[bestSeg]) * lzi
        val effSide = if (abs(signedLat) > 1.5f) (if (signedLat >= 0f) 1f else -1f) else side
        val latFromEdge = max(1.05f, abs(signedLat) - t.halfWidth[bestSeg])
        return sampleTerrainY(t, bestSeg, effSide, latFromEdge, spatialGrid)
    }

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        val builders = Array(3) { Array(NUM_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(128)
        val neonLights = ArrayList<WorldPointLight>(16)

        fun lodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            builders[tier][((ch % NUM_CHUNKS) + NUM_CHUNKS) % NUM_CHUNKS][mat.id]

        val spatialGrid = RoadSpatialGrid(t)
        val segsPerChunk = t.n / NUM_CHUNKS
        val rnd = Random(202618)
        val speedSignSet = setOf(18, 148, 265, 420, 560, 725, 858)

        // Предвычисляем точную сетку придорожных склонов (2 стороны x N сегментов x 8 поперечных поясов)
        // БЕЗ случайного расхождения по X/Z с sampleTerrainY — камни и деревья совпадают с землёй до сантиметра!
        val bandCount = TERRAIN_OFFSETS.size
        val terrX = Array(2) { Array(t.n) { FloatArray(bandCount) } }
        val terrY = Array(2) { Array(t.n) { FloatArray(bandCount) } }
        val terrZ = Array(2) { Array(t.n) { FloatArray(bandCount) } }

        for (sIdx in 0..1) {
            val side = if (sIdx == 0) 1f else -1f
            for (i in 0 until t.n) {
                val li = t.lx(i); val lzi = t.lz(i)
                val w0 = t.halfWidth[i]
                for (b in 0 until bandCount) {
                    val lat = TERRAIN_OFFSETS[b]
                    terrX[sIdx][i][b] = t.cx[i] + li * side * (w0 + lat)
                    terrZ[sIdx][i][b] = t.cz[i] + lzi * side * (w0 + lat)
                    terrY[sIdx][i][b] = sampleTerrainY(t, i, side, lat, spatialGrid)
                }
            }
        }

        // === 1. ГЕОМЕТРИЯ ДОРОГИ (ТА ЖЕ СИСТЕМА ROAD + PBR МОКРЫЙ АСФАЛЬТ), ОТБОЙНИКИ, ЗНАКИ, МОСТ, ТОННЕЛЬ, СКАЛЫ ===
        for (i in 0 until t.n) {
            val ch = (i / segsPerChunk).coerceIn(0, NUM_CHUNKS - 1)
            val j = (i + 1) % t.n
            val li = t.lx(i); val lzi = t.lz(i)
            val lj = t.lx(j); val lzj = t.lz(j)
            val w0 = t.halfWidth[i]
            val w1 = t.halfWidth[j]
            val y0 = t.cy[i]
            val y1 = t.cy[j]
            val segLen = max(0.5f, t.cumDist[i + 1] - t.cumDist[i])

            val slope = (y1 - y0) / segLen
            val nLen = sqrt(1f + slope * slope)
            val rnx = -t.tx[i] * slope / nLen
            val rny = 1f / nLen
            val rnz = -t.tz[i] * slope / nLen

            val roadB = lodB(0, ch, WorldMaterialType.ROAD)
            val concB = lodB(0, ch, WorldMaterialType.CONCRETE)
            val barrierB = lodB(0, ch, WorldMaterialType.BARRIER_CONCRETE)
            val metalB = lodB(0, ch, WorldMaterialType.DARK_METAL)
            val metalDet = lodB(1, ch, WorldMaterialType.DARK_METAL)
            val tunB = lodB(0, ch, WorldMaterialType.TUNNEL_WALL)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val signB = lodB(0, ch, WorldMaterialType.GANTRY_SIGN)
            val shoulderB = lodB(0, ch, WorldMaterialType.SIDEWALK)
            val chevronB = lodB(0, ch, WorldMaterialType.CURVE_CHEVRON)
            val rockB = lodB(0, ch, WorldMaterialType.MOUNTAIN_ROCK)
            val rockDet = lodB(1, ch, WorldMaterialType.MOUNTAIN_ROCK)

            // 1A. Основное полотно мокрого асфальта — 100% преемственность технологии и UV первой карты!
            val v0 = t.cumDist[i] / 24.0f
            val v1 = t.cumDist[i + 1] / 24.0f
            roadB.quadUv(
                t.cx[i] - li * w0, y0, t.cz[i] - lzi * w0, 0f, v0,
                t.cx[i] + li * w0, y0, t.cz[i] + lzi * w0, 1f, v0,
                t.cx[j] + lj * w1, y1, t.cz[j] + lzj * w1, 1f, v1,
                t.cx[j] - lj * w1, y1, t.cz[j] - lzj * w1, 0f, v1,
                rnx, rny, rnz
            )

            // Стартовая линия на перевале
            if (i == 0) {
                val markB = lodB(0, ch, WorldMaterialType.ROAD_MARKING)
                val txi = t.tx[0]; val tzi = t.tz[0]
                val hwStart = w0 - 0.70f
                val cells = 10
                val cellW = (hwStart * 2f) / cells
                for (row in 0 until 2) {
                    val zOff = -0.32f + row * 0.64f
                    val ym = y0 + 0.010f + zOff * slope
                    for (c in 0 until cells) {
                        if ((c + row) % 2 != 0) continue
                        val x0Off = -hwStart + c * cellW
                        val x1Off = x0Off + cellW
                        markB.quadUv(
                            t.cx[0] + li * x0Off + txi * (zOff - 0.30f), ym, t.cz[0] + lzi * x0Off + tzi * (zOff - 0.30f), 0f, 0f,
                            t.cx[0] + li * x1Off + txi * (zOff - 0.30f), ym, t.cz[0] + lzi * x1Off + tzi * (zOff - 0.30f), 1f, 0f,
                            t.cx[0] + li * x1Off + txi * (zOff + 0.30f), ym, t.cz[0] + lzi * x1Off + tzi * (zOff + 0.30f), 1f, 1f,
                            t.cx[0] + li * x0Off + txi * (zOff + 0.30f), ym, t.cz[0] + lzi * x0Off + tzi * (zOff + 0.30f), 0f, 1f,
                            rnx, rny, rnz
                        )
                    }
                }
            }

            val bU0 = t.cumDist[i] / 6.0f
            val bU1 = t.cumDist[i + 1] / 6.0f
            val yawSeg = atan2(t.tx[i], t.tz[i])

            val prevI = (i + t.n - 3) % t.n
            val nextI = (i + 3) % t.n
            val curv = t.tx[prevI] * t.tz[nextI] - t.tz[prevI] * t.tx[nextI]
            val absCurv = abs(curv)
            val outerSide = if (curv > 0f) -1f else 1f

            // 1B. Узкие горные обочины, водостоки и металлические отбойники W-beam со стойками
            for (side in floatArrayOf(-1f, 1f)) {
                val nInX = -li * side; val nInZ = -lzi * side
                val shIn0 = side * w0; val shIn1 = side * w1
                val shOut0 = side * (w0 + 1.10f); val shOut1 = side * (w1 + 1.10f)
                val swU0 = t.cumDist[i] / 4.5f; val swU1 = t.cumDist[i + 1] / 4.5f

                shoulderB.quadUv(
                    t.cx[i] + li * shIn0, y0 - 0.01f, t.cz[i] + lzi * shIn0, swU0, 0.0f,
                    t.cx[j] + lj * shIn1, y1 - 0.01f, t.cz[j] + lzj * shIn1, swU1, 0.0f,
                    t.cx[j] + lj * shOut1, y1 + 0.04f, t.cz[j] + lzj * shOut1, swU1, 0.45f,
                    t.cx[i] + li * shOut0, y0 + 0.04f, t.cz[i] + lzi * shOut0, swU0, 0.45f,
                    rnx, rny, rnz
                )

                val k0 = side * (w0 + 0.14f); val k1 = side * (w1 + 0.14f)
                val kTop0 = side * (w0 + 0.34f); val kTop1 = side * (w1 + 0.34f)
                barrierB.quadUv(
                    t.cx[i] + li * k0, y0, t.cz[i] + lzi * k0, bU0, 1.0f,
                    t.cx[j] + lj * k1, y1, t.cz[j] + lzj * k1, bU1, 1.0f,
                    t.cx[j] + lj * kTop1, y1 + 0.24f, t.cz[j] + lzj * kTop1, bU1, 0.72f,
                    t.cx[i] + li * kTop0, y0 + 0.24f, t.cz[i] + lzi * kTop0, bU0, 0.72f,
                    nInX * 0.85f, 0.52f, nInZ * 0.85f
                )

                val g0 = side * (w0 + 0.22f); val g1 = side * (w1 + 0.22f)
                val gBack0 = side * (w0 + 0.40f); val gBack1 = side * (w1 + 0.40f)
                metalB.quadUv(
                    t.cx[i] + li * g0, y0 + 0.46f, t.cz[i] + lzi * g0, bU0, 0.65f,
                    t.cx[j] + lj * g1, y1 + 0.46f, t.cz[j] + lzj * g1, bU1, 0.65f,
                    t.cx[j] + lj * g1, y1 + 0.90f, t.cz[j] + lzj * g1, bU1, 0.15f,
                    t.cx[i] + li * g0, y0 + 0.90f, t.cz[i] + lzi * g0, bU0, 0.15f,
                    nInX, 0.08f, nInZ
                )
                metalB.quadUv(
                    t.cx[i] + li * g0, y0 + 0.90f, t.cz[i] + lzi * g0, bU0, 0.15f,
                    t.cx[j] + lj * g1, y1 + 0.90f, t.cz[j] + lzj * g1, bU1, 0.15f,
                    t.cx[j] + lj * gBack1, y1 + 0.90f, t.cz[j] + lzj * gBack1, bU1, 0.0f,
                    t.cx[i] + li * gBack0, y0 + 0.90f, t.cz[i] + lzi * gBack0, bU0, 0.0f,
                    0f, 1f, 0f
                )
                if (i % 2 == 0) {
                    val px = t.cx[i] + li * side * (w0 + 0.36f)
                    val pz = t.cz[i] + lzi * side * (w0 + 0.36f)
                    metalDet.rotatedBox(px, y0 + 0.46f, pz, 0.12f, 0.94f, 0.12f, yawSeg)
                }
            }

            // Катафоты безопасности вдоль отбойников
            if (i % 4 == 0) {
                val cRightX = t.cx[i] + li * (w0 + 0.21f); val cRightZ = t.cz[i] + lzi * (w0 + 0.21f)
                val cLeftX = t.cx[i] - li * (w0 + 0.21f); val cLeftZ = t.cz[i] - lzi * (w0 + 0.21f)
                val uCodeR = if (absCurv > 0.06f && outerSide > 0f) 0.45f else 0.25f
                val uCodeL = if (absCurv > 0.06f && outerSide < 0f) 0.45f else 0.25f
                emiB.emissiveBox(cRightX, y0 + 0.72f, cRightZ, 0.09f, 0.11f, 0.18f, uCodeR, yawSeg)
                emiB.emissiveBox(cLeftX, y0 + 0.72f, cLeftZ, 0.09f, 0.11f, 0.18f, uCodeL, yawSeg)
            }

            // 1C. Шевроны и реалистичные японские предупреждающие знаки крутых поворотов (с металлической обратной стороной)
            if (!t.isTunnel[i] && !t.isBridge[i] && absCurv > 0.085f) {
                val chIn0 = outerSide * (w0 - 1.05f); val chIn1 = outerSide * (w1 - 1.05f)
                val chOut0 = outerSide * (w0 - 0.10f); val chOut1 = outerSide * (w1 - 0.10f)
                val chV0 = t.cumDist[i] / 5.0f; val chV1 = t.cumDist[i + 1] / 5.0f
                chevronB.quadUv(
                    t.cx[i] + li * chIn0, y0 + 0.009f, t.cz[i] + lzi * chIn0, 0f, chV0,
                    t.cx[i] + li * chOut0, y0 + 0.009f, t.cz[i] + lzi * chOut0, 1f, chV0,
                    t.cx[j] + lj * chOut1, y1 + 0.009f, t.cz[j] + lzj * chOut1, 1f, chV1,
                    t.cx[j] + lj * chIn1, y1 + 0.009f, t.cz[j] + lzj * chIn1, 0f, chV1,
                    rnx, rny, rnz
                )
                if (i % 5 == 0) {
                    val sx = t.cx[i] + li * outerSide * (w0 + 0.78f)
                    val sz = t.cz[i] + lzi * outerSide * (w0 + 0.78f)
                    val nInX = -li * outerSide; val nInZ = -lzi * outerSide
                    val rightX = t.tx[i] * outerSide; val rightZ = t.tz[i] * outerSide
                    // Аккуратная оцинкованная стойка + задняя металлическая пластина + пропорциональный жёлтый шеврон 2:1
                    metalB.rotatedBox(sx, y0 + 1.02f, sz, 0.08f, 2.04f, 0.08f, yawSeg)
                    val plateX = sx + nInX * 0.055f; val plateZ = sz + nInZ * 0.055f
                    metalB.quadUv(
                        plateX + rightX * 0.68f, y0 + 1.48f, plateZ + rightZ * 0.68f, 0f, 1f,
                        plateX - rightX * 0.68f, y0 + 1.48f, plateZ - rightZ * 0.68f, 1f, 1f,
                        plateX - rightX * 0.68f, y0 + 2.16f, plateZ - rightZ * 0.68f, 1f, 0f,
                        plateX + rightX * 0.68f, y0 + 2.16f, plateZ + rightZ * 0.68f, 0f, 0f,
                        -nInX, 0f, -nInZ
                    )
                    CityBuilder.addRoadSignFace(
                        signB, sx + nInX * 0.075f, y0 + 1.82f, sz + nInZ * 0.075f,
                        rightX, rightZ, nInX, nInZ, 0.68f, 0.34f, 7
                    )
                }
            }

            // Реалистичные КРУГЛЫЕ японские знаки ограничения скорости 60 (БЕЗ чёрного квадрата!)
            if (!t.isTunnel[i] && !t.isBridge[i] && i in speedSignSet) {
                val sx = t.cx[i] - li * (w0 + 0.90f)
                val sz = t.cz[i] - lzi * (w0 + 0.90f)
                addRoundSpeedSign(
                    signB = signB,
                    metalB = metalB,
                    concB = concB,
                    poleX = sx,
                    baseY = y0,
                    poleZ = sz,
                    rightX = li,
                    rightZ = lzi,
                    faceNx = -t.tx[i],
                    faceNz = -t.tz[i],
                    yawRad = yawSeg,
                    slotIndex = 5 // "60" — стандарт горного японского перевала
                )
            }

            // 1D. Горный скальный тоннель (сегменты 875..902)
            if (t.isTunnel[i]) {
                val ceilY0 = y0 + 6.8f; val ceilY1 = y1 + 6.8f
                val chamfY0 = y0 + 5.0f; val chamfY1 = y1 + 5.0f
                for (side in floatArrayOf(-1f, 1f)) {
                    val nInX = -li * side; val nInZ = -lzi * side
                    val wallO0 = side * (w0 + 0.75f); val wallO1 = side * (w1 + 0.75f)
                    val topO0 = side * (w0 - 1.15f);  val topO1 = side * (w1 - 1.15f)
                    tunB.quadUv(
                        t.cx[i] + li * wallO0, y0 + 0.85f, t.cz[i] + lzi * wallO0, bU0, 1.0f,
                        t.cx[j] + lj * wallO1, y1 + 0.85f, t.cz[j] + lzj * wallO1, bU1, 1.0f,
                        t.cx[j] + lj * wallO1, chamfY1, t.cz[j] + lzj * wallO1, bU1, 0.35f,
                        t.cx[i] + li * wallO0, chamfY0, t.cz[i] + lzi * wallO0, bU0, 0.35f,
                        nInX, 0f, nInZ
                    )
                    tunB.quadUv(
                        t.cx[i] + li * wallO0, chamfY0, t.cz[i] + lzi * wallO0, bU0, 0.35f,
                        t.cx[j] + lj * wallO1, chamfY1, t.cz[j] + lzj * wallO1, bU1, 0.35f,
                        t.cx[j] + lj * topO1, ceilY1, t.cz[j] + lzj * topO1, bU1, 0.0f,
                        t.cx[i] + li * topO0, ceilY0, t.cz[i] + lzi * topO0, bU0, 0.0f,
                        nInX * 0.7f, -0.7f, nInZ * 0.7f
                    )
                    val mOut0 = side * (w0 + 26.0f); val mOut1 = side * (w1 + 26.0f)
                    rockB.quadUv(
                        t.cx[i] + li * wallO0, ceilY0 + 2.4f, t.cz[i] + lzi * wallO0, 0f, 0f,
                        t.cx[j] + lj * wallO1, ceilY1 + 2.4f, t.cz[j] + lzj * wallO1, 1f, 0f,
                        t.cx[j] + lj * mOut1, y1 - 3.5f, t.cz[j] + lzj * mOut1, 1f, 1f,
                        t.cx[i] + li * mOut0, y0 - 3.5f, t.cz[i] + lzi * mOut0, 0f, 1f,
                        -nInX * 0.68f, 0.73f, -nInZ * 0.68f
                    )
                }
                tunB.quadUv(
                    t.cx[i] - li * (w0 - 1.15f), ceilY0, t.cz[i] - lzi * (w0 - 1.15f), bU0, 0.0f,
                    t.cx[i] + li * (w0 - 1.15f), ceilY0, t.cz[i] + lzi * (w0 - 1.15f), bU0, 0.4f,
                    t.cx[j] + lj * (w1 - 1.15f), ceilY1, t.cz[j] + lzj * (w1 - 1.15f), bU1, 0.4f,
                    t.cx[j] - lj * (w1 - 1.15f), ceilY1, t.cz[j] - lzj * (w1 - 1.15f), bU1, 0.0f,
                    0f, -1f, 0f
                )
                rockB.quadUv(
                    t.cx[i] - li * (w0 + 0.75f), ceilY0 + 2.4f, t.cz[i] - lzi * (w0 + 0.75f), 0f, 0f,
                    t.cx[i] + li * (w0 + 0.75f), ceilY0 + 2.4f, t.cz[i] + lzi * (w0 + 0.75f), 1f, 0f,
                    t.cx[j] + lj * (w1 + 0.75f), ceilY1 + 2.4f, t.cz[j] + lzj * (w1 + 0.75f), 1f, 1f,
                    t.cx[j] - lj * (w1 + 0.75f), ceilY1 + 2.4f, t.cz[j] - lzj * (w1 + 0.75f), 0f, 1f,
                    0f, 1f, 0f
                )
                if (i % 4 == 0) {
                    emiB.emissiveBox(t.cx[i], ceilY0 - 0.14f, t.cz[i], 0.46f, 0.10f, 1.8f, 0.45f, yawSeg)
                    if (i % 8 == 0) {
                        streetLamps.add(WorldPointLight(t.cx[i], ceilY0 - 0.65f, t.cz[i], 1.0f, 0.62f, 0.24f))
                    }
                }
                if (!t.isTunnel[(i + t.n - 1) % t.n] || !t.isTunnel[(i + 1) % t.n]) {
                    concB.rotatedBox(t.cx[i], ceilY0 + 1.4f, t.cz[i], (w0 + 2.6f) * 2f, 2.4f, 1.5f, yawSeg)
                    if (!t.isTunnel[(i + t.n - 1) % t.n]) {
                        CityBuilder.addRoadSignFace(
                            signB, t.cx[i] - t.tx[i] * 0.85f, ceilY0 + 1.35f, t.cz[i] - t.tz[i] * 0.85f,
                            li, lzi, -t.tx[i], -t.tz[i], 2.8f, 1.05f, 6
                        )
                    }
                }
            }

            // 1E. Горный мост через туманное ущелье (сегменты 196..227)
            if (t.isBridge[i]) {
                val deckBot0 = y0 - 1.35f; val deckBot1 = y1 - 1.35f
                for (side in floatArrayOf(-1f, 1f)) {
                    val bx0 = side * (w0 + 1.05f); val bx1 = side * (w1 + 1.05f)
                    val nOutX = li * side; val nOutZ = lzi * side
                    concB.quadUv(
                        t.cx[i] + li * bx0, deckBot0, t.cz[i] + lzi * bx0, bU0, 1f,
                        t.cx[j] + lj * bx1, deckBot1, t.cz[j] + lzj * bx1, bU1, 1f,
                        t.cx[j] + lj * bx1, y1 + 0.08f, t.cz[j] + lzj * bx1, bU1, 0f,
                        t.cx[i] + li * bx0, y0 + 0.08f, t.cz[i] + lzi * bx0, bU0, 0f,
                        nOutX, 0f, nOutZ
                    )
                    metalB.quadUv(
                        t.cx[i] + li * bx0, y0 + 1.15f, t.cz[i] + lzi * bx0, bU0, 0.3f,
                        t.cx[j] + lj * bx1, y1 + 1.15f, t.cz[j] + lzj * bx1, bU1, 0.3f,
                        t.cx[j] + lj * bx1, y1 + 1.32f, t.cz[j] + lzj * bx1, bU1, 0.1f,
                        t.cx[i] + li * bx0, y0 + 1.32f, t.cz[i] + lzi * bx0, bU0, 0.1f,
                        -nOutX, 0f, -nOutZ
                    )
                    if (i % 3 == 0) {
                        metalB.rotatedBox(t.cx[i] + li * bx0, y0 + 0.68f, t.cz[i] + lzi * bx0, 0.16f, 1.35f, 0.16f, yawSeg)
                    }
                }
                if (i == 203 || i == 212 || i == 221) {
                    val pierH = max(24f, y0 + 22f)
                    for (side in floatArrayOf(-1f, 1f)) {
                        val px = t.cx[i] + li * side * (w0 - 1.4f)
                        val pz = t.cz[i] + lzi * side * (w0 - 1.4f)
                        concB.rotatedBox(px, y0 - 1.35f - pierH * 0.5f, pz, 1.65f, pierH, 2.2f, yawSeg)
                    }
                    concB.rotatedBox(t.cx[i], y0 - 2.4f, t.cz[i], w0 * 2.0f, 1.4f, 1.8f, yawSeg)
                }
            }

            // 1F. НЕПРЕРЫВНЫЙ 7-ПОЛОСНЫЙ СКУЛЬПТУРНЫЙ ГОРНЫЙ РЕЛЬЕФ ПО ОБЕИМ СТОРОНАМ ДОРОГИ
            if (!t.isBridge[i] && !t.isTunnel[i]) {
                for (sIdx in 0..1) {
                    val side = if (sIdx == 0) 1f else -1f
                    for (b in 0 until bandCount - 1) {
                        val x00 = terrX[sIdx][i][b];     val y00 = terrY[sIdx][i][b];     val z00 = terrZ[sIdx][i][b]
                        val x10 = terrX[sIdx][j][b];     val y10 = terrY[sIdx][j][b];     val z10 = terrZ[sIdx][j][b]
                        val x11 = terrX[sIdx][j][b + 1]; val y11 = terrY[sIdx][j][b + 1]; val z11 = terrZ[sIdx][j][b + 1]
                        val x01 = terrX[sIdx][i][b + 1]; val y01 = terrY[sIdx][i][b + 1]; val z01 = terrZ[sIdx][i][b + 1]

                        val e1x = x10 - x00; val e1y = y10 - y00; val e1z = z10 - z00
                        val e2x = x01 - x00; val e2y = y01 - y00; val e2z = z01 - z00
                        var nx = e1y * e2z - e1z * e2y
                        var ny = e1z * e2x - e1x * e2z
                        var nz = e1x * e2y - e1y * e2x
                        if (ny < 0f) {
                            nx = -nx; ny = -ny; nz = -nz
                        }
                        val nl = max(1e-5f, sqrt(nx * nx + ny * ny + nz * nz))
                        nx /= nl; ny /= nl; nz /= nl

                        // Все 7 полос рельефа всегда в LOD 0, чтобы дальние участки склона никогда не пропадали на MED/HIGH!
                        rockB.quadUv(
                            x00, y00, z00, 0f, 0f,
                            x10, y10, z10, 1f, 0f,
                            x11, y11, z11, 1f, 1f,
                            x01, y01, z01, 0f, 1f,
                            nx, ny, nz
                        )
                    }

                    // 1G. Вживлённые в грунт 3D-валуны у подножия скальных срезов (0% парения, 0% выхода на дорогу!)
                    val bias = sideElevationBias(t, i, side)
                    if (bias > 0.14f && (i % 7 == (sIdx * 3))) {
                        val rockLat = 2.6f + rnd.nextFloat() * 4.2f
                        val rx = t.cx[i] + li * side * (w0 + rockLat)
                        val rz = t.cz[i] + lzi * side * (w0 + rockLat)
                        val rW = 1.0f + rnd.nextFloat() * 1.6f
                        val rH = 0.70f + rnd.nextFloat() * 1.15f
                        val rD = 0.95f + rnd.nextFloat() * 1.45f
                        if (spatialGrid.isClearOfAllRoadSegments(rx, rz, max(rW, rD) + 1.45f)) {
                            addGroundedBoulder(rockDet, t, i, side, spatialGrid, rx, rz, rW, rH, rD, rnd.nextFloat() * 6.28f)
                        }
                    }
                    // Скальные глыбы на каменистых уступах выше по горной стене (каждая вершина базы вкопана в склон!)
                    if (bias > 0.34f && (i % 14 == (sIdx * 6))) {
                        val cragLat = 7.0f + rnd.nextFloat() * 9.5f
                        val cx2 = t.cx[i] + li * side * (w0 + cragLat)
                        val cz2 = t.cz[i] + lzi * side * (w0 + cragLat)
                        val cW = 2.1f + rnd.nextFloat() * 2.2f
                        val cH = 1.55f + rnd.nextFloat() * 2.0f
                        val cD = 1.9f + rnd.nextFloat() * 2.0f
                        if (spatialGrid.isClearOfAllRoadSegments(cx2, cz2, max(cW, cD) + 2.2f)) {
                            addGroundedBoulder(rockDet, t, i, side, spatialGrid, cx2, cz2, cW, cH, cD, rnd.nextFloat() * 6.28f)
                        }
                    }
                }
            }

            // 1H. Тёплые оранжево-янтарные дорожные фонари на шпильках и ключевых поворотах
            val isCornerLamp = absCurv > 0.085f && (i % 15 == 0)
            val isStraightLamp = absCurv <= 0.085f && (i % 28 == 0)
            if (!t.isTunnel[i] && (isCornerLamp || isStraightLamp)) {
                val side = if (absCurv > 0.085f) outerSide else if ((i / 28) % 2 == 0) 1f else -1f
                val poleX = t.cx[i] + li * side * (w0 + 0.85f)
                val poleZ = t.cz[i] + lzi * side * (w0 + 0.85f)
                concB.rotatedBox(poleX, y0 + 0.45f, poleZ, 0.34f, 0.90f, 0.34f, yawSeg)
                metalB.rotatedBox(poleX, y0 + 4.35f, poleZ, 0.16f, 7.6f, 0.16f, yawSeg)
                val armX = t.cx[i] + li * side * (w0 - 0.45f)
                val armZ = t.cz[i] + lzi * side * (w0 - 0.45f)
                metalB.rotatedBox(armX, y0 + 8.05f, armZ, 2.75f, 0.13f, 0.13f, yawSeg)
                val lampX = t.cx[i] + li * side * (w0 - 1.55f)
                val lampZ = t.cz[i] + lzi * side * (w0 - 1.55f)
                metalB.rotatedBox(lampX, y0 + 8.00f, lampZ, 0.95f, 0.14f, 0.34f, yawSeg)
                emiB.emissiveBox(lampX, y0 + 7.90f, lampZ, 0.82f, 0.09f, 0.28f, 0.45f, yawSeg)
                streetLamps.add(WorldPointLight(lampX, y0 + 7.55f, lampZ, 1.0f, 0.56f, 0.20f))
            }
        }

        // === 2. СБОРКА ЧАНКОВ С AABB ДЛЯ FRUSTUM CULLING ===
        val chunks = ArrayList<WorldChunk>(NUM_CHUNKS)
        for (ch in 0 until NUM_CHUNKS) {
            val batches = ArrayList<WorldMeshBatch>(matCount * 3)
            var mnX = Float.POSITIVE_INFINITY; var mnY = Float.POSITIVE_INFINITY; var mnZ = Float.POSITIVE_INFINITY
            var mxX = Float.NEGATIVE_INFINITY; var mxY = Float.NEGATIVE_INFINITY; var mxZ = Float.NEGATIVE_INFINITY

            fun addBuilt(built: WorldMeshBatch?) {
                if (built != null) {
                    batches.add(built)
                    if (built.aabb.minX < mnX) mnX = built.aabb.minX
                    if (built.aabb.minY < mnY) mnY = built.aabb.minY
                    if (built.aabb.minZ < mnZ) mnZ = built.aabb.minZ
                    if (built.aabb.maxX > mxX) mxX = built.aabb.maxX
                    if (built.aabb.maxY > mxY) mxY = built.aabb.maxY
                    if (built.aabb.maxZ > mxZ) mxZ = built.aabb.maxZ
                }
            }

            for (tier in 0..2) {
                for (mat in WorldMaterialType.values()) {
                    addBuilt(builders[tier][ch][mat.id].buildBatch(mat, lodTier = tier))
                }
            }
            if (batches.isNotEmpty()) {
                chunks.add(WorldChunk(ch, batches, Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ)))
            }
        }

        // === 3. ЦЕЛЬНЫЙ 360° ГОРНЫЙ МАССИВ И ХРЕБТЫ ДО ГОРИЗОНТА (14 КОЛЕЦ x 96 СЕГМЕНТОВ = 1 DRAW CALL, 0 ПУСТОТ!) ===
        // Хранится в groundMesh, поэтому НИКОГДА не отсекается чанками и закрывает весь горизонт с любой точки трассы!
        val groundMesh = buildContinuousMountainPanorama(t)

        return CityWorld(chunks, groundMesh, streetLamps, neonLights)
    }

    /**
     * Строит непрерывную 3D-поверхность горной местности Хаконе (долины + предгорья + многоярусные хребты
     * и разновысотные вершины до 1780 м на 360°), строго ниже полотна трассы внутри дорожного коридора.
     */
    private fun buildContinuousMountainPanorama(t: Track): IndexedMesh {
        val centerX = 173f
        val centerZ = 117f
        val radii = floatArrayOf(0f, 75f, 155f, 240f, 330f, 430f, 540f, 665f, 805f, 965f, 1145f, 1345f, 1560f, 1780f)
        val rings = radii.size
        val segs = 96

        val vx = Array(rings) { FloatArray(segs) }
        val vy = Array(rings) { FloatArray(segs) }
        val vz = Array(rings) { FloatArray(segs) }

        fun evalBackdropY(wx: Float, wz: Float): Float {
            var bestD2 = Float.MAX_VALUE
            var bestSeg = 0
            // Шаг 3 по 960 сегментам (шаг ~8.5м) на этапе загрузки — < 2 мс
            var k = 0
            while (k < t.n) {
                val dx = wx - t.cx[k]
                val dz = wz - t.cz[k]
                val d2 = dx * dx + dz * dz
                if (d2 < bestD2) {
                    bestD2 = d2
                    bestSeg = k
                }
                k += 3
            }
            val dRoad = sqrt(bestD2)
            val roadY = t.cy[bestSeg]
            val tOut = ((dRoad - 58f) / 108f).coerceIn(0f, 1f)
            val tSmooth = tOut * tOut * (3f - 2f * tOut)
            val rExtra = max(0f, dRoad - 60f)
            val rn = ridgedMountainNoise(wx, wz)
            val mtnH = -16f + (0.148f * rExtra + 0.000046f * rExtra * rExtra) * (0.56f + 0.90f * rn)
            val safeUnder = roadY - 16f
            var wy = safeUnder + (max(safeUnder, mtnH) - safeUnder) * tSmooth
            if (dRoad < 52f) {
                wy = min(wy, roadY - 14f)
            }
            return wy
        }

        for (ri in 0 until rings) {
            val rad = radii[ri]
            for (ai in 0 until segs) {
                val ang = (ai.toFloat() / segs) * (2f * PI.toFloat())
                val wx = centerX + cos(ang) * rad
                val wz = centerZ + sin(ang) * rad
                vx[ri][ai] = wx
                vz[ri][ai] = wz
                vy[ri][ai] = evalBackdropY(wx, wz)
            }
        }

        val b = WorldBatchBuilder()
        // Центральный веер долины (ring 0 -> ring 1)
        val cx0 = vx[0][0]; val cy0 = vy[0][0]; val cz0 = vz[0][0]
        for (ai in 0 until segs) {
            val an = (ai + 1) % segs
            b.triUv(
                cx0, cy0, cz0, 0f, 0f,
                vx[1][ai], vy[1][ai], vz[1][ai], 1f, 0f,
                vx[1][an], vy[1][an], vz[1][an], 1f, 1f,
                0f, 1f, 0f
            )
        }
        // Концентрические пояса предгорий, хребтов и вершин (ring 1 -> ring 13)
        for (ri in 1 until rings - 1) {
            for (ai in 0 until segs) {
                val an = (ai + 1) % segs
                val x00 = vx[ri][ai];     val y00 = vy[ri][ai];     val z00 = vz[ri][ai]
                val x10 = vx[ri][an];     val y10 = vy[ri][an];     val z10 = vz[ri][an]
                val x11 = vx[ri + 1][an]; val y11 = vy[ri + 1][an]; val z11 = vz[ri + 1][an]
                val x01 = vx[ri + 1][ai]; val y01 = vy[ri + 1][ai]; val z01 = vz[ri + 1][ai]

                val e1x = x10 - x00; val e1y = y10 - y00; val e1z = z10 - z00
                val e2x = x01 - x00; val e2y = y01 - y00; val e2z = z01 - z00
                var nx = e1y * e2z - e1z * e2y
                var ny = e1z * e2x - e1x * e2z
                var nz = e1x * e2y - e1y * e2x
                if (ny < 0f) { nx = -nx; ny = -ny; nz = -nz }
                val nl = max(1e-5f, sqrt(nx * nx + ny * ny + nz * nz))
                b.quadUv(
                    x00, y00, z00, 0f, 0f,
                    x10, y10, z10, 1f, 0f,
                    x11, y11, z11, 1f, 1f,
                    x01, y01, z01, 0f, 1f,
                    nx / nl, ny / nl, nz / nl
                )
            }
        }
        return b.buildBatch(WorldMaterialType.MOUNTAIN_ROCK, lodTier = 0)!!.mesh
    }

    /**
     * Реалистичный КРУГЛЫЙ японский дорожный знак ограничения скорости (диаметр 72 см):
     * - 20-гранный круглый диск с UV строго внутри красного/белого круга (0% чёрного квадрата!)
     * - Металлическая задняя стенка диска + скоба крепления + оцинкованная стойка + бетонный стакан
     */
    private fun addRoundSpeedSign(
        signB: WorldBatchBuilder,
        metalB: WorldBatchBuilder,
        concB: WorldBatchBuilder,
        poleX: Float,
        baseY: Float,
        poleZ: Float,
        rightX: Float,
        rightZ: Float,
        faceNx: Float,
        faceNz: Float,
        yawRad: Float,
        slotIndex: Int
    ) {
        // 1. Тонкая реалистичная оцинкованная стойка (высота 2.65 м, сечение 7.5 см) + бетонное основание
        concB.rotatedBox(poleX, baseY + 0.14f, poleZ, 0.24f, 0.28f, 0.24f, yawRad)
        metalB.rotatedBox(poleX, baseY + 1.38f, poleZ, 0.075f, 2.72f, 0.075f, yawRad)

        val discCenterY = baseY + 2.52f
        val discRad = 0.36f // 72 см диаметр — точный японский стандарт придорожного знака
        val frontX = poleX + faceNx * 0.068f
        val frontZ = poleZ + faceNz * 0.068f
        val backX = poleX + faceNx * 0.048f
        val backZ = poleZ + faceNz * 0.048f

        // Точные UV-координаты круга в buildGantrySignAtlas (cell slot 4 или 5: cx = 0.25/0.75, cy = 0.625, rad = 0.105)
        // Берём uvRad = 0.103f (чуть внутри красной каймы 0.106f), чтобы НИ ОДИН чёрный пиксель подложки не попал на край!
        val idx = ((slotIndex % 8) + 8) % 8
        val centerU = (idx % 2) * 0.5f + 0.25f
        val centerV = (idx / 2) * 0.25f + 0.125f
        val uvRad = 0.103f

        val segs = 20
        for (k in 0 until segs) {
            val a0 = (k.toFloat() / segs) * (2f * PI.toFloat())
            val a1 = ((k + 1).toFloat() / segs) * (2f * PI.toFloat())
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)

            // Лицевая сторона знака (идеальный круг 1:1 с чёткой цифрой 60, белым полем и красной каймой)
            // Внимание на знак rightX: при взгляде с дороги (против faceN) локальный «вправо» = -rightX
            val p0x = frontX - rightX * (c0 * discRad)
            val p0y = discCenterY + s0 * discRad
            val p0z = frontZ - rightZ * (c0 * discRad)
            val p1x = frontX - rightX * (c1 * discRad)
            val p1y = discCenterY + s1 * discRad
            val p1z = frontZ - rightZ * (c1 * discRad)

            signB.triUv(
                frontX, discCenterY, frontZ, centerU, centerV,
                p0x, p0y, p0z, centerU + c0 * uvRad, centerV - s0 * uvRad,
                p1x, p1y, p1z, centerU + c1 * uvRad, centerV - s1 * uvRad,
                faceNx, 0f, faceNz
            )

            // Задняя металлическая сторона диска (оцинкованный алюминий — реалистичный вид сзади!)
            val b0x = backX - rightX * (c0 * discRad)
            val b0z = backZ - rightZ * (c0 * discRad)
            val b1x = backX - rightX * (c1 * discRad)
            val b1z = backZ - rightZ * (c1 * discRad)
            metalB.triUv(
                backX, discCenterY, backZ, 0.5f, 0.5f,
                b1x, p1y, b1z, 0.5f + c1 * 0.4f, 0.5f - s1 * 0.4f,
                b0x, p0y, b0z, 0.5f + c0 * 0.4f, 0.5f - s0 * 0.4f,
                -faceNx, 0f, -faceNz
            )
        }
    }

    /**
     * Многогранный природный валун, ГАРАНТИРОВАННО вкопанный в наклонный склон по КАЖДОЙ из 8 вершин контура:
     * нижняя юбка каждой вершины уходит на 0.90..1.45 м ниже реальной поверхности склона в этой точке (0% парения!).
     */
    private fun addGroundedBoulder(
        rockB: WorldBatchBuilder,
        t: Track,
        segIdx: Int,
        side: Float,
        spatialGrid: RoadSpatialGrid,
        cx: Float,
        cz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        yawRad: Float
    ) {
        val sides = 8
        val cYaw = cos(yawRad); val sYaw = sin(yawRad)
        val bx = FloatArray(sides); val by = FloatArray(sides); val bz = FloatArray(sides)
        val tx = FloatArray(sides); val ty = FloatArray(sides); val tz = FloatArray(sides)

        val centerGroundY = sampleTerrainYAtWorld(t, cx, cz, segIdx, side, spatialGrid)

        for (k in 0 until sides) {
            val a = (k.toFloat() / sides) * (2f * PI.toFloat())
            val jitter = 0.76f + 0.34f * abs(sin(a * 2.3f + yawRad * 1.7f))
            val lx = cos(a) * rx * jitter
            val lz = sin(a) * rz * jitter
            val px = cx + lx * cYaw + lz * sYaw
            val pz = cz - lx * sYaw + lz * cYaw
            // Точная высота склона в конкретной точке периметра валуна + глубокое заглубление юбки в грунт!
            val localGroundY = sampleTerrainYAtWorld(t, px, pz, segIdx, side, spatialGrid)
            val embed = 0.95f + 0.35f * ry
            bx[k] = px
            bz[k] = pz
            by[k] = min(localGroundY, centerGroundY) - embed

            val topShrink = 0.46f + 0.16f * cos(a * 1.9f - yawRad)
            val tlx = lx * topShrink + rx * 0.06f
            val tlz = lz * topShrink
            val tpx = cx + tlx * cYaw + tlz * sYaw
            val tpz = cz - tlx * sYaw + tlz * cYaw
            val topGroundY = sampleTerrainYAtWorld(t, tpx, tpz, segIdx, side, spatialGrid)
            tx[k] = tpx
            tz[k] = tpz
            // Верхняя грань следует за уклоном горы и выступает на естественную высоту ry * (0.55..0.95)
            ty[k] = topGroundY + ry * (0.48f + 0.42f * (0.5f + 0.5f * sin(a * 2.1f + yawRad)))
        }

        // Боковые сколотые грани валуна
        for (k in 0 until sides) {
            val kn = (k + 1) % sides
            val e1x = bx[kn] - bx[k]; val e1y = by[kn] - by[k]; val e1z = bz[kn] - bz[k]
            val e2x = tx[k] - bx[k];  val e2y = ty[k] - by[k];  val e2z = tz[k] - bz[k]
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val outDot = nx * (bx[k] - cx) + nz * (bz[k] - cz)
            if (outDot < 0f) { nx = -nx; ny = -ny; nz = -nz }
            val nl = max(1e-5f, sqrt(nx * nx + ny * ny + nz * nz))
            rockB.quadUv(
                bx[k], by[k], bz[k], 0f, 1f,
                bx[kn], by[kn], bz[kn], 1f, 1f,
                tx[kn], ty[kn], tz[kn], 1f, 0f,
                tx[k], ty[k], tz[k], 0f, 0f,
                nx / nl, ny / nl, nz / nl
            )
        }
        // Верхняя неровная вершина валуна (веер треугольников к центральной макушке)
        val apexY = centerGroundY + ry * 0.96f
        for (k in 0 until sides) {
            val kn = (k + 1) % sides
            rockB.triUv(
                cx, apexY, cz, 0.5f, 0.5f,
                tx[k], ty[k], tz[k], 0f, 0f,
                tx[kn], ty[kn], tz[kn], 1f, 0f,
                0f, 1f, 0f
            )
        }
    }
}

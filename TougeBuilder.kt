package com.example.shutoku

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Построитель японского горного перевала HAKONE TOUGE PASS (v2.25 Terrain & Rock Overhaul):
 * - Дорожное полотно 100% повторяет технологию, UV, разметку и PBR мокрого асфальта первой карты (WorldMaterialType.ROAD)
 * - Непрерывный 6-полосный скульптурный горный рельеф с ОБЕИХ сторон дороги без резких перебросов и дыр:
 *   обочина -> поросший мхом откос -> каменистые уступы/склоны -> лесистые склоны -> дальние горные массивы
 * - Единая математическая функция рельефа sampleTerrainY(), по которой одновременно строятся
 *   меши горных склонов, 3D-валуны и точная посадка тысяч сосен из GLB (0% висящих в воздухе деревьев!)
 * - Все примитивные треугольные деревья удалены — лес целиком строится из реальной 3D GLB-модели в TougeForestRenderer
 */
object TougeBuilder {
    private const val NUM_CHUNKS = 32

    // 6 поперечных поясов рельефа от внешней кромки обочины (от 1.05м до 76м от края дороги)
    private val TERRAIN_OFFSETS = floatArrayOf(1.05f, 2.85f, 7.6f, 16.8f, 31.5f, 52.0f, 76.0f)

    /**
     * Плавный профиль горного склона для стороны `side` (+1 = левая, -1 = правая) в точке сегмента `segIdx`:
     * возвращает значение в диапазоне [-0.75..+1.0]:
     *  > 0  — горный склон поднимается вверх (скальный срез + лесистый склон)
     *  < 0  — склон плавно опускается в туманную долину/ущелье
     * Никаких скачков знака — переход между сторонами растянут на десятки метров!
     */
    fun sideElevationBias(t: Track, segIdx: Int, side: Float): Float {
        val phase = (segIdx.toFloat() / t.n.toFloat()) * (2.0 * PI)
        // Плавная синусоида перевала: одна сторона поднимается в гору, противоположная уходит в ущелье,
        // а в некоторых местах (ущелье/каньон) обе стороны приподняты, убирая ощущение «пустоты»
        val primary = sin(phase + 0.65).toFloat() * side
        val canyonBoost = (0.28f + 0.22f * cos(phase * 3.0 - 0.5).toFloat())
        return (primary * 0.85f + canyonBoost).coerceIn(-0.72f, 1.05f)
    }

    /**
     * Единая детерминированная функция высоты горного рельефа на расстоянии `latFromRoadEdge` (>= 1.05м)
     * от края асфальта `w = t.halfWidth[segIdx]` в сторону `side` (+1 / -1).
     * Используется и для построения вершин склонов, и для точной посадки сосен/камней на землю.
     */
    fun sampleTerrainY(t: Track, segIdx: Int, side: Float, latFromRoadEdge: Float): Float {
        val i = ((segIdx % t.n) + t.n) % t.n
        val baseY = t.cy[i]
        val d = max(0f, latFromRoadEdge - 1.05f)
        if (d <= 0.001f) return baseY + 0.02f

        val bias = sideElevationBias(t, i, side)
        val wx = t.cx[i] + t.lx(i) * side * (t.halfWidth[i] + latFromRoadEdge)
        val wz = t.cz[i] + t.lz(i) * side * (t.halfWidth[i] + latFromRoadEdge)

        // Многочастотный природный горный шум (органичные выступы, уступы и лощины без плоских стен!)
        val macroNoise = sin(wx * 0.021f + wz * 0.017f) * 0.55f + cos(wx * 0.013f - wz * 0.027f) * 0.45f
        val cragNoise = sin(wx * 0.075f - wz * 0.062f) * 0.55f + cos(wx * 0.115f + wz * 0.088f) * 0.45f
        val ledgeStep = sin(d * 0.34f + macroNoise * 1.4f) * 0.42f

        // Плавная обочина у самой дороги (d = 0..1.8м) чтобы не было щели между асфальтом и землёй
        val vergeBlend = min(1f, d / 2.2f)
        val slopeDelta = if (bias >= 0f) {
            // Подъём горного склона: сначала крутой каменистый срез, затем лесистый склон и хребет
            val climbRate = 0.24f + bias * 0.44f
            val baseClimb = d * climbRate + sqrt(d) * (0.45f + bias * 0.95f)
            val relief = (macroNoise * (0.14f * d) + cragNoise * min(2.4f, d * 0.16f) + ledgeStep) * vergeBlend
            baseClimb + relief
        } else {
            // Спуск в туманную долину/овраг: сначала небольшая грунтовая полка, затем лесистый откос вниз
            val dropRate = 0.14f + (-bias) * 0.34f
            val baseDrop = -(d * dropRate + max(0f, d - 2.0f) * 0.08f)
            val relief = (macroNoise * (0.10f * d) + cragNoise * min(1.8f, d * 0.11f)) * vergeBlend
            baseDrop + relief
        }
        return baseY + 0.02f + slopeDelta
    }

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        val builders = Array(3) { Array(NUM_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(128)
        val neonLights = ArrayList<WorldPointLight>(16)

        fun lodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            builders[tier][((ch % NUM_CHUNKS) + NUM_CHUNKS) % NUM_CHUNKS][mat.id]

        val segsPerChunk = t.n / NUM_CHUNKS
        val rnd = Random(202612)
        val speedSignSet = setOf(18, 150, 265, 420, 560, 725, 860)

        // Предвычисляем сетку вершин горных склонов (2 стороны x N сегментов x 7 поперечных полос)
        // для абсолютно гладких нормалей без швов между соседними квадратами!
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
                    val off = TERRAIN_OFFSETS[b]
                    // Органичное смещение краёв полос, чтобы скальный склон не выглядел идеально прямой линейкой
                    val edgeJitter = if (b >= 2 && b <= 4) sin(i * 0.23f + b * 1.7f + side) * (0.45f + b * 0.35f) else 0f
                    val lat = off + edgeJitter
                    terrX[sIdx][i][b] = t.cx[i] + li * side * (w0 + lat)
                    terrZ[sIdx][i][b] = t.cz[i] + lzi * side * (w0 + lat)
                    terrY[sIdx][i][b] = sampleTerrainY(t, i, side, lat)
                }
            }
        }

        // === 1. ГЕОМЕТРИЯ ДОРОГИ (ТА ЖЕ СИСТЕМА ROAD + PBR МОКРЫЙ АСФАЛЬТ), ОТБОЙНИКИ, МОСТ, ТОННЕЛЬ, СКАЛЫ ===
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
                val shOut0 = side * (w0 + 1.08f); val shOut1 = side * (w1 + 1.08f)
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

            // 1C. Шевроны и предупреждающие японские знаки крутых поворотов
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
                    metalDet.rotatedBox(sx, y0 + 1.05f, sz, 0.10f, 2.10f, 0.10f, yawSeg)
                    val nInX = -li * outerSide; val nInZ = -lzi * outerSide
                    CityBuilder.addRoadSignFace(
                        signB, sx + nInX * 0.08f, y0 + 1.85f, sz + nInZ * 0.08f,
                        t.tx[i] * outerSide, t.tz[i] * outerSide, nInX, nInZ, 0.85f, 0.56f, 7
                    )
                }
            }

            if (!t.isTunnel[i] && i in speedSignSet) {
                val sx = t.cx[i] - li * (w0 + 0.95f)
                val sz = t.cz[i] - lzi * (w0 + 0.95f)
                metalDet.rotatedBox(sx, y0 + 1.95f, sz, 0.12f, 3.9f, 0.12f, yawSeg)
                CityBuilder.addRoadSignFace(
                    signB, sx - t.tx[i] * 0.10f, y0 + 3.55f, sz - t.tz[i] * 0.10f,
                    li, lzi, -t.tx[i], -t.tz[i], 0.95f, 0.95f, 5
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
                    val mOut0 = side * (w0 + 22.0f); val mOut1 = side * (w1 + 22.0f)
                    rockB.quadUv(
                        t.cx[i] + li * wallO0, ceilY0 + 2.2f, t.cz[i] + lzi * wallO0, 0f, 0f,
                        t.cx[j] + lj * wallO1, ceilY1 + 2.2f, t.cz[j] + lzj * wallO1, 1f, 0f,
                        t.cx[j] + lj * mOut1, y1 - 2.0f, t.cz[j] + lzj * mOut1, 1f, 1f,
                        t.cx[i] + li * mOut0, y0 - 2.0f, t.cz[i] + lzi * mOut0, 0f, 1f,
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
                // Скальный свод сверху над тоннелем
                rockB.quadUv(
                    t.cx[i] - li * (w0 + 0.75f), ceilY0 + 2.2f, t.cz[i] - lzi * (w0 + 0.75f), 0f, 0f,
                    t.cx[i] + li * (w0 + 0.75f), ceilY0 + 2.2f, t.cz[i] + lzi * (w0 + 0.75f), 1f, 0f,
                    t.cx[j] + lj * (w1 + 0.75f), ceilY1 + 2.2f, t.cz[j] + lzj * (w1 + 0.75f), 1f, 1f,
                    t.cx[j] - lj * (w1 + 0.75f), ceilY1 + 2.2f, t.cz[j] - lzj * (w1 + 0.75f), 0f, 1f,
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
                            li, lzi, -t.tx[i], -t.tz[i], 3.2f, 1.15f, 6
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
                    val pierH = max(16f, y0 + 14f)
                    for (side in floatArrayOf(-1f, 1f)) {
                        val px = t.cx[i] + li * side * (w0 - 1.4f)
                        val pz = t.cz[i] + lzi * side * (w0 - 1.4f)
                        concB.rotatedBox(px, y0 - 1.35f - pierH * 0.5f, pz, 1.65f, pierH, 2.2f, yawSeg)
                    }
                    concB.rotatedBox(t.cx[i], y0 - 2.4f, t.cz[i], w0 * 2.0f, 1.4f, 1.8f, yawSeg)
                }
            }

            // 1F. НЕПРЕРЫВНЫЙ 6-ПОЛОСНЫЙ СКУЛЬПТУРНЫЙ ГОРНЫЙ РЕЛЬЕФ ПО ОБЕИМ СТОРОНАМ ДОРОГИ (трипланарный камень + лесной мох)
            if (!t.isBridge[i] && !t.isTunnel[i]) {
                for (sIdx in 0..1) {
                    val side = if (sIdx == 0) 1f else -1f
                    for (b in 0 until bandCount - 1) {
                        val x00 = terrX[sIdx][i][b];     val y00 = terrY[sIdx][i][b];     val z00 = terrZ[sIdx][i][b]
                        val x10 = terrX[sIdx][j][b];     val y10 = terrY[sIdx][j][b];     val z10 = terrZ[sIdx][j][b]
                        val x11 = terrX[sIdx][j][b + 1]; val y11 = terrY[sIdx][j][b + 1]; val z11 = terrZ[sIdx][j][b + 1]
                        val x01 = terrX[sIdx][i][b + 1]; val y01 = terrY[sIdx][i][b + 1]; val z01 = terrZ[sIdx][i][b + 1]

                        // Вычисляем реальную геометрическую нормаль каждого склона (всегда направлена вверх-внутрь к небу!)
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

                        val targetB = if (b < 4) rockB else rockDet
                        targetB.quadUv(
                            x00, y00, z00, 0f, 0f,
                            x10, y10, z10, 1f, 0f,
                            x11, y11, z11, 1f, 1f,
                            x01, y01, z01, 0f, 1f,
                            nx, ny, nz
                        )
                    }

                    // 1G. Природные 3D-валуны и скальные выходы вдоль подножия склонов и обочин (НЕ коробки!)
                    val bias = sideElevationBias(t, i, side)
                    if (bias > 0.05f && (i % 6 == (sIdx * 3))) {
                        val rockLat = 2.4f + rnd.nextFloat() * 4.8f
                        val rx = t.cx[i] + li * side * (w0 + rockLat)
                        val rz = t.cz[i] + lzi * side * (w0 + rockLat)
                        val ry = sampleTerrainY(t, i, side, rockLat) - 0.35f
                        val rW = 1.1f + rnd.nextFloat() * 1.9f
                        val rH = 0.85f + rnd.nextFloat() * 1.65f
                        val rD = 1.0f + rnd.nextFloat() * 1.7f
                        addSculptedBoulder(rockDet, rx, ry, rz, rW, rH, rD, rnd.nextFloat() * 6.28f)
                    }
                    // Крупные скальные выступы выше по горной стене (разбивают силуэт склона!)
                    if (bias > 0.30f && (i % 13 == (sIdx * 5))) {
                        val cragLat = 6.5f + rnd.nextFloat() * 8.5f
                        val cx2 = t.cx[i] + li * side * (w0 + cragLat)
                        val cz2 = t.cz[i] + lzi * side * (w0 + cragLat)
                        val cy2 = sampleTerrainY(t, i, side, cragLat) - 0.8f
                        addSculptedBoulder(
                            rockDet, cx2, cy2, cz2,
                            2.8f + rnd.nextFloat() * 3.2f,
                            2.6f + rnd.nextFloat() * 3.8f,
                            2.4f + rnd.nextFloat() * 2.8f,
                            rnd.nextFloat() * 6.28f
                        )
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

        // === 2. ДАЛЬНИЕ МНОГОСЛОЙНЫЕ СИЛУЭТЫ ГОРНЫХ ХРЕБТОВ НА 360° ===
        val ridgeCenterX = 210f
        val ridgeCenterZ = 120f
        val ringSpecs = arrayOf(
            floatArrayOf(520f, -26f, 65f, 145f, 52f, 11f),
            floatArrayOf(820f, -34f, 130f, 260f, 60f, 37f),
            floatArrayOf(1150f, -40f, 200f, 380f, 64f, 73f)
        )
        for (ring in ringSpecs) {
            val rad = ring[0]
            val baseY = ring[1]
            val minH = ring[2]
            val maxH = ring[3]
            val segs = ring[4].toInt()
            val seed = ring[5]
            val ridgeB = lodB(0, 0, WorldMaterialType.MOUNTAIN_ROCK)
            for (s in 0 until segs) {
                val a0 = (s.toFloat() / segs) * (2f * PI.toFloat())
                val a1 = ((s + 1).toFloat() / segs) * (2f * PI.toFloat())
                val am = 0.5f * (a0 + a1)

                val h0 = baseY + minH + (maxH - minH) * (0.5f + 0.30f * sin(a0 * 5f + seed) + 0.14f * cos(a0 * 11f + seed * 1.7f) + 0.06f * sin(a0 * 19f + seed))
                val h1 = baseY + minH + (maxH - minH) * (0.5f + 0.30f * sin(a1 * 5f + seed) + 0.14f * cos(a1 * 11f + seed * 1.7f) + 0.06f * sin(a1 * 19f + seed))
                val x0 = ridgeCenterX + cos(a0) * rad; val z0 = ridgeCenterZ + sin(a0) * rad
                val x1 = ridgeCenterX + cos(a1) * rad; val z1 = ridgeCenterZ + sin(a1) * rad
                val nx = -cos(am) * 0.80f; val nz = -sin(am) * 0.80f

                val footRad = rad - 165f
                val fx0 = ridgeCenterX + cos(a0) * footRad; val fz0 = ridgeCenterZ + sin(a0) * footRad
                val fx1 = ridgeCenterX + cos(a1) * footRad; val fz1 = ridgeCenterZ + sin(a1) * footRad
                ridgeB.quadUv(
                    fx0, baseY, fz0, 0f, 1f,
                    fx1, baseY, fz1, 1f, 1f,
                    x1, h1, z1, 1f, 0f,
                    x0, h0, z0, 0f, 0f,
                    nx, 0.60f, nz
                )
            }
        }

        // === 3. СБОРКА ЧАНКОВ С AABB ДЛЯ FRUSTUM CULLING ===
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

        val valleyBuilder = WorldBatchBuilder()
        valleyBuilder.quadUv(
            -2600f, -34f, -2600f, 0f, 0f,
            2600f, -34f, -2600f, 48f, 0f,
            2600f, -34f, 2600f, 48f, 48f,
            -2600f, -34f, 2600f, 0f, 48f,
            0f, 1f, 0f
        )
        val groundMesh = valleyBuilder.buildBatch(WorldMaterialType.MOUNTAIN_ROCK, lodTier = 0)!!.mesh

        return CityWorld(chunks, groundMesh, streetLamps, neonLights)
    }

    /**
     * Многогранный природный горный валун / скальный выступ (6-гранная неправильная призма со скошенной вершиной),
     * покрытый трипланарным материалом MOUNTAIN_ROCK без стыков и растяжения.
     */
    private fun addSculptedBoulder(
        rockB: WorldBatchBuilder,
        cx: Float,
        baseY: Float,
        cz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        yawRad: Float
    ) {
        val sides = 6
        val cYaw = cos(yawRad); val sYaw = sin(yawRad)
        val bx = FloatArray(sides); val bz = FloatArray(sides)
        val tx = FloatArray(sides); val ty = FloatArray(sides); val tz = FloatArray(sides)

        for (k in 0 until sides) {
            val a = (k.toFloat() / sides) * (2f * PI.toFloat())
            val jitter = 0.78f + 0.36f * abs(sin(a * 2.3f + yawRad * 1.7f))
            val lx = cos(a) * rx * jitter
            val lz = sin(a) * rz * jitter
            bx[k] = cx + lx * cYaw + lz * sYaw
            bz[k] = cz - lx * sYaw + lz * cYaw

            val topShrink = 0.54f + 0.16f * cos(a * 1.9f - yawRad)
            val tlx = lx * topShrink + rx * 0.08f
            val tlz = lz * topShrink
            tx[k] = cx + tlx * cYaw + tlz * sYaw
            tz[k] = cz - tlx * sYaw + tlz * cYaw
            ty[k] = baseY + ry * (0.72f + 0.28f * (0.5f + 0.5f * sin(a * 2.1f + yawRad)))
        }

        // Боковые граненые скалы
        for (k in 0 until sides) {
            val kn = (k + 1) % sides
            val e1x = bx[kn] - bx[k]; val e1y = 0f; val e1z = bz[kn] - bz[k]
            val e2x = tx[k] - bx[k]; val e2y = ty[k] - baseY; val e2z = tz[k] - bz[k]
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val outDot = nx * (bx[k] - cx) + nz * (bz[k] - cz)
            if (outDot < 0f) { nx = -nx; ny = -ny; nz = -nz }
            val nl = max(1e-5f, sqrt(nx * nx + ny * ny + nz * nz))
            rockB.quadUv(
                bx[k], baseY, bz[k], 0f, 1f,
                bx[kn], baseY, bz[kn], 1f, 1f,
                tx[kn], ty[kn], tz[kn], 1f, 0f,
                tx[k], ty[k], tz[k], 0f, 0f,
                nx / nl, ny / nl, nz / nl
            )
        }
        // Верхняя неровная скальная шапка (два четырёхугольника покрывают 6-угольник)
        rockB.quadUv(
            tx[0], ty[0], tz[0], 0f, 0f,
            tx[1], ty[1], tz[1], 1f, 0f,
            tx[2], ty[2], tz[2], 1f, 1f,
            tx[3], ty[3], tz[3], 0f, 1f,
            0f, 1f, 0f
        )
        rockB.quadUv(
            tx[0], ty[0], tz[0], 0f, 0f,
            tx[3], ty[3], tz[3], 1f, 0f,
            tx[4], ty[4], tz[4], 1f, 1f,
            tx[5], ty[5], tz[5], 0f, 1f,
            0f, 1f, 0f
        )
    }
}

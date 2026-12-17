package com.example.shutoku

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Построитель второй игровой локации — японского горного перевала HAKONE TOUGE PASS:
 * - Использует ровно ту же технологию дорожного полотна (WorldMaterialType.ROAD), разметки и PBR-текстур
 *   мокрого асфальта, что и городская карта Shutoku C1, адаптированную под 3D-подъёмы, спуски и шпильки
 * - Металлические двухволновые отбойники W-beam со стойками и катафотами, каменные подпорные стены и водостоки
 * - Органичные горные скалы (MOUNTAIN_ROCK), обрывистые туманные склоны и многоярусные хвойные леса (японский кедр/сосна)
 * - Горный мост через туманное ущелье, короткий скальный тоннель, японские знаки и тёплые янтарные фонари на шпильках
 * - 360°-силуэты дальних горных хребтов, мягко растворяющихся в сумеречном сине-сером тумане
 */
object TougeBuilder {
    private const val NUM_CHUNKS = 32

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        val builders = Array(3) { Array(NUM_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(128)
        val neonLights = ArrayList<WorldPointLight>(16)

        fun lodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            builders[tier][((ch % NUM_CHUNKS) + NUM_CHUNKS) % NUM_CHUNKS][mat.id]

        val segsPerChunk = t.n / NUM_CHUNKS
        val rnd = Random(202607)

        val cliffSide = FloatArray(t.n)
        for (i in 0 until t.n) {
            val phase = i.toFloat() / t.n.toFloat()
            val raw = sin(phase * 2.0 * PI + 0.65).toFloat()
            cliffSide[i] = if (raw >= 0f) 1f else -1f
        }

        val speedSignSet = setOf(18, 150, 265, 420, 560, 725, 860)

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
            val foliageB = lodB(0, ch, WorldMaterialType.FOLIAGE)
            val foliageDet = lodB(1, ch, WorldMaterialType.FOLIAGE)
            val foliageUltra = lodB(2, ch, WorldMaterialType.FOLIAGE)

            // 1A. Основное полотно мокрого асфальта — та же система ROAD, UV и PBR-материал, что на первой карте!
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
                val shOut0 = side * (w0 + 1.05f); val shOut1 = side * (w1 + 1.05f)
                val swU0 = t.cumDist[i] / 4.5f; val swU1 = t.cumDist[i + 1] / 4.5f

                shoulderB.quadUv(
                    t.cx[i] + li * shIn0, y0 - 0.02f, t.cz[i] + lzi * shIn0, swU0, 0.0f,
                    t.cx[j] + lj * shIn1, y1 - 0.02f, t.cz[j] + lzj * shIn1, swU1, 0.0f,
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

            // 1C. Шевроны и предупреждающие знаки крутых поворотов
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
                    val mOut0 = side * (w0 + 18.0f); val mOut1 = side * (w1 + 18.0f)
                    rockB.quadUv(
                        t.cx[i] + li * wallO0, ceilY0 + 1.8f, t.cz[i] + lzi * wallO0, bU0 * 0.35f, 0f,
                        t.cx[j] + lj * wallO1, ceilY1 + 1.8f, t.cz[j] + lzj * wallO1, bU1 * 0.35f, 0f,
                        t.cx[j] + lj * mOut1, y1 - 2.0f, t.cz[j] + lzj * mOut1, bU1 * 0.35f, 1.2f,
                        t.cx[i] + li * mOut0, y0 - 2.0f, t.cz[i] + lzi * mOut0, bU0 * 0.35f, 1.2f,
                        -nInX * 0.72f, 0.69f, -nInZ * 0.72f
                    )
                }
                tunB.quadUv(
                    t.cx[i] - li * (w0 - 1.15f), ceilY0, t.cz[i] - lzi * (w0 - 1.15f), bU0, 0.0f,
                    t.cx[i] + li * (w0 - 1.15f), ceilY0, t.cz[i] + lzi * (w0 - 1.15f), bU0, 0.4f,
                    t.cx[j] + lj * (w1 - 1.15f), ceilY1, t.cz[j] + lzj * (w1 - 1.15f), bU1, 0.4f,
                    t.cx[j] - lj * (w1 - 1.15f), ceilY1, t.cz[j] - lzj * (w1 - 1.15f), bU1, 0.0f,
                    0f, -1f, 0f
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
                    val pierH = max(14f, y0 + 12f)
                    for (side in floatArrayOf(-1f, 1f)) {
                        val px = t.cx[i] + li * side * (w0 - 1.4f)
                        val pz = t.cz[i] + lzi * side * (w0 - 1.4f)
                        concB.rotatedBox(px, y0 - 1.35f - pierH * 0.5f, pz, 1.65f, pierH, 2.2f, yawSeg)
                    }
                    concB.rotatedBox(t.cx[i], y0 - 2.4f, t.cz[i], w0 * 2.0f, 1.4f, 1.8f, yawSeg)
                }
            }

            // 1F. ОРГАНИЧНЫЙ ГОРНЫЙ РЕЛЬЕФ: СКАЛЫ, СКЛОНЫ И ХВОЙНЫЕ ЛЕСА (без одинаковых коробок)
            if (!t.isBridge[i] && !t.isTunnel[i]) {
                val cSide = cliffSide[i]
                val vSide = -cSide

                val nWave0 = sin(i * 0.17f) * 2.8f + cos(i * 0.43f) * 1.4f
                val nWave1 = sin(j * 0.17f) * 2.8f + cos(j * 0.43f) * 1.4f
                val hWave0 = 13.5f + sin(i * 0.11f) * 5.0f + cos(i * 0.29f) * 2.6f
                val hWave1 = 13.5f + sin(j * 0.11f) * 5.0f + cos(j * 0.29f) * 2.6f

                val cBase0 = cSide * (w0 + 1.05f); val cBase1 = cSide * (w1 + 1.05f)
                val cMid0  = cSide * (w0 + 5.8f + nWave0 * 0.45f)
                val cMid1  = cSide * (w1 + 5.8f + nWave1 * 0.45f)
                val cTop0  = cSide * (w0 + 21.0f + nWave0)
                val cTop1  = cSide * (w1 + 21.0f + nWave1)
                val cFar0  = cSide * (w0 + 48.0f + nWave0 * 1.4f)
                val cFar1  = cSide * (w1 + 48.0f + nWave1 * 1.4f)

                val nCliffX = -li * cSide * 0.78f; val nCliffZ = -lzi * cSide * 0.78f
                val rU0 = t.cumDist[i] / 14.0f; val rU1 = t.cumDist[i + 1] / 14.0f

                rockB.quadUv(
                    t.cx[i] + li * cBase0, y0 - 0.15f, t.cz[i] + lzi * cBase0, rU0, 1.0f,
                    t.cx[j] + lj * cBase1, y1 - 0.15f, t.cz[j] + lzj * cBase1, rU1, 1.0f,
                    t.cx[j] + lj * cMid1, y1 + 6.2f + hWave1 * 0.18f, t.cz[j] + lzj * cMid1, rU1, 0.35f,
                    t.cx[i] + li * cMid0, y0 + 6.2f + hWave0 * 0.18f, t.cz[i] + lzi * cMid0, rU0, 0.35f,
                    nCliffX, 0.62f, nCliffZ
                )
                rockB.quadUv(
                    t.cx[i] + li * cMid0, y0 + 6.2f + hWave0 * 0.18f, t.cz[i] + lzi * cMid0, rU0, 0.35f,
                    t.cx[j] + lj * cMid1, y1 + 6.2f + hWave1 * 0.18f, t.cz[j] + lzj * cMid1, rU1, 0.35f,
                    t.cx[j] + lj * cTop1, y1 + hWave1 + 7.5f, t.cz[j] + lzj * cTop1, rU1, -0.8f,
                    t.cx[i] + li * cTop0, y0 + hWave0 + 7.5f, t.cz[i] + lzi * cTop0, rU0, -0.8f,
                    nCliffX * 0.62f, 0.78f, nCliffZ * 0.62f
                )
                rockDet.quadUv(
                    t.cx[i] + li * cTop0, y0 + hWave0 + 7.5f, t.cz[i] + lzi * cTop0, rU0 * 0.5f, 0.0f,
                    t.cx[j] + lj * cTop1, y1 + hWave1 + 7.5f, t.cz[j] + lzj * cTop1, rU1 * 0.5f, 0.0f,
                    t.cx[j] + lj * cFar1, y1 + hWave1 + 18.0f, t.cz[j] + lzj * cFar1, rU1 * 0.5f, -1.5f,
                    t.cx[i] + li * cFar0, y0 + hWave0 + 18.0f, t.cz[i] + lzi * cFar0, rU0 * 0.5f, -1.5f,
                    nCliffX * 0.45f, 0.89f, nCliffZ * 0.45f
                )

                val vBase0 = vSide * (w0 + 1.05f); val vBase1 = vSide * (w1 + 1.05f)
                val vRet0  = vSide * (w0 + 2.2f);  val vRet1  = vSide * (w1 + 2.2f)
                val vMid0  = vSide * (w0 + 14.5f); val vMid1  = vSide * (w1 + 14.5f)
                val vFar0  = vSide * (w0 + 42.0f); val vFar1  = vSide * (w1 + 42.0f)
                val nValX = li * vSide * 0.65f; val nValZ = lzi * vSide * 0.65f

                barrierB.quadUv(
                    t.cx[i] + li * vBase0, y0 + 0.02f, t.cz[i] + lzi * vBase0, bU0, 0f,
                    t.cx[j] + lj * vBase1, y1 + 0.02f, t.cz[j] + lzj * vBase1, bU1, 0f,
                    t.cx[j] + lj * vRet1, y1 - 2.6f, t.cz[j] + lzj * vRet1, bU1, 1f,
                    t.cx[i] + li * vRet0, y0 - 2.6f, t.cz[i] + lzi * vRet0, bU0, 1f,
                    nValX, 0.40f, nValZ
                )
                rockB.quadUv(
                    t.cx[i] + li * vRet0, y0 - 2.6f, t.cz[i] + lzi * vRet0, rU0, 0f,
                    t.cx[j] + lj * vRet1, y1 - 2.6f, t.cz[j] + lzj * vRet1, rU1, 0f,
                    t.cx[j] + lj * vMid1, y1 - 11.5f, t.cz[j] + lzj * vMid1, rU1, 1.2f,
                    t.cx[i] + li * vMid0, y0 - 11.5f, t.cz[i] + lzi * vMid0, rU0, 1.2f,
                    nValX * 0.68f, 0.73f, nValZ * 0.68f
                )
                rockDet.quadUv(
                    t.cx[i] + li * vMid0, y0 - 11.5f, t.cz[i] + lzi * vMid0, rU0 * 0.5f, 0f,
                    t.cx[j] + lj * vMid1, y1 - 11.5f, t.cz[j] + lzj * vMid1, rU1 * 0.5f, 0f,
                    t.cx[j] + lj * vFar1, y1 - 26.0f, t.cz[j] + lzj * vFar1, rU1 * 0.5f, 1.6f,
                    t.cx[i] + li * vFar0, y0 - 26.0f, t.cz[i] + lzi * vFar0, rU0 * 0.5f, 1.6f,
                    nValX * 0.50f, 0.86f, nValZ * 0.50f
                )

                // === 2. ЯПОНСКИЕ ХВОЙНЫЕ ЛЕСА (КЕДР/СОСНА РАЗНОЙ ВЫСОТЫ И ЯРУСНОСТИ + КУСТАРНИКИ) ===
                if (i % 2 == 0) {
                    val offC = w0 + 4.2f + rnd.nextFloat() * 4.5f
                    val txC = t.cx[i] + li * cSide * offC + (rnd.nextFloat() - 0.5f) * 1.4f
                    val tzC = t.cz[i] + lzi * cSide * offC + (rnd.nextFloat() - 0.5f) * 1.4f
                    val tyC = y0 + 2.8f + (offC - w0 - 2.0f) * 0.65f
                    addJapaneseCedar(foliageB, metalDet, txC, tyC, tzC, 11.5f + rnd.nextFloat() * 9.5f, 2.0f + rnd.nextFloat() * 1.35f, rnd.nextFloat() * 3.14f)

                    val offV = w0 + 4.8f + rnd.nextFloat() * 6.5f
                    val txV = t.cx[i] + li * vSide * offV + (rnd.nextFloat() - 0.5f) * 1.6f
                    val tzV = t.cz[i] + lzi * vSide * offV + (rnd.nextFloat() - 0.5f) * 1.6f
                    val tyV = y0 - 3.0f - (offV - w0 - 2.2f) * 0.62f
                    addJapaneseCedar(foliageB, metalDet, txV, tyV, tzV, 13.5f + rnd.nextFloat() * 10.5f, 2.2f + rnd.nextFloat() * 1.45f, rnd.nextFloat() * 3.14f)
                }

                if (i % 3 == 0) {
                    val offC2 = w0 + 13.5f + rnd.nextFloat() * 11.0f
                    val txC2 = t.cx[i] + li * cSide * offC2
                    val tzC2 = t.cz[i] + lzi * cSide * offC2
                    val tyC2 = y0 + 7.5f + (offC2 - w0 - 6f) * 0.52f
                    addJapaneseCedar(foliageDet, metalDet, txC2, tyC2, tzC2, 13.0f + rnd.nextFloat() * 10.0f, 2.5f + rnd.nextFloat() * 1.5f, rnd.nextFloat() * 3.14f)

                    val offV2 = w0 + 15.0f + rnd.nextFloat() * 12.0f
                    val txV2 = t.cx[i] + li * vSide * offV2
                    val tzV2 = t.cz[i] + lzi * vSide * offV2
                    val tyV2 = y0 - 9.5f - (offV2 - w0 - 12f) * 0.45f
                    addJapaneseCedar(foliageDet, metalDet, txV2, tyV2, tzV2, 16.0f + rnd.nextFloat() * 11.0f, 2.8f + rnd.nextFloat() * 1.6f, rnd.nextFloat() * 3.14f)
                }

                if (i % 4 == 1) {
                    val shOff = w0 + 1.85f + rnd.nextFloat() * 1.2f
                    val shX = t.cx[i] + li * cSide * shOff
                    val shZ = t.cz[i] + lzi * cSide * shOff
                    addRoadsideShrub(foliageUltra, shX, y0 + 0.55f, shZ, 0.9f + rnd.nextFloat() * 0.85f, rnd.nextFloat() * 3.14f)
                }
            }

            // 1G. Тёплые оранжево-янтарные дорожные фонари на шпильках и ключевых поворотах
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

        // === 3. ДАЛЬНИЕ СИЛУЭТЫ ГОРНЫХ ХРЕБТОВ НА 360° ===
        val ridgeCenterX = 210f
        val ridgeCenterZ = 120f
        val ringSpecs = arrayOf(
            floatArrayOf(580f, -24f, 75f, 155f, 48f, 11f),
            floatArrayOf(920f, -35f, 145f, 285f, 56f, 37f)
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

                val h0 = baseY + minH + (maxH - minH) * (0.5f + 0.32f * sin(a0 * 5f + seed) + 0.18f * cos(a0 * 11f + seed * 1.7f))
                val h1 = baseY + minH + (maxH - minH) * (0.5f + 0.32f * sin(a1 * 5f + seed) + 0.18f * cos(a1 * 11f + seed * 1.7f))
                val x0 = ridgeCenterX + cos(a0) * rad; val z0 = ridgeCenterZ + sin(a0) * rad
                val x1 = ridgeCenterX + cos(a1) * rad; val z1 = ridgeCenterZ + sin(a1) * rad
                val nx = -cos(am) * 0.85f; val nz = -sin(am) * 0.85f

                val footRad = rad - 135f
                val fx0 = ridgeCenterX + cos(a0) * footRad; val fz0 = ridgeCenterZ + sin(a0) * footRad
                val fx1 = ridgeCenterX + cos(a1) * footRad; val fz1 = ridgeCenterZ + sin(a1) * footRad
                ridgeB.quadUv(
                    fx0, baseY, fz0, s * 0.4f, 1.0f,
                    fx1, baseY, fz1, (s + 1) * 0.4f, 1.0f,
                    x1, h1, z1, (s + 1) * 0.4f, 0.0f,
                    x0, h0, z0, s * 0.4f, 0.0f,
                    nx, 0.52f, nz
                )
            }
        }

        // === 4. СБОРКА ЧАНКОВ С AABB ДЛЯ FRUSTUM CULLING ===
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

    /** Многоярусный японский кедр / горная сосна (суги) из 4 сужающихся ярусов хвои + ствол. */
    private fun addJapaneseCedar(
        foliageB: WorldBatchBuilder,
        trunkB: WorldBatchBuilder,
        x: Float,
        baseY: Float,
        z: Float,
        height: Float,
        baseRadius: Float,
        rotRad: Float
    ) {
        val trunkH = height * 0.42f
        trunkB.rotatedBox(x, baseY + trunkH * 0.5f, z, baseRadius * 0.16f, trunkH, baseRadius * 0.16f, rotRad)

        val tierCount = 4
        for (tier in 0 until tierCount) {
            val f0 = tier.toFloat() / tierCount
            val yBot = baseY + height * (0.18f + f0 * 0.62f)
            val yTop = baseY + height * (0.44f + f0 * 0.56f)
            val radBot = baseRadius * (1.0f - f0 * 0.66f)
            val radTop = radBot * 0.14f

            for (fin in 0 until 3) {
                val ang = rotRad + fin * 1.0472f + tier * 0.35f
                val dx = cos(ang); val dz = sin(ang)
                val nx = -dz; val nz = dx
                foliageB.quadUv(
                    x - dx * radBot, yBot, z - dz * radBot, 0f, 1f,
                    x + dx * radBot, yBot, z + dz * radBot, 1f, 1f,
                    x + dx * radTop, yTop, z + dz * radTop, 0.58f, 0f,
                    x - dx * radTop, yTop, z - dz * radTop, 0.42f, 0f,
                    nx * 0.85f, 0.52f, nz * 0.85f
                )
            }
        }
    }

    /** Придорожный горный кустарник с природным силуэтом (2 скрещённые плоскости). */
    private fun addRoadsideShrub(
        foliageB: WorldBatchBuilder,
        x: Float,
        baseY: Float,
        z: Float,
        size: Float,
        rotRad: Float
    ) {
        val h = size * 0.95f
        val r = size * 0.82f
        for (k in 0 until 2) {
            val ang = rotRad + k * 1.5708f
            val dx = cos(ang); val dz = sin(ang)
            val nx = -dz; val nz = dx
            foliageB.quadUv(
                x - dx * r, baseY, z - dz * r, 0f, 1f,
                x + dx * r, baseY, z + dz * r, 1f, 1f,
                x + dx * (r * 0.52f), baseY + h, z + dz * (r * 0.52f), 0.78f, 0f,
                x - dx * (r * 0.52f), baseY + h, z - dz * (r * 0.52f), 0.22f, 0f,
                nx * 0.75f, 0.66f, nz * 0.75f
            )
        }
    }
}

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
 * Построитель японского горного перевала HAKONE TOUGE PASS (v2.27 Single-Valued World Heightfield):
 * - ГЛАВНОЕ АРХИТЕКТУРНОЕ РЕШЕНИЕ: полностью убраны боковые вытянутые ленты вдоль поворотов,
 *   которые складывались внутрь шпилек и прорезали дорогу и деревья.
 * - Вся горная местность вокруг трассы построена как ЕДИНАЯ ОДНОЗНАЧНАЯ КАРТА ВЫСОТ H(x, z)
 *   (шаг 6 м по всей зоне [-320..664] x [-340..584], 36 чанков с frustum culling + 360° горные хребты до 1820 м).
 * - В каждой точке (x, z) существует ровно ОДНА высота земли: горы математически НЕ МОГУТ
 *   налезть на асфальт, перекрыть шпильку или прорезать кроны деревьев!
 * - Дорожное полотно 100% сохраняет геометрию, UV, разметку и PBR мокрого асфальта первой карты (WorldMaterialType.ROAD).
 * - Реалистичные круглые 3D-знаки 60, жёлтые шевроны, горный мост над ущельем, скальный тоннель и вкопанные валуны.
 */
object TougeBuilder {
    private const val NUM_ROAD_CHUNKS = 32
    private const val ROAD_GRID_CELL = 24f

    private const val HF_X_MIN = -320f
    private const val HF_Z_MIN = -340f
    private const val HF_STEP = 6.0f
    private const val HF_NX = 165
    private const val HF_NZ = 155
    private const val HF_CHUNK_GRID = 6

    class RoadSpatialGrid(val track: Track) {
        private val cells = HashMap<Long, IntArray>(512)

        init {
            val tmp = HashMap<Long, ArrayList<Int>>(512)
            for (i in 0 until track.n) {
                val gx = floor(track.cx[i] / ROAD_GRID_CELL).toInt()
                val gz = floor(track.cz[i] / ROAD_GRID_CELL).toInt()
                tmp.getOrPut(cellKey(gx, gz)) { ArrayList(6) }.add(i)
            }
            for ((k, list) in tmp) {
                val arr = IntArray(list.size)
                for (m in 0 until list.size) arr[m] = list[m]
                cells[k] = arr
            }
        }

        private fun cellKey(gx: Int, gz: Int): Long = (gx.toLong() shl 32) xor (gz.toLong() and 0xFFFFFFFFL)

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
    }

    class HeightfieldData(
        val heights: FloatArray,
        val roadDist: FloatArray,
        val roadHalfW: FloatArray,
        val overTunnel: BooleanArray
    ) {
        fun sampleBilinear(wx: Float, wz: Float): Float {
            val fx = ((wx - HF_X_MIN) / HF_STEP).coerceIn(0f, (HF_NX - 1.001f))
            val fz = ((wz - HF_Z_MIN) / HF_STEP).coerceIn(0f, (HF_NZ - 1.001f))
            val ix = fx.toInt()
            val iz = fz.toInt()
            val tx = fx - ix
            val tz = fz - iz
            val i00 = ix * HF_NZ + iz
            val i10 = (ix + 1) * HF_NZ + iz
            val i01 = ix * HF_NZ + (iz + 1)
            val i11 = (ix + 1) * HF_NZ + (iz + 1)
            val h0 = heights[i00] + (heights[i10] - heights[i00]) * tx
            val h1 = heights[i01] + (heights[i11] - heights[i01]) * tx
            return h0 + (h1 - h0) * tz
        }

        fun sampleSlope(wx: Float, wz: Float): Float {
            val hL = sampleBilinear(wx - 2.0f, wz)
            val hR = sampleBilinear(wx + 2.0f, wz)
            val hD = sampleBilinear(wx, wz - 2.0f)
            val hU = sampleBilinear(wx, wz + 2.0f)
            val gx = (hR - hL) * 0.25f
            val gz = (hU - hD) * 0.25f
            return sqrt(gx * gx + gz * gz)
        }
    }

    @Volatile
    var activeHeightfield: HeightfieldData? = null
        private set

    private fun naturalMountainField(wx: Float, wz: Float): Float {
        val r1 = 1f - abs(sin(wx * 0.0046f + wz * 0.0033f + 0.6f))
        val r2 = 1f - abs(sin(wx * 0.0088f - wz * 0.0067f + 1.8f))
        val r3 = sin(wx * 0.0175f + wz * 0.0145f - 0.5f) * 0.5f + 0.5f
        val r4 = sin(wx * 0.041f - wz * 0.036f) * 0.5f + cos(wx * 0.058f + wz * 0.049f) * 0.5f
        val distCenter = sqrt((wx - 173f) * (wx - 173f) + (wz - 117f) * (wz - 117f))
        val perimLift = max(0f, distCenter - 320f) * 0.145f
        return 18f + 36f * (r1 * r1 * 0.50f + r2 * r2 * 0.32f + r3 * 0.18f) + r4 * 2.2f + perimLift
    }

    private fun ridgedHorizonNoise(wx: Float, wz: Float): Float {
        val v1 = 1f - abs(sin(wx * 0.0042f + wz * 0.0031f + 0.5f))
        val v2 = 1f - abs(sin(wx * 0.0079f - wz * 0.0063f + 1.9f))
        val v3 = 1f - abs(cos(wx * 0.0145f + wz * 0.0121f - 0.7f))
        val v4 = 0.5f + 0.5f * sin(wx * 0.0023f - wz * 0.0029f + 2.4f)
        return v1 * v1 * 0.44f + v2 * v2 * 0.30f + v3 * 0.16f + v4 * 0.10f
    }

    private fun computeHeightfield(t: Track): HeightfieldData {
        val total = HF_NX * HF_NZ
        val heights = FloatArray(total)
        val roadDist = FloatArray(total)
        val roadHalfW = FloatArray(total)
        val overTunnel = BooleanArray(total)

        val n = t.n
        val abx = FloatArray(n)
        val abz = FloatArray(n)
        val abInvLen2 = FloatArray(n)
        for (i in 0 until n) {
            val j = if (i + 1 < n) i + 1 else 0
            val dx = t.cx[j] - t.cx[i]
            val dz = t.cz[j] - t.cz[i]
            abx[i] = dx
            abz[i] = dz
            abInvLen2[i] = 1f / max(dx * dx + dz * dz, 1e-5f)
        }

        for (ix in 0 until HF_NX) {
            val wx = HF_X_MIN + ix * HF_STEP
            val rowOff = ix * HF_NZ
            for (iz in 0 until HF_NZ) {
                val wz = HF_Z_MIN + iz * HF_STEP

                var coarseBest = 0
                var coarseD2 = Float.MAX_VALUE
                var s = 0
                while (s < n) {
                    val dx = wx - t.cx[s]
                    val dz = wz - t.cz[s]
                    val d2 = dx * dx + dz * dz
                    if (d2 < coarseD2) {
                        coarseD2 = d2
                        coarseBest = s
                    }
                    s += 6
                }

                var bestSeg = coarseBest
                var bestT = 0f
                var bestD2 = Float.MAX_VALUE
                for (off in -9..9) {
                    var i = coarseBest + off
                    if (i < 0) i += n else if (i >= n) i -= n
                    val ax = t.cx[i]; val az = t.cz[i]
                    val proj = (((wx - ax) * abx[i] + (wz - az) * abz[i]) * abInvLen2[i]).coerceIn(0f, 1f)
                    val dx = wx - (ax + abx[i] * proj)
                    val dz = wz - (az + abz[i] * proj)
                    val d2 = dx * dx + dz * dz
                    if (d2 < bestD2) {
                        bestD2 = d2
                        bestSeg = i
                        bestT = proj
                    }
                }
                if (bestD2 < 1600f) {
                    var k = 0
                    while (k < n) {
                        val ax = t.cx[k]; val az = t.cz[k]
                        val dx0 = wx - ax; val dz0 = wz - az
                        if (dx0 * dx0 + dz0 * dz0 < bestD2 + 64f) {
                            val proj = ((dx0 * abx[k] + dz0 * abz[k]) * abInvLen2[k]).coerceIn(0f, 1f)
                            val dx = wx - (ax + abx[k] * proj)
                            val dz = wz - (az + abz[k] * proj)
                            val d2 = dx * dx + dz * dz
                            if (d2 < bestD2) {
                                bestD2 = d2
                                bestSeg = k
                                bestT = proj
                            }
                        }
                        k += 2
                    }
                }

                val dist = sqrt(bestD2)
                val segNext = if (bestSeg + 1 < n) bestSeg + 1 else 0
                val roadY = t.cy[bestSeg] + (t.cy[segNext] - t.cy[bestSeg]) * bestT
                val hw = t.halfWidth[bestSeg] + (t.halfWidth[segNext] - t.halfWidth[bestSeg]) * bestT

                val dClear = dist - (hw + 4.2f)
                val tMtnRaw = (dClear / 40.0f).coerceIn(0f, 1f)
                val tMtn = tMtnRaw * tMtnRaw * (3f - 2f * tMtnRaw)

                val localHill = sin(wx * 0.014f + wz * 0.011f + 0.4f) * 14.0f +
                    cos(wx * 0.023f - wz * 0.019f + 1.2f) * 8.0f
                val mtnTarget = naturalMountainField(wx, wz)

                val maxRise = max(0f, dClear) * 0.58f
                val maxDrop = max(0f, dClear) * 0.48f
                val baseFloor = roadY - 0.35f
                val nearBlend = (dClear / 22.0f).coerceIn(0f, 1f)
                val desired = (baseFloor + localHill * nearBlend) * (1f - tMtn) + mtnTarget * tMtn
                var h = desired.coerceIn(baseFloor - maxDrop, baseFloor + maxRise)

                if (t.isBridge[bestSeg]) {
                    val distEnds = min(abs(bestSeg - 196), abs(bestSeg - 227)).toFloat()
                    val gorgeMask = (distEnds / 5.0f).coerceIn(0f, 1f) *
                        (1f - max(0f, dist - 14.0f) / 30.0f).coerceIn(0f, 1f)
                    h = h * (1f - gorgeMask) + (roadY - 16.0f) * gorgeMask
                }

                var isOverTun = false
                if (t.isTunnel[bestSeg]) {
                    val distEnds = min(abs(bestSeg - 875), abs(bestSeg - 902)).toFloat()
                    val tunOver = ((distEnds - 3.5f) / 4.5f).coerceIn(0f, 1f) *
                        (1f - dist / 26.0f).coerceIn(0f, 1f)
                    if (tunOver > 0.05f) {
                        val roofH = roadY + 9.4f * tunOver + (1f - tunOver) * (roadY - 0.35f)
                        if (roofH > h) h = roofH
                        isOverTun = true
                    }
                }

                val idx = rowOff + iz
                heights[idx] = h
                roadDist[idx] = dist
                roadHalfW[idx] = hw
                overTunnel[idx] = isOverTun
            }
        }
        return HeightfieldData(heights, roadDist, roadHalfW, overTunnel)
    }

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        val roadBuilders = Array(3) { Array(NUM_ROAD_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(128)
        val neonLights = ArrayList<WorldPointLight>(16)

        fun roadLodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            roadBuilders[tier][((ch % NUM_ROAD_CHUNKS) + NUM_ROAD_CHUNKS) % NUM_ROAD_CHUNKS][mat.id]

        val spatialGrid = RoadSpatialGrid(t)
        val hf = computeHeightfield(t)
        activeHeightfield = hf

        val segsPerChunk = t.n / NUM_ROAD_CHUNKS
        val rnd = Random(202627)
        val speedSignSet = setOf(18, 148, 265, 420, 560, 725, 858)

        for (i in 0 until t.n) {
            val ch = (i / segsPerChunk).coerceIn(0, NUM_ROAD_CHUNKS - 1)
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

            val roadB = roadLodB(0, ch, WorldMaterialType.ROAD)
            val concB = roadLodB(0, ch, WorldMaterialType.CONCRETE)
            val barrierB = roadLodB(0, ch, WorldMaterialType.BARRIER_CONCRETE)
            val metalB = roadLodB(0, ch, WorldMaterialType.DARK_METAL)
            val metalDet = roadLodB(1, ch, WorldMaterialType.DARK_METAL)
            val tunB = roadLodB(0, ch, WorldMaterialType.TUNNEL_WALL)
            val emiB = roadLodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val signB = roadLodB(0, ch, WorldMaterialType.GANTRY_SIGN)
            val shoulderB = roadLodB(0, ch, WorldMaterialType.SIDEWALK)
            val chevronB = roadLodB(0, ch, WorldMaterialType.CURVE_CHEVRON)
            val rockB = roadLodB(0, ch, WorldMaterialType.MOUNTAIN_ROCK)
            val rockDet = roadLodB(1, ch, WorldMaterialType.MOUNTAIN_ROCK)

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

            if (i == 0) {
                val markB = roadLodB(0, ch, WorldMaterialType.ROAD_MARKING)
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

            // 1B. Обочины, стыковочная кромка к карте высот и отбойники W-beam
            for (side in floatArrayOf(-1f, 1f)) {
                val nInX = -li * side; val nInZ = -lzi * side
                val shIn0 = side * w0; val shIn1 = side * w1
                val shOut0 = side * (w0 + 1.15f); val shOut1 = side * (w1 + 1.15f)
                val swU0 = t.cumDist[i] / 4.5f; val swU1 = t.cumDist[i + 1] / 4.5f

                shoulderB.quadUv(
                    t.cx[i] + li * shIn0, y0 - 0.01f, t.cz[i] + lzi * shIn0, swU0, 0.0f,
                    t.cx[j] + lj * shIn1, y1 - 0.01f, t.cz[j] + lzj * shIn1, swU1, 0.0f,
                    t.cx[j] + lj * shOut1, y1 + 0.03f, t.cz[j] + lzj * shOut1, swU1, 0.45f,
                    t.cx[i] + li * shOut0, y0 + 0.03f, t.cz[i] + lzi * shOut0, swU0, 0.45f,
                    rnx, rny, rnz
                )

                if (!t.isBridge[i] && !t.isTunnel[i]) {
                    val vOut0 = side * (w0 + 3.6f); val vOut1 = side * (w1 + 3.6f)
                    val vx0 = t.cx[i] + li * vOut0; val vz0 = t.cz[i] + lzi * vOut0
                    val vx1 = t.cx[j] + lj * vOut1; val vz1 = t.cz[j] + lzj * vOut1
                    val vy0 = min(y0 - 0.22f, hf.sampleBilinear(vx0, vz0) - 0.05f)
                    val vy1 = min(y1 - 0.22f, hf.sampleBilinear(vx1, vz1) - 0.05f)
                    rockB.quadUv(
                        t.cx[i] + li * shOut0, y0 + 0.01f, t.cz[i] + lzi * shOut0, 0f, 0f,
                        t.cx[j] + lj * shOut1, y1 + 0.01f, t.cz[j] + lzj * shOut1, 1f, 0f,
                        vx1, vy1, vz1, 1f, 1f,
                        vx0, vy0, vz0, 0f, 1f,
                        0f, 1f, 0f
                    )
                }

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

            if (i % 4 == 0) {
                val cRightX = t.cx[i] + li * (w0 + 0.21f); val cRightZ = t.cz[i] + lzi * (w0 + 0.21f)
                val cLeftX = t.cx[i] - li * (w0 + 0.21f); val cLeftZ = t.cz[i] - lzi * (w0 + 0.21f)
                val uCodeR = if (absCurv > 0.06f && outerSide > 0f) 0.45f else 0.25f
                val uCodeL = if (absCurv > 0.06f && outerSide < 0f) 0.45f else 0.25f
                emiB.emissiveBox(cRightX, y0 + 0.72f, cRightZ, 0.09f, 0.11f, 0.18f, uCodeR, yawSeg)
                emiB.emissiveBox(cLeftX, y0 + 0.72f, cLeftZ, 0.09f, 0.11f, 0.18f, uCodeL, yawSeg)
            }

            // 1C. Шевроны и знаки крутых поворотов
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

            if (!t.isTunnel[i] && !t.isBridge[i] && i in speedSignSet) {
                val sx = t.cx[i] - li * (w0 + 0.90f)
                val sz = t.cz[i] - lzi * (w0 + 0.90f)
                addRoundSpeedSign(
                    signB = signB, metalB = metalB, concB = concB,
                    poleX = sx, baseY = y0, poleZ = sz,
                    rightX = li, rightZ = lzi,
                    faceNx = -t.tx[i], faceNz = -t.tz[i],
                    yawRad = yawSeg, slotIndex = 5
                )
            }

            // 1D. Горный тоннель (чистый короб без вылетающих в дорогу крыльев!)
            if (t.isTunnel[i]) {
                val ceilY0 = y0 + 6.8f; val ceilY1 = y1 + 6.8f
                val chamfY0 = y0 + 5.0f; val chamfY1 = y1 + 5.0f
                for (side in floatArrayOf(-1f, 1f)) {
                    val nInX = -li * side; val nInZ = -lzi * side
                    val wallO0 = side * (w0 + 0.75f); val wallO1 = side * (w1 + 0.75f)
                    val topO0 = side * (w0 - 1.15f);  val topO1 = side * (w1 - 1.15f)
                    val extO0 = side * (w0 + 1.75f);  val extO1 = side * (w1 + 1.75f)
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
                    concB.quadUv(
                        t.cx[i] + li * extO0, y0 - 0.5f, t.cz[i] + lzi * extO0, bU0, 1f,
                        t.cx[j] + lj * extO1, y1 - 0.5f, t.cz[j] + lzj * extO1, bU1, 1f,
                        t.cx[j] + lj * extO1, ceilY1 + 1.2f, t.cz[j] + lzj * extO1, bU1, 0f,
                        t.cx[i] + li * extO0, ceilY0 + 1.2f, t.cz[i] + lzi * extO0, bU0, 0f,
                        -nInX, 0f, -nInZ
                    )
                }
                tunB.quadUv(
                    t.cx[i] - li * (w0 - 1.15f), ceilY0, t.cz[i] - lzi * (w0 - 1.15f), bU0, 0.0f,
                    t.cx[i] + li * (w0 - 1.15f), ceilY0, t.cz[i] + lzi * (w0 - 1.15f), bU0, 0.4f,
                    t.cx[j] + lj * (w1 - 1.15f), ceilY1, t.cz[j] + lzj * (w1 - 1.15f), bU1, 0.4f,
                    t.cx[j] - lj * (w1 - 1.15f), ceilY1, t.cz[j] - lzj * (w1 - 1.15f), bU1, 0.0f,
                    0f, -1f, 0f
                )
                concB.quadUv(
                    t.cx[i] - li * (w0 + 1.75f), ceilY0 + 1.2f, t.cz[i] - lzi * (w0 + 1.75f), bU0, 0f,
                    t.cx[i] + li * (w0 + 1.75f), ceilY0 + 1.2f, t.cz[i] + lzi * (w0 + 1.75f), bU0, 1f,
                    t.cx[j] + lj * (w1 + 1.75f), ceilY1 + 1.2f, t.cz[j] + lzj * (w1 + 1.75f), bU1, 1f,
                    t.cx[j] - lj * (w1 + 1.75f), ceilY1 + 1.2f, t.cz[j] - lzj * (w1 + 1.75f), bU1, 0f,
                    0f, 1f, 0f
                )
                if (i % 4 == 0) {
                    emiB.emissiveBox(t.cx[i], ceilY0 - 0.14f, t.cz[i], 0.46f, 0.10f, 1.8f, 0.45f, yawSeg)
                    if (i % 8 == 0) {
                        streetLamps.add(WorldPointLight(t.cx[i], ceilY0 - 0.65f, t.cz[i], 1.0f, 0.62f, 0.24f))
                    }
                }
                if (!t.isTunnel[(i + t.n - 1) % t.n] || !t.isTunnel[(i + 1) % t.n]) {
                    concB.rotatedBox(t.cx[i], ceilY0 + 1.4f, t.cz[i], (w0 + 2.4f) * 2f, 2.2f, 1.5f, yawSeg)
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
                    val pierH = max(22f, y0 + 20f)
                    for (side in floatArrayOf(-1f, 1f)) {
                        val px = t.cx[i] + li * side * (w0 - 1.4f)
                        val pz = t.cz[i] + lzi * side * (w0 - 1.4f)
                        concB.rotatedBox(px, y0 - 1.35f - pierH * 0.5f, pz, 1.65f, pierH, 2.2f, yawSeg)
                    }
                    concB.rotatedBox(t.cx[i], y0 - 2.4f, t.cz[i], w0 * 2.0f, 1.4f, 1.8f, yawSeg)
                }
            }

            // 1F. Вкопанные в карту высот 3D-валуны у подножия склонов (строго за отбойниками!)
            if (!t.isBridge[i] && !t.isTunnel[i] && i % 9 == 0) {
                for (side in floatArrayOf(-1f, 1f)) {
                    val rockLat = 4.6f + rnd.nextFloat() * 6.5f
                    val rx = t.cx[i] + li * side * (w0 + rockLat)
                    val rz = t.cz[i] + lzi * side * (w0 + rockLat)
                    val rW = 1.0f + rnd.nextFloat() * 1.3f
                    val rH = 0.65f + rnd.nextFloat() * 0.95f
                    val rD = 0.95f + rnd.nextFloat() * 1.25f
                    val gY = hf.sampleBilinear(rx, rz)
                    if (gY > y0 + 0.25f && spatialGrid.isClearOfAllRoadSegments(rx, rz, max(rW, rD) + 2.8f)) {
                        addGroundedBoulder(rockDet, hf, rx, rz, rW, rH, rD, rnd.nextFloat() * 6.28f)
                    }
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

        // === 2. ПОСТРОЕНИЕ 36 ЧАНКОВ ЕДИНОЙ ОДНОЗНАЧНОЙ КАРТЫ ВЫСОТ H(x, z) ===
        val hfBuilders = Array(HF_CHUNK_GRID * HF_CHUNK_GRID) { WorldBatchBuilder() }
        val cellsPerChunkX = (HF_NX - 1 + HF_CHUNK_GRID - 1) / HF_CHUNK_GRID
        val cellsPerChunkZ = (HF_NZ - 1 + HF_CHUNK_GRID - 1) / HF_CHUNK_GRID

        for (ix in 0 until HF_NX - 1) {
            val cX = (ix / cellsPerChunkX).coerceIn(0, HF_CHUNK_GRID - 1)
            val x0 = HF_X_MIN + ix * HF_STEP
            val x1 = x0 + HF_STEP
            val r0 = ix * HF_NZ
            val r1 = (ix + 1) * HF_NZ

            for (iz in 0 until HF_NZ - 1) {
                val cZ = (iz / cellsPerChunkZ).coerceIn(0, HF_CHUNK_GRID - 1)
                val b = hfBuilders[cX * HF_CHUNK_GRID + cZ]
                val z0 = HF_Z_MIN + iz * HF_STEP
                val z1 = z0 + HF_STEP

                val i00 = r0 + iz
                val i10 = r1 + iz
                val i11 = r1 + iz + 1
                val i01 = r0 + iz + 1

                val h00 = hf.heights[i00]
                val h10 = hf.heights[i10]
                val h11 = hf.heights[i11]
                val h01 = hf.heights[i01]

                val skipT1 = !hf.overTunnel[i00] && !hf.overTunnel[i10] && !hf.overTunnel[i11] &&
                    hf.roadDist[i00] < hf.roadHalfW[i00] - 0.5f &&
                    hf.roadDist[i10] < hf.roadHalfW[i10] - 0.5f &&
                    hf.roadDist[i11] < hf.roadHalfW[i11] - 0.5f
                if (!skipT1) {
                    val nx = (h00 - h10) / HF_STEP
                    val nz = (h10 - h11) / HF_STEP
                    val nl = sqrt(nx * nx + 1f + nz * nz)
                    b.triUv(
                        x0, h00, z0, 0f, 0f,
                        x1, h10, z0, 1f, 0f,
                        x1, h11, z1, 1f, 1f,
                        nx / nl, 1f / nl, nz / nl
                    )
                }

                val skipT2 = !hf.overTunnel[i00] && !hf.overTunnel[i11] && !hf.overTunnel[i01] &&
                    hf.roadDist[i00] < hf.roadHalfW[i00] - 0.5f &&
                    hf.roadDist[i11] < hf.roadHalfW[i11] - 0.5f &&
                    hf.roadDist[i01] < hf.roadHalfW[i01] - 0.5f
                if (!skipT2) {
                    val nx = (h01 - h11) / HF_STEP
                    val nz = (h00 - h01) / HF_STEP
                    val nl = sqrt(nx * nx + 1f + nz * nz)
                    b.triUv(
                        x0, h00, z0, 0f, 0f,
                        x1, h11, z1, 1f, 1f,
                        x0, h01, z1, 0f, 1f,
                        nx / nl, 1f / nl, nz / nl
                    )
                }
            }
        }

        // === 3. СБОРКА ВСЕХ ЧАНКОВ (32 ДОРОЖНЫХ + 36 ЧАНКОВ ГОРНОЙ КАРТЫ ВЫСОТ) ===
        val chunks = ArrayList<WorldChunk>(NUM_ROAD_CHUNKS + HF_CHUNK_GRID * HF_CHUNK_GRID)
        for (ch in 0 until NUM_ROAD_CHUNKS) {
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
                    addBuilt(roadBuilders[tier][ch][mat.id].buildBatch(mat, lodTier = tier))
                }
            }
            if (batches.isNotEmpty()) {
                chunks.add(WorldChunk(ch, batches, Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ)))
            }
        }

        for (hc in 0 until hfBuilders.size) {
            val built = hfBuilders[hc].buildBatch(WorldMaterialType.MOUNTAIN_ROCK, lodTier = 0) ?: continue
            chunks.add(WorldChunk(NUM_ROAD_CHUNKS + hc, listOf(built), built.aabb))
        }

        // === 4. ДАЛЬНЯЯ 360° ГОРНАЯ ПАНОРАМА ЗА ПРЕДЕЛАМИ КАРТЫ ВЫСОТ (r = 475..1820м) ===
        val groundMesh = buildOuterMountainHorizon(hf)

        return CityWorld(chunks, groundMesh, streetLamps, neonLights)
    }

    private fun buildOuterMountainHorizon(hf: HeightfieldData): IndexedMesh {
        val centerX = 173f
        val centerZ = 117f
        val radii = floatArrayOf(475f, 545f, 640f, 760f, 910f, 1085f, 1290f, 1540f, 1820f)
        val rings = radii.size
        val segs = 96

        val vx = Array(rings) { FloatArray(segs) }
        val vy = Array(rings) { FloatArray(segs) }
        val vz = Array(rings) { FloatArray(segs) }

        for (ri in 0 until rings) {
            val rad = radii[ri]
            for (ai in 0 until segs) {
                val ang = (ai.toFloat() / segs) * (2f * PI.toFloat())
                val wx = centerX + cos(ang) * rad
                val wz = centerZ + sin(ang) * rad
                vx[ri][ai] = wx
                vz[ri][ai] = wz
                vy[ri][ai] = if (ri == 0) {
                    hf.sampleBilinear(wx, wz) - 8.0f
                } else {
                    val rOut = rad - 475f
                    val rn = ridgedHorizonNoise(wx, wz)
                    val baseEdge = hf.sampleBilinear(wx, wz) - 4.0f
                    val peakLift = (0.165f * rOut + 0.000045f * rOut * rOut) * (0.55f + 0.90f * rn)
                    baseEdge + peakLift
                }
            }
        }

        val b = WorldBatchBuilder()
        b.quadUv(
            -2200f, -45f, -2200f, 0f, 0f,
            2200f, -45f, -2200f, 32f, 0f,
            2200f, -45f, 2200f, 32f, 32f,
            -2200f, -45f, 2200f, 0f, 32f,
            0f, 1f, 0f
        )

        for (ri in 0 until rings - 1) {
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
        concB.rotatedBox(poleX, baseY + 0.14f, poleZ, 0.24f, 0.28f, 0.24f, yawRad)
        metalB.rotatedBox(poleX, baseY + 1.38f, poleZ, 0.075f, 2.72f, 0.075f, yawRad)

        val discCenterY = baseY + 2.52f
        val discRad = 0.36f
        val frontX = poleX + faceNx * 0.068f
        val frontZ = poleZ + faceNz * 0.068f
        val backX = poleX + faceNx * 0.048f
        val backZ = poleZ + faceNz * 0.048f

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

    private fun addGroundedBoulder(
        rockB: WorldBatchBuilder,
        hf: HeightfieldData,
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

        val centerGroundY = hf.sampleBilinear(cx, cz)
        for (k in 0 until sides) {
            val a = (k.toFloat() / sides) * (2f * PI.toFloat())
            val jitter = 0.78f + 0.30f * abs(sin(a * 2.3f + yawRad * 1.7f))
            val lx = cos(a) * rx * jitter
            val lz = sin(a) * rz * jitter
            val px = cx + lx * cYaw + lz * sYaw
            val pz = cz - lx * sYaw + lz * cYaw
            val localGroundY = hf.sampleBilinear(px, pz)
            bx[k] = px
            bz[k] = pz
            by[k] = min(localGroundY, centerGroundY) - (0.85f + 0.30f * ry)

            val topShrink = 0.48f + 0.14f * cos(a * 1.9f - yawRad)
            val tlx = lx * topShrink + rx * 0.05f
            val tlz = lz * topShrink
            val tpx = cx + tlx * cYaw + tlz * sYaw
            val tpz = cz - tlx * sYaw + tlz * cYaw
            val topGroundY = hf.sampleBilinear(tpx, tpz)
            tx[k] = tpx
            tz[k] = tpz
            ty[k] = topGroundY + ry * (0.45f + 0.40f * (0.5f + 0.5f * sin(a * 2.1f + yawRad)))
        }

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
        val apexY = centerGroundY + ry * 0.90f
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

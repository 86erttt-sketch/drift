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
 * Единая поверхность перевала, 247 × 247 узла, шаг 4 м, 36 чанков.
 * Рельеф режется по проекции дорожных сегментов. Полотно берётся только из Track.
 */
object TougeBuilder {
    private const val NUM_ROAD_CHUNKS = 32
    private const val ROAD_GRID_CELL = 24f

    private const val HF_X_MIN = -320f
    private const val HF_Z_MIN = -376f
    private const val HF_STEP = 4.0f
    private const val HF_NX = 247
    private const val HF_NZ = 247
    private const val HF_CHUNK_GRID = 6

    class RoadSpatialGrid(val track: Track) {
        private val cells = HashMap<Long, IntArray>(512)
        private val setbacks = activeHeightfield?.setbacks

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
            // За краем сетки sampleBilinear ограничивает координаты. Там нет опоры для дерева.
            if (wx < HF_X_MIN + 2f || wx > HF_X_MIN + HF_STEP * (HF_NX - 1) - 2f ||
                wz < HF_Z_MIN + 2f || wz > HF_Z_MIN + HF_STEP * (HF_NZ - 1) - 2f) return false
            val gx = floor(wx / ROAD_GRID_CELL).toInt()
            val gz = floor(wz / ROAD_GRID_CELL).toInt()
            val span = if (extraMargin > 12f) 2 else 1
            for (ox in -span..span) {
                for (oz in -span..span) {
                    val bucket = cells[cellKey(gx + ox, gz + oz)] ?: continue
                    for (k in 0 until bucket.size) {
                        val seg = bucket[k]
                        val next = (seg + 1) % track.n
                        val ax = track.cx[seg]; val az = track.cz[seg]
                        val ux = track.cx[next] - ax; val uz = track.cz[next] - az
                        val f = (((wx - ax) * ux + (wz - az) * uz) / max(0.001f, ux * ux + uz * uz)).coerceIn(0f, 1f)
                        val dx = wx - ax - ux * f; val dz = wz - az - uz * f
                        val side = if (dx * track.lx(seg) + dz * track.lz(seg) < 0f) 0 else 1
                        val structure = setbacks?.get(2*seg+side) ?: 0f
                        val pad = max(structure, extraMargin)
                        val minClear = max(track.halfWidth[seg], track.halfWidth[next]) + pad
                        if (dx * dx + dz * dz < minClear * minClear) return false
                    }
                }
            }
            return true
        }
    }

    class HeightfieldData(val heights: FloatArray, internal val setbacks: FloatArray) {
        fun sampleBilinear(wx: Float, wz: Float): Float {
            val fx = ((wx - HF_X_MIN) / HF_STEP).coerceIn(0f, (HF_NX - 1).toFloat())
            val fz = ((wz - HF_Z_MIN) / HF_STEP).coerceIn(0f, (HF_NZ - 1).toFloat())
            val ix = min(fx.toInt(), HF_NX - 2)
            val iz = min(fz.toInt(), HF_NZ - 2)
            val tx = fx - ix
            val tz = fz - iz
            val i00 = ix * HF_NZ + iz
            val i10 = (ix + 1) * HF_NZ + iz
            val i01 = ix * HF_NZ + (iz + 1)
            val i11 = (ix + 1) * HF_NZ + (iz + 1)
            // Оставляем имя API для леса. Выбираем плоскость той же диагонали,
            // что и при построении меша, без расхождения корней на крутом склоне.
            return if (tx >= tz) {
                heights[i00] + (heights[i10] - heights[i00]) * tx + (heights[i11] - heights[i10]) * tz
            } else {
                heights[i00] + (heights[i01] - heights[i00]) * tz + (heights[i11] - heights[i01]) * tx
            }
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
        val fold = abs(sin(wx * 0.033f - wz * 0.018f + r4 * 0.64f))
        val crest = (1f - fold) * (1f - fold)
        val spur = abs(sin(wx * 0.074f + wz * 0.061f + 1.3f * fold))
        return 12f + 56f * (r1 * r1 * 0.50f + r2 * r2 * 0.32f + r3 * 0.18f) +
            r4 * 3.1f + perimLift + crest * (7f + 9f * r3) - spur * 3.4f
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
                        k++
                    }
                }

                val dist = sqrt(bestD2)
                val segNext = if (bestSeg + 1 < n) bestSeg + 1 else 0
                val roadY = t.cy[bestSeg] + (t.cy[segNext] - t.cy[bestSeg]) * bestT
                val hw = t.halfWidth[bestSeg] + (t.halfWidth[segNext] - t.halfWidth[bestSeg]) * bestT

                val outside = dist - hw
                val along = bestSeg + bestT
                val sign = if ((wx - t.cx[bestSeg]) * t.lx(bestSeg) +
                    (wz - t.cz[bestSeg]) * t.lz(bestSeg) >= 0f) 1f else -1f
                // Поперечный уклон меняется медленно. На соседних витках влияние
                // ближайшей дороги затухает по мере выхода к естественной породе.
                val ridge = sin(wx * 0.018f + wz * 0.013f) + 0.64f * cos(wx * 0.010f - wz * 0.029f)
                val grade = (sign * ridge * 1.32f + 0.22f).coerceIn(-0.95f, 1.38f)
                val field = naturalMountainField(wx, wz)
                val run = max(0f, outside - 4.15f)
                val terrace = abs(sin(wx * 0.185f + wz * 0.113f + ridge))
                val bench = roadY - 0.64f + run * grade + min(run * 0.16f, 1.75f) * (terrace - 0.45f)
                val fade = (run / 34f).coerceIn(0f, 1f)
                var h = bench + (field - bench) * fade * fade * (3f - 2f * fade)
                // Врезка у тоннеля. Боковые скалы поднимаются за железобетонной оболочкой.
                val bore = (min(along - 870f, 908f - along) / 6f).coerceIn(0f, 1f)
                if (bore > 0f) {
                    // У порталов оставляем место под желоб и крылья. В глубине
                    // тоннеля склоны смыкаются с внешними стенками оболочки.
                    val cover = (min(along - 876f, 902f - along) / 5f).coerceIn(0f, 1f)
                    val setback = 4.15f - 3.55f * cover * cover * (3f - 2f * cover)
                    val foot = ((outside - setback) / 5.35f).coerceIn(0f, 1f)
                    val cliff = roadY - 0.6f + foot * (11.7f + 2.4f * terrace)
                    h += max(0f, cliff - h) * bore * bore * (3f - 2f * bore)
                }
                if (t.isBridge[bestSeg]) {
                    val bank = (min(along - 196f, 228f - along) / 5f).coerceIn(0f, 1f)
                    val ravine = (1f - max(0f, outside - 4f) / 32f).coerceIn(0f, 1f)
                    val depth = bank * bank * (3f - 2f * bank) * ravine * ravine * (3f - 2f * ravine)
                    h += (-9f + 1.4f * terrace - h) * depth
                }

                // Внешний край сетки заходит под существующую панораму R=475 м.
                val border = min(min(ix, HF_NX - 1 - ix), min(iz, HF_NZ - 1 - iz))
                if (border < 3) h -= (3 - border) * 7f
                heights[rowOff + iz] = h
            }
        }
        return HeightfieldData(heights, FloatArray(2 * n))
    }

    // Четыре полуплоскости одного сегмента. Порядок в XZ тот же, что в RoadLayout.
    private class Footprint(t: Track, i: Int) {
        val x = DoubleArray(4)
        val z = DoubleArray(4)
        init {
            for (k in 0..3) {
                val s = if (k < 2) i else (i + 1) % t.n
                val tunnel = t.isTunnel[s] || t.isTunnel[(s + t.n - 1) % t.n]
                val width = t.halfWidth[s] + if (tunnel) 1.48f else 0.24f
                val d = if (k == 0 || k == 3) -width else width
                x[k] = (t.cx[s] + t.lx(s) * d).toDouble()
                z[k] = (t.cz[s] + t.lz(s) * d).toDouble()
            }
        }
        fun side(k: Int, px: Double, pz: Double): Double {
            val end = (k + 1) and 3
            return (x[end] - x[k]) * (pz - z[k]) - (z[end] - z[k]) * (px - x[k])
        }
    }

    private class Patch {
        var x = DoubleArray(12)
        var z = DoubleArray(12)
        var key = IntArray(12)
        var n = 0

        fun add(a: Double, b: Double, id: Int) {
            if (n == x.size) {
                x = x.copyOf(n * 2); z = z.copyOf(n * 2); key = key.copyOf(n * 2)
            }
            x[n] = a; z[n] = b; key[n] = id
            n++
        }
    }

    // Пересекаем треугольник с дополнением каждого дорожного четырёхугольника.
    // Храним только части за его границами. Проверка работает даже когда ни одна
    // из трёх исходных вершин не попала на дорогу.
    private class TerrainMesher(t: Track, private val hf: HeightfieldData) {
        private val cells = arrayOfNulls<ArrayList<Footprint>>(HF_NX * HF_NZ)
        private val cache = IntArray(HF_NX * HF_NZ) { -1 }
        private val pool = ArrayList<Patch>()
        private val root = Patch()
        private lateinit var batch: WorldBatchBuilder

        init {
            for (i in 0 until t.n) {
                val cut = Footprint(t, i)
                val x0 = floor((cut.x.minOrNull()!! - HF_X_MIN) / HF_STEP).toInt()
                val x1 = floor((cut.x.maxOrNull()!! - HF_X_MIN) / HF_STEP).toInt()
                val z0 = floor((cut.z.minOrNull()!! - HF_Z_MIN) / HF_STEP).toInt()
                val z1 = floor((cut.z.maxOrNull()!! - HF_Z_MIN) / HF_STEP).toInt()
                for (ix in max(0, x0)..min(HF_NX - 2, x1)) {
                    for (iz in max(0, z0)..min(HF_NZ - 2, z1)) {
                        val key = ix * HF_NZ + iz
                        val bucket = cells[key] ?: ArrayList<Footprint>(6).also { cells[key] = it }
                        bucket.add(cut)
                    }
                }
            }
        }

        private fun acquire(k: Int): Patch {
            while (pool.size <= k) pool.add(Patch())
            val p = pool[k]
            p.n = 0
            return p
        }

        private fun vertex(id: Int, x: Float, z: Float): Int {
            if (id >= 0 && cache[id] >= 0) return cache[id]
            val y = if (id >= 0) hf.heights[id] else hf.sampleBilinear(x, z)
            val dx = hf.sampleBilinear(x - 3f, z) - hf.sampleBilinear(x + 3f, z)
            val dz = hf.sampleBilinear(x, z - 3f) - hf.sampleBilinear(x, z + 3f)
            val inv = 1f / sqrt(dx * dx + dz * dz + 36f)
            val index = batch.terrainVertex(x, y, z, dx * inv, 6f * inv, dz * inv)
            if (id >= 0) cache[id] = index
            return index
        }

        private fun point(p: Patch, j: Int): Int =
            vertex(p.key[j], p.x[j].toFloat(), p.z[j].toFloat())

        private fun emit(p: Patch) {
            var a = -1
            var b = -1
            for (k in 2 until p.n) {
                val area = (p.x[k - 1] - p.x[0]) * (p.z[k] - p.z[0]) -
                    (p.z[k - 1] - p.z[0]) * (p.x[k] - p.x[0])
                if (area <= 0.000001) { b = -1; continue }
                if (a == -1) a = point(p, 0)
                if (b == -1) b = point(p, k - 1)
                val c = point(p, k)
                batch.terrainTriangle(a, b, c)
                b = c
            }
        }

        private fun subtract(poly: Patch, cuts: ArrayList<Footprint>, start: Int, depth: Int) {
            if (poly.n < 3) return
            nextCut@ for (idx in start until cuts.size) {
                val cut = cuts[idx]
                var contained = true
                for (edge in 0..3) {
                    var reaches = false
                    for (k in 0 until poly.n) {
                        val d = cut.side(edge, poly.x[k], poly.z[k])
                        if (d > 0.0) reaches = true
                        if (d < 0.0) contained = false
                    }
                    if (!reaches) continue@nextCut
                }
                if (contained) return
                var src = poly
                for (edge in 0..3) {
                    val inside = acquire(depth + (edge and 1))
                    val outside = acquire(depth + 2)
                    var prev = src.n - 1
                    var d0 = cut.side(edge, src.x[prev], src.z[prev])
                    for (k in 0 until src.n) {
                        val d1 = cut.side(edge, src.x[k], src.z[k])
                        if ((d0 < 0.0 && d1 > 0.0) || (d0 > 0.0 && d1 < 0.0)) {
                            val u = d0 / (d0 - d1)
                            val x = src.x[prev] + (src.x[k] - src.x[prev]) * u
                            val z = src.z[prev] + (src.z[k] - src.z[prev]) * u
                            inside.add(x, z, -1); outside.add(x, z, -1)
                        }
                        if (d1 >= 0.0) inside.add(src.x[k], src.z[k], src.key[k])
                        if (d1 <= 0.0) outside.add(src.x[k], src.z[k], src.key[k])
                        prev = k; d0 = d1
                    }
                    subtract(outside, cuts, idx + 1, depth + 3)
                    if (inside.n < 3) return
                    src = inside
                }
                return
            }
            emit(poly)
        }

        fun build(cx: Int, cz: Int): WorldMeshBatch? {
            batch = WorldBatchBuilder()
            val x0 = cx * (HF_NX - 1) / HF_CHUNK_GRID
            val x1 = (cx + 1) * (HF_NX - 1) / HF_CHUNK_GRID
            val z0 = cz * (HF_NZ - 1) / HF_CHUNK_GRID
            val z1 = (cz + 1) * (HF_NZ - 1) / HF_CHUNK_GRID
            for (ix in x0..x1) cache.fill(-1, ix * HF_NZ + z0, ix * HF_NZ + z1 + 1)
            for (ix in x0 until x1) for (iz in z0 until z1) {
                val a = ix * HF_NZ + iz; val b = a + HF_NZ
                val x = HF_X_MIN + ix * HF_STEP; val z = HF_Z_MIN + iz * HF_STEP
                val xEnd = x + HF_STEP; val zEnd = z + HF_STEP
                val cuts = cells[a]
                if (cuts == null) {
                    val v0 = vertex(a, x, z); val v1 = vertex(b, xEnd, z)
                    val v2 = vertex(b + 1, xEnd, zEnd); val v3 = vertex(a + 1, x, zEnd)
                    batch.terrainTriangle(v0, v1, v2)
                    batch.terrainTriangle(v0, v2, v3)
                } else {
                    root.n = 0
                    root.add(x.toDouble(), z.toDouble(), a)
                    root.add(xEnd.toDouble(), z.toDouble(), b)
                    root.add(xEnd.toDouble(), zEnd.toDouble(), b + 1)
                    subtract(root, cuts, 0, 0)
                    root.n = 1
                    root.add(xEnd.toDouble(), zEnd.toDouble(), b + 1)
                    root.add(x.toDouble(), zEnd.toDouble(), a + 1)
                    subtract(root, cuts, 0, 0)
                }
            }
            return batch.buildBatch(WorldMaterialType.MOUNTAIN_ROCK)
        }
    }

    /** Поперечники инженерных сооружений. Все размеры от фактического края Track. */
    private class PassWorks(private val t: Track, hf: HeightfieldData, private val road: RoadLayout) {
        val speedSigns = setOf(18, 148, 265, 420, 560, 725, 858)
        private val banks = FloatArray(t.n * 2)
        private val mirrors = BooleanArray(t.n)
        private val drains = BooleanArray(t.n * 2)
        private val walls = BooleanArray(t.n * 2)
        private var i = 0
        private var j = 0
        private var yaw = 0f
        private var side = 1f

        init {
            val raw = FloatArray(banks.size)
            val turns = FloatArray(t.n)
            for (s in 0 until t.n) {
                val a = (s + t.n - 3) % t.n; val b = (s + 3) % t.n
                turns[s] = abs(t.tx[a] * t.tz[b] - t.tz[a] * t.tx[b])
                if (t.isBridge[s] || t.isTunnel[s]) continue
                for (k in 0..1) {
                    val d = (2 * k - 1) * (t.halfWidth[s] + 9f)
                    val rise = hf.sampleBilinear(t.cx[s] + t.lx(s) * d, t.cz[s] + t.lz(s) * d) - t.cy[s]
                    raw[2 * s + k] = (rise * 0.72f).coerceIn(0f, 5.15f)
                }
            }
            var last = -32
            for (s in 0 until t.n) {
                if (t.isBridge[s] || t.isTunnel[s]) continue
                val prev = (s + t.n - 1) % t.n; val next = (s + 1) % t.n
                if (t.isBridge[prev] || t.isTunnel[prev] || t.isBridge[next] || t.isTunnel[next]) continue
                for (k in 0..1) {
                    var sum = 0f
                    for (m in -3..3) sum += raw[2 * ((s + t.n + m) % t.n) + k] * (4 - abs(m))
                    banks[2 * s + k] = sum / 16f
                }
                if (!t.isTunnel[(s+t.n-2)%t.n] && !t.isTunnel[(s+2)%t.n] &&
                    turns[s] > 0.30f && turns[s] >= turns[prev] && turns[s] > turns[next] && s - last >= 18) {
                    mirrors[s] = true
                    last = s
                }
            }
            for (s in 0 until t.n) {
                val portal = t.isTunnel[(s+t.n-1)%t.n] != t.isTunnel[s] ||
                    t.isTunnel[(s+1)%t.n] != t.isTunnel[s]
                if (t.isBridge[s] || t.isTunnel[s]) {
                    val margin = if (portal) 9.2f else 4f
                    hf.setbacks[2*s] = margin
                    hf.setbacks[2*s+1] = margin
                    continue
                }
                val prev = (s + t.n - 3) % t.n; val next = (s + 3) % t.n
                val outer = if (t.tx[prev] * t.tz[next] > t.tz[prev] * t.tx[next]) 1 else 0
                for (k in 0..1) {
                    val h = 2*s+k
                    val rise = max(banks[h],banks[2*((s+1)%t.n)+k])
                    walls[h] = rise > 0.84f
                    hf.setbacks[h] = when {
                        portal -> 9.2f
                        walls[h] -> 2.15f + 0.72f * rise
                        else -> 0f
                    }
                    drains[h] = walls[h] || (turns[s] > 0.12f && k != outer)
                }
            }
        }

        private fun x(s: Int, d: Float) = t.cx[s] + side * t.lx(s) * (t.halfWidth[s] + d)
        private fun z(s: Int, d: Float) = t.cz[s] + side * t.lz(s) * (t.halfWidth[s] + d)
        private fun frame(s: Int) {
            i = s; j = (s + 1) % t.n
            yaw = atan2(t.tx[i], t.tz[i])
        }
        private fun post(b: WorldBatchBuilder, d: Float, y: Float, w: Float, h: Float, depth: Float) {
            b.rotatedBox(x(i, d), t.cy[i] + y, z(i, d), w, h, depth, yaw)
        }

        private fun face(b: WorldBatchBuilder, d0: Float, y0: Float, d1: Float, y1: Float,
                         lateral: Float, up: Float, va: Float = 0f, vb: Float = 1f) {
            val u = road.station(i) / 4f; val v = road.station(i + 1) / 4f
            b.quadUv(x(i,d0), t.cy[i]+y0, z(i,d0), u,va, x(j,d0), t.cy[j]+y0, z(j,d0), v,va,
                x(j,d1), t.cy[j]+y1, z(j,d1), v,vb, x(i,d1), t.cy[i]+y1, z(i,d1), u,vb,
                t.lx(i)*side*lateral, up, t.lz(i)*side*lateral)
        }

        private fun retaining(b: WorldBatchBuilder, detail: WorldBatchBuilder, a: Float, c: Float) {
            val h0 = max(0.38f, a); val h1 = max(0.38f, c)
            val d0 = 1.02f + 0.72f * h0; val d1 = 1.02f + 0.72f * h1
            val u = t.cumDist[i]; val v = t.cumDist[i+1]
            val y = t.cy[i]; val yy = t.cy[j]
            // V от 16 — облицовка подпорной стены, UV в метрах для швов и анкеров.
            b.quadUv(x(i,1.02f),y-0.12f,z(i,1.02f),u,16f, x(j,1.02f),yy-0.12f,z(j,1.02f),v,16f,
                x(j,d1),yy+h1,z(j,d1),v,16.12f+h1, x(i,d0),y+h0,z(i,d0),u,16.12f+h0,
                -side*t.lx(i),0.72f,-side*t.lz(i))
            b.quadUv(x(i,d0),y+h0,z(i,d0),u,0f, x(j,d1),yy+h1,z(j,d1),v,0f,
                x(j,d1+0.46f),yy+h1,z(j,d1+0.46f),v,0.25f,
                x(i,d0+0.46f),y+h0,z(i,d0+0.46f),u,0.25f, 0f,1f,0f)
            // Тыльная грань уходит в грунт за оголовком.
            b.quadUv(x(i,d0+0.46f),y+h0,z(i,d0+0.46f),u,0f, x(j,d1+0.46f),yy+h1,z(j,d1+0.46f),v,0f,
                x(j,d1+0.46f),yy-1.55f,z(j,d1+0.46f),v,1f, x(i,d0+0.46f),y-1.55f,z(i,d0+0.46f),u,1f,
                side*t.lx(i),0f,side*t.lz(i))
            if (a > 1.35f) {
                detail.cable(x(i,0.97f),y,z(i,0.97f),x(i,d0-0.06f),y+h0,z(i,d0-0.06f),0.095f)
            }
        }

        private fun closeWall(b: WorldBatchBuilder, s: Int, height: Float, dir: Float) {
            val h = max(0.38f,height)
            val d = 1.02f + 0.72f*h
            val y = t.cy[s]
            val nx = dir*t.tx[s]; val nz = dir*t.tz[s]
            b.quadUv(x(s,1.02f),y-0.12f,z(s,1.02f),0f,0f, x(s,d),y+h,z(s,d),0.7f,1f,
                x(s,d+0.46f),y+h,z(s,d+0.46f),1f,1f, x(s,d+0.46f),y-1.55f,z(s,d+0.46f),1f,0f,
                nx,0f,nz)
        }

        private fun closeDrain(b: WorldBatchBuilder, s: Int, dir: Float) {
            val y = t.cy[s]
            b.quadUv(x(s,0.08f),y+0.015f,z(s,0.08f),0f,0f, x(s,0.12f),y-0.16f,z(s,0.12f),0f,0.1f,
                x(s,0.37f),y-0.16f,z(s,0.37f),0.2f,0.1f, x(s,0.41f),y+0.035f,z(s,0.41f),0.2f,0f,
                dir*t.tx[s],0f,dir*t.tz[s])
        }

        private fun reflector(b: WorldBatchBuilder, d: Float, h: Float, amber: Boolean) {
            b.emissiveBox(x(i,d),t.cy[i]+h,z(i,d),0.09f,0.115f,0.16f,
                if (amber) RoadLayout.AMBER else RoadLayout.WHITE, yaw)
        }

        fun roadside(seg: Int, outer: Float, turn: Float, verge: WorldBatchBuilder, barrier: WorldBatchBuilder,
                     metal: WorldBatchBuilder, detail: WorldBatchBuilder, hardware: WorldBatchBuilder,
                     concrete: WorldBatchBuilder, signs: WorldBatchBuilder) {
            frame(seg)
            val open = !t.isBridge[i] && !t.isTunnel[i]
            for (k in 0..1) {
                side = if (k == 0) -1f else 1f
                val a = banks[2*i+k]; val c = banks[2*j+k]
                val prev = 2*((i+t.n-1)%t.n)+k
                val next = 2*j+k
                val wall = walls[2*i+k]
                val drain = drains[2*i+k]
                if (drain) {
                    // Открытый бетонный mizo целиком за физическим краем полотна.
                    face(barrier,0f,0f,0.08f,0.015f,0f,1f)
                    face(barrier,0.08f,0.015f,0.12f,-0.16f,1f,0.25f)
                    face(metal,0.12f,-0.16f,0.37f,-0.16f,0f,1f)
                    face(barrier,0.37f,-0.16f,0.41f,0.035f,-1f,0.2f)
                    face(barrier,0.41f,0.035f,0.54f,0.035f,0f,1f)
                    face(verge,0.54f,0.035f,1.15f,0.01f,0f,1f,0.01f,0.99f)
                    if (!drains[prev]) closeDrain(barrier,i,1f)
                    if (!drains[next]) closeDrain(barrier,j,-1f)
                    if (i % 6 == 0) post(detail,0.245f,0.02f,0.40f,0.045f,0.18f)
                } else {
                    face(verge,0f,0f,1.15f,0.01f,0f,1f,0.01f,0.99f)
                }
                if (open) {
                    // Только вертикальный торец основания дороги, без боковой сетки гор.
                    val gate = t.isTunnel[j] || t.isTunnel[(i+t.n-1)%t.n]
                    val edge = if (gate) 1.61f else 1.15f
                    if (gate) face(barrier,1.15f,0.01f,edge,0.01f,0f,1f)
                    face(barrier,edge,0.01f,edge,-3.4f,1f,0f)
                    if (gate) {
                        val s = if (t.isTunnel[j]) i else j
                        val dir = if (s == i) -1f else 1f
                        val y = t.cy[s]
                        barrier.quadUv(x(s,1.15f),y+0.01f,z(s,1.15f),0f,0f, x(s,edge),y+0.01f,z(s,edge),0.25f,0f,
                            x(s,edge),y-3.4f,z(s,edge),0.25f,1f, x(s,1.15f),y-3.4f,z(s,1.15f),0f,1f,
                            dir*t.tx[s],0f,dir*t.tz[s])
                    }
                }
                if (wall) {
                    retaining(barrier,detail,a,c)
                    if (!walls[prev]) closeWall(barrier,i,a,-1f)
                    if (!walls[next]) closeWall(barrier,j,c,1f)
                    face(barrier,0.025f,0.0f,0.055f,0.115f,-1f,0.26f)
                    face(barrier,0.055f,0.115f,0.11f,0.115f,0f,1f)
                    face(barrier,0.11f,0.115f,0.08f,0.015f,1f,0f)
                } else if (t.isTunnel[i]) {
                    face(barrier,0.15f,0f,0.33f,0.90f,-1f,0.2f)
                    face(barrier,0.33f,0.90f,0.79f,0.90f,0f,1f)
                } else {
                    // Два ребра и ложбина оцинкованного W-профиля. Стойки видны и на LOW.
                    face(metal,0.29f,0.49f,0.155f,0.57f,-0.52f,-0.85f,8f,8.2f)
                    face(metal,0.155f,0.57f,0.27f,0.68f,-0.69f,0.72f,8.2f,8.5f)
                    face(metal,0.27f,0.68f,0.155f,0.79f,-0.69f,-0.72f,8.5f,8.8f)
                    face(metal,0.155f,0.79f,0.29f,0.87f,-0.52f,0.85f,8.8f,9f)
                    if (i % 2 == 0 || walls[prev] || walls[next]) {
                        if (drain) post(metal,0.35f,0.03f,0.35f,0.065f,0.18f)
                        post(metal,0.35f,0.45f,0.14f,0.97f,0.13f)
                        post(detail,0.26f,0.68f,0.105f,0.085f,0.19f)
                    }
                }
                val amber = turn > 0.06f && side == outer
                if (i % 4 == 0) {
                    if (wall) {
                        post(concrete,0.62f,0.41f,0.12f,0.82f,0.13f)
                        reflector(hardware,0.55f,0.74f,amber)
                    } else if (t.isTunnel[i]) {
                        reflector(hardware,0.28f,0.74f,amber)
                    } else reflector(hardware,0.14f,0.79f,amber)
                }
                if (open && i % 8 == 6 && !mirrors[i] && turn < 0.30f) {
                    post(concrete,0.64f,0.59f,0.115f,1.20f,0.12f)
                    post(metal,0.64f,1.06f,0.126f,0.18f,0.13f)
                    reflector(hardware,0.565f,1.06f,side == outer)
                }
                if (open && side == outer && turn > 0.105f && i % 4 == 1 && i % 15 != 0 && i !in speedSigns) {
                    val nx = -t.lx(i)*side*0.80f - t.tx[i]*0.60f
                    val nz = -t.lz(i)*side*0.80f - t.tz[i]*0.60f
                    val sx = x(i,0.78f); val sz = z(i,0.78f)
                    post(metal,0.78f,0.91f,0.08f,1.86f,0.08f)
                    metal.rotatedBox(sx,t.cy[i]+1.78f,sz,1.35f,0.74f,0.085f,atan2(nx,nz))
                    CityBuilder.addRoadSignFace(signs,sx+nx*0.055f,t.cy[i]+1.78f,sz+nz*0.055f,
                        -nz,nx,nx,nz,0.65f,0.34f,7,flip = outer > 0f)
                }
                if (mirrors[i] && side != outer) mirror(metal,concrete)
            }
        }

        // Выпуклый диск, матовый тыльник и оранжевая окантовка.
        private fun mirror(b: WorldBatchBuilder, concrete: WorldBatchBuilder) {
            val cx = x(i,0.72f); val cz = z(i,0.72f); val y = t.cy[i]+2.65f
            val nx = -t.tx[i]*0.80f - t.lx(i)*side*0.60f
            val nz = -t.tz[i]*0.80f - t.lz(i)*side*0.60f
            post(concrete,0.72f,0.13f,0.23f,0.28f,0.23f)
            b.rotatedBox(cx,y-1.32f,cz,0.086f,2.65f,0.086f,yaw,atlasU0=1400f,atlasU1=1400f)
            val r = 0.485f
            for (k in 0 until 20) {
                val a = k * 0.31415927f; val c = (k+1) * 0.31415927f
                val ca = cos(a); val sa = sin(a); val cc = cos(c); val sc = sin(c)
                val ax = cx + nz*r*ca; val az = cz - nx*r*ca
                val bx = cx + nz*r*cc; val bz = cz - nx*r*cc
                b.triUv(cx+nx*0.18f,y,cz+nz*0.18f,-20f,0f,
                    ax+nx*0.07f,y+r*sa,az+nz*0.07f,-20f+ca,sa,
                    bx+nx*0.07f,y+r*sc,bz+nz*0.07f,-20f+cc,sc,nx,0f,nz)
                b.triUv(cx,y,cz,0f,0f, ax,y+r*sa,az,0f,1f, bx,y+r*sc,bz,1f,0f,-nx,0f,-nz)
                val hood = if (sa + sc > 1f) 0.18f else 0.07f
                b.quadUv(ax,y+r*sa,az,1400f,0f, bx,y+r*sc,bz,1400f,0f,
                    bx+nx*hood,y+r*sc,bz+nz*hood,1400f,1f, ax+nx*hood,y+r*sa,az+nz*hood,1400f,1f,
                    nz*(ca+cc),sa+sc,-nx*(ca+cc))
            }
        }

        fun portal(seg: Int, dir: Float, concrete: WorldBatchBuilder, steel: WorldBatchBuilder,
                   signs: WorldBatchBuilder, glow: WorldBatchBuilder) {
            frame(seg)
            val w = t.halfWidth[i]; val y = t.cy[i]
            val tx = t.tx[i] * dir; val tz = t.tz[i] * dir
            concrete.rotatedBox(t.cx[i],y+8.01f,t.cz[i],2f*(w+2.76f),2.48f,1.86f,yaw)
            concrete.rotatedBox(t.cx[i],y+9.32f,t.cz[i],2f*(w+2.92f),0.23f,2.12f,yaw)
            steel.rotatedBox(t.cx[i]+tx*0.96f,y+6.91f,t.cz[i]+tz*0.96f,2f*(w-1.10f),0.22f,0.10f,yaw)
            for (k in -1..1 step 2) {
                side = k.toFloat()
                post(concrete,1.62f,2.78f,1.91f,8.12f,1.94f)
                post(concrete,2.90f,3.23f,1.04f,9.14f,2.42f)
                val ax = x(i,0.75f); val az = z(i,0.75f)
                val bx = x(i,-1.15f); val bz = z(i,-1.15f)
                concrete.triUv(ax+tx*0.93f,y+5.0f,az+tz*0.93f,0f,1f,
                    ax+tx*0.93f,y+6.8f,az+tz*0.93f,0f,0f,
                    bx+tx*0.93f,y+6.8f,bz+tz*0.93f,0.5f,0f,tx,0f,tz)
                steel.cable(ax+tx*0.96f,y+5.0f,az+tz*0.96f,bx+tx*0.96f,y+6.8f,bz+tz*0.96f,0.11f)
                glow.emissiveBox(x(i,1.28f)+tx,y+3.18f,z(i,1.28f)+tz,0.11f,3.98f,0.08f,0.45f,yaw)
                // Крылья уходят в склон наружу от дороги, за пределами барьера.
                val px = x(i,2.66f); val pz = z(i,2.66f)
                val qx = x(i,8.4f)+tx*1.92f; val qz = z(i,8.4f)+tz*1.92f
                concrete.quadUv(px,y-2f,pz,0f,0f, qx,y-2f,qz,1f,0f,
                    qx,y+3.82f,qz,1f,1f, px,y+8.28f,pz,0f,1.6f,tx,0f,tz)
                concrete.cable(px,y+8.27f,pz,qx,y+3.82f,qz,0.17f)
            }
            if (dir < 0f) {
                CityBuilder.addRoadSignFace(signs,t.cx[i]+tx,y+8.02f,t.cz[i]+tz,
                    t.lx(i),t.lz(i),tx,tz,2.58f,0.97f,6)
            }
        }

        fun span(seg: Int, concrete: WorldBatchBuilder, steel: WorldBatchBuilder,
                 detail: WorldBatchBuilder, glow: WorldBatchBuilder) {
            frame(seg)
            val w = t.halfWidth[i]; val y = t.cy[i]
            for (k in -1..1 step 2) {
                side = k.toFloat()
                face(steel,-1.15f,-1.33f,-1.15f,-2.54f,1f,0f)
                face(steel,-1.47f,-2.54f,-0.83f,-2.54f,0f,-1f)
                face(steel,1.04f,-1.28f,1.04f,-1.08f,1f,0f)
                if (i % 3 == 0) {
                    glow.emissiveBox(x(i,1.05f),y+1.37f,z(i,1.05f),0.16f,0.09f,0.25f,0.45f,yaw)
                }
                if (i % 2 == 0) {
                    detail.cable(x(i,-1.12f),y-2.5f,z(i,-1.12f),t.cx[i],y-1.36f,t.cz[i],0.093f)
                }
            }
            val h = w + 1.05f; val hh = t.halfWidth[j] + 1.05f
            val a = y-1.35f; val b = t.cy[j]-1.35f
            concrete.quadUv(t.cx[i]-t.lx(i)*h,a,t.cz[i]-t.lz(i)*h,0f,0f,
                t.cx[i]+t.lx(i)*h,a,t.cz[i]+t.lz(i)*h,2f,0f,
                t.cx[j]+t.lx(j)*hh,b,t.cz[j]+t.lz(j)*hh,2f,1f,
                t.cx[j]-t.lx(j)*hh,b,t.cz[j]-t.lz(j)*hh,0f,1f,0f,-1f,0f)
            if (i == 203 || i == 212 || i == 221) {
                concrete.rotatedBox(t.cx[i],y-3.20f,t.cz[i],w*2f,1.34f,2.85f,yaw)
                for (k in -1..1 step 2) {
                    side = k.toFloat()
                    val halfH = (y - 3.7f + 11f) * 0.5f
                    post(concrete,-1.60f,-3.70f-halfH,1.85f,2f*halfH,2.32f)
                    post(concrete,-1.60f,-4.06f,3.04f,0.82f,2.62f)
                    post(steel,-1.15f,-2.02f,0.88f,1.08f,1.26f)
                    post(concrete,-1.60f,-y-5.24f,3.30f,2.54f,3.55f)
                }
            }
            if (i == 196 || i == 227) {
                val s = if (i == 196) i else j
                concrete.rotatedBox(t.cx[s],t.cy[s]-5.56f,t.cz[s],2f*t.halfWidth[s]+2.3f,
                    10.95f,2.38f,atan2(t.tx[s],t.tz[s]))
            }
            if (i == 212) {
                // Отдельная плоскость воды внизу ущелья. Края скрыты в берегах.
                val ux = t.lx(i) * 49f; val uz = t.lz(i) * 49f
                val vx = t.tx[i] * 50f; val vz = t.tz[i] * 50f
                val cx = t.cx[i]; val cz = t.cz[i]
                steel.quadUv(cx-ux-vx,-5.5f,cz-uz-vz,0f,-40f, cx+ux-vx,-5.5f,cz+uz-vz,8f,-40f,
                    cx+ux+vx,-5.5f,cz+uz+vz,8f,-32f, cx-ux+vx,-5.5f,cz-uz+vz,0f,-32f,0f,1f,0f)
            }
        }
    }

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        val roadBuilders = Array(3) { Array(NUM_ROAD_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(128)
        val neonLights = ArrayList<WorldPointLight>(16)

        fun roadLodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            roadBuilders[tier][((ch % NUM_ROAD_CHUNKS) + NUM_ROAD_CHUNKS) % NUM_ROAD_CHUNKS][mat.id]

        val pavement = RoadLayout(t)
        val hf = computeHeightfield(t)
        val works = PassWorks(t, hf, pavement)
        activeHeightfield = hf
        val spatialGrid = RoadSpatialGrid(t)

        val segsPerChunk = t.n / NUM_ROAD_CHUNKS
        val rnd = Random(202627)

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
            val shoulderB = if (t.isBridge[i] || t.isTunnel[i]) concB
                            else roadLodB(0, ch, WorldMaterialType.SIDEWALK)
            val hardware = roadLodB(0, ch, WorldMaterialType.ROAD_HARDWARE)
            val rockDet = roadLodB(1, ch, WorldMaterialType.MOUNTAIN_ROCK)

            pavement.segment(i, roadB, roadLodB(0, ch, WorldMaterialType.ROAD_MARKING), hardware, rnx, rny, rnz)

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
            val outerSide = if (curv > 0f) 1f else -1f

            works.roadside(i, outerSide, absCurv, shoulderB, barrierB, metalB, metalDet, hardware, concB, signB)

            if (!t.isTunnel[i] && !t.isBridge[i] && i in works.speedSigns) {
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
                        t.cx[i] + li * extO0, y0 - 1.65f, t.cz[i] + lzi * extO0, bU0, 1f,
                        t.cx[j] + lj * extO1, y1 - 1.65f, t.cz[j] + lzj * extO1, bU1, 1f,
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
                if (i % 3 == 0) {
                    val off = if (i % 6 == 0) 2.35f else -2.35f
                    val px = t.cx[i] + li * off; val pz = t.cz[i] + lzi * off
                    metalB.rotatedBox(px,ceilY0-0.07f,pz,0.58f,0.18f,2.46f,yawSeg)
                    emiB.emissiveBox(px,ceilY0-0.19f,pz,0.38f,0.075f,2.31f,0.05f,yawSeg)
                    streetLamps.add(WorldPointLight(px,ceilY0-0.54f,pz,1.0f,0.70f,0.39f))
                }
                if (!t.isTunnel[(i+t.n-1)%t.n]) works.portal(i,-1f,concB,metalB,signB,emiB)
                if (!t.isTunnel[j]) works.portal(j,1f,concB,metalB,signB,emiB)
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
                works.span(i, concB, metalB, metalDet, emiB)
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
            val bridgeLamp = t.isBridge[i] && (i - 196) % 8 == 4
            if (!t.isTunnel[i] && i !in works.speedSigns && (bridgeLamp || (!t.isBridge[i] && (isCornerLamp || isStraightLamp)))) {
                val side = if (bridgeLamp) { if ((i / 8) % 2 == 0) 1f else -1f }
                           else if (absCurv > 0.085f) outerSide else if ((i / 28) % 2 == 0) 1f else -1f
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

        val terrain = TerrainMesher(t, hf)
        for (cx in 0 until HF_CHUNK_GRID) for (cz in 0 until HF_CHUNK_GRID) {
            val built = terrain.build(cx, cz) ?: continue
            val id = NUM_ROAD_CHUNKS + cx * HF_CHUNK_GRID + cz
            chunks.add(WorldChunk(id, listOf(built), built.aabb))
        }

        // === 4. ДАЛЬНЯЯ 360° ГОРНАЯ ПАНОРАМА ЗА ПРЕДЕЛАМИ КАРТЫ ВЫСОТ (r = 475..1790м) ===
        val groundMesh = buildOuterMountainHorizon(hf)

        return CityWorld(chunks, groundMesh, streetLamps, neonLights, pavement.portals)
    }

    // Концентрические профили разделены седловинами. Общий азимут узлов
    // сохраняет однозначность высоты и замыкает панораму без шва на 360°.
    private fun buildOuterMountainHorizon(hf: HeightfieldData): IndexedMesh {
        val radii = floatArrayOf(475f, 536f, 615f, 716f, 824f, 946f, 1128f, 1310f, 1530f, 1680f, 1790f)
        val heights = floatArrayOf(0f, 19f, 66f, 26f, 122f, 44f, 208f, 73f, 310f, 126f, 194f)
        val segments = 384
        val vx = FloatArray(radii.size * segments)
        val vy = FloatArray(vx.size)
        val vz = FloatArray(vx.size)
        val tint = FloatArray(vx.size)
        for (i in 0 until segments) {
            val a = i * (2f * PI.toFloat() / segments)
            val x = cos(a); val z = sin(a)
            val fringe = hf.sampleBilinear(173f + x*475f,117f + z*475f)
            for (r in radii.indices) {
                val k = r*segments+i
                val phase = r*1.173f
                val flank = sin(a*5f + phase + 1.24f*sin(a*3f - phase))
                val saddle = cos(a*9f - phase + 0.67f*cos(a*7f + phase))
                val variation = if (r == 0 || r == radii.lastIndex) 0f else 17f*flank + 9f*saddle
                val radius = radii[r] + variation
                val wx = 173f + radius*x; val wz = 117f + radius*z
                val stone = ridgedHorizonNoise(wx, wz)
                val fold = 1f - abs(sin(a*17f + 2.45f*flank + phase))
                val tooth = sin(a*51f + phase + 1.42f*saddle)
                val profile = 0.67f + 0.51f*stone + 0.21f*flank + 0.12f*saddle +
                    0.14f*fold*fold + 0.024f*tooth + 0.017f*sin(119f*a + phase + 3f*flank)
                vx[k] = wx
                vz[k] = wz
                vy[k] = if (r == 0) fringe - 9f else {
                    val base = if (r == 1) 0.46f*fringe + 12f else 18f
                    base + heights[r]*profile
                }
                tint[k] = (0.25f + 0.54f*stone + 0.13f*saddle + 0.07f*tooth).coerceIn(0f,1f)
            }
        }
        // Тот же батч, что и прежде. U=-2 выбирает дальний материал, V — тон склона.
        val b = WorldBatchBuilder()
        for (r in 0 until radii.lastIndex) {
            for (i in 0 until segments) {
                val j = (i+1) % segments
                val a = r*segments+i; val c = r*segments+j
                val d = a+segments; val e = c+segments
                val ux = vx[e]-vx[a]; val uy = vy[e]-vy[a]; val uz = vz[e]-vz[a]
                val wx = vx[d]-vx[c]; val wy = vy[d]-vy[c]; val wz = vz[d]-vz[c]
                val nx = uy*wz - uz*wy; val ny = uz*wx - ux*wz; val nz = ux*wy - uy*wx
                val inv = (if (ny < 0f) -1f else 1f) / max(1e-5f,sqrt(nx*nx + ny*ny + nz*nz))
                b.quadUv(vx[a],vy[a],vz[a],-2f,tint[a], vx[c],vy[c],vz[c],-2f,tint[c],
                    vx[e],vy[e],vz[e],-2f,tint[e], vx[d],vy[d],vz[d],-2f,tint[d],
                    nx*inv,ny*inv,nz*inv)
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
        val uvRad = 0.106f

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

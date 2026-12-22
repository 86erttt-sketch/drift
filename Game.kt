package com.example.shutoku

import kotlin.math.*

enum class MapId(
    val index: Int,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    SHUTOKU_CITY(
        index = 0,
        displayName = "SHUTOKU C1 NIGHT",
        shortLabel = "ГОРОД",
        subtitle = "Ночная магистраль Токио • 3.6 км"
    ),
    TOUGE_PASS(
        index = 1,
        displayName = "HAKONE TOUGE PASS",
        shortLabel = "ГОРЫ TOUGE",
        subtitle = "Японский горный перевал • Серпантин и туман"
    );

    fun next(): MapId = values()[(index + 1) % values().size]
}

object Input {
    @Volatile var left = false
    @Volatile var right = false
    @Volatile var gas = false
    @Volatile var brake = false
    @Volatile var drift = false
    @Volatile var reset = false

    fun clearAll() {
        left = false
        right = false
        gas = false
        brake = false
        drift = false
    }
}

/**
 * Переработанная 3-секционная техническая трасса Shutoku Drift (~3.62 км, 960 сегментов):
 * - Секция A (0..343): скоростная магистраль (21-23 м), вантовый мост, эстакады и длинные дуги
 * - Секция B (344..663): технический дрифт (17-19 м), 90° повороты, 2 шпильки 180° и 3-поворотная связка
 * - Секция C (664..959): сложная городская секция (18-23 м), 2 тоннеля, S-связки, двойной апекс и финальный 90°
 */
class Track {
    val n = 960
    val half = 11.5f

    var mapId: MapId = MapId.SHUTOKU_CITY
        private set
    var hasElevation: Boolean = false
        private set

    val cx = FloatArray(n)
    val cy = FloatArray(n)
    val cz = FloatArray(n)
    val tx = FloatArray(n)
    val tz = FloatArray(n)
    val halfWidth = FloatArray(n)
    val cumDist = FloatArray(n + 1)
    val section = IntArray(n)
    val isTunnel = BooleanArray(n)
    val isBridge = BooleanArray(n)
    var totalLength: Float = 0f
        private set

    private val elevTmp = FloatArray(n)

    init {
        loadMap(MapId.SHUTOKU_CITY)
    }

    fun loadMap(id: MapId) {
        mapId = id
        val ctrl: Array<FloatArray>
        val minW: Float
        val maxW: Float

        if (id == MapId.SHUTOKU_CITY) {
            hasElevation = false
            minW = 8.4f
            maxW = 11.5f
            ctrl = arrayOf(
                // СЕКЦИЯ A: Скоростная магистраль (оригинал без изменений)
                floatArrayOf(   0f,    0f, 11.5f, 0f),
                floatArrayOf(   0f,  140f, 11.5f, 0f),
                floatArrayOf(   0f,  290f, 11.5f, 0f),
                floatArrayOf(  28f,  405f, 11.5f, 0f),
                floatArrayOf( 110f,  495f, 11.5f, 0f),
                floatArrayOf( 235f,  530f, 11.5f, 0f),
                floatArrayOf( 385f,  535f, 11.5f, 0f),
                floatArrayOf( 525f,  520f, 11.5f, 0f),
                floatArrayOf( 630f,  455f, 11.0f, 0f),
                floatArrayOf( 675f,  345f, 10.4f, 0f),
                // СЕКЦИЯ B: Технический дрифт
                floatArrayOf( 675f,  245f,  9.2f, 0f),
                floatArrayOf( 655f,  198f,  8.8f, 0f),
                floatArrayOf( 600f,  188f,  8.8f, 0f),
                floatArrayOf( 500f,  188f,  8.8f, 0f),
                floatArrayOf( 454f,  166f,  8.6f, 0f),
                floatArrayOf( 454f,  118f,  8.6f, 0f),
                floatArrayOf( 502f,   98f,  8.8f, 0f),
                floatArrayOf( 585f,   96f,  8.8f, 0f),
                floatArrayOf( 632f,   72f,  8.6f, 0f),
                floatArrayOf( 630f,   22f,  8.6f, 0f),
                floatArrayOf( 582f,    0f,  8.8f, 0f),
                floatArrayOf( 500f,   -2f,  9.0f, 0f),
                floatArrayOf( 450f,  -36f,  8.8f, 0f),
                floatArrayOf( 442f,  -95f,  8.8f, 0f),
                floatArrayOf( 392f, -135f,  8.8f, 0f),
                floatArrayOf( 330f, -132f,  9.0f, 0f),
                floatArrayOf( 290f, -178f,  9.0f, 0f),
                floatArrayOf( 290f, -252f,  9.2f, 0f),
                floatArrayOf( 266f, -300f,  9.4f, 0f),
                // СЕКЦИЯ C: Сложная городская секция + 2 тоннеля
                floatArrayOf( 195f, -312f, 10.2f, 0f),
                floatArrayOf( 110f, -316f,  9.4f, 0f),
                floatArrayOf(  30f, -334f,  9.2f, 0f),
                floatArrayOf( -38f, -382f,  9.8f, 0f),
                floatArrayOf(-118f, -395f,  9.6f, 0f),
                floatArrayOf(-180f, -342f,  9.4f, 0f),
                floatArrayOf(-205f, -268f,  9.6f, 0f),
                floatArrayOf(-262f, -212f, 10.6f, 0f),
                floatArrayOf(-285f, -135f, 10.8f, 0f),
                floatArrayOf(-242f,  -68f,  9.8f, 0f),
                floatArrayOf(-175f,  -55f,  9.2f, 0f),
                floatArrayOf(-112f,  -82f,  9.2f, 0f),
                floatArrayOf( -55f, -132f,  9.5f, 0f),
                floatArrayOf(  -8f, -108f, 10.6f, 0f),
                floatArrayOf(   0f,  -56f, 11.5f, 0f)
            )
        } else {
            // HAKONE TOUGE PASS: узкий японский горный серпантин (2.74 км, 5 шпилек, S-связки, мост через ущелье, скальный тоннель, перепад высот 0.7..35 м)
            hasElevation = true
            minW = 6.2f
            maxW = 7.4f
            ctrl = arrayOf(
                // Секция A: старт на горном перевале -> подъём в S-связках -> мост через туманное ущелье
                floatArrayOf(   0f,    0f, 7.2f,  3.3f),
                floatArrayOf(   0f,   95f, 7.0f,  5.5f),
                floatArrayOf(  42f,  185f, 6.8f,  9.8f),
                floatArrayOf( 125f,  220f, 6.7f, 14.2f),
                floatArrayOf( 200f,  268f, 6.6f, 17.8f),
                floatArrayOf( 245f,  345f, 6.8f, 20.0f),
                floatArrayOf( 310f,  410f, 7.0f, 21.4f),
                floatArrayOf( 390f,  445f, 7.0f, 21.4f),
                // Секция B: 4 крутые горные шпильки, вершина перевала (35 м) и техничный спуск
                floatArrayOf( 475f,  435f, 6.8f, 23.6f),
                floatArrayOf( 512f,  380f, 6.6f, 26.2f),
                floatArrayOf( 465f,  330f, 6.5f, 28.7f),
                floatArrayOf( 375f,  308f, 6.4f, 31.1f),
                floatArrayOf( 305f,  255f, 6.4f, 33.5f),
                floatArrayOf( 295f,  185f, 6.6f, 34.9f),
                floatArrayOf( 352f,  145f, 6.6f, 34.6f),
                floatArrayOf( 435f,  155f, 6.5f, 32.9f),
                floatArrayOf( 515f,  132f, 6.6f, 30.0f),
                floatArrayOf( 535f,   68f, 6.6f, 26.8f),
                floatArrayOf( 472f,   32f, 6.5f, 24.3f),
                floatArrayOf( 385f,   35f, 6.4f, 21.4f),
                floatArrayOf( 315f,  -15f, 6.4f, 18.5f),
                floatArrayOf( 265f,  -88f, 6.4f, 15.2f),
                floatArrayOf( 285f, -162f, 6.6f, 12.3f),
                floatArrayOf( 235f, -212f, 6.6f, 10.3f),
                floatArrayOf( 162f, -188f, 6.5f,  8.5f),
                // Секция C: лесные S-связки, нижняя шпилька в долине, скальный тоннель и выход на финиш
                floatArrayOf( 105f, -125f, 6.4f,  6.5f),
                floatArrayOf(  35f, -130f, 6.4f,  4.5f),
                floatArrayOf( -40f, -175f, 6.5f,  2.7f),
                floatArrayOf(-125f, -198f, 6.7f,  1.3f),
                floatArrayOf(-188f, -155f, 6.7f,  0.7f),
                floatArrayOf(-175f,  -85f, 6.6f,  1.1f),
                floatArrayOf(-112f,  -42f, 6.8f,  1.9f),
                floatArrayOf( -48f,  -55f, 7.0f,  2.4f),
                floatArrayOf(  -4f,  -52f, 7.2f,  3.0f)
            )
        }

        val m = ctrl.size
        val samplesPerSeg = 24
        val denseCount = m * samplesPerSeg
        val dxArr = FloatArray(denseCount)
        val dzArr = FloatArray(denseCount)
        val dwArr = FloatArray(denseCount)
        val dyArr = FloatArray(denseCount)

        var dIdx = 0
        for (i in 0 until m) {
            val p0 = ctrl[(i + m - 1) % m]
            val p1 = ctrl[i]
            val p2 = ctrl[(i + 1) % m]
            val p3 = ctrl[(i + 2) % m]
            for (s in 0 until samplesPerSeg) {
                val t = s.toFloat() / samplesPerSeg
                val t2 = t * t
                val t3 = t2 * t
                dxArr[dIdx] = cr(p0[0], p1[0], p2[0], p3[0], t, t2, t3)
                dzArr[dIdx] = cr(p0[1], p1[1], p2[1], p3[1], t, t2, t3)
                dwArr[dIdx] = cr(p0[2], p1[2], p2[2], p3[2], t, t2, t3).coerceIn(minW, maxW)
                dyArr[dIdx] = if (hasElevation) cr(p0[3], p1[3], p2[3], p3[3], t, t2, t3) else 0f
                dIdx++
            }
        }

        val denseCum = FloatArray(denseCount + 1)
        for (i in 0 until denseCount) {
            val j = (i + 1) % denseCount
            denseCum[i + 1] = denseCum[i] + hypot(dxArr[j] - dxArr[i], dzArr[j] - dzArr[i])
        }
        val denseTotal = denseCum[denseCount]

        var src = 0
        for (k in 0 until n) {
            val target = (k.toFloat() / n) * denseTotal
            while (src < denseCount - 1 && denseCum[src + 1] < target) {
                src++
            }
            val segL = max(1e-6f, denseCum[src + 1] - denseCum[src])
            val f = (target - denseCum[src]) / segL
            val nxt = (src + 1) % denseCount
            cx[k] = dxArr[src] + (dxArr[nxt] - dxArr[src]) * f
            cz[k] = dzArr[src] + (dzArr[nxt] - dzArr[src]) * f
            halfWidth[k] = dwArr[src] + (dwArr[nxt] - dwArr[src]) * f
            cy[k] = if (hasElevation) dyArr[src] + (dyArr[nxt] - dyArr[src]) * f else 0f
        }

        if (hasElevation) {
            for (pass in 0 until 3) {
                for (k in 0 until n) {
                    val prev = if (k > 0) k - 1 else n - 1
                    val next = if (k + 1 < n) k + 1 else 0
                    elevTmp[k] = cy[prev] * 0.25f + cy[k] * 0.50f + cy[next] * 0.25f
                }
                System.arraycopy(elevTmp, 0, cy, 0, n)
            }
        }

        cumDist[0] = 0f
        for (i in 0 until n) {
            val p = (i + n - 1) % n
            val q = (i + 1) % n
            val dx = cx[q] - cx[p]
            val dz = cz[q] - cz[p]
            val l = max(1e-6f, sqrt(dx * dx + dz * dz))
            tx[i] = dx / l
            tz[i] = dz / l
            val j = (i + 1) % n
            cumDist[i + 1] = cumDist[i] + hypot(cx[j] - cx[i], cz[j] - cz[i])
        }
        totalLength = cumDist[n]

        if (id == MapId.SHUTOKU_CITY) {
            for (i in 0 until n) {
                section[i] = when {
                    i < 344 -> 0
                    i < 664 -> 1
                    else -> 2
                }
                isBridge[i] = i in 12..62
                isTunnel[i] = (i in 678..712) || (i in 870..896)
            }
        } else {
            for (i in 0 until n) {
                section[i] = when {
                    i < 250 -> 0
                    i < 670 -> 1
                    else -> 2
                }
                isBridge[i] = i in 196..227
                isTunnel[i] = i in 875..902
            }
        }
    }

    private fun cr(a: Float, b: Float, c: Float, d: Float, t: Float, t2: Float, t3: Float): Float {
        return 0.5f * (
            (2f * b) +
                (-a + c) * t +
                (2f * a - 5f * b + 4f * c - d) * t2 +
                (-a + 3f * b - 3f * c + d) * t3
            )
    }

    fun lx(i: Int) = tz[i]
    fun lz(i: Int) = -tx[i]

    fun surfaceHeight(x: Float, z: Float): Float {
        if (!hasElevation) return 0f
        return surfaceHeightNear(x, z, nearest(x, z))
    }

    /** Быстрый расчёт точной высоты дорожного полотна (x, z) возле сегмента hintIdx (0 на плоской городской карте). */
    fun surfaceHeightNear(x: Float, z: Float, hintIdx: Int): Float {
        if (!hasElevation) return 0f
        var bestIdx = hintIdx
        var bestT = 0f
        var bestDist2 = Float.MAX_VALUE
        for (off in -5..5) {
            var idx = hintIdx + off
            if (idx < 0) idx += n else if (idx >= n) idx -= n
            val j = if (idx + 1 < n) idx + 1 else 0
            val ax = cx[idx]; val az = cz[idx]
            val abx = cx[j] - ax; val abz = cz[j] - az
            val len2 = abx * abx + abz * abz
            val t = if (len2 > 1e-6f) (((x - ax) * abx + (z - az) * abz) / len2).coerceIn(0f, 1f) else 0f
            val dx = x - (ax + abx * t)
            val dz = z - (az + abz * t)
            val d2 = dx * dx + dz * dz
            if (d2 < bestDist2) {
                bestDist2 = d2
                bestIdx = idx
                bestT = t
            }
        }
        val j = if (bestIdx + 1 < n) bestIdx + 1 else 0
        return cy[bestIdx] + (cy[j] - cy[bestIdx]) * bestT
    }

    fun tunnelBlend(idx: Int): Float {
        if (isTunnel[idx]) {
            var distToPortal = 4
            for (k in 1..3) {
                val prev = (idx + n - k) % n
                val next = (idx + k) % n
                if (!isTunnel[prev] || !isTunnel[next]) {
                    distToPortal = k
                    break
                }
            }
            return (distToPortal / 4f).coerceIn(0f, 1f)
        }
        return 0f
    }

    fun sectionName(idx: Int): String = when (section[idx]) {
        0 -> "A"
        1 -> "B"
        else -> "C"
    }

    fun nearest(x: Float, z: Float): Int {
        var best = 0
        var bd = Float.MAX_VALUE
        for (i in 0 until n) {
            val dx = x - cx[i]
            val dz = z - cz[i]
            val d = dx * dx + dz * dz
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    fun projectOnTrack(x: Float, z: Float, hintIdx: Int, outResult: FloatArray, searchRadius: Int = 32) {
        var bestIdx = hintIdx
        var bestT = 0f
        var bestDist2 = Float.MAX_VALUE

        fun evalSegment(i: Int) {
            val j = if (i + 1 < n) i + 1 else 0
            val ax = cx[i]; val az = cz[i]
            val abx = cx[j] - ax; val abz = cz[j] - az
            val len2 = abx * abx + abz * abz
            val t = if (len2 > 1e-6f) (((x - ax) * abx + (z - az) * abz) / len2).coerceIn(0f, 1f) else 0f
            val px = ax + abx * t
            val pz = az + abz * t
            val dx = x - px
            val dz = z - pz
            val d2 = dx * dx + dz * dz
            if (d2 < bestDist2) {
                bestDist2 = d2
                bestIdx = i
                bestT = t
            }
        }

        for (off in -searchRadius..searchRadius) {
            var idx = hintIdx + off
            if (idx < 0) idx += n else if (idx >= n) idx -= n
            evalSegment(idx)
        }
        if (searchRadius < 32 && bestDist2 > 160f) {
            for (off in -32..32) {
                var idx = hintIdx + off
                if (idx < 0) idx += n else if (idx >= n) idx -= n
                evalSegment(idx)
            }
        }
        if (bestDist2 > 450f) {
            for (i in 0 until n) evalSegment(i)
        }

        val i = bestIdx
        val j = (i + 1) % n
        val px = cx[i] + (cx[j] - cx[i]) * bestT
        val pz = cz[i] + (cz[j] - cz[i]) * bestT
        val hw = halfWidth[i] + (halfWidth[j] - halfWidth[i]) * bestT

        var nlx = lx(i) + (lx(j) - lx(i)) * bestT
        var nlz = lz(i) + (lz(j) - lz(i)) * bestT
        val nl = max(1e-6f, sqrt(nlx * nlx + nlz * nlz))
        nlx /= nl
        nlz /= nl

        val signedD = (x - px) * nlx + (z - pz) * nlz

        outResult[0] = i.toFloat()
        outResult[1] = signedD
        outResult[2] = hw
        outResult[3] = nlx
        outResult[4] = nlz
    }
}

class Car(private val track: Track) {
    val physics = VehiclePhysics()

    var lap = 1
    var lapTime = 0f
    var best = 0f
    var nearestIdx = 0
    private var lastIdx = 0
    private val projBuf = FloatArray(5)

    val x: Float get() = physics.x
    val y: Float get() = physics.y
    val z: Float get() = physics.z
    val h: Float get() = physics.yaw
    val vx: Float get() = physics.vx
    val vz: Float get() = physics.vz
    val speed: Float get() = physics.speed
    val slip: Float get() = physics.tireSlipAudio
    val forwardSpeed: Float get() = physics.forwardSpeed
    val rpm: Float get() = physics.engineRpm
    val gear: Int get() = physics.gear
    val driftAngleDeg: Float get() = physics.driftAngleDeg
    val isBraking: Boolean get() = physics.isBraking
    val isReversing: Boolean get() = physics.isReversing
    val reverseThrottle: Float get() = physics.reverseThrottle
    val sectionCode: String get() = track.sectionName(nearestIdx)
    val tunnelFactor: Float get() = track.tunnelBlend(nearestIdx)
    val groundY: Float get() = track.surfaceHeightNear(x, z, nearestIdx)

    init { reset() }

    fun applyCarSpec(spec: CarSpec) {
        hullLocalX = spec.hullLocalX.copyOf()
        hullLocalZ = spec.hullLocalZ.copyOf()
        physics.applyProfile(spec.physicsProfile)
        physics.applyUnderbodyBounds(spec.underbodyLocalX, spec.underbodyLocalY, spec.underbodyLocalZ)
    }

    fun applyTechTuning(
        powerScale: Float, stiffnessScale: Float, extraSteerDeg: Float,
        lsdScale: Float, frontBrakeBiasOverride: Float
    ) {
        physics.applyTechTuning(powerScale, stiffnessScale, extraSteerDeg, lsdScale, frontBrakeBiasOverride)
    }

    fun applyWheelMounts(mounts: List<WheelMountSpec>) {
        physics.applyWheelMounts(mounts)
    }

    fun reset(gridSlot: Int = -1) {
        val segIdx = if (gridSlot >= 2) (track.n - 3) else 0
        val next2 = (segIdx + 2) % track.n
        val latOff = when (gridSlot) {
            0, 2 -> -2.25f
            1, 3 -> 2.25f
            else -> 0f
        }
        val sx = track.cx[segIdx] + track.lx(segIdx) * latOff
        val sz = track.cz[segIdx] + track.lz(segIdx) * latOff
        val startHeading = atan2(track.tx[segIdx], track.tz[segIdx])
        val startY = track.cy[segIdx]
        val segSpan = max(0.5f, abs(track.cumDist[next2] - track.cumDist[segIdx]).let { if (it > 50f) 6f else it })
        val startPitch = if (track.hasElevation) -atan2(track.cy[next2] - track.cy[segIdx], segSpan) else 0f
        physics.resetAt(sx, sz, startHeading, startY, startPitch)
        lap = 1
        lapTime = 0f
        lastIdx = segIdx
        nearestIdx = segIdx
    }

    // 6 контрольных точек периметра кузова активного автомобиля
    private var hullLocalX = CarCatalog.SKYLINE_R34.hullLocalX.copyOf()
    private var hullLocalZ = CarCatalog.SKYLINE_R34.hullLocalZ.copyOf()

    fun update(dt: Float) {
        physics.step(
            dt = dt,
            gas = Input.gas,
            brake = Input.brake,
            drift = Input.drift,
            left = Input.left,
            right = Input.right,
            surfaceHeightAt = { wx, wz -> track.surfaceHeightNear(wx, wz, nearestIdx) }
        )

        track.projectOnTrack(physics.x, physics.z, nearestIdx, projBuf, searchRadius = 5)
        val i = projBuf[0].toInt()
        nearestIdx = i
        val centerLatAbs = abs(projBuf[1])
        val centerHalfW = projBuf[2]

        // Быстрый ранний выход: если центр авто дальше 3.2 м от обоих отбойников, ни один из 6 углов кузова их не касается
        if (centerLatAbs + 3.2f >= centerHalfW) {
            val fx = sin(physics.yaw)
            val fz = cos(physics.yaw)
            val lx = fz
            val lz = -fx

            var worstPen = 0f
            var worstNx = 0f
            var worstNz = 0f
            var worstCpX = physics.x
            var worstCpZ = physics.z

            for (cIdx in 0 until 6) {
                val lhx = hullLocalX[cIdx]
                val lhz = hullLocalZ[cIdx]
                val wx = physics.x + fx * lhz + lx * lhx
                val wz = physics.z + fz * lhz + lz * lhx
                track.projectOnTrack(wx, wz, nearestIdx, projBuf, searchRadius = 3)
                val dCorner = projBuf[1]
                val hwCorner = projBuf[2] - 0.08f
                val pen = abs(dCorner) - hwCorner
                if (pen > worstPen) {
                    val s = if (dCorner > 0f) 1f else -1f
                    worstPen = pen
                    worstNx = projBuf[3] * s
                    worstNz = projBuf[4] * s
                    worstCpX = wx - worstNx * pen
                    worstCpZ = wz - worstNz * pen
                }
            }

            if (worstPen > 0f) {
                physics.resolveBarrierContact(worstNx, worstNz, worstPen, worstCpX, worstCpZ, dt)
            }
        }

        lapTime += dt
        if (lastIdx > track.n * 85 / 100 && i < track.n * 15 / 100) {
            if (best == 0f || lapTime < best) best = lapTime
            lapTime = 0f
            lap++
        }
        lastIdx = i
    }
}

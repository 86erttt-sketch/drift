package com.example.shutoku

import kotlin.math.*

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

    val cx = FloatArray(n)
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

    init {
        val ctrl = arrayOf(
            // СЕКЦИЯ A: Скоростная магистраль
            floatArrayOf(   0f,    0f, 11.5f),
            floatArrayOf(   0f,  140f, 11.5f),
            floatArrayOf(   0f,  290f, 11.5f),
            floatArrayOf(  28f,  405f, 11.5f),
            floatArrayOf( 110f,  495f, 11.5f),
            floatArrayOf( 235f,  530f, 11.5f),
            floatArrayOf( 385f,  535f, 11.5f),
            floatArrayOf( 525f,  520f, 11.5f),
            floatArrayOf( 630f,  455f, 11.0f),
            floatArrayOf( 675f,  345f, 10.4f),
            // СЕКЦИЯ B: Технический дрифт
            floatArrayOf( 675f,  245f,  9.2f),
            floatArrayOf( 655f,  198f,  8.8f),
            floatArrayOf( 600f,  188f,  8.8f),
            floatArrayOf( 500f,  188f,  8.8f),
            floatArrayOf( 454f,  166f,  8.6f),
            floatArrayOf( 454f,  118f,  8.6f),
            floatArrayOf( 502f,   98f,  8.8f),
            floatArrayOf( 585f,   96f,  8.8f),
            floatArrayOf( 632f,   72f,  8.6f),
            floatArrayOf( 630f,   22f,  8.6f),
            floatArrayOf( 582f,    0f,  8.8f),
            floatArrayOf( 500f,   -2f,  9.0f),
            floatArrayOf( 450f,  -36f,  8.8f),
            floatArrayOf( 442f,  -95f,  8.8f),
            floatArrayOf( 392f, -135f,  8.8f),
            floatArrayOf( 330f, -132f,  9.0f),
            floatArrayOf( 290f, -178f,  9.0f),
            floatArrayOf( 290f, -252f,  9.2f),
            floatArrayOf( 266f, -300f,  9.4f),
            // СЕКЦИЯ C: Сложная городская секция + 2 тоннеля
            floatArrayOf( 195f, -312f, 10.2f),
            floatArrayOf( 110f, -316f,  9.4f),
            floatArrayOf(  30f, -334f,  9.2f),
            floatArrayOf( -38f, -382f,  9.8f),
            floatArrayOf(-118f, -395f,  9.6f),
            floatArrayOf(-180f, -342f,  9.4f),
            floatArrayOf(-205f, -268f,  9.6f),
            floatArrayOf(-262f, -212f, 10.6f),
            floatArrayOf(-285f, -135f, 10.8f),
            floatArrayOf(-242f,  -68f,  9.8f),
            floatArrayOf(-175f,  -55f,  9.2f),
            floatArrayOf(-112f,  -82f,  9.2f),
            floatArrayOf( -55f, -132f,  9.5f),
            floatArrayOf(  -8f, -108f, 10.6f),
            floatArrayOf(   0f,  -56f, 11.5f)
        )

        val m = ctrl.size
        val samplesPerSeg = 24
        val denseCount = m * samplesPerSeg
        val dxArr = FloatArray(denseCount)
        val dzArr = FloatArray(denseCount)
        val dwArr = FloatArray(denseCount)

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
                dwArr[dIdx] = cr(p0[2], p1[2], p2[2], p3[2], t, t2, t3).coerceIn(8.4f, 11.5f)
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
        }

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

        for (i in 0 until n) {
            section[i] = when {
                i < 344 -> 0
                i < 664 -> 1
                else -> 2
            }
            isBridge[i] = i in 12..62
            isTunnel[i] = (i in 678..712) || (i in 870..896)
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

    fun surfaceHeight(x: Float, z: Float): Float = 0f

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

    fun projectOnTrack(x: Float, z: Float, hintIdx: Int, outResult: FloatArray) {
        var bestIdx = hintIdx
        var bestT = 0f
        var bestDist2 = Float.MAX_VALUE

        fun evalSegment(i: Int) {
            val j = (i + 1) % n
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

        for (off in -32..32) {
            evalSegment(((hintIdx + off) % n + n) % n)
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

    init { reset() }

    fun applyCarSpec(spec: CarSpec) {
        hullLocalX = spec.hullLocalX.copyOf()
        hullLocalZ = spec.hullLocalZ.copyOf()
        physics.applyProfile(spec.physicsProfile)
        physics.applyUnderbodyBounds(spec.underbodyLocalX, spec.underbodyLocalY, spec.underbodyLocalZ)
    }

    fun applyWheelMounts(mounts: List<WheelMountSpec>) {
        physics.applyWheelMounts(mounts)
    }

    fun reset() {
        val startHeading = atan2(track.tx[0], track.tz[0])
        physics.resetAt(track.cx[0], track.cz[0], startHeading)
        lap = 1
        lapTime = 0f
        lastIdx = 0
        nearestIdx = 0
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
            surfaceHeightAt = track::surfaceHeight
        )

        track.projectOnTrack(physics.x, physics.z, nearestIdx, projBuf)
        val i = projBuf[0].toInt()
        nearestIdx = i

        // Проверка столкновений ориентированного контура кузова с обоими отбойниками трассы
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
            track.projectOnTrack(wx, wz, nearestIdx, projBuf)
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

        lapTime += dt
        if (lastIdx > track.n * 85 / 100 && i < track.n * 15 / 100) {
            if (best == 0f || lapTime < best) best = lapTime
            lapTime = 0f
            lap++
        }
        lastIdx = i
    }
}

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

/** Широкая 4-полосная замкнутая трасса (23 метра шириной). */
class Track {
    val n = 480
    val half = 11.5f
    val cx = FloatArray(n)
    val cz = FloatArray(n)
    val tx = FloatArray(n)
    val tz = FloatArray(n)

    init {
        for (i in 0 until n) {
            val a = 2.0 * PI * i / n
            val r = 360.0 + 75.0 * sin(2 * a) + 34.0 * sin(3 * a + 1.0) + 14.0 * sin(5 * a + 2.0)
            cx[i] = (r * cos(a)).toFloat()
            cz[i] = (r * sin(a)).toFloat()
        }
        for (i in 0 until n) {
            val p = (i + n - 1) % n
            val q = (i + 1) % n
            val dx = cx[q] - cx[p]
            val dz = cz[q] - cz[p]
            val l = sqrt(dx * dx + dz * dz)
            tx[i] = dx / l
            tz[i] = dz / l
        }
    }

    fun lx(i: Int) = tz[i]
    fun lz(i: Int) = -tx[i]

    /** Высота дорожного полотна в точке (x, z) — точка расширения под рельеф/эстакады. */
    fun surfaceHeight(x: Float, z: Float): Float = 0f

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
}

/**
 * Контроллер автомобиля на трассе: связывает Track, круги и 4-колёсную физику VehiclePhysics.
 */
class Car(private val track: Track) {
    val physics = VehiclePhysics()

    var lap = 1
    var lapTime = 0f
    var best = 0f
    var nearestIdx = 0
    private var lastIdx = 0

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

    init { reset() }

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

        // Ограждения трассы
        val i = track.nearest(physics.x, physics.z)
        nearestIdx = i
        val tlx = track.lx(i)
        val tlz = track.lz(i)
        val d = (physics.x - track.cx[i]) * tlx + (physics.z - track.cz[i]) * tlz
        val lim = track.half - 1.05f
        if (abs(d) > lim) {
            val s = if (d > 0f) 1f else -1f
            val over = abs(d) - lim
            physics.resolveBarrierCollision(tlx * s, tlz * s, over)
        }

        // Подсчёт кругов
        lapTime += dt
        if (lastIdx > track.n * 85 / 100 && i < track.n * 15 / 100) {
            if (best == 0f || lapTime < best) best = lapTime
            lapTime = 0f
            lap++
        }
        lastIdx = i
    }
}

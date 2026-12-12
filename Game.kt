package com.example.shutoku

import kotlin.math.*

object Input {
    @Volatile var left = false
    @Volatile var right = false
    @Volatile var gas = false
    @Volatile var brake = false
    @Volatile var drift = false
    @Volatile var reset = false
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

class Car(private val track: Track) {
    var x = 0f
    var z = 0f
    var h = 0f
    var vx = 0f
    var vz = 0f
    var steer = 0f
    var slip = 0f
    var forwardSpeed = 0f
    var lap = 1
    var lapTime = 0f
    var best = 0f
    var nearestIdx = 0
    private var lastIdx = 0

    val speed: Float get() = sqrt(vx * vx + vz * vz)

    init { reset() }

    fun reset() {
        x = track.cx[0]
        z = track.cz[0]
        h = atan2(track.tx[0], track.tz[0])
        vx = 0f; vz = 0f; steer = 0f; slip = 0f; forwardSpeed = 0f
        lap = 1; lapTime = 0f; lastIdx = 0; nearestIdx = 0
    }

    fun update(dt: Float) {
        val target = (if (Input.left) 1f else 0f) - (if (Input.right) 1f else 0f)
        steer += (target - steer) * min(1f, dt * 7.5f)

        var fx = sin(h)
        var fz = cos(h)
        var vf = vx * fx + vz * fz
        val sp = abs(vf)
        val dir = if (vf >= 0f) 1f else -1f
        var yaw = steer * 1.95f * min(sp / 6f, 1f) / (1f + sp / 38f) * dir
        if (Input.drift) yaw *= 1.38f
        h += yaw * dt

        fx = sin(h)
        fz = cos(h)
        val lx = fz
        val lz = -fx
        vf = vx * fx + vz * fz
        var vl = vx * lx + vz * lz

        if (Input.gas) vf += 21f * (1f - max(vf, 0f) / 76f) * dt
        if (Input.brake) vf = if (vf > 0.5f) vf - 38f * dt else max(vf - 9f * dt, -14f)
        if (!Input.gas && !Input.brake) vf -= vf * 0.11f * dt
        if (Input.drift) vf -= vf * 0.26f * dt

        val grip = if (Input.drift) 1.55f else 9.0f / (1f + 0.012f * sp * abs(steer))
        vl *= exp(-grip * dt)

        slip = vl
        forwardSpeed = vf

        vx = fx * vf + lx * vl
        vz = fz * vf + lz * vl
        x += vx * dt
        z += vz * dt

        // ограждения с учетом широкой дороги
        val i = track.nearest(x, z)
        nearestIdx = i
        val tlx = track.lx(i)
        val tlz = track.lz(i)
        val d = (x - track.cx[i]) * tlx + (z - track.cz[i]) * tlz
        val lim = track.half - 1.0f
        if (abs(d) > lim) {
            val s = if (d > 0f) 1f else -1f
            val over = abs(d) - lim
            x -= tlx * s * over
            z -= tlz * s * over
            val vn = (vx * tlx + vz * tlz) * s
            if (vn > 0f) {
                vx -= tlx * s * vn * 1.25f
                vz -= tlz * s * vn * 1.25f
                val k = 1f - min(vn * 0.008f, 0.3f)
                vx *= k
                vz *= k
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

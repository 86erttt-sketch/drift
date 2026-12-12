package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class MeshBuilder {
    private var a = FloatArray(1 shl 16)
    private var n = 0

    private fun vert(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        c: FloatArray, e: Float, m: Float
    ) {
        if (n + 11 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = x; a[n++] = y; a[n++] = z
        a[n++] = nx; a[n++] = ny; a[n++] = nz
        a[n++] = c[0]; a[n++] = c[1]; a[n++] = c[2]
        a[n++] = e
        a[n++] = m
    }

    fun quad(p: FloatArray, nx: Float, ny: Float, nz: Float, c: FloatArray, e: Float = 0f, m: Float = 5f) {
        for (k in intArrayOf(0, 1, 2, 0, 2, 3)) {
            vert(p[k * 3], p[k * 3 + 1], p[k * 3 + 2], nx, ny, nz, c, e, m)
        }
    }

    fun box(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        c: FloatArray, e: Float = 0f, m: Float = 5f
    ) {
        val x0 = cx - sx / 2; val x1 = cx + sx / 2
        val y0 = cy - sy / 2; val y1 = cy + sy / 2
        val z0 = cz - sz / 2; val z1 = cz + sz / 2
        quad(floatArrayOf(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1), 0f, 1f, 0f, c, e, m)
        quad(floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1), 0f, -1f, 0f, c, e, m)
        quad(floatArrayOf(x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1), 1f, 0f, 0f, c, e, m)
        quad(floatArrayOf(x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1), -1f, 0f, 0f, c, e, m)
        quad(floatArrayOf(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1), 0f, 0f, 1f, c, e, m)
        quad(floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0), 0f, 0f, -1f, c, e, m)
    }

    fun wheel(cx: Float, cy: Float, cz: Float, w: Float, r: Float, c: FloatArray, rim: FloatArray) {
        val seg = 14
        for (i in 0 until seg) {
            val a0 = (i * 2 * Math.PI / seg).toFloat()
            val a1 = ((i + 1) * 2 * Math.PI / seg).toFloat()
            val y0 = cy + r * sin(a0); val z0 = cz + r * cos(a0)
            val y1 = cy + r * sin(a1); val z1 = cz + r * cos(a1)
            val am = (a0 + a1) / 2
            quad(
                floatArrayOf(cx - w / 2, y0, z0, cx + w / 2, y0, z0, cx + w / 2, y1, z1, cx - w / 2, y1, z1),
                0f, sin(am), cos(am), c, 0f, 5f
            )
            for (s in intArrayOf(-1, 1)) {
                val x = cx + s * w / 2
                quad(
                    floatArrayOf(x, cy, cz, x, y0, z0, x, y1, z1, x, y1, z1),
                    s.toFloat(), 0f, 0f, rim, 0f, 3f
                )
            }
        }
    }

    fun build(): FloatArray = a.copyOf(n)
}

class Mesh(data: FloatArray) {
    private val vao: Int
    private val count = data.size / 11

    init {
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        vao = ids[0]
        GLES30.glBindVertexArray(vao)
        val vb = IntArray(1)
        GLES30.glGenBuffers(1, vb, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vb[0])
        val fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data)
        fb.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, fb, GLES30.GL_STATIC_DRAW)
        val stride = 44
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 24)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 36)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, stride, 40)
        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, count)
    }
}

object Scene {
    private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

    fun buildWorld(t: Track): FloatArray {
        val b = MeshBuilder()
        val w = t.half
        val white = rgb(0.75f, 0.78f, 0.82f)
        val amber = rgb(0.95f, 0.68f, 0.25f)

        b.quad(
            floatArrayOf(-3000f, -0.08f, -3000f, 3000f, -0.08f, -3000f, 3000f, -0.08f, 3000f, -3000f, -0.08f, 3000f),
            0f, 1f, 0f, rgb(0.025f, 0.028f, 0.038f), 0f, 5f
        )

        for (i in 0 until t.n) {
            val j = (i + 1) % t.n
            val li = t.lx(i); val lzi = t.lz(i)
            val lj = t.lx(j); val lzj = t.lz(j)

            fun strip(o0: Float, o1: Float, y: Float, c: FloatArray, e: Float = 0f, m: Float = 0f) {
                b.quad(
                    floatArrayOf(
                        t.cx[i] + li * o0, y, t.cz[i] + lzi * o0,
                        t.cx[i] + li * o1, y, t.cz[i] + lzi * o1,
                        t.cx[j] + lj * o1, y, t.cz[j] + lzj * o1,
                        t.cx[j] + lj * o0, y, t.cz[j] + lzj * o0
                    ), 0f, 1f, 0f, c, e, m
                )
            }

            fun wall(o: Float, s: Float, c: FloatArray, hTop: Float = 0.95f, m: Float = 1f) {
                b.quad(
                    floatArrayOf(
                        t.cx[i] + li * o, 0f, t.cz[i] + lzi * o,
                        t.cx[j] + lj * o, 0f, t.cz[j] + lzj * o,
                        t.cx[j] + lj * o, hTop, t.cz[j] + lzj * o,
                        t.cx[i] + li * o, hTop, t.cz[i] + lzi * o
                    ), li * s, 0f, lzi * s, c, 0f, m
                )
            }

            strip(-w, w, 0f, rgb(0.11f, 0.115f, 0.13f), 0f, 0f)

            if (i % 8 < 4) {
                strip(w / 3 - 0.08f, w / 3 + 0.08f, 0.03f, white, 0.12f, 5f)
                strip(-w / 3 - 0.08f, -w / 3 + 0.08f, 0.03f, white, 0.12f, 5f)
            }
            strip(w - 0.42f, w - 0.24f, 0.03f, amber, 0.15f, 5f)
            strip(-w + 0.24f, -w + 0.42f, 0.03f, amber, 0.15f, 5f)
            if (i == 0) strip(-w, w, 0.04f, white, 0.3f, 5f)

            val wc = rgb(0.32f, 0.33f, 0.36f)
            wall(w + 0.25f, -1f, wc)
            wall(-w - 0.25f, 1f, wc)
            strip(w + 0.25f, w + 0.75f, 0.95f, wc, 0f, 1f)
            strip(-w - 0.75f, -w - 0.25f, 0.95f, wc, 0f, 1f)

            if (i % 6 == 0) {
                val rx = t.cx[i] + li * (w + 0.2f)
                val rz = t.cz[i] + lzi * (w + 0.2f)
                b.box(rx, 0.75f, rz, 0.12f, 0.12f, 0.12f, rgb(1f, 0.35f, 0.1f), 1.4f, 5f)
                val lx2 = t.cx[i] - li * (w + 0.2f)
                val lz2 = t.cz[i] - lzi * (w + 0.2f)
                b.box(lx2, 0.75f, lz2, 0.12f, 0.12f, 0.12f, rgb(0.95f, 0.95f, 1f), 1.2f, 5f)
            }

            if (i % 12 == 0) {
                val side = if ((i / 12) % 2 == 0) 1f else -1f
                val px = t.cx[i] + li * side * (w + 1.2f)
                val pz = t.cz[i] + lzi * side * (w + 1.2f)
                b.box(px, 3.6f, pz, 0.16f, 7.2f, 0.16f, rgb(0.14f, 0.15f, 0.18f), 0f, 1f)
                val qx = t.cx[i] + li * side * (w - 0.8f)
                val qz = t.cz[i] + lzi * side * (w - 0.8f)
                b.box(qx, 7.1f, qz, 1.4f, 0.22f, 0.5f, rgb(1f, 0.76f, 0.42f), 2.2f, 5f)
            }

            if (i % 60 == 20) {
                val p1x = t.cx[i] + li * (w + 1.1f)
                val p1z = t.cz[i] + lzi * (w + 1.1f)
                val p2x = t.cx[i] - li * (w + 1.1f)
                val p2z = t.cz[i] - lzi * (w + 1.1f)
                b.box(p1x, 3.2f, p1z, 0.35f, 6.4f, 0.35f, rgb(0.16f, 0.17f, 0.2f), 0f, 1f)
                b.box(p2x, 3.2f, p2z, 0.35f, 6.4f, 0.35f, rgb(0.16f, 0.17f, 0.2f), 0f, 1f)
                b.quad(
                    floatArrayOf(
                        p1x, 5.8f, p1z, p2x, 5.8f, p2z,
                        p2x, 6.3f, p2z, p1x, 6.3f, p1z
                    ), -t.tx[i], 0f, -t.tz[i], rgb(0.18f, 0.2f, 0.24f), 0f, 1f
                )
                val s1x = t.cx[i] + li * 3.2f
                val s1z = t.cz[i] + lzi * 3.2f
                val s2x = t.cx[i] - li * 3.2f
                val s2z = t.cz[i] - lzi * 3.2f
                b.quad(
                    floatArrayOf(
                        s1x, 5.1f, s1z, s2x, 5.1f, s2z,
                        s2x, 6.6f, s2z, s1x, 6.6f, s1z
                    ), -t.tx[i], 0f, -t.tz[i], rgb(0.05f, 0.55f, 0.28f), 0.7f, 5f
                )
            }
        }

        val rnd = Random(11)
        var placed = 0
        var tries = 0
        while (placed < 380 && tries < 4000) {
            tries++
            val x: Float
            val z: Float
            if (placed % 2 == 0) {
                val i = rnd.nextInt(t.n)
                val side = if (rnd.nextBoolean()) 1f else -1f
                val off = w + 18f + rnd.nextFloat() * 75f
                x = t.cx[i] + t.lx(i) * side * off
                z = t.cz[i] + t.lz(i) * side * off
            } else {
                x = (rnd.nextFloat() * 2f - 1f) * 850f
                z = (rnd.nextFloat() * 2f - 1f) * 850f
            }
            val bw = 12f + rnd.nextFloat() * 24f
            val bd = 12f + rnd.nextFloat() * 24f
            val need = w + 8f + 0.75f * max(bw, bd)
            var ok = true
            for (k in 0 until t.n) {
                val dx = x - t.cx[k]
                val dz = z - t.cz[k]
                if (sqrt(dx * dx + dz * dz) < need) { ok = false; break }
            }
            if (!ok) continue
            val bh = 22f + rnd.nextFloat() * rnd.nextFloat() * 110f
            val g = 0.045f + rnd.nextFloat() * 0.05f
            b.box(x, bh / 2, z, bw, bh, bd, rgb(g, g * 1.08f, g * 1.35f), 0f, 2f)

            if (rnd.nextFloat() < 0.3f) {
                val neon = when (rnd.nextInt(3)) {
                    0 -> rgb(0.95f, 0.15f, 0.35f)
                    1 -> rgb(0.15f, 0.65f, 0.95f)
                    else -> rgb(0.95f, 0.6f, 0.15f)
                }
                b.box(x, bh + 0.4f, z, bw * 0.92f, 0.7f, bd * 0.92f, neon, 1.3f, 5f)
            }
            placed++
        }
        return b.build()
    }

    fun buildCar(): FloatArray {
        val b = MeshBuilder()
        val body = rgb(0.24f, 0.09f, 0.38f)
        val dark = rgb(0.04f, 0.04f, 0.055f)
        val glass = rgb(0.05f, 0.07f, 0.11f)
        val tyre = rgb(0.025f, 0.025f, 0.03f)
        val rim = rgb(0.55f, 0.56f, 0.6f)

        b.box(0f, 0.36f, 0f, 1.78f, 0.14f, 4.58f, dark, 0f, 5f)
        b.box(0f, 0.58f, 0.05f, 1.76f, 0.44f, 4.48f, body, 0f, 3f)
        b.box(0f, 0.54f, 1.38f, 1.84f, 0.32f, 0.95f, body, 0f, 3f)
        b.box(0f, 0.54f, -1.38f, 1.86f, 0.34f, 1.0f, body, 0f, 3f)
        b.box(0f, 1.0f, -0.32f, 1.42f, 0.42f, 1.95f, glass, 0f, 4f)
        b.box(0f, 1.22f, -0.35f, 1.44f, 0.06f, 1.65f, body, 0f, 3f)
        b.box(0.92f, 0.88f, 0.35f, 0.18f, 0.1f, 0.14f, body, 0f, 3f)
        b.box(-0.92f, 0.88f, 0.35f, 0.18f, 0.1f, 0.14f, body, 0f, 3f)
        b.box(0f, 1.12f, -2.08f, 1.72f, 0.05f, 0.38f, dark, 0f, 3f)
        b.box(0.58f, 0.92f, -2.02f, 0.05f, 0.36f, 0.24f, dark, 0f, 5f)
        b.box(-0.58f, 0.92f, -2.02f, 0.05f, 0.36f, 0.24f, dark, 0f, 5f)
        b.box(-0.48f, 0.32f, -2.32f, 0.14f, 0.14f, 0.2f, rim, 0f, 3f)
        b.box(0.48f, 0.32f, -2.32f, 0.14f, 0.14f, 0.2f, rim, 0f, 3f)

        for (sx in floatArrayOf(-0.88f, 0.88f)) {
            for (sz in floatArrayOf(-1.38f, 1.38f)) {
                b.wheel(sx, 0.32f, sz, 0.27f, 0.32f, tyre, rim)
            }
        }
        b.box(0.56f, 0.66f, -2.26f, 0.52f, 0.13f, 0.06f, rgb(1f, 0.04f, 0.03f), 1.8f, 5f)
        b.box(-0.56f, 0.66f, -2.26f, 0.52f, 0.13f, 0.06f, rgb(1f, 0.04f, 0.03f), 1.8f, 5f)
        b.box(0.58f, 0.62f, 2.28f, 0.48f, 0.12f, 0.06f, rgb(0.95f, 0.97f, 1f), 2.4f, 5f)
        b.box(-0.58f, 0.62f, 2.28f, 0.48f, 0.12f, 0.06f, rgb(0.95f, 0.97f, 1f), 2.4f, 5f)
        return b.build()
    }
}

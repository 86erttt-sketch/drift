package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Вершина: pos(3) normal(3) color(3) emissive(1) = 10 float. */
class MeshBuilder {
    private var a = FloatArray(1 shl 16)
    private var n = 0

    private fun vert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, c: FloatArray, e: Float) {
        if (n + 10 > a.size) a = a.copyOf(a.size * 2)
        a[n++] = x; a[n++] = y; a[n++] = z
        a[n++] = nx; a[n++] = ny; a[n++] = nz
        a[n++] = c[0]; a[n++] = c[1]; a[n++] = c[2]
        a[n++] = e
    }

    /** p = 4 угла по кругу (12 float). */
    fun quad(p: FloatArray, nx: Float, ny: Float, nz: Float, c: FloatArray, e: Float = 0f) {
        for (k in intArrayOf(0, 1, 2, 0, 2, 3)) {
            vert(p[k * 3], p[k * 3 + 1], p[k * 3 + 2], nx, ny, nz, c, e)
        }
    }

    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, c: FloatArray, e: Float = 0f) {
        val x0 = cx - sx / 2; val x1 = cx + sx / 2
        val y0 = cy - sy / 2; val y1 = cy + sy / 2
        val z0 = cz - sz / 2; val z1 = cz + sz / 2
        quad(floatArrayOf(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1), 0f, 1f, 0f, c, e)
        quad(floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1), 0f, -1f, 0f, c, e)
        quad(floatArrayOf(x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1), 1f, 0f, 0f, c, e)
        quad(floatArrayOf(x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1), -1f, 0f, 0f, c, e)
        quad(floatArrayOf(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1), 0f, 0f, 1f, c, e)
        quad(floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0), 0f, 0f, -1f, c, e)
    }

    /** Цилиндр с осью вдоль X. */
    fun wheel(cx: Float, cy: Float, cz: Float, w: Float, r: Float, c: FloatArray, rim: FloatArray) {
        val seg = 12
        for (i in 0 until seg) {
            val a0 = (i * 2 * Math.PI / seg).toFloat()
            val a1 = ((i + 1) * 2 * Math.PI / seg).toFloat()
            val y0 = cy + r * sin(a0); val z0 = cz + r * cos(a0)
            val y1 = cy + r * sin(a1); val z1 = cz + r * cos(a1)
            val am = (a0 + a1) / 2
            quad(floatArrayOf(cx - w / 2, y0, z0, cx + w / 2, y0, z0, cx + w / 2, y1, z1, cx - w / 2, y1, z1),
                0f, sin(am), cos(am), c)
            for (s in intArrayOf(-1, 1)) {
                val x = cx + s * w / 2
                quad(floatArrayOf(x, cy, cz, x, y0, z0, x, y1, z1, x, y1, z1), s.toFloat(), 0f, 0f, rim)
            }
        }
    }

    fun build(): FloatArray = a.copyOf(n)
}

class Mesh(data: FloatArray) {
    private val vao: Int
    private val count = data.size / 10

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
        val stride = 40
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 24)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 36)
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
        val white = rgb(0.8f, 0.8f, 0.8f)

        // земля
        b.quad(floatArrayOf(-3000f, -0.05f, -3000f, 3000f, -0.05f, -3000f, 3000f, -0.05f, 3000f, -3000f, -0.05f, 3000f),
            0f, 1f, 0f, rgb(0.05f, 0.055f, 0.06f))

        for (i in 0 until t.n) {
            val j = (i + 1) % t.n
            val li = t.lx(i); val lzi = t.lz(i)
            val lj = t.lx(j); val lzj = t.lz(j)

            fun strip(o0: Float, o1: Float, y: Float, c: FloatArray) {
                b.quad(floatArrayOf(
                    t.cx[i] + li * o0, y, t.cz[i] + lzi * o0,
                    t.cx[i] + li * o1, y, t.cz[i] + lzi * o1,
                    t.cx[j] + lj * o1, y, t.cz[j] + lzj * o1,
                    t.cx[j] + lj * o0, y, t.cz[j] + lzj * o0), 0f, 1f, 0f, c)
            }

            // s = -1: левая стенка (нормаль к дороге), s = 1: правая
            fun wall(o: Float, s: Float, c: FloatArray) {
                b.quad(floatArrayOf(
                    t.cx[i] + li * o, 0f, t.cz[i] + lzi * o,
                    t.cx[j] + lj * o, 0f, t.cz[j] + lzj * o,
                    t.cx[j] + lj * o, 0.9f, t.cz[j] + lzj * o,
                    t.cx[i] + li * o, 0.9f, t.cz[i] + lzi * o), li * s, 0f, lzi * s, c)
            }

            // асфальт
            val sh = if ((i / 3) % 2 == 0) 0.17f else 0.155f
            strip(-w, w, 0f, rgb(sh, sh, sh * 1.08f))

            // разметка
            if (i % 8 < 4) {
                strip(w / 3 - 0.08f, w / 3 + 0.08f, 0.04f, white)
                strip(-w / 3 - 0.08f, -w / 3 + 0.08f, 0.04f, white)
            }
            strip(w - 0.45f, w - 0.25f, 0.04f, white)
            strip(-w + 0.25f, -w + 0.45f, 0.04f, white)
            if (i == 0) strip(-w, w, 0.05f, white)

            // ограждения
            val wc = if ((i / 6) % 2 == 0) rgb(0.45f, 0.45f, 0.48f) else rgb(0.55f, 0.55f, 0.58f)
            wall(w + 0.3f, -1f, wc)
            wall(-w - 0.3f, 1f, wc)
            strip(w + 0.3f, w + 0.7f, 0.9f, wc)
            strip(-w - 0.7f, -w - 0.3f, 0.9f, wc)

            // фонари
            if (i % 10 == 0) {
                val side = if ((i / 10) % 2 == 0) 1f else -1f
                val px = t.cx[i] + li * side * (w + 1.5f)
                val pz = t.cz[i] + lzi * side * (w + 1.5f)
                b.box(px, 3.5f, pz, 0.18f, 7f, 0.18f, rgb(0.2f, 0.2f, 0.22f))
                val qx = t.cx[i] + li * side * (w - 0.5f)
                val qz = t.cz[i] + lzi * side * (w - 0.5f)
                b.box(qx, 7f, qz, 1.2f, 0.25f, 0.6f, rgb(1f, 0.8f, 0.5f), 2f)
            }
        }

        // здания
        val rnd = Random(7)
        var placed = 0
        var tries = 0
        while (placed < 320 && tries < 3000) {
            tries++
            val x: Float
            val z: Float
            if (placed % 2 == 0) {
                val i = rnd.nextInt(t.n)
                val side = if (rnd.nextBoolean()) 1f else -1f
                val off = w + 22f + rnd.nextFloat() * 70f
                x = t.cx[i] + t.lx(i) * side * off
                z = t.cz[i] + t.lz(i) * side * off
            } else {
                x = (rnd.nextFloat() * 2f - 1f) * 800f
                z = (rnd.nextFloat() * 2f - 1f) * 800f
            }
            val bw = 12f + rnd.nextFloat() * 22f
            val bd = 12f + rnd.nextFloat() * 22f
            val need = w + 8f + 0.75f * max(bw, bd)
            var ok = true
            for (k in 0 until t.n) {
                val dx = x - t.cx[k]
                val dz = z - t.cz[k]
                if (sqrt(dx * dx + dz * dz) < need) { ok = false; break }
            }
            if (!ok) continue
            val bh = 18f + rnd.nextFloat() * rnd.nextFloat() * 90f
            val g = 0.06f + rnd.nextFloat() * 0.06f
            b.box(x, bh / 2, z, bw, bh, bd, rgb(g, g * 1.05f, g * 1.3f))
            for (k in 0 until 4) {
                val y = 4f + rnd.nextFloat() * (bh - 6f)
                val warm = rnd.nextBoolean()
                b.box(x, y, z, bw + 0.3f, 1f, bd + 0.3f,
                    if (warm) rgb(1f, 0.85f, 0.55f) else rgb(0.5f, 0.9f, 1f), 1f)
            }
            placed++
        }
        return b.build()
    }

    /** Машина: +Z вперёд, +X влево. Длина ~4.5 м. */
    fun buildCar(): FloatArray {
        val b = MeshBuilder()
        val body = rgb(0.32f, 0.12f, 0.45f)
        val dark = rgb(0.05f, 0.05f, 0.07f)
        val glass = rgb(0.08f, 0.1f, 0.14f)
        val tyre = rgb(0.03f, 0.03f, 0.035f)
        val rim = rgb(0.5f, 0.5f, 0.55f)

        b.box(0f, 0.6f, 0f, 1.72f, 0.5f, 4.5f, body)
        b.box(0f, 0.4f, 0f, 1.7f, 0.12f, 4.55f, dark)
        b.box(0f, 1.05f, -0.35f, 1.45f, 0.42f, 2.0f, glass)
        b.box(0f, 1.28f, -0.35f, 1.5f, 0.06f, 1.7f, body)
        b.box(0f, 1.15f, -2.05f, 1.6f, 0.05f, 0.45f, dark)
        b.box(0.55f, 0.95f, -2.0f, 0.06f, 0.3f, 0.3f, dark)
        b.box(-0.55f, 0.95f, -2.0f, 0.06f, 0.3f, 0.3f, dark)

        for (sx in floatArrayOf(-0.88f, 0.88f)) {
            for (sz in floatArrayOf(-1.4f, 1.4f)) {
                b.wheel(sx, 0.32f, sz, 0.26f, 0.32f, tyre, rim)
            }
        }
        // задние фонари
        b.box(0.58f, 0.7f, -2.27f, 0.5f, 0.14f, 0.05f, rgb(1f, 0.05f, 0.03f), 1.2f)
        b.box(-0.58f, 0.7f, -2.27f, 0.5f, 0.14f, 0.05f, rgb(1f, 0.05f, 0.03f), 1.2f)
        // фары
        b.box(0.58f, 0.68f, 2.27f, 0.5f, 0.14f, 0.05f, rgb(1f, 0.95f, 0.8f), 2f)
        b.box(-0.58f, 0.68f, 2.27f, 0.5f, 0.14f, 0.05f, rgb(1f, 0.95f, 0.8f), 2f)
        return b.build()
    }
}

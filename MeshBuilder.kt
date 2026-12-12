package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Вершина: pos(3) normal(3) color(3) emissive(1) matId(1) = 11 float.
 * matId:
 *  0 = мокрый асфальт
 *  1 = бетон / отбойники / опоры
 *  2 = стеклянный небоскреб (офисный фасад)
 *  3 = кузов авто (металлик + лак)
 *  4 = тонированное стекло авто
 *  5 = прочее / резина / светящиеся элементы
 *  6 = жилая/бетонная многоэтажка с окнами и балконами
 *  7 = мигающий авиационный маячок на крыше
 */
class MeshBuilder {
    private var a = FloatArray(1 shl 17)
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

    /** Квад с автоматической нормалью, направленной наружу от точки (rx, ry, rz). */
    fun quadOut(
        p: FloatArray,
        rx: Float, ry: Float, rz: Float,
        c: FloatArray, e: Float = 0f, m: Float = 3f
    ) {
        val ax = p[3] - p[0]; val ay = p[4] - p[1]; val az = p[5] - p[2]
        val bx = p[6] - p[0]; val by = p[7] - p[1]; val bz = p[8] - p[2]
        var nx = ay * bz - az * by
        var ny = az * bx - ax * bz
        var nz = ax * by - ay * bx
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        if (l < 1e-6f) return
        nx /= l; ny /= l; nz /= l
        val cx = (p[0] + p[3] + p[6] + p[9]) * 0.25f - rx
        val cy = (p[1] + p[4] + p[7] + p[10]) * 0.25f - ry
        val cz = (p[2] + p[5] + p[8] + p[11]) * 0.25f - rz
        if (nx * cx + ny * cy + nz * cz < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        quad(p, nx, ny, nz, c, e, m)
    }

    /**
     * Симметричная секция кузова (лофт между двумя Z-сечениями):
     * каждое сечение задано как (z, yBot, wBot, yTop, wTop).
     */
    fun loftSection(
        z0: Float, yb0: Float, wb0: Float, yt0: Float, wt0: Float,
        z1: Float, yb1: Float, wb1: Float, yt1: Float, wt1: Float,
        topCol: FloatArray, sideCol: FloatArray,
        topMat: Float = 3f, sideMat: Float = 3f,
        capFront: Boolean = false, capBack: Boolean = false
    ) {
        val cz = (z0 + z1) * 0.5f
        val cy = (yb0 + yt0 + yb1 + yt1) * 0.25f
        // верх
        quadOut(
            floatArrayOf(-wt0, yt0, z0, wt0, yt0, z0, wt1, yt1, z1, -wt1, yt1, z1),
            0f, cy - 0.5f, cz, topCol, 0f, topMat
        )
        // левый борт (+X)
        quadOut(
            floatArrayOf(wb0, yb0, z0, wt0, yt0, z0, wt1, yt1, z1, wb1, yb1, z1),
            0f, cy, cz, sideCol, 0f, sideMat
        )
        // правый борт (-X)
        quadOut(
            floatArrayOf(-wb0, yb0, z0, -wt0, yt0, z0, -wt1, yt1, z1, -wb1, yb1, z1),
            0f, cy, cz, sideCol, 0f, sideMat
        )
        // низ
        quadOut(
            floatArrayOf(-wb0, yb0, z0, wb0, yb0, z0, wb1, yb1, z1, -wb1, yb1, z1),
            0f, cy + 0.5f, cz, floatArrayOf(0.03f, 0.03f, 0.04f), 0f, 5f
        )
        if (capFront) {
            quadOut(
                floatArrayOf(-wb1, yb1, z1, wb1, yb1, z1, wt1, yt1, z1, -wt1, yt1, z1),
                0f, cy, z1 - 0.5f, sideCol, 0f, sideMat
            )
        }
        if (capBack) {
            quadOut(
                floatArrayOf(-wb0, yb0, z0, wb0, yb0, z0, wt0, yt0, z0, -wt0, yt0, z0),
                0f, cy, z0 + 0.5f, sideCol, 0f, sideMat
            )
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

    /** Детализированное спортивное колесо: широкая резина, полка диска, 6 спиц TE37, красный суппорт. */
    fun sportWheel(
        cx: Float, cy: Float, cz: Float,
        w: Float, r: Float, sideSign: Float,
        tyre: FloatArray, rim: FloatArray, spoke: FloatArray, caliper: FloatArray
    ) {
        val seg = 18
        val rRim = r * 0.68f
        val outerX = cx + sideSign * (w * 0.5f)
        val dishX = cx + sideSign * (w * 0.36f)

        for (i in 0 until seg) {
            val a0 = (i * 2 * Math.PI / seg).toFloat()
            val a1 = ((i + 1) * 2 * Math.PI / seg).toFloat()
            val s0 = sin(a0); val c0 = cos(a0)
            val s1 = sin(a1); val c1 = cos(a1)
            val am = (a0 + a1) * 0.5f

            val y0 = cy + r * s0; val z0 = cz + r * c0
            val y1 = cy + r * s1; val z1 = cz + r * c1
            val yr0 = cy + rRim * s0; val zr0 = cz + rRim * c0
            val yr1 = cy + rRim * s1; val zr1 = cz + rRim * c1

            // протектор
            quad(
                floatArrayOf(cx - w / 2, y0, z0, cx + w / 2, y0, z0, cx + w / 2, y1, z1, cx - w / 2, y1, z1),
                0f, sin(am), cos(am), tyre, 0f, 5f
            )
            // боковина шины (наружная)
            quad(
                floatArrayOf(outerX, y0, z0, outerX, y1, z1, outerX, yr1, zr1, outerX, yr0, zr0),
                sideSign, 0f, 0f, tyre, 0f, 5f
            )
            // глубокая полка диска (deep dish lip)
            quad(
                floatArrayOf(outerX, yr0, zr0, outerX, yr1, zr1, dishX, yr1 * 0.94f + cy * 0.06f, zr1 * 0.94f + cz * 0.06f, dishX, yr0 * 0.94f + cy * 0.06f, zr0 * 0.94f + cz * 0.06f),
                0f, -sin(am), -cos(am), rim, 0f, 3f
            )
            // темный фон тормозного диска внутри
            quad(
                floatArrayOf(dishX - sideSign * 0.03f, cy, cz, dishX - sideSign * 0.03f, yr0 * 0.9f + cy * 0.1f, zr0 * 0.9f + cz * 0.1f, dishX - sideSign * 0.03f, yr1 * 0.9f + cy * 0.1f, zr1 * 0.9f + cz * 0.1f, dishX - sideSign * 0.03f, cy, cz),
                sideSign, 0f, 0f, floatArrayOf(0.08f, 0.08f, 0.09f), 0f, 3f
            )
        }

        // 6 спиц в стиле Volk TE37
        for (k in 0 until 6) {
            val a = (k * Math.PI / 3.0).toFloat()
            val ca = cos(a); val sa = sin(a)
            val py = -ca * 0.036f; val pz = sa * 0.036f
            val rIn = 0.05f; val rOut = rRim * 0.92f
            quad(
                floatArrayOf(
                    dishX, cy + sa * rIn - py, cz + ca * rIn - pz,
                    dishX, cy + sa * rIn + py, cz + ca * rIn + pz,
                    dishX, cy + sa * rOut + py * 0.8f, cz + ca * rOut + pz * 0.8f,
                    dishX, cy + sa * rOut - py * 0.8f, cz + ca * rOut - pz * 0.8f
                ),
                sideSign, 0f, 0f, spoke, 0f, 3f
            )
        }
        // ступица + тормозной суппорт
        box(dishX, cy, cz, 0.04f, 0.1f, 0.1f, rim, 0f, 3f)
        box(dishX - sideSign * 0.02f, cy + 0.04f, cz - 0.12f, 0.05f, 0.12f, 0.08f, caliper, 0f, 3f)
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
        val white = rgb(0.82f, 0.85f, 0.88f)
        val amber = rgb(0.96f, 0.70f, 0.24f)

        // темная городская подложка
        b.quad(
            floatArrayOf(-3200f, -0.1f, -3200f, 3200f, -0.1f, -3200f, 3200f, -0.1f, 3200f, -3200f, -0.1f, 3200f),
            0f, 1f, 0f, rgb(0.02f, 0.024f, 0.035f), 0f, 5f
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

            fun wall(o: Float, s: Float, c: FloatArray, h0: Float = 0f, h1: Float = 1.05f, m: Float = 1f) {
                b.quad(
                    floatArrayOf(
                        t.cx[i] + li * o, h0, t.cz[i] + lzi * o,
                        t.cx[j] + lj * o, h0, t.cz[j] + lzj * o,
                        t.cx[j] + lj * o, h1, t.cz[j] + lzj * o,
                        t.cx[i] + li * o, h1, t.cz[i] + lzi * o
                    ), li * s, 0f, lzi * s, c, 0f, m
                )
            }

            // широкий 4-полосный асфальт
            strip(-w, w, 0f, rgb(0.105f, 0.11f, 0.125f), 0f, 0f)

            // 4 полосы: центральная двойная линия + пунктиры между полосами
            if (i % 8 < 4) {
                strip(w * 0.5f - 0.09f, w * 0.5f + 0.09f, 0.03f, white, 0.14f, 5f)
                strip(-w * 0.5f - 0.09f, -w * 0.5f + 0.09f, 0.03f, white, 0.14f, 5f)
            }
            strip(-0.22f, -0.07f, 0.03f, amber, 0.16f, 5f)
            strip(0.07f, 0.22f, 0.03f, amber, 0.16f, 5f)

            // краевые линии обочины
            strip(w - 0.65f, w - 0.42f, 0.03f, white, 0.16f, 5f)
            strip(-w + 0.42f, -w + 0.65f, 0.03f, white, 0.16f, 5f)
            if (i == 0) strip(-w, w, 0.04f, white, 0.35f, 5f)

            // бетонные отбойники + металлический поручень сверху
            val wc = rgb(0.30f, 0.31f, 0.35f)
            val rail = rgb(0.42f, 0.44f, 0.48f)
            wall(w + 0.25f, -1f, wc, 0f, 1.05f, 1f)
            wall(-w - 0.25f, 1f, wc, 0f, 1.05f, 1f)
            strip(w + 0.25f, w + 0.85f, 1.05f, wc, 0f, 1f)
            strip(-w - 0.85f, -w - 0.25f, 1.05f, wc, 0f, 1f)
            wall(w + 0.55f, -1f, rail, 1.25f, 1.42f, 3f)
            wall(-w - 0.55f, 1f, rail, 1.25f, 1.42f, 3f)

            // катафоты вдоль отбойников
            if (i % 5 == 0) {
                val rx = t.cx[i] + li * (w + 0.2f)
                val rz = t.cz[i] + lzi * (w + 0.2f)
                b.box(rx, 0.85f, rz, 0.14f, 0.12f, 0.14f, rgb(1f, 0.42f, 0.1f), 1.6f, 5f)
                val lx2 = t.cx[i] - li * (w + 0.2f)
                val lz2 = t.cz[i] - lzi * (w + 0.2f)
                b.box(lx2, 0.85f, lz2, 0.14f, 0.12f, 0.14f, rgb(0.92f, 0.96f, 1f), 1.4f, 5f)
            }

            // двойные уличные фонари с выносом над широким шоссе
            if (i % 12 == 0) {
                val side = if ((i / 12) % 2 == 0) 1f else -1f
                val px = t.cx[i] + li * side * (w + 1.2f)
                val pz = t.cz[i] + lzi * side * (w + 1.2f)
                b.box(px, 4.2f, pz, 0.22f, 8.4f, 0.22f, rgb(0.16f, 0.17f, 0.21f), 0f, 1f)
                // консоль к центру дороги
                val armX = t.cx[i] + li * side * (w - 0.8f)
                val armZ = t.cz[i] + lzi * side * (w - 0.8f)
                b.quad(
                    floatArrayOf(
                        px, 8.2f, pz, armX, 8.4f, armZ,
                        armX, 8.58f, armZ, px, 8.38f, pz
                    ), 0f, 1f, 0f, rgb(0.2f, 0.21f, 0.25f), 0f, 1f
                )
                val qx = t.cx[i] + li * side * (w - 1.6f)
                val qz = t.cz[i] + lzi * side * (w - 1.6f)
                b.box(qx, 8.35f, qz, 1.5f, 0.22f, 0.55f, rgb(1f, 0.78f, 0.45f), 2.5f, 5f)
            }

            // широкие дорожные арки Shutoku с табло
            if (i % 60 == 20) {
                val p1x = t.cx[i] + li * (w + 1.2f)
                val p1z = t.cz[i] + lzi * (w + 1.2f)
                val p2x = t.cx[i] - li * (w + 1.2f)
                val p2z = t.cz[i] - lzi * (w + 1.2f)
                b.box(p1x, 3.8f, p1z, 0.45f, 7.6f, 0.45f, rgb(0.18f, 0.2f, 0.24f), 0f, 1f)
                b.box(p2x, 3.8f, p2z, 0.45f, 7.6f, 0.45f, rgb(0.18f, 0.2f, 0.24f), 0f, 1f)
                b.quad(
                    floatArrayOf(
                        p1x, 6.8f, p1z, p2x, 6.8f, p2z,
                        p2x, 7.4f, p2z, p1x, 7.4f, p1z
                    ), -t.tx[i], 0f, -t.tz[i], rgb(0.2f, 0.22f, 0.26f), 0f, 1f
                )
                // два больших зеленых указателя над полосами
                for (signOff in floatArrayOf(-4.5f, 4.5f)) {
                    val s1x = t.cx[i] + li * (signOff + 2.8f)
                    val s1z = t.cz[i] + lzi * (signOff + 2.8f)
                    val s2x = t.cx[i] + li * (signOff - 2.8f)
                    val s2z = t.cz[i] + lzi * (signOff - 2.8f)
                    b.quad(
                        floatArrayOf(
                            s1x, 5.7f, s1z, s2x, 5.7f, s2z,
                            s2x, 7.5f, s2z, s1x, 7.5f, s1z
                        ), -t.tx[i], 0f, -t.tz[i], rgb(0.04f, 0.52f, 0.26f), 0.75f, 5f
                    )
                }
            }
        }

        // ДЕТАЛИЗИРОВАННЫЕ 3D МНОГОЭТАЖКИ И НЕБОСКРЕБЫ
        val rnd = Random(42)
        var placed = 0
        var tries = 0
        while (placed < 340 && tries < 4500) {
            tries++
            val x: Float
            val z: Float
            val nearRoad = placed % 3 != 2
            if (nearRoad) {
                val i = rnd.nextInt(t.n)
                val side = if (rnd.nextBoolean()) 1f else -1f
                val off = w + 18f + rnd.nextFloat() * 85f
                x = t.cx[i] + t.lx(i) * side * off
                z = t.cz[i] + t.lz(i) * side * off
            } else {
                x = (rnd.nextFloat() * 2f - 1f) * 950f
                z = (rnd.nextFloat() * 2f - 1f) * 950f
            }

            val bw = 14f + rnd.nextFloat() * 24f
            val bd = 14f + rnd.nextFloat() * 24f
            val need = w + 10f + 0.78f * max(bw, bd)
            var ok = true
            for (k in 0 until t.n) {
                val dx = x - t.cx[k]
                val dz = z - t.cz[k]
                if (sqrt(dx * dx + dz * dz) < need) { ok = false; break }
            }
            if (!ok) continue

            val isGlassTower = rnd.nextFloat() < 0.55f
            val mat = if (isGlassTower) 2f else 6f
            val bh = if (isGlassTower) {
                34f + rnd.nextFloat() * rnd.nextFloat() * 135f
            } else {
                20f + rnd.nextFloat() * 58f
            }

            val g = if (isGlassTower) 0.04f + rnd.nextFloat() * 0.04f else 0.075f + rnd.nextFloat() * 0.055f
            val towerCol = if (isGlassTower) rgb(g, g * 1.12f, g * 1.45f) else rgb(g * 1.05f, g * 1.02f, g * 1.12f)
            val trimCol = rgb(0.09f, 0.1f, 0.12f)

            // 1. Нижний подиум / стилобат
            val podH = 6f + rnd.nextFloat() * 5f
            b.box(x, podH * 0.5f, z, bw * 1.12f, podH, bd * 1.12f, rgb(0.06f, 0.065f, 0.08f), 0f, 6f)
            // светящийся карниз над стилобатом
            b.box(x, podH + 0.35f, z, bw * 1.15f, 0.65f, bd * 1.15f, trimCol, 0f, 1f)

            // 2. Основная башня
            b.box(x, bh * 0.5f, z, bw, bh, bd, towerCol, 0f, mat)

            // 3. Архитектурные пояса / карнизы по высоте
            val ledges = if (bh > 65f) 3 else 1
            for (l in 1..ledges) {
                val ly = bh * (l.toFloat() / (ledges + 1))
                b.box(x, ly, z, bw + 0.9f, 0.8f, bd + 0.9f, trimCol, 0f, 1f)
            }

            // 4. Верхний ступенчатый ярус (setback) у высоких башен
            var topY = bh
            var topW = bw
            var topD = bd
            if (bh > 52f && rnd.nextFloat() < 0.72f) {
                val upperH = 12f + rnd.nextFloat() * 26f
                topW = bw * (0.64f + rnd.nextFloat() * 0.14f)
                topD = bd * (0.64f + rnd.nextFloat() * 0.14f)
                b.box(x, bh + upperH * 0.5f, z, topW, upperH, topD, towerCol, 0f, mat)
                topY = bh + upperH
            }

            // 5. Парапет и техническая надстройка на крыше (кондиционеры / шахты лифта)
            b.box(x, topY + 0.7f, z, topW + 0.5f, 1.4f, topD + 0.5f, trimCol, 0f, 1f)
            val pentW = topW * 0.42f
            val pentD = topD * 0.42f
            val pentH = 3.2f + rnd.nextFloat() * 3.5f
            b.box(x + topW * 0.12f, topY + pentH * 0.5f, z - topD * 0.1f, pentW, pentH, pentD, trimCol, 0f, 1f)

            // 6. Неоновые вывески и контурная подсветка крыши
            if (rnd.nextFloat() < 0.42f) {
                val neon = when (rnd.nextInt(4)) {
                    0 -> rgb(1.0f, 0.16f, 0.38f) // токийский малиновый
                    1 -> rgb(0.15f, 0.75f, 1.0f) // циан
                    2 -> rgb(1.0f, 0.65f, 0.15f) // янтарный
                    else -> rgb(0.75f, 0.88f, 1.0f) // холодный белый
                }
                b.box(x, topY + 1.5f, z, topW * 0.96f, 0.55f, topD * 0.96f, neon, 1.6f, 5f)
                // вертикальный рекламный билборд сбоку здания
                if (bh > 32f && rnd.nextFloat() < 0.55f) {
                    val signH = 8f + rnd.nextFloat() * 14f
                    val signY = podH + 8f + rnd.nextFloat() * (bh - podH - signH - 4f).coerceAtLeast(1f)
                    val sx = x + (if (rnd.nextBoolean()) 1f else -1f) * (bw * 0.5f + 0.45f)
                    b.box(sx, signY, z, 0.4f, signH, 2.2f, neon, 1.45f, 5f)
                }
            }

            // 7. Шпиль и мигающий красный авиационный маячок на высоких зданиях
            if (topY > 65f) {
                val spireH = 12f + rnd.nextFloat() * 18f
                b.box(x, topY + spireH * 0.5f, z, 0.45f, spireH, 0.45f, rgb(0.25f, 0.27f, 0.3f), 0f, 1f)
                b.box(x, topY + spireH + 0.6f, z, 0.9f, 0.9f, 0.9f, rgb(1.0f, 0.08f, 0.05f), 2.8f, 7f)
            }

            placed++
        }
        return b.build()
    }

    /**
     * Детализированная 3D-модель Nissan Silvia S15 Spec-R Aero.
     * +Z вперед, +X влево. Длина 4.46 м, ширина 1.80 м.
     */
    fun buildCar(): FloatArray {
        val b = MeshBuilder()

        // Фирменный глубокий сине-фиолетовый перламутр (Midnight Purple / Spec-R Blue)
        val body = rgb(0.18f, 0.11f, 0.42f)
        val bodyDark = rgb(0.13f, 0.08f, 0.32f)
        val carbon = rgb(0.04f, 0.042f, 0.05f)
        val glass = rgb(0.035f, 0.05f, 0.085f)
        val pillar = rgb(0.03f, 0.03f, 0.04f)
        val tyre = rgb(0.022f, 0.022f, 0.026f)
        val rimLip = rgb(0.75f, 0.77f, 0.82f)
        val spokeBronze = rgb(0.56f, 0.42f, 0.22f) // золотисто-бронзовые TE37
        val caliperRed = rgb(0.9f, 0.08f, 0.06f)
        val intercooler = rgb(0.62f, 0.66f, 0.72f)
        val exhaustTip = rgb(0.45f, 0.62f, 0.85f) // обожженный титан

        // === 1. СКУЛЬПТУРНЫЙ НИЖНИЙ КУЗОВ (LOFT ПО ПРОФИЛЮ SILVIA S15) ===
        // Передний сплиттер и агрессивный бампер Aero
        b.loftSection(
            2.24f, 0.22f, 0.78f, 0.46f, 0.74f,
            2.12f, 0.20f, 0.88f, 0.56f, 0.84f,
            body, body, 3f, 3f, capBack = true
        )
        // Капот (длинный покатый нос S15)
        b.loftSection(
            2.12f, 0.22f, 0.88f, 0.56f, 0.84f,
            0.78f, 0.22f, 0.90f, 0.77f, 0.84f,
            body, body, 3f, 3f
        )
        // Центральная часть кузова (двери, поясная линия)
        b.loftSection(
            0.78f, 0.21f, 0.90f, 0.77f, 0.84f,
            -0.95f, 0.21f, 0.90f, 0.80f, 0.85f,
            body, body, 3f, 3f
        )
        // Задние бедра и крышка багажника S15
        b.loftSection(
            -0.95f, 0.22f, 0.92f, 0.80f, 0.85f,
            -2.16f, 0.25f, 0.87f, 0.78f, 0.80f,
            body, body, 3f, 3f
        )
        // Задний бампер с легким скосом вниз
        b.loftSection(
            -2.16f, 0.25f, 0.87f, 0.78f, 0.80f,
            -2.24f, 0.28f, 0.80f, 0.74f, 0.76f,
            body, bodyDark, 3f, 3f, capFront = true
        )

        // === 2. КАБИНА КУПЕ (ЗАВАЛЕННОЕ ЛОБОВОЕ, КРЫША, ФАСТБЭК) ===
        // Лобовое стекло (matId = 4)
        b.loftSection(
            0.78f, 0.76f, 0.79f, 0.76f, 0.79f,
            0.10f, 0.77f, 0.77f, 1.24f, 0.61f,
            glass, glass, 4f, 4f
        )
        // Крыша купе (окрашена в цвет кузова сверху, тонированные боковые стекла)
        b.loftSection(
            0.10f, 0.77f, 0.77f, 1.24f, 0.61f,
            -0.78f, 0.79f, 0.77f, 1.23f, 0.60f,
            body, glass, 3f, 4f
        )
        // Покатое заднее стекло S15
        b.loftSection(
            -0.78f, 0.79f, 0.77f, 1.23f, 0.60f,
            -1.64f, 0.79f, 0.78f, 0.81f, 0.75f,
            glass, glass, 4f, 4f
        )

        // Стойки крыши (A-pillar, B-pillar, C-pillar) для четкого силуэта купе
        for (s in floatArrayOf(-1f, 1f)) {
            // A-стойка
            b.quadOut(
                floatArrayOf(
                    s * 0.77f, 0.77f, 0.76f, s * 0.80f, 0.77f, 0.70f,
                    s * 0.63f, 1.24f, 0.08f, s * 0.60f, 1.24f, 0.14f
                ), 0f, 0.9f, 0.4f, body, 0f, 3f
            )
            // B-стойка (черная между окнами)
            b.box(s * 0.70f, 1.01f, -0.32f, 0.05f, 0.44f, 0.09f, pillar, 0f, 5f)
            // C-стойка (фирменный изгиб S15)
            b.quadOut(
                floatArrayOf(
                    s * 0.78f, 0.80f, -1.52f, s * 0.78f, 0.80f, -1.66f,
                    s * 0.62f, 1.23f, -0.82f, s * 0.62f, 1.23f, -0.70f
                ), 0f, 0.9f, -1.1f, body, 0f, 3f
            )
        }

        // === 3. ОБВЕС SPEC-R AERO, ИНТЕРКУЛЕР И ДИФФУЗОР ===
        // Передняя губа (карбон)
        b.box(0f, 0.19f, 2.21f, 1.72f, 0.06f, 0.24f, carbon, 0f, 5f)
        // Ниша бампера и большой фронтальный интеркулер
        b.box(0f, 0.34f, 2.22f, 0.96f, 0.22f, 0.08f, carbon, 0f, 5f)
        b.box(0f, 0.34f, 2.24f, 0.84f, 0.17f, 0.04f, intercooler, 0f, 3f)
        // Боковые воздухозаборники в бампере
        b.box(0.66f, 0.33f, 2.20f, 0.26f, 0.16f, 0.08f, carbon, 0f, 5f)
        b.box(-0.66f, 0.33f, 2.20f, 0.26f, 0.16f, 0.08f, carbon, 0f, 5f)

        // Накладки на пороги (Side Skirts) и расширенные арки (Widebody)
        for (s in floatArrayOf(-1f, 1f)) {
            b.box(s * 0.91f, 0.23f, 0.0f, 0.08f, 0.11f, 2.15f, bodyDark, 0f, 3f)
            b.box(s * 0.92f, 0.18f, 0.0f, 0.09f, 0.03f, 2.18f, carbon, 0f, 5f)
            // Расширение передних и задних крыльев
            b.box(s * 0.92f, 0.52f, 1.36f, 0.09f, 0.34f, 0.86f, body, 0f, 3f)
            b.box(s * 0.93f, 0.54f, -1.36f, 0.11f, 0.38f, 0.92f, body, 0f, 3f)
            // Боковые зеркала на ножках
            b.box(s * 0.88f, 0.86f, 0.44f, 0.10f, 0.05f, 0.07f, pillar, 0f, 5f)
            b.box(s * 0.96f, 0.90f, 0.42f, 0.17f, 0.10f, 0.14f, body, 0f, 3f)
        }

        // Рельефные жабры / линии на капоте
        b.box(0f, 0.68f, 1.38f, 0.62f, 0.03f, 0.45f, carbon, 0f, 5f)

        // Задний карбоновый диффузор с ребрами
        b.box(0f, 0.24f, -2.22f, 1.56f, 0.14f, 0.16f, carbon, 0f, 5f)
        for (fx in floatArrayOf(-0.45f, -0.15f, 0.15f, 0.45f)) {
            b.box(fx, 0.22f, -2.26f, 0.04f, 0.14f, 0.18f, carbon, 0f, 5f)
        }
        // Жирная JDM банка выхлопа справа под углом
        b.box(-0.56f, 0.25f, -2.30f, 0.15f, 0.15f, 0.24f, exhaustTip, 0f, 3f)
        b.box(-0.56f, 0.25f, -2.41f, 0.11f, 0.11f, 0.05f, carbon, 0f, 5f)

        // === 4. ФИРМЕННЫЙ GT-СПОЙЛЕР S15 ===
        b.box(0f, 1.12f, -2.08f, 1.76f, 0.045f, 0.32f, carbon, 0f, 3f)
        // Торцевые пластины (endplates)
        b.box(0.89f, 1.13f, -2.08f, 0.03f, 0.22f, 0.38f, body, 0f, 3f)
        b.box(-0.89f, 1.13f, -2.08f, 0.03f, 0.22f, 0.38f, body, 0f, 3f)
        // Стойки спойлера
        b.box(0.54f, 0.94f, -2.02f, 0.045f, 0.35f, 0.22f, carbon, 0f, 5f)
        b.box(-0.54f, 0.94f, -2.02f, 0.045f, 0.35f, 0.22f, carbon, 0f, 5f)

        // === 5. ОПТИКА NISSAN SILVIA S15 ===
        // Узкие агрессивные фары с белым ксеноном и янтарным поворотником
        for (s in floatArrayOf(-1f, 1f)) {
            b.box(s * 0.62f, 0.56f, 2.18f, 0.44f, 0.10f, 0.12f, rgb(0.92f, 0.97f, 1.0f), 2.6f, 5f)
            b.box(s * 0.80f, 0.56f, 2.13f, 0.10f, 0.08f, 0.16f, rgb(1.0f, 0.58f, 0.1f), 1.4f, 5f)
        }
        // Знаменитые широкие задние фонари S15 (красные габариты + белая секция заднего хода)
        for (s in floatArrayOf(-1f, 1f)) {
            b.box(s * 0.58f, 0.65f, -2.23f, 0.54f, 0.15f, 0.06f, rgb(1.0f, 0.04f, 0.03f), 2.2f, 5f)
            b.box(s * 0.42f, 0.61f, -2.24f, 0.18f, 0.045f, 0.05f, rgb(0.95f, 0.95f, 1.0f), 0.7f, 5f)
        }
        // Японский номерной знак с подсветкой
        b.box(0f, 0.50f, -2.24f, 0.34f, 0.17f, 0.04f, rgb(0.92f, 0.94f, 0.9f), 0.55f, 5f)

        // === 6. СПОРТИВНЫЕ КОЛЕСА TE37 ===
        for (sx in floatArrayOf(-0.88f, 0.88f)) {
            val sideSign = if (sx > 0f) 1f else -1f
            for (sz in floatArrayOf(-1.36f, 1.36f)) {
                b.sportWheel(sx, 0.32f, sz, 0.28f, 0.32f, sideSign, tyre, rimLip, spokeBronze, caliperRed)
            }
        }

        return b.build()
    }
}

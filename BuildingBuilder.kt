package com.example.shutoku

import java.util.Random
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Локальная система координат здания, ориентированного вдоль улицы (+Z к трассе, +Y вверх).
 * Позволяет собирать сложную 3D-архитектуру (утопленные окна, колоннады, балконы, скошенные крыши,
 * восьмигранные башни, цилиндры, мосты-переходы и внешние лестницы) с точными мировыми нормалями.
 */
private class BuildingTransform(
    private val ox: Float,
    private val oz: Float,
    yawRad: Float
) {
    private val c = cos(yawRad)
    private val s = sin(yawRad)

    fun wx(lx: Float, lz: Float): Float = ox + lx * c + lz * s
    fun wz(lx: Float, lz: Float): Float = oz - lx * s + lz * c
    fun wnx(lnx: Float, lnz: Float): Float = lnx * c + lnz * s
    fun wnz(lnx: Float, lnz: Float): Float = -lnx * s + lnz * c

    fun quad(
        b: WorldBatchBuilder,
        x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
        x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
        x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
        x3: Float, y3: Float, z3: Float, u3: Float, v3: Float,
        lnx: Float, lny: Float, lnz: Float
    ) {
        b.quadUv(
            wx(x0, z0), y0, wz(x0, z0), u0, v0,
            wx(x1, z1), y1, wz(x1, z1), u1, v1,
            wx(x2, z2), y2, wz(x2, z2), u2, v2,
            wx(x3, z3), y3, wz(x3, z3), u3, v3,
            wnx(lnx, lnz), lny, wnz(lnx, lnz)
        )
    }

    /** 3D-блок в локальных координатах здания. */
    fun box(
        b: WorldBatchBuilder,
        lx: Float, ly: Float, lz: Float,
        sx: Float, sy: Float, sz: Float,
        uvScale: Float = 0.08f,
        uvOx: Float = 0f,
        uvOy: Float = 0f,
        includeBottom: Boolean = false
    ) {
        val x0 = lx - sx * 0.5f; val x1 = lx + sx * 0.5f
        val y0 = ly - sy * 0.5f; val y1 = ly + sy * 0.5f
        val z0 = lz - sz * 0.5f; val z1 = lz + sz * 0.5f
        val uX = sx * uvScale; val uZ = sz * uvScale; val vY = sy * uvScale

        // Верх (+Y)
        quad(b, x0, y1, z0, uvOx, uvOy, x1, y1, z0, uvOx + uX, uvOy, x1, y1, z1, uvOx + uX, uvOy + uZ, x0, y1, z1, uvOx, uvOy + uZ, 0f, 1f, 0f)
        if (includeBottom) {
            quad(b, x0, y0, z1, 0f, 0f, x1, y0, z1, uX, 0f, x1, y0, z0, uX, uZ, x0, y0, z0, 0f, uZ, 0f, -1f, 0f)
        }
        // +X
        quad(b, x1, y0, z0, uvOx, uvOy + vY, x1, y1, z0, uvOx, uvOy, x1, y1, z1, uvOx + uZ, uvOy, x1, y0, z1, uvOx + uZ, uvOy + vY, 1f, 0f, 0f)
        // -X
        quad(b, x0, y0, z1, uvOx, uvOy + vY, x0, y1, z1, uvOx, uvOy, x0, y1, z0, uvOx + uZ, uvOy, x0, y0, z0, uvOx + uZ, uvOy + vY, -1f, 0f, 0f)
        // +Z (лицевая к дороге)
        quad(b, x0, y0, z1, uvOx, uvOy + vY, x1, y0, z1, uvOx + uX, uvOy + vY, x1, y1, z1, uvOx + uX, uvOy, x0, y1, z1, uvOx, uvOy, 0f, 0f, 1f)
        // -Z
        quad(b, x1, y0, z0, uvOx, uvOy + vY, x0, y0, z0, uvOx + uX, uvOy + vY, x0, y1, z0, uvOx + uX, uvOy, x1, y1, z0, uvOx, uvOy, 0f, 0f, -1f)
    }

    /** Тонкая стальная балка / раскос / труба в локальных координатах. */
    fun strut(b: WorldBatchBuilder, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, r: Float) {
        b.cable(wx(x0, z0), y0, wz(x0, z0), wx(x1, z1), y1, wz(x1, z1), r)
    }

    /** Светящаяся полоса / акцент в локальных координатах. */
    fun emissive(b: WorldBatchBuilder, lx: Float, ly: Float, lz: Float, sx: Float, sy: Float, sz: Float, codeU: Float) {
        val x0 = lx - sx * 0.5f; val x1 = lx + sx * 0.5f
        val y0 = ly - sy * 0.5f; val y1 = ly + sy * 0.5f
        val z0 = lz - sz * 0.5f; val z1 = lz + sz * 0.5f
        quad(b, x0, y1, z0, codeU, 0.5f, x1, y1, z0, codeU, 0.5f, x1, y1, z1, codeU, 0.5f, x0, y1, z1, codeU, 0.5f, 0f, 1f, 0f)
        quad(b, x1, y0, z0, codeU, 0.5f, x1, y1, z0, codeU, 0.5f, x1, y1, z1, codeU, 0.5f, x1, y0, z1, codeU, 0.5f, 1f, 0f, 0f)
        quad(b, x0, y0, z1, codeU, 0.5f, x0, y1, z1, codeU, 0.5f, x0, y1, z0, codeU, 0.5f, x0, y0, z0, codeU, 0.5f, -1f, 0f, 0f)
        quad(b, x0, y0, z1, codeU, 0.5f, x1, y0, z1, codeU, 0.5f, x1, y1, z1, codeU, 0.5f, x0, y1, z1, codeU, 0.5f, 0f, 0f, 1f)
        quad(b, x1, y0, z0, codeU, 0.5f, x0, y0, z0, codeU, 0.5f, x0, y1, z0, codeU, 0.5f, x1, y1, z0, codeU, 0.5f, 0f, 0f, -1f)
    }

    /** Неоновая вывеска из атласа 4x4 в локальных координатах здания. */
    fun neonSign(b: WorldBatchBuilder, lx: Float, ly: Float, lz: Float, sw: Float, sh: Float, sd: Float, atlasIndex: Int) {
        val idx = ((atlasIndex % 16) + 16) % 16
        val u0 = (idx % 4) * 0.25f + 0.004f
        val v0 = (idx / 4) * 0.25f + 0.004f
        val u1 = u0 + 0.242f
        val v1 = v0 + 0.242f
        val x0 = lx - sw * 0.5f; val x1 = lx + sw * 0.5f
        val y0 = ly - sh * 0.5f; val y1 = ly + sh * 0.5f
        val z0 = lz - sd * 0.5f; val z1 = lz + sd * 0.5f

        quad(b, x0, y0, z1, u0, v1, x1, y0, z1, u1, v1, x1, y1, z1, u1, v0, x0, y1, z1, u0, v0, 0f, 0f, 1f)
        quad(b, x1, y0, z0, u0, v1, x0, y0, z0, u1, v1, x0, y1, z0, u1, v0, x1, y1, z0, u0, v0, 0f, 0f, -1f)
        quad(b, x1, y0, z0, u0, v1, x1, y1, z0, u0, v0, x1, y1, z1, u1, v0, x1, y0, z1, u1, v1, 1f, 0f, 0f)
        quad(b, x0, y0, z1, u0, v1, x0, y1, z1, u0, v0, x0, y1, z0, u1, v0, x0, y0, z0, u1, v1, -1f, 0f, 0f)
        quad(b, x0, y1, z0, u0, v0, x1, y1, z0, u1, v0, x1, y1, z1, u1, v1, x0, y1, z1, u0, v1, 0f, 1f, 0f)
    }

    /** Лицевая текстурированная витрина / рольставня из атласа 4x2 (streetPropAtlas) на +Z стороне здания. */
    fun propAtlasFront(b: WorldBatchBuilder, lx: Float, ly: Float, lz: Float, sw: Float, sh: Float, slotIdx: Int) {
        val idx = ((slotIdx % 8) + 8) % 8
        val col = idx % 4
        val row = idx / 4
        val u0 = col * 0.25f + 0.004f
        val u1 = (col + 1) * 0.25f - 0.004f
        val v0 = row * 0.50f + 0.004f
        val v1 = (row + 1) * 0.50f - 0.004f
        val x0 = lx - sw * 0.5f; val x1 = lx + sw * 0.5f
        val y0 = ly - sh * 0.5f; val y1 = ly + sh * 0.5f
        quad(b, x0, y0, lz, u0, v1, x1, y0, lz, u1, v1, x1, y1, lz, u1, v0, x0, y1, lz, u0, v0, 0f, 0f, 1f)
    }

    /**
     * Выдавленная 3D-призма по выпуклому контуру polyXZ (CCW в плоскости XZ) от y0 до y1
     * с поддержкой диагонального среза кровли (slantZ / slantX) для скошенных токийских башен,
     * восьмигранников со скошенными углами и цилиндров (12 граней).
     */
    fun prism(
        b: WorldBatchBuilder,
        polyX: FloatArray,
        polyZ: FloatArray,
        offsetX: Float,
        offsetZ: Float,
        y0: Float,
        y1: Float,
        uvScale: Float,
        uvOx: Float = 0f,
        uvOy: Float = 0f,
        slantX: Float = 0f,
        slantZ: Float = 0f,
        capTop: Boolean = true
    ) {
        val m = polyX.size
        var uCursor = uvOx
        var cx = 0f; var cz = 0f
        for (k in 0 until m) { cx += polyX[k]; cz += polyZ[k] }
        cx /= m; cz /= m

        fun topYAt(px: Float, pz: Float): Float = max(y0 + 0.5f, y1 + (px - cx) * slantX + (pz - cz) * slantZ)

        // Боковые грани с точными внешними нормалями (+dz/L, 0, -dx/L для CCW-полигона)
        for (k in 0 until m) {
            val nxt = (k + 1) % m
            val x0 = polyX[k] + offsetX; val z0 = polyZ[k] + offsetZ
            val x1 = polyX[nxt] + offsetX; val z1 = polyZ[nxt] + offsetZ
            val dx = x1 - x0; val dz = z1 - z0
            val edgeL = max(0.01f, sqrt(dx * dx + dz * dz))
            val lnx = dz / edgeL
            val lnz = -dx / edgeL
            val yt0 = topYAt(polyX[k], polyZ[k])
            val yt1 = topYAt(polyX[nxt], polyZ[nxt])
            val uNext = uCursor + edgeL * uvScale

            quad(
                b,
                x0, y0, z0, uCursor, uvOy + (yt0 - y0) * uvScale,
                x1, y0, z1, uNext, uvOy + (yt1 - y0) * uvScale,
                x1, yt1, z1, uNext, uvOy,
                x0, yt0, z0, uCursor, uvOy,
                lnx, 0f, lnz
            )
            uCursor = uNext
        }

        // Наклонная или плоская кровля (веер треугольников через квады)
        if (capTop && m >= 3) {
            val nLen = sqrt(slantX * slantX + 1f + slantZ * slantZ)
            val tnx = -slantX / nLen
            val tny = 1f / nLen
            val tnz = -slantZ / nLen
            val xRef = polyX[0] + offsetX; val zRef = polyZ[0] + offsetZ
            val yRef = topYAt(polyX[0], polyZ[0])
            var k = 1
            while (k + 1 < m) {
                val xa = polyX[k] + offsetX; val za = polyZ[k] + offsetZ; val ya = topYAt(polyX[k], polyZ[k])
                val xb = polyX[k + 1] + offsetX; val zb = polyZ[k + 1] + offsetZ; val yb = topYAt(polyX[k + 1], polyZ[k + 1])
                val xc = if (k + 2 < m) polyX[k + 2] + offsetX else xb
                val zc = if (k + 2 < m) polyZ[k + 2] + offsetZ else zb
                val yc = if (k + 2 < m) topYAt(polyX[k + 2], polyZ[k + 2]) else yb
                quad(
                    b,
                    xRef, yRef, zRef, xRef * uvScale, zRef * uvScale,
                    xa, ya, za, xa * uvScale, za * uvScale,
                    xb, yb, zb, xb * uvScale, zb * uvScale,
                    xc, yc, zc, xc * uvScale, zc * uvScale,
                    tnx, tny, tnz
                )
                k += 2
            }
        }
    }
}

/**
 * Построитель настоящей объёмной 3D-архитектуры ночного Токио:
 * - Убирает плоские прямоугольные коробки: 10 разных силуэтов (восьмигранники, цилиндры, L-формы,
 *   ступенчатые башни, скошенные кровли, башни-близнецы со стеклянным мостом, брутализм и кварталы Showa)
 * - Реальная 3D-глубина фасадов: утопленное стекло за несущими колоннами и поясами перекрытий (0.5-0.8м),
 *   объёмные балконы с перегородками и перилами, глубокие колоннады первых этажей с козырьками,
 *   зигзагообразные пожарные лестницы, внешние блоки кондиционеров, водонапорные баки и чиллеры на крышах.
 */
object TokyoArchitecture {

    private fun chamferPoly(hw: Float, hd: Float, ch: Float): Pair<FloatArray, FloatArray> {
        val c = min(ch, min(hw, hd) * 0.45f)
        val xs = floatArrayOf(hw - c, -hw + c, -hw, -hw, -hw + c, hw - c, hw, hw)
        val zs = floatArrayOf(hd, hd, hd - c, -hd + c, -hd, -hd, -hd + c, hd - c)
        return Pair(xs, zs)
    }

    private fun cylinderPoly(rx: Float, rz: Float, segs: Int = 12): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(segs)
        val zs = FloatArray(segs)
        for (k in 0 until segs) {
            val a = (k.toDouble() * 2.0 * PI / segs).toFloat()
            xs[k] = rx * cos(a)
            zs[k] = rz * sin(a)
        }
        return Pair(xs, zs)
    }

    /**
     * Строит 3D-каркас фасада поверх утопленного на depth внутрь ядра:
     * массивные угловые пилоны, промежуточные колонны, выступающие межэтажные пояса и металлические импосты.
     */
    private fun buildRecessedFacadeFrame(
        tr: BuildingTransform,
        concCore: WorldBatchBuilder,
        concDet: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        bw: Float,
        bd: Float,
        y0: Float,
        y1: Float,
        baysX: Int,
        baysZ: Int,
        floorStep: Float,
        frameDepth: Float,
        frontRow: Boolean,
        offsetZ: Float = 0f
    ) {
        val h = y1 - y0
        val cy = (y0 + y1) * 0.5f
        val hw = bw * 0.5f
        val hd = bd * 0.5f
        val cornerSize = (frameDepth * 1.45f).coerceIn(0.65f, 1.35f)
        val pierW = (frameDepth * 0.82f).coerceIn(0.36f, 0.85f)

        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                tr.box(concCore, sx * (hw - cornerSize * 0.35f), cy, offsetZ + sz * (hd - cornerSize * 0.35f), cornerSize, h, cornerSize, 0.11f)
            }
        }

        val floors = max(2, (h / floorStep).toInt())
        val slabH = 0.56f
        for (f in 1..floors) {
            val ly = y0 + h * (f.toFloat() / (floors + 1))
            val targetSlab = if (f % 2 == 0 || f == floors) concCore else concDet
            tr.box(targetSlab, 0f, ly, offsetZ + hd - frameDepth * 0.4f, bw + 0.18f, slabH, frameDepth * 1.15f, 0.12f)
            tr.box(targetSlab, 0f, ly, offsetZ - hd + frameDepth * 0.4f, bw + 0.18f, slabH, frameDepth * 1.15f, 0.12f)
            tr.box(targetSlab, hw - frameDepth * 0.4f, ly, offsetZ, frameDepth * 1.15f, slabH, bd + 0.18f, 0.12f)
            tr.box(targetSlab, -hw + frameDepth * 0.4f, ly, offsetZ, frameDepth * 1.15f, slabH, bd + 0.18f, 0.12f)
        }

        if (baysX >= 2) {
            for (bx in 1 until baysX) {
                val lx = -hw + bw * (bx.toFloat() / baysX)
                val targetPier = if (frontRow) concCore else concDet
                tr.box(targetPier, lx, cy, offsetZ + hd - frameDepth * 0.42f, pierW, h, frameDepth * 1.05f, 0.12f)
                tr.box(concDet, lx, cy, offsetZ - hd + frameDepth * 0.42f, pierW, h, frameDepth * 1.05f, 0.12f)
            }
        }
        if (baysZ >= 2) {
            for (bz in 1 until baysZ) {
                val lz = offsetZ - hd + bd * (bz.toFloat() / baysZ)
                tr.box(concDet, hw - frameDepth * 0.42f, cy, lz, frameDepth * 1.05f, h, pierW, 0.12f)
                tr.box(concDet, -hw + frameDepth * 0.42f, cy, lz, frameDepth * 1.05f, h, pierW, 0.12f)
            }
        }

        if (frontRow) {
            for (bx in 0 until baysX) {
                val midX = -hw + bw * ((bx + 0.5f) / baysX)
                tr.box(metalUltra, midX, cy, offsetZ + hd - frameDepth * 0.72f, 0.16f, h, 0.34f, 0.2f)
            }
            for (f in 1..floors) {
                val ly = y0 + h * (f.toFloat() / (floors + 1)) + slabH * 0.65f
                tr.box(metalDet, 0f, ly, offsetZ + hd - frameDepth * 0.55f, bw - 0.3f, 0.14f, 0.28f, 0.2f)
            }
        }
    }

    /**
     * Глубокая 3D-колоннада первого этажа с утопленной витриной, мощными колоннами и входным козырьком.
     */
    private fun buildGroundArcade(
        tr: BuildingTransform,
        facadeB: WorldBatchBuilder,
        concCore: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        emiB: WorldBatchBuilder,
        bw: Float,
        bd: Float,
        arcadeH: Float,
        uvScale: Float,
        uvOx: Float,
        uvOy: Float,
        frontRow: Boolean
    ) {
        val recess = 1.35f
        val innerW = max(3.5f, bw - recess * 2f)
        val innerD = max(3.5f, bd - recess * 2f)
        // Утопленный объём лобби / витрин первого этажа
        tr.box(facadeB, 0f, arcadeH * 0.5f, 0f, innerW, arcadeH, innerD, uvScale * 1.15f, uvOx, uvOy)
        // Выступающая плита перекрытия над первым этажом
        tr.box(concCore, 0f, arcadeH + 0.42f, 0f, bw + 0.7f, 0.84f, bd + 0.7f, 0.12f, includeBottom = true)

        val hw = bw * 0.5f; val hd = bd * 0.5f
        val colsX = max(2, (bw / 5.2f).toInt())
        for (k in 0..colsX) {
            val lx = -hw + 0.5f + (bw - 1.0f) * (k.toFloat() / colsX)
            tr.box(concCore, lx, arcadeH * 0.5f, hd - 0.45f, 0.85f, arcadeH, 0.85f, 0.13f)
            if (k == 0 || k == colsX) {
                tr.box(concCore, lx, arcadeH * 0.5f, -hd + 0.45f, 0.85f, arcadeH, 0.85f, 0.13f)
            }
        }
        // Козырёк входа со стальными тягами и мягкой нижней подсветкой лобби
        if (frontRow) {
            val canW = min(bw * 0.62f, 11.5f)
            val canY = arcadeH * 0.74f
            tr.box(metalDet, 0f, canY, hd + 1.15f, canW, 0.24f, 2.3f, 0.2f, includeBottom = true)
            tr.strut(metalDet, -canW * 0.36f, arcadeH + 0.1f, hd - 0.2f, -canW * 0.36f, canY + 0.1f, hd + 1.95f, 0.06f)
            tr.strut(metalDet, canW * 0.36f, arcadeH + 0.1f, hd - 0.2f, canW * 0.36f, canY + 0.1f, hd + 1.95f, 0.06f)
            // Стальные стойки и верхняя перемычка остеклённой входной группы
            tr.box(metalDet, -canW * 0.32f, arcadeH * 0.45f, hd - recess + 0.12f, 0.18f, arcadeH * 0.9f, 0.18f, 0.2f)
            tr.box(metalDet, canW * 0.32f, arcadeH * 0.45f, hd - recess + 0.12f, 0.18f, arcadeH * 0.9f, 0.18f, 0.2f)
            tr.box(metalDet, 0f, arcadeH * 0.76f, hd - recess + 0.12f, innerW, 0.22f, 0.20f, 0.2f)
        }
    }

    /**
     * Настоящие 3D-балконы японского жилого дома (Mansion):
     * выступающая плита, вертикальные перегородки между квартирами, металлические перила с просветом и AC-блоки.
     */
    private fun buildBalconyFacade(
        tr: BuildingTransform,
        concCore: WorldBatchBuilder,
        concDet: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        bw: Float,
        bd: Float,
        y0: Float,
        y1: Float,
        frontRow: Boolean,
        rnd: Random
    ) {
        val h = y1 - y0
        val floors = (h / 3.4f).toInt().coerceIn(3, 12)
        val balcDepth = 1.45f
        val units = max(2, (bw / 4.2f).toInt())
        val hd = bd * 0.5f

        for (f in 0 until floors) {
            val ly = y0 + (f + 0.5f) * (h / floors)
            val slabTarget = if (f % 2 == 0) concCore else concDet
            // Плита балкона на лицевой стороне (+Z) и задней (-Z)
            tr.box(slabTarget, 0f, ly, hd + balcDepth * 0.5f, bw + 0.4f, 0.28f, balcDepth, 0.14f, includeBottom = true)
            if (f % 2 == 0) {
                tr.box(concDet, 0f, ly, -(hd + balcDepth * 0.45f), bw + 0.3f, 0.26f, balcDepth * 0.9f, 0.14f)
            }
            // Переднее бетонное/металлическое ограждение с теневой щелью снизу и верхним поручнем
            val railZ = hd + balcDepth - 0.10f
            tr.box(concDet, 0f, ly + 0.58f, railZ, bw + 0.2f, 0.72f, 0.15f, 0.15f)
            tr.box(metalDet, 0f, ly + 1.06f, railZ, bw + 0.26f, 0.09f, 0.18f, 0.2f)

            if (frontRow) {
                // Межквартирные перегородки на балконах (создают глубокие 3D-ячейки!)
                for (u in 0..units) {
                    val ux = -bw * 0.5f + bw * (u.toFloat() / units)
                    tr.box(concDet, ux, ly + 1.35f, hd + balcDepth * 0.48f, 0.22f, 2.45f, balcDepth * 0.95f, 0.15f)
                    // Внешний блок кондиционера на части балконов (ULTRA)
                    if (u < units && rnd.nextFloat() < 0.55f) {
                        tr.box(metalUltra, ux + 0.72f, ly + 0.48f, hd + 0.38f, 0.85f, 0.62f, 0.36f, 0.25f)
                    }
                }
            }
        }
    }

    /**
     * Реальная 3D зигзагообразная наружная стальная пожарная лестница (площадки + диагональные марши).
     */
    private fun buildFireEscape(
        tr: BuildingTransform,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        sideX: Float,
        y0: Float,
        y1: Float,
        zCenter: Float,
        dirX: Float
    ) {
        val h = y1 - y0
        val flights = (h / 3.8f).toInt().coerceIn(2, 10)
        val stepH = h / flights
        val outX = sideX + dirX * 0.85f
        val spanZ = 3.6f

        // Вертикальные несущие стойки лестницы
        tr.box(metalDet, outX + dirX * 0.55f, (y0 + y1) * 0.5f, zCenter - spanZ * 0.5f, 0.14f, h, 0.14f, 0.2f)
        tr.box(metalDet, outX + dirX * 0.55f, (y0 + y1) * 0.5f, zCenter + spanZ * 0.5f, 0.14f, h, 0.14f, 0.2f)

        for (k in 0 until flights) {
            val ya = y0 + k * stepH
            val yb = ya + stepH
            val zFrom = if (k % 2 == 0) zCenter - spanZ * 0.42f else zCenter + spanZ * 0.42f
            val zTo = if (k % 2 == 0) zCenter + spanZ * 0.42f else zCenter - spanZ * 0.42f
            // Горизонтальная площадка + перила
            tr.box(metalDet, outX, ya, zCenter, 1.35f, 0.14f, spanZ, 0.2f, includeBottom = true)
            tr.box(metalUltra, outX + dirX * 0.62f, ya + 0.95f, zCenter, 0.08f, 0.10f, spanZ, 0.2f)
            // Диагональный марш (2 тетивы)
            tr.strut(metalDet, outX - 0.28f, ya + 0.05f, zFrom, outX - 0.28f, yb - 0.05f, zTo, 0.11f)
            tr.strut(metalDet, outX + 0.28f, ya + 0.05f, zFrom, outX + 0.28f, yb - 0.05f, zTo, 0.11f)
        }
    }

    /**
     * Детализированная 3D-кровля Токио:
     * 4 отдельные стены парапета вокруг углублённой крыши, машинный пентхаус, бак на 4 опорах, чиллеры и антенны.
     */
    private fun buildRooftopDeck(
        tr: BuildingTransform,
        concCore: WorldBatchBuilder,
        concDet: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        beaconB: WorldBatchBuilder,
        cx: Float,
        topY: Float,
        cz: Float,
        w: Float,
        d: Float,
        frontRow: Boolean,
        rnd: Random
    ) {
        val hw = w * 0.5f; val hd = d * 0.5f
        val paraH = 1.35f
        val paraT = 0.48f
        // 4 отдельные стены парапета (видна реальная глубина крыши!)
        tr.box(concCore, cx, topY + paraH * 0.5f, cz + hd - paraT * 0.5f, w + 0.2f, paraH, paraT, 0.14f)
        tr.box(concCore, cx, topY + paraH * 0.5f, cz - hd + paraT * 0.5f, w + 0.2f, paraH, paraT, 0.14f)
        tr.box(concCore, cx + hw - paraT * 0.5f, topY + paraH * 0.5f, cz, paraT, paraH, d + 0.2f, 0.14f)
        tr.box(concCore, cx - hw + paraT * 0.5f, topY + paraH * 0.5f, cz, paraT, paraH, d + 0.2f, 0.14f)
        // Металлический отлив по верхней кромке парапета (убирает плоский срез крыши!)
        if (frontRow) {
            tr.box(metalDet, cx, topY + paraH + 0.08f, cz + hd - paraT * 0.5f, w + 0.32f, 0.16f, paraT + 0.14f, 0.2f)
            tr.box(metalDet, cx, topY + paraH + 0.08f, cz - hd + paraT * 0.5f, w + 0.32f, 0.16f, paraT + 0.14f, 0.2f)
        }

        // Лифтовая шахта / пентхаус с тёмной вентиляционной решёткой
        val pW = (w * 0.36f).coerceIn(3.2f, 9.5f)
        val pD = (d * 0.34f).coerceIn(3.2f, 8.5f)
        val pH = 3.2f + rnd.nextFloat() * 3.2f
        val px = cx + w * 0.14f; val pz = cz - d * 0.12f
        tr.box(concDet, px, topY + pH * 0.5f, pz, pW, pH, pD, 0.13f)
        tr.box(metalDet, px, topY + pH + 0.18f, pz, pW + 0.35f, 0.36f, pD + 0.35f, 0.18f)
        // Металлическая жалюзийная решётка машинного зала
        tr.box(metalDet, px, topY + pH * 0.58f, pz + pD * 0.51f, pW * 0.62f, pH * 0.45f, 0.24f, 0.22f)

        // Водонапорный бак на 4 стальных опорах (знаковый силуэт крыш Токио!)
        if (w > 9f && d > 9f) {
            val tx = cx - w * 0.22f; val tz = cz + d * 0.16f
            val legH = 1.6f
            val tankR = (min(w, d) * 0.13f).coerceIn(1.2f, 2.3f)
            val tankH = 2.4f + rnd.nextFloat() * 1.4f
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    tr.box(metalDet, tx + sx * tankR * 0.55f, topY + legH * 0.5f, tz + sz * tankR * 0.55f, 0.22f, legH, 0.22f, 0.2f)
                }
            }
            val (cylX, cylZ) = cylinderPoly(tankR, tankR, 8)
            tr.prism(concDet, cylX, cylZ, tx, tz, topY + legH, topY + legH + tankH, 0.18f)
            tr.box(metalUltra, tx, topY + legH + tankH + 0.2f, tz, tankR * 1.3f, 0.22f, tankR * 1.3f, 0.2f)
        }

        // Парные HVAC-чиллеры и трубы вентиляции на переднем ряду (ULTRA)
        if (frontRow) {
            val hvacX = cx - w * 0.18f; val hvacZ = cz - d * 0.20f
            tr.box(metalDet, hvacX, topY + 1.05f, hvacZ, 2.6f, 2.1f, 1.8f, 0.22f)
            tr.box(metalUltra, hvacX, topY + 2.25f, hvacZ, 1.6f, 0.45f, 1.4f, 0.25f)
            tr.box(metalUltra, cx + w * 0.25f, topY + 0.55f, cz + d * 0.22f, 0.45f, 0.45f, d * 0.36f, 0.25f)
            tr.box(metalUltra, cx + w * 0.28f, topY + 4.4f, cz + d * 0.24f, 0.18f, 8.2f, 0.18f, 0.2f)
        }

        // Высокая мачта и мигающий авиационный маячок на высотках
        if (topY > 62f) {
            val spireH = 14f + rnd.nextFloat() * 24f
            tr.box(metalDet, cx, topY + spireH * 0.5f, cz, 0.48f, spireH, 0.48f, 0.2f)
            tr.box(metalUltra, cx, topY + spireH * 0.35f, cz, 2.6f, 0.18f, 0.18f, 0.2f)
            tr.emissive(beaconB, cx, topY + spireH + 0.7f, cz, 1.05f, 1.05f, 1.05f, 0.85f)
        }
    }

    /**
     * Заселяет 32 чанка 3D-городом ночного Токио (370 разнообразных объёмных зданий, 10 архетипов).
     */
    fun populateCity(
        t: Track,
        numChunks: Int,
        lodB: (Int, Int, WorldMaterialType) -> WorldBatchBuilder,
        neonLights: MutableList<WorldPointLight>
    ) {
        val segsPerChunk = t.n / numChunks
        val neonPalette = arrayOf(
            floatArrayOf(1.0f, 0.22f, 0.42f),
            floatArrayOf(0.16f, 0.78f, 1.0f),
            floatArrayOf(1.0f, 0.64f, 0.18f),
            floatArrayOf(0.20f, 0.90f, 0.58f),
            floatArrayOf(0.95f, 0.82f, 0.45f)
        )

        val rnd = Random(2029)
        var placed = 0
        var tries = 0
        val placedX = FloatArray(520)
        val placedZ = FloatArray(520)
        val placedR = FloatArray(520)

        // === 3A. ПРИДОРОЖНЫЕ ЯПОНСКИЕ ДЕРЕВЬЯ (ЖИЛОЙ РАЙОН И ЖИВОПИСНЫЕ ДУГИ) ===
        for (seg in 4 until t.n step 11) {
            if (t.isBridge[seg] || t.isTunnel[seg]) continue
            if (t.section[seg] == 1 && seg % 22 != 0) continue
            val side = if ((seg / 11) % 2 == 0) 1f else -1f
            val off = t.halfWidth[seg] + 3.15f
            val tx = t.cx[seg] + t.lx(seg) * side * off
            val tz = t.cz[seg] + t.lz(seg) * side * off
            val chT = (seg / segsPerChunk).coerceIn(0, numChunks - 1)
            val trunkB = lodB(0, chT, WorldMaterialType.DARK_METAL)
            val leafB = lodB(0, chT, WorldMaterialType.FOLIAGE)
            val treeH = 4.8f + rnd.nextFloat() * 2.8f
            val yawT = rnd.nextFloat() * 6.28f
            val trT = BuildingTransform(tx, tz, yawT)
            trT.box(trunkB, 0f, 0.20f, 0f, 1.35f, 0.08f, 1.35f, 0.3f)
            trT.box(trunkB, 0f, treeH * 0.44f, 0f, 0.30f, treeH * 0.85f, 0.30f, 0.25f)
            val crR = 1.65f + rnd.nextFloat() * 0.75f
            val (cX1, cZ1) = cylinderPoly(crR, crR * 0.92f, 7)
            val (cX2, cZ2) = cylinderPoly(crR * 0.82f, crR * 0.86f, 7)
            val (cX3, cZ3) = cylinderPoly(crR * 0.56f, crR * 0.56f, 6)
            trT.prism(leafB, cX1, cZ1, 0f, 0f, treeH * 0.56f, treeH * 0.92f, 0.35f)
            trT.prism(leafB, cX2, cZ2, 0.35f, -0.25f, treeH * 0.82f, treeH * 1.18f, 0.35f)
            trT.prism(leafB, cX3, cZ3, -0.25f, 0.20f, treeH * 1.08f, treeH * 1.38f, 0.35f)
        }

        // === 3B. ДВУХПРОХОДНАЯ ЗАСТРОЙКА: СПЛОШНОЙ УЛИЧНЫЙ ПЕРВЫЙ РЯД + ГЛУБОКИЕ ВТОРОЙ И ТРЕТИЙ РЯДЫ ===
        val frontSegSteps = ArrayList<Pair<Int, Float>>(260)
        for (s in 2 until t.n step 8) {
            if (t.isBridge[s] || t.isTunnel[s]) continue
            frontSegSteps.add(Pair(s, 1f))
            frontSegSteps.add(Pair(s, -1f))
        }
        var frontCursor = 0

        while (placed < 455 && tries < 9500) {
            tries++
            val x: Float
            val z: Float
            val isFrontStreetPass = frontCursor < frontSegSteps.size
            val nearRoad = isFrontStreetPass || (placed % 4 != 3)
            val refSeg: Int
            if (isFrontStreetPass) {
                val (fSeg, fSide) = frontSegSteps[frontCursor++]
                refSeg = fSeg
                val off = t.halfWidth[refSeg] + 12.2f + rnd.nextFloat() * 4.5f
                x = t.cx[refSeg] + t.lx(refSeg) * fSide * off
                z = t.cz[refSeg] + t.lz(refSeg) * fSide * off
            } else if (nearRoad) {
                refSeg = rnd.nextInt(t.n)
                val side = if (rnd.nextBoolean()) 1f else -1f
                val off = t.halfWidth[refSeg] + 24f + rnd.nextFloat() * 68f
                x = t.cx[refSeg] + t.lx(refSeg) * side * off
                z = t.cz[refSeg] + t.lz(refSeg) * side * off
            } else {
                x = -540f + rnd.nextFloat() * 1480f
                z = -590f + rnd.nextFloat() * 1340f
                refSeg = t.nearest(x, z)
            }

            // Поиск ближайшей точки трассы
            var nearestSeg = refSeg
            var nearestDist2 = Float.MAX_VALUE
            for (k in 0 until t.n step 2) {
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val d2 = dx * dx + dz * dz
                if (d2 < nearestDist2) { nearestDist2 = d2; nearestSeg = k }
            }
            val secType = t.section[nearestSeg]

            // 10 настоящих 3D-архетипов Токио, распределённых по характеру секций A / B / C
            val roll = rnd.nextFloat()
            // Плавный переход между 3 районами города по позиции на трассе (с перехлёстом на границах)
            val zoneRoll = rnd.nextFloat()
            val effectiveZone = when {
                nearestSeg in 325..365 -> if (zoneRoll < 0.5f) 0 else 1
                nearestSeg in 645..685 -> if (zoneRoll < 0.5f) 1 else 2
                else -> secType
            }

            val archetype = when (effectiveZone) {
                // Участок A — Japanese Residential Street (2-4 этажные жилые дома, балконы, гаражи, узкие улочки)
                0 -> when {
                    roll < 0.38f -> 2                   // Tokyo Residential Mansion (балконы, кондиционеры, внешние лестницы)
                    roll < 0.68f -> 7                   // Showa Neighborhood House / Garage Block (2-3 этажа)
                    roll < 0.84f -> 4                   // Узкий токийский дом (Pencil House 3-4 этажа)
                    roll < 0.94f -> 10                  // Небольшая районная парковка
                    else -> 1                           // Угловой жилой дом с магазином на 1 этаже
                }
                // Участок B — Japanese Shopping Street (раменные, рестораны, магазины, вертикальные вывески)
                1 -> when {
                    roll < 0.44f -> 7                   // Showa / Ramen & Izakaya Shopfront (витрины, навесы, вывески)
                    roll < 0.68f -> 4                   // Узкое торговое здание с вертикальными иероглифами
                    roll < 0.84f -> 1                   // Торговая галерея с козырьками
                    roll < 0.94f -> 2                   // Жилой дом над магазинами
                    else -> 10                          // Многоуровневая парковка торгового квартала
                }
                // Участок C — Urban Night Road (более широкая улица, 4-8 этажные дома, перекрёстки)
                else -> when {
                    roll < 0.28f -> 1                   // Multi-Bay Urban Commercial + Arcade
                    roll < 0.52f -> 2                   // Mid-Rise Tokyo Mansion (5-7 этажей)
                    roll < 0.70f -> 8                   // Concrete Urban Office / Apartment Block
                    roll < 0.84f -> 6                   // Louvered Urban Mid-Rise
                    roll < 0.93f -> 10                  // Multi-Level Urban Parking Garage
                    else -> 3                           // Cylindrical Corner Building
                }
            }

            val bw: Float; val bd: Float; val bh: Float
            val zoneHeightMul = when (effectiveZone) {
                0 -> 0.78f   // Участок A: 2-4 этажа (6.5..15 м)
                1 -> 0.88f   // Участок B: 2-5 этажей (7.5..18 м)
                else -> 1.32f // Участок C: 4-8 этажей (14..32 м)
            }
            when (archetype) {
                0 -> { bw = 15f + rnd.nextFloat() * 8f;  bd = 13f + rnd.nextFloat() * 7f;  bh = (16f + rnd.nextFloat() * 12f) * zoneHeightMul }
                1 -> { bw = 14f + rnd.nextFloat() * 9f;  bd = 12f + rnd.nextFloat() * 7f;  bh = (11f + rnd.nextFloat() * 11f) * zoneHeightMul }
                2 -> { bw = 13f + rnd.nextFloat() * 9f;  bd = 10f + rnd.nextFloat() * 6f;  bh = (9.5f + rnd.nextFloat() * 10f) * zoneHeightMul }
                3 -> { bw = 15f + rnd.nextFloat() * 7f;  bd = 13f + rnd.nextFloat() * 6f;  bh = (14f + rnd.nextFloat() * 12f) * zoneHeightMul }
                4 -> { bw = 7.2f + rnd.nextFloat() * 3.4f; bd = 8.0f + rnd.nextFloat() * 3.8f; bh = (10.5f + rnd.nextFloat() * 10f) * zoneHeightMul }
                5 -> { bw = 20f + rnd.nextFloat() * 6f;  bd = 13f + rnd.nextFloat() * 6f;  bh = (18f + rnd.nextFloat() * 14f) * zoneHeightMul }
                6 -> { bw = 15f + rnd.nextFloat() * 8f;  bd = 13f + rnd.nextFloat() * 7f;  bh = (15f + rnd.nextFloat() * 13f) * zoneHeightMul }
                7 -> { bw = 11f + rnd.nextFloat() * 8f;  bd = 9.5f + rnd.nextFloat() * 6.5f; bh = (7.2f + rnd.nextFloat() * 6.8f) * zoneHeightMul }
                8 -> { bw = 14f + rnd.nextFloat() * 8f;  bd = 12f + rnd.nextFloat() * 7f;  bh = (14f + rnd.nextFloat() * 13f) * zoneHeightMul }
                10 -> { bw = 15f + rnd.nextFloat() * 8f; bd = 13f + rnd.nextFloat() * 6f;  bh = (10.5f + rnd.nextFloat() * 7.5f) * zoneHeightMul }
                else -> { bw = 15f + rnd.nextFloat() * 8f; bd = 13f + rnd.nextFloat() * 7f; bh = (16f + rnd.nextFloat() * 12f) * zoneHeightMul }
            }

            // Строгая проверка зазора до дороги (ни одно здание и ни один балкон/козырёк не залезет на трассу!)
            val footprintR = 0.56f * sqrt(bw * bw + bd * bd) + 1.4f
            val minSafeDist = t.halfWidth[nearestSeg] + 4.4f + footprintR
            if (nearestDist2 < minSafeDist * minSafeDist) continue

            var clearRoad = true
            for (k in 0 until t.n step 4) {
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val req = t.halfWidth[k] + 4.2f + footprintR
                if (dx * dx + dz * dz < req * req) { clearRoad = false; break }
            }
            if (!clearRoad) continue

            // Проверка, чтобы соседние здания не втыкались друг в друга (чистые переулки Токио!)
            var clearBuildings = true
            for (p in 0 until placed) {
                val dx = x - placedX[p]; val dz = z - placedZ[p]
                val minGap = footprintR + placedR[p] - 1.2f
                if (dx * dx + dz * dz < minGap * minGap) { clearBuildings = false; break }
            }
            if (!clearBuildings) continue



            placedX[placed] = x
            placedZ[placed] = z
            placedR[placed] = footprintR

            val ch = (nearestSeg / segsPerChunk).coerceIn(0, numChunks - 1)
            val concCore = lodB(0, ch, WorldMaterialType.CONCRETE)
            val concDet = lodB(1, ch, WorldMaterialType.CONCRETE)
            val concUltra = lodB(2, ch, WorldMaterialType.CONCRETE)
            val metalCore = lodB(0, ch, WorldMaterialType.DARK_METAL)
            val metalDet = lodB(1, ch, WorldMaterialType.DARK_METAL)

            // Междомовые провода над узкими проходами (характерный силуэт жилых и торговых улочек Японии)
            if (placed > 0 && effectiveZone != 2) {
                for (prev in (placed - 1) downTo max(0, placed - 12)) {
                    val dx = x - placedX[prev]; val dz = z - placedZ[prev]
                    val dist = sqrt(dx * dx + dz * dz)
                    if (dist in 14f..28f) {
                        val wireY = min(bh, 8.8f) - 0.6f
                        metalDet.cable(x, wireY, z, placedX[prev], wireY - 0.35f, placedZ[prev], 0.025f)
                        metalDet.cable(x, wireY + 0.45f, z, placedX[prev], wireY + 0.10f, placedZ[prev], 0.025f)
                        break
                    }
                }
            }
            val metalUltra = lodB(2, ch, WorldMaterialType.DARK_METAL)
            val neonB = lodB(0, ch, WorldMaterialType.NEON_SIGN)
            val propB = lodB(0, ch, WorldMaterialType.PROP_ATLAS)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val beaconB = lodB(0, ch, WorldMaterialType.AVIATION_BEACON)

            val facadeMat = when (archetype) {
                0, 9 -> if (rnd.nextBoolean()) WorldMaterialType.CURTAIN_TOWER else WorldMaterialType.GLASS_TOWER
                3, 5 -> WorldMaterialType.GLASS_TOWER
                1 -> if (rnd.nextFloat() < 0.45f) WorldMaterialType.TERRACOTTA_TOWER else WorldMaterialType.COMMERCIAL_TOWER
                4 -> WorldMaterialType.COMMERCIAL_TOWER
                2 -> if (rnd.nextFloat() < 0.32f) WorldMaterialType.TERRACOTTA_TOWER else WorldMaterialType.RESIDENTIAL_TOWER
                6 -> if (rnd.nextBoolean()) WorldMaterialType.TECH_TOWER else WorldMaterialType.CURTAIN_TOWER
                8 -> WorldMaterialType.BRUTALIST_TOWER
                else -> WorldMaterialType.SHOWA_BLOCK
            }
            val bodyB = lodB(0, ch, facadeMat)

            val uvOx = rnd.nextFloat() * 4f
            val uvOy = rnd.nextFloat() * 4f
            val uvScale = when (facadeMat) {
                WorldMaterialType.GLASS_TOWER, WorldMaterialType.CURTAIN_TOWER -> 0.030f
                WorldMaterialType.TECH_TOWER -> 0.034f
                WorldMaterialType.BRUTALIST_TOWER, WorldMaterialType.TERRACOTTA_TOWER -> 0.036f
                WorldMaterialType.COMMERCIAL_TOWER -> 0.040f
                WorldMaterialType.RESIDENTIAL_TOWER -> 0.044f
                else -> 0.052f
            }

            // Поворачиваем здание лицом (+Z) строго к ближайшему участку трассы (создаёт живые городские улицы!)
            val toRoadX = t.cx[nearestSeg] - x
            val toRoadZ = t.cz[nearestSeg] - z
            val toRoadLen = max(0.01f, sqrt(toRoadX * toRoadX + toRoadZ * toRoadZ))
            val faceRoadYaw = atan2(toRoadX / toRoadLen, toRoadZ / toRoadLen)
            val isFrontRow = toRoadLen < 78f
            val tr = BuildingTransform(x, z, faceRoadYaw)

            when (archetype) {
                0 -> {
                    // === АРХЕТИП 0: ВОСЬМИГРАННЫЙ НЕБОСКРЁБ СИНДЗЮКУ С ЭКЗОСКЕЛЕТОМ И МЕХ. ЭТАЖОМ ===
                    val podH = 7.5f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    val midY = bh * 0.56f
                    val mechH = 4.2f
                    val chCut = min(bw, bd) * 0.22f
                    // Нижняя восьмигранная стеклянная секция (утоплена внутри экзоскелета)
                    val (oX1, oZ1) = chamferPoly(bw * 0.46f, bd * 0.46f, chCut)
                    tr.prism(bodyB, oX1, oZ1, 0f, 0f, podH + 0.8f, midY, uvScale, uvOx, uvOy, capTop = false)
                    // Утопленный тёмный механический этаж (перетяжка башни!)
                    val (mX, mZ) = chamferPoly(bw * 0.42f, bd * 0.42f, chCut * 0.9f)
                    tr.prism(metalCore, mX, mZ, 0f, 0f, midY, midY + mechH, 0.16f, capTop = false)
                    // Верхняя зауженная восьмигранная секция (чистый плоский срез + стальная корона без клиппинга!)
                    val (oX2, oZ2) = chamferPoly(bw * 0.39f, bd * 0.39f, chCut * 0.85f)
                    tr.prism(bodyB, oX2, oZ2, 0f, 0f, midY + mechH, bh, uvScale, uvOx + 0.3f, uvOy)
                    // 8 стальных пилонов верхней секции + кольцевая корона на крыше
                    val (eX2, eZ2) = chamferPoly(bw * 0.405f, bd * 0.405f, chCut * 0.85f)
                    for (k in 0 until 8 step 2) {
                        tr.box(metalDet, eX2[k], (midY + mechH + bh) * 0.5f, eZ2[k], 0.58f, bh - (midY + mechH), 0.58f, 0.18f)
                    }
                    val (crX, crZ) = chamferPoly(bw * 0.42f, bd * 0.42f, chCut * 0.85f)
                    tr.prism(metalCore, crX, crZ, 0f, 0f, bh - 0.55f, bh + 0.65f, 0.16f)

                    // 8 реальных 3D-колонн по всем 8 углам нижнего экзоскелета + кольцевые пояса
                    val (eX, eZ) = chamferPoly(bw * 0.49f, bd * 0.49f, chCut)
                    for (k in 0 until 8) {
                        tr.box(concCore, eX[k], (podH + midY) * 0.5f, eZ[k], 0.95f, midY - podH, 0.95f, 0.12f)
                    }
                    for (ringY in floatArrayOf(podH + (midY - podH) * 0.5f, midY, midY + mechH)) {
                        val (rX, rZ) = chamferPoly(bw * 0.50f, bd * 0.50f, chCut)
                        tr.prism(metalCore, rX, rZ, 0f, 0f, ringY - 0.45f, ringY + 0.45f, 0.15f)
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh + 0.65f, 0f, bw * 0.60f, bd * 0.60f, isFrontRow, rnd)
                }

                1 -> {
                    // === АРХЕТИП 1: КОММЕРЧЕСКАЯ БАШНЯ СИБУИ С УТОПЛЕННЫМИ ОКНАМИ, КОЛОННАДОЙ И 3D-ВЫВЕСКАМИ ===
                    val podH = 6.8f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    val frameDepth = 0.68f
                    // Утопленное стеклянное ядро (физически сидит на 0.68м ВНУТРИ бетонного каркаса!)
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - frameDepth * 2f, bh - podH, bd - frameDepth * 2f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        bw, bd, podH + 0.8f, bh,
                        baysX = max(3, (bw / 4.2f).toInt()),
                        baysZ = max(2, (bd / 4.8f).toInt()),
                        floorStep = 4.2f,
                        frameDepth = frameDepth,
                        frontRow = isFrontRow
                    )

                    // Вынесенная боковая вертикальная шахта вентиляции/лифта
                    tr.box(concDet, bw * 0.5f + 0.95f, bh * 0.48f, -bd * 0.15f, 1.9f, bh * 0.96f, bd * 0.34f, 0.12f)

                    // 2-3 вертикальные 3D неоновые вывески на стальных фермах со стороны дороги (+Z)
                    val signCount = if (isFrontRow) 2 + rnd.nextInt(2) else 1
                    for (sc in 0 until signCount) {
                        val signIdx = 8 + rnd.nextInt(8)
                        val sH = 8.0f + rnd.nextFloat() * 8.5f
                        val sW = 2.1f + rnd.nextFloat() * 1.1f
                        val sy = podH + 5.5f + rnd.nextFloat() * max(2f, bh - podH - sH - 3f)
                        val sx = (sc - (signCount - 1) * 0.5f) * (bw * 0.36f)
                        val sz = bd * 0.5f + 1.55f
                        tr.box(metalDet, sx, sy + sH * 0.32f, bd * 0.5f + 0.72f, 0.22f, 0.22f, 1.55f, 0.2f)
                        tr.box(metalDet, sx, sy - sH * 0.32f, bd * 0.5f + 0.72f, 0.22f, 0.22f, 1.55f, 0.2f)
                        tr.neonSign(neonB, sx, sy, sz, sW, sH, 0.42f, signIdx)
                        if (isFrontRow && sc == 0) {
                            val nc = neonPalette[signIdx % neonPalette.size]
                            neonLights.add(WorldPointLight(tr.wx(sx, sz + 1.4f), sy.coerceAtMost(22f), tr.wz(sx, sz + 1.4f), nc[0], nc[1], nc[2]))
                        }
                    }

                    // Крышный рекламный билборд на стальной ферме с мостиком
                    val bbSign = rnd.nextInt(8)
                    val bbW = min(bw * 0.86f, 16f); val bbH = 6.5f + rnd.nextFloat() * 3.5f
                    tr.box(metalDet, -bbW * 0.32f, bh + 2.2f, bd * 0.28f, 0.42f, 4.4f, 0.42f, 0.2f)
                    tr.box(metalDet, bbW * 0.32f, bh + 2.2f, bd * 0.28f, 0.42f, 4.4f, 0.42f, 0.2f)
                    tr.box(metalUltra, 0f, bh + 2.1f, bd * 0.28f + 0.85f, bbW * 1.04f, 0.24f, 0.95f, 0.2f)
                    tr.neonSign(neonB, 0f, bh + 2.2f + bbH * 0.5f, bd * 0.28f, bbW, bbH, 0.58f, bbSign)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                2 -> {
                    // === АРХЕТИП 2: ЯПОНСКИЙ ЖИЛОЙ MANSION С ГЛУБОКИМИ 3D-БАЛКОНАМИ И НАРУЖНОЙ ЛЕСТНИЦЕЙ ===
                    val podH = 4.6f
                    // Цокольный этаж с входной группой
                    tr.box(concCore, 0f, podH * 0.5f, 0f, bw + 0.4f, podH, bd + 0.4f, 0.12f)
                    tr.box(bodyB, 0f, podH * 0.48f, bd * 0.5f + 0.05f, bw * 0.36f, podH * 0.72f, 0.4f, uvScale, uvOx, uvOy)
                    tr.box(metalDet, 0f, podH - 0.35f, bd * 0.5f + 1.0f, bw * 0.44f, 0.22f, 2.0f, 0.2f)

                    // Утопленное тело здания с квартирами + реальные 3D-балконы с перегородками и перилами!
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - 0.6f, bh - podH, bd - 0.6f, uvScale, uvOx, uvOy)
                    buildBalconyFacade(tr, concCore, concDet, metalDet, metalUltra, bw - 0.4f, bd - 0.6f, podH + 0.4f, bh - 0.6f, isFrontRow, rnd)

                    // Боковые глухие торцы с выступающими пилонами
                    for (sx in floatArrayOf(-1f, 1f)) {
                        tr.box(concCore, sx * (bw * 0.5f), bh * 0.5f, 0f, 0.72f, bh, bd + 0.4f, 0.12f)
                    }
                    // Вынесенная внешняя лестничная башня сбоку (знаковый элемент японских домов!)
                    val stairX = bw * 0.5f + 1.65f
                    tr.box(concCore, stairX, (bh + 3.2f) * 0.5f, -bd * 0.12f, 2.8f, bh + 3.2f, 4.2f, 0.13f)
                    if (isFrontRow) {
                        buildFireEscape(tr, metalDet, metalUltra, -bw * 0.5f - 0.35f, podH, bh - 2.5f, 0f, -1f)
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                3 -> {
                    // === АРХЕТИП 3: ЦИЛИНДРИЧЕСКАЯ УГЛОВАЯ БАШНЯ В СТИЛЕ SHIBUYA 109 + БОКОВОЕ КРЫЛО ===
                    val drumR = min(bw, bd) * 0.44f
                    val drumZ = bd * 0.22f
                    val drumH = bh
                    val (cylInX, cylInZ) = cylinderPoly(drumR - 0.45f, drumR - 0.45f, 12)
                    val (cylOutX, cylOutZ) = cylinderPoly(drumR + 0.18f, drumR + 0.18f, 12)

                    // Главный 12-гранный цилиндр из стекла
                    tr.prism(bodyB, cylInX, cylInZ, 0f, drumZ, 0f, drumH, uvScale, uvOx, uvOy)
                    // 12 вертикальных металлических рёбер и кольцевые карнизы по высоте цилиндра
                    for (k in 0 until 12) {
                        val a = (k.toDouble() * 2.0 * PI / 12.0).toFloat()
                        val rx = cos(a) * (drumR - 0.10f)
                        val rz = drumZ + sin(a) * (drumR - 0.10f)
                        val targetRib = if (k % 2 == 0) metalCore else metalDet
                        tr.box(targetRib, rx, drumH * 0.5f, rz, 0.36f, drumH, 0.36f, 0.2f)
                    }
                    val rings = (drumH / 6.5f).toInt().coerceIn(3, 8)
                    for (r in 1..rings) {
                        val ry = drumH * (r.toFloat() / (rings + 1))
                        tr.prism(concCore, cylOutX, cylOutZ, 0f, drumZ, ry - 0.34f, ry + 0.34f, 0.14f)
                    }
                    // Изогнутый козырёк входа у подножия цилиндра
                    val (canX, canZ) = cylinderPoly(drumR + 1.55f, drumR + 1.55f, 12)
                    tr.prism(metalDet, canX, canZ, 0f, drumZ, 4.6f, 5.15f, 0.18f)
                    // Цилиндрическая надстройка-корона с металлическим карнизом (БЕЗ квадратной голубой плиты!)
                    val (topRingX, topRingZ) = cylinderPoly(drumR + 0.35f, drumR + 0.35f, 12)
                    tr.prism(metalCore, topRingX, topRingZ, 0f, drumZ, drumH - 0.5f, drumH + 0.6f, 0.16f)
                    val (topX, topZ) = cylinderPoly(drumR * 0.64f, drumR * 0.64f, 12)
                    tr.prism(concCore, topX, topZ, 0f, drumZ, drumH + 0.6f, drumH + 5.2f, 0.15f)

                    // Примыкающее ступенчатое крыло строго позади цилиндра (точный offsetZ, без пересечения!)
                    val wingH = bh * 0.74f
                    val wingZ = -bd * 0.24f
                    val wingW = bw * 0.96f
                    val wingD = bd * 0.56f
                    tr.box(bodyB, 0f, wingH * 0.5f, wingZ, wingW - 1.1f, wingH, wingD - 1.1f, uvScale, uvOx + 0.5f, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        wingW, wingD, 4.5f, wingH,
                        baysX = 3, baysZ = 2, floorStep = 5.0f, frameDepth = 0.55f, frontRow = isFrontRow, offsetZ = wingZ
                    )
                    // Изогнутая вывеска перед цилиндром
                    val signIdx = rnd.nextInt(8)
                    tr.neonSign(neonB, 0f, drumH * 0.74f, drumZ + drumR + 0.55f, drumR * 1.15f, 4.4f, 0.45f, signIdx)
                    if (isFrontRow) {
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(tr.wx(0f, drumZ + drumR + 2.0f), (drumH * 0.6f).coerceAtMost(24f), tr.wz(0f, drumZ + drumR + 2.0f), nc[0], nc[1], nc[2]))
                    }
                }

                4 -> {
                    // === АРХЕТИП 4: УЗКИЙ ТОКИЙСКИЙ PENCIL-BUILDING С ЭРКЕРАМИ И ПОЖАРНОЙ ЛЕСТНИЦЕЙ ===
                    val podH = 4.8f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    // Основной узкий корпус с утопленным стеклом и выступающими 3D-эркерами на чётных этажах!
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - 0.7f, bh - podH, bd - 0.7f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        bw, bd, podH + 0.6f, bh,
                        baysX = 2, baysZ = 2, floorStep = 3.8f, frameDepth = 0.48f, frontRow = isFrontRow
                    )
                    // Выступающие 3D-рамки окон (bay boxes) на лицевом фасаде
                    val bayCount = ((bh - podH) / 7.2f).toInt().coerceIn(2, 6)
                    for (bIdx in 0 until bayCount) {
                        val by = podH + 3.6f + bIdx * 7.2f
                        if (by + 2.0f > bh) break
                        tr.box(metalDet, 0f, by, bd * 0.5f + 0.38f, bw * 0.76f, 2.6f, 0.76f, 0.16f, includeBottom = true)
                        tr.box(bodyB, 0f, by, bd * 0.5f + 0.78f, bw * 0.66f, 2.15f, 0.12f, uvScale, uvOx, uvOy)
                    }
                    // Зигзагообразная внешняя пожарная лестница сбоку
                    buildFireEscape(tr, metalDet, metalUltra, bw * 0.5f + 0.1f, podH, bh - 2.0f, 0f, 1f)
                    // Вертикальная вывеска и трубы вентиляции
                    val signIdx = 8 + rnd.nextInt(8)
                    val sH = bh * 0.56f
                    tr.neonSign(neonB, -bw * 0.5f - 0.85f, bh * 0.56f, bd * 0.25f, 2.2f, sH, 0.44f, signIdx)
                    tr.box(metalUltra, bw * 0.35f, bh * 0.5f, -bd * 0.5f - 0.28f, 0.36f, bh, 0.36f, 0.2f)
                    if (isFrontRow) {
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(tr.wx(-bw * 0.5f - 2.0f, bd * 0.5f), (bh * 0.45f).coerceAtMost(22f), tr.wz(-bw * 0.5f - 2.0f, bd * 0.5f), nc[0], nc[1], nc[2]))
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                5 -> {
                    // === АРХЕТИП 5: БАШНИ-БЛИЗНЕЦЫ С ОБЩИМ ПОДИУМОМ И 3D СТЕКЛЯННЫМ МОСТОМ (SKYBRIDGE) ===
                    val podH = 9.0f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    val gap = bw * 0.22f
                    val tW = (bw - gap) * 0.48f
                    val tD = bd * 0.86f
                    val hLeft = bh
                    val hRight = bh * (0.78f + rnd.nextFloat() * 0.16f)
                    val xL = -(gap * 0.5f + tW * 0.5f)
                    val xR = +(gap * 0.5f + tW * 0.5f)

                    // Левая и правая башни со скошенными гранями и 3D-рёбрами (без клиппинга кровли!)
                    val (pLX, pLZ) = chamferPoly(tW * 0.48f, tD * 0.48f, tW * 0.16f)
                    tr.prism(bodyB, pLX, pLZ, xL, 0f, podH + 0.8f, hLeft, uvScale, uvOx, uvOy)
                    tr.prism(bodyB, pLX, pLZ, xR, 0f, podH + 0.8f, hRight, uvScale, uvOx + 0.4f, uvOy)

                    for (txp in floatArrayOf(xL, xR)) {
                        val th = if (txp < 0f) hLeft else hRight
                        for (sx in floatArrayOf(-1f, 1f)) {
                            for (sz in floatArrayOf(-1f, 1f)) {
                                tr.box(concCore, txp + sx * tW * 0.45f, (podH + th) * 0.5f, sz * tD * 0.45f, 0.9f, th - podH, 0.9f, 0.12f)
                            }
                        }
                    }

                    // Реальный 3D-переход (Skybridge) между башнями со стальной фермой (без голубых полос!)
                    val brY = min(hLeft, hRight) * 0.66f
                    val brH = 5.4f
                    val brSpan = gap + 2.4f
                    tr.box(bodyB, 0f, brY, 0f, brSpan, brH - 1.0f, tD * 0.52f, uvScale, uvOx, uvOy)
                    tr.box(metalCore, 0f, brY - brH * 0.5f, 0f, brSpan + 0.4f, 0.85f, tD * 0.58f, 0.16f, includeBottom = true)
                    tr.box(metalCore, 0f, brY + brH * 0.5f, 0f, brSpan + 0.4f, 0.75f, tD * 0.58f, 0.16f)
                    tr.strut(metalDet, -brSpan * 0.45f, brY - brH * 0.5f, tD * 0.30f, 0f, brY + brH * 0.5f, tD * 0.30f, 0.18f)
                    tr.strut(metalDet, 0f, brY + brH * 0.5f, tD * 0.30f, brSpan * 0.45f, brY - brH * 0.5f, tD * 0.30f, 0.18f)

                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, xL, hLeft, 0f, tW * 0.85f, tD * 0.85f, isFrontRow, rnd)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, xR, hRight, 0f, tW * 0.85f, tD * 0.85f, isFrontRow, rnd)
                }

                6 -> {
                    // === АРХЕТИП 6: КОНСОЛЬНАЯ L-БАШНЯ РОППОНГИ С ГЛУБОКИМИ 3D-ЖАЛЮЗИ (BRISE-SOLEIL) ===
                    val podH = 6.5f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw * 0.86f, bd * 0.86f, podH, uvScale, uvOx, uvOy, isFrontRow)

                    // Консольное нависание верхнего объёма над более узким основанием (убирает форму обычной коробки!)
                    val cantY = podH + 1.0f
                    tr.box(metalCore, 0f, cantY, 0f, bw + 0.4f, 1.1f, bd + 0.4f, 0.15f, includeBottom = true)
                    tr.box(bodyB, 0f, (cantY + bh) * 0.5f, 0f, bw - 0.9f, bh - cantY, bd - 0.9f, uvScale, uvOx, uvOy)

                    // Глубокие выступающие горизонтальные солнцезащитные козырьки (3D brise-soleil) вокруг этажей
                    val fins = ((bh - cantY) / 4.2f).toInt().coerceIn(4, 14)
                    for (fi in 1..fins) {
                        val fy = cantY + (bh - cantY) * (fi.toFloat() / (fins + 1))
                        val targetFin = if (fi % 2 == 0) metalCore else metalDet
                        tr.box(targetFin, 0f, fy, bd * 0.5f - 0.1f, bw + 0.7f, 0.30f, 1.05f, 0.18f, includeBottom = true)
                        tr.box(targetFin, 0f, fy, -bd * 0.5f + 0.1f, bw + 0.7f, 0.30f, 1.05f, 0.18f, includeBottom = true)
                        tr.box(metalDet, bw * 0.5f - 0.1f, fy, 0f, 1.05f, 0.30f, bd + 0.7f, 0.18f)
                        tr.box(metalDet, -bw * 0.5f + 0.1f, fy, 0f, 1.05f, 0.30f, bd + 0.7f, 0.18f)
                    }
                    // L-образное пристроенное крыло с открытой террасой
                    val wingH = bh * 0.58f
                    val wingX = bw * 0.5f + bw * 0.24f
                    tr.box(bodyB, wingX, wingH * 0.5f, -bd * 0.15f, bw * 0.48f, wingH, bd * 0.64f, uvScale, uvOx + 0.5f, uvOy)
                    tr.box(concCore, wingX, wingH + 0.4f, -bd * 0.15f, bw * 0.52f, 0.8f, bd * 0.68f, 0.14f)
                    // Стальные подкосы под консолью первого этажа (реальная конструктивная логика!)
                    if (isFrontRow) {
                        for (sx in floatArrayOf(-1f, 1f)) {
                            tr.strut(metalDet, sx * bw * 0.42f, podH - 2.2f, bd * 0.42f, sx * bw * 0.48f, cantY, bd * 0.48f, 0.24f)
                        }
                    }
                    // Скошенный стеклянный атриум в центре крыши (не пересекается с парапетом!)
                    val (atX, atZ) = chamferPoly(bw * 0.28f, bd * 0.28f, 1.4f)
                    tr.prism(bodyB, atX, atZ, 0f, 0f, bh, bh + 5.2f, uvScale, uvOx, uvOy, slantZ = -0.28f)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw * 0.94f, bd * 0.94f, isFrontRow, rnd)
                }

                7 -> {
                    // === АРХЕТИП 7: ПЛОТНЫЙ ГОРОДСКОЙ КВАРТАЛ SHOWA / IZAKAYA (3-5 ЭТАЖЕЙ, ГЛУБОКИЕ ВИТРИНЫ) ===
                    val groundH = 4.4f
                    // Глубокая витрина первого этажа + деревянно-бетонные колонны + наклонный козырёк
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, groundH, uvScale, uvOx, uvOy, isFrontRow)

                    // Верхние этажи с выступающей балконной галереей и рамами окон
                    val upperH = bh - groundH
                    tr.box(bodyB, 0f, groundH + upperH * 0.5f, -0.35f, bw - 0.7f, upperH, bd - 0.9f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        bw, bd - 0.3f, groundH + 0.6f, bh,
                        baysX = 3, baysZ = 2, floorStep = 3.6f, frameDepth = 0.50f, frontRow = isFrontRow
                    )
                    // Навесной балкон второго этажа с металлическим ограждением и вывеской Izakaya
                    tr.box(concCore, 0f, groundH + 0.5f, bd * 0.5f + 0.65f, bw + 0.2f, 0.32f, 1.45f, 0.14f, includeBottom = true)
                    tr.box(metalDet, 0f, groundH + 1.35f, bd * 0.5f + 1.28f, bw + 0.2f, 0.12f, 0.12f, 0.2f)
                    // Короб внешней вентиляции сбоку + внешние блоки кондиционеров на фасаде
                    tr.box(metalDet, bw * 0.5f + 0.32f, bh * 0.52f, 0f, 0.56f, bh * 0.85f, 0.72f, 0.22f)
                    tr.box(metalUltra, -bw * 0.32f, groundH + 1.2f, bd * 0.5f + 0.35f, 0.88f, 0.64f, 0.38f, 0.25f)
                    // Настоящие текстурированные первые этажи: гаражные рольставни (слот 4), Konbini 24H (слот 2) или Раменная/Изакая (слот 3)
                    val frontZ = bd * 0.5f - 0.52f
                    val frontW = bw * 0.78f
                    if (effectiveZone == 0 && rnd.nextFloat() < 0.55f) {
                        tr.propAtlasFront(propB, 0f, 1.85f, frontZ, frontW * 0.84f, 3.4f, slotIdx = 4)
                        tr.box(metalDet, 0f, 3.65f, frontZ + 0.12f, frontW * 0.88f, 0.26f, 0.30f, 0.22f)
                    } else if (effectiveZone == 1 && rnd.nextFloat() < 0.42f) {
                        tr.propAtlasFront(propB, 0f, 2.05f, frontZ, frontW, 3.85f, slotIdx = 2)
                        if (isFrontRow) {
                            neonLights.add(WorldPointLight(tr.wx(0f, bd * 0.5f + 2.2f), 2.8f, tr.wz(0f, bd * 0.5f + 2.2f), 0.84f, 0.94f, 1.0f))
                        }
                    } else {
                        tr.propAtlasFront(propB, 0f, 2.05f, frontZ, frontW, 3.85f, slotIdx = 3)
                        if (isFrontRow) {
                            for (lxL in floatArrayOf(-frontW * 0.30f, 0f, frontW * 0.30f)) {
                                tr.emissive(emiB, lxL, 3.35f, bd * 0.5f + 0.45f, 0.28f, 0.44f, 0.28f, 0.45f)
                            }
                        }
                    }
                    val signIdx = if (effectiveZone == 1) (if (rnd.nextBoolean()) 2 else (6 + rnd.nextInt(10))) else rnd.nextInt(16)
                    if (effectiveZone == 1 || rnd.nextFloat() < 0.65f) {
                        tr.neonSign(neonB, 0f, groundH + 2.3f, bd * 0.5f + 1.48f, min(bw * 0.76f, 7.8f), 2.3f, 0.38f, signIdx)
                    }
                    if (isFrontRow) {
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(tr.wx(0f, bd * 0.5f + 2.4f), groundH + 2.5f, tr.wz(0f, bd * 0.5f + 2.4f), nc[0], nc[1], nc[2]))
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw, bd - 0.3f, isFrontRow, rnd)
                }

                8 -> {
                    // === АРХЕТИП 8: ЯПОНСКИЙ БРУТАЛИЗМ ТОРАНОМОН (ГЛУБОКАЯ 3D КЕССОННАЯ РЕШЁТКА 0.8м) ===
                    val podH = 6.2f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    // Максимально глубоко утопленные окна (0.82м внутри массивной бетонной вафельной сетки!)
                    val deepRecess = 0.82f
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - deepRecess * 2f, bh - podH, bd - deepRecess * 2f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        bw, bd, podH + 0.8f, bh,
                        baysX = max(3, (bw / 3.8f).toInt()),
                        baysZ = max(3, (bd / 4.0f).toInt()),
                        floorStep = 4.4f,
                        frameDepth = deepRecess,
                        frontRow = isFrontRow
                    )
                    // Мощный нависающий бруталистский карниз на крыше
                    tr.box(concCore, 0f, bh + 1.15f, 0f, bw + 2.4f, 2.1f, bd + 2.4f, 0.11f, includeBottom = true)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh + 2.2f, 0f, bw + 1.4f, bd + 1.4f, isFrontRow, rnd)
                }

                10 -> {
                    // === АРХЕТИП 10: ОТКРЫТАЯ МНОГОУРОВНЕВАЯ ПАРКОВКА ТОКИО (ПЛИТЫ, КОЛОННЫ, СВЕТ НА ЯРУСАХ) ===
                    val levels = (bh / 3.4f).toInt().coerceIn(4, 8)
                    val stepH = bh / levels
                    val hw = bw * 0.5f; val hd = bd * 0.5f
                    // Внутреннее ядро лифта/рампы
                    tr.box(concCore, -bw * 0.24f, bh * 0.5f, -bd * 0.16f, bw * 0.34f, bh, bd * 0.46f, 0.12f)
                    // Несущие колонны по периметру
                    for (cxp in floatArrayOf(-hw + 0.45f, 0f, hw - 0.45f)) {
                        for (czp in floatArrayOf(-hd + 0.45f, hd - 0.45f)) {
                            tr.box(concCore, cxp, bh * 0.5f, czp, 0.72f, bh, 0.72f, 0.12f)
                        }
                    }
                    // Открытые бетонные перекрытия ярусов + стальные отбойники + потолочные светильники
                    for (lv in 1..levels) {
                        val ly = lv * stepH
                        tr.box(concCore, 0f, ly, 0f, bw + 0.3f, 0.36f, bd + 0.3f, 0.13f, includeBottom = true)
                        if (lv < levels) {
                            tr.box(metalDet, 0f, ly + 0.55f, hd + 0.06f, bw + 0.34f, 0.72f, 0.16f, 0.2f)
                            tr.box(metalDet, 0f, ly + 0.55f, -hd - 0.06f, bw + 0.34f, 0.72f, 0.16f, 0.2f)
                            if (isFrontRow) {
                                tr.emissive(emiB, 0f, ly - 0.24f, hd - 1.2f, bw * 0.76f, 0.08f, 0.22f, 0.25f)
                            }
                        }
                    }
                    // Вывеска въезда / парковки
                    val signIdx = rnd.nextInt(8)
                    tr.neonSign(neonB, bw * 0.36f, stepH * 1.3f, hd + 0.45f, 2.2f, 3.2f, 0.36f, signIdx)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, beaconB, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                else -> {
                    // === АРХЕТИП 9: ЗНАКОВАЯ СТУПЕНЧАТАЯ БАШНЯ СО СКОШЕННОЙ СТЕКЛЯННОЙ КОРОНОЙ ===
                    val podH = 8.0f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, emiB, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)

                    val midY = bh * 0.52f
                    val upperY = bh * 0.82f
                    val ch = min(bw, bd) * 0.18f

                    // Нижний ярус
                    val (p1X, p1Z) = chamferPoly(bw * 0.48f, bd * 0.48f, ch)
                    tr.prism(bodyB, p1X, p1Z, 0f, 0f, podH + 0.8f, midY, uvScale, uvOx, uvOy)
                    // Средний зауженный ярус со смещением
                    val (p2X, p2Z) = chamferPoly(bw * 0.41f, bd * 0.41f, ch * 0.9f)
                    tr.prism(bodyB, p2X, p2Z, 0f, 0f, midY, upperY, uvScale, uvOx + 0.3f, uvOy)
                    // Верхняя скошенная под 32° стеклянная корона (знаковый силуэт ночного Токио!)
                    val (p3X, p3Z) = chamferPoly(bw * 0.35f, bd * 0.35f, ch * 0.8f)
                    tr.prism(bodyB, p3X, p3Z, 0f, 0f, upperY, bh, uvScale, uvOx + 0.6f, uvOy, slantZ = -0.58f)

                    // Выступающие вертикальные структурные рёбра по центру всех 4 сторон
                    tr.box(metalCore, 0f, (podH + upperY) * 0.5f, bd * 0.49f, 1.15f, upperY - podH, 0.95f, 0.15f)
                    tr.box(metalCore, 0f, (podH + upperY) * 0.5f, -bd * 0.49f, 1.15f, upperY - podH, 0.95f, 0.15f)
                    tr.box(metalCore, bw * 0.49f, (podH + midY) * 0.5f, 0f, 0.95f, midY - podH, 1.15f, 0.15f)
                    tr.box(metalCore, -bw * 0.49f, (podH + midY) * 0.5f, 0f, 0.95f, midY - podH, 1.15f, 0.15f)

                    // Стальной каркас скошенной стеклянной короны + двойной шпиль (БЕЗ паразитных голубых линий!)
                    val (crX, crZ) = chamferPoly(bw * 0.365f, bd * 0.365f, ch * 0.8f)
                    tr.prism(metalCore, crX, crZ, 0f, 0f, upperY - 0.45f, upperY + 0.55f, 0.16f)
                    val crownTop = bh + bd * 0.35f * 0.58f
                    tr.box(metalDet, -bw * 0.12f, crownTop + 10f, -bd * 0.16f, 0.42f, 22f, 0.42f, 0.2f)
                    tr.box(metalDet, bw * 0.12f, crownTop + 7f, -bd * 0.16f, 0.36f, 16f, 0.36f, 0.2f)
                    tr.emissive(beaconB, -bw * 0.12f, crownTop + 21.6f, -bd * 0.16f, 1.05f, 1.05f, 1.05f, 0.85f)
                }
            }

            placed++
        }
    }
}

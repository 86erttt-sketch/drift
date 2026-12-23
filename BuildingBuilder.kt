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
 * Локальная система координат здания, ориентированного вдоль улицы (+Z к дороге, +Y вверх).
 * Поддерживает объёмные фасады, наклонные скатные японские крыши (кавара), утопленные витрины,
 * 3D-балконы, пожарные лестницы, вывески на кронштейнах и провода с точными мировыми нормалями.
 */
private class BuildingTransform(
    private val ox: Float,
    private val oz: Float,
    yawRad: Float,
    private val baseY: Float = 0f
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
            wx(x0, z0), baseY + y0, wz(x0, z0), u0, v0,
            wx(x1, z1), baseY + y1, wz(x1, z1), u1, v1,
            wx(x2, z2), baseY + y2, wz(x2, z2), u2, v2,
            wx(x3, z3), baseY + y3, wz(x3, z3), u3, v3,
            wnx(lnx, lnz), lny, wnz(lnx, lnz)
        )
    }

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

        quad(b, x0, y1, z0, uvOx, uvOy, x1, y1, z0, uvOx + uX, uvOy, x1, y1, z1, uvOx + uX, uvOy + uZ, x0, y1, z1, uvOx, uvOy + uZ, 0f, 1f, 0f)
        if (includeBottom) {
            quad(b, x0, y0, z1, 0f, 0f, x1, y0, z1, uX, 0f, x1, y0, z0, uX, uZ, x0, y0, z0, 0f, uZ, 0f, -1f, 0f)
        }
        quad(b, x1, y0, z0, uvOx, uvOy + vY, x1, y1, z0, uvOx, uvOy, x1, y1, z1, uvOx + uZ, uvOy, x1, y0, z1, uvOx + uZ, uvOy + vY, 1f, 0f, 0f)
        quad(b, x0, y0, z1, uvOx, uvOy + vY, x0, y1, z1, uvOx, uvOy, x0, y1, z0, uvOx + uZ, uvOy, x0, y0, z0, uvOx + uZ, uvOy + vY, -1f, 0f, 0f)
        quad(b, x0, y0, z1, uvOx, uvOy + vY, x1, y0, z1, uvOx + uX, uvOy + vY, x1, y1, z1, uvOx + uX, uvOy, x0, y1, z1, uvOx, uvOy, 0f, 0f, 1f)
        quad(b, x1, y0, z0, uvOx, uvOy + vY, x0, y0, z0, uvOx + uX, uvOy + vY, x0, y1, z0, uvOx + uX, uvOy, x1, y1, z0, uvOx, uvOy, 0f, 0f, -1f)
    }

    /** Наклонный козырёк / японский черепичный навес (скат вниз к +Z). */
    fun slopedAwning(
        b: WorldBatchBuilder,
        lx: Float, yBack: Float, yFront: Float,
        zBack: Float, zFront: Float, width: Float,
        thickness: Float = 0.14f, uvScale: Float = 0.18f
    ) {
        val x0 = lx - width * 0.5f; val x1 = lx + width * 0.5f
        val dz = zFront - zBack
        val dy = yFront - yBack
        val len = max(0.05f, sqrt(dz * dz + dy * dy))
        val ny = dz / len; val nz = -dy / len
        val uW = width * uvScale; val vL = len * uvScale
        // Верхний скат
        quad(b, x0, yBack, zBack, 0f, 0f, x1, yBack, zBack, uW, 0f, x1, yFront, zFront, uW, vL, x0, yFront, zFront, 0f, vL, 0f, ny, nz)
        // Передняя торцевая планка
        quad(b, x0, yFront - thickness, zFront, 0f, 0.2f, x1, yFront - thickness, zFront, uW, 0.2f, x1, yFront, zFront, uW, 0f, x0, yFront, zFront, 0f, 0f, 0f, 0f, 1f)
        // Нижняя подшивка
        quad(b, x0, yFront - thickness, zFront, 0f, 0f, x1, yFront - thickness, zFront, uW, 0f, x1, yBack - thickness, zBack, uW, vL, x0, yBack - thickness, zBack, 0f, vL, 0f, -ny, -nz)
    }

    /** Двускатная японская крыша кавара с выносом карнизов (конёк вдоль X). */
    fun pitchedRoof(
        b: WorldBatchBuilder,
        roofRidgeB: WorldBatchBuilder,
        lx: Float, yEave: Float, ridgeH: Float,
        lz: Float, width: Float, depth: Float,
        overhang: Float = 0.65f
    ) {
        val hw = width * 0.5f + overhang
        val hd = depth * 0.5f + overhang
        val yTop = yEave + ridgeH
        val slopeLen = sqrt(hd * hd + ridgeH * ridgeH)
        val ny = hd / slopeLen; val nz = ridgeH / slopeLen
        val uW = hw * 0.36f; val vS = slopeLen * 0.28f

        // Передний скат (+Z)
        quad(b, lx - hw, yTop, lz, 0f, 0f, lx + hw, yTop, lz, uW, 0f, lx + hw, yEave, lz + hd, uW, vS, lx - hw, yEave, lz + hd, 0f, vS, 0f, ny, nz)
        // Задний скат (-Z)
        quad(b, lx + hw, yTop, lz, 0f, 0f, lx - hw, yTop, lz, uW, 0f, lx - hw, yEave, lz - hd, uW, vS, lx + hw, yEave, lz - hd, 0f, vS, 0f, ny, -nz)
        // Фронтоны слева и справа (трапециевидные через вырожденный квад)
        quad(b, lx + hw - overhang * 0.5f, yEave, lz - hd + overhang * 0.5f, 0f, 1f, lx + hw - overhang * 0.5f, yEave, lz + hd - overhang * 0.5f, 1f, 1f, lx + hw - overhang * 0.5f, yTop, lz, 0.5f, 0f, lx + hw - overhang * 0.5f, yTop, lz, 0.5f, 0f, 1f, 0f, 0f)
        quad(b, lx - hw + overhang * 0.5f, yEave, lz + hd - overhang * 0.5f, 0f, 1f, lx - hw + overhang * 0.5f, yEave, lz - hd + overhang * 0.5f, 1f, 1f, lx - hw + overhang * 0.5f, yTop, lz, 0.5f, 0f, lx - hw + overhang * 0.5f, yTop, lz, 0.5f, 0f, -1f, 0f, 0f)
        // Коньковая балка и нижние карнизные рейки
        box(roofRidgeB, lx, yTop + 0.10f, lz, hw * 2f + 0.16f, 0.24f, 0.28f, 0.22f)
        box(roofRidgeB, lx, yEave - 0.08f, lz + hd - 0.08f, hw * 2f, 0.16f, 0.18f, 0.22f)
        box(roofRidgeB, lx, yEave - 0.08f, lz - hd + 0.08f, hw * 2f, 0.16f, 0.18f, 0.22f)
    }

    fun strut(b: WorldBatchBuilder, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, r: Float) {
        b.cable(wx(x0, z0), baseY + y0, wz(x0, z0), wx(x1, z1), baseY + y1, wz(x1, z1), r)
    }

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

    /** Лицевая текстурированная витрина / рольставня / кафе из атласа 4x2 (streetPropAtlas) на +Z стороне здания. */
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

    /** Японская выступающая консольная вывеска (袖看板) на двойных стальных кронштейнах над тротуаром. */
    fun sodeKanban(
        neonB: WorldBatchBuilder,
        metalB: WorldBatchBuilder,
        wallX: Float, dirX: Float, yCenter: Float, zPos: Float,
        signHeight: Float, signDepth: Float, atlasIndex: Int
    ) {
        val sx = wallX + dirX * (0.48f + signDepth * 0.20f)
        neonSign(neonB, sx, yCenter, zPos, 0.34f, signHeight, signDepth, atlasIndex)
        val brX = wallX + dirX * 0.24f
        box(metalB, brX, yCenter + signHeight * 0.34f, zPos, 0.52f, 0.10f, 0.12f, 0.25f)
        box(metalB, brX, yCenter - signHeight * 0.34f, zPos, 0.52f, 0.10f, 0.12f, 0.25f)
    }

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

        fun topYAt(px: Float, pz: Float): Float = max(y0 + 0.4f, y1 + (px - cx) * slantX + (pz - cz) * slantZ)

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
 * Полная переработка городской среды Shutoku Drift — реалистичные кварталы ночной Японии:
 * - 12 неповторяющихся архитектурных типов (раменные с наклонными навесами и фонарями Чочин, кофейни Kissaten,
 *   круглосуточные Konbini 24H, традиционные дома Матия со скатной крышей, жилые дома с 3D-балконами и наружными
 *   лестницами, узкие здания с пожарными лестницами, JDM-гаражи с рольставнями, уличные монетные парковки Coin P,
 *   двухсекционные торговые ряды Shotengai, многоуровневые парковки и угловые городские дома)
 * - Сплошной первый ряд застройки сразу за тротуаром (+4.7м) по обе стороны улицы + 2-й и 3-й ряды вглубь кварталов
 * - Кондиционеры на кронштейнах, вертикальные трубы, вывески на стальных креплениях, междомовые провода и деревья
 */
object TokyoArchitecture {

    private fun chamferPoly(hw: Float, hd: Float, ch: Float): Pair<FloatArray, FloatArray> {
        val c = min(ch, min(hw, hd) * 0.42f)
        val xs = floatArrayOf(hw - c, -hw + c, -hw, -hw, -hw + c, hw - c, hw, hw)
        val zs = floatArrayOf(hd, hd, hd - c, -hd + c, -hd, -hd, -hd + c, hd - c)
        return Pair(xs, zs)
    }

    private fun cylinderPoly(rx: Float, rz: Float, sides: Int = 8): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(sides)
        val zs = FloatArray(sides)
        for (k in 0 until sides) {
            val a = (k.toDouble() * 2.0 * PI / sides.toDouble()).toFloat()
            xs[k] = cos(a) * rx
            zs[k] = sin(a) * rz
        }
        return Pair(xs, zs)
    }

    /** 3D-каркас фасада поверх утопленного остекления: колонны, межэтажные пояса, отливы и импосты. */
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
        offsetX: Float = 0f,
        offsetZ: Float = 0f
    ) {
        val h = max(2.2f, y1 - y0)
        val cy = (y0 + y1) * 0.5f
        val hw = bw * 0.5f
        val hd = bd * 0.5f
        val cornerSize = (frameDepth * 1.35f).coerceIn(0.45f, 0.95f)
        val pierW = (frameDepth * 0.78f).coerceIn(0.28f, 0.65f)

        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                tr.box(concCore, offsetX + sx * (hw - cornerSize * 0.35f), cy, offsetZ + sz * (hd - cornerSize * 0.35f), cornerSize, h, cornerSize, 0.12f)
            }
        }

        val floors = max(1, (h / floorStep).toInt())
        val slabH = 0.42f
        for (f in 1..floors) {
            val ly = y0 + h * (f.toFloat() / (floors + 1))
            val targetSlab = if (f % 2 == 0 || f == floors) concCore else concDet
            tr.box(targetSlab, offsetX, ly, offsetZ + hd - frameDepth * 0.4f, bw + 0.16f, slabH, frameDepth * 1.12f, 0.13f)
            tr.box(targetSlab, offsetX, ly, offsetZ - hd + frameDepth * 0.4f, bw + 0.16f, slabH, frameDepth * 1.12f, 0.13f)
            tr.box(targetSlab, offsetX + hw - frameDepth * 0.4f, ly, offsetZ, frameDepth * 1.12f, slabH, bd + 0.16f, 0.13f)
            tr.box(targetSlab, offsetX - hw + frameDepth * 0.4f, ly, offsetZ, frameDepth * 1.12f, slabH, bd + 0.16f, 0.13f)
        }

        if (baysX >= 2) {
            for (bx in 1 until baysX) {
                val lx = offsetX - hw + bw * (bx.toFloat() / baysX)
                val targetPier = if (frontRow) concCore else concDet
                tr.box(targetPier, lx, cy, offsetZ + hd - frameDepth * 0.42f, pierW, h, frameDepth * 1.05f, 0.13f)
                tr.box(concDet, lx, cy, offsetZ - hd + frameDepth * 0.42f, pierW, h, frameDepth * 1.05f, 0.13f)
            }
        }
        if (baysZ >= 2) {
            for (bz in 1 until baysZ) {
                val lz = offsetZ - hd + bd * (bz.toFloat() / baysZ)
                tr.box(concDet, offsetX + hw - frameDepth * 0.42f, cy, lz, frameDepth * 1.05f, h, pierW, 0.13f)
                tr.box(concDet, offsetX - hw + frameDepth * 0.42f, cy, lz, frameDepth * 1.05f, h, pierW, 0.13f)
            }
        }

        if (frontRow) {
            for (bx in 0 until baysX) {
                val midX = offsetX - hw + bw * ((bx + 0.5f) / baysX)
                tr.box(metalUltra, midX, cy, offsetZ + hd - frameDepth * 0.72f, 0.14f, h, 0.28f, 0.22f)
            }
            for (f in 1..floors) {
                val ly = y0 + h * (f.toFloat() / (floors + 1)) + slabH * 0.62f
                tr.box(metalDet, offsetX, ly, offsetZ + hd - frameDepth * 0.55f, bw - 0.25f, 0.12f, 0.24f, 0.22f)
            }
        }
    }

    /** Глубокая колоннада первого этажа с утопленной витриной, колоннами и козырьком. */
    private fun buildGroundArcade(
        tr: BuildingTransform,
        facadeB: WorldBatchBuilder,
        concCore: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        bw: Float,
        bd: Float,
        arcadeH: Float,
        uvScale: Float,
        uvOx: Float,
        uvOy: Float,
        frontRow: Boolean
    ) {
        val recess = 0.95f
        val innerW = max(3.0f, bw - recess * 2f)
        val innerD = max(3.0f, bd - recess * 2f)
        tr.box(facadeB, 0f, arcadeH * 0.5f, 0f, innerW, arcadeH, innerD, uvScale * 1.15f, uvOx, uvOy)
        tr.box(concCore, 0f, arcadeH + 0.30f, 0f, bw + 0.45f, 0.60f, bd + 0.45f, 0.13f, includeBottom = true)

        val hw = bw * 0.5f; val hd = bd * 0.5f
        val colsX = max(2, (bw / 4.4f).toInt())
        for (k in 0..colsX) {
            val lx = -hw + 0.38f + (bw - 0.76f) * (k.toFloat() / colsX)
            tr.box(concCore, lx, arcadeH * 0.5f, hd - 0.35f, 0.64f, arcadeH, 0.64f, 0.14f)
            if (k == 0 || k == colsX) {
                tr.box(concCore, lx, arcadeH * 0.5f, -hd + 0.35f, 0.64f, arcadeH, 0.64f, 0.14f)
            }
        }
        if (frontRow) {
            val canW = min(bw * 0.80f, 10.0f)
            tr.slopedAwning(metalDet, 0f, arcadeH * 0.92f, arcadeH * 0.76f, hd - 0.10f, hd + 1.35f, canW, 0.14f)
            tr.strut(metalDet, -canW * 0.38f, arcadeH + 0.25f, hd - 0.15f, -canW * 0.38f, arcadeH * 0.80f, hd + 1.18f, 0.045f)
            tr.strut(metalDet, canW * 0.38f, arcadeH + 0.25f, hd - 0.15f, canW * 0.38f, arcadeH * 0.80f, hd + 1.18f, 0.045f)
        }
    }

    /** 3D-балконы японского жилого дома: плиты, межквартирные перегородки, перила с просветом, кондиционеры и трубы. */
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
        val h = max(2.8f, y1 - y0)
        val floors = (h / 3.1f).toInt().coerceIn(2, 8)
        val balcDepth = 1.25f
        val units = max(2, (bw / 3.8f).toInt())
        val hd = bd * 0.5f

        for (f in 0 until floors) {
            val ly = y0 + f * (h / floors)
            val slabTarget = if (f % 2 == 0) concCore else concDet
            tr.box(slabTarget, 0f, ly, hd + balcDepth * 0.5f, bw + 0.3f, 0.24f, balcDepth, 0.15f, includeBottom = true)
            if (f % 2 == 0) {
                tr.box(concDet, 0f, ly, -(hd + balcDepth * 0.40f), bw + 0.25f, 0.22f, balcDepth * 0.8f, 0.15f)
            }
            val railZ = hd + balcDepth - 0.09f
            tr.box(concDet, 0f, ly + 0.52f, railZ, bw + 0.18f, 0.64f, 0.13f, 0.16f)
            tr.box(metalDet, 0f, ly + 0.98f, railZ, bw + 0.22f, 0.08f, 0.16f, 0.22f)

            if (frontRow) {
                for (u in 0..units) {
                    val ux = -bw * 0.5f + bw * (u.toFloat() / units)
                    tr.box(concDet, ux, ly + 1.22f, hd + balcDepth * 0.48f, 0.18f, 2.25f, balcDepth * 0.92f, 0.16f)
                    if (u < units && rnd.nextFloat() < 0.65f) {
                        // Внешний блок кондиционера на кронштейнах + вертикальный канал трубок
                        tr.box(metalDet, ux + 0.65f, ly + 0.42f, hd + 0.34f, 0.78f, 0.56f, 0.34f, 0.26f)
                        tr.box(metalUltra, ux + 1.12f, ly + 0.85f, hd + 0.14f, 0.10f, 1.15f, 0.10f, 0.28f)
                    }
                }
            }
        }
    }

    /** Внешние блоки кондиционеров, вертикальные трубы и электрощит на боковой или лицевой стене. */
    private fun buildAcAndPipesCluster(
        tr: BuildingTransform,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        sideX: Float,
        y0: Float,
        y1: Float,
        zOff: Float,
        dirX: Float,
        frontRow: Boolean
    ) {
        val pipeX = sideX + dirX * 0.16f
        tr.box(metalDet, pipeX, (y0 + y1) * 0.5f, zOff - 0.35f, 0.14f, y1 - y0, 0.14f, 0.25f)
        if (!frontRow) return
        tr.box(metalUltra, pipeX, (y0 + y1) * 0.5f, zOff - 0.08f, 0.10f, y1 - y0, 0.10f, 0.25f)
        // Настенный электрощит у земли
        tr.box(metalDet, sideX + dirX * 0.20f, 1.45f, zOff + 0.65f, 0.30f, 0.68f, 0.52f, 0.25f)
        // Стопка блоков кондиционеров по этажам
        val levels = ((y1 - y0) / 3.2f).toInt().coerceIn(1, 4)
        for (lv in 0 until levels) {
            val ay = y0 + 0.75f + lv * 3.1f
            if (ay + 0.5f > y1) break
            tr.box(metalDet, sideX + dirX * 0.28f, ay, zOff + 0.45f, 0.38f, 0.58f, 0.82f, 0.25f)
        }
    }

    /** Зигзагообразная внешняя стальная пожарная лестница (площадки + диагональные марши + перила). */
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
        val h = max(3.2f, y1 - y0)
        val flights = (h / 3.3f).toInt().coerceIn(2, 7)
        val stepH = h / flights
        val outX = sideX + dirX * 0.72f
        val spanZ = 3.1f

        tr.box(metalDet, outX + dirX * 0.48f, (y0 + y1) * 0.5f, zCenter - spanZ * 0.5f, 0.12f, h, 0.12f, 0.22f)
        tr.box(metalDet, outX + dirX * 0.48f, (y0 + y1) * 0.5f, zCenter + spanZ * 0.5f, 0.12f, h, 0.12f, 0.22f)

        for (k in 0 until flights) {
            val ya = y0 + k * stepH
            val yb = ya + stepH
            val zFrom = if (k % 2 == 0) zCenter - spanZ * 0.40f else zCenter + spanZ * 0.40f
            val zTo = if (k % 2 == 0) zCenter + spanZ * 0.40f else zCenter - spanZ * 0.40f
            tr.box(metalDet, outX, ya, zCenter, 1.15f, 0.12f, spanZ, 0.22f, includeBottom = true)
            tr.box(metalUltra, outX + dirX * 0.52f, ya + 0.90f, zCenter, 0.08f, 0.09f, spanZ, 0.22f)
            tr.strut(metalDet, outX - 0.24f, ya + 0.05f, zFrom, outX - 0.24f, yb - 0.05f, zTo, 0.09f)
            tr.strut(metalDet, outX + 0.24f, ya + 0.05f, zFrom, outX + 0.24f, yb - 0.05f, zTo, 0.09f)
        }
    }

    /** Кровля японского здания: 4 стены парапета с металлическим отливом, выход на крышу, бак, чиллеры и антенна. */
    private fun buildRooftopDeck(
        tr: BuildingTransform,
        concCore: WorldBatchBuilder,
        concDet: WorldBatchBuilder,
        metalDet: WorldBatchBuilder,
        metalUltra: WorldBatchBuilder,
        cx: Float,
        topY: Float,
        cz: Float,
        w: Float,
        d: Float,
        frontRow: Boolean,
        rnd: Random
    ) {
        val hw = w * 0.5f; val hd = d * 0.5f
        val paraH = 1.05f
        val paraT = 0.36f
        tr.box(concCore, cx, topY + paraH * 0.5f, cz + hd - paraT * 0.5f, w + 0.16f, paraH, paraT, 0.15f)
        tr.box(concCore, cx, topY + paraH * 0.5f, cz - hd + paraT * 0.5f, w + 0.16f, paraH, paraT, 0.15f)
        tr.box(concCore, cx + hw - paraT * 0.5f, topY + paraH * 0.5f, cz, paraT, paraH, d + 0.16f, 0.15f)
        tr.box(concCore, cx - hw + paraT * 0.5f, topY + paraH * 0.5f, cz, paraT, paraH, d + 0.16f, 0.15f)
        if (frontRow) {
            tr.box(metalDet, cx, topY + paraH + 0.06f, cz + hd - paraT * 0.5f, w + 0.26f, 0.12f, paraT + 0.10f, 0.22f)
            tr.box(metalDet, cx, topY + paraH + 0.06f, cz - hd + paraT * 0.5f, w + 0.26f, 0.12f, paraT + 0.10f, 0.22f)
        }

        // Выход на крышу / лифтовая будка
        if (w > 7f && d > 7f) {
            val pW = (w * 0.32f).coerceIn(2.4f, 5.2f)
            val pD = (d * 0.32f).coerceIn(2.4f, 4.8f)
            val pH = 2.4f + rnd.nextFloat() * 1.4f
            val px = cx + w * 0.16f; val pz = cz - d * 0.14f
            tr.box(concDet, px, topY + pH * 0.5f, pz, pW, pH, pD, 0.14f)
            tr.box(metalDet, px, topY + pH + 0.12f, pz, pW + 0.26f, 0.24f, pD + 0.26f, 0.20f)
        }

        // Японский водонапорный бак на 4 опорах на крышах 3-6 этажных домов
        if (w > 8.5f && d > 8.0f && rnd.nextFloat() < 0.65f) {
            val tx = cx - w * 0.20f; val tz = cz + d * 0.12f
            val legH = 1.25f
            val tankR = (min(w, d) * 0.11f).coerceIn(0.95f, 1.65f)
            val tankH = 1.8f + rnd.nextFloat() * 0.9f
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    tr.box(metalDet, tx + sx * tankR * 0.52f, topY + legH * 0.5f, tz + sz * tankR * 0.52f, 0.16f, legH, 0.16f, 0.22f)
                }
            }
            val (cylX, cylZ) = cylinderPoly(tankR, tankR, 8)
            tr.prism(concDet, cylX, cylZ, tx, tz, topY + legH, topY + legH + tankH, 0.20f)
        }

        if (frontRow) {
            val hvacX = cx - w * 0.16f; val hvacZ = cz - d * 0.18f
            tr.box(metalDet, hvacX, topY + 0.78f, hvacZ, 1.9f, 1.55f, 1.4f, 0.24f)
            tr.box(metalUltra, cx + w * 0.24f, topY + 2.4f, cz + d * 0.16f, 0.10f, 4.6f, 0.10f, 0.22f)
            tr.box(metalUltra, cx + w * 0.24f, topY + 4.1f, cz + d * 0.16f, 1.6f, 0.08f, 0.08f, 0.22f)
        }
    }

    /**
     * Заселяет 32 чанка плотным детализированным японским ночным городом:
     * - Проход 1: сплошной первый ряд уличной застройки (200+ зданий) прямо за тротуаром по обе стороны трассы
     * - Проход 2: 2-й и 3-й ряды застройки (280+ зданий) для глубины городских кварталов без просветов пустоты
     */
    // Высотные группы резервируют участки до застройки первого ряда.
    // Радиус охватывает всю диагональ подиума, включая повёрнутые углы.
    private fun skyline(
        t: Track, perChunk: Int, batch: (Int, Int, WorldMaterialType) -> WorldBatchBuilder,
        xs: FloatArray, zs: FloatArray, radii: FloatArray, heights: FloatArray
    ): Int {
        val random = Random(43012)
        var count = 0
        for (district in intArrayOf(58, 185, 296, 456, 608, 735, 823, 937)) {
            val side = if (district % 3 == 0) -1f else 1f
            var accepted = 0
            for (attempt in 0 until 70) {
                if (accepted == 6) break
                val ref = (district + random.nextInt(59) - 29 + t.n) % t.n
                val off = side * (68f + random.nextFloat() * 176f)
                val x = t.cx[ref] + t.lx(ref) * off
                val z = t.cz[ref] + t.lz(ref) * off
                val hw = 10f + random.nextFloat() * 10f
                val hd = 9f + random.nextFloat() * 8f
                val r = sqrt(hw * hw + hd * hd) + 2f
                val nearest = t.nearest(x, z)
                val dx = x - t.cx[nearest]; val dz = z - t.cz[nearest]
                val dist = sqrt(dx * dx + dz * dz)
                if (dist < r + 43f || dist > 255f) continue
                if ((x - 190f) * (x - 190f) + (z - 175f) * (z - 175f) < (r + 37f) * (r + 37f)) continue
                var clear = true
                for (k in 0 until count) {
                    val a = xs[k] - x; val b = zs[k] - z
                    val limit = radii[k] + r + 6f
                    if (a * a + b * b < limit * limit) { clear = false; break }
                }
                if (!clear) continue
                val ch = nearest / perChunk
                val h = 29f + min(dist, 190f) * 0.32f + random.nextFloat() * 38f + if (accepted == 0) 42f else 0f
                val kind = (district + accepted) % 4
                val mat = when (kind) {
                    0 -> WorldMaterialType.TECH_TOWER
                    1 -> WorldMaterialType.CURTAIN_TOWER
                    2 -> WorldMaterialType.GLASS_TOWER
                    else -> WorldMaterialType.RESIDENTIAL_TOWER
                }
                val facade = batch(0, ch, mat)
                val concrete = batch(0, ch, WorldMaterialType.CONCRETE)
                val metal = batch(0, ch, WorldMaterialType.DARK_METAL)
                val detail = batch(1, ch, WorldMaterialType.DARK_METAL)
                val glow = batch(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
                val tr = BuildingTransform(x, z, atan2(-dx, -dz) + (random.nextFloat() - 0.5f) * 0.52f)
                val u = random.nextFloat() * 3f
                val scale = when (kind) { 0 -> 0.016f; 3 -> 0.022f; else -> 0.018f }
                val step = h * (0.60f + 0.055f * kind)
                val capW = hw * (if (kind == 0) 0.56f else 0.78f)
                val capD = hd * 0.81f
                val shift = (hw - capW) * (if (kind % 2 == 0) 0.72f else -0.72f)
                tr.box(concrete, 0f, (CITY_STREET_Y + 5f) * 0.5f, 0f, hw * 2f, 5f - CITY_STREET_Y, hd * 2f)
                val (px, pz) = if (kind == 1) cylinderPoly(hw, hd, 12) else chamferPoly(hw, hd, hw * 0.18f)
                tr.prism(facade, px, pz, 0f, 0f, 5f, step, scale, u)
                tr.prism(metal, px, pz, 0f, 0f, step, step + 1.45f, 0.12f)
                if (kind == 1) {
                    val (cx, cz) = cylinderPoly(capW, capD, 12)
                    tr.prism(facade, cx, cz, shift, 0f, step + 1.45f, h, scale, u + 1.6f)
                } else {
                    tr.box(facade, shift, (step + 1.45f + h) * 0.5f, 0f, capW * 2f, h - step - 1.45f, capD * 2f, scale, u + 1.6f)
                }
                tr.box(metal, shift, h + 1.63f, 0f, capW * 1.14f, 3.26f, capD * 1.12f)
                if (kind == 0 || kind == 2) {
                    tr.emissive(glow, shift, h + 2.85f, 0f, capW * 1.16f, 0.19f, capD * 1.15f, if (kind == 0) 0.65f else 0.05f)
                }
                for (k in -1..1 step 2) {
                    tr.box(detail, shift + capW * k * 0.33f, h + 3.94f, 0f, 2.12f, 1.40f, 4.2f)
                }
                if (h > 85f) {
                    val mast = if (kind == 2) 12f else 5.6f
                    tr.box(metal, shift, h + 3.2f + mast * 0.5f, 0f, 0.38f, mast, 0.38f)
                    tr.emissive(batch(0, ch, WorldMaterialType.AVIATION_BEACON), shift, h + mast + 3.40f, 0f, 0.56f, 0.48f, 0.56f, 0.85f)
                }
                xs[count] = x; zs[count] = z; radii[count] = r; heights[count] = h
                count++
                accepted++
            }
        }
        return count
    }

    fun populateCity(
        t: Track,
        numChunks: Int,
        lodB: (Int, Int, WorldMaterialType) -> WorldBatchBuilder,
        streetLamps: MutableList<WorldPointLight>,
        neonLights: MutableList<WorldPointLight>
    ) {
        val segsPerChunk = t.n / numChunks
        // Реалистичная палитра японских уличных вывесок и витрин (без кислотно-фиолетового!)
        val signLightPalette = arrayOf(
            floatArrayOf(1.00f, 0.56f, 0.24f), // тёплая раменная / фонари Чочин
            floatArrayOf(1.00f, 0.78f, 0.42f), // янтарная изакая / кофейня
            floatArrayOf(0.84f, 0.93f, 1.00f), // холодно-белая витрина Konbini 24H
            floatArrayOf(0.95f, 0.30f, 0.22f), // классическая красная вывеска якитори/рамен
            floatArrayOf(0.42f, 0.72f, 1.00f)  // синий знак парковки Coin P 24H
        )

        val rnd = Random(2034)

        // === 1. ПРИДОРОЖНЫЕ ЯПОНСКИЕ ДЕРЕВЬЯ С ЧУГУННЫМИ РЕШЁТКАМИ ===
        for (seg in 4 until t.n step 12) {
            if (t.isBridge[seg] || t.isTunnel[seg]) continue
            if (t.section[seg] == 1 && (seg / 12) % 2 != 0) continue
            val side = if ((seg / 12) % 2 == 0) 1f else -1f
            val off = t.halfWidth[seg] + 3.25f
            val tx = t.cx[seg] + t.lx(seg) * side * off
            val tz = t.cz[seg] + t.lz(seg) * side * off
            if (CityBuilder.touchesOverpass(t, tx, tz, 2.35f)) continue
            val chT = (seg / segsPerChunk).coerceIn(0, numChunks - 1)
            val trunkB = lodB(0, chT, WorldMaterialType.DARK_METAL)
            val leafB = lodB(0, chT, WorldMaterialType.FOLIAGE)
            val treeH = 6.8f + rnd.nextFloat() * 3.1f
            val yawT = rnd.nextFloat() * 6.28f
            val trT = BuildingTransform(tx, tz, yawT, CITY_STREET_Y)
            trT.box(trunkB, 0f, 0.20f, 0f, 1.30f, 0.08f, 1.30f, 0.3f)
            trT.box(trunkB, 0f, treeH * 0.44f, 0f, 0.28f, treeH * 0.85f, 0.28f, 0.25f)
            val crR = 1.55f + rnd.nextFloat() * 0.72f
            val (cX1, cZ1) = cylinderPoly(crR, crR * 0.92f, 7)
            val (cX2, cZ2) = cylinderPoly(crR * 0.80f, crR * 0.84f, 7)
            val (cX3, cZ3) = cylinderPoly(crR * 0.54f, crR * 0.54f, 6)
            trT.prism(leafB, cX1, cZ1, 0f, 0f, treeH * 0.55f, treeH * 0.90f, 0.35f)
            trT.prism(leafB, cX2, cZ2, 0.34f, -0.24f, treeH * 0.80f, treeH * 1.16f, 0.35f)
            trT.prism(leafB, cX3, cZ3, -0.24f, 0.22f, treeH * 1.06f, treeH * 1.36f, 0.35f)
        }

        // === 2. ДВУХПРОХОДНАЯ ПЛОТНАЯ ЗАСТРОЙКА ЯПОНСКИХ УЛИЦ ===
        val maxBuildings = 520
        val placedX = FloatArray(maxBuildings)
        val placedZ = FloatArray(maxBuildings)
        val placedR = FloatArray(maxBuildings)
        val placedH = FloatArray(maxBuildings)
        val towerCount = skyline(t, segsPerChunk, lodB, placedX, placedZ, placedR, placedH)
        var placed = towerCount
        var tries = 0

        // Сплошной список слотов первого ряда по ОБЕИМ сторонам улицы (шаг 6 сегментов ~ 14-16 м!)
        val frontSlots = ArrayList<Pair<Int, Float>>(360)
        for (s in 2 until t.n step 6) {
            if (t.isBridge[s] || t.isTunnel[s]) continue
            frontSlots.add(Pair(s, 1f))
            frontSlots.add(Pair(s, -1f))
        }
        var frontIdx = 0

        while (placed < maxBuildings && tries < 14000) {
            tries++
            val isFrontPass = frontIdx < frontSlots.size
            val refSeg: Int
            val side: Float
            if (isFrontPass) {
                val pair = frontSlots[frontIdx++]
                refSeg = pair.first
                side = pair.second
            } else {
                refSeg = rnd.nextInt(t.n)
                side = if (rnd.nextBoolean()) 1f else -1f
            }

            // Плавный переход между 3 японскими районами без резких границ
            val secType = t.section[refSeg]
            val zoneRoll = rnd.nextFloat()
            val effectiveZone = when {
                refSeg in 320..365 -> if (zoneRoll < 0.5f) 0 else 1
                refSeg in 640..685 -> if (zoneRoll < 0.5f) 1 else 2
                else -> secType
            }

            val roll = rnd.nextFloat()
            val archetype = if (isFrontPass) {
                when (effectiveZone) {
                    // Участок A — Japanese Residential & Backstreet (жилые дома, матия, гаражи, кофейни, изакаи, парковки)
                    0 -> when {
                        roll < 0.18f -> 2  // Tokyo Residential Mansion (балконы + наружная лестница + кондиционеры)
                        roll < 0.34f -> 3  // Showa Machiya Townhouse (скатная крыша кавара + решётки коси)
                        roll < 0.47f -> 5  // JDM Auto Garage / Workshop (рольставни + навес + офис наверху)
                        roll < 0.59f -> 13 // Traditional Timber Izakaya / Yakitori с гирляндой фонарей и верандой
                        roll < 0.70f -> 11 // Kissaten Cafe / Bakery (珈琲 CAFE)
                        roll < 0.79f -> 6  // Open-Air Coin Parking 24H
                        roll < 0.88f -> 0  // Neighborhood Ramen-ya
                        roll < 0.94f -> 4  // Narrow Pencil Building + Fire Escape
                        else -> 1          // Corner Konbini 24H + Apartments
                    }
                    // Участок B — Japanese Shopping & Ramen Street (раменные, Shotengai, Заккё-билдинги, изакаи, Konbini, кафе)
                    1 -> when {
                        roll < 0.18f -> 0  // Ramen-ya (скатный навес + фонари Чочин + вывески)
                        roll < 0.35f -> 7  // Twin-Unit Shotengai Shop Row (две разные лавки рядом)
                        roll < 0.51f -> 12 // Corner Multi-Tenant Zakkyo-Bldg (стопка вывесок арендаторов + угловая витрина)
                        roll < 0.65f -> 13 // Timber Yakitori / Izakaya с деревянной верандой и гирляндой фонарей
                        roll < 0.77f -> 1  // Konbini 24H + Apartments
                        roll < 0.87f -> 11 // Kissaten Cafe / Bakery
                        roll < 0.94f -> 4  // Narrow Pencil Building с вертикальными вывесками и пожарной лестницей
                        else -> 6          // Coin Parking 24H
                    }
                    // Участок C — Urban Night Road (4-7 этажные городские дома, Заккё-билдинги, аркады, паркинги)
                    else -> when {
                        roll < 0.20f -> 9  // Corner Commercial & Arcade Mid-Rise (глубокая 3D-сетка)
                        roll < 0.38f -> 12 // Multi-Tenant Urban Zakkyo-Bldg (скошенный угол + стопка вывесок)
                        roll < 0.54f -> 2  // Mid-Rise Tokyo Residential Mansion (4-6 этажей)
                        roll < 0.68f -> 10 // Modern Terracotta Step-Back Apartment
                        roll < 0.79f -> 1  // Urban Konbini 24H + Mid-Rise
                        roll < 0.89f -> 8  // Multi-Level Urban Parking Tower
                        else -> 4          // Narrow Urban Pencil Building
                    }
                }
            } else {
                // 2-й и 3-й ряды глубины кварталов (без открытых парковок, чуть выше на фоне!)
                when (effectiveZone) {
                    0 -> if (roll < 0.45f) 2 else if (roll < 0.75f) 3 else 10
                    1 -> if (roll < 0.35f) 2 else if (roll < 0.65f) 4 else if (roll < 0.85f) 9 else 10
                    else -> if (roll < 0.35f) 9 else if (roll < 0.65f) 2 else if (roll < 0.85f) 10 else 8
                }
            }

            // Человеческий масштаб японских зданий (2-5 этажей на жилых/торговых улицах, 4-7 на Urban Road)
            val zoneH = when (effectiveZone) {
                0 -> 0.86f
                1 -> 0.94f
                else -> 1.24f
            }
            val bw: Float; val bd: Float; val bh: Float
            when (archetype) {
                0 -> { bw = 9.5f + rnd.nextFloat() * 4.5f;  bd = 8.5f + rnd.nextFloat() * 3.5f;  bh = (7.2f + rnd.nextFloat() * 3.8f) * zoneH }
                1 -> { bw = 11.5f + rnd.nextFloat() * 4.5f; bd = 9.5f + rnd.nextFloat() * 3.5f;  bh = (10.5f + rnd.nextFloat() * 5.0f) * zoneH }
                2 -> { bw = 12.0f + rnd.nextFloat() * 5.5f; bd = 9.5f + rnd.nextFloat() * 3.8f;  bh = (11.5f + rnd.nextFloat() * 7.5f) * zoneH }
                3 -> { bw = 8.5f + rnd.nextFloat() * 4.0f;  bd = 8.0f + rnd.nextFloat() * 3.2f;  bh = (6.6f + rnd.nextFloat() * 3.0f) * zoneH }
                4 -> { bw = 6.2f + rnd.nextFloat() * 2.6f;  bd = 7.8f + rnd.nextFloat() * 3.2f;  bh = (12.5f + rnd.nextFloat() * 6.5f) * zoneH }
                5 -> { bw = 10.5f + rnd.nextFloat() * 4.0f; bd = 9.0f + rnd.nextFloat() * 3.0f;  bh = (6.8f + rnd.nextFloat() * 3.0f) * zoneH }
                6 -> { bw = 12.5f + rnd.nextFloat() * 4.5f; bd = 10.5f + rnd.nextFloat() * 3.0f; bh = 4.2f }
                7 -> { bw = 12.5f + rnd.nextFloat() * 4.0f; bd = 8.8f + rnd.nextFloat() * 3.0f;  bh = (7.4f + rnd.nextFloat() * 3.8f) * zoneH }
                8 -> { bw = 14.0f + rnd.nextFloat() * 5.0f; bd = 11.5f + rnd.nextFloat() * 3.5f; bh = (12.5f + rnd.nextFloat() * 6.5f) * zoneH }
                9 -> { bw = 13.5f + rnd.nextFloat() * 5.5f; bd = 11.0f + rnd.nextFloat() * 4.0f; bh = (14.5f + rnd.nextFloat() * 8.5f) * zoneH }
                10 -> { bw = 12.0f + rnd.nextFloat() * 5.0f; bd = 10.0f + rnd.nextFloat() * 3.8f; bh = (12.0f + rnd.nextFloat() * 7.0f) * zoneH }
                12 -> { bw = 10.5f + rnd.nextFloat() * 4.2f; bd = 9.5f + rnd.nextFloat() * 3.5f;  bh = (13.0f + rnd.nextFloat() * 6.5f) * zoneH }
                13 -> { bw = 9.8f + rnd.nextFloat() * 3.8f;  bd = 8.5f + rnd.nextFloat() * 3.0f;  bh = (6.8f + rnd.nextFloat() * 2.8f) * zoneH }
                else -> { bw = 9.0f + rnd.nextFloat() * 4.0f; bd = 8.2f + rnd.nextFloat() * 3.2f; bh = (7.0f + rnd.nextFloat() * 3.4f) * zoneH }
            }

            // КЛЮЧЕВОЙ ФИКС: вычисляем дистанцию от дороги ПОСЛЕ выбора (bw, bd), чтобы первый ряд вставал
            // ровно за тротуаром (+4.5м) с отступом 0.5..2.0м, а не отсеивался впустую!
            val x: Float; val z: Float
            if (isFrontPass) {
                val setback = if (archetype == 6) 0.25f else (0.55f + rnd.nextFloat() * 1.65f)
                val off = t.halfWidth[refSeg] + 4.55f + bd * 0.5f + setback
                x = t.cx[refSeg] + t.lx(refSeg) * side * off
                z = t.cz[refSeg] + t.lz(refSeg) * side * off
            } else if (placed % 4 != 3) {
                val off = t.halfWidth[refSeg] + 19.5f + bd * 0.5f + rnd.nextFloat() * 56f
                x = t.cx[refSeg] + t.lx(refSeg) * side * off
                z = t.cz[refSeg] + t.lz(refSeg) * side * off
            } else {
                x = -520f + rnd.nextFloat() * 1440f
                z = -560f + rnd.nextFloat() * 1280f
            }

            // Поиск ближайшего сегмента трассы
            var nearestSeg = refSeg
            var nearestDist2 = Float.MAX_VALUE
            for (k in 0 until t.n step 2) {
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val d2 = dx * dx + dz * dz
                if (d2 < nearestDist2) { nearestDist2 = d2; nearestSeg = k }
            }
            if (t.isBridge[nearestSeg] || t.isTunnel[nearestSeg]) continue

            // Точная проверка зазора от дороги (здание повёрнуто лицом +Z к nearestSeg -> глубина к дороге = bd * 0.5!)
            val minFrontClear = t.halfWidth[nearestSeg] + 4.45f + bd * 0.5f
            if (nearestDist2 < minFrontClear * minFrontClear) continue

            // Проверка против пересечения с соседними изогнутыми участками трассы (особенно в шпильках!)
            val diagR = 0.50f * sqrt(bw * bw + bd * bd) + 0.8f
            if ((x - 190f) * (x - 190f) + (z - 175f) * (z - 175f) < (diagR + 32f) * (diagR + 32f)) continue
            if (CityBuilder.touchesOverpass(t, x, z, diagR)) continue
            var clearRoad = true
            for (k in 0 until t.n step 4) {
                val segDiff = min(
                    kotlin.math.abs(k - nearestSeg),
                    t.n - kotlin.math.abs(k - nearestSeg)
                )
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val req = if (segDiff <= 10) {
                    t.halfWidth[k] + 4.25f + bd * 0.5f
                } else {
                    t.halfWidth[k] + 4.6f + diagR
                }
                if (dx * dx + dz * dz < req * req) { clearRoad = false; break }
                if (k in 128..220) {
                    val off = t.halfWidth[k] + 18f
                    val rx = dx + t.lx(k) * off; val rz = dz + t.lz(k) * off
                    val gap = diagR + 7.4f
                    if (rx * rx + rz * rz < gap * gap) { clearRoad = false; break }
                }
            }
            if (!clearRoad) continue

            // Проверка наложения с уже поставленными зданиями (оставляет реалистичные японские переулки 1.2..2.8 м!)
            val packR = max(bw, bd) * 0.50f + 0.55f
            var clearBuildings = true
            for (p in 0 until placed) {
                val dx = x - placedX[p]; val dz = z - placedZ[p]
                val minGap = (if (p < towerCount) diagR else packR) + placedR[p]
                if (dx * dx + dz * dz < minGap * minGap) { clearBuildings = false; break }
            }
            if (!clearBuildings) continue

            placedX[placed] = x
            placedZ[placed] = z
            placedR[placed] = packR
            // Торговые этажи на уровне эстакады опираются на нижние офисные секции.
            val podium = archetype != 6 && ((isFrontPass && effectiveZone != 1) || (!isFrontPass && placed % 3 == 0))
            val baseY = if (podium) 0f else CITY_STREET_Y
            placedH[placed] = baseY + bh

            val ch = (nearestSeg / segsPerChunk).coerceIn(0, numChunks - 1)
            val concCore = lodB(0, ch, WorldMaterialType.CONCRETE)
            val concDet = lodB(1, ch, WorldMaterialType.CONCRETE)
            val concUltra = lodB(2, ch, WorldMaterialType.CONCRETE)
            val metalCore = lodB(0, ch, WorldMaterialType.DARK_METAL)
            val metalDet = lodB(1, ch, WorldMaterialType.DARK_METAL)
            val metalUltra = lodB(2, ch, WorldMaterialType.DARK_METAL)
            val neonB = lodB(0, ch, WorldMaterialType.NEON_SIGN)
            val propB = lodB(0, ch, WorldMaterialType.PROP_ATLAS)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val roadB = lodB(0, ch, WorldMaterialType.ROAD)

            // Воздушные провода между соседними зданиями через узкие переулки
            if (placed > towerCount && archetype != 6 && effectiveZone != 2) {
                for (prev in (placed - 1) downTo max(towerCount, placed - 10)) {
                    val dx = x - placedX[prev]; val dz = z - placedZ[prev]
                    val dist = sqrt(dx * dx + dz * dz)
                    if (dist in 10f..22f && placedH[prev] > 5.5f && placedH[placed] > 5.5f) {
                        val wy = min(min(placedH[placed], placedH[prev]), 8.4f) - 0.8f
                        val mx = (x + placedX[prev]) * 0.5f; val mz = (z + placedZ[prev]) * 0.5f
                        metalDet.cable(x, wy, z, mx, wy - 0.42f, mz, 0.024f)
                        metalDet.cable(mx, wy - 0.42f, mz, placedX[prev], wy, placedZ[prev], 0.024f)
                        break
                    }
                }
            }

            val facadeMat = when (archetype) {
                0, 3, 5, 7, 11 -> if (rnd.nextFloat() < 0.70f) WorldMaterialType.SHOWA_BLOCK else WorldMaterialType.TERRACOTTA_TOWER
                1 -> if (rnd.nextBoolean()) WorldMaterialType.RESIDENTIAL_TOWER else WorldMaterialType.COMMERCIAL_TOWER
                2 -> if (rnd.nextFloat() < 0.30f) WorldMaterialType.TERRACOTTA_TOWER else WorldMaterialType.RESIDENTIAL_TOWER
                4 -> WorldMaterialType.COMMERCIAL_TOWER
                9 -> if (rnd.nextBoolean()) WorldMaterialType.BRUTALIST_TOWER else WorldMaterialType.GLASS_TOWER
                10 -> WorldMaterialType.TERRACOTTA_TOWER
                else -> WorldMaterialType.SHOWA_BLOCK
            }
            val bodyB = lodB(0, ch, facadeMat)

            val uvOx = rnd.nextFloat() * 4f
            val uvOy = rnd.nextFloat() * 4f
            val uvScale = when (facadeMat) {
                WorldMaterialType.GLASS_TOWER -> 0.019f
                WorldMaterialType.BRUTALIST_TOWER, WorldMaterialType.TERRACOTTA_TOWER -> 0.029f
                WorldMaterialType.COMMERCIAL_TOWER -> 0.023f
                WorldMaterialType.RESIDENTIAL_TOWER -> 0.024f
                else -> 0.032f
            }

            val toRoadX = t.cx[nearestSeg] - x
            val toRoadZ = t.cz[nearestSeg] - z
            val toRoadLen = max(0.01f, sqrt(toRoadX * toRoadX + toRoadZ * toRoadZ))
            val faceRoadYaw = atan2(toRoadX / toRoadLen, toRoadZ / toRoadLen)
            val isFrontRow = isFrontPass || (toRoadLen < 42f)
            val tr = BuildingTransform(x, z, faceRoadYaw, baseY)
            if (podium) {
                tr.box(bodyB, 0f, CITY_STREET_Y * 0.5f, 0f, bw, -CITY_STREET_Y, bd, uvScale, uvOx, uvOy + 1f)
                tr.box(metalCore, 0f, -0.18f, 0f, bw + 0.30f, 0.36f, bd + 0.30f)
            }
            val hw = bw * 0.5f; val hd = bd * 0.5f

            when (archetype) {
                0 -> {
                    // === ТИП 0: ЯПОНСКАЯ РАМЕННАЯ / ИЗАКАЯ (СКАТНЫЙ НАВЕС, ФОНАРИ ЧОЧИН, ВИТРИНА НОРЕН, ВЫТЯЖКА) ===
                    val gH = 3.8f
                    val uH = max(3.0f, bh - gH)
                    // 1-й этаж: утопленный фасад с деревянными дверями Хикидо и занавесками Норен (слот 3)
                    tr.box(concCore, 0f, gH * 0.5f, -0.35f, bw, gH, bd - 0.7f, 0.14f)
                    tr.propAtlasFront(propB, 0f, 1.85f, hd - 0.68f, bw * 0.82f, 3.55f, slotIdx = 3)
                    // Деревянные/бетонные боковые столбы входа
                    tr.box(concCore, -hw + 0.35f, gH * 0.5f, hd - 0.32f, 0.55f, gH, 0.65f, 0.14f)
                    tr.box(concCore,  hw - 0.35f, gH * 0.5f, hd - 0.32f, 0.55f, gH, 0.65f, 0.14f)
                    // Наклонный черепичный навес над входом в раменную
                    tr.slopedAwning(metalCore, 0f, gH + 0.25f, gH - 0.45f, hd - 0.55f, hd + 1.15f, bw + 0.5f, 0.16f)
                    // 3 подвесных тёплых японских фонаря Чочин под навесом
                    if (isFrontRow) {
                        for (lx in floatArrayOf(-bw * 0.28f, 0f, bw * 0.28f)) {
                            tr.emissive(emiB, lx, gH - 0.78f, hd + 0.52f, 0.28f, 0.48f, 0.28f, 0.45f)
                        }
                    }
                    // Верхние этажи с объёмной рамой и балконной галереей 2-го этажа
                    tr.box(bodyB, 0f, gH + uH * 0.5f, -0.25f, bw - 0.55f, uH, bd - 0.8f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, bw, bd - 0.35f, gH + 0.3f, gH + uH, 3, 2, 3.2f, 0.42f, isFrontRow)
                    // Балкон 2-го этажа с решётчатым ограждением
                    tr.box(concDet, 0f, gH + 0.25f, hd + 0.35f, bw * 0.88f, 0.22f, 0.95f, 0.15f, includeBottom = true)
                    tr.box(metalDet, 0f, gH + 1.05f, hd + 0.78f, bw * 0.88f, 0.10f, 0.10f, 0.22f)
                    // Боковая стальная вытяжка кухни + кондиционеры
                    tr.box(metalDet, hw + 0.26f, bh * 0.55f, -0.3f, 0.48f, bh * 0.95f, 0.58f, 0.24f)
                    buildAcAndPipesCluster(tr, metalDet, metalUltra, -hw, 0.5f, bh - 0.6f, 0.4f, -1f, isFrontRow)
                    // Выступающая вертикальная вывеска раменной на стальных кронштейнах
                    val signIdx = if (rnd.nextBoolean()) 8 else (if (rnd.nextBoolean()) 0 else 1)
                    tr.neonSign(neonB, -hw - 0.58f, gH + uH * 0.52f, hd - 0.15f, 0.36f, min(uH * 0.95f, 4.4f), 1.45f, signIdx)
                    tr.box(metalDet, -hw - 0.20f, gH + uH * 0.52f, hd - 0.15f, 0.45f, 0.14f, 0.14f, 0.25f)
                    tr.pitchedRoof(metalCore, concCore, 0f, gH + uH, 1.45f, -0.2f, bw, bd - 0.3f, 0.55f)
                    if (isFrontRow) {
                        val lc = signLightPalette[0]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd + 2.2f), baseY + 3.2f, tr.wz(0f, hd + 2.2f), lc[0], lc[1], lc[2]))
                    }
                }

                1 -> {
                    // === ТИП 1: КРУГЛОСУТОЧНЫЙ KONBINI 24H НА 1 ЭТАЖЕ + ЖИЛЫЕ ЭТАЖИ С БАЛКОНАМИ ===
                    val gH = 4.1f
                    val uH = max(5.5f, bh - gH)
                    tr.box(concCore, 0f, gH * 0.5f, -0.35f, bw, gH, bd - 0.7f, 0.13f)
                    // Яркая витрина круглосуточного Konbini 24H (слот 2)
                    tr.propAtlasFront(propB, 0f, 1.95f, hd - 0.68f, bw * 0.86f, 3.75f, slotIdx = 2)
                    // Выступающий фирменный козырёк Konbini со стальными тягами
                    tr.box(concCore, 0f, gH + 0.10f, hd + 0.55f, bw + 0.4f, 0.58f, 1.35f, 0.15f, includeBottom = true)
                    if (isFrontRow) {
                        tr.emissive(emiB, 0f, gH - 0.22f, hd + 0.65f, bw * 0.82f, 0.08f, 0.18f, 0.25f)
                    }
                    // Верхние жилые этажи с балконами и кондиционерами
                    tr.box(bodyB, 0f, gH + 0.4f + uH * 0.5f, -0.15f, bw - 0.55f, uH, bd - 0.55f, uvScale, uvOx, uvOy)
                    buildBalconyFacade(tr, concCore, concDet, metalDet, metalUltra, bw - 0.4f, bd - 0.55f, gH + 0.65f, gH + uH, isFrontRow, rnd)
                    buildAcAndPipesCluster(tr, metalDet, metalUltra, hw, gH, gH + uH - 0.5f, -0.6f, 1f, isFrontRow)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, gH + 0.4f + uH, -0.15f, bw, bd - 0.4f, isFrontRow, rnd)
                    if (isFrontRow) {
                        val lc = signLightPalette[2]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd + 2.4f), baseY + 3.1f, tr.wz(0f, hd + 2.4f), lc[0], lc[1], lc[2]))
                    }
                }

                2 -> {
                    // === ТИП 2: ЯПОНСКИЙ ЖИЛОЙ ДОМ TOKYO MANSION (ГЛУБОКИЕ 3D-БАЛКОНЫ + НАРУЖНАЯ ЛЕСТНИЧНАЯ БАШНЯ) ===
                    val podH = 3.6f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - 0.55f, bh - podH, bd - 0.55f, uvScale, uvOx, uvOy)
                    buildBalconyFacade(tr, concCore, concDet, metalDet, metalUltra, bw - 0.35f, bd - 0.55f, podH + 0.45f, bh - 0.4f, isFrontRow, rnd)
                    for (sx in floatArrayOf(-1f, 1f)) {
                        tr.box(concCore, sx * hw, bh * 0.5f, 0f, 0.58f, bh, bd + 0.35f, 0.13f)
                    }
                    // Вынесенная внешняя лестничная клетка сбоку + свет на площадках
                    val stairX = hw + 1.25f
                    tr.box(concCore, stairX, (bh + 2.2f) * 0.5f, -bd * 0.12f, 2.2f, bh + 2.2f, 3.4f, 0.14f)
                    if (isFrontRow) {
                        val landings = (bh / 3.2f).toInt().coerceIn(2, 6)
                        for (lv in 1 until landings) {
                            tr.emissive(emiB, stairX, lv * 3.1f, -bd * 0.12f + 1.74f, 1.0f, 0.16f, 0.08f, 0.05f)
                        }
                        buildFireEscape(tr, metalDet, metalUltra, -hw - 0.25f, podH, bh - 1.5f, 0f, -1f)
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                3 -> {
                    // === ТИП 3: ТРАДИЦИОННЫЙ ЯПОНСКИЙ ГОРОДСКОЙ ДОМ МАТИЯ (СКАТНАЯ КРЫША КАВАРА + РЕШЁТКИ КОСИ) ===
                    val gH = 3.2f
                    val uH = max(2.8f, bh - gH)
                    tr.box(bodyB, 0f, gH * 0.5f, -0.25f, bw - 0.3f, gH, bd - 0.5f, uvScale, uvOx, uvOy)
                    // Тёплая раздвижная решётчатая входная группа
                    tr.propAtlasFront(propB, -bw * 0.12f, 1.55f, hd - 0.48f, bw * 0.62f, 2.95f, slotIdx = 3)
                    // Навес над 1-м этажом (хисаси)
                    tr.slopedAwning(metalCore, 0f, gH + 0.15f, gH - 0.42f, hd - 0.45f, hd + 0.85f, bw + 0.4f, 0.12f)
                    // 2-й этаж с деревянными вертикальными жалюзи-решётками (коси)
                    tr.box(bodyB, 0f, gH + uH * 0.5f, -0.15f, bw - 0.2f, uH, bd - 0.3f, uvScale, uvOx + 0.4f, uvOy)
                    tr.box(concCore, 0f, gH + 0.18f, hd - 0.05f, bw + 0.2f, 0.28f, 0.35f, 0.15f)
                    if (isFrontRow) {
                        // Вертикальные деревянные рейки решётки Коси перед окном 2-го этажа
                        val slats = max(5, (bw * 1.4f).toInt())
                        for (k in 0 until slats) {
                            val sx = -bw * 0.36f + (bw * 0.72f) * (k.toFloat() / max(1, slats - 1))
                            tr.box(metalDet, sx, gH + uH * 0.52f, hd + 0.02f, 0.09f, uH * 0.64f, 0.12f, 0.24f)
                        }
                        // Низкая ограда / кадка перед домом + электрощит сбоку
                        tr.box(concDet, bw * 0.30f, 0.52f, hd + 0.32f, bw * 0.34f, 1.04f, 0.22f, 0.18f)
                        buildAcAndPipesCluster(tr, metalDet, metalUltra, hw, 0.4f, gH + uH - 0.4f, 0.2f, 1f, true)
                    }
                    // Настоящая двускатная японская черепичная крыша с выносами!
                    tr.pitchedRoof(metalCore, concCore, 0f, gH + uH, 1.65f, -0.15f, bw, bd - 0.2f, 0.65f)
                }

                4 -> {
                    // === ТИП 4: УЗКИЙ ТОКИЙСКИЙ PENCIL-BUILDING (4-6 ЭТАЖЕЙ, ЭРКЕРЫ, ПОЖАРНАЯ ЛЕСТНИЦА, ВЕРТ. ВЫВЕСКИ) ===
                    val podH = 4.0f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)
                    tr.propAtlasFront(propB, 0f, 1.85f, hd - 0.92f, bw * 0.72f, 3.4f, slotIdx = if (rnd.nextBoolean()) 3 else 7)
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - 0.6f, bh - podH, bd - 0.6f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, bw, bd, podH + 0.4f, bh, 2, 2, 3.2f, 0.42f, isFrontRow)
                    // Выступающие 3D-эркеры окон на лицевом фасаде
                    val bayCount = ((bh - podH) / 6.0f).toInt().coerceIn(1, 4)
                    for (bIdx in 0 until bayCount) {
                        val by = podH + 2.8f + bIdx * 6.0f
                        if (by + 1.6f > bh) break
                        tr.box(metalDet, 0f, by, hd + 0.32f, bw * 0.74f, 2.2f, 0.64f, 0.18f, includeBottom = true)
                        tr.box(bodyB, 0f, by, hd + 0.66f, bw * 0.64f, 1.80f, 0.10f, uvScale, uvOx, uvOy)
                    }
                    buildFireEscape(tr, metalDet, metalUltra, hw + 0.08f, podH, bh - 1.2f, 0f, 1f)
                    // Вертикальные японские вывески на кронштейнах (иероглифы)
                    val signIdx = 8 + rnd.nextInt(8)
                    val sH = min(bh * 0.55f, 7.2f)
                    tr.neonSign(neonB, -hw - 0.68f, bh * 0.56f, hd * 0.35f, 0.38f, sH, 1.65f, signIdx)
                    tr.box(metalDet, -hw - 0.28f, bh * 0.56f + sH * 0.32f, hd * 0.35f, 0.55f, 0.12f, 0.12f, 0.25f)
                    tr.box(metalDet, -hw - 0.28f, bh * 0.56f - sH * 0.32f, hd * 0.35f, 0.55f, 0.12f, 0.12f, 0.25f)
                    if (isFrontRow) {
                        val lc = signLightPalette[signIdx % signLightPalette.size]
                        neonLights.add(WorldPointLight(tr.wx(-hw - 1.6f, hd + 1.2f), baseY + min(bh * 0.5f, 9.5f), tr.wz(-hw - 1.6f, hd + 1.2f), lc[0], lc[1], lc[2]))
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                5 -> {
                    // === ТИП 5: ЯПОНСКИЙ УЛИЧНЫЙ АВТОГАРАЖ / МАСТЕРСКАЯ (РОЛЬСТАВНИ, НАВЕС, ОФИС НА 2 ЭТАЖЕ) ===
                    val gH = 3.8f
                    val uH = max(2.8f, bh - gH)
                    // Основной корпус бокса из бетона/металла
                    tr.box(concCore, 0f, gH * 0.5f, -0.30f, bw, gH, bd - 0.6f, 0.14f)
                    // Большие гофрированные стальные рольставни гаража (слот 4 — матовый металл!)
                    tr.propAtlasFront(propB, -bw * 0.12f, 1.78f, hd - 0.58f, bw * 0.64f, 3.35f, slotIdx = 4)
                    // Боковая дверь и тёплое окно мастерской справа от ворот
                    tr.box(metalCore, bw * 0.34f, 1.45f, hd - 0.55f, bw * 0.20f, 2.75f, 0.16f, 0.22f)
                    if (isFrontRow) {
                        tr.emissive(emiB, -bw * 0.12f, 3.56f, hd - 0.42f, bw * 0.58f, 0.10f, 0.14f, 0.05f)
                    }
                    // Промышленный наклонный металлический козырёк
                    tr.slopedAwning(metalCore, 0f, gH + 0.18f, gH - 0.35f, hd - 0.45f, hd + 1.20f, bw + 0.35f, 0.14f)
                    // Небольшой 2-й этаж (офис / жилая комната над гаражом) со смещением
                    tr.box(bodyB, bw * 0.06f, gH + uH * 0.5f, -0.55f, bw * 0.86f, uH, bd - 1.3f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, bw * 0.86f, bd - 1.3f, gH + 0.2f, gH + uH, 2, 2, 3.0f, 0.36f, isFrontRow, offsetX = bw * 0.06f, offsetZ = -0.55f)
                    // Внешняя стальная лестница сбоку на 2-й этаж + вывеска 整備工場
                    if (isFrontRow) {
                        buildFireEscape(tr, metalDet, metalUltra, -hw - 0.05f, 0.1f, gH + 0.3f, -0.4f, -1f)
                        buildAcAndPipesCluster(tr, metalDet, metalUltra, hw, 0.5f, gH + uH - 0.4f, -0.2f, 1f, true)
                    }
                    tr.neonSign(neonB, 0f, gH + 1.15f, hd + 0.15f, min(bw * 0.64f, 5.8f), 1.35f, 0.32f, 5)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, bw * 0.06f, gH + uH, -0.55f, bw * 0.86f, bd - 1.3f, isFrontRow, rnd)
                }

                6 -> {
                    // === ТИП 6: ОТКРЫТАЯ УЛИЧНАЯ ЯПОНСКАЯ МОНЕТНАЯ ПАРКОВКА (24H COIN PARKING P) ===
                    // Площадка тёмного мокрого асфальта между зданиями (ломает сплошную стену!)
                    tr.quad(roadB, -hw, 0.04f, -hd, 0f, 0f, hw, 0.04f, -hd, 1f, 0f, hw, 0.04f, hd, 1f, 1f, -hw, 0.04f, hd, 0f, 1f, 0f, 1f, 0f)
                    // Низкое металлическое ограждение с 3 сторон (зад и бока)
                    tr.box(metalDet, 0f, 0.55f, -hd + 0.12f, bw, 1.10f, 0.14f, 0.25f)
                    tr.box(metalDet, -hw + 0.12f, 0.55f, 0f, 0.14f, 1.10f, bd, 0.25f)
                    tr.box(metalDet,  hw - 0.12f, 0.55f, 0f, 0.14f, 1.10f, bd, 0.25f)
                    // Белые полосы парковочных мест + бетонные колесоотбойники + замки-флапы
                    val stalls = max(3, (bw / 3.0f).toInt())
                    val stallW = (bw - 1.6f) / stalls
                    for (k in 0..stalls) {
                        val sx = -hw + 0.8f + k * stallW
                        tr.box(concCore, sx, 0.06f, -0.4f, 0.12f, 0.03f, bd * 0.58f, 0.3f)
                        if (k < stalls) {
                            val mx = sx + stallW * 0.5f
                            tr.box(concCore, mx, 0.12f, -hd + 1.6f, 1.65f, 0.16f, 0.24f, 0.3f)
                            tr.box(metalDet, mx, 0.10f, -0.3f, 0.72f, 0.14f, 0.42f, 0.3f)
                        }
                    }
                    // Высокий светящийся тотем парковки P 24H у въезда + автомат оплаты
                    tr.box(metalCore, hw - 0.85f, 2.3f, hd - 0.55f, 0.22f, 4.6f, 0.22f, 0.25f)
                    tr.neonSign(neonB, hw - 0.85f, 3.65f, hd - 0.40f, 1.85f, 1.45f, 0.32f, 3)
                    // Платёжный терминал с подсветкой экрана
                    tr.box(concCore, -hw + 0.95f, 0.88f, hd - 0.85f, 0.68f, 1.72f, 0.58f, 0.25f)
                    tr.emissive(emiB, -hw + 0.95f, 1.25f, hd - 0.52f, 0.42f, 0.38f, 0.06f, 0.25f)
                    // Опора прожектора освещения парковки
                    tr.box(metalCore, -hw + 0.65f, 3.2f, -hd + 0.85f, 0.18f, 6.4f, 0.18f, 0.25f)
                    tr.emissive(emiB, -hw + 0.65f, 6.3f, -hd + 1.15f, 0.75f, 0.14f, 0.36f, 0.05f)
                    if (isFrontRow) {
                        val lc = signLightPalette[4]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd - 0.5f), baseY + 4.2f, tr.wz(0f, hd - 0.5f), lc[0], lc[1], lc[2]))
                    }
                }

                7 -> {
                    // === ТИП 7: ДВУХСЕКЦИОННЫЙ ТОРГОВЫЙ РЯД SHOTENGAI (2 РАЗНЫЕ ЛАВКИ ПОД РАЗНЫМИ КРЫШАМИ) ===
                    val leftW = bw * 0.48f
                    val rightW = bw * 0.48f
                    val leftH = bh
                    val rightH = max(5.6f, bh * (0.72f + rnd.nextFloat() * 0.24f))
                    val leftX = -bw * 0.255f
                    val rightX = bw * 0.255f

                    // Левая секция (Раменная / Изакая)
                    tr.box(bodyB, leftX, leftH * 0.5f, -0.25f, leftW, leftH, bd - 0.5f, uvScale, uvOx, uvOy)
                    tr.propAtlasFront(propB, leftX, 1.80f, hd - 0.48f, leftW * 0.86f, 3.45f, slotIdx = 3)
                    tr.slopedAwning(metalCore, leftX, 3.85f, 3.25f, hd - 0.45f, hd + 1.05f, leftW + 0.2f, 0.14f)
                    tr.box(concDet, leftX, 4.15f, hd + 0.20f, leftW, 0.24f, 0.90f, 0.16f)
                    tr.pitchedRoof(metalCore, concCore, leftX, leftH, 1.35f, -0.25f, leftW, bd - 0.4f, 0.45f)

                    // Правая секция (Кофейня Kissaten или Гараж/Магазин)
                    val rightSlot = if (rnd.nextBoolean()) 7 else 2
                    tr.box(concCore, rightX, rightH * 0.5f, -0.10f, rightW, rightH, bd - 0.2f, 0.13f)
                    tr.propAtlasFront(propB, rightX, 1.85f, hd - 0.18f, rightW * 0.86f, 3.55f, slotIdx = rightSlot)
                    tr.slopedAwning(metalDet, rightX, 4.05f, 3.45f, hd - 0.15f, hd + 1.15f, rightW + 0.2f, 0.14f)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, rightW, bd - 0.2f, 4.1f, rightH, 2, 2, 3.1f, 0.36f, isFrontRow, offsetX = rightX, offsetZ = -0.10f)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, rightX, rightH, -0.10f, rightW, bd - 0.2f, isFrontRow, rnd)

                    // 2 разные японские вывески (горизонтальная и вертикальная)
                    val s1 = rnd.nextInt(8)
                    val s2 = 8 + rnd.nextInt(8)
                    tr.neonSign(neonB, leftX, 4.85f, hd + 0.65f, leftW * 0.78f, 1.45f, 0.30f, s1)
                    tr.neonSign(neonB, hw + 0.52f, rightH * 0.60f, hd * 0.25f, 0.34f, min(rightH * 0.62f, 4.2f), 1.35f, s2)
                    if (isFrontRow) {
                        val lc = signLightPalette[if (rightSlot == 7) 1 else 2]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd + 2.2f), baseY + 3.3f, tr.wz(0f, hd + 2.2f), lc[0], lc[1], lc[2]))
                    }
                }

                8 -> {
                    // === ТИП 8: МНОГОУРОВНЕВАЯ ГОРОДСКАЯ ПАРКОВКА ТОКИО (ОТКРЫТЫЕ ЯРУСЫ, КОЛОННЫ, СВЕТ НА ЭТАЖАХ) ===
                    val levels = (bh / 3.2f).toInt().coerceIn(4, 6)
                    val stepH = bh / levels
                    tr.box(concCore, -bw * 0.24f, bh * 0.5f, -bd * 0.16f, bw * 0.32f, bh, bd * 0.44f, 0.13f)
                    for (cxp in floatArrayOf(-hw + 0.42f, 0f, hw - 0.42f)) {
                        for (czp in floatArrayOf(-hd + 0.42f, hd - 0.42f)) {
                            tr.box(concCore, cxp, bh * 0.5f, czp, 0.64f, bh, 0.64f, 0.13f)
                        }
                    }
                    for (lv in 1..levels) {
                        val ly = lv * stepH
                        tr.box(concCore, 0f, ly, 0f, bw + 0.25f, 0.32f, bd + 0.25f, 0.14f, includeBottom = true)
                        if (lv < levels) {
                            tr.box(metalDet, 0f, ly + 0.52f, hd + 0.05f, bw + 0.30f, 0.68f, 0.14f, 0.22f)
                            tr.box(metalDet, 0f, ly + 0.52f, -hd - 0.05f, bw + 0.30f, 0.68f, 0.14f, 0.22f)
                            if (isFrontRow) {
                                tr.emissive(emiB, 0f, ly - 0.22f, hd - 1.1f, bw * 0.74f, 0.08f, 0.20f, 0.25f)
                            }
                        }
                    }
                    tr.neonSign(neonB, bw * 0.38f, stepH * 1.45f, hd + 0.42f, 2.0f, 2.8f, 0.34f, 3)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh, 0f, bw, bd, isFrontRow, rnd)
                }

                9 -> {
                    // === ТИП 9: УГЛОВОЕ ГОРОДСКОЕ КОММЕРЧЕСКОЕ ЗДАНИЕ С АРКАДОЙ И ГЛУБОКИМИ КЕССОНАМИ (4-7 ЭТАЖЕЙ) ===
                    val podH = 4.6f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)
                    tr.propAtlasFront(propB, 0f, 2.15f, hd - 0.92f, bw * 0.78f, 3.95f, slotIdx = if (rnd.nextBoolean()) 2 else 7)
                    val deepRecess = 0.64f
                    tr.box(bodyB, 0f, (podH + bh) * 0.5f, 0f, bw - deepRecess * 2f, bh - podH, bd - deepRecess * 2f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(
                        tr, concCore, concDet, metalDet, metalUltra,
                        bw, bd, podH + 0.5f, bh,
                        baysX = max(3, (bw / 3.8f).toInt()),
                        baysZ = max(2, (bd / 4.0f).toInt()),
                        floorStep = 3.6f, frameDepth = deepRecess, frontRow = isFrontRow
                    )
                    // Выступающий карниз кровли + вертикальная городская вывеска
                    tr.box(concCore, 0f, bh + 0.65f, 0f, bw + 1.2f, 1.15f, bd + 1.2f, 0.12f, includeBottom = true)
                    val signIdx = rnd.nextInt(16)
                    tr.neonSign(neonB, hw + 0.62f, bh * 0.58f, hd * 0.35f, 0.40f, min(bh * 0.45f, 6.2f), 1.75f, signIdx)
                    if (isFrontRow) {
                        val lc = signLightPalette[signIdx % signLightPalette.size]
                        neonLights.add(WorldPointLight(tr.wx(hw + 1.4f, hd + 1.4f), baseY + min(bh * 0.45f, 9.0f), tr.wz(hw + 1.4f, hd + 1.4f), lc[0], lc[1], lc[2]))
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh + 1.2f, 0f, bw + 0.6f, bd + 0.6f, isFrontRow, rnd)
                }

                10 -> {
                    // === ТИП 10: СОВРЕМЕННЫЙ ЯПОНСКИЙ КИРПИЧНЫЙ/ТЕРРАКОТОВЫЙ ДОМ СО СТУПЕНЧАТОЙ ТЕРРАСОЙ ===
                    val podH = 3.8f
                    val midH = bh * 0.68f
                    buildGroundArcade(tr, bodyB, concCore, metalDet, bw, bd, podH, uvScale, uvOx, uvOy, isFrontRow)
                    tr.box(bodyB, 0f, (podH + midH) * 0.5f, 0f, bw - 0.5f, midH - podH, bd - 0.5f, uvScale, uvOx, uvOy)
                    buildBalconyFacade(tr, concCore, concDet, metalDet, metalUltra, bw - 0.35f, bd - 0.5f, podH + 0.45f, midH - 0.3f, isFrontRow, rnd)
                    // Верхний уступ (ступенчатая терраса по японским нормам инсоляции улиц!)
                    val topD = bd * 0.66f
                    val topZ = -bd * 0.16f
                    tr.box(bodyB, 0f, (midH + bh) * 0.5f, topZ, bw * 0.88f, bh - midH, topD, uvScale, uvOx + 0.3f, uvOy)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, bw * 0.90f, topD + 0.3f, midH + 0.2f, bh, 3, 2, 3.2f, 0.40f, isFrontRow, offsetZ = topZ)
                    // Ограждение террасы на уступе
                    tr.box(metalDet, 0f, midH + 0.95f, hd - 0.25f, bw * 0.94f, 0.10f, 0.10f, 0.22f)
                    buildAcAndPipesCluster(tr, metalDet, metalUltra, -hw, 0.5f, midH - 0.4f, -0.3f, -1f, isFrontRow)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh, topZ, bw * 0.88f, topD, isFrontRow, rnd)
                }

                12 -> {
                    // === ТИП 12: МНОГОАРЕНАТОРНЫЙ ЯПОНСКИЙ ЗАККЁ-БИЛДИНГ (СКОШЕННЫЙ УГОЛ, СТОПКА ВЫВЕСОК, ВНЕШНЯЯ ЛЕСТНИЦА) ===
                    val podH = 4.0f
                    val chC = min(bw, bd) * 0.22f
                    val (cInX, cInZ) = chamferPoly(hw - 0.35f, hd - 0.35f, chC)
                    // 1-й этаж: светлая угловая витрина и вход
                    tr.prism(concCore, cInX, cInZ, 0f, 0f, 0f, podH, 0.14f)
                    tr.propAtlasFront(propB, 0f, 1.92f, hd - 0.32f, (bw - chC * 2f) * 0.92f, 3.65f, slotIdx = if (rnd.nextBoolean()) 2 else 7)
                    tr.slopedAwning(metalCore, 0f, podH + 0.14f, podH - 0.42f, hd - 0.30f, hd + 1.15f, bw - chC * 1.4f, 0.14f)
                    // Верхние этажи: 8-гранный корпус со скошенными углами и горизонтальными поясами перекрытий
                    tr.prism(bodyB, cInX, cInZ, 0f, 0f, podH, bh, uvScale, uvOx, uvOy)
                    val (cOutX, cOutZ) = chamferPoly(hw + 0.08f, hd + 0.08f, chC)
                    val floorBands = ((bh - podH) / 3.3f).toInt().coerceIn(2, 6)
                    for (fb in 1..floorBands) {
                        val fy = podH + fb * ((bh - podH) / (floorBands + 1))
                        tr.prism(concDet, cOutX, cOutZ, 0f, 0f, fy - 0.22f, fy + 0.22f, 0.15f)
                    }
                    // Знаковая японская стопка из 3-4 разных вывесок арендаторов (袖看板) по боковой грани!
                    val stackCount = if (bh > 14f) 3 else 2
                    for (st in 0 until stackCount) {
                        val sy = podH + 2.2f + st * 3.1f
                        if (sy + 1.2f > bh) break
                        val sIdx = (8 + st * 2 + rnd.nextInt(4)) % 16
                        tr.sodeKanban(neonB, metalDet, hw - 0.15f, 1f, sy, hd * 0.42f, 2.35f, 1.35f, sIdx)
                    }
                    if (isFrontRow) {
                        buildFireEscape(tr, metalDet, metalUltra, -hw - 0.05f, podH, bh - 1.2f, -0.3f, -1f)
                        buildAcAndPipesCluster(tr, metalDet, metalUltra, hw - 0.1f, podH, bh - 0.6f, -hd * 0.35f, 1f, true)
                        val lc = signLightPalette[rnd.nextInt(signLightPalette.size)]
                        neonLights.add(WorldPointLight(tr.wx(hw * 0.4f, hd + 2.0f), baseY + 4.2f, tr.wz(hw * 0.4f, hd + 2.0f), lc[0], lc[1], lc[2]))
                    }
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, bh, 0f, bw - chC * 0.8f, bd - chC * 0.8f, isFrontRow, rnd)
                }

                13 -> {
                    // === ТИП 13: ДЕРЕВЯННАЯ ЯПОНСКАЯ ИЗАКАЯ / ЯКИТОРИ С 2-ЭТАЖНОЙ ВЕРАНДОЙ И ГИРЛЯНДОЙ ФОНАРЕЙ ===
                    val gH = 3.5f
                    val uH = max(2.9f, bh - gH)
                    // Тёплый 1-й этаж с утопленной дверью Хикидо и занавеской Норен
                    tr.box(concCore, 0f, gH * 0.5f, -0.35f, bw, gH, bd - 0.7f, 0.15f)
                    tr.propAtlasFront(propB, 0f, 1.72f, hd - 0.66f, bw * 0.84f, 3.30f, slotIdx = 3)
                    // Несущие деревянные колонны входа + наклонный черепичный навес
                    for (cxp in floatArrayOf(-hw + 0.32f, -hw * 0.34f, hw * 0.34f, hw - 0.32f)) {
                        tr.box(metalCore, cxp, gH * 0.5f, hd - 0.25f, 0.24f, gH, 0.24f, 0.22f)
                    }
                    tr.slopedAwning(metalCore, 0f, gH + 0.22f, gH - 0.42f, hd - 0.55f, hd + 1.25f, bw + 0.65f, 0.14f)
                    // Гирлянда из 5 тёплых японских бумажных фонарей Чочин вдоль карниза
                    if (isFrontRow) {
                        for (k in 0 until 5) {
                            val lx = -bw * 0.38f + (bw * 0.76f) * (k / 4f)
                            tr.emissive(emiB, lx, gH - 0.72f, hd + 0.68f, 0.24f, 0.42f, 0.24f, 0.45f)
                        }
                    }
                    // 2-й этаж с выступающей деревянной верандой (энгава) и решётчатыми перилами
                    tr.box(bodyB, 0f, gH + uH * 0.5f, -0.30f, bw - 0.4f, uH, bd - 0.7f, uvScale, uvOx, uvOy)
                    tr.box(concCore, 0f, gH + 0.22f, hd + 0.28f, bw + 0.15f, 0.20f, 1.05f, 0.15f, includeBottom = true)
                    tr.box(metalCore, 0f, gH + 1.02f, hd + 0.76f, bw + 0.15f, 0.10f, 0.10f, 0.22f)
                    if (isFrontRow) {
                        val balusters = max(6, (bw * 1.2f).toInt())
                        for (b in 0 until balusters) {
                            val bx = -hw + 0.2f + (bw - 0.4f) * (b.toFloat() / max(1, balusters - 1))
                            tr.box(metalDet, bx, gH + 0.64f, hd + 0.74f, 0.07f, 0.68f, 0.07f, 0.24f)
                        }
                        buildAcAndPipesCluster(tr, metalDet, metalUltra, -hw, 0.4f, gH + uH - 0.3f, -0.2f, -1f, true)
                    }
                    // Вывеска якитори/изакаи на кронштейне + двускатная крыша кавара с широким выносом
                    val signIdx = if (rnd.nextBoolean()) 4 else 10
                    tr.sodeKanban(neonB, metalDet, hw - 0.05f, 1f, gH + uH * 0.48f, hd - 0.1f, 3.0f, 1.25f, signIdx)
                    tr.pitchedRoof(metalCore, concCore, 0f, gH + uH, 1.75f, -0.25f, bw + 0.2f, bd - 0.3f, 0.75f)
                    if (isFrontRow) {
                        val lc = signLightPalette[0]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd + 2.2f), baseY + 3.0f, tr.wz(0f, hd + 2.2f), lc[0], lc[1], lc[2]))
                    }
                }

                else -> {
                    // === ТИП 11: УЮТНОЕ ЯПОНСКОЕ КАФЕ / КОФЕЙНЯ KISSATEN & BAKERY (珈琲 CAFE) ===
                    val gH = 3.9f
                    val uH = max(3.0f, bh - gH)
                    tr.box(concCore, 0f, gH * 0.5f, -0.30f, bw, gH, bd - 0.6f, 0.14f)
                    // Тёплая витрина кофейни Kissaten (слот 7)
                    tr.propAtlasFront(propB, 0f, 1.90f, hd - 0.58f, bw * 0.84f, 3.60f, slotIdx = 7)
                    // Наклонный тканевый/металлический козырёк кафе на стальных растяжках
                    tr.slopedAwning(metalDet, 0f, gH + 0.16f, gH - 0.50f, hd - 0.45f, hd + 1.25f, bw * 0.92f, 0.14f)
                    if (isFrontRow) {
                        // Два тёплых настенных бра по бокам витрины + уличный штендер-меню
                        tr.emissive(emiB, -bw * 0.44f, 2.45f, hd - 0.18f, 0.20f, 0.34f, 0.20f, 0.05f)
                        tr.emissive(emiB,  bw * 0.44f, 2.45f, hd - 0.18f, 0.20f, 0.34f, 0.20f, 0.05f)
                        tr.box(metalCore, bw * 0.36f, 0.55f, hd + 0.55f, 0.58f, 1.05f, 0.24f, 0.25f)
                    }
                    tr.box(bodyB, 0f, gH + uH * 0.5f, -0.25f, bw - 0.45f, uH, bd - 0.7f, uvScale, uvOx, uvOy)
                    buildRecessedFacadeFrame(tr, concCore, concDet, metalDet, metalUltra, bw, bd - 0.3f, gH + 0.25f, gH + uH, 2, 2, 3.1f, 0.38f, isFrontRow)
                    tr.neonSign(neonB, 0f, gH + 1.05f, hd + 0.28f, min(bw * 0.66f, 5.2f), 1.30f, 0.28f, 2)
                    buildAcAndPipesCluster(tr, metalDet, metalUltra, hw, 0.4f, gH + uH - 0.4f, 0.1f, 1f, isFrontRow)
                    buildRooftopDeck(tr, concCore, concDet, metalDet, metalUltra, 0f, gH + uH, -0.25f, bw, bd - 0.3f, isFrontRow, rnd)
                    if (isFrontRow) {
                        val lc = signLightPalette[1]
                        neonLights.add(WorldPointLight(tr.wx(0f, hd + 2.2f), baseY + 3.1f, tr.wz(0f, hd + 2.2f), lc[0], lc[1], lc[2]))
                    }
                }
            }

            placed++
        }
    }
}

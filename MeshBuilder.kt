package com.example.shutoku

import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class WorldMaterialType(val id: Int) {
    ROAD(0),
    CONCRETE(1),
    BARRIER_CONCRETE(2),
    DARK_METAL(3),
    TUNNEL_WALL(4),
    GLASS_TOWER(5),
    COMMERCIAL_TOWER(6),
    RESIDENTIAL_TOWER(7),
    TECH_TOWER(8),
    SHOWA_BLOCK(9),
    BRUTALIST_TOWER(10),
    TERRACOTTA_TOWER(11),
    CURTAIN_TOWER(12),
    NEON_SIGN(13),
    GANTRY_SIGN(14),
    EMISSIVE_FIXTURE(15),
    AVIATION_BEACON(16),
    SIDEWALK(17),
    PROP_ATLAS(18),
    FOLIAGE(19),
    ROAD_HARDWARE(20),
    ROAD_MARKING(21),
    MOUNTAIN_ROCK(22)
}

class WorldPointLight(
    val x: Float,
    val y: Float,
    val z: Float,
    val r: Float,
    val g: Float,
    val b: Float
)

/**
 * Компактный построитель индексной геометрии мира:
 * вершина = pos(3) + normal(3) + uv(2) = 8 float (32 байта) + IntArray индексов.
 */
class WorldBatchBuilder {
    // Пустые сочетания чанка, материала и LOD разделяют неизменяемые массивы.
    private companion object {
        val EMPTY_VERTS = FloatArray(0)
        val EMPTY_INDICES = IntArray(0)
    }
    private var verts = EMPTY_VERTS
    private var vLen = 0
    private var indices = EMPTY_INDICES
    private var iLen = 0

    private var mnX = Float.POSITIVE_INFINITY
    private var mnY = Float.POSITIVE_INFINITY
    private var mnZ = Float.POSITIVE_INFINITY
    private var mxX = Float.NEGATIVE_INFINITY
    private var mxY = Float.NEGATIVE_INFINITY
    private var mxZ = Float.NEGATIVE_INFINITY

    private fun pushVert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Int {
        if (vLen + 8 > verts.size) verts = verts.copyOf(max(256, verts.size * 2))
        val idx = vLen / 8
        verts[vLen++] = x; verts[vLen++] = y; verts[vLen++] = z
        verts[vLen++] = nx; verts[vLen++] = ny; verts[vLen++] = nz
        verts[vLen++] = u; verts[vLen++] = v
        if (x < mnX) mnX = x; if (x > mxX) mxX = x
        if (y < mnY) mnY = y; if (y > mxY) mxY = y
        if (z < mnZ) mnZ = z; if (z > mxZ) mxZ = z
        return idx
    }

    private fun pushIndex(idx: Int) {
        if (iLen + 1 > indices.size) indices = indices.copyOf(max(64, indices.size * 2))
        indices[iLen++] = idx
    }

    // Внутри чанка общие узлы карты высот используют один индекс.
    internal fun terrainVertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float): Int =
        pushVert(x, y, z, nx, ny, nz, 0f, 0f)

    // Обход против часовой стрелки в XZ соответствует нормали вниз в XYZ.
    internal fun terrainTriangle(a: Int, b: Int, c: Int) {
        pushIndex(a); pushIndex(c); pushIndex(b)
    }

    fun quadUv(
        x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
        x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
        x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
        x3: Float, y3: Float, z3: Float, u3: Float, v3: Float,
        nx: Float, ny: Float, nz: Float
    ) {
        val a = pushVert(x0, y0, z0, nx, ny, nz, u0, v0)
        val b = pushVert(x1, y1, z1, nx, ny, nz, u1, v1)
        val c = pushVert(x2, y2, z2, nx, ny, nz, u2, v2)
        val d = pushVert(x3, y3, z3, nx, ny, nz, u3, v3)
        // Автоматически приводим порядок обхода к CCW по внешней нормали (nx, ny, nz),
        // чтобы ни один тротуар, переход, отбойник или скат крыши не получил инвертированную нормаль!
        val e1x = x1 - x0; val e1y = y1 - y0; val e1z = z1 - z0
        val e2x = x2 - x0; val e2y = y2 - y0; val e2z = z2 - z0
        val gx = e1y * e2z - e1z * e2y
        val gy = e1z * e2x - e1x * e2z
        val gz = e1x * e2y - e1y * e2x
        if (gx * nx + gy * ny + gz * nz >= 0f) {
            pushIndex(a); pushIndex(b); pushIndex(c)
            pushIndex(a); pushIndex(c); pushIndex(d)
        } else {
            pushIndex(a); pushIndex(c); pushIndex(b)
            pushIndex(a); pushIndex(d); pushIndex(c)
        }
    }

    fun triUv(
        x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
        x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
        x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
        nx: Float, ny: Float, nz: Float
    ) {
        val a = pushVert(x0, y0, z0, nx, ny, nz, u0, v0)
        val b = pushVert(x1, y1, z1, nx, ny, nz, u1, v1)
        val c = pushVert(x2, y2, z2, nx, ny, nz, u2, v2)
        val e1x = x1 - x0; val e1y = y1 - y0; val e1z = z1 - z0
        val e2x = x2 - x0; val e2y = y2 - y0; val e2z = z2 - z0
        val gx = e1y * e2z - e1z * e2y
        val gy = e1z * e2x - e1x * e2z
        val gz = e1x * e2y - e1y * e2x
        if (gx * nx + gy * ny + gz * nz >= 0f) {
            pushIndex(a); pushIndex(b); pushIndex(c)
        } else {
            pushIndex(a); pushIndex(c); pushIndex(b)
        }
    }

    fun cable(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, r: Float = 0.08f) {
        val dx = x1 - x0; val dz = z1 - z0
        val hLen = max(0.01f, sqrt(dx * dx + dz * dz))
        val px = -dz / hLen * r
        val pz = dx / hLen * r
        quadUv(
            x0 - px, y0, z0 - pz, 0f, 0f,
            x0 + px, y0, z0 + pz, 1f, 0f,
            x1 + px, y1, z1 + pz, 1f, 1f,
            x1 - px, y1, z1 - pz, 0f, 1f,
            0f, 1f, 0f
        )
        quadUv(
            x0, y0 - r, z0, 0f, 0f,
            x0, y0 + r, z0, 1f, 0f,
            x1, y1 + r, z1, 1f, 1f,
            x1, y1 - r, z1, 0f, 1f,
            -dz / hLen, 0f, dx / hLen
        )
    }

    fun boxWorldUv(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        uvScale: Float = 0.08f,
        uvOffsetX: Float = 0f,
        uvOffsetY: Float = 0f,
        includeBottom: Boolean = false
    ) {
        val x0 = cx - sx * 0.5f; val x1 = cx + sx * 0.5f
        val y0 = cy - sy * 0.5f; val y1 = cy + sy * 0.5f
        val z0 = cz - sz * 0.5f; val z1 = cz + sz * 0.5f

        val uX = sx * uvScale
        val uZ = sz * uvScale
        val vY = sy * uvScale

        quadUv(
            x0, y1, z0, uvOffsetX, uvOffsetY,
            x1, y1, z0, uvOffsetX + uX, uvOffsetY,
            x1, y1, z1, uvOffsetX + uX, uvOffsetY + uZ,
            x0, y1, z1, uvOffsetX, uvOffsetY + uZ,
            0f, 1f, 0f
        )
        if (includeBottom) {
            quadUv(
                x0, y0, z1, 0f, 0f,
                x1, y0, z1, uX, 0f,
                x1, y0, z0, uX, uZ,
                x0, y0, z0, 0f, uZ,
                0f, -1f, 0f
            )
        }
        quadUv(
            x1, y0, z0, uvOffsetX, uvOffsetY + vY,
            x1, y1, z0, uvOffsetX, uvOffsetY,
            x1, y1, z1, uvOffsetX + uZ, uvOffsetY,
            x1, y0, z1, uvOffsetX + uZ, uvOffsetY + vY,
            1f, 0f, 0f
        )
        quadUv(
            x0, y0, z1, uvOffsetX, uvOffsetY + vY,
            x0, y1, z1, uvOffsetX, uvOffsetY,
            x0, y1, z0, uvOffsetX + uZ, uvOffsetY,
            x0, y0, z0, uvOffsetX + uZ, uvOffsetY + vY,
            -1f, 0f, 0f
        )
        quadUv(
            x0, y0, z1, uvOffsetX, uvOffsetY + vY,
            x1, y0, z1, uvOffsetX + uX, uvOffsetY + vY,
            x1, y1, z1, uvOffsetX + uX, uvOffsetY,
            x0, y1, z1, uvOffsetX, uvOffsetY,
            0f, 0f, 1f
        )
        quadUv(
            x1, y0, z0, uvOffsetX, uvOffsetY + vY,
            x0, y0, z0, uvOffsetX + uX, uvOffsetY + vY,
            x0, y1, z0, uvOffsetX + uX, uvOffsetY,
            x1, y1, z0, uvOffsetX, uvOffsetY,
            0f, 0f, -1f
        )
    }

    fun rotatedBox(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        yawRad: Float,
        uvScale: Float = 0.14f,
        atlasU0: Float = -1f, atlasV0: Float = 0f, atlasU1: Float = 1f, atlasV1: Float = 1f
    ) {
        val c = cos(yawRad)
        val s = sin(yawRad)
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f

        fun px(lx: Float, lz: Float) = cx + lx * c + lz * s
        fun pz(lx: Float, lz: Float) = cz - lx * s + lz * c

        val useAtlas = atlasU0 >= 0f
        val uX = if (useAtlas) atlasU1 - atlasU0 else sx * uvScale
        val uZ = if (useAtlas) atlasU1 - atlasU0 else sz * uvScale
        val vY = if (useAtlas) atlasV1 - atlasV0 else sy * uvScale
        val au0 = if (useAtlas) atlasU0 else 0f
        val av0 = if (useAtlas) atlasV0 else 0f

        val y0 = cy - hy; val y1 = cy + hy

        quadUv(
            px(-hx, -hz), y1, pz(-hx, -hz), au0, av0,
            px(hx, -hz), y1, pz(hx, -hz), au0 + uX, av0,
            px(hx, hz), y1, pz(hx, hz), au0 + uX, av0 + uZ,
            px(-hx, hz), y1, pz(-hx, hz), au0, av0 + uZ,
            0f, 1f, 0f
        )
        quadUv(
            px(-hx, hz), y0, pz(-hx, hz), au0, av0,
            px(hx, hz), y0, pz(hx, hz), au0 + uX, av0,
            px(hx, -hz), y0, pz(hx, -hz), au0 + uX, av0 + uZ,
            px(-hx, -hz), y0, pz(-hx, -hz), au0, av0 + uZ,
            0f, -1f, 0f
        )
        quadUv(
            px(-hx, hz), y0, pz(-hx, hz), au0, av0 + vY,
            px(hx, hz), y0, pz(hx, hz), au0 + uX, av0 + vY,
            px(hx, hz), y1, pz(hx, hz), au0 + uX, av0,
            px(-hx, hz), y1, pz(-hx, hz), au0, av0,
            s, 0f, c
        )
        quadUv(
            px(hx, -hz), y0, pz(hx, -hz), au0, av0 + vY,
            px(-hx, -hz), y0, pz(-hx, -hz), au0 + uX, av0 + vY,
            px(-hx, -hz), y1, pz(-hx, -hz), au0 + uX, av0,
            px(hx, -hz), y1, pz(hx, -hz), au0, av0,
            -s, 0f, -c
        )
        quadUv(
            px(hx, -hz), y0, pz(hx, -hz), au0, av0 + vY,
            px(hx, hz), y0, pz(hx, hz), au0 + uZ, av0 + vY,
            px(hx, hz), y1, pz(hx, hz), au0 + uZ, av0,
            px(hx, -hz), y1, pz(hx, -hz), au0, av0,
            c, 0f, -s
        )
        quadUv(
            px(-hx, hz), y0, pz(-hx, hz), au0, av0 + vY,
            px(-hx, -hz), y0, pz(-hx, -hz), au0 + uZ, av0 + vY,
            px(-hx, -hz), y1, pz(-hx, -hz), au0 + uZ, av0,
            px(-hx, hz), y1, pz(-hx, hz), au0, av0,
            -c, 0f, s
        )
    }

    fun emissiveBox(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        colorCodeU: Float,
        yawRad: Float = 0f
    ) {
        rotatedBox(
            cx, cy, cz, sx, sy, sz, yawRad,
            atlasU0 = colorCodeU, atlasV0 = 0.5f,
            atlasU1 = colorCodeU, atlasV1 = 0.5f
        )
    }

    fun buildBatch(matType: WorldMaterialType, lodTier: Int = 0): WorldMeshBatch? {
        if (iLen == 0) return null
        val mesh = IndexedMesh(verts.copyOf(vLen), indices.copyOf(iLen))
        return WorldMeshBatch(matType, mesh, Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ), lodTier)
    }
}

class WorldMeshBatch(
    val materialType: WorldMaterialType,
    val mesh: IndexedMesh,
    val aabb: Aabb,
    val lodTier: Int = 0 // 0 = всегда, 1 = MED/HIGH/ULTRA, 2 = ULTRA-детализация фасадов и крыш
)

class WorldChunk(
    val id: Int,
    val batches: List<WorldMeshBatch>,
    val aabb: Aabb
) {
    fun release() {
        for (i in 0 until batches.size) batches[i].mesh.release()
    }
}

class CityWorld(
    val chunks: List<WorldChunk>,
    val groundMesh: IndexedMesh,
    val streetLamps: List<WorldPointLight>,
    val neonLights: List<WorldPointLight>,
    val roadPortals: FloatArray
) {
    fun release() {
        for (i in 0 until chunks.size) chunks[i].release()
        groundMesh.release()
    }
}

/**
 * Геометрия разметки строится один раз при сборке карты.
 * U полотна — поперечная координата в метрах, V — путь по замкнутой оси.
 * Целое число 48-метровых периодов исключает скачок штрихов и текстуры на старте.
 */
internal class RoadLayout(private val t: Track) {
    companion object {
        const val WHITE = 0f
        const val AMBER = 1f
        private const val JOINT = 2f
        private const val DRAIN = 3f
    }

    private val mountain = t.mapId == MapId.TOUGE_PASS
    private val loopLength = kotlin.math.round(t.totalLength / 48f) * 48f
    private val lengthScale = loopLength / t.totalLength
    val portals = FloatArray(4) { -100f }
    private val warning = BooleanArray(t.n)
    private val arrow = BooleanArray(t.n)
    private val x = FloatArray(4)
    private val y = FloatArray(4)
    private val z = FloatArray(4)
    private var seg = 0
    private var nx = 0f
    private var ny = 1f
    private var nz = 0f

    fun station(i: Int): Float = if (i == t.n) loopLength else t.cumDist[i] * lengthScale

    init {
        val preview = FloatArray(t.n)
        var portal = 0
        for (i in 0 until t.n) {
            if (t.isTunnel[i] != t.isTunnel[(i + t.n - 1) % t.n] && portal < portals.size) {
                portals[portal++] = station(i)
            }
            // Угол между касательными на отрезке длиной около 18–23 м.
            val p = (i + t.n - 3) % t.n
            val q = (i + 3) % t.n
            preview[i] = abs(t.tx[p] * t.tz[q] - t.tz[p] * t.tx[q])
        }
        val threshold = if (mountain) 0.31f else 0.36f
        var last = -100
        for (i in 0 until t.n) {
            if (i - last < 22 || preview[i] < threshold || preview[(i + t.n - 1) % t.n] >= threshold) continue
            if (t.isTunnel[i] || t.isBridge[i]) continue
            last = i
            for (k in 4..10 step 2) warning[(i + t.n - k) % t.n] = true
            arrow[(i + t.n - 14) % t.n] = true
        }
    }

    // Та же диагональ 00–11, что у quadUv. Каждая точка лежит на плоскости
    // исходного треугольника даже на подъёме в повороте.
    private fun point(k: Int, offset: Float, along: Float, lift: Float) {
        val i = seg
        val j = (i + 1) % t.n
        val w0 = t.halfWidth[i]
        val w1 = t.halfWidth[j]
        val hw = w0 + (w1 - w0) * along
        val d = offset.coerceIn(-hw, hw)
        val side0 = ((d - w1 * along) / w0).coerceIn(along - 1f, 1f - along)
        val s0 = side0 * w0
        val s1 = d - s0
        x[k] = t.cx[i] + (t.cx[j] - t.cx[i]) * along + t.lx(i) * s0 + t.lx(j) * s1
        y[k] = t.cy[i] + (t.cy[j] - t.cy[i]) * along + lift
        z[k] = t.cz[i] + (t.cz[j] - t.cz[i]) * along + t.lz(i) * s0 + t.lz(j) * s1
    }

    // Поперечные сечения трапеции. Отрицательный код означает дорожную краску.
    private fun strip(b: WorldBatchBuilder, a: Float, bEnd: Float,
                      centre0: Float, centre1: Float, half0: Float, half1: Float,
                      code: Float = -1f, lift: Float = 0.006f) {
        point(0, centre0 - half0, a, lift)
        point(1, centre0 + half0, a, lift)
        point(2, centre1 + half1, bEnd, lift)
        point(3, centre1 - half1, bEnd, lift)
        val u0 = max(code, 0f)
        val u1 = if (code < 0f) 1f else code
        b.quadUv(
            x[0], y[0], z[0], u0, 0f, x[1], y[1], z[1], u1, 0f,
            x[2], y[2], z[2], u1, 1f, x[3], y[3], z[3], u0, 1f,
            nx, ny, nz
        )
    }

    private fun laneArrow(b: WorldBatchBuilder, centre: Float) {
        strip(b, 0.08f, 0.58f, centre, centre, 0.105f, 0.105f)
        strip(b, 0.58f, 0.94f, centre, centre, 0.54f, 0.018f)
    }

    fun segment(i: Int, road: WorldBatchBuilder, paint: WorldBatchBuilder,
                hardware: WorldBatchBuilder, normalX: Float, normalY: Float, normalZ: Float) {
        seg = i
        nx = normalX; ny = normalY; nz = normalZ
        val j = (i + 1) % t.n
        val w0 = t.halfWidth[i]
        val w1 = t.halfWidth[j]
        val s0 = station(i)
        val s1 = station(i + 1)
        road.quadUv(
            t.cx[i] - t.lx(i) * w0, t.cy[i], t.cz[i] - t.lz(i) * w0, -w0, s0,
            t.cx[i] + t.lx(i) * w0, t.cy[i], t.cz[i] + t.lz(i) * w0,  w0, s0,
            t.cx[j] + t.lx(j) * w1, t.cy[j], t.cz[j] + t.lz(j) * w1,  w1, s1,
            t.cx[j] - t.lx(j) * w1, t.cy[j], t.cz[j] - t.lz(j) * w1, -w1, s1,
            nx, ny, nz
        )

        val span = max(0.1f, s1 - s0)
        val w = (w0 + w1) * 0.5f
        // Общие с worldFS границы окрашенной части. Внешняя полоса остаётся проезжей.
        val edge = if (mountain) 3.85f + (w - 6.2f) * 0.32f else min(8.50f, w - 1.05f)
        val prev = (i + t.n - 1) % t.n
        val next = (i + 12) % t.n
        val bridgeEnd = t.isBridge[i] != t.isBridge[prev]
        val deckJoint = if (t.isBridge[i]) t.isBridge[(i + 2) % t.n] && i % 9 == 0
                        else !mountain && i % 24 == 0
        if (i < 2 || i >= t.n - 2) return
        if (bridgeEnd || (deckJoint && !t.isTunnel[i])) {
            strip(hardware, 0f, 0.19f / span, 0f, 0f, w0 - 0.08f, w0 - 0.08f, JOINT)
        }

        // Керамические маркеры привязаны к покрытию, отражают только свет фар.
        val spacing = if (mountain || t.isTunnel[i]) 9f else 16f
        if ((s0 / spacing).toInt() != (s1 / spacing).toInt()) {
            val h = 0.070f / span
            val at = (((s0 / spacing).toInt() + 1) * spacing - s0) / span
            val centre = at.coerceIn(0.16f, 0.94f)
            for (side in -1..1 step 2) {
                val d = side * (edge + 0.17f)
                strip(hardware, centre - h, centre + h, d, d, 0.067f, 0.067f, WHITE, 0.016f)
            }
            val d = if (mountain) -0.16f else 0f
            strip(hardware, centre - h, centre + h, d, d, 0.065f, 0.065f, if (mountain) AMBER else WHITE, 0.016f)
        }
        if (t.isBridge[i] || t.isTunnel[i]) return

        val taper = !mountain && w - t.halfWidth[next] > 0.23f
        for (side in -1..1 step 2) {
            if (taper) {
                val h = (w - edge - 0.45f) * 0.5f
                val mid = edge + 0.30f + h
                strip(paint, 0.24f, 0.67f, side * (mid + h - 0.10f), side * (mid - h + 0.10f), 0.10f, 0.10f)
            }
            if (!mountain && !taper && i % 7 == 0) {
                val d = side * (w - 0.24f)
                strip(hardware, 0.21f, 0.21f + 0.68f / span, d, d, 0.145f, 0.145f, DRAIN)
            }
            if (warning[i]) {
                val d = side * edge * 0.53f
                strip(paint, 0.18f, 0.18f + 0.19f / span, d, d, edge * 0.38f, edge * 0.38f)
            }
        }
        if (!warning[i] && (arrow[i] || (!mountain && i % 64 == 18))) {
            if (mountain) laneArrow(paint, edge * 0.5f)
            else for (k in 0..3) laneArrow(paint, (k - 1.5f) * 0.5f * edge)
        }
    }
}

// Уровень улиц под эстакадой. Координаты гоночного полотна остаются в Track.
internal const val CITY_STREET_Y = -8.2f

// Один экземпляр на сборку города. Всё попадает в существующие чанки и LOD.
private class Expressway(private val t: Track) {
    private var bore = 0
    private var i = 0
    private var j = 0
    private var yaw = 0f
    private var w = 0f
    private fun x(d: Float, f: Float = 0f) = t.cx[i] + t.lx(i) * d + t.tx[i] * f
    private fun z(d: Float, f: Float = 0f) = t.cz[i] + t.lz(i) * d + t.tz[i] * f
    private fun frame(s: Int) {
        i = s
        j = (s + 1) % t.n
        yaw = atan2(t.tx[i], t.tz[i])
        w = t.halfWidth[i]
    }
    private fun box(b: WorldBatchBuilder, d: Float, y: Float, f: Float, width: Float, h: Float, depth: Float) {
        b.rotatedBox(x(d, f), y, z(d, f), width, h, depth, yaw)
    }
    private fun lamp(b: WorldBatchBuilder, d: Float, y: Float, f: Float, width: Float, h: Float, depth: Float, code: Float) {
        b.emissiveBox(x(d, f), y, z(d, f), width, h, depth, code, yaw)
    }

    // Профиль в поперечнике, расстояния от кромки. Между чанками совпадают все стыки.
    private fun band(b: WorldBatchBuilder, side: Float, a: Float, ya: Float, c: Float, yc: Float,
                     lateral: Float, up: Float, va: Float = 0f, vc: Float = 1f, glow: Float = -1f) {
        val a0 = side * (w + a); val a1 = side * (t.halfWidth[j] + a)
        val c0 = side * (w + c); val c1 = side * (t.halfWidth[j] + c)
        val u0 = if (glow >= 0f) glow else t.cumDist[i] / 5f
        val u1 = if (glow >= 0f) glow else t.cumDist[i + 1] / 5f
        b.quadUv(
            x(a0), ya, z(a0), u0, va,
            t.cx[j] + t.lx(j) * a1, ya, t.cz[j] + t.lz(j) * a1, u1, va,
            t.cx[j] + t.lx(j) * c1, yc, t.cz[j] + t.lz(j) * c1, u1, vc,
            x(c0), yc, z(c0), u0, vc,
            t.lx(i) * side * lateral, up, t.lz(i) * side * lateral
        )
    }
    private fun cross(b: WorldBatchBuilder, da: Float, ya: Float, db: Float, yb: Float, f: Float, r: Float) {
        b.cable(x(da, f), ya, z(da, f), x(db, f), yb, z(db, f), r)
    }

    fun deck(seg: Int, concrete: WorldBatchBuilder, metal: WorldBatchBuilder, detail: WorldBatchBuilder,
             glow: WorldBatchBuilder, signs: WorldBatchBuilder) {
        frame(seg)
        val bridge = t.isBridge[i]
        val tunnel = t.isTunnel[i]
        val lip = if (bridge) 2.5f else if (tunnel) 2.15f else 1.95f
        val endLip = if (t.isBridge[j]) 2.5f else if (t.isTunnel[j]) 2.15f else 1.95f
        val h0 = w + lip; val h1 = t.halfWidth[j] + endLip
        val thick = 1.32f
        val u0 = t.cumDist[i] / 7f; val u1 = t.cumDist[i + 1] / 7f
        concrete.quadUv(x(-h0), -thick, z(-h0), u0, 0f, x(h0), -thick, z(h0), u0, 3f,
            t.cx[j] + t.lx(j) * h1, -thick, t.cz[j] + t.lz(j) * h1, u1, 3f,
            t.cx[j] - t.lx(j) * h1, -thick, t.cz[j] - t.lz(j) * h1, u1, 0f, 0f, -1f, 0f)
        for (k in -1..1 step 2) {
            val s = k.toFloat()
            val ex = t.cx[j] + t.lx(j) * s * h1
            val ez = t.cz[j] + t.lz(j) * s * h1
            val ax = t.cx[j] + t.lx(j) * s * t.halfWidth[j]
            val az = t.cz[j] + t.lz(j) * s * t.halfWidth[j]
            concrete.quadUv(x(s * h0), -thick, z(s * h0), u0, 0.3f, ex, -thick, ez, u1, 0.3f,
                ex, 0f, ez, u1, 0f, x(s * h0), 0f, z(s * h0), u0, 0f, t.lx(i) * s, 0f, t.lz(i) * s)
            concrete.quadUv(x(s * w), 0f, z(s * w), u0, 0f, ax, 0f, az, u1, 0f,
                ex, 0f, ez, u1, 0.35f, x(s * h0), 0f, z(s * h0), u0, 0.35f, 0f, 1f, 0f)
            if (!tunnel) {
                // Коробчатый лонжерон и сервисный проход за ограждением.
                band(metal, s, -1.6f, -1.31f, -1.6f, -2.10f, 1f, 0f, 0f, 0.21f)
                band(metal, s, -1.95f, -2.10f, -1.25f, -2.10f, 0f, -1f, 0f, 0.12f)
                band(metal, s, 1.80f, 0.89f, 1.80f, 1.01f, -1f, 0f, 0f, 0.04f)
                if (i % 2 == 0) box(metal, s * (w + 1.80f), 0.5f, 0f, 0.085f, 1.02f, 0.085f)
            }
            if (bridge) {
                band(glow, s, 1.79f, 0.90f, 1.79f, 0.95f, -1f, 0f, glow = 0.65f)
                if (i % 3 == 0) {
                    box(metal, s * (w + 1.35f), 1.03f, 0f, 0.18f, 2.06f, 0.25f)
                    lamp(glow, s * (w + 1.35f), 2.09f, 0f, 0.19f, 0.085f, 0.26f, 0.25f)
                }
            }
            if (!tunnel && !bridge) {
                val residential = if (k > 0) i in 108..139 || i in 362..407 || i in 482..526 || i in 760..786
                                  else i in 248..277 || i in 420..461 || i in 578..626 || i in 806..843
                val p = (i + t.n - 3) % t.n; val q = (i + 3) % t.n
                val turn = (t.tx[p] * t.tz[q] - t.tz[p] * t.tx[q]) * s
                if (residential || turn > 0.16f) {
                    val top = if (residential) 4.35f else 3.05f
                    // Профилированная акустическая кассета и верхний козырёк.
                    // Сдвиг V на целое число периодов помечает кассеты в общей партии бетона.
                    band(concrete, s, 0.92f, 1.10f, 0.92f, top, -1f, 0f, -128f, -128f + (top - 1.1f) * 0.22f)
                    band(metal, s, 0.92f, top, 0.60f, top + 0.20f, -0.53f, -0.85f, 0f, 0.1f)
                    band(metal, s, 0.90f, 2.14f, 0.90f, 2.21f, -1f, 0f, 0f, 0.03f)
                    if (i % 2 == 0) box(metal, s * (w + 0.86f), (top + 1.1f) * 0.5f, 0f, 0.14f, top - 1.05f, 0.16f)
                    if (turn > 0.16f && i % 4 == 0) {
                        CityBuilder.addRoadSignFace(signs, x(s * (w + 0.54f)), 2.16f, z(s * (w + 0.54f)),
                            t.tx[i] * s, t.tz[i] * s, -t.lx(i) * s, -t.lz(i) * s, 1.02f, 0.52f, 7, flip = k < 0)
                    }
                }
                if (i % 27 == 4 && k == 1) {
                    box(metal, w + 1.34f, 0.86f, 0f, 0.52f, 1.72f, 1.12f)
                    box(metal, w + 1.34f, 1.77f, 0f, 0.60f, 0.12f, 1.18f)
                    lamp(glow, w + 1.00f, 1.59f, 0f, 0.06f, 0.12f, 0.44f, 0.45f)
                }
            }
        }
        if ((!bridge && i % 9 == 0) || i == 25 || i == 49) {
            val beam = if (bridge) h0 else w - 0.74f
            box(concrete, 0f, -2.63f, 0f, beam * 2f, 1.10f, 2.4f)
            for (k in -1..1 step 2) {
                val d = k * (if (bridge) w + 1.25f else w * 0.56f)
                box(concrete, d, -5.58f, 0f, 2.15f, 5.32f, 2.10f)
                box(concrete, d, -3.37f, 0f, 3.55f, 0.68f, 2.18f)
                box(metal, k * (w - 1.6f), -1.70f, 0f, 1.18f, 0.79f, 1.48f)
                box(detail, d, -7.74f, 0f, 3.26f, 0.94f, 3.25f)
            }
        }
    }

    // Пилоны с разнесёнными веерами. Чем дальше анкер, тем выше заделка троса.
    fun tower(seg: Int, concrete: WorldBatchBuilder, steel: WorldBatchBuilder, glow: WorldBatchBuilder,
              beacon: WorldBatchBuilder, fine: WorldBatchBuilder) {
        frame(seg)
        val foot = w + 1.50f
        for (k in -1..1 step 2) {
            val s = k.toFloat()
            val d = foot * s
            box(concrete, d, 5f, 0f, 2.00f, 10f, 3.35f)
            box(concrete, d, 28.5f, 0f, 1.52f, 37.1f, 2.50f)
            box(steel, d, 46.94f, 0f, 1.70f, 0.44f, 2.64f)
            lamp(beacon, d, 47.32f, 0f, 0.38f, 0.34f, 0.38f, 0.85f)
            for (dir in -1..1 step 2) {
                lamp(glow, d - s * 0.50f, 28.55f, dir * 1.26f, 0.12f, 36.40f, 0.045f, 0.65f)
                for (n in 1..6) {
                    val a = seg + dir * n * 2
                    val off = s * (t.halfWidth[a] + 1.46f)
                    val ax = t.cx[a] + t.lx(a) * off
                    val az = t.cz[a] + t.lz(a) * off
                    val y = 19.0f + n * 4.05f
                    concrete.cable(x(d), y, z(d), ax, 1.02f, az, 0.096f)
                    if (a != 37 || seg == 25) steel.rotatedBox(ax, 0.56f, az, 0.70f, 1.12f, 1.4f, atan2(t.tx[a], t.tz[a]))
                    box(fine, d, y, dir * 1.25f, 0.69f, 0.72f, 0.50f)
                }
                cross(steel, d, 11.2f, s * (foot - 4.6f), 15.1f, dir * 0.74f, 0.31f)
            }
        }
        for (y in floatArrayOf(15.4f, 43.8f)) {
            box(concrete, 0f, y, 0f, foot * 2f, 1.68f, 2.20f)
            lamp(glow, 0f, y - 0.83f, 0f, foot * 1.83f, 0.065f, 1.22f, 0.25f)
        }
    }

    // Геометрия на обеих сторонах портала с закрытием пространства над фаской.
    private fun portal(seg: Int, dir: Float, concrete: WorldBatchBuilder, steel: WorldBatchBuilder,
                       signs: WorldBatchBuilder, glow: WorldBatchBuilder) {
        frame(seg)
        box(concrete, 0f, 8.50f, 0f, (w + 2.20f) * 2f, 2.24f, 1.12f)
        box(steel, 0f, 9.61f, 0f, (w + 2.35f) * 2f, 0.22f, 1.48f)
        box(steel, 0f, 7.47f, dir * 0.59f, 2f * (w - 1.14f), 0.17f, 0.12f)
        for (k in -1..1 step 2) {
            val s = k.toFloat()
            val d = s * (w + 1.36f)
            box(concrete, d, 3.76f, 0f, 1.55f, 7.52f, 1.18f)
            val a = s * (w + 0.72f); val b = s * (w - 1.15f)
            val f = dir * 0.56f
            concrete.triUv(x(a, f), 5.6f, z(a, f), 0f, 1f, x(a, f), 7.40f, z(a, f), 0f, 0f,
                x(b, f), 7.40f, z(b, f), 0.8f, 0f, t.tx[i] * dir, 0f, t.tz[i] * dir)
            cross(steel, a, 5.60f, b, 7.40f, f, 0.11f)
            lamp(glow, d, 3.72f, dir * 0.60f, 0.12f, 5.3f, 0.065f, 0.05f)
            lamp(glow, s * w * 0.61f, 7.29f, 0f, 2.65f, 0.075f, 0.38f, 0.25f)
        }
        if (dir < 0f) {
            CityBuilder.addRoadSignFace(signs, x(0f,-0.59f), 8.53f, z(0f,-0.59f),
                t.lx(i), t.lz(i), -t.tx[i], -t.tz[i], 2.92f, 1.01f, 6)
        }
    }

    private fun fan(steel: WorldBatchBuilder, shell: WorldBatchBuilder, fine: WorldBatchBuilder, d: Float) {
        val y = 6.33f
        for (dir in -1..1 step 2) {
            box(steel, d, 7.07f, dir * 0.78f, 0.18f, 0.67f, 0.16f)
        }
        for (m in 0 until 10) {
            val a = m * 0.62831855f; val b = (m + 1) * 0.62831855f
            val da = d + cos(a) * 0.55f; val db = d + cos(b) * 0.55f
            val ya = y + sin(a) * 0.55f; val yb = y + sin(b) * 0.55f
            val mid = (a + b) * 0.5f
            shell.quadUv(x(da,-1.4f),ya,z(da,-1.4f),0f,0f, x(db,-1.4f),yb,z(db,-1.4f),0f,0.1f,
                x(db,1.4f),yb,z(db,1.4f),0.72f,0.1f, x(da,1.4f),ya,z(da,1.4f),0.72f,0f,
                t.lx(i) * cos(mid), sin(mid), t.lz(i) * cos(mid))
            for (dir in -1..1 step 2) {
                val f = dir * 1.37f
                steel.triUv(x(d,f),y,z(d,f),0f,0f, x(da,f),ya,z(da,f),1f,0f, x(db,f),yb,z(db,f),1f,1f,
                    dir * t.tx[i], 0f, dir * t.tz[i])
                cross(fine, da, ya, db, yb, dir * 1.41f, 0.04f)
                if (m % 2 == 0) cross(fine, d, y, da, ya, dir * 1.40f, 0.029f)
            }
        }
    }

    fun tunnel(seg: Int, concrete: WorldBatchBuilder, steel: WorldBatchBuilder, tile: WorldBatchBuilder,
               glow: WorldBatchBuilder, signs: WorldBatchBuilder, fine: WorldBatchBuilder,
               lights: MutableList<WorldPointLight>) {
        frame(seg)
        if (!t.isTunnel[(i + t.n - 1) % t.n]) bore++
        val amber = bore == 1
        val code = if (amber) 0.05f else 0.25f
        val niche = i == 689 || i == 704 || i == 884
        for (k in -1..1 step 2) {
            val s = k.toFloat()
            val recess = niche && (if (i == 704) k > 0 else k < 0)
            val off = if (recess) 1.53f else 0.72f
            band(tile, s, off, 1.10f, off, 3.9f, -1f, 0f, 0.99f, 0.52f)
            band(tile, s, 0.72f, 3.9f, 0.72f, 5.6f, -1f, 0f, 0.52f, 0.35f)
            band(tile, s, 0.72f, 5.6f, -1.15f, 7.4f, -0.694f, -0.72f, 0.35f, 0.01f)
            band(concrete, s, 1.9f, 0f, 1.9f, 8.6f, 1f, 0f)
            band(steel, s, 0.54f, 3.88f, 0.54f, 4.09f, -1f, 0f)
            band(steel, s, 0.54f, 3.88f, 0.74f, 3.88f, 0f, -1f)
            if (recess) {
                band(concrete, s, 0.70f, 1.12f, off, 1.12f, 0f, 1f)
                band(concrete, s, 0.70f, 3.90f, off, 3.90f, 0f, -1f)
                for (end in i..j) {
                    val dd = s * (t.halfWidth[end] + 1.13f)
                    concrete.rotatedBox(t.cx[end] + t.lx(end) * dd, 2.51f, t.cz[end] + t.lz(end) * dd,
                        0.83f, 2.80f, 0.10f, atan2(t.tx[end], t.tz[end]))
                }
                val d = s * (w + 1.22f)
                box(steel, d, 2.14f, 1.6f, 0.32f, 2.05f, 1.32f)
                lamp(glow, d - s * 0.18f, 2.82f, 1.6f, 0.065f, 0.16f, 0.84f, 0.85f)
                lamp(glow, d - s * 0.22f, 3.70f, 1.6f, 0.18f, 0.10f, 1.6f, 0.25f)
            }
            val d = s * (w - 2.82f)
            val span = t.cumDist[i + 1] - t.cumDist[i]
            band(steel, s, -3.09f, 7.27f, -2.55f, 7.27f, 0f, -1f)
            if (i % 3 != 0) {
                // Световая линия следует за поворотом тоннеля.
                band(glow, s, -3.01f, 7.23f, -2.63f, 7.23f, 0f, -1f, glow = code)
                band(glow, s, -3.01f, 7.23f, -3.01f, 7.30f, -1f, 0f, glow = code)
            } else {
                box(steel, d, 7.31f, 0f, 0.9f, 0.18f, 0.13f)
                lamp(glow, s * (w + 0.54f), 1.62f, span * 0.4f, 0.10f, 0.10f, 0.74f, 0.05f)
            }
        }
        if (i % 4 == 0) {
            val d = (if (i % 8 == 0) 1f else -1f) * (w - 2.82f)
            lights.add(WorldPointLight(x(d), 6.9f, z(d), if (amber) 1f else 0.79f,
                if (amber) 0.76f else 0.90f, if (amber) 0.48f else 1f))
        }
        if (i == 686 || i == 703 || i == 882 || i == 891) {
            fan(steel, concrete, fine, -1.28f)
            fan(steel, concrete, fine, 1.28f)
        }
        if (!t.isTunnel[(i + t.n - 1) % t.n]) portal(i, -1f, concrete, steel, signs, glow)
        if (!t.isTunnel[j]) portal(j, 1f, concrete, steel, signs, glow)
    }

    fun ramp(seg: Int, concrete: WorldBatchBuilder, metal: WorldBatchBuilder, glow: WorldBatchBuilder) {
        frame(seg)
        val side = -1f
        // Перепад высоты вынесен за пределы игрового коридора. Внешний пролёт
        // продолжается до пересечений с поперечными проездами.
        band(concrete, side, 12.75f, 12.95f, 23.25f, 12.95f, 0f, 1f)
        band(concrete, side, 12.75f, 11.45f, 23.25f, 11.45f, 0f, -1f)
        for (k in -1..1 step 2) {
            val off = 18f + 5.25f * k
            band(concrete, side, off, 11.45f, off, 13.89f, k.toFloat(), 0f)
            band(concrete, side, off, 13.89f, off - k * 0.26f, 13.89f, 0f, 1f)
            band(concrete, side, off - k * 0.26f, 13.89f, off - k * 0.26f, 12.95f, -k.toFloat(), 0f)
            band(metal, side, off - k * 0.50f, 11.10f, off - k * 0.50f, 11.45f, k.toFloat(), 0f)
        }
        val d = -(w + 18.0f)
        if ((i - 135) % 10 == 0) {
            box(concrete, d, 1.27f, 0f, 2.20f, 18.98f, 2.15f)
            box(concrete, d, 10.99f, 0f, 9.87f, 0.92f, 2.49f)
            box(metal, d + 4.71f, 15.38f, 0f, 0.16f, 5.04f, 0.16f)
            lamp(glow, d + 4.71f, 17.94f, 0f, 0.82f, 0.14f, 0.35f, 0.05f)
        }
    }

    fun gantry(seg: Int, steel: WorldBatchBuilder, detail: WorldBatchBuilder, glow: WorldBatchBuilder) {
        frame(seg)
        val half = w + 1.35f
        for (n in 0 until 16) {
            val a = half * (n * 0.125f - 1f)
            val b = a + half * 0.125f
            val even = (n % 2 == 0)
            cross(steel, a, if (even) 7.45f else 8.55f, b, if (even) 8.55f else 7.45f, 0.44f, 0.085f)
        }
        for (h in floatArrayOf(7.45f, 8.55f)) box(steel, 0f, h, 0.44f, 2f * half, 0.14f, 0.18f)
        for (k in -1..1 step 2) {
            box(steel, k * half, 1.24f, 0f, 0.83f, 2.48f, 0.90f)
            box(detail, k * half, 4.87f, 0.43f, 0.13f, 7.24f, 0.19f)
            lamp(glow, k * w * 0.44f, 8.51f, -0.69f, w * 0.36f, 0.08f, 0.11f, 0.25f)
        }
    }
}

object CityBuilder {
    private const val NUM_CHUNKS = 32
    private val overpasses = intArrayOf(128, 218, 295, 650, 742, 815, 922)
    private fun crossingYaw(t: Track, at: Int): Float =
        atan2(t.tx[at], t.tz[at]) + (if (at % 2 == 0) 0.24f else -0.22f)

    // Тот же разворот, что у пролёта. Проверка круга площадки против
    // повёрнутого прямоугольника выполняется только при сборке города.
    internal fun touchesOverpass(t: Track, x: Float, z: Float, radius: Float): Boolean {
        for (s in overpasses) {
            val dx = x - t.cx[s]; val dz = z - t.cz[s]
            val bound = 42f + radius
            if (dx * dx + dz * dz > bound * bound) continue
            val yaw = crossingYaw(t, s)
            val c = cos(yaw); val sn = sin(yaw)
            val u = max(0f, abs(dx * c - dz * sn) - 41f)
            val v = max(0f, abs(dx * sn + dz * c) - 5.75f)
            if (u * u + v * v < radius * radius) return true
        }
        return false
    }

    internal fun streetSide(s: Int): Float = if ((s / 80) % 2 == 0) 1f else -1f

    internal fun hasStreetPole(t: Track, s: Int): Boolean {
        if (t.isBridge[s] || t.isTunnel[s]) return false
        for (crossing in overpasses) if (abs(s - crossing) <= 3) return false
        return true
    }

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        // 3 уровня детализации (LOD 0 = базовый, LOD 1 = MED/HIGH, LOD 2 = ULTRA 3D архитектура)
        val builders = Array(3) { Array(NUM_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(256)
        val neonLights = ArrayList<WorldPointLight>(180)

        fun lodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            builders[tier][((ch % NUM_CHUNKS) + NUM_CHUNKS) % NUM_CHUNKS][mat.id]

        val segsPerChunk = t.n / NUM_CHUNKS

        val express = Expressway(t)
        val pavement = RoadLayout(t)
        val gantrySet = setOf(88, 175, 255, 330, 465, 638, 760, 845, 938)
        val speedSignSet = setOf(10, 150, 315, 355, 515, 668, 730, 860)

        // === 1. ГЕОМЕТРИЯ ДОРОГИ, МОСТА, ТОННЕЛЕЙ И БАРЬЕРОВ (100% БЕЗ ИЗМЕНЕНИЯ ТРАССЫ!) ===
        for (i in 0 until t.n) {
            val ch = (i / segsPerChunk).coerceIn(0, NUM_CHUNKS - 1)
            val j = (i + 1) % t.n
            val li = t.lx(i); val lzi = t.lz(i)
            val lj = t.lx(j); val lzj = t.lz(j)
            val w0 = t.halfWidth[i]
            val w1 = t.halfWidth[j]

            val roadB = lodB(0, ch, WorldMaterialType.ROAD)
            val concB = lodB(0, ch, WorldMaterialType.CONCRETE)
            val barrierB = lodB(0, ch, WorldMaterialType.BARRIER_CONCRETE)
            val metalB = lodB(0, ch, WorldMaterialType.DARK_METAL)
            val metalUltra = lodB(2, ch, WorldMaterialType.DARK_METAL)
            val tunB = lodB(0, ch, WorldMaterialType.TUNNEL_WALL)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val gantryB = lodB(0, ch, WorldMaterialType.GANTRY_SIGN)
            val concDet = lodB(1, ch, WorldMaterialType.CONCRETE)
            val concUltra = lodB(2, ch, WorldMaterialType.CONCRETE)
            val metalDet = lodB(1, ch, WorldMaterialType.DARK_METAL)
            val sidewalkB = lodB(0, ch, WorldMaterialType.SIDEWALK)
            val hardware = lodB(0, ch, WorldMaterialType.ROAD_HARDWARE)

            pavement.segment(i, roadB, lodB(0, ch, WorldMaterialType.ROAD_MARKING), hardware, 0f, 1f, 0f)

            if (i == 0) {
                val markB = lodB(0, ch, WorldMaterialType.ROAD_MARKING)
                val txi = t.tx[0]; val tzi = t.tz[0]
                val hwStart = w0 - 0.85f
                val cells = 12
                val cellW = (hwStart * 2f) / cells
                // Аккуратная двухрядная стартовая линия из белой дорожной краски (без пересвеченного неона!)
                for (row in 0 until 2) {
                    val zOff = -0.35f + row * 0.70f
                    for (c in 0 until cells) {
                        if ((c + row) % 2 != 0) continue
                        val x0Off = -hwStart + c * cellW
                        val x1Off = x0Off + cellW
                        val p0x = t.cx[0] + li * x0Off + txi * (zOff - 0.34f)
                        val p0z = t.cz[0] + lzi * x0Off + tzi * (zOff - 0.34f)
                        val p1x = t.cx[0] + li * x1Off + txi * (zOff - 0.34f)
                        val p1z = t.cz[0] + lzi * x1Off + tzi * (zOff - 0.34f)
                        val p2x = t.cx[0] + li * x1Off + txi * (zOff + 0.34f)
                        val p2z = t.cz[0] + lzi * x1Off + tzi * (zOff + 0.34f)
                        val p3x = t.cx[0] + li * x0Off + txi * (zOff + 0.34f)
                        val p3z = t.cz[0] + lzi * x0Off + tzi * (zOff + 0.34f)
                        markB.quadUv(
                            p0x, 0.006f, p0z, 0f, 0f,
                            p1x, 0.006f, p1z, 1f, 0f,
                            p2x, 0.006f, p2z, 1f, 1f,
                            p3x, 0.006f, p3z, 0f, 1f,
                            0f, 1f, 0f
                        )
                    }
                }
            }

            // Профилированные отбойники Jersey и опоры поручня на всех пресетах
            val bU0 = t.cumDist[i] / 8.0f
            val bU1 = t.cumDist[i + 1] / 8.0f
            val yawSeg = atan2(t.tx[i], t.tz[i])
            for (side in floatArrayOf(-1f, 1f)) {
                val nInX = -li * side; val nInZ = -lzi * side
                if (!t.isTunnel[i] && !t.isBridge[i]) {
                    val ax = side * (w0 + 2.30f); val bx = side * (w1 + 2.30f)
                    val dx = side * (w0 + 4.45f); val ex = side * (w1 + 4.45f)
                    val y = CITY_STREET_Y + 0.16f
                    sidewalkB.quadUv(
                        t.cx[i] + li * ax, y, t.cz[i] + lzi * ax, bU0 * 2f, 0f,
                        t.cx[j] + lj * bx, y, t.cz[j] + lzj * bx, bU1 * 2f, 0f,
                        t.cx[j] + lj * ex, y, t.cz[j] + lzj * ex, bU1 * 2f, 1f,
                        t.cx[i] + li * dx, y, t.cz[i] + lzi * dx, bU0 * 2f, 1f, 0f, 1f, 0f)
                    concB.quadUv(
                        t.cx[i] + li * ax, y, t.cz[i] + lzi * ax, bU0, 0f,
                        t.cx[j] + lj * bx, y, t.cz[j] + lzj * bx, bU1, 0f,
                        t.cx[j] + lj * bx, CITY_STREET_Y, t.cz[j] + lzj * bx, bU1, 0.05f,
                        t.cx[i] + li * ax, CITY_STREET_Y, t.cz[i] + lzi * ax, bU0, 0.05f, nInX, 0f, nInZ)
                }
                val oBase0 = side * w0; val oBase1 = side * w1
                val oMid0 = side * (w0 + 0.28f);  val oMid1 = side * (w1 + 0.28f)
                val oTop0 = side * (w0 + 0.42f);  val oTop1 = side * (w1 + 0.42f)
                val oOut0 = side * (w0 + 1.05f);  val oOut1 = side * (w1 + 1.05f)

                barrierB.quadUv(
                    t.cx[i] + li * oBase0, 0f, t.cz[i] + lzi * oBase0, bU0, 1.0f,
                    t.cx[j] + lj * oBase1, 0f, t.cz[j] + lzj * oBase1, bU1, 1.0f,
                    t.cx[j] + lj * oMid1, 0.32f, t.cz[j] + lzj * oMid1, bU1, 0.65f,
                    t.cx[i] + li * oMid0, 0.32f, t.cz[i] + lzi * oMid0, bU0, 0.65f,
                    nInX * 0.8f, 0.6f, nInZ * 0.8f
                )
                barrierB.quadUv(
                    t.cx[i] + li * oMid0, 0.32f, t.cz[i] + lzi * oMid0, bU0, 0.65f,
                    t.cx[j] + lj * oMid1, 0.32f, t.cz[j] + lzj * oMid1, bU1, 0.65f,
                    t.cx[j] + lj * oTop1, 1.12f, t.cz[j] + lzj * oTop1, bU1, 0.0f,
                    t.cx[i] + li * oTop0, 1.12f, t.cz[i] + lzi * oTop0, bU0, 0.0f,
                    nInX, 0.12f, nInZ
                )
                barrierB.quadUv(
                    t.cx[i] + li * oTop0, 1.12f, t.cz[i] + lzi * oTop0, bU0, 0.0f,
                    t.cx[j] + lj * oTop1, 1.12f, t.cz[j] + lzj * oTop1, bU1, 0.0f,
                    t.cx[j] + lj * oOut1, 1.12f, t.cz[j] + lzj * oOut1, bU1, 0.25f,
                    t.cx[i] + li * oOut0, 1.12f, t.cz[i] + lzi * oOut0, bU0, 0.25f,
                    0f, 1f, 0f
                )
                if (!t.isTunnel[i]) {
                    val oRail0 = side * (w0 + 0.62f); val oRail1 = side * (w1 + 0.62f)
                    metalB.quadUv(
                        t.cx[i] + li * oRail0, 1.32f, t.cz[i] + lzi * oRail0, bU0, 0.4f,
                        t.cx[j] + lj * oRail1, 1.32f, t.cz[j] + lzj * oRail1, bU1, 0.4f,
                        t.cx[j] + lj * oRail1, 1.50f, t.cz[j] + lzj * oRail1, bU1, 0.2f,
                        t.cx[i] + li * oRail0, 1.50f, t.cz[i] + lzi * oRail0, bU0, 0.2f,
                        nInX, 0f, nInZ
                    )
                    if (i % 3 == 0) {
                        val px = t.cx[i] + li * side * (w0 + 0.68f)
                        val pz = t.cz[i] + lzi * side * (w0 + 0.68f)
                        metalB.rotatedBox(px, 1.30f, pz, 0.12f, 0.44f, 0.12f, yawSeg)
                    }
                }
            }

            express.deck(i, concB, metalB, concDet, emiB, gantryB)
            // Тоннели Shutoku C1 (сегменты 678..712 и 870..896)
            if (t.isTunnel[i]) {
                val ceilY = 7.4f
                express.tunnel(i, concB, metalB, tunB, emiB, gantryB, metalUltra, streetLamps)
                tunB.quadUv(
                    t.cx[i] - li * (w0 - 1.15f), ceilY, t.cz[i] - lzi * (w0 - 1.15f), t.cumDist[i] / 5f, 0.0f,
                    t.cx[i] + li * (w0 - 1.15f), ceilY, t.cz[i] + lzi * (w0 - 1.15f), t.cumDist[i] / 5f, 0.4f,
                    t.cx[j] + lj * (w1 - 1.15f), ceilY, t.cz[j] + lzj * (w1 - 1.15f), t.cumDist[i + 1] / 5f, 0.4f,
                    t.cx[j] - lj * (w1 - 1.15f), ceilY, t.cz[j] - lzj * (w1 - 1.15f), t.cumDist[i + 1] / 5f, 0.0f,
                    0f, -1f, 0f
                )
                concB.quadUv(
                    t.cx[i] - li * (w0 + 1.9f), ceilY + 1.2f, t.cz[i] - lzi * (w0 + 1.9f), bU0, 0f,
                    t.cx[i] + li * (w0 + 1.9f), ceilY + 1.2f, t.cz[i] + lzi * (w0 + 1.9f), bU0, 1f,
                    t.cx[j] + lj * (w1 + 1.9f), ceilY + 1.2f, t.cz[j] + lzj * (w1 + 1.9f), bU1, 1f,
                    t.cx[j] - lj * (w1 + 1.9f), ceilY + 1.2f, t.cz[j] - lzj * (w1 + 1.9f), bU1, 0f,
                    0f, 1f, 0f
                )
            }

            if (t.isBridge[i] && (i == 25 || i == 49)) {
                express.tower(i, concB, metalB, emiB, lodB(0, ch, WorldMaterialType.AVIATION_BEACON), metalDet)
            }

            // Катафоты вдоль отбойников
            if (i % 6 == 0) {
                val rx = t.cx[i] + li * (w0 + 0.34f); val rz = t.cz[i] + lzi * (w0 + 0.34f)
                hardware.emissiveBox(rx, 0.92f, rz, 0.11f, 0.13f, 0.20f, RoadLayout.AMBER, yawSeg)
                val lx2 = t.cx[i] - li * (w0 + 0.34f); val lz2 = t.cz[i] - lzi * (w0 + 0.34f)
                hardware.emissiveBox(lx2, 0.92f, lz2, 0.11f, 0.13f, 0.20f, RoadLayout.WHITE, yawSeg)
            }

            // Фонари магистрали (вне тоннелей)
            if (!t.isTunnel[i] && i % 14 == 0 && !touchesOverpass(t, t.cx[i], t.cz[i], w0 * 0.45f)) {
                val side = if ((i / 14) % 2 == 0) 1f else -1f
                val poleX = t.cx[i] + li * side * (w0 + 1.05f)
                val poleZ = t.cz[i] + lzi * side * (w0 + 1.05f)
                concB.rotatedBox(poleX, 0.6f, poleZ, 0.44f, 1.2f, 0.44f, yawSeg)
                metalB.rotatedBox(poleX, 4.9f, poleZ, 0.20f, 8.2f, 0.20f, yawSeg)
                val armMidX = t.cx[i] + li * side * (w0 - 0.55f)
                val armMidZ = t.cz[i] + lzi * side * (w0 - 0.55f)
                metalB.rotatedBox(armMidX, 8.95f, armMidZ, 3.2f, 0.17f, 0.17f, yawSeg)
                val lampX = t.cx[i] + li * side * (w0 - 1.85f)
                val lampZ = t.cz[i] + lzi * side * (w0 - 1.85f)
                metalB.rotatedBox(lampX, 8.92f, lampZ, 1.35f, 0.16f, 0.44f, yawSeg)
                emiB.emissiveBox(lampX, 8.80f, lampZ, 1.15f, 0.09f, 0.34f, 0.05f, yawSeg)
                streetLamps.add(WorldPointLight(lampX, 8.4f, lampZ, 0.98f, 0.87f, 0.72f))
            }

            // Дорожные знаки скорости 80/60
            if (!t.isTunnel[i] && i in speedSignSet) {
                val side = -1f
                val sx = t.cx[i] + li * side * (w0 + 1.15f)
                val sz = t.cz[i] + lzi * side * (w0 + 1.15f)
                metalB.rotatedBox(sx, 2.2f, sz, 0.16f, 4.4f, 0.16f, yawSeg)
                val slot = if (t.section[i] == 0) 4 else 5
                addRoadSignFace(gantryB, sx - t.tx[i] * 0.12f, 4.0f, sz - t.tz[i] * 0.12f, li, lzi, -t.tx[i], -t.tz[i], 0.84f, 0.84f, slot, square = true)
            }

            // Ферменные арки Shutoku с читаемыми указателями
            if (!t.isTunnel[i] && i in gantrySet) {
                val p1x = t.cx[i] + li * (w0 + 1.35f); val p1z = t.cz[i] + lzi * (w0 + 1.35f)
                val p2x = t.cx[i] - li * (w0 + 1.35f); val p2z = t.cz[i] - lzi * (w0 + 1.35f)
                concB.rotatedBox(p1x, 4.3f, p1z, 0.52f, 8.6f, 0.70f, yawSeg)
                concB.rotatedBox(p2x, 4.3f, p2z, 0.52f, 8.6f, 0.70f, yawSeg)
                val spanW = (w0 + 1.35f) * 2f
                concB.rotatedBox(t.cx[i], 7.45f, t.cz[i], spanW, 0.30f, 0.38f, yawSeg)
                concB.rotatedBox(t.cx[i], 8.55f, t.cz[i], spanW, 0.30f, 0.38f, yawSeg)
                for (kx in -3..3) {
                    val off = kx * (w0 * 0.28f)
                    concB.rotatedBox(t.cx[i] + li * off, 8.0f, t.cz[i] + lzi * off, 0.15f, 1.1f, 0.15f, yawSeg)
                }

                express.gantry(i, metalB, metalDet, emiB)
                val pairIdx = (i / 80) % 2
                for (slot in 0 until 2) {
                    val signOff = if (slot == 0) -(w0 * 0.44f) else (w0 * 0.44f)
                    val atlasIdx = (pairIdx * 2 + slot) % 4
                    val sx = t.cx[i] + li * signOff
                    val sz = t.cz[i] + lzi * signOff
                    val halfSW = min(3.45f, w0 * 0.34f)
                    val signY0 = 5.95f; val signY1 = 8.40f
                    concB.rotatedBox(
                        sx - t.tx[i] * 0.275f, (signY0 + signY1) * 0.5f, sz - t.tz[i] * 0.275f,
                        halfSW * 2f + 0.14f, 2.50f, 0.16f, yawSeg
                    )
                    addRoadSignFace(
                        gantryB,
                        sx - t.tx[i] * 0.365f, (signY0 + signY1) * 0.5f, sz - t.tz[i] * 0.365f,
                        li, lzi, -t.tx[i], -t.tz[i], halfSW, (signY1 - signY0) * 0.5f, atlasIdx
                    )
                    metalB.rotatedBox(sx - t.tx[i] * 0.48f, signY1 + 0.18f, sz - t.tz[i] * 0.48f, halfSW * 1.4f, 0.10f, 0.54f, yawSeg)
                }
            }

            // Поперечные эстакады над трассой + стальные рёбра снизу на ULTRA
            if (!t.isTunnel[i] && !t.isBridge[i] && i in overpasses) {
                val bridgeYaw = crossingYaw(t, i)
                val bridgeSpan = 82f
                val fx = sin(bridgeYaw); val fz = cos(bridgeYaw)
                val junction = i == 128 || i == 218
                val deckY = if (junction) 11.98f else 9.5f
                concB.rotatedBox(t.cx[i], deckY, t.cz[i], bridgeSpan, 1.9f, 11.5f, bridgeYaw, uvScale = 0.09f)
                for (sign in -1..1 step 2) {
                    val gap = (i == 128 && sign > 0) || (i == 218 && sign < 0)
                    val count = if (gap) 2 else 1
                    for (part in 0 until count) {
                        val lo = if (!gap || part == 0) -41f else -21f
                        val hi = if (!gap || part == 1) 41f else -38f
                        val d = (lo + hi) * 0.5f
                        concB.rotatedBox(t.cx[i] + fx * sign * 5.4f + fz * d, deckY + 1.45f,
                            t.cz[i] + fz * sign * 5.4f - fx * d, hi - lo, 1.05f, 0.55f, bridgeYaw)
                    }
                }
                val pierH = deckY - 0.90f - CITY_STREET_Y
                val pierY = CITY_STREET_Y + pierH * 0.5f
                for (rib in -2..2) {
                    val off = rib * 2.35f
                    metalDet.rotatedBox(t.cx[i] + fx * off, deckY - 1.22f, t.cz[i] + fz * off,
                        bridgeSpan, 0.62f, 0.34f, bridgeYaw)
                }
                val pierOff = w0 + 4.8f
                val bx = cos(bridgeYaw); val bz = -sin(bridgeYaw)
                for (side in floatArrayOf(-1f, 1f)) {
                    val px = t.cx[i] + bx * side * pierOff; val pz = t.cz[i] + bz * side * pierOff
                    concB.rotatedBox(px, pierY, pz, 2.2f, pierH, 2.6f, bridgeYaw)
                    concB.rotatedBox(px, deckY - 1.2f, pz, 3.6f, 1.0f, 8.8f, bridgeYaw)
                    val farPx = t.cx[i] + bx * side * (pierOff + 21f); val farPz = t.cz[i] + bz * side * (pierOff + 21f)
                    concB.rotatedBox(farPx, pierY, farPz, 2.0f, pierH, 2.2f, bridgeYaw)
                }
                // ULTRA: подмостовые несущие балки жёсткости
                for (rib in floatArrayOf(-12f, 0f, 12f)) {
                    concUltra.rotatedBox(t.cx[i] + bx * rib, deckY - 1.15f, t.cz[i] + bz * rib, 0.55f, 0.45f, 11.2f, bridgeYaw)
                }
                for (kLamp in floatArrayOf(-20f, 0f, 20f)) {
                    val lxUp = t.cx[i] + bx * kLamp; val lzUp = t.cz[i] + bz * kLamp
                    metalB.rotatedBox(lxUp, deckY + 4.2f, lzUp, 0.20f, 5.2f, 0.20f, bridgeYaw)
                    emiB.emissiveBox(lxUp, deckY + 6.7f, lzUp, 1.1f, 0.14f, 0.38f, 0.05f, bridgeYaw)
                }
            }

            if (i in 130 until 220) express.ramp(i, concB, metalB, emiB)
        }

        // === 2. ТОКИЙСКАЯ БАШНЯ-ОРИЕНТИР В ЦЕНТРЕ ГОРОДА ===
        run {
            val txTower = 190f; val tzTower = 175f
            val chT = (t.nearest(txTower, tzTower) / segsPerChunk).coerceIn(0, NUM_CHUNKS - 1)
            val cB = lodB(0, chT, WorldMaterialType.CONCRETE)
            val cU = lodB(2, chT, WorldMaterialType.CONCRETE)
            val eB = lodB(0, chT, WorldMaterialType.EMISSIVE_FIXTURE)
            val bB = lodB(0, chT, WorldMaterialType.AVIATION_BEACON)
            val baseSpread = 22f; val midSpread = 8f
            for (sx in floatArrayOf(-1f, 1f)) {
                for (sz in floatArrayOf(-1f, 1f)) {
                    cB.boxWorldUv(txTower + sx * baseSpread, -4f, tzTower + sz * baseSpread, 4.8f, 8.5f, 4.8f)
                    cB.cable(txTower + sx * baseSpread, 0f, tzTower + sz * baseSpread, txTower + sx * midSpread, 110f, tzTower + sz * midSpread, 1.6f)
                    cB.cable(txTower + sx * midSpread, 110f, tzTower + sz * midSpread, txTower + sx * 2.5f, 210f, tzTower + sz * 2.5f, 1.1f)
                }
            }
            // ULTRA: решётчатые пояса башни
            for (hRing in floatArrayOf(40f, 75f, 150f, 182f)) {
                val spR = if (hRing < 110f) baseSpread + (midSpread - baseSpread) * (hRing / 110f)
                else midSpread + (2.5f - midSpread) * ((hRing - 110f) / 100f)
                cU.boxWorldUv(txTower, hRing, tzTower, spR * 2f, 1.4f, spR * 2f, 0.12f)
            }
            cB.boxWorldUv(txTower, 110f, tzTower, 22f, 8f, 22f, 0.12f)
            eB.emissiveBox(txTower, 110f, tzTower, 22.8f, 2.2f, 22.8f, 0.45f)
            cB.boxWorldUv(txTower, 208f, tzTower, 11f, 6f, 11f, 0.12f)
            eB.emissiveBox(txTower, 208f, tzTower, 11.6f, 1.6f, 11.6f, 0.45f)
            cB.boxWorldUv(txTower, 245f, tzTower, 1.4f, 68f, 1.4f, 0.1f)
            bB.emissiveBox(txTower, 281f, tzTower, 1.8f, 1.8f, 1.8f, 0.85f)
        }

        // Короткие пролёты проводов проходят снаружи, над нижней улицей.
        for (s in 8 until t.n - 20 step 20) {
            val end = s + 20
            if (!hasStreetPole(t, s) || !hasStreetPole(t, end) || streetSide(s) != streetSide(end)) continue
            val side = streetSide(s)
            val a = side * (t.halfWidth[s] + 3.65f)
            val b = side * (t.halfWidth[end] + 3.65f)
            val ax = t.cx[s] + t.lx(s) * a; val az = t.cz[s] + t.lz(s) * a
            val bx = t.cx[end] + t.lx(end) * b; val bz = t.cz[end] + t.lz(end) * b
            var clear = true
            for (k in s..end) {
                val u = (k - s) / 20f
                val dx = ax + (bx - ax) * u - t.cx[k]
                val dz = az + (bz - az) * u - t.cz[k]
                val gap = side * (dx * t.lx(k) + dz * t.lz(k)) - t.halfWidth[k]
                if (gap !in 2.4f..4.55f || !hasStreetPole(t, k)) { clear = false; break }
            }
            if (!clear) continue
            val wires = lodB(1, s / segsPerChunk, WorldMaterialType.DARK_METAL)
            val mx = (ax + bx) * 0.5f; val mz = (az + bz) * 0.5f
            val y = CITY_STREET_Y + 11.26f
            wires.cable(ax, y, az, mx, y - 0.78f, mz, 0.032f)
            wires.cable(mx, y - 0.78f, mz, bx, y, bz, 0.032f)
        }

        // === 3. ОБЪЁМНАЯ 3D-АРХИТЕКТУРА НОЧНОЙ ЯПОНИИ (12 УЛИЧНЫХ АРХЕТИПОВ, СПЛОШНОЙ ПЕРВЫЙ РЯД, РЕАЛЬНАЯ ГЛУБИНА) ===
        TokyoArchitecture.populateCity(t, NUM_CHUNKS, ::lodB, streetLamps, neonLights)

        val chunks = ArrayList<WorldChunk>(NUM_CHUNKS)
        for (ch in 0 until NUM_CHUNKS) {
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
                    addBuilt(builders[tier][ch][mat.id].buildBatch(mat, lodTier = tier))
                }
            }
            if (batches.isNotEmpty()) {
                chunks.add(WorldChunk(ch, batches, Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ)))
            }
        }

        val groundBuilder = WorldBatchBuilder()
        groundBuilder.quadUv(
            -3200f, CITY_STREET_Y, -3200f, 0f, 0f,
            3200f, CITY_STREET_Y, -3200f, 64f, 0f,
            3200f, CITY_STREET_Y, 3200f, 64f, 64f,
            -3200f, CITY_STREET_Y, 3200f, 0f, 64f,
            0f, 1f, 0f
        )
        val groundMesh = groundBuilder.buildBatch(WorldMaterialType.CONCRETE, lodTier = 0)!!.mesh

        return CityWorld(chunks, groundMesh, streetLamps, neonLights, pavement.portals)
    }

    internal fun addRoadSignFace(
        builder: WorldBatchBuilder,
        cx: Float, cy: Float, cz: Float,
        rightX: Float, rightZ: Float,
        nx: Float, nz: Float,
        halfW: Float, halfH: Float,
        slotIndex: Int,
        flip: Boolean = false,
        square: Boolean = false
    ) {
        val idx = ((slotIndex % 8) + 8) % 8
        val inset = if (square) 0.125f else 0f
        val startU = (idx % 2) * 0.5f + 0.004f + inset
        val spanU = 0.492f - 2f * inset
        val au0 = if (flip) startU + spanU else startU
        val av0 = (idx / 2) * 0.25f + 0.004f
        val au1 = if (flip) startU else startU + spanU
        val av1 = av0 + 0.242f

        val lx = cx + rightX * halfW; val lz = cz + rightZ * halfW
        val rx = cx - rightX * halfW; val rz = cz - rightZ * halfW
        builder.quadUv(
            lx, cy - halfH, lz, au0, av1,
            rx, cy - halfH, rz, au1, av1,
            rx, cy + halfH, rz, au1, av0,
            lx, cy + halfH, lz, au0, av0,
            nx, 0f, nz
        )
    }
}

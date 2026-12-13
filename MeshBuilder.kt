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
    TUNNEL_WALL(2),
    GLASS_TOWER(3),
    COMMERCIAL_TOWER(4),
    RESIDENTIAL_TOWER(5),
    TECH_TOWER(6),
    SHOWA_BLOCK(7),
    BRUTALIST_TOWER(8),
    NEON_SIGN(9),
    GANTRY_SIGN(10),
    EMISSIVE_FIXTURE(11),
    AVIATION_BEACON(12)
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
    private var verts = FloatArray(4096)
    private var vLen = 0
    private var indices = IntArray(2048)
    private var iLen = 0

    private var mnX = Float.POSITIVE_INFINITY
    private var mnY = Float.POSITIVE_INFINITY
    private var mnZ = Float.POSITIVE_INFINITY
    private var mxX = Float.NEGATIVE_INFINITY
    private var mxY = Float.NEGATIVE_INFINITY
    private var mxZ = Float.NEGATIVE_INFINITY

    private fun pushVert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Int {
        if (vLen + 8 > verts.size) verts = verts.copyOf(verts.size * 2)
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
        if (iLen + 1 > indices.size) indices = indices.copyOf(indices.size * 2)
        indices[iLen++] = idx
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
        pushIndex(a); pushIndex(b); pushIndex(c)
        pushIndex(a); pushIndex(c); pushIndex(d)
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
    val neonLights: List<WorldPointLight>
) {
    fun release() {
        for (i in 0 until chunks.size) chunks[i].release()
        groundMesh.release()
    }
}

object CityBuilder {
    private const val NUM_CHUNKS = 32

    fun build(t: Track): CityWorld {
        val matCount = WorldMaterialType.values().size
        // 3 уровня детализации (LOD 0 = базовый, LOD 1 = MED/HIGH, LOD 2 = ULTRA 3D архитектура)
        val builders = Array(3) { Array(NUM_CHUNKS) { Array(matCount) { WorldBatchBuilder() } } }

        val streetLamps = ArrayList<WorldPointLight>(256)
        val neonLights = ArrayList<WorldPointLight>(180)

        fun lodB(tier: Int, ch: Int, mat: WorldMaterialType): WorldBatchBuilder =
            builders[tier][((ch % NUM_CHUNKS) + NUM_CHUNKS) % NUM_CHUNKS][mat.id]

        val segsPerChunk = t.n / NUM_CHUNKS

        val gantrySet = setOf(88, 175, 255, 330, 465, 638, 760, 845, 938)
        val overpassSet = setOf(128, 218, 295, 650, 742, 815, 922)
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
            val tunB = lodB(0, ch, WorldMaterialType.TUNNEL_WALL)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val gantryB = lodB(0, ch, WorldMaterialType.GANTRY_SIGN)
            val concDet = lodB(1, ch, WorldMaterialType.CONCRETE)
            val concUltra = lodB(2, ch, WorldMaterialType.CONCRETE)

            // Полотно дороги (идентично координатам Track)
            val v0 = t.cumDist[i] / 24.0f
            val v1 = t.cumDist[i + 1] / 24.0f
            roadB.quadUv(
                t.cx[i] - li * w0, 0f, t.cz[i] - lzi * w0, 0f, v0,
                t.cx[i] + li * w0, 0f, t.cz[i] + lzi * w0, 1f, v0,
                t.cx[j] + lj * w1, 0f, t.cz[j] + lzj * w1, 1f, v1,
                t.cx[j] - lj * w1, 0f, t.cz[j] - lzj * w1, 0f, v1,
                0f, 1f, 0f
            )

            if (i == 0) {
                emiB.quadUv(
                    t.cx[0] - li * (w0 - 0.6f), 0.028f, t.cz[0] - lzi * (w0 - 0.6f), 0.25f, 0.5f,
                    t.cx[0] + li * (w0 - 0.6f), 0.028f, t.cz[0] + lzi * (w0 - 0.6f), 0.25f, 0.5f,
                    t.cx[1] + lj * (w1 - 0.6f), 0.028f, t.cz[1] + lzj * (w1 - 0.6f), 0.25f, 0.5f,
                    t.cx[1] - lj * (w1 - 0.6f), 0.028f, t.cz[1] - lzj * (w1 - 0.6f), 0.25f, 0.5f,
                    0f, 1f, 0f
                )
            }

            // Профилированные отбойники Jersey + стойки поручня на ULTRA
            val bU0 = t.cumDist[i] / 8.0f
            val bU1 = t.cumDist[i + 1] / 8.0f
            val yawSeg = atan2(t.tx[i], t.tz[i])
            for (side in floatArrayOf(-1f, 1f)) {
                val nInX = -li * side; val nInZ = -lzi * side
                val oBase0 = side * (w0 + 0.04f); val oBase1 = side * (w1 + 0.04f)
                val oMid0 = side * (w0 + 0.28f);  val oMid1 = side * (w1 + 0.28f)
                val oTop0 = side * (w0 + 0.42f);  val oTop1 = side * (w1 + 0.42f)
                val oOut0 = side * (w0 + 1.05f);  val oOut1 = side * (w1 + 1.05f)

                concB.quadUv(
                    t.cx[i] + li * oBase0, 0f, t.cz[i] + lzi * oBase0, bU0, 1.0f,
                    t.cx[j] + lj * oBase1, 0f, t.cz[j] + lzj * oBase1, bU1, 1.0f,
                    t.cx[j] + lj * oMid1, 0.32f, t.cz[j] + lzj * oMid1, bU1, 0.65f,
                    t.cx[i] + li * oMid0, 0.32f, t.cz[i] + lzi * oMid0, bU0, 0.65f,
                    nInX * 0.8f, 0.6f, nInZ * 0.8f
                )
                concB.quadUv(
                    t.cx[i] + li * oMid0, 0.32f, t.cz[i] + lzi * oMid0, bU0, 0.65f,
                    t.cx[j] + lj * oMid1, 0.32f, t.cz[j] + lzj * oMid1, bU1, 0.65f,
                    t.cx[j] + lj * oTop1, 1.12f, t.cz[j] + lzj * oTop1, bU1, 0.0f,
                    t.cx[i] + li * oTop0, 1.12f, t.cz[i] + lzi * oTop0, bU0, 0.0f,
                    nInX, 0.12f, nInZ
                )
                concB.quadUv(
                    t.cx[i] + li * oTop0, 1.12f, t.cz[i] + lzi * oTop0, bU0, 0.0f,
                    t.cx[j] + lj * oTop1, 1.12f, t.cz[j] + lzj * oTop1, bU1, 0.0f,
                    t.cx[j] + lj * oOut1, 1.12f, t.cz[j] + lzj * oOut1, bU1, 0.25f,
                    t.cx[i] + li * oOut0, 1.12f, t.cz[i] + lzi * oOut0, bU0, 0.25f,
                    0f, 1f, 0f
                )
                if (!t.isTunnel[i]) {
                    val oRail0 = side * (w0 + 0.62f); val oRail1 = side * (w1 + 0.62f)
                    concB.quadUv(
                        t.cx[i] + li * oRail0, 1.32f, t.cz[i] + lzi * oRail0, bU0, 0.4f,
                        t.cx[j] + lj * oRail1, 1.32f, t.cz[j] + lzj * oRail1, bU1, 0.4f,
                        t.cx[j] + lj * oRail1, 1.50f, t.cz[j] + lzj * oRail1, bU1, 0.2f,
                        t.cx[i] + li * oRail0, 1.50f, t.cz[i] + lzi * oRail0, bU0, 0.2f,
                        nInX, 0f, nInZ
                    )
                    // ULTRA-детализация: стальные вертикальные стойки верхнего поручня и делинеаторы
                    if (i % 3 == 0) {
                        val px = t.cx[i] + li * side * (w0 + 0.68f)
                        val pz = t.cz[i] + lzi * side * (w0 + 0.68f)
                        concUltra.rotatedBox(px, 1.30f, pz, 0.12f, 0.44f, 0.12f, yawSeg)
                    }
                }
            }

            // Тоннели Shutoku C1 (сегменты 678..712 и 870..896)
            if (t.isTunnel[i]) {
                val ceilY = 7.4f
                val chamfY = 5.6f
                for (side in floatArrayOf(-1f, 1f)) {
                    val nInX = -li * side; val nInZ = -lzi * side
                    val wallO0 = side * (w0 + 0.72f); val wallO1 = side * (w1 + 0.72f)
                    val topO0 = side * (w0 - 1.15f);  val topO1 = side * (w1 - 1.15f)
                    tunB.quadUv(
                        t.cx[i] + li * wallO0, 1.10f, t.cz[i] + lzi * wallO0, bU0, 1.0f,
                        t.cx[j] + lj * wallO1, 1.10f, t.cz[j] + lzj * wallO1, bU1, 1.0f,
                        t.cx[j] + lj * wallO1, chamfY, t.cz[j] + lzj * wallO1, bU1, 0.35f,
                        t.cx[i] + li * wallO0, chamfY, t.cz[i] + lzi * wallO0, bU0, 0.35f,
                        nInX, 0f, nInZ
                    )
                    tunB.quadUv(
                        t.cx[i] + li * wallO0, chamfY, t.cz[i] + lzi * wallO0, bU0, 0.35f,
                        t.cx[j] + lj * wallO1, chamfY, t.cz[j] + lzj * wallO1, bU1, 0.35f,
                        t.cx[j] + lj * topO1, ceilY, t.cz[j] + lzj * topO1, bU1, 0.0f,
                        t.cx[i] + li * topO0, ceilY, t.cz[i] + lzi * topO0, bU0, 0.0f,
                        nInX * 0.7f, -0.7f, nInZ * 0.7f
                    )
                    val extO0 = side * (w0 + 1.9f); val extO1 = side * (w1 + 1.9f)
                    concB.quadUv(
                        t.cx[i] + li * extO0, 0f, t.cz[i] + lzi * extO0, bU0, 1f,
                        t.cx[j] + lj * extO1, 0f, t.cz[j] + lzj * extO1, bU1, 1f,
                        t.cx[j] + lj * extO1, ceilY + 1.2f, t.cz[j] + lzj * extO1, bU1, 0f,
                        t.cx[i] + li * extO0, ceilY + 1.2f, t.cz[i] + lzi * extO0, bU0, 0f,
                        -nInX, 0f, -nInZ
                    )
                }
                tunB.quadUv(
                    t.cx[i] - li * (w0 - 1.15f), ceilY, t.cz[i] - lzi * (w0 - 1.15f), bU0, 0.0f,
                    t.cx[i] + li * (w0 - 1.15f), ceilY, t.cz[i] + lzi * (w0 - 1.15f), bU0, 0.4f,
                    t.cx[j] + lj * (w1 - 1.15f), ceilY, t.cz[j] + lzj * (w1 - 1.15f), bU1, 0.4f,
                    t.cx[j] - lj * (w1 - 1.15f), ceilY, t.cz[j] - lzj * (w1 - 1.15f), bU1, 0.0f,
                    0f, -1f, 0f
                )
                concB.quadUv(
                    t.cx[i] - li * (w0 + 1.9f), ceilY + 1.2f, t.cz[i] - lzi * (w0 + 1.9f), bU0, 0f,
                    t.cx[i] + li * (w0 + 1.9f), ceilY + 1.2f, t.cz[i] + lzi * (w0 + 1.9f), bU0, 1f,
                    t.cx[j] + lj * (w1 + 1.9f), ceilY + 1.2f, t.cz[j] + lzj * (w1 + 1.9f), bU1, 1f,
                    t.cx[j] - lj * (w1 + 1.9f), ceilY + 1.2f, t.cz[j] - lzj * (w1 + 1.9f), bU1, 0f,
                    0f, 1f, 0f
                )
                // ULTRA: поперечные вентиляционные короба и балки под потолком тоннеля
                if (i % 6 == 0) {
                    concUltra.rotatedBox(t.cx[i], ceilY - 0.35f, t.cz[i], (w0 - 1.4f) * 2f, 0.32f, 0.45f, yawSeg)
                }
                if (i % 3 == 0) {
                    for (off in floatArrayOf(-3.2f, 3.2f)) {
                        val lxT = t.cx[i] + li * off; val lzT = t.cz[i] + lzi * off
                        emiB.emissiveBox(lxT, ceilY - 0.14f, lzT, 0.42f, 0.10f, 2.2f, 0.05f, yawSeg)
                    }
                    if (i % 6 == 0) {
                        streetLamps.add(WorldPointLight(t.cx[i], ceilY - 0.6f, t.cz[i], 1.0f, 0.84f, 0.56f))
                    }
                }
                if (!t.isTunnel[(i + t.n - 1) % t.n]) {
                    concB.rotatedBox(t.cx[i], ceilY + 1.6f, t.cz[i], (w0 + 2.4f) * 2f, 2.2f, 1.6f, yawSeg)
                    addRoadSignFace(gantryB, t.cx[i] - t.tx[i] * 0.9f, ceilY + 1.55f, t.cz[i] - t.tz[i] * 0.9f, li, lzi, -t.tx[i], -t.tz[i], 4.2f, 1.5f, 6)
                }
            }

            // Вантовый мост (сегменты 12..62)
            if (t.isBridge[i]) {
                for (side in floatArrayOf(-1f, 1f)) {
                    val gx = t.cx[i] + li * side * (w0 + 1.25f)
                    val gz = t.cz[i] + lzi * side * (w0 + 1.25f)
                    if (i % 4 == 0) {
                        concB.rotatedBox(gx, 1.6f, gz, 0.36f, 2.2f, 0.36f, yawSeg)
                        emiB.emissiveBox(gx, 2.55f, gz, 0.18f, 0.18f, 0.42f, 0.65f, yawSeg)
                    }
                }
                if (i == 25 || i == 49) {
                    val pH = 46f
                    val pOff = w0 + 2.2f
                    val pLeftX = t.cx[i] + li * pOff; val pLeftZ = t.cz[i] + lzi * pOff
                    val pRightX = t.cx[i] - li * pOff; val pRightZ = t.cz[i] - lzi * pOff
                    concB.rotatedBox(pLeftX, pH * 0.5f, pLeftZ, 1.8f, pH, 2.2f, yawSeg)
                    concB.rotatedBox(pRightX, pH * 0.5f, pRightZ, 1.8f, pH, 2.2f, yawSeg)
                    concB.rotatedBox(t.cx[i], 14.5f, t.cz[i], pOff * 2f + 1.6f, 1.8f, 1.8f, yawSeg)
                    concB.rotatedBox(t.cx[i], 34.0f, t.cz[i], pOff * 2f + 1.6f, 1.6f, 1.6f, yawSeg)
                    concB.rotatedBox(t.cx[i], pH - 1.2f, t.cz[i], pOff * 2f + 1.6f, 1.4f, 1.4f, yawSeg)
                    // ULTRA: диагональные стальные связи между пилонами выше проезжей части
                    concUltra.cable(pLeftX, 15.0f, pLeftZ, pRightX, 33.5f, pRightZ, 0.32f)
                    concUltra.cable(pRightX, 15.0f, pRightZ, pLeftX, 33.5f, pLeftZ, 0.32f)

                    val bcn = lodB(0, ch, WorldMaterialType.AVIATION_BEACON)
                    bcn.emissiveBox(pLeftX, pH + 0.8f, pLeftZ, 0.8f, 0.8f, 0.8f, 0.85f)
                    bcn.emissiveBox(pRightX, pH + 0.8f, pRightZ, 0.8f, 0.8f, 0.8f, 0.85f)
                    for (side in floatArrayOf(-1f, 1f)) {
                        val topX = t.cx[i] + li * side * pOff
                        val topZ = t.cz[i] + lzi * side * pOff
                        for (k in 1..6) {
                            val anchorY = pH - 2.0f - (k - 1) * 3.8f
                            for (dir in intArrayOf(-1, 1)) {
                                val segTarget = (i + dir * k * 2).coerceIn(12, 62)
                                val ax = t.cx[segTarget] + t.lx(segTarget) * side * (t.halfWidth[segTarget] + 1.25f)
                                val az = t.cz[segTarget] + t.lz(segTarget) * side * (t.halfWidth[segTarget] + 1.25f)
                                concB.cable(topX, anchorY, topZ, ax, 1.5f, az, 0.11f)
                            }
                        }
                    }
                }
            }

            // Шумозащитные экраны с вертикальными стальными колоннами и шевронами
            val prevI = (i + t.n - 3) % t.n
            val nextI = (i + 3) % t.n
            val curv = t.tx[prevI] * t.tz[nextI] - t.tz[prevI] * t.tx[nextI]
            if (!t.isTunnel[i] && !t.isBridge[i] && abs(curv) > 0.085f) {
                val outerSide = if (curv > 0f) -1f else 1f
                val oWall0 = outerSide * (w0 + 0.92f)
                val oWall1 = outerSide * (w1 + 0.92f)
                val nInX = -li * outerSide; val nInZ = -lzi * outerSide
                concB.quadUv(
                    t.cx[i] + li * oWall0, 1.15f, t.cz[i] + lzi * oWall0, bU0, 1.0f,
                    t.cx[j] + lj * oWall1, 1.15f, t.cz[j] + lzj * oWall1, bU1, 1.0f,
                    t.cx[j] + lj * oWall1, 3.40f, t.cz[j] + lzj * oWall1, bU1, 0.0f,
                    t.cx[i] + li * oWall0, 3.40f, t.cz[i] + lzi * oWall0, bU0, 0.0f,
                    nInX, 0f, nInZ
                )
                // ULTRA: вертикальные H-стойки шумозащитного экрана
                if (i % 2 == 0) {
                    val colX = t.cx[i] + li * outerSide * (w0 + 0.86f)
                    val colZ = t.cz[i] + lzi * outerSide * (w0 + 0.86f)
                    concUltra.rotatedBox(colX, 2.28f, colZ, 0.16f, 2.30f, 0.18f, yawSeg)
                }
                if (i % 5 == 0) {
                    val chX = t.cx[i] + li * outerSide * (w0 + 0.56f)
                    val chZ = t.cz[i] + lzi * outerSide * (w0 + 0.56f)
                    addRoadSignFace(gantryB, chX, 2.05f, chZ, t.tx[i] * outerSide, t.tz[i] * outerSide, nInX, nInZ, 1.15f, 0.72f, 7)
                }
            }

            // Катафоты вдоль отбойников
            if (i % 6 == 0) {
                val rx = t.cx[i] + li * (w0 + 0.34f); val rz = t.cz[i] + lzi * (w0 + 0.34f)
                emiB.emissiveBox(rx, 0.92f, rz, 0.11f, 0.13f, 0.20f, 0.45f, yawSeg)
                val lx2 = t.cx[i] - li * (w0 + 0.34f); val lz2 = t.cz[i] - lzi * (w0 + 0.34f)
                emiB.emissiveBox(lx2, 0.92f, lz2, 0.11f, 0.13f, 0.20f, 0.25f, yawSeg)
            }

            // Фонари магистрали (вне тоннелей)
            if (!t.isTunnel[i] && i % 14 == 0) {
                val side = if ((i / 14) % 2 == 0) 1f else -1f
                val poleX = t.cx[i] + li * side * (w0 + 1.05f)
                val poleZ = t.cz[i] + lzi * side * (w0 + 1.05f)
                concB.rotatedBox(poleX, 0.6f, poleZ, 0.44f, 1.2f, 0.44f, yawSeg)
                concB.rotatedBox(poleX, 4.9f, poleZ, 0.20f, 8.2f, 0.20f, yawSeg)
                val armMidX = t.cx[i] + li * side * (w0 - 0.55f)
                val armMidZ = t.cz[i] + lzi * side * (w0 - 0.55f)
                concB.rotatedBox(armMidX, 8.95f, armMidZ, 3.2f, 0.17f, 0.17f, yawSeg)
                val lampX = t.cx[i] + li * side * (w0 - 1.85f)
                val lampZ = t.cz[i] + lzi * side * (w0 - 1.85f)
                concB.rotatedBox(lampX, 8.92f, lampZ, 1.35f, 0.16f, 0.44f, yawSeg)
                emiB.emissiveBox(lampX, 8.80f, lampZ, 1.15f, 0.09f, 0.34f, 0.05f, yawSeg)
                streetLamps.add(WorldPointLight(lampX, 8.4f, lampZ, 1.0f, 0.77f, 0.46f))
            }

            // Дорожные знаки скорости 80/60
            if (!t.isTunnel[i] && i in speedSignSet) {
                val side = -1f
                val sx = t.cx[i] + li * side * (w0 + 1.15f)
                val sz = t.cz[i] + lzi * side * (w0 + 1.15f)
                concDet.rotatedBox(sx, 2.2f, sz, 0.16f, 4.4f, 0.16f, yawSeg)
                val slot = if (t.section[i] == 0) 4 else 5
                addRoadSignFace(gantryB, sx - t.tx[i] * 0.12f, 4.0f, sz - t.tz[i] * 0.12f, li, lzi, -t.tx[i], -t.tz[i], 1.15f, 1.15f, slot)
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

                val pairIdx = (i / 80) % 2
                for (slot in 0 until 2) {
                    val signOff = if (slot == 0) -(w0 * 0.44f) else (w0 * 0.44f)
                    val atlasIdx = (pairIdx * 2 + slot) % 4
                    val sx = t.cx[i] + li * signOff
                    val sz = t.cz[i] + lzi * signOff
                    val halfSW = min(3.45f, w0 * 0.34f)
                    val signY0 = 5.95f; val signY1 = 8.40f
                    concB.rotatedBox(
                        sx + t.tx[i] * 0.22f, (signY0 + signY1) * 0.5f, sz + t.tz[i] * 0.22f,
                        halfSW * 2f + 0.14f, 2.50f, 0.16f, yawSeg
                    )
                    addRoadSignFace(
                        gantryB,
                        sx - t.tx[i] * 0.08f, (signY0 + signY1) * 0.5f, sz - t.tz[i] * 0.08f,
                        li, lzi, -t.tx[i], -t.tz[i], halfSW, (signY1 - signY0) * 0.5f, atlasIdx
                    )
                    concDet.rotatedBox(sx - t.tx[i] * 0.48f, signY1 + 0.18f, sz - t.tz[i] * 0.48f, halfSW * 1.4f, 0.10f, 0.22f, yawSeg)
                }
            }

            // Поперечные эстакады над трассой + стальные рёбра снизу на ULTRA
            if (!t.isTunnel[i] && !t.isBridge[i] && i in overpassSet) {
                val skew = if (i % 2 == 0) 0.24f else -0.22f
                val bridgeYaw = yawSeg + skew
                val bridgeSpan = 82f
                val deckY = 9.5f
                concB.rotatedBox(t.cx[i], deckY, t.cz[i], bridgeSpan, 1.9f, 11.5f, bridgeYaw, uvScale = 0.09f)
                concB.rotatedBox(t.cx[i] - t.tx[i] * 5.4f, deckY + 1.45f, t.cz[i] - t.tz[i] * 5.4f, bridgeSpan, 1.05f, 0.55f, bridgeYaw)
                concB.rotatedBox(t.cx[i] + t.tx[i] * 5.4f, deckY + 1.45f, t.cz[i] + t.tz[i] * 5.4f, bridgeSpan, 1.05f, 0.55f, bridgeYaw)

                val pierOff = w0 + 4.8f
                val bx = cos(bridgeYaw); val bz = -sin(bridgeYaw)
                for (side in floatArrayOf(-1f, 1f)) {
                    val px = t.cx[i] + bx * side * pierOff; val pz = t.cz[i] + bz * side * pierOff
                    concB.rotatedBox(px, 4.3f, pz, 2.2f, 8.6f, 2.6f, bridgeYaw)
                    concB.rotatedBox(px, 8.3f, pz, 3.6f, 1.0f, 8.8f, bridgeYaw)
                    val farPx = t.cx[i] + bx * side * (pierOff + 21f); val farPz = t.cz[i] + bz * side * (pierOff + 21f)
                    concB.rotatedBox(farPx, 4.3f, farPz, 2.0f, 8.6f, 2.2f, bridgeYaw)
                }
                // ULTRA: подмостовые несущие балки жёсткости
                for (rib in floatArrayOf(-12f, 0f, 12f)) {
                    concUltra.rotatedBox(t.cx[i] + bx * rib, deckY - 1.15f, t.cz[i] + bz * rib, 0.55f, 0.45f, 11.2f, bridgeYaw)
                }
                for (kLamp in floatArrayOf(-20f, 0f, 20f)) {
                    val lxUp = t.cx[i] + bx * kLamp; val lzUp = t.cz[i] + bz * kLamp
                    concDet.rotatedBox(lxUp, deckY + 4.2f, lzUp, 0.20f, 5.2f, 0.20f, bridgeYaw)
                    emiB.emissiveBox(lxUp, deckY + 6.7f, lzUp, 1.1f, 0.14f, 0.38f, 0.05f, bridgeYaw)
                }
            }

            // Параллельная верхняя эстакада-развязка вдоль Секции A
            if (i in 150..240 && i % 3 == 0) {
                val rampOff = -(w0 + 18.5f)
                val rx0 = t.cx[i] + li * rampOff; val rz0 = t.cz[i] + lzi * rampOff
                val deckY = 12.2f
                concDet.rotatedBox(rx0, deckY, rz0, 10.5f, 1.5f, 12.0f, yawSeg, uvScale = 0.08f)
                if (i % 12 == 0) {
                    concDet.rotatedBox(rx0, deckY * 0.5f, rz0, 2.0f, deckY, 2.2f, yawSeg)
                    emiB.emissiveBox(rx0, deckY + 4.8f, rz0, 0.4f, 0.14f, 1.1f, 0.05f, yawSeg)
                }
            }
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

        // === 3. 440 РАЗНООБРАЗНЫХ 3D-ЗДАНИЙ ТОКИО (9 АРХЕТИПОВ, 6 ФАСАДОВ, 3D-ГЕОМЕТРИЯ ОКОН И КРЫШ) ===
        val neonPalette = arrayOf(
            floatArrayOf(1.0f, 0.22f, 0.42f),
            floatArrayOf(0.16f, 0.78f, 1.0f),
            floatArrayOf(1.0f, 0.64f, 0.18f),
            floatArrayOf(0.20f, 0.90f, 0.58f),
            floatArrayOf(0.95f, 0.82f, 0.45f)
        )

        val rnd = Random(2028)
        var placed = 0
        var tries = 0
        while (placed < 440 && tries < 7800) {
            tries++
            val x: Float
            val z: Float
            val nearRoad = placed % 4 != 3
            val refSeg: Int
            if (nearRoad) {
                refSeg = rnd.nextInt(t.n)
                val side = if (rnd.nextBoolean()) 1f else -1f
                val off = t.halfWidth[refSeg] + 18f + rnd.nextFloat() * 74f
                x = t.cx[refSeg] + t.lx(refSeg) * side * off
                z = t.cz[refSeg] + t.lz(refSeg) * side * off
            } else {
                x = -540f + rnd.nextFloat() * 1480f
                z = -590f + rnd.nextFloat() * 1340f
                refSeg = t.nearest(x, z)
            }

            var nearestSeg = refSeg
            var nearestDist2 = Float.MAX_VALUE
            for (k in 0 until t.n step 2) {
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val d2 = dx * dx + dz * dz
                if (d2 < nearestDist2) { nearestDist2 = d2; nearestSeg = k }
            }
            val secType = t.section[nearestSeg]

            // 9 архитектурных архетипов (добавлен #8: японский модернизм / брутализм Тораномон с кессонной решёткой)
            val roll = rnd.nextFloat()
            val archetype = when {
                !nearRoad && roll < 0.17f -> 5
                secType == 0 && roll < 0.34f -> 0
                secType == 0 && roll < 0.56f -> 6
                secType == 0 && roll < 0.72f -> 8
                secType == 1 && roll < 0.30f -> 7
                secType == 1 && roll < 0.55f -> 2
                roll < 0.20f -> 0
                roll < 0.38f -> 1
                roll < 0.52f -> 2
                roll < 0.65f -> 3
                roll < 0.76f -> 4
                roll < 0.88f -> 6
                roll < 0.95f -> 8
                else -> 7
            }

            val bw: Float; val bd: Float; val bh: Float
            when (archetype) {
                0 -> { bw = 18f + rnd.nextFloat() * 18f; bd = 18f + rnd.nextFloat() * 18f; bh = 58f + rnd.nextFloat() * 112f }
                1 -> { bw = 14f + rnd.nextFloat() * 14f; bd = 14f + rnd.nextFloat() * 14f; bh = 30f + rnd.nextFloat() * 54f }
                2 -> { bw = 15f + rnd.nextFloat() * 15f; bd = 12f + rnd.nextFloat() * 11f; bh = 24f + rnd.nextFloat() * 44f }
                3 -> { bw = 22f + rnd.nextFloat() * 16f; bd = 15f + rnd.nextFloat() * 13f; bh = 16f + rnd.nextFloat() * 24f }
                4 -> { bw = 8.5f + rnd.nextFloat() * 4.5f; bd = 9.5f + rnd.nextFloat() * 5.0f; bh = 28f + rnd.nextFloat() * 38f }
                5 -> { bw = 22f + rnd.nextFloat() * 14f; bd = 22f + rnd.nextFloat() * 14f; bh = 115f + rnd.nextFloat() * 88f }
                6 -> { bw = 16f + rnd.nextFloat() * 14f; bd = 15f + rnd.nextFloat() * 14f; bh = 46f + rnd.nextFloat() * 76f }
                7 -> { bw = 12f + rnd.nextFloat() * 12f; bd = 11f + rnd.nextFloat() * 10f; bh = 14f + rnd.nextFloat() * 22f }
                else -> { bw = 17f + rnd.nextFloat() * 14f; bd = 16f + rnd.nextFloat() * 13f; bh = 38f + rnd.nextFloat() * 62f }
            }

            val minSafeDist = t.halfWidth[nearestSeg] + 11.5f + 0.78f * max(bw, bd)
            if (nearestDist2 < minSafeDist * minSafeDist) continue
            var clearAll = true
            for (k in 0 until t.n step 4) {
                val dx = x - t.cx[k]; val dz = z - t.cz[k]
                val req = t.halfWidth[k] + 10.5f + 0.75f * max(bw, bd)
                if (dx * dx + dz * dz < req * req) { clearAll = false; break }
            }
            if (!clearAll) continue

            val ch = (nearestSeg / segsPerChunk).coerceIn(0, NUM_CHUNKS - 1)
            val concB = lodB(0, ch, WorldMaterialType.CONCRETE)
            val concDet = lodB(1, ch, WorldMaterialType.CONCRETE)
            val concUltra = lodB(2, ch, WorldMaterialType.CONCRETE)
            val neonB = lodB(0, ch, WorldMaterialType.NEON_SIGN)
            val emiB = lodB(0, ch, WorldMaterialType.EMISSIVE_FIXTURE)
            val beaconB = lodB(0, ch, WorldMaterialType.AVIATION_BEACON)

            val facadeMat = when (archetype) {
                0, 5 -> WorldMaterialType.GLASS_TOWER
                1, 3, 4 -> WorldMaterialType.COMMERCIAL_TOWER
                2 -> WorldMaterialType.RESIDENTIAL_TOWER
                6 -> WorldMaterialType.TECH_TOWER
                8 -> WorldMaterialType.BRUTALIST_TOWER
                else -> WorldMaterialType.SHOWA_BLOCK
            }
            val bodyB = lodB(0, ch, facadeMat)

            val uvOffX = rnd.nextFloat() * 4f
            val uvOffY = rnd.nextFloat() * 4f
            val uvScale = when (facadeMat) {
                WorldMaterialType.GLASS_TOWER -> 0.030f
                WorldMaterialType.TECH_TOWER -> 0.034f
                WorldMaterialType.BRUTALIST_TOWER -> 0.036f
                WorldMaterialType.COMMERCIAL_TOWER -> 0.040f
                WorldMaterialType.RESIDENTIAL_TOWER -> 0.044f
                else -> 0.052f
            }

            val toRoadX = t.cx[nearestSeg] - x
            val toRoadZ = t.cz[nearestSeg] - z
            val toRoadLen = max(0.01f, sqrt(toRoadX * toRoadX + toRoadZ * toRoadZ))
            val dirRX = toRoadX / toRoadLen
            val dirRZ = toRoadZ / toRoadLen
            val faceRoadYaw = atan2(dirRX, dirRZ)
            val isFrontRow = toRoadLen < 68f

            var topY = bh
            var topW = bw
            var topD = bd

            // Стилобат
            val podH = 6.0f + rnd.nextFloat() * 4.5f
            if (archetype != 4 && archetype != 7) {
                bodyB.boxWorldUv(x, podH * 0.5f, z, bw * 1.12f, podH, bd * 1.12f, uvScale, uvOffX, uvOffY)
                concB.boxWorldUv(x, podH + 0.4f, z, bw * 1.16f, 0.8f, bd * 1.16f, 0.12f)
            }

            // Основной объём
            bodyB.boxWorldUv(x, bh * 0.5f, z, bw, bh, bd, uvScale, uvOffX, uvOffY)

            when (archetype) {
                0 -> {
                    // Стеклянный небоскрёб Синдзюку: угловые пилоны + 3D фасадные импосты на ULTRA + уступ + корона
                    for (sx in floatArrayOf(-1f, 1f)) {
                        for (sz in floatArrayOf(-1f, 1f)) {
                            concB.boxWorldUv(x + sx * bw * 0.5f, bh * 0.5f, z + sz * bd * 0.5f, 1.3f, bh, 1.3f, 0.10f)
                        }
                    }
                    concB.boxWorldUv(x, bh * 0.48f, z, bw + 1.0f, 1.2f, bd + 1.0f, 0.10f)
                    if (isFrontRow) {
                        // ULTRA 3D-импосты окон (реальная геометрия рёбер фасада!)
                        for (m in -1..1) {
                            concUltra.boxWorldUv(x + m * (bw * 0.28f), bh * 0.5f, z + bd * 0.51f, 0.42f, bh, 0.48f, 0.12f)
                            concUltra.boxWorldUv(x + m * (bw * 0.28f), bh * 0.5f, z - bd * 0.51f, 0.42f, bh, 0.48f, 0.12f)
                        }
                    }
                    val tier1H = 18f + rnd.nextFloat() * 26f
                    topW = bw * 0.70f; topD = bd * 0.70f
                    val shiftX = (rnd.nextFloat() - 0.5f) * (bw - topW) * 0.6f
                    bodyB.boxWorldUv(x + shiftX, bh + tier1H * 0.5f, z, topW, tier1H, topD, uvScale, uvOffX + 0.3f, uvOffY)
                    topY = bh + tier1H
                    val crownCol = if (rnd.nextBoolean()) 0.65f else 0.45f
                    emiB.emissiveBox(x + shiftX, topY + 0.9f, z, topW * 0.98f, 0.52f, topD * 0.98f, crownCol)
                }
                1 -> {
                    // Коммерческая башня Сибуи: выступающие карнизы + вертикальные неоны на стальных кронштейнах
                    val ledges = (bh / 13f).toInt().coerceIn(2, 5)
                    for (l in 1..ledges) {
                        val ly = bh * l.toFloat() / (ledges + 1)
                        concB.boxWorldUv(x, ly, z, bw + 1.2f, 0.72f, bd + 1.2f, 0.12f)
                    }
                    val signCount = if (isFrontRow) 2 + rnd.nextInt(2) else 1
                    for (sc in 0 until signCount) {
                        val signIdx = 8 + rnd.nextInt(8)
                        val sH = 8.0f + rnd.nextFloat() * 9.0f
                        val sW = 2.2f + rnd.nextFloat() * 1.1f
                        val sy = podH + 5.5f + rnd.nextFloat() * max(2f, bh - podH - sH - 3f)
                        val sideJitter = (sc - 0.5f) * (bw * 0.34f)
                        val perpX = -dirRZ; val perpZ = dirRX
                        val distOut = max(bw, bd) * 0.54f + 1.5f
                        val sx = x + dirRX * distOut + perpX * sideJitter
                        val sz = z + dirRZ * distOut + perpZ * sideJitter
                        concDet.rotatedBox(sx - dirRX * 0.95f, sy + sH * 0.3f, sz - dirRZ * 0.95f, 0.24f, 0.24f, 2.0f, faceRoadYaw)
                        concDet.rotatedBox(sx - dirRX * 0.95f, sy - sH * 0.3f, sz - dirRZ * 0.95f, 0.24f, 0.24f, 2.0f, faceRoadYaw)
                        addNeonSignBox(neonB, sx, sy, sz, sW, sH, 0.44f, faceRoadYaw, signIdx)
                        if (isFrontRow && sc == 0) {
                            val nc = neonPalette[signIdx % neonPalette.size]
                            neonLights.add(WorldPointLight(sx + dirRX * 1.5f, sy.coerceAtMost(22f), sz + dirRZ * 1.5f, nc[0], nc[1], nc[2]))
                        }
                    }
                }
                2 -> {
                    // Японский жилой Mansion: вынесенная лестничная шахта + 3D плиты балконов + поручни на ULTRA + бак
                    val shaftW = bw * 0.28f; val shaftD = bd * 0.36f
                    concB.boxWorldUv(x + bw * 0.5f + shaftW * 0.4f, (bh + 4f) * 0.5f, z, shaftW, bh + 4f, shaftD, 0.10f)
                    val floors = (bh / 6.2f).toInt().coerceIn(3, 7)
                    for (l in 1..floors) {
                        val ly = bh * l.toFloat() / (floors + 1)
                        concDet.boxWorldUv(x, ly, z, bw + 1.5f, 0.36f, bd + 1.5f, 0.14f)
                        if (isFrontRow) {
                            // ULTRA: реальные объёмные парапеты балконов с теневыми щелями
                            concUltra.boxWorldUv(x, ly + 0.65f, z + bd * 0.5f + 0.62f, bw + 1.3f, 0.85f, 0.18f, 0.16f)
                            concUltra.boxWorldUv(x, ly + 0.65f, z - bd * 0.5f - 0.62f, bw + 1.3f, 0.85f, 0.18f, 0.16f)
                        }
                    }
                    concDet.boxWorldUv(x - bw * 0.22f, bh + 2.5f, z + bd * 0.18f, 3.6f, 4.0f, 3.6f, 0.15f)
                }
                3 -> {
                    // Широкий ТЦ с пилястрами и крышным билбордом на фермах + мостик обслуживания на ULTRA
                    for (f in -2..2) {
                        concB.boxWorldUv(x + f * (bw * 0.2f), bh * 0.5f, z + bd * 0.52f, 0.8f, bh, 0.9f, 0.12f)
                        concB.boxWorldUv(x + f * (bw * 0.2f), bh * 0.5f, z - bd * 0.52f, 0.8f, bh, 0.9f, 0.12f)
                    }
                    emiB.emissiveBox(x, bh + 0.5f, z, bw * 1.02f, 0.48f, bd * 1.02f, if (rnd.nextBoolean()) 0.65f else 0.45f)
                    val signIdx = rnd.nextInt(8)
                    val bbW = min(bw, 19f) * 0.88f
                    val bbH = 8.0f + rnd.nextFloat() * 4.5f
                    val bbY = bh + 2.5f + bbH * 0.5f
                    concDet.rotatedBox(x - dirRZ * bbW * 0.35f, bh + 2.4f, z + dirRX * bbW * 0.35f, 0.5f, 4.8f, 0.5f, faceRoadYaw)
                    concDet.rotatedBox(x + dirRZ * bbW * 0.35f, bh + 2.4f, z - dirRX * bbW * 0.35f, 0.5f, 4.8f, 0.5f, faceRoadYaw)
                    if (isFrontRow) {
                        concUltra.rotatedBox(x + dirRX * 0.9f, bh + 2.4f, z + dirRZ * 0.9f, bbW * 1.05f, 0.28f, 1.1f, faceRoadYaw)
                    }
                    addNeonSignBox(neonB, x, bbY, z, bbW, bbH, 0.68f, faceRoadYaw, signIdx)
                    if (isFrontRow) {
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(x + dirRX * 5f, bbY.coerceAtMost(26f), z + dirRZ * 5f, nc[0], nc[1], nc[2]))
                    }
                }
                4 -> {
                    // Узкий pencil-building с вертикальным неоном и выносным каркасом лестницы на ULTRA
                    val signIdx = 8 + rnd.nextInt(8)
                    val sH = bh * 0.62f
                    val sx = x + dirRX * (max(bw, bd) * 0.56f + 1.0f)
                    val sz = z + dirRZ * (max(bw, bd) * 0.56f + 1.0f)
                    addNeonSignBox(neonB, sx, bh * 0.56f, sz, 2.4f, sH, 0.48f, faceRoadYaw, signIdx)
                    emiB.emissiveBox(x, bh + 0.9f, z, bw * 0.92f, 0.42f, bd * 0.92f, 0.85f)
                    if (isFrontRow) {
                        concUltra.boxWorldUv(x - dirRX * (bw * 0.55f), bh * 0.45f, z - dirRZ * (bd * 0.55f), 1.4f, bh * 0.85f, 1.4f, 0.16f)
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(sx + dirRX * 1.5f, (bh * 0.45f).coerceAtMost(22f), sz + dirRZ * 1.5f, nc[0], nc[1], nc[2]))
                    }
                }
                5 -> {
                    // Знаковая 3-ярусная башня горизонта с диагональной решёткой (в стиле Shinjuku)
                    val t1H = 26f + rnd.nextFloat() * 22f
                    val t1W = bw * 0.72f; val t1D = bd * 0.72f
                    bodyB.boxWorldUv(x, bh + t1H * 0.5f, z, t1W, t1H, t1D, uvScale, uvOffX, uvOffY)
                    val t2H = 18f + rnd.nextFloat() * 18f
                    topW = bw * 0.46f; topD = bd * 0.46f
                    bodyB.boxWorldUv(x, bh + t1H + t2H * 0.5f, z, topW, t2H, topD, uvScale, uvOffX + 0.4f, uvOffY)
                    topY = bh + t1H + t2H
                    emiB.emissiveBox(x, topY * 0.5f, z + topD * 0.52f, 0.48f, topY * 0.92f, 0.48f, 0.65f)
                    emiB.emissiveBox(x, topY * 0.5f, z - topD * 0.52f, 0.48f, topY * 0.92f, 0.48f, 0.65f)
                    emiB.emissiveBox(x, topY + 0.9f, z, topW * 1.02f, 0.72f, topD * 1.02f, 0.85f)
                }
                6 -> {
                    // Хай-тек башня Роппонги / Гинза: боковое крыло + горизонтальные солнцезащитные козырьки на ULTRA
                    val wingH = bh * 0.62f
                    val wingW = bw * 0.55f; val wingD = bd * 0.68f
                    bodyB.boxWorldUv(x + bw * 0.55f, wingH * 0.5f, z, wingW, wingH, wingD, uvScale, uvOffX + 0.6f, uvOffY)
                    concB.boxWorldUv(x + bw * 0.55f, wingH + 0.5f, z, wingW + 0.6f, 1.0f, wingD + 0.6f, 0.12f)
                    if (isFrontRow) {
                        val louverCount = (bh / 10f).toInt().coerceIn(3, 6)
                        for (lv in 1..louverCount) {
                            val ly = bh * lv.toFloat() / (louverCount + 1)
                            concUltra.boxWorldUv(x, ly, z, bw + 0.95f, 0.28f, bd + 0.95f, 0.14f)
                        }
                    }
                    emiB.emissiveBox(x, bh + 1.2f, z, topW * 0.85f, 0.32f, topD * 0.85f, 0.25f)
                }
                7 -> {
                    // Плотный городской квартал Showa / Izakaya: козырёк витрины + вывеска над входом
                    val awningX = x + dirRX * (max(bw, bd) * 0.52f + 0.9f)
                    val awningZ = z + dirRZ * (max(bw, bd) * 0.52f + 0.9f)
                    concDet.rotatedBox(awningX, 4.2f, awningZ, min(bw, bd) * 0.85f, 0.35f, 2.2f, faceRoadYaw)
                    val signIdx = rnd.nextInt(8)
                    addNeonSignBox(neonB, awningX, 6.2f, awningZ, min(bw, bd) * 0.72f, 2.6f, 0.4f, faceRoadYaw, signIdx)
                    if (isFrontRow && rnd.nextFloat() < 0.65f) {
                        val nc = neonPalette[signIdx % neonPalette.size]
                        neonLights.add(WorldPointLight(awningX + dirRX * 2f, 6.2f, awningZ + dirRZ * 2f, nc[0], nc[1], nc[2]))
                    }
                }
                else -> {
                    // Архетип #8: японский модернизм / брутализм Тораномон — массивные 3D-колонны и бетонный козырёк
                    for (m in -1..1) {
                        concB.boxWorldUv(x + m * (bw * 0.34f), bh * 0.5f, z + bd * 0.52f, 1.15f, bh, 0.95f, 0.11f)
                        concB.boxWorldUv(x + m * (bw * 0.34f), bh * 0.5f, z - bd * 0.52f, 1.15f, bh, 0.95f, 0.11f)
                    }
                    concB.boxWorldUv(x, bh + 1.1f, z, bw + 2.2f, 2.0f, bd + 2.2f, 0.11f)
                    topY = bh + 2.0f
                    if (isFrontRow) {
                        // ULTRA: горизонтальные кессонные балки фасада
                        for (bIdx in 1..4) {
                            val by = bh * bIdx * 0.2f
                            concUltra.boxWorldUv(x, by, z, bw + 1.3f, 0.65f, bd + 1.3f, 0.12f)
                        }
                    }
                }
            }

            // Детализированные крыши: парапет, пентхаус, чиллеры/вентиляция и антенны на ULTRA
            concB.boxWorldUv(x, topY + 0.72f, z, topW + 0.5f, 1.45f, topD + 0.5f, 0.14f)
            val pentW = topW * 0.42f; val pentD = topD * 0.42f
            val pentH = 3.0f + rnd.nextFloat() * 3.6f
            concDet.boxWorldUv(x + topW * 0.12f, topY + pentH * 0.5f, z - topD * 0.1f, pentW, pentH, pentD, 0.14f)
            concDet.boxWorldUv(x - topW * 0.22f, topY + 1.6f, z + topD * 0.2f, topW * 0.22f, 1.8f, topD * 0.18f, 0.16f)

            if (isFrontRow) {
                // ULTRA: дополнительное крышное оборудование (чиллеры, вентиляционные трубы, радиомачты)
                concUltra.boxWorldUv(x - topW * 0.24f, topY + 2.6f, z - topD * 0.22f, topW * 0.16f, 2.2f, topD * 0.16f, 0.16f)
                concUltra.boxWorldUv(x + topW * 0.26f, topY + 4.8f, z + topD * 0.22f, 0.22f, 7.5f, 0.22f, 0.16f)
            }

            if (topY > 64f) {
                val spireH = 14f + rnd.nextFloat() * 24f
                concDet.boxWorldUv(x, topY + spireH * 0.5f, z, 0.52f, spireH, 0.52f, 0.15f)
                beaconB.emissiveBox(x, topY + spireH + 0.7f, z, 1.05f, 1.05f, 1.05f, 0.85f)
            }

            placed++
        }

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
            -3200f, -0.18f, -3200f, 0f, 0f,
            3200f, -0.18f, -3200f, 64f, 0f,
            3200f, -0.18f, 3200f, 64f, 64f,
            -3200f, -0.18f, 3200f, 0f, 64f,
            0f, 1f, 0f
        )
        val groundMesh = groundBuilder.buildBatch(WorldMaterialType.CONCRETE, lodTier = 0)!!.mesh

        return CityWorld(chunks, groundMesh, streetLamps, neonLights)
    }

    private fun addNeonSignBox(
        builder: WorldBatchBuilder,
        cx: Float, cy: Float, cz: Float,
        w: Float, h: Float, depth: Float,
        yawRad: Float,
        atlasIndex: Int
    ) {
        val idx = ((atlasIndex % 16) + 16) % 16
        val u0 = (idx % 4) * 0.25f + 0.004f
        val v0 = (idx / 4) * 0.25f + 0.004f
        val u1 = u0 + 0.242f
        val v1 = v0 + 0.242f
        builder.rotatedBox(
            cx, cy, cz, w, h, depth, yawRad,
            atlasU0 = u0, atlasV0 = v0, atlasU1 = u1, atlasV1 = v1
        )
    }

    private fun addRoadSignFace(
        builder: WorldBatchBuilder,
        cx: Float, cy: Float, cz: Float,
        rightX: Float, rightZ: Float,
        nx: Float, nz: Float,
        halfW: Float, halfH: Float,
        slotIndex: Int
    ) {
        val idx = ((slotIndex % 8) + 8) % 8
        val au0 = (idx % 2) * 0.5f + 0.004f
        val av0 = (idx / 2) * 0.25f + 0.004f
        val au1 = au0 + 0.492f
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

package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class AlphaMode {
    OPAQUE,
    MASK,
    BLEND
}

data class Aabb(
    val minX: Float,
    val minY: Float,
    val minZ: Float,
    val maxX: Float,
    val maxY: Float,
    val maxZ: Float
) {
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
    val centerZ: Float get() = (minZ + maxZ) * 0.5f
    val sizeX: Float get() = maxX - minX
    val sizeY: Float get() = maxY - minY
    val sizeZ: Float get() = maxZ - minZ
    val isValid: Boolean get() = minX <= maxX && minY <= maxY && minZ <= maxZ

    companion object {
        fun empty() = Aabb(
            Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        )

        fun fromVertices(vertices: FloatArray, stride: Int = 8): Aabb {
            if (vertices.isEmpty()) return empty()
            var mnX = Float.POSITIVE_INFINITY
            var mnY = Float.POSITIVE_INFINITY
            var mnZ = Float.POSITIVE_INFINITY
            var mxX = Float.NEGATIVE_INFINITY
            var mxY = Float.NEGATIVE_INFINITY
            var mxZ = Float.NEGATIVE_INFINITY
            var i = 0
            while (i + 2 < vertices.size) {
                val x = vertices[i]
                val y = vertices[i + 1]
                val z = vertices[i + 2]
                if (x < mnX) mnX = x; if (x > mxX) mxX = x
                if (y < mnY) mnY = y; if (y > mxY) mxY = y
                if (z < mnZ) mnZ = z; if (z > mxZ) mxZ = z
                i += stride
            }
            return Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ)
        }
    }
}

class EmbeddedImageData(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray
)

class MaterialDef(
    val name: String,
    val baseColor: FloatArray,
    val metallic: Float,
    val roughness: Float,
    val emissive: FloatArray,
    val alphaMode: AlphaMode,
    val alphaCutoff: Float,
    val doubleSided: Boolean,
    val baseColorImageIndex: Int,
    val unlit: Boolean = false
)

/**
 * Упаковка вершины: pos(3) + normal(3) + uv(2) = 8 float (32 байта).
 */
class PrimitiveData(
    val vertices: FloatArray,
    val indices: IntArray,
    val materialIndex: Int,
    val aabb: Aabb
) {
    val vertexCount: Int get() = vertices.size / 8
    val indexCount: Int get() = indices.size
}

class ModelNodeData(
    val index: Int,
    val name: String,
    val parentIndex: Int,
    val childIndices: IntArray,
    val translation: FloatArray,
    val rotation: FloatArray, // quaternion [x, y, z, w]
    val scale: FloatArray,
    val primitives: List<PrimitiveData>
)

class ModelAsset(
    val name: String,
    val nodes: List<ModelNodeData>,
    val rootNodeIndices: IntArray,
    val materials: List<MaterialDef>,
    val images: List<EmbeddedImageData>
)

interface ModelLoader {
    fun canLoad(path: String): Boolean
    fun load(assets: AssetManager, path: String): ModelAsset
}

object ModelLoaderRegistry {
    private val loaders = mutableListOf<ModelLoader>(GlbLoader())

    fun register(loader: ModelLoader) {
        loaders.add(loader)
    }

    fun load(assets: AssetManager, path: String): ModelAsset {
        val loader = loaders.firstOrNull { it.canLoad(path) }
            ?: throw IllegalArgumentException("No ModelLoader registered for: $path")
        return loader.load(assets, path)
    }
}

object MeshGeometryUtils {
    private fun rotateByQuat(vx: Float, vy: Float, vz: Float, q: FloatArray, out: FloatArray) {
        val qx = q[0]; val qy = q[1]; val qz = q[2]; val qw = q[3]
        // t = 2 * cross(q.xyz, v)
        val tx = 2f * (qy * vz - qz * vy)
        val ty = 2f * (qz * vx - qx * vz)
        val tz = 2f * (qx * vy - qy * vx)
        // v' = v + qw * t + cross(q.xyz, t)
        out[0] = vx + qw * tx + (qy * tz - qz * ty)
        out[1] = vy + qw * ty + (qz * tx - qx * tz)
        out[2] = vz + qw * tz + (qx * ty - qy * tx)
    }

    /**
     * Запекает поворот R, масштаб S и сдвиг (shiftX, shiftY, shiftZ) в вершины примитива.
     * Корректно обрабатывает отрицательный масштаб:
     * - преобразует нормали через обратный масштаб (n / S) и поворот R
     * - инвертирует порядок обхода треугольников (i0, i2, i1) при det(S) < 0
     */
    fun bakeRotationScaleAndShift(
        src: PrimitiveData,
        rotationQuat: FloatArray,
        scale: FloatArray,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
        shiftZ: Float = 0f
    ): PrimitiveData {
        val sx = scale[0]; val sy = scale[1]; val sz = scale[2]
        val invSx = if (sx != 0f) 1f / sx else 1f
        val invSy = if (sy != 0f) 1f / sy else 1f
        val invSz = if (sz != 0f) 1f / sz else 1f
        val flipWinding = (sx * sy * sz) < 0f

        val dstVerts = FloatArray(src.vertices.size)
        val tmp = FloatArray(3)

        var mnX = Float.POSITIVE_INFINITY
        var mnY = Float.POSITIVE_INFINITY
        var mnZ = Float.POSITIVE_INFINITY
        var mxX = Float.NEGATIVE_INFINITY
        var mxY = Float.NEGATIVE_INFINITY
        var mxZ = Float.NEGATIVE_INFINITY

        var i = 0
        while (i < src.vertices.size) {
            // Позиция: R * (S * v) + shift
            rotateByQuat(
                src.vertices[i] * sx,
                src.vertices[i + 1] * sy,
                src.vertices[i + 2] * sz,
                rotationQuat,
                tmp
            )
            val px = tmp[0] + shiftX
            val py = tmp[1] + shiftY
            val pz = tmp[2] + shiftZ
            dstVerts[i] = px
            dstVerts[i + 1] = py
            dstVerts[i + 2] = pz
            if (px < mnX) mnX = px; if (px > mxX) mxX = px
            if (py < mnY) mnY = py; if (py > mxY) mxY = py
            if (pz < mnZ) mnZ = pz; if (pz > mxZ) mxZ = pz

            // Нормаль: normalize(R * (n / S))
            rotateByQuat(
                src.vertices[i + 3] * invSx,
                src.vertices[i + 4] * invSy,
                src.vertices[i + 5] * invSz,
                rotationQuat,
                tmp
            )
            val nl = sqrt(tmp[0] * tmp[0] + tmp[1] * tmp[1] + tmp[2] * tmp[2])
            if (nl > 1e-6f) {
                dstVerts[i + 3] = tmp[0] / nl
                dstVerts[i + 4] = tmp[1] / nl
                dstVerts[i + 5] = tmp[2] / nl
            } else {
                dstVerts[i + 3] = 0f
                dstVerts[i + 4] = 1f
                dstVerts[i + 5] = 0f
            }

            // UV
            dstVerts[i + 6] = src.vertices[i + 6]
            dstVerts[i + 7] = src.vertices[i + 7]
            i += 8
        }

        val dstIndices = src.indices.copyOf()
        if (flipWinding) {
            var t = 0
            while (t + 2 < dstIndices.size) {
                val b = dstIndices[t + 1]
                dstIndices[t + 1] = dstIndices[t + 2]
                dstIndices[t + 2] = b
                t += 3
            }
        }

        val aabb = if (dstVerts.isNotEmpty()) Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ) else Aabb.empty()
        return PrimitiveData(dstVerts, dstIndices, src.materialIndex, aabb)
    }

    /**
     * Разделяет треугольники примитива по координате Z центра треугольника:
     * first = треугольники с centerZ > splitZ (передние), second = centerZ <= splitZ (задние).
     */
    fun splitPrimitiveByZ(src: PrimitiveData, splitZ: Float = 0f): Pair<PrimitiveData?, PrimitiveData?> {
        val frontIdx = ArrayList<Int>(src.indices.size / 2)
        val rearIdx = ArrayList<Int>(src.indices.size / 2)

        var t = 0
        while (t + 2 < src.indices.size) {
            val i0 = src.indices[t]
            val i1 = src.indices[t + 1]
            val i2 = src.indices[t + 2]
            val cz = (src.vertices[i0 * 8 + 2] + src.vertices[i1 * 8 + 2] + src.vertices[i2 * 8 + 2]) / 3f
            if (cz > splitZ) {
                frontIdx.add(i0); frontIdx.add(i1); frontIdx.add(i2)
            } else {
                rearIdx.add(i0); rearIdx.add(i1); rearIdx.add(i2)
            }
            t += 3
        }

        return Pair(
            compactSubset(src, frontIdx),
            compactSubset(src, rearIdx)
        )
    }

    /**
     * Разделяет треугольники примитива по произвольному предикату центра треугольника (cx, cy, cz):
     * first = треугольники, где predicate == true; second = остальные.
     */
    fun splitPrimitiveByPredicate(
        src: PrimitiveData,
        predicate: (cx: Float, cy: Float, cz: Float) -> Boolean
    ): Pair<PrimitiveData?, PrimitiveData?> {
        val trueIdx = ArrayList<Int>(src.indices.size / 2)
        val falseIdx = ArrayList<Int>(src.indices.size / 2)

        var t = 0
        while (t + 2 < src.indices.size) {
            val i0 = src.indices[t]
            val i1 = src.indices[t + 1]
            val i2 = src.indices[t + 2]
            val cx = (src.vertices[i0 * 8] + src.vertices[i1 * 8] + src.vertices[i2 * 8]) / 3f
            val cy = (src.vertices[i0 * 8 + 1] + src.vertices[i1 * 8 + 1] + src.vertices[i2 * 8 + 1]) / 3f
            val cz = (src.vertices[i0 * 8 + 2] + src.vertices[i1 * 8 + 2] + src.vertices[i2 * 8 + 2]) / 3f
            if (predicate(cx, cy, cz)) {
                trueIdx.add(i0); trueIdx.add(i1); trueIdx.add(i2)
            } else {
                falseIdx.add(i0); falseIdx.add(i1); falseIdx.add(i2)
            }
            t += 3
        }

        return Pair(
            compactSubset(src, trueIdx),
            compactSubset(src, falseIdx)
        )
    }

    /**
     * Запекает сдвиг по Y (groundShiftY), затем поворот вокруг оси Z (rotZDeg) и перенос начала координат
     * в (originX, originY, originZ). Используется для выпрямления запечённого развала колёс перед вращением
     * вокруг локальной оси X без малейшего биения.
     */
    fun bakeGroundRotZAndRecenter(
        src: PrimitiveData,
        groundShiftY: Float,
        rotZDeg: Float,
        originX: Float,
        originY: Float,
        originZ: Float
    ): PrimitiveData {
        val rad = Math.toRadians(rotZDeg.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()

        val dstVerts = FloatArray(src.vertices.size)
        var mnX = Float.POSITIVE_INFINITY
        var mnY = Float.POSITIVE_INFINITY
        var mnZ = Float.POSITIVE_INFINITY
        var mxX = Float.NEGATIVE_INFINITY
        var mxY = Float.NEGATIVE_INFINITY
        var mxZ = Float.NEGATIVE_INFINITY

        var i = 0
        while (i < src.vertices.size) {
            val x = src.vertices[i]
            val y = src.vertices[i + 1] + groundShiftY
            val z = src.vertices[i + 2]

            val rx = x * c - y * s - originX
            val ry = x * s + y * c - originY
            val rz = z - originZ

            dstVerts[i] = rx
            dstVerts[i + 1] = ry
            dstVerts[i + 2] = rz
            if (rx < mnX) mnX = rx; if (rx > mxX) mxX = rx
            if (ry < mnY) mnY = ry; if (ry > mxY) mxY = ry
            if (rz < mnZ) mnZ = rz; if (rz > mxZ) mxZ = rz

            val nx = src.vertices[i + 3]
            val ny = src.vertices[i + 4]
            val nz = src.vertices[i + 5]
            val rnx = nx * c - ny * s
            val rny = nx * s + ny * c
            val nl = sqrt(rnx * rnx + rny * rny + nz * nz)
            if (nl > 1e-6f) {
                dstVerts[i + 3] = rnx / nl
                dstVerts[i + 4] = rny / nl
                dstVerts[i + 5] = nz / nl
            } else {
                dstVerts[i + 3] = 0f
                dstVerts[i + 4] = 1f
                dstVerts[i + 5] = 0f
            }

            dstVerts[i + 6] = src.vertices[i + 6]
            dstVerts[i + 7] = src.vertices[i + 7]
            i += 8
        }

        val aabb = if (dstVerts.isNotEmpty()) Aabb(mnX, mnY, mnZ, mxX, mxY, mxZ) else Aabb.empty()
        return PrimitiveData(dstVerts, src.indices.copyOf(), src.materialIndex, aabb)
    }

    private fun compactSubset(src: PrimitiveData, selectedIndices: List<Int>): PrimitiveData? {
        if (selectedIndices.isEmpty()) return null
        val remap = IntArray(src.vertexCount) { -1 }
        val newIndices = IntArray(selectedIndices.size)
        var uniqueCount = 0
        for (k in selectedIndices.indices) {
            val oldIdx = selectedIndices[k]
            var mapped = remap[oldIdx]
            if (mapped == -1) {
                mapped = uniqueCount++
                remap[oldIdx] = mapped
            }
            newIndices[k] = mapped
        }
        val newVerts = FloatArray(uniqueCount * 8)
        for (oldIdx in remap.indices) {
            val mapped = remap[oldIdx]
            if (mapped != -1) {
                System.arraycopy(src.vertices, oldIdx * 8, newVerts, mapped * 8, 8)
            }
        }
        return PrimitiveData(newVerts, newIndices, src.materialIndex, Aabb.fromVertices(newVerts, 8))
    }
}

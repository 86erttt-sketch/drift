package com.example.shutoku

import kotlin.math.sqrt

enum class QualityLevel(
    val label: String,
    val bloomEnabled: Boolean,
    val wetReflections: Boolean,
    val driftParticles: Boolean,
    val skidMarks: Boolean,
    val speedFx: Boolean,
    val maxParticles: Int
) {
    HIGH("FX:HI", true, true, true, true, true, 220),
    MEDIUM("FX:MD", false, true, true, true, true, 140),
    LOW("FX:LO", false, false, true, false, false, 64)
}

object GraphicsSettings {
    @Volatile
    var quality: QualityLevel = QualityLevel.HIGH

    fun cycleQuality(): QualityLevel {
        val next = when (quality) {
            QualityLevel.HIGH -> QualityLevel.MEDIUM
            QualityLevel.MEDIUM -> QualityLevel.LOW
            QualityLevel.LOW -> QualityLevel.HIGH
        }
        quality = next
        return next
    }
}

/**
 * 6-плоскостной Frustum Culler (метод Грибба-Хартманна) без аллокаций на кадре.
 * Позволяет отсекать невидимые сектора города и дороги до отправки draw calls в GPU.
 */
class FrustumCuller {
    private val planes = FloatArray(24)

    fun extractFromVP(vp: FloatArray) {
        setPlane(0, vp[3] + vp[0], vp[7] + vp[4], vp[11] + vp[8], vp[15] + vp[12])
        setPlane(1, vp[3] - vp[0], vp[7] - vp[4], vp[11] - vp[8], vp[15] - vp[12])
        setPlane(2, vp[3] + vp[1], vp[7] + vp[5], vp[11] + vp[9], vp[15] + vp[13])
        setPlane(3, vp[3] - vp[1], vp[7] - vp[5], vp[11] - vp[9], vp[15] - vp[13])
        setPlane(4, vp[3] + vp[2], vp[7] + vp[6], vp[11] + vp[10], vp[15] + vp[14])
        setPlane(5, vp[3] - vp[2], vp[7] - vp[6], vp[11] - vp[10], vp[15] - vp[14])
    }

    private fun setPlane(idx: Int, a: Float, b: Float, c: Float, d: Float) {
        val len = sqrt(a * a + b * b + c * c)
        val inv = if (len > 1e-6f) 1f / len else 1f
        val off = idx * 4
        planes[off] = a * inv
        planes[off + 1] = b * inv
        planes[off + 2] = c * inv
        planes[off + 3] = d * inv
    }

    fun isAabbVisible(aabb: Aabb): Boolean {
        if (!aabb.isValid) return true
        for (i in 0 until 6) {
            val off = i * 4
            val a = planes[off]
            val b = planes[off + 1]
            val c = planes[off + 2]
            val d = planes[off + 3]
            val px = if (a >= 0f) aabb.maxX else aabb.minX
            val py = if (b >= 0f) aabb.maxY else aabb.minY
            val pz = if (c >= 0f) aabb.maxZ else aabb.minZ
            if (a * px + b * py + c * pz + d < 0f) {
                return false
            }
        }
        return true
    }
}

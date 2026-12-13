package com.example.shutoku

import kotlin.math.sqrt

enum class QualityLevel(
    val label: String,
    val tierIndex: Int,
    val texResolutionTier: Int,
    val bloomEnabled: Boolean,
    val bloomHalfRes: Boolean,
    val bloomPasses: Int,
    val bloomStrength: Float,
    val wetReflections: Boolean,
    val activeLamps: Int,
    val activeNeons: Int,
    val drawDetailProps: Boolean,
    val driftParticles: Boolean,
    val skidMarks: Boolean,
    val speedFx: Boolean,
    val maxParticles: Int,
    val maxSkids: Int
) {
    LOW(
        label = "LOW",
        tierIndex = 0,
        texResolutionTier = 0,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        wetReflections = false,
        activeLamps = 4,
        activeNeons = 0,
        drawDetailProps = false,
        driftParticles = true,
        skidMarks = false,
        speedFx = false,
        maxParticles = 64,
        maxSkids = 0
    ),
    MEDIUM(
        label = "MED",
        tierIndex = 1,
        texResolutionTier = 0,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        wetReflections = true,
        activeLamps = 4,
        activeNeons = 2,
        drawDetailProps = true,
        driftParticles = true,
        skidMarks = true,
        speedFx = false,
        maxParticles = 140,
        maxSkids = 500
    ),
    HIGH(
        label = "HIGH",
        tierIndex = 2,
        texResolutionTier = 1,
        bloomEnabled = true,
        bloomHalfRes = false,
        bloomPasses = 2,
        bloomStrength = 0.36f,
        wetReflections = true,
        activeLamps = 6,
        activeNeons = 2,
        drawDetailProps = true,
        driftParticles = true,
        skidMarks = true,
        speedFx = true,
        maxParticles = 220,
        maxSkids = 750
    ),
    ULTRA(
        label = "ULTRA",
        tierIndex = 3,
        texResolutionTier = 2,
        bloomEnabled = true,
        bloomHalfRes = true,
        bloomPasses = 3,
        bloomStrength = 0.44f,
        wetReflections = true,
        activeLamps = 8,
        activeNeons = 4,
        drawDetailProps = true,
        driftParticles = true,
        skidMarks = true,
        speedFx = true,
        maxParticles = 320,
        maxSkids = 1000
    )
}

object GraphicsSettings {
    @Volatile
    var quality: QualityLevel = QualityLevel.HIGH

    fun cycleQuality(): QualityLevel {
        val next = when (quality) {
            QualityLevel.LOW -> QualityLevel.MEDIUM
            QualityLevel.MEDIUM -> QualityLevel.HIGH
            QualityLevel.HIGH -> QualityLevel.ULTRA
            QualityLevel.ULTRA -> QualityLevel.LOW
        }
        quality = next
        return next
    }
}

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

package com.example.shutoku

import kotlin.math.sqrt

enum class QualityLevel(
    val label: String,
    val tierIndex: Int,
    val texResolutionTier: Int,     // 0 = 512px, 1 = 1024px, 2 = 2048px road + 1024px normal/wet/props
    val shadowTexSize: Int,         // контактная тень под шинами: 128 / 256 / 256 / 512
    val shadowMapSize: Int,         // реальная 3D depth shadow map: 0 (LOW) / 512 / 1024 / 2048
    val shadowExtent: Float,        // радиус зоны теней вокруг авто (меньше = плотнее тексели!)
    val shadowPcfMode: Int,         // 0 = off, 1 = 4-tap, 2 = 9-tap 3x3 PCF, 3 = 16-tap Vogel-disk PCF
    val maxLodTier: Int,            // 0 = core 3D, 1 = standard detail, 2 = ULTRA 3D facade/roof/roadside details
    val bloomEnabled: Boolean,
    val bloomHalfRes: Boolean,      // false = 1/4 res (HIGH), true = 1/2 res (ULTRA)
    val bloomPasses: Int,
    val bloomStrength: Float,
    val bloomThreshold: Float,      // строгий порог HDR bloom (загораются только лампы, фары, стопы и вывески)
    val exposure: Float,            // экспозиция ночного кадра
    val contrast: Float,            // глубина ночного контраста (сохраняет глубокий чёрный и детали в свете)
    val sharpenStrength: Float,     // локальная резкость CAS-lite (0 / 0 / 0.14 / 0.24)
    val wetReflections: Boolean,
    val microSurfaceDetail: Boolean,
    val activeLamps: Int,           // 4 / 4 / 6 / 8
    val activeNeons: Int,           // 0 / 2 / 2 / 4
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
        shadowTexSize = 128,
        shadowMapSize = 0,
        shadowExtent = 34f,
        shadowPcfMode = 0,
        maxLodTier = 0,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        bloomThreshold = 1.80f,
        exposure = 0.96f,
        contrast = 1.04f,
        sharpenStrength = 0f,
        wetReflections = false,
        microSurfaceDetail = false,
        activeLamps = 4,
        activeNeons = 0,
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
        shadowTexSize = 256,
        shadowMapSize = 512,
        shadowExtent = 32f,
        shadowPcfMode = 1,
        maxLodTier = 1,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        bloomThreshold = 1.75f,
        exposure = 0.98f,
        contrast = 1.06f,
        sharpenStrength = 0f,
        wetReflections = true,
        microSurfaceDetail = false,
        activeLamps = 4,
        activeNeons = 2,
        driftParticles = true,
        skidMarks = true,
        speedFx = false,
        maxParticles = 150,
        maxSkids = 500
    ),
    HIGH(
        label = "HIGH",
        tierIndex = 2,
        texResolutionTier = 1,
        shadowTexSize = 256,
        shadowMapSize = 1024,
        shadowExtent = 28f,
        shadowPcfMode = 2,
        maxLodTier = 1,
        bloomEnabled = true,
        bloomHalfRes = false,
        bloomPasses = 2,
        bloomStrength = 0.16f,
        bloomThreshold = 1.65f,
        exposure = 0.98f,
        contrast = 1.07f,
        sharpenStrength = 0.14f,
        wetReflections = true,
        microSurfaceDetail = true,
        activeLamps = 6,
        activeNeons = 2,
        driftParticles = true,
        skidMarks = true,
        speedFx = true,
        maxParticles = 240,
        maxSkids = 800
    ),
    ULTRA(
        label = "ULTRA",
        tierIndex = 3,
        texResolutionTier = 2,
        shadowTexSize = 512,
        shadowMapSize = 2048,
        shadowExtent = 24f,
        shadowPcfMode = 3,
        maxLodTier = 2,
        bloomEnabled = true,
        bloomHalfRes = true,
        bloomPasses = 3,
        bloomStrength = 0.21f,
        bloomThreshold = 1.50f,
        exposure = 1.02f,
        contrast = 1.11f,
        sharpenStrength = 0.24f,
        wetReflections = true,
        microSurfaceDetail = true,
        activeLamps = 8,
        activeNeons = 4,
        driftParticles = true,
        skidMarks = true,
        speedFx = true,
        maxParticles = 360,
        maxSkids = 1200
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

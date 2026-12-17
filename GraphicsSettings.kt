package com.example.shutoku

import kotlin.math.sqrt

enum class QualityLevel(
    val label: String,
    val tierIndex: Int,             // 0 = LOW, 1 = MED, 2 = HIGH, 3 = ULTRA (все 4 ветки активны в шейдерах!)
    val texResolutionTier: Int,     // 0 = LOW (512 road / 256 aux+facade), 1 = MED (1024/512), 2 = HIGH (1024/512 + 1024 signs), 3 = ULTRA (2048/1024)
    val shadowTexSize: Int,         // контактная тень под шинами: 128 / 256 / 384 / 512
    val shadowMapSize: Int,         // реальная 3D depth shadow map: 0 (LOW) / 512 / 1024 / 2048
    val shadowExtent: Float,        // радиус зоны теней вокруг авто (0 на LOW, 32 / 28 / 24м)
    val shadowPcfMode: Int,         // 0 = off, 1 = 1-tap HW 2x2 PCF, 2 = 4-tap HW PCF, 3 = 9-tap Vogel HW PCF
    val maxLodTier: Int,            // 0 = core 3D, 1 = standard details, 2 = 3D facade/roof details
    val detailDrawDist: Float,      // дистанция отрисовки верхнего активного LOD (0 / 135 / 110 / 340м)
    val postProcessEnabled: Boolean,// единый HDR-конвейер цветокоррекции (отдельно от Bloom!)
    val bloomEnabled: Boolean,      // многоступенчатый анти-фликер Bloom (только HIGH и ULTRA)
    val bloomHalfRes: Boolean,      // false = старт с 1/4 экрана (HIGH), true = старт с 1/2 экрана (ULTRA)
    val bloomPasses: Int,           // глубина пирамиды Bloom: 0 (LOW/MED), 3 (HIGH), 4 (ULTRA)
    val bloomStrength: Float,       // аккуратная интенсивность ореолов источников света
    val bloomThreshold: Float,      // калиброванный порог по реальной яркости фар/стопов/неона
    val exposure: Float,            // единая ночная экспозиция (работает на ВСЕХ 4 пресетах!)
    val contrast: Float,            // единый ночной контраст (работает на ВСЕХ 4 пресетах!)
    val vignetteStrength: Float,    // деликатное виньетирование постобработки
    val sharpenStrength: Float,     // локальная резкость CAS-lite (плавно гаснет при speedFx)
    val wetReflections: Boolean,    // отражения и лужи на мокром асфальте (ступенчато по tierIndex)
    val microSurfaceDetail: Boolean,// микрорельеф нормалей асфальта и архитектуры (ступенчато по tierIndex)
    val activeLamps: Int,           // 3 / 4 / 6 / 8 ближайших фонарей
    val activeNeons: Int,           // 0 / 2 / 4 / 6 ближайших вывесок (в мире И на кузове авто!)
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
        shadowExtent = 0f,
        shadowPcfMode = 0,
        maxLodTier = 0,
        detailDrawDist = 0f,
        postProcessEnabled = false,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        bloomThreshold = 0f,
        exposure = 0.96f,
        contrast = 1.05f,
        vignetteStrength = 0f,
        sharpenStrength = 0f,
        wetReflections = false,
        microSurfaceDetail = false,
        activeLamps = 3,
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
        texResolutionTier = 1,
        shadowTexSize = 256,
        shadowMapSize = 512,
        shadowExtent = 32f,
        shadowPcfMode = 1,
        maxLodTier = 1,
        detailDrawDist = 135f,
        postProcessEnabled = true,
        bloomEnabled = false,
        bloomHalfRes = false,
        bloomPasses = 0,
        bloomStrength = 0f,
        bloomThreshold = 0f,
        exposure = 0.96f,
        contrast = 1.05f,
        vignetteStrength = 0.14f,
        sharpenStrength = 0f,
        wetReflections = true,
        microSurfaceDetail = true,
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
        texResolutionTier = 2,
        shadowTexSize = 384,
        shadowMapSize = 1024,
        shadowExtent = 28f,
        shadowPcfMode = 2,
        maxLodTier = 2,
        detailDrawDist = 110f,
        postProcessEnabled = true,
        bloomEnabled = true,
        bloomHalfRes = false,
        bloomPasses = 3,
        bloomStrength = 0.17f,
        bloomThreshold = 1.32f,
        exposure = 0.96f,
        contrast = 1.06f,
        vignetteStrength = 0.17f,
        sharpenStrength = 0.14f,
        wetReflections = true,
        microSurfaceDetail = true,
        activeLamps = 6,
        activeNeons = 4,
        driftParticles = true,
        skidMarks = true,
        speedFx = true,
        maxParticles = 240,
        maxSkids = 800
    ),
    ULTRA(
        label = "ULTRA",
        tierIndex = 3,
        texResolutionTier = 3,
        shadowTexSize = 512,
        shadowMapSize = 2048,
        shadowExtent = 24f,
        shadowPcfMode = 3,
        maxLodTier = 2,
        detailDrawDist = 340f,
        postProcessEnabled = true,
        bloomEnabled = true,
        bloomHalfRes = false,
        bloomPasses = 4,
        bloomStrength = 0.21f,
        bloomThreshold = 1.26f,
        exposure = 0.97f,
        contrast = 1.07f,
        vignetteStrength = 0.19f,
        sharpenStrength = 0.22f,
        wetReflections = true,
        microSurfaceDetail = true,
        activeLamps = 8,
        activeNeons = 6,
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

    fun isSphereVisible(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        for (i in 0 until 6) {
            val off = i * 4
            val dist = planes[off] * cx + planes[off + 1] * cy + planes[off + 2] * cz + planes[off + 3]
            if (dist < -radius) return false
        }
        return true
    }
}

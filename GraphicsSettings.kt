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
    val bloomHalfRes: Boolean,      // false = старт с 1/4 экрана (HIGH/ULTRA), true = старт с 1/2 экрана (резерв)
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
        exposure = 0.98f,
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
        exposure = 0.98f,
        contrast = 1.05f,
        vignetteStrength = 0.095f,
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
        bloomStrength = 0.138f,
        bloomThreshold = 1.38f,
        exposure = 0.98f,
        contrast = 1.05f,
        vignetteStrength = 0.115f,
        sharpenStrength = 0.20f,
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
        bloomStrength = 0.155f,
        bloomThreshold = 1.34f,
        exposure = 0.98f,
        contrast = 1.05f,
        vignetteStrength = 0.125f,
        sharpenStrength = 0.23f,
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

// Один источник GLSL для HDR-композитинга и прямого вывода в LDR.
// Строки встраиваются при создании программ, без генерации кода в кадре.
internal object NightShader {
    const val BEAM = """
// Проекция в ортонормированном базисе кузова. +X машины смотрит влево.
// Одна и та же граница пучка на асфальте, ограждении, пропсах и деревьях.
float lowBeam(vec3 point, vec3 normal, vec3 origin, bool pavement, bool foliage) {
    vec3 d = point - origin;
    float depth = dot(d, uHeadDir);
    float d2 = dot(d, d);
    if (depth <= 0.22 || d2 >= 7056.0) return 0.0;
    vec2 slope = vec2(dot(d, uHeadLeft), dot(d, cross(uHeadDir, uHeadLeft))) / depth;
    float lateral = abs(slope.x);
    float cutoff = -0.014 + 0.029 * smoothstep(0.015, 0.16, slope.x);
    float elevation = slope.y - cutoff;
    if (lateral >= 0.82 || elevation >= 0.034) return 0.0;
    float top = 1.0 - smoothstep(-0.028, 0.034, elevation);
    float low = smoothstep(-0.93, -0.18, elevation);
    float meters = sqrt(d2);
    float core = 1.0 - smoothstep(0.045, 0.34, lateral);
    float spill = 1.0 - smoothstep(0.15, 0.82, lateral);
    float hotspot = smoothstep(-0.24, -0.025, elevation);
    float pattern = core * (0.72 + hotspot * 0.81) + spill * 0.48;
    float range = (1.0 - smoothstep(28.0, 84.0, meters)) / (1.12 + meters * 0.040 + d2 * 0.0011);
    float incidence = dot(normal, -d) / meters;
    float response = foliage ? 0.38 + 0.62 * abs(incidence) : max(incidence, 0.0);
    if (pavement) response = 0.31 + 0.69 * sqrt(response);
    return pattern * top * low * range * response;
}
"""

    const val DISPLAY = """
// Мягкое плечо ACES для ярких источников. В верхнем диапазоне
// сохраняем часть исходного соотношения каналов у цветных огней.
vec3 nightDisplay(vec3 linearRgb, vec3 exposureRgb, float contrast) {
    vec3 x = clamp(linearRgb * exposureRgb, vec3(0.0), vec3(64.0));
    float peak = max(x.r, max(x.g, x.b));
    vec3 mapped = min((x * (2.51 * x + 0.032)) / (x * (2.43 * x + 0.59) + 0.14), vec3(1.0));
    float top = max(mapped.r, max(mapped.g, mapped.b));
    vec3 tint = x * (top / max(peak, 0.0001));
    mapped = mix(mapped, tint, 0.28 * smoothstep(0.65, 3.3, peak));
    return pow(mapped, vec3(contrast / 2.2));
}

float nightDither(vec2 pixel) {
    return (fract(52.982 * fract(dot(pixel, vec2(0.06711056, 0.00583715)))) - 0.5) / 255.0;
}
"""

    const val HORIZON = """
// Азимут в мировых координатах, без зависимости от поворота машины.
vec3 nightHorizon(vec3 ray, float touge) {
    vec2 az = ray.xz * inversesqrt(max(dot(ray.xz, ray.xz), 0.0001));
    if (touge > 0.5) {
        float sun = clamp(dot(az, vec2(-0.582, 0.813)), 0.0, 1.0);
        float gold = sun * sun;
        return vec3(0.049, 0.082, 0.117) + vec3(0.365, 0.147, 0.036) *
            (0.10 + 0.90 * gold * gold);
    }
    float port = max(dot(az, vec2(0.80, 0.60)), 0.0);
    float core = max(dot(az, vec2(-0.94, -0.34)), 0.0);
    return vec3(0.009, 0.012, 0.020)
        + vec3(0.027, 0.014, 0.005) * port * port * port
        + vec3(0.009, 0.015, 0.021) * core * core;
}
"""

    const val AIR = """
// Два высотных слоя: холодный воздух на склонах и влажная низина.
// Три оценки по лучу учитывают пересечение слоя при взгляде с моста.
float valleyLayer(float heightM) {
    return 1.0 - smoothstep(-6.0, 16.0, heightM);
}

vec3 nightAir(vec3 rgb, vec3 world, vec3 eye, vec3 ray, float meters,
              float touge, float tunnel, float seconds, int tier) {
    float path = max(meters - 16.0, 0.0);
    if (path <= 0.0) return rgb;
    vec3 horizon = nightHorizon(ray, touge);
    float density;
    vec3 haze;
    if (touge > 0.5) {
        float midY = (eye.y + world.y) * 0.5;
        float pool = valleyLayer(midY);
        if (tier >= 1) {
            pool = (valleyLayer(eye.y) + 4.0 * pool + valleyLayer(world.y)) / 6.0;
        }
        if (tier >= 2 && pool > 0.01) {
            float drift = dot(world.xz, vec2(0.023, -0.016)) + seconds * 0.078;
            pool *= 1.0 + 0.13 * sin(drift);
        }
        float slope = 1.0 - smoothstep(5.0, 53.0, midY);
        density = 0.0021 + 0.00225 * slope + 0.0058 * pool;
        float scatter = smoothstep(-0.22, 0.09, ray.y) * (0.62 + 0.38 * smoothstep(60.0, 480.0, meters));
        haze = mix(vec3(0.029, 0.055, 0.089), horizon, scatter);
    } else {
        float low = 1.0 - smoothstep(0.0, 105.0, (world.y + eye.y) * 0.5);
        density = 0.00145 + 0.00165 * low;
        haze = mix(vec3(0.005, 0.008, 0.015), horizon, low * (0.42 + 0.58 * smoothstep(40.0, 430.0, meters)));
    }
    // За порталом сохраняем дымку дальних планов, даже если камера ещё в тоннеле.
    float inside = tunnel * (1.0 - smoothstep(65.0, 195.0, meters));
    float amount = (1.0 - exp(-path * density)) * (1.0 - 0.78 * inside);
    return mix(rgb, haze, min(amount, 0.97));
}
"""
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

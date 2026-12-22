package com.example.shutoku

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.roundToInt

class WheelRig(
    val id: WheelId,
    val mountSpec: WheelMountSpec,
    val mountNode: SceneNode,
    val knuckleNode: SceneNode,
    val caliperNode: SceneNode,
    val spinNode: SceneNode,
    val rotorNode: SceneNode,
    val staticCamberDeg: Float
) {
    private val side = if (mountSpec.mountX > 0f) 1f else -1f
    private val support = FloatArray(25)
    var camberDeg = staticCamberDeg
        private set

    // При загрузке измеряем огибающую вращения шины вокруг X для каждого шага.
    // Высота опоры не зависит от текущей фазы вращения колеса.
    fun includeTire(vertices: FloatArray) {
        val radii = FloatArray(vertices.size / 8)
        for (i in radii.indices) {
            val y = vertices[i * 8 + 1]
            val z = vertices[i * 8 + 2]
            radii[i] = sqrt(y * y + z * z)
        }
        for (step in support.indices) {
            val rad = Math.toRadians((staticCamberDeg + side * step * 0.5f).toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            var depth = support[step]
            for (i in radii.indices) {
                depth = max(depth, radii[i] * c - vertices[i * 8] * s)
            }
            support[step] = depth
        }
    }

    fun tune(extraDeg: Float, offsetM: Float) {
        val step = (-2f * extraDeg).roundToInt().coerceIn(0, 24)
        // Rz поворачивает верх (+Y) в сторону -X при положительном угле.
        camberDeg = staticCamberDeg + side * step * 0.5f
        val lift = support[step] - support[0]
        mountNode.setPosition(mountSpec.mountX + side * offsetM, mountSpec.mountY + lift, mountSpec.mountZ)
    }
}

/**
 * Иерархическая 3D-сборка автомобилей Shutoku Drift (ровно 2 оригинальные модели):
 * 1. Nissan Skyline GT-R R34 V-Spec II (skyline_r34.glb) — сохранён полностью без изменений.
 * 2. Toyota Supra MK4 A80 (toyota_supra_mk4_a80.glb) — полная оригинальная модель (85 мешей, 34 материала,
 *    все текстуры в исходном разрешении, 4 группы колёс WHEEL_FL/FR/RL/RR, вращающиеся роторы DISK2,
 *    неподвижные суппорты CALIPER_*, 2JZ-GTE под полупрозрачным капотом, полный интерьер и оптика).
 */
class CarAssembly private constructor(
    val carId: CarId,
    val rootNode: SceneNode,
    val chassisGroup: SceneNode,
    val headlightsGroup: SceneNode,
    val taillightsGroup: SceneNode,
    val brakeLightsGroup: SceneNode,
    val reverseLightsGroup: SceneNode,
    val wheelRigs: Array<WheelRig>,
    val opaqueDrawList: List<DrawItem>,
    val transparentDrawList: List<DrawItem>,
    private val ownedTexIds: IntArray,
    rimMaterial: MaterialRuntime,
    caliperMaterial: MaterialRuntime,
    cabinMaterial: MaterialRuntime
) {
    val wheelMounts: List<WheelMountSpec> = wheelRigs.map { it.mountSpec }

    // Снимок только изменяемых полей. Карты нормалей и AO остаются заводскими.
    private class DetailSlot(private val mat: MaterialRuntime) {
        private val color = mat.baseColor.copyOf()
        private val tex = mat.textureId
        private val textured = mat.hasTexture
        private val mr = mat.hasMetallicRoughnessTex
        private val ccMap = mat.hasClearcoatRoughnessTex
        private val metal = mat.metallic
        private val rough = mat.roughness
        private val coat = mat.clearcoat
        private val coatRough = mat.clearcoatRoughness
        private val opacity = mat.opacity

        private fun restore() {
            System.arraycopy(color, 0, mat.baseColor, 0, 3)
            mat.textureId = tex
            mat.hasTexture = textured
            mat.hasMetallicRoughnessTex = mr
            mat.hasClearcoatRoughnessTex = ccMap
            mat.metallic = metal
            mat.roughness = rough
            mat.clearcoat = coat
            mat.clearcoatRoughness = coatRough
            mat.opacity = opacity
        }

        fun finish(index: Int, palette: Array<DetailFinish>, whiteTexId: Int) {
            if (index <= 0 || index >= palette.size) {
                restore()
                return
            }
            val preset = palette[index]
            mat.textureId = whiteTexId
            mat.hasTexture = false
            mat.hasMetallicRoughnessTex = false
            mat.hasClearcoatRoughnessTex = false
            mat.baseColor[0] = preset.red
            mat.baseColor[1] = preset.green
            mat.baseColor[2] = preset.blue
            mat.metallic = preset.metal
            mat.roughness = preset.rough
            mat.clearcoat = preset.coat
            mat.clearcoatRoughness = preset.coatRough
        }

        fun tint(percent: Int) {
            if (percent !in 0..100) {
                restore()
                return
            }
            val t = percent * 0.01f
            val light = (1f - t) * (1f - t)
            mat.opacity = 0.22f + 0.72f * t
            mat.baseColor[0] = 0.0007f + 0.043f * light
            mat.baseColor[1] = 0.0010f + 0.062f * light
            mat.baseColor[2] = 0.0016f + 0.090f * light
            // Сохраняем исходную зеркальную плёнку и шероховатость стекла.
        }
    }

    // В каждой модели все четыре колеса используют одну пару материалов.
    private val rimSlot = DetailSlot(rimMaterial)
    private val caliperSlot = DetailSlot(caliperMaterial)
    private val glassSlot = DetailSlot(cabinMaterial)
    private val rimFinishes = DetailPalette.rims
    private val caliperFinishes = DetailPalette.calipers

    fun applyDetails(rimColorIdx: Int, caliperColorIdx: Int, windowTintPct: Int, whiteTexId: Int) {
        rimSlot.finish(rimColorIdx, rimFinishes, whiteTexId)
        caliperSlot.finish(caliperColorIdx, caliperFinishes, whiteTexId)
        glassSlot.tint(windowTintPct)
    }

    private class PaintMaterialSlot(
        val mat: MaterialRuntime,
        val origTexId: Int,
        val origHasTex: Boolean,
        val origR: Float,
        val origG: Float,
        val origB: Float,
        val origMetallic: Float,
        val origRoughness: Float,
        val origHasMrTex: Boolean,
        val origClearcoat: Float,
        val origClearcoatRough: Float,
        val origNormalScale: Float
    )

    private val paintSlots: Array<PaintMaterialSlot> = run {
        val seen = LinkedHashSet<MaterialRuntime>()
        val list = ArrayList<PaintMaterialSlot>(4)
        fun collect(items: List<DrawItem>) {
            for (i in 0 until items.size) {
                val m = items[i].part.material
                if ((m.isCarPaint || m.materialClass == 1) && seen.add(m)) {
                    list.add(
                        PaintMaterialSlot(
                            mat = m,
                            origTexId = m.textureId,
                            origHasTex = m.hasTexture,
                            origR = m.baseColor[0],
                            origG = m.baseColor[1],
                            origB = m.baseColor[2],
                            origMetallic = m.metallic,
                            origRoughness = m.roughness,
                            origHasMrTex = m.hasMetallicRoughnessTex,
                            origClearcoat = m.clearcoat,
                            origClearcoatRough = m.clearcoatRoughness,
                            origNormalScale = m.normalScale
                        )
                    )
                }
            }
        }
        collect(opaqueDrawList)
        collect(transparentDrawList)
        list.toTypedArray()
    }

    /**
     * Мгновенно применяет заводскую окраску или пользовательский цвет и тип покрытия кузова (0 аллокаций).
     */
    fun applyPaint(
        isStock: Boolean,
        linR: Float,
        linG: Float,
        linB: Float,
        finish: PaintFinish,
        whiteTexId: Int
    ) {
        for (i in 0 until paintSlots.size) {
            val s = paintSlots[i]
            val m = s.mat
            if (isStock) {
                m.textureId = s.origTexId
                m.hasTexture = s.origHasTex
                m.baseColor[0] = s.origR
                m.baseColor[1] = s.origG
                m.baseColor[2] = s.origB
                m.metallic = s.origMetallic
                m.roughness = s.origRoughness
                m.hasMetallicRoughnessTex = s.origHasMrTex
                m.clearcoat = s.origClearcoat
                m.clearcoatRoughness = s.origClearcoatRough
                m.normalScale = s.origNormalScale
            } else {
                // Отключаем заводскую ливрею (напр. на Skyline R34), чтобы любой выбранный оттенок ложился чисто
                m.hasTexture = false
                m.textureId = whiteTexId
                m.baseColor[0] = linR
                m.baseColor[1] = linG
                m.baseColor[2] = linB

                when (finish) {
                    PaintFinish.METALLIC -> {
                        // Для очень светлых пастельных/белых оттенков мягко снижаем metallic, чтобы белый был жемчужным, а не хромом
                        val minC = min(linR, min(linG, linB))
                        val maxC = max(linR, max(linG, linB))
                        val chroma = maxC - minC
                        val whitePearlBlend = (((minC - 0.28f) / 0.48f).coerceIn(0f, 1f)) *
                            ((1f - chroma / 0.35f).coerceIn(0f, 1f))
                        m.metallic = 0.94f - whitePearlBlend * 0.50f
                        m.hasMetallicRoughnessTex = s.origHasMrTex
                        m.roughness = if (s.origHasMrTex) 1.0f else 0.247f
                        m.clearcoat = 1.0f
                        m.clearcoatRoughness = 0.036f
                        m.normalScale = s.origNormalScale
                    }
                    PaintFinish.GLOSS -> {
                        m.metallic = 0.14f
                        m.hasMetallicRoughnessTex = false
                        m.roughness = 0.16f
                        m.clearcoat = 1.0f
                        m.clearcoatRoughness = 0.024f
                        m.normalScale = 0.015f
                    }
                    PaintFinish.SATIN -> {
                        m.metallic = 0.50f
                        m.hasMetallicRoughnessTex = false
                        m.roughness = 0.34f
                        m.clearcoat = 0.38f
                        m.clearcoatRoughness = 0.22f
                        m.normalScale = 0.020f
                    }
                    PaintFinish.MATTE -> {
                        m.metallic = 0.08f
                        m.hasMetallicRoughnessTex = false
                        m.roughness = 0.68f
                        m.clearcoat = 0.0f
                        m.clearcoatRoughness = 0.55f
                        m.normalScale = 0.010f
                    }
                }
            }
        }
    }

    /**
     * Оптимизированный список мешей для карты теней: исключает скрытые внутри кузова детали салона,
     * двигателя и плоские наклейки/эмблемы (на Supra это -80 тыс. скрытых треугольников в shadow pass без изменения тени!).
     */
    val shadowCasterList: List<DrawItem> = opaqueDrawList.filter { item ->
        val nLower = item.node.name.lowercase()
        val mLower = item.part.material.name.lowercase()
        val isHiddenInternal =
            mLower == "inerior" ||
                mLower.startsWith("interior") ||
                mLower == "engine" ||
                mLower.startsWith("enginea") ||
                mLower == "badges" ||
                mLower == "badged" ||
                mLower == "rimb" ||
                mLower.contains("calliperscalliperba") ||
                nLower.contains("interior") ||
                nLower.contains("shifter") ||
                nLower.contains("steer") ||
                nLower.contains("seat") ||
                nLower.contains("plate_lamp")
        !isHiddenInternal
    }.ifEmpty { opaqueDrawList }

    fun applyStance(
        rideHeightM: Float, frontCamberExtraDeg: Float, rearCamberExtraDeg: Float,
        frontOffsetM: Float, rearOffsetM: Float
    ) {
        // Сдвигаем все неколёсные группы в локальной системе кузова.
        // Корень остаётся в физической позе даже при pitch/roll на перевале.
        chassisGroup.setPosition(0f, rideHeightM, 0f)
        headlightsGroup.setPosition(0f, rideHeightM, 0f)
        taillightsGroup.setPosition(0f, rideHeightM, 0f)
        brakeLightsGroup.setPosition(0f, rideHeightM, 0f)
        reverseLightsGroup.setPosition(0f, rideHeightM, 0f)
        for (rig in wheelRigs) {
            if (rig.id == WheelId.FL || rig.id == WheelId.FR) {
                rig.tune(frontCamberExtraDeg, frontOffsetM)
            } else {
                rig.tune(rearCamberExtraDeg, rearOffsetM)
            }
        }
    }

    fun syncFromPhysics(
        vehicle: VehiclePhysics,
        braking: Boolean,
        reversing: Boolean = false,
        headlightsOn: Boolean = true,
        dt: Float = 0.016f
    ) {
        rootNode.setPosition(vehicle.x, vehicle.y, vehicle.z)
        rootNode.setRotationDeg(
            Math.toDegrees(vehicle.pitch.toDouble()).toFloat(),
            Math.toDegrees(vehicle.yaw.toDouble()).toFloat(),
            Math.toDegrees(vehicle.roll.toDouble()).toFloat()
        )

        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val ws = vehicle.wheels[i]
            val steerDeg = Math.toDegrees(ws.steerAngle.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(ws.spinAngle.toDouble()).toFloat()

            rig.knuckleNode.setPosition(0f, ws.suspensionOffsetY, 0f)
            rig.knuckleNode.setRotationDeg(0f, steerDeg, rig.camberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }

        applyLightEmissives(
            braking = braking,
            reversing = reversing,
            headlightsOn = headlightsOn,
            allowReverseChallenger = (reversing && vehicle.forwardSpeed < -0.25f)
        )
        rootNode.updateWorldMatrices(null, false)
    }

    /**
     * Синхронизирует 3D-иерархию автомобиля соперника из сетевого пакета (поза, руль, вращение колёс, оптика).
     */
    fun syncFromNetwork(
        x: Float, y: Float, z: Float,
        yawRad: Float, pitchRad: Float, rollRad: Float,
        steerRad: Float, wheelSpinRad: Float,
        braking: Boolean, reversing: Boolean, headlightsOn: Boolean = true
    ) {
        rootNode.setPosition(x, y, z)
        rootNode.setRotationDeg(
            Math.toDegrees(pitchRad.toDouble()).toFloat(),
            Math.toDegrees(yawRad.toDouble()).toFloat(),
            Math.toDegrees(rollRad.toDouble()).toFloat()
        )
        val steerDeg = Math.toDegrees(steerRad.toDouble()).toFloat()
        val spinDeg = Math.toDegrees(wheelSpinRad.toDouble()).toFloat()
        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val isFront = (rig.id == WheelId.FL || rig.id == WheelId.FR)
            rig.knuckleNode.setPosition(0f, 0f, 0f)
            rig.knuckleNode.setRotationDeg(0f, if (isFront) steerDeg else 0f, rig.camberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }
        applyLightEmissives(
            braking = braking,
            reversing = reversing,
            headlightsOn = headlightsOn,
            allowReverseChallenger = reversing
        )
        rootNode.updateWorldMatrices(null, false)
    }

    private fun applyLightEmissives(
        braking: Boolean,
        reversing: Boolean,
        headlightsOn: Boolean,
        allowReverseChallenger: Boolean
    ) {
        when (carId) {
            CarId.SKYLINE_R34 -> {
                val headLevel = if (headlightsOn) 2.55f else 0.0f
                setGroupEmissive(headlightsGroup, headLevel, 0.95f, 0.98f, 1.0f)

                val tailLevel = when {
                    braking -> 3.25f
                    headlightsOn -> 0.78f
                    else -> 0.0f
                }
                setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.036f, 0.015f)

                val revLevel = if (reversing) 1.95f else 0.0f
                setGroupEmissive(reverseLightsGroup, revLevel, 0.96f, 0.95f, 0.90f)
            }
            CarId.TOYOTA_SUPRA -> {
                val headLevel = if (headlightsOn) 2.40f else 0.0f
                setGroupEmissive(headlightsGroup, headLevel, 0.95f, 0.98f, 1.0f)

                val tailLevel = when {
                    braking -> 2.95f
                    headlightsOn -> 0.62f
                    else -> 0.0f
                }
                setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.036f, 0.015f)

                val brakeLevel = if (braking) 3.10f else 0.0f
                setGroupEmissive(brakeLightsGroup, brakeLevel, 1.0f, 0.032f, 0.014f)
            }
            CarId.DODGE_CHALLENGER -> {
                val headLevel = if (headlightsOn) 2.45f else 0.0f
                setGroupEmissive(headlightsGroup, headLevel, 0.95f, 0.98f, 1.0f)

                val tailLevel = when {
                    braking -> 1.85f
                    headlightsOn -> 1.15f
                    else -> 0.0f
                }
                setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.016f, 0.007f)

                val brakeLevel = when {
                    braking -> 2.35f
                    headlightsOn -> 0.05f
                    else -> 0.0f
                }
                setGroupEmissive(brakeLightsGroup, brakeLevel, 1.0f, 0.014f, 0.006f)

                val revLevel = if (allowReverseChallenger) 1.35f else 0.0f
                setGroupEmissive(reverseLightsGroup, revLevel, 0.96f, 0.97f, 1.0f)
            }
        }
    }

    private fun setGroupEmissive(group: SceneNode, boost: Float, r: Float, g: Float, b: Float) {
        group.emissiveBoost = boost
        group.emissiveBoostColor[0] = r
        group.emissiveBoostColor[1] = g
        group.emissiveBoostColor[2] = b
        for (i in 0 until group.children.size) {
            val ch = group.children[i]
            ch.emissiveBoost = boost * ch.emissiveLensScale
            ch.emissiveBoostColor[0] = r
            ch.emissiveBoostColor[1] = g
            ch.emissiveBoostColor[2] = b
        }
    }

    private var released: Boolean = false

    fun release(texManager: TextureManager? = null) {
        if (released) return
        released = true
        rootNode.releaseMeshes()
        if (texManager != null) {
            for (tid in ownedTexIds) {
                texManager.deleteTexture(tid)
            }
        }
    }

    private class SkylineWheelCorner(
        val id: WheelId,
        val camberDeg: Float
    ) {
        val rimPrims = ArrayList<PrimitiveData>(2)
        val tirePrims = ArrayList<PrimitiveData>(2)
        val caliperPrims = ArrayList<PrimitiveData>(2)
    }

    private class SupraWheelCorner(
        val id: WheelId,
        val camberDeg: Float
    ) {
        var wheelCarM: FloatArray? = null
        val rimPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(4)
        val tirePrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
        val rotorPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(4)
        val caliperPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(4)
    }

    companion object {
        private const val SKYLINE_GROUND_SHIFT_Y = 0.0180f
        private const val SKYLINE_BAKED_CAMBER_DEG = 5.0f

        private const val SUPRA_RAW_CENTER_X = -0.0053f
        private const val SUPRA_RAW_CENTER_Z = 0.1297f
        private const val SUPRA_RAW_MIN_Y = 0.0327f
        private const val SUPRA_FRONT_CAMBER_DEG = 18.3f
        private const val SUPRA_REAR_CAMBER_DEG = 7.8f

        // Нормализация 2015_dodge_challenger_lbperformance.glb (исходный FBX-экспорт 0.01x -> 100x в метры, шины ровно на Y=0)
        private const val CHALLENGER_SCALE = 100.0f
        private const val CHALLENGER_SHIFT_Y = 0.04381f
        private const val CHALLENGER_SHIFT_Z = 0.0740f
        // Спортивный дрифт-развал Dodge Challenger: -4.2° спереди (держак в вывороте), -2.0° сзади (ровное пятно контакта)
        private const val CHALLENGER_FRONT_CAMBER_DEG = 4.2f
        private const val CHALLENGER_REAR_CAMBER_DEG = 2.0f

        fun load(
            assets: AssetManager,
            texManager: TextureManager,
            spec: CarSpec = CarCatalog.SKYLINE_R34
        ): CarAssembly {
            val assetPath = findModelPath(assets, spec.assetPaths)
            val model = ModelLoaderRegistry.load(assets, assetPath)
            return when (spec.id) {
                CarId.SKYLINE_R34 -> buildSkylineR34(assets, model, texManager)
                CarId.TOYOTA_SUPRA -> buildToyotaSupra(assets, model, texManager)
                CarId.DODGE_CHALLENGER -> buildDodgeChallenger(assets, model, texManager)
            }
        }

        private fun findModelPath(assets: AssetManager, candidates: Array<String>): String {
            for (p in candidates) {
                try {
                    assets.open(p).close()
                    return p
                } catch (_: Throwable) {
                }
            }
            throw IllegalStateException("Не найдена 3D-модель ${candidates.firstOrNull()} в assets APK")
        }

        private fun uploadUsedTextures(model: ModelAsset, texManager: TextureManager): Pair<IntArray, IntArray> {
            val colorImageIndices = HashSet<Int>()
            val linearImageIndices = HashSet<Int>()
            for (m in model.materials) {
                if (m.baseColorImageIndex in model.images.indices) colorImageIndices.add(m.baseColorImageIndex)
                if (m.emissiveImageIndex in model.images.indices) colorImageIndices.add(m.emissiveImageIndex)
                if (m.metallicRoughnessImageIndex in model.images.indices) linearImageIndices.add(m.metallicRoughnessImageIndex)
                if (m.normalImageIndex in model.images.indices) linearImageIndices.add(m.normalImageIndex)
                if (m.occlusionImageIndex in model.images.indices) linearImageIndices.add(m.occlusionImageIndex)
                if (m.clearcoatImageIndex in model.images.indices) linearImageIndices.add(m.clearcoatImageIndex)
                if (m.clearcoatRoughnessImageIndex in model.images.indices) linearImageIndices.add(m.clearcoatRoughnessImageIndex)
            }
            val allUsed = HashSet<Int>(colorImageIndices.size + linearImageIndices.size)
            allUsed.addAll(colorImageIndices)
            allUsed.addAll(linearImageIndices)

            val ownedList = ArrayList<Int>(allUsed.size)
            // Каждое изображение GLB загружается в GPU ровно один раз (0 дубликатов, 0 фиктивных текстур для отсутствующих карт)
            val glTexIds = IntArray(model.images.size) { idx ->
                if (idx in allUsed) {
                    val isLinear = (idx in linearImageIndices) && (idx !in colorImageIndices)
                    val tid = texManager.uploadEncodedImageOrZero(model.images[idx].bytes, linearData = isLinear)
                    if (tid != 0 && tid != texManager.whiteTexId && tid != texManager.blackTexId) {
                        ownedList.add(tid)
                    }
                    tid
                } else {
                    0
                }
            }
            return Pair(glTexIds, ownedList.toIntArray())
        }

        private fun resolveGpuTex(imageIdx: Int, glTexIds: IntArray): Int {
            if (imageIdx !in glTexIds.indices) return 0
            return glTexIds[imageIdx]
        }

        /**
         * Загружает эталонные бесшовные PBR-карты автомобильного металлика (Metallic-Roughness + Normal Map)
         * из car_painting_shader и регистрирует их в ownedTexIds автомобиля для чистой выгрузки и EGL-восстановления.
         */
        private fun loadCarPaintRefTextures(
            assets: AssetManager,
            texManager: TextureManager,
            baseOwned: IntArray
        ): Triple<Int, Int, IntArray> {
            fun loadLinear(path: String): Int {
                return try {
                    val bytes = assets.open(path).use { it.readBytes() }
                    texManager.uploadEncodedImageOrZero(bytes, linearData = true)
                } catch (_: Throwable) {
                    0
                }
            }
            val paintMrId = loadLinear("textures/car_paint_mr.png")
            val paintNmId = loadLinear("textures/car_paint_normal.webp")
            val owned = ArrayList<Int>(baseOwned.size + 2)
            for (id in baseOwned) owned.add(id)
            if (paintMrId != 0 && paintMrId != texManager.whiteTexId && paintMrId != texManager.blackTexId) {
                owned.add(paintMrId)
            }
            if (paintNmId != 0 && paintNmId != texManager.whiteTexId && paintNmId != texManager.blackTexId) {
                owned.add(paintNmId)
            }
            return Triple(paintMrId, paintNmId, owned.toIntArray())
        }

        // =========================================================================
        // 1. NISSAN SKYLINE GT-R R34 V-SPEC II
        // =========================================================================
        private fun buildSkylineR34(assets: AssetManager, model: ModelAsset, texManager: TextureManager): CarAssembly {
            val (glTexIds, baseOwned) = uploadUsedTextures(model, texManager)
            val (paintMrTexId, paintNmTexId, ownedTexIds) = loadCarPaintRefTextures(assets, texManager, baseOwned)
            val runtimeMats = Array(model.materials.size) { idx ->
                buildSkylineMaterial(model.materials[idx], glTexIds, texManager.whiteTexId, paintMrTexId, paintNmTexId)
            }
            val fallbackMat = MaterialRuntime("fallback", texManager.whiteTexId, false)

            val headlightLensMat = MaterialRuntime(
                name = "r34_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.05f, 0.06f, 0.08f),
                opacity = 0.16f,
                metallic = 0.0f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.035f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 1
            )

            val detailsMat = runtimeMats.firstOrNull { it.name.lowercase().contains("initialshadinggroup") }
            val caliperMat = MaterialRuntime(
                name = "r34_brembo_caliper",
                textureId = detailsMat?.textureId ?: texManager.whiteTexId,
                hasTexture = detailsMat?.hasTexture ?: false,
                baseColor = floatArrayOf(1.0f, 0.92f, 0.80f),
                opacity = 1f,
                metallic = 0.78f,
                roughness = 0.22f,
                clearcoat = 0.65f,
                clearcoatRoughness = 0.06f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 4
            )

            val headlightCoreMat = MaterialRuntime(
                name = "r34_headlight_reflector",
                textureId = detailsMat?.textureId ?: texManager.whiteTexId,
                hasTexture = detailsMat?.hasTexture ?: false,
                baseColor = floatArrayOf(0.95f, 0.97f, 1.0f),
                opacity = 1f,
                metallic = 0.86f,
                roughness = 0.10f,
                clearcoat = 0.92f,
                clearcoatRoughness = 0.04f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val brakeLightsGroup = rootNode.addChild(SceneNode("brakeLightsGroup"))
            val reverseLightsGroup = rootNode.addChild(SceneNode("reverseLightsGroup"))

            val corners = arrayOf(
                SkylineWheelCorner(WheelId.FL, +SKYLINE_BAKED_CAMBER_DEG),
                SkylineWheelCorner(WheelId.FR, -SKYLINE_BAKED_CAMBER_DEG),
                SkylineWheelCorner(WheelId.RL, +SKYLINE_BAKED_CAMBER_DEG),
                SkylineWheelCorner(WheelId.RR, -SKYLINE_BAKED_CAMBER_DEG)
            )

            val identityQuat = floatArrayOf(0f, 0f, 0f, 1f)
            val unitScale = floatArrayOf(1f, 1f, 1f)

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val upper = nodeData.name.uppercase()

                val cornerId = detectSkylineWheelCorner(upper)
                if (cornerId != null) {
                    val bucket = corners[cornerId.index]
                    for (prim in nodeData.primitives) {
                        when {
                            upper.contains("CALIPER") -> bucket.caliperPrims.add(prim)
                            upper.contains("TYR") || upper.contains("TIRE") -> bucket.tirePrims.add(prim)
                            else -> bucket.rimPrims.add(prim)
                        }
                    }
                    continue
                }

                if (upper.contains("EXHAUST")) {
                    for (prim in nodeData.primitives) {
                        val grounded = MeshGeometryUtils.bakeRotationScaleAndShift(
                            prim, identityQuat, unitScale, 0f, SKYLINE_GROUND_SHIFT_Y, 0f
                        )
                        val (headPrims, restPrims) = MeshGeometryUtils.splitPrimitiveByPredicate(grounded) { cx, _, cz ->
                            cz > 1.50f && abs(cx) > 0.35f
                        }
                        if (headPrims != null) {
                            val hn = headlightsGroup.addChild(SceneNode("r34_headlights_core"))
                            hn.addPart(IndexedMesh(headPrims.vertices, headPrims.indices), headlightCoreMat)
                        }
                        if (restPrims != null) {
                            val en = chassisGroup.addChild(SceneNode("r34_exhaust_and_grille"))
                            val mat = runtimeMats.getOrNull(restPrims.materialIndex) ?: fallbackMat
                            en.addPart(IndexedMesh(restPrims.vertices, restPrims.indices), mat)
                        }
                    }
                    continue
                }

                val targetGroup = when {
                    upper.contains("GLASSLIGHT") -> headlightsGroup
                    upper.contains("LIGHTS_POSITION_BACK") -> taillightsGroup
                    upper.contains("LIGHTS_REVERSE") -> reverseLightsGroup
                    else -> chassisGroup
                }

                val sceneNode = targetGroup.addChild(SceneNode(nodeData.name))
                for (prim in nodeData.primitives) {
                    val grounded = MeshGeometryUtils.bakeRotationScaleAndShift(
                        prim, identityQuat, unitScale, 0f, SKYLINE_GROUND_SHIFT_Y, 0f
                    )
                    val mat = when {
                        upper.contains("GLASSLIGHT") -> headlightLensMat
                        else -> runtimeMats.getOrNull(grounded.materialIndex) ?: fallbackMat
                    }
                    sceneNode.addPart(IndexedMesh(grounded.vertices, grounded.indices), mat)
                }
            }

            // Независимый материал дисков, без повторной загрузки текстур в VRAM.
            val rimDef = model.materials.first { it.name.equals("material", ignoreCase = true) }
            val rimMat = buildSkylineMaterial(rimDef, glTexIds, texManager.whiteTexId, paintMrTexId, paintNmTexId)
            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в skyline_r34.glb")
                }
                val rig = buildSkylineWheelRig(bucket, runtimeMats, fallbackMat, caliperMat, rimMat)
                rootNode.addChild(rig.mountNode)
                rig
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(64)
            val transparentList = ArrayList<DrawItem>(16)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                carId = CarId.SKYLINE_R34,
                rimMaterial = rimMat,
                caliperMaterial = caliperMat,
                cabinMaterial = runtimeMats.first { it.name.equals("glass", true) },
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
                brakeLightsGroup = brakeLightsGroup,
                reverseLightsGroup = reverseLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList,
                ownedTexIds = ownedTexIds
            )
        }

        private fun detectSkylineWheelCorner(upperName: String): WheelId? {
            if (!upperName.contains("WHEEL") && !upperName.contains("CALIPER")) return null
            return when {
                upperName.contains("_FL_") || upperName.contains("WHEELFL") || upperName.contains("CALIPER_FL") -> WheelId.FL
                upperName.contains("_FR_") || upperName.contains("WHEELFR") || upperName.contains("CALIPER_FR") -> WheelId.FR
                upperName.contains("_BL_") || upperName.contains("WHEELBL") || upperName.contains("CALIPER_BL") -> WheelId.RL
                upperName.contains("_BR_") || upperName.contains("WHEELBR") || upperName.contains("CALIPER_BR") -> WheelId.RR
                else -> null
            }
        }

        private fun buildSkylineWheelRig(
            bucket: SkylineWheelCorner,
            runtimeMats: Array<MaterialRuntime>,
            fallbackMat: MaterialRuntime,
            caliperMat: MaterialRuntime,
            rimMat: MaterialRuntime
        ): WheelRig {
            val unTiltDeg = -bucket.camberDeg
            val radPos = Math.toRadians(bucket.camberDeg.toDouble())
            val cosP = cos(radPos).toFloat()
            val sinP = sin(radPos).toFloat()

            var rimMinY = Float.POSITIVE_INFINITY; var rimMaxY = Float.NEGATIVE_INFINITY
            var rimMinZ = Float.POSITIVE_INFINITY; var rimMaxZ = Float.NEGATIVE_INFINITY
            for (rp in bucket.rimPrims) {
                val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, 0f, 0f, 0f)
                if (u.aabb.minY < rimMinY) rimMinY = u.aabb.minY
                if (u.aabb.maxY > rimMaxY) rimMaxY = u.aabb.maxY
                if (u.aabb.minZ < rimMinZ) rimMinZ = u.aabb.minZ
                if (u.aabb.maxZ > rimMaxZ) rimMaxZ = u.aabb.maxZ
            }

            var tireMinX = Float.POSITIVE_INFINITY; var tireMaxX = Float.NEGATIVE_INFINITY
            var tireMinY_U = Float.POSITIVE_INFINITY; var tireMaxY_U = Float.NEGATIVE_INFINITY
            var tireMinY_Car = Float.POSITIVE_INFINITY
            for (tp in bucket.tirePrims) {
                val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, 0f, 0f, 0f)
                if (u.aabb.minX < tireMinX) tireMinX = u.aabb.minX
                if (u.aabb.maxX > tireMaxX) tireMaxX = u.aabb.maxX
                if (u.aabb.minY < tireMinY_U) tireMinY_U = u.aabb.minY
                if (u.aabb.maxY > tireMaxY_U) tireMaxY_U = u.aabb.maxY
                val groundedMinY = tp.aabb.minY + SKYLINE_GROUND_SHIFT_Y
                if (groundedMinY < tireMinY_Car) tireMinY_Car = groundedMinY
            }

            val hubUX = 0.5f * (tireMinX + tireMaxX)
            val hubUY = 0.5f * (rimMinY + rimMaxY)
            val hubUZ = 0.5f * (rimMinZ + rimMaxZ)
            val measuredRadius = (0.5f * (tireMaxY_U - tireMinY_U)).coerceIn(0.28f, 0.42f)

            val mountX = hubUX * cosP - hubUY * sinP
            val groundDrop = if (tireMinY_Car > 0.001f && tireMinY_Car < 0.015f) tireMinY_Car else 0f
            val mountY = (hubUX * sinP + hubUY * cosP) - groundDrop
            val mountZ = hubUZ

            val mountSpec = WheelMountSpec(bucket.id, mountX, mountY, mountZ, measuredRadius)
            val mountNode = SceneNode("wheelMount_${bucket.id.name}").apply {
                setPosition(mountX, mountY, mountZ)
            }
            val knuckleNode = mountNode.addChild(SceneNode("knuckle_${bucket.id.name}")).apply {
                setRotationDeg(0f, 0f, bucket.camberDeg)
            }
            val caliperNode = knuckleNode.addChild(SceneNode("caliper_${bucket.id.name}"))
            val spinNode = knuckleNode.addChild(SceneNode("wheelSpin_${bucket.id.name}"))
            val rotorNode = spinNode.addChild(SceneNode("rotor_${bucket.id.name}"))
            val rig = WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, bucket.camberDeg)

            for (rp in bucket.rimPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), rimMat)
            }
            for (tp in bucket.tirePrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                rig.includeTire(c.vertices)
                val mat = runtimeMats.getOrNull(c.materialIndex) ?: fallbackMat
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for (cp in bucket.caliperPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(cp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                caliperNode.addPart(IndexedMesh(c.vertices, c.indices), caliperMat)
            }

            return rig
        }

        private fun buildSkylineMaterial(
            def: MaterialDef,
            glTexIds: IntArray,
            whiteTexId: Int,
            paintMrTexId: Int,
            paintNmTexId: Int
        ): MaterialRuntime {
            val bcTexId = resolveGpuTex(def.baseColorImageIndex, glTexIds)
            val hasTex = bcTexId != 0
            val texId = if (hasTex) bcTexId else whiteTexId
            val mrTexId = resolveGpuTex(def.metallicRoughnessImageIndex, glTexIds)
            val nmTexId = resolveGpuTex(def.normalImageIndex, glTexIds)
            val ocTexId = resolveGpuTex(def.occlusionImageIndex, glTexIds)
            val emTexId = resolveGpuTex(def.emissiveImageIndex, glTexIds)
            val ccRoughTexId = resolveGpuTex(def.clearcoatRoughnessImageIndex, glTexIds)
            val hasEmFactor = abs(def.emissive[0]) + abs(def.emissive[1]) + abs(def.emissive[2]) > 0.01f

            val lower = def.name.lowercase()
            val mat = MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = def.baseColor[3],
                metallic = def.metallic,
                roughness = def.roughness.coerceIn(0.05f, 0.98f),
                clearcoat = def.clearcoat,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = if (hasEmFactor) def.emissiveStrength else 0f,
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE),
                metallicRoughnessTexId = mrTexId,
                hasMetallicRoughnessTex = (mrTexId != 0),
                normalTexId = nmTexId,
                hasNormalTex = (nmTexId != 0),
                normalScale = def.normalScale,
                occlusionTexId = ocTexId,
                hasOcclusionTex = (ocTexId != 0),
                occlusionStrength = def.occlusionStrength,
                emissiveTexId = emTexId,
                hasEmissiveTex = (emTexId != 0),
                clearcoatRoughness = if (def.hasClearcoatExt) def.clearcoatRoughness.coerceIn(0.045f, 0.95f) else 0.08f,
                clearcoatRoughnessTexId = ccRoughTexId,
                hasClearcoatRoughnessTex = (ccRoughTexId != 0),
                clearcoatUvScaleX = def.clearcoatRoughnessUvScale?.getOrNull(0) ?: 1f,
                clearcoatUvScaleY = def.clearcoatRoughnessUvScale?.getOrNull(1) ?: 1f
            )
            when {
                lower == "carpaint" -> {
                    // Эталонный автолак (car_painting_shader): высокий металлик (0.96) + карта микро-зерна roughness (~0.247)
                    // + tangent-space normal map (scale 0.05) под кристально-гладким Clearcoat (1.0 / 0.04); AO и базовый цвет R34 сохранены!
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.94f; mat.baseColor[2] = 0.98f
                    mat.metallic = 0.96f
                    if (paintMrTexId != 0) {
                        mat.metallicRoughnessTexId = paintMrTexId
                        mat.hasMetallicRoughnessTex = true
                        mat.roughness = 1.0f
                    } else {
                        mat.roughness = 0.247f
                    }
                    if (paintNmTexId != 0) {
                        mat.normalTexId = paintNmTexId
                        mat.hasNormalTex = true
                        mat.normalScale = 0.05f
                    }
                    mat.clearcoat = 1.0f
                    mat.clearcoatRoughness = 0.04f
                    mat.hasClearcoatRoughnessTex = false
                    mat.detailUvScale = 4.0f
                    mat.occlusionStrength = 0.54f
                    mat.isCarPaint = true
                    mat.materialClass = 1
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "glass" -> {
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.007f; mat.baseColor[1] = 0.011f; mat.baseColor[2] = 0.018f
                    mat.opacity = 0.60f; mat.metallic = 0.0f; mat.roughness = 0.035f; mat.clearcoat = 1.0f; mat.clearcoatRoughness = 0.035f
                    mat.materialClass = 2
                    mat.alphaMode = AlphaMode.BLEND; mat.doubleSided = true; mat.ignoreTextureAlpha = true
                    mat.transparentLayer = 0
                }
                lower == "glow" -> {
                    // Фонари R34: реальная карта roughness + реальная карта emissive + оптический глянец
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.opacity = 0.88f; mat.metallic = 0.10f; mat.roughness = 0.20f; mat.clearcoat = 0.92f; mat.clearcoatRoughness = 0.045f
                    mat.emissiveColor[0] = 0.52f; mat.emissiveColor[1] = 0.04f; mat.emissiveColor[2] = 0.02f
                    mat.emissiveStrength = 1.0f; mat.materialClass = 5
                    mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                    mat.transparentLayer = 2
                }
                lower == "material" -> {
                    // Диски и металлические элементы: реальная карта metallic-roughness + AO + чистые отражения металла
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.94f; mat.roughness = 0.20f
                    mat.clearcoat = if (def.hasClearcoatExt) def.clearcoat * 0.35f else 0.26f
                    mat.clearcoatRoughness = 0.06f
                    mat.occlusionStrength = 0.58f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "tire" -> {
                    // Настоящая матовая вулканизированная резина (низкий F0=0.022, без пластикового блеска)
                    mat.baseColor[0] = 0.42f; mat.baseColor[1] = 0.42f; mat.baseColor[2] = 0.43f
                    mat.metallic = 0.0f; mat.roughness = 0.90f; mat.clearcoat = 0.0f
                    mat.occlusionStrength = 0.52f
                    mat.materialClass = 3
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "carbon" -> {
                    // Карбон R34: реальная карта нормалей плетения (img[12]) под глянцевым лаком
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.16f; mat.roughness = 0.32f
                    mat.clearcoat = if (def.hasClearcoatExt) max(0.75f, def.clearcoat) else 0.80f
                    mat.clearcoatRoughness = 0.05f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "plate" -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.30f; mat.roughness = 0.42f; mat.clearcoat = 0.25f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "buttom" -> {
                    // Днище и чёрный нижний пластик — матовый диэлектрик (резкий контраст с лакированным кузовом)
                    mat.baseColor[0] = 0.68f; mat.baseColor[1] = 0.68f; mat.baseColor[2] = 0.70f
                    mat.metallic = 0.04f; mat.roughness = 0.84f; mat.clearcoat = 0.0f
                    mat.materialClass = 6
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower.contains("initialshadinggroup") -> {
                    // Мелкие детали обвеса, решётки, рамки и выхлоп (реальная карта metallic-roughness + AO из GLB)
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.52f; mat.roughness = 0.40f; mat.clearcoat = 0.10f
                    mat.occlusionStrength = 0.54f
                    mat.emissiveStrength = 0f; mat.hasEmissiveTex = false
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
            }
            return mat
        }

        // =========================================================================
        // 2. TOYOTA SUPRA MK4 A80 (toyota_supra_mk4_a80.glb) — v2.5 Visual Overhaul
        //    - Сплошной капот в цвет кузова Midnight Purple Metallic (без прозрачной дыры!)
        //    - Разделение передних фар по реальной яркости текстуры: чёрный корпус + хром-кольца + ксенон-линзы
        //    - Разделение задних фонарей: чёрная маска + хром-ободки + рубиновые секции без пересвета
        //    - Чистые тёмные стёкла кабины (убраны дублирующие *GlassInside, 0 красных артефактов!)
        //    - Видимые двухтоновые диски (полированная хром-полка + серебристые спицы), стальные роторы и красные суппорты
        // =========================================================================
        private fun sampleTextureLuma(bmp: Bitmap?, u: Float, v: Float): Float {
            if (bmp == null) return 0.5f
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return 0.5f
            val uu = u - floor(u)
            val vv = v - floor(v)
            val px = (uu * (w - 1)).toInt().coerceIn(0, w - 1)
            val py = (vv * (h - 1)).toInt().coerceIn(0, h - 1)
            val argb = bmp.getPixel(px, py)
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return (r + g + b) / (3f * 255f)
        }

        private fun buildToyotaSupra(assets: AssetManager, model: ModelAsset, texManager: TextureManager): CarAssembly {
            val (glTexIds, baseOwned) = uploadUsedTextures(model, texManager)
            val (paintMrTexId, paintNmTexId, ownedTexIds) = loadCarPaintRefTextures(assets, texManager, baseOwned)
            val runtimeMats = Array(model.materials.size) { idx ->
                buildSupraMaterial(model.materials[idx], glTexIds, texManager.whiteTexId, paintMrTexId, paintNmTexId)
            }
            val fallbackMat = MaterialRuntime("supra_fallback", texManager.whiteTexId, false)

            // Единый эталонный материал кузова Midnight Purple Metallic под глубоким лаком (для кузова, дверей и капота!)
            val supraBodyPaintMat = runtimeMats.firstOrNull { it.name.equals("Paint", ignoreCase = true) }
                ?: MaterialRuntime(
                    name = "supra_body_paint",
                    textureId = texManager.whiteTexId,
                    hasTexture = false,
                    baseColor = floatArrayOf(0.24f, 0.095f, 0.42f),
                    opacity = 1f,
                    metallic = 0.96f,
                    roughness = if (paintMrTexId != 0) 1.0f else 0.247f,
                    clearcoat = 1.0f,
                    clearcoatRoughness = 0.04f,
                    alphaMode = AlphaMode.OPAQUE,
                    doubleSided = true,
                    ignoreTextureAlpha = true,
                    metallicRoughnessTexId = paintMrTexId,
                    hasMetallicRoughnessTex = (paintMrTexId != 0),
                    normalTexId = paintNmTexId,
                    hasNormalTex = (paintNmTexId != 0),
                    normalScale = 0.05f,
                    detailUvScale = 4.0f,
                    isCarPaint = true,
                    materialClass = 1
                )

            // Изолированный чистый материал тонированных стёкол кабины (лобовое, двери, заднее стекло) — 0% свечения!
            val supraCabinGlassMat = MaterialRuntime(
                name = "supra_cabin_glass_clean",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.006f, 0.010f, 0.017f),
                opacity = 0.64f,
                metallic = 0.0f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.035f,
                emissiveColor = floatArrayOf(0f, 0f, 0f),
                emissiveStrength = 0f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 0
            )

            // Прозрачные поликарбонатные колпаки передних фар и внешние линзы задних фонарей (чёткий Френель стекла без молочной дымки!)
            val supraHeadlightLensMat = MaterialRuntime(
                name = "supra_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.04f, 0.055f, 0.075f),
                opacity = 0.14f,
                metallic = 0.0f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.035f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 1
            )
            val supraTaillightLensMat = MaterialRuntime(
                name = "supra_taillight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.035f, 0.04f, 0.048f),
                opacity = 0.16f,
                metallic = 0.0f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.035f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 1
            )

            // Детализированные материалы внутренней оптики Supra MK4 (без заливки всего корпуса!)
            val lightHousingDarkMat = MaterialRuntime(
                name = "supra_light_housing_black",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.038f, 0.040f, 0.048f),
                opacity = 1f,
                metallic = 0.18f,
                roughness = 0.36f,
                clearcoat = 0.35f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )
            val lightChromeBezelMat = MaterialRuntime(
                name = "supra_light_chrome_reflector",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.88f, 0.90f, 0.94f),
                opacity = 1f,
                metallic = 0.94f,
                roughness = 0.09f,
                clearcoat = 0.35f,
                clearcoatRoughness = 0.04f,
                emissiveColor = floatArrayOf(0.06f, 0.07f, 0.09f),
                emissiveStrength = 1.0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 4
            )
            val lightRearChromeMat = MaterialRuntime(
                name = "supra_rear_light_chrome",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.82f, 0.84f, 0.88f),
                opacity = 1f,
                metallic = 0.90f,
                roughness = 0.12f,
                clearcoat = 0.30f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 4
            )
            val xenonBulbMat = MaterialRuntime(
                name = "supra_xenon_projector_bulb",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.95f, 0.97f, 1.0f),
                opacity = 1f,
                metallic = 0.08f,
                roughness = 0.08f,
                clearcoat = 0.96f,
                clearcoatRoughness = 0.04f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )
            val bumperSignalAmberMat = MaterialRuntime(
                name = "supra_bumper_signal_amber",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.92f, 0.56f, 0.16f),
                opacity = 1f,
                metallic = 0.10f,
                roughness = 0.15f,
                clearcoat = 0.90f,
                clearcoatRoughness = 0.05f,
                emissiveColor = floatArrayOf(0.45f, 0.24f, 0.05f),
                emissiveStrength = 1.0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )

            // Двухтоновые колёсные диски (полированный хром + фрезерованный сплав), стальные роторы, суппорты Brembo и матовая резина
            val rimLipChromeMat = MaterialRuntime(
                name = "supra_rim_polished_lip",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.90f, 0.92f, 0.96f),
                opacity = 1f,
                metallic = 0.94f,
                roughness = 0.10f,
                clearcoat = 0.30f,
                clearcoatRoughness = 0.045f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 4
            )
            val rimSpokeAlloyMat = MaterialRuntime(
                name = "supra_rim_brushed_spokes",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.72f, 0.75f, 0.80f),
                opacity = 1f,
                metallic = 0.86f,
                roughness = 0.22f,
                clearcoat = 0.22f,
                clearcoatRoughness = 0.06f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 4
            )
            // Подключаем оригинальную карту нормалей колёс/роторов из GLB (DISK2/Wheel2A) без смены внешнего вида дисков!
            val wheelNormalDef = model.materials.firstOrNull {
                it.name.equals("Wheel2A", ignoreCase = true) || it.name.equals("DISK2", ignoreCase = true)
            }
            val wheelNormalTexId = if (wheelNormalDef != null) resolveGpuTex(wheelNormalDef.normalImageIndex, glTexIds) else 0

            val brakeRotorMat = MaterialRuntime(
                name = "supra_brake_rotor_steel",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.60f, 0.62f, 0.67f),
                opacity = 1f,
                metallic = 0.85f,
                roughness = 0.30f,
                clearcoat = 0.10f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = wheelNormalTexId,
                hasNormalTex = (wheelNormalTexId != 0),
                normalScale = 0.90f,
                materialClass = 4
            )
            val brakeCaliperRedMat = MaterialRuntime(
                name = "supra_brake_caliper_red",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.78f, 0.11f, 0.08f),
                opacity = 1f,
                metallic = 0.40f,
                roughness = 0.22f,
                clearcoat = 0.88f,
                clearcoatRoughness = 0.055f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )
            val tireRubberMat = MaterialRuntime(
                name = "supra_tire_rubber_matte",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.055f, 0.057f, 0.062f),
                opacity = 1f,
                metallic = 0.0f,
                roughness = 0.90f,
                clearcoat = 0.0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = wheelNormalTexId,
                hasNormalTex = (wheelNormalTexId != 0),
                normalScale = 0.85f,
                materialClass = 3
            )

            // Декодируем LightD_baseColor.png во временный Bitmap, чтобы точно отделить линзы ламп от чёрного корпуса
            val lightDMatDef = model.materials.firstOrNull { it.name.equals("LightD", ignoreCase = true) }
            val lightDBmp: Bitmap? = if (lightDMatDef != null && lightDMatDef.baseColorImageIndex in model.images.indices) {
                val imgBytes = model.images[lightDMatDef.baseColorImageIndex].bytes
                if (imgBytes.isNotEmpty()) BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size) else null
            } else null

            val normMat = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                -SUPRA_RAW_CENTER_X, -SUPRA_RAW_MIN_Y, -SUPRA_RAW_CENTER_Z, 1f
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val brakeLightsGroup = rootNode.addChild(SceneNode("brakeLightsGroup"))
            val reverseLightsGroup = rootNode.addChild(SceneNode("reverseLightsGroup"))

            val corners = arrayOf(
                SupraWheelCorner(WheelId.FL, +SUPRA_FRONT_CAMBER_DEG),
                SupraWheelCorner(WheelId.FR, -SUPRA_FRONT_CAMBER_DEG),
                SupraWheelCorner(WheelId.RL, +SUPRA_REAR_CAMBER_DEG),
                SupraWheelCorner(WheelId.RR, -SUPRA_REAR_CAMBER_DEG)
            )

            try {
                for (nodeData in model.nodes) {
                    if (nodeData.primitives.isEmpty()) continue
                    val worldM = model.computeWorldMatrix(nodeData.index)
                    val carM = MeshGeometryUtils.mulMat4(normMat, worldM)
                    val upper = nodeData.name.uppercase()
                    val parentUpper = if (nodeData.parentIndex in model.nodes.indices) {
                        model.nodes[nodeData.parentIndex].name.uppercase()
                    } else ""

                    // 1. Все 4 группы колёс (WHEEL_FL/FR/RL/RR) и 4 суппорта (CALIPER_*)
                    val wheelCorner = when {
                        parentUpper == "WHEEL_FL" || parentUpper == "CALIPER_FL" || upper.startsWith("WHEEL_FL") || upper.startsWith("CALIPER_FL") -> WheelId.FL
                        parentUpper == "WHEEL_FR" || parentUpper == "CALIPER_FR" || upper.startsWith("WHEEL_FR") || upper.startsWith("CALIPER_FR") -> WheelId.FR
                        parentUpper == "WHEEL_RL" || parentUpper == "CALIPER_RL" || upper.startsWith("WHEEL_RL") || upper.startsWith("CALIPER_RL") -> WheelId.RL
                        parentUpper == "WHEEL_RR" || parentUpper == "CALIPER_RR" || upper.startsWith("WHEEL_RR") || upper.startsWith("CALIPER_RR") -> WheelId.RR
                        else -> null
                    }

                    if (wheelCorner != null) {
                        val bucket = corners[wheelCorner.index]
                        if (!upper.contains("CALIPER") && (upper.contains("WHEEL2A") || bucket.wheelCarM == null)) {
                            bucket.wheelCarM = carM.copyOf()
                        }
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            when {
                                upper.contains("CALIPER") -> bucket.caliperPrims.add(Pair(baked, brakeCaliperRedMat))
                                upper.contains("WHEEL2A") -> bucket.tirePrims.add(Pair(baked, tireRubberMat))
                                upper.contains("DISK2") -> bucket.rotorPrims.add(Pair(baked, brakeRotorMat))
                                else -> bucket.rimPrims.add(Pair(baked, rimSpokeAlloyMat))
                            }
                        }
                        continue
                    }

                    // 2. Пропускаем дублирующие внутренние слои стёкол (*GlassInside / GLASS_INSIDE_GlassMtl),
                    //    чтобы исключить двойной блендинг и Z-конфликты на боковых и заднем окнах!
                    if (upper.contains("GLASSINSIDE") || upper == "GLASS_INSIDE_GLASSMTL.002_0") {
                        continue
                    }

                    // 3. Капот HoodCarbon1_GlassMtl_0 -> сплошной глянцевый капот в цвет кузова (без дыры!)
                    if (parentUpper == "HOODCARBON1" || upper.startsWith("HOODCARBON1")) {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val hn = chassisGroup.addChild(SceneNode("supra_hood_center_paint"))
                            hn.addPart(IndexedMesh(baked.vertices, baked.indices), supraBodyPaintMat)
                        }
                        continue
                    }

                    // 4. Внутренняя оптика LIGHT_LightD_0: точное разделение на чёрный корпус, хром-отражатели,
                    //    ксеноновые линзы фар и нижние габариты бампера (0 белых наклеек!)
                    if (parentUpper == "LIGHT" || upper.startsWith("LIGHT_LIGHTD")) {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val (frontAll, rearAll) = MeshGeometryUtils.splitPrimitiveByZ(baked, 0f)
                            if (frontAll != null) {
                                val (mainHead, bumperSig) = MeshGeometryUtils.splitPrimitiveByPredicate(frontAll) { _, cy, _ -> cy > 0.48f }
                                if (mainHead != null) {
                                    val (xenonBulbs, headNonBulb) = MeshGeometryUtils.splitPrimitiveByPosUvPredicate(mainHead) { _, _, _, cu, cv ->
                                        sampleTextureLuma(lightDBmp, cu, cv) >= 0.30f
                                    }
                                    if (xenonBulbs != null) {
                                        val bn = headlightsGroup.addChild(SceneNode("supra_xenon_bulbs"))
                                        bn.addPart(IndexedMesh(xenonBulbs.vertices, xenonBulbs.indices), xenonBulbMat)
                                    }
                                    if (headNonBulb != null) {
                                        val (chromeRings, darkHousing) = MeshGeometryUtils.splitPrimitiveByPosUvPredicate(headNonBulb) { _, _, _, cu, cv ->
                                            sampleTextureLuma(lightDBmp, cu, cv) >= 0.19f
                                        }
                                        if (chromeRings != null) {
                                            val rn = chassisGroup.addChild(SceneNode("supra_headlight_chrome"))
                                            rn.addPart(IndexedMesh(chromeRings.vertices, chromeRings.indices), lightChromeBezelMat)
                                        }
                                        if (darkHousing != null) {
                                            val dn = chassisGroup.addChild(SceneNode("supra_headlight_housing"))
                                            dn.addPart(IndexedMesh(darkHousing.vertices, darkHousing.indices), lightHousingDarkMat)
                                        }
                                    }
                                }
                                if (bumperSig != null) {
                                    val (sigLens, sigHouse) = MeshGeometryUtils.splitPrimitiveByPosUvPredicate(bumperSig) { _, _, _, cu, cv ->
                                        sampleTextureLuma(lightDBmp, cu, cv) >= 0.25f
                                    }
                                    if (sigLens != null) {
                                        val sn = chassisGroup.addChild(SceneNode("supra_front_bumper_signals"))
                                        sn.addPart(IndexedMesh(sigLens.vertices, sigLens.indices), bumperSignalAmberMat)
                                    }
                                    if (sigHouse != null) {
                                        val sh = chassisGroup.addChild(SceneNode("supra_front_bumper_sig_housing"))
                                        sh.addPart(IndexedMesh(sigHouse.vertices, sigHouse.indices), lightHousingDarkMat)
                                    }
                                }
                            }
                            if (rearAll != null) {
                                val (rearChrome, rearHousing) = MeshGeometryUtils.splitPrimitiveByPosUvPredicate(rearAll) { _, _, _, cu, cv ->
                                    sampleTextureLuma(lightDBmp, cu, cv) >= 0.19f
                                }
                                if (rearChrome != null) {
                                    val rc = chassisGroup.addChild(SceneNode("supra_taillight_chrome"))
                                    rc.addPart(IndexedMesh(rearChrome.vertices, rearChrome.indices), lightRearChromeMat)
                                }
                                if (rearHousing != null) {
                                    val rh = chassisGroup.addChild(SceneNode("supra_taillight_housing"))
                                    rh.addPart(IndexedMesh(rearHousing.vertices, rearHousing.indices), lightHousingDarkMat)
                                }
                            }
                        }
                        continue
                    }

                    // 5. Внешние стёкла GLASSS_GlassMtl.002_0 -> 3 чистые зоны (линзы фар, лобовое, линзы задних фонарей)
                    if (upper == "GLASSS_GLASSMTL.002_0") {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val (headLens, nonHead) = MeshGeometryUtils.splitPrimitiveByZ(baked, 1.35f)
                            if (headLens != null) {
                                val hn = chassisGroup.addChild(SceneNode("supra_headlight_lens"))
                                hn.addPart(IndexedMesh(headLens.vertices, headLens.indices), supraHeadlightLensMat)
                            }
                            if (nonHead != null) {
                                val (cabGlass, tailLens) = MeshGeometryUtils.splitPrimitiveByZ(nonHead, -1.50f)
                                if (cabGlass != null) {
                                    val cn = chassisGroup.addChild(SceneNode("supra_windshield_glass"))
                                    cn.addPart(IndexedMesh(cabGlass.vertices, cabGlass.indices), supraCabinGlassMat)
                                }
                                if (tailLens != null) {
                                    val tn = chassisGroup.addChild(SceneNode("supra_taillight_lens"))
                                    tn.addPart(IndexedMesh(tailLens.vertices, tailLens.indices), supraTaillightLensMat)
                                }
                            }
                        }
                        continue
                    }

                    // 6. Заднее стекло багажника TrunkGlass -> отделяем само стекло (Z > -1.90) от линзы 3-го стопа
                    if (upper == "TRUNKGLASS_GLASSMTL.002_0") {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val (rearWindow, thirdLens) = MeshGeometryUtils.splitPrimitiveByZ(baked, -1.90f)
                            if (rearWindow != null) {
                                val rw = chassisGroup.addChild(SceneNode("supra_rear_hatch_glass"))
                                rw.addPart(IndexedMesh(rearWindow.vertices, rearWindow.indices), supraCabinGlassMat)
                            }
                            if (thirdLens != null) {
                                val tl = chassisGroup.addChild(SceneNode("supra_third_brake_lens"))
                                tl.addPart(IndexedMesh(thirdLens.vertices, thirdLens.indices), supraTaillightLensMat)
                            }
                        }
                        continue
                    }

                    // 7. Боковые стёкла дверей и стекло 3-го стопа — строго изолированный чистый материал без свечения
                    if (upper == "DOORLGLASS_GLASSMTL.002_0" || upper == "DOORRGLASS_GLASSMTL.002_0") {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val dn = chassisGroup.addChild(SceneNode(nodeData.name))
                            dn.addPart(IndexedMesh(baked.vertices, baked.indices), supraCabinGlassMat)
                        }
                        continue
                    }
                    if (upper == "TRUNKDUCKTAILGLASS_GLASSMTL.002_0") {
                        for (prim in nodeData.primitives) {
                            val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                            val dn = chassisGroup.addChild(SceneNode(nodeData.name))
                            dn.addPart(IndexedMesh(baked.vertices, baked.indices), supraTaillightLensMat)
                        }
                        continue
                    }

                    // 8. Все остальные детали кузова, обвеса, карбона, салона, эмблем и рубиновых секций задних фонарей
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val targetGroup = when {
                            upper.contains("TRUNKLIGHT") -> brakeLightsGroup
                            upper.contains("GLASS_INSIDE_GLASSRED") -> taillightsGroup
                            else -> chassisGroup
                        }
                        val sn = targetGroup.addChild(SceneNode(nodeData.name))
                        sn.addPart(IndexedMesh(baked.vertices, baked.indices), mat)
                    }
                }
            } finally {
                lightDBmp?.recycle()
            }

            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в toyota_supra_mk4_a80.glb")
                }
                buildSupraWheelRig(bucket, rimLipChromeMat, rimSpokeAlloyMat).also { rootNode.addChild(it.mountNode) }
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(96)
            val transparentList = ArrayList<DrawItem>(24)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                carId = CarId.TOYOTA_SUPRA,
                rimMaterial = rimSpokeAlloyMat,
                caliperMaterial = brakeCaliperRedMat,
                cabinMaterial = supraCabinGlassMat,
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
                brakeLightsGroup = brakeLightsGroup,
                reverseLightsGroup = reverseLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList,
                ownedTexIds = ownedTexIds
            )
        }

        private fun buildSupraWheelRig(
            bucket: SupraWheelCorner,
            rimLipMat: MaterialRuntime,
            rimSpokeMat: MaterialRuntime
        ): WheelRig {
            // Строим точный ортонормированный базис колеса по реальной матрице узла WHEEL_* из GLB:
            // снимаем и запечённый развал (Z), и запечённое схождение +-2.1° (Y), чтобы ось вращения
            // в spinNode строго совпадала с локальной осью X (0.00 мм биения дисков и шин!).
            val wm = bucket.wheelCarM
            val invWheelRigid: FloatArray
            val mountX: Float
            val mountY: Float
            val mountZ: Float
            val exactCamberDeg: Float
            val measuredRadius: Float

            if (wm != null) {
                val hubX = wm[12]
                val hubY = wm[13]
                val hubZ = wm[14]

                // Столбец 0 матрицы WHEEL_* — точная ось вращения колеса в координатах автомобиля
                var exX = wm[0]
                var exY = wm[1]
                var exZ = wm[2]
                val exLen = max(1e-6f, sqrt(exX * exX + exY * exY + exZ * exZ))
                exX /= exLen; exY /= exLen; exZ /= exLen
                // Унифицируем направление оси вращения к +X (влево), чтобы spinAngle крутил левую и правую стороны синхронно
                if (exX < 0f) {
                    exX = -exX; exY = -exY; exZ = -exZ
                }

                // ez = normalize(cross(ex, (0, 1, 0))) = normalize((-exZ, 0, exX)) — вектор вперёд в плоскости колеса
                val ezLen = max(1e-6f, hypot(exX, exZ))
                val ezX = -exZ / ezLen
                val ezY = 0f
                val ezZ = exX / ezLen

                // ey = cross(ez, ex) — вектор вверх в плоскости колеса (правая ортонормированная тройка, det = +1)
                val eyX = ezY * exZ - ezZ * exY
                val eyY = ezZ * exX - ezX * exZ
                val eyZ = ezX * exY - ezY * exX

                exactCamberDeg = Math.toDegrees(asin(exY.coerceIn(-1f, 1f).toDouble())).toFloat()

                // Column-major матрица перехода из СК автомобиля в локальную СК ступицы: p_local = R^T * (p_car - hub)
                val tx = -(exX * hubX + exY * hubY + exZ * hubZ)
                val ty = -(eyX * hubX + eyY * hubY + eyZ * hubZ)
                val tz = -(ezX * hubX + ezY * hubY + ezZ * hubZ)
                invWheelRigid = floatArrayOf(
                    exX, eyX, ezX, 0f,
                    exY, eyY, ezY, 0f,
                    exZ, eyZ, ezZ, 0f,
                    tx,  ty,  tz,  1f
                )

                var tireMinY_L = Float.POSITIVE_INFINITY
                var tireMaxY_L = Float.NEGATIVE_INFINITY
                var tireMinY_Car = Float.POSITIVE_INFINITY
                for ((tp, _) in bucket.tirePrims) {
                    val u = MeshGeometryUtils.bakeMatrix4(tp, invWheelRigid)
                    if (u.aabb.minY < tireMinY_L) tireMinY_L = u.aabb.minY
                    if (u.aabb.maxY > tireMaxY_L) tireMaxY_L = u.aabb.maxY
                    if (tp.aabb.minY < tireMinY_Car) tireMinY_Car = tp.aabb.minY
                }
                measuredRadius = (0.5f * (tireMaxY_L - tireMinY_L)).coerceIn(0.28f, 0.42f)
                val groundDrop = if (tireMinY_Car > 0.001f && tireMinY_Car < 0.020f) tireMinY_Car else 0f
                mountX = hubX
                mountY = hubY - groundDrop
                mountZ = hubZ
            } else {
                // Фолбек (на случай стороннего GLB без родительской матрицы WHEEL_*)
                exactCamberDeg = bucket.camberDeg
                val unTiltDeg = -exactCamberDeg
                val radPos = Math.toRadians(exactCamberDeg.toDouble())
                val cosP = cos(radPos).toFloat()
                val sinP = sin(radPos).toFloat()
                var tireMinX = Float.POSITIVE_INFINITY; var tireMaxX = Float.NEGATIVE_INFINITY
                var tireMinY_U = Float.POSITIVE_INFINITY; var tireMaxY_U = Float.NEGATIVE_INFINITY
                var tireMinZ_U = Float.POSITIVE_INFINITY; var tireMaxZ_U = Float.NEGATIVE_INFINITY
                var tireMinY_Car = Float.POSITIVE_INFINITY
                for ((tp, _) in bucket.tirePrims) {
                    val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, 0f, unTiltDeg, 0f, 0f, 0f)
                    if (u.aabb.minX < tireMinX) tireMinX = u.aabb.minX
                    if (u.aabb.maxX > tireMaxX) tireMaxX = u.aabb.maxX
                    if (u.aabb.minY < tireMinY_U) tireMinY_U = u.aabb.minY
                    if (u.aabb.maxY > tireMaxY_U) tireMaxY_U = u.aabb.maxY
                    if (u.aabb.minZ < tireMinZ_U) tireMinZ_U = u.aabb.minZ
                    if (u.aabb.maxZ > tireMaxZ_U) tireMaxZ_U = u.aabb.maxZ
                    if (tp.aabb.minY < tireMinY_Car) tireMinY_Car = tp.aabb.minY
                }
                val hubUX = 0.5f * (tireMinX + tireMaxX)
                val hubUY = 0.5f * (tireMinY_U + tireMaxY_U)
                val hubUZ = 0.5f * (tireMinZ_U + tireMaxZ_U)
                measuredRadius = (0.5f * (tireMaxY_U - tireMinY_U)).coerceIn(0.28f, 0.42f)
                val groundDrop = if (tireMinY_Car > 0.001f && tireMinY_Car < 0.020f) tireMinY_Car else 0f
                mountX = hubUX * cosP - hubUY * sinP
                mountY = (hubUX * sinP + hubUY * cosP) - groundDrop
                mountZ = hubUZ
                invWheelRigid = floatArrayOf(
                    cosP, -sinP, 0f, 0f,
                    sinP,  cosP, 0f, 0f,
                    0f,    0f,   1f, 0f,
                    -hubUX, -hubUY, -hubUZ, 1f
                )
            }

            val mountSpec = WheelMountSpec(bucket.id, mountX, mountY, mountZ, measuredRadius)
            val mountNode = SceneNode("wheelMount_${bucket.id.name}").apply {
                setPosition(mountX, mountY, mountZ)
            }
            val knuckleNode = mountNode.addChild(SceneNode("knuckle_${bucket.id.name}")).apply {
                setRotationDeg(0f, 0f, exactCamberDeg)
            }
            val caliperNode = knuckleNode.addChild(SceneNode("caliper_${bucket.id.name}"))
            val spinNode = knuckleNode.addChild(SceneNode("wheelSpin_${bucket.id.name}"))
            val rotorNode = spinNode.addChild(SceneNode("rotor_${bucket.id.name}"))
            val rig = WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, exactCamberDeg)

            // Разделяем диск на полированную полку (r > 0.215 м) и серебристые спицы — строго концентрично вокруг точной ступицы!
            for ((rp, _) in bucket.rimPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(rp, invWheelRigid)
                val (lipPart, spokePart) = MeshGeometryUtils.splitPrimitiveByPredicate(c) { _, cy, cz ->
                    hypot(cy, cz) > 0.215f
                }
                if (lipPart != null) spinNode.addPart(IndexedMesh(lipPart.vertices, lipPart.indices), rimLipMat)
                if (spokePart != null) spinNode.addPart(IndexedMesh(spokePart.vertices, spokePart.indices), rimSpokeMat)
            }
            for ((tp, mat) in bucket.tirePrims) {
                val c = MeshGeometryUtils.bakeMatrix4(tp, invWheelRigid)
                rig.includeTire(c.vertices)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((rotP, mat) in bucket.rotorPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(rotP, invWheelRigid)
                rotorNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((cp, mat) in bucket.caliperPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(cp, invWheelRigid)
                caliperNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }

            return rig
        }

        private fun buildSupraMaterial(
            def: MaterialDef,
            glTexIds: IntArray,
            whiteTexId: Int,
            paintMrTexId: Int,
            paintNmTexId: Int
        ): MaterialRuntime {
            val bcTexId = resolveGpuTex(def.baseColorImageIndex, glTexIds)
            val hasTex = bcTexId != 0
            val texId = if (hasTex) bcTexId else whiteTexId
            val mrTexId = resolveGpuTex(def.metallicRoughnessImageIndex, glTexIds)
            val nmTexId = resolveGpuTex(def.normalImageIndex, glTexIds)
            val ocTexId = resolveGpuTex(def.occlusionImageIndex, glTexIds)
            val emTexId = resolveGpuTex(def.emissiveImageIndex, glTexIds)
            val ccRoughTexId = resolveGpuTex(def.clearcoatRoughnessImageIndex, glTexIds)
            val hasEmFactor = abs(def.emissive[0]) + abs(def.emissive[1]) + abs(def.emissive[2]) > 0.01f

            val lower = def.name.lowercase()
            val mat = MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = def.baseColor[3],
                metallic = def.metallic,
                roughness = def.roughness.coerceIn(0.06f, 0.98f),
                clearcoat = def.clearcoat,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = if (hasEmFactor) def.emissiveStrength else 0f,
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE),
                metallicRoughnessTexId = mrTexId,
                hasMetallicRoughnessTex = (mrTexId != 0),
                normalTexId = nmTexId,
                hasNormalTex = (nmTexId != 0),
                normalScale = def.normalScale,
                occlusionTexId = ocTexId,
                hasOcclusionTex = (ocTexId != 0),
                occlusionStrength = def.occlusionStrength,
                emissiveTexId = emTexId,
                hasEmissiveTex = (emTexId != 0),
                clearcoatRoughness = if (def.hasClearcoatExt) def.clearcoatRoughness.coerceIn(0.045f, 0.95f) else 0.08f,
                clearcoatRoughnessTexId = ccRoughTexId,
                hasClearcoatRoughnessTex = (ccRoughTexId != 0),
                clearcoatUvScaleX = def.clearcoatRoughnessUvScale?.getOrNull(0) ?: 1f,
                clearcoatUvScaleY = def.clearcoatRoughnessUvScale?.getOrNull(1) ?: 1f
            )

            when {
                lower == "paint" -> {
                    // Эталонный автолак (car_painting_shader) на глубоком Midnight Purple Supra MK4:
                    // высокий металлик (0.96) + карта микро-зерна roughness (~0.247) + normal map (scale 0.05) + Clearcoat (1.0 / 0.04)
                    mat.baseColor[0] = 0.24f; mat.baseColor[1] = 0.095f; mat.baseColor[2] = 0.42f
                    mat.metallic = 0.96f
                    if (paintMrTexId != 0) {
                        mat.metallicRoughnessTexId = paintMrTexId
                        mat.hasMetallicRoughnessTex = true
                        mat.roughness = 1.0f
                    } else {
                        mat.roughness = 0.247f
                    }
                    if (paintNmTexId != 0) {
                        mat.normalTexId = paintNmTexId
                        mat.hasNormalTex = true
                        mat.normalScale = 0.05f
                    }
                    mat.clearcoat = 1.0f
                    mat.clearcoatRoughness = 0.04f
                    mat.hasClearcoatRoughnessTex = false
                    mat.detailUvScale = 4.0f
                    mat.isCarPaint = true
                    mat.materialClass = 1
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower.startsWith("glassred") -> {
                    // Насыщенные рубиновые рассеиватели задних секций (яркость габарита/стопа управляется динамически через syncFromPhysics)
                    mat.baseColor[0] = 0.84f; mat.baseColor[1] = 0.038f; mat.baseColor[2] = 0.020f
                    mat.opacity = 0.88f; mat.metallic = 0.10f; mat.roughness = 0.12f; mat.clearcoat = 0.95f; mat.clearcoatRoughness = 0.045f
                    mat.emissiveColor[0] = 0.08f; mat.emissiveColor[1] = 0.004f; mat.emissiveColor[2] = 0.002f
                    mat.emissiveStrength = 1.0f; mat.materialClass = 5
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower.startsWith("glassamber") -> {
                    // Янтарные секции поворотников в задних фонарях
                    mat.baseColor[0] = 0.88f; mat.baseColor[1] = 0.30f; mat.baseColor[2] = 0.02f
                    mat.opacity = 0.85f; mat.metallic = 0.10f; mat.roughness = 0.14f; mat.clearcoat = 0.90f; mat.clearcoatRoughness = 0.05f
                    mat.emissiveColor[0] = 0.16f; mat.emissiveColor[1] = 0.055f; mat.emissiveColor[2] = 0.006f
                    mat.emissiveStrength = 1.0f; mat.materialClass = 5
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "lightd" -> {
                    // 3-й стоп-сигнал TrunkLight (основная оптика LIGHT_LightD_0 разделяется выше!)
                    mat.baseColor[0] = 0.88f; mat.baseColor[1] = 0.06f; mat.baseColor[2] = 0.03f
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.metallic = 0.10f; mat.roughness = 0.14f; mat.clearcoat = 0.92f; mat.clearcoatRoughness = 0.045f
                    mat.materialClass = 5
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "license" -> {
                    // Номер Supra: реальная карта нормалей (img[19]) + реальная карта свечения (img[18]) из GLB!
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.94f; mat.baseColor[2] = 0.94f
                    mat.metallic = 0.26f; mat.roughness = 0.26f; mat.clearcoat = 0.28f
                    mat.emissiveColor[0] = 0.92f; mat.emissiveColor[1] = 0.95f; mat.emissiveColor[2] = 1.0f
                    mat.emissiveStrength = if (mat.hasEmissiveTex) 0.55f else 0.20f
                }
                lower.startsWith("carbon") -> {
                    // Глянцевый карбоновый обвес (сплиттер, пороги, спойлер, диффузор) с читаемым плетением под глубоким лаком!
                    if (mat.hasTexture) {
                        mat.baseColor[0] = 1.65f; mat.baseColor[1] = 1.65f; mat.baseColor[2] = 1.72f
                    } else {
                        mat.baseColor[0] = max(0.08f, mat.baseColor[0])
                        mat.baseColor[1] = max(0.085f, mat.baseColor[1])
                        mat.baseColor[2] = max(0.095f, mat.baseColor[2])
                    }
                    mat.metallic = 0.18f; mat.roughness = 0.28f; mat.clearcoat = 0.88f; mat.clearcoatRoughness = 0.05f
                }
                lower == "enginea.002" -> {
                    // Двигатель 2JZ-GTE: сохраняем реальную normal map (img[9]) и металлический блеск
                    mat.metallic = 0.74f; mat.roughness = 0.26f
                    mat.clearcoat = if (def.hasClearcoatExt) def.clearcoat * 0.35f else 0.25f
                    mat.materialClass = 4
                }
                lower == "mirror" -> {
                    mat.baseColor[0] = 0.88f; mat.baseColor[1] = 0.90f; mat.baseColor[2] = 0.94f
                    mat.metallic = 0.96f; mat.roughness = 0.05f; mat.clearcoat = 0.30f
                    mat.materialClass = 4
                }
                lower == "badged" || lower == "manufacturerplated" -> {
                    // Эмблемы и шильдики: реальная normal map (img[3]) + высокий хром/металл
                    mat.metallic = 0.90f; mat.roughness = 0.14f; mat.clearcoat = 0.35f
                    mat.materialClass = 4
                }
                lower.startsWith("grille") || lower.contains("hood3bgrille") -> {
                    // Решётки радиатора и воздухозаборники: сатиновый чёрный пластик/сетка + реальные normal maps из GLB
                    mat.baseColor[0] = 0.14f; mat.baseColor[1] = 0.15f; mat.baseColor[2] = 0.17f
                    mat.metallic = 0.08f; mat.roughness = 0.50f; mat.clearcoat = 0.04f
                    mat.materialClass = 6
                }
                lower.startsWith("interior") -> {
                    // Салон Supra: реальная normal map (img[7]) + матовый пластик/алькантара без лишнего глянца
                    if (!mat.hasTexture) {
                        mat.baseColor[0] = 0.050f; mat.baseColor[1] = 0.052f; mat.baseColor[2] = 0.058f
                    }
                    mat.metallic = 0.0f; mat.roughness = 0.76f; mat.clearcoat = 0.0f
                    mat.materialClass = 6
                }
                lower.startsWith("base") || lower.startsWith("coloured") || lower.startsWith("material.") -> {
                    // Молдинги, уплотнители, рамки и пластиковый трим — чистый сатиновый диэлектрик (контраст с лаком кузова!)
                    if (!mat.hasTexture) {
                        mat.baseColor[0] = max(0.048f, mat.baseColor[0])
                        mat.baseColor[1] = max(0.050f, mat.baseColor[1])
                        mat.baseColor[2] = max(0.058f, mat.baseColor[2])
                    }
                    mat.metallic = 0.04f
                    mat.roughness = mat.roughness.coerceIn(0.46f, 0.78f)
                    mat.clearcoat = 0.06f
                    mat.materialClass = 6
                }
            }
            return mat
        }

        // =========================================================================
        // 3. DODGE CHALLENGER LB★PERFORMANCE (2015_dodge_challenger_lbperformance.glb)
        //    Author: Ddiaz Design (CC-BY-NC-SA-4.0)
        //    - Нормализация масштаба 100x (5.02м длина, 2.19м ширина LB, шины ровно на Y=0)
        //    - Точный 4-колёсный WheelRig по матрицам узлов 3DWheel Front/Rear L/R (0.00 мм биения!)
        //    - Отделение вращающихся тормозных дисков (rotorNode) от неподвижных красных суппортов (caliperNode)
        //    - Глубокий автолак Octane Red Metallic + эталонные карты car_paint_mr/normal + Clearcoat 1.0/0.04
        //    - Разделённые белые передние фары, фирменные задние стоп-сигналы, 3-й стоп и задний ход
        // =========================================================================
        private fun buildDodgeChallenger(
            assets: AssetManager,
            model: ModelAsset,
            texManager: TextureManager
        ): CarAssembly {
            val (glTexIds, baseOwned) = uploadUsedTextures(model, texManager)
            val (paintMrTexId, paintNmTexId, paintOwned) = loadCarPaintRefTextures(assets, texManager, baseOwned)

            // Загружаем индивидуальные текстуры детализации Challenger (номерной знак, LED-маска задних фонарей, карбон спойлера)
            // и регистрируем их в ownedTexIds для 100% восстановления после сворачивания приложения (EGL).
            fun loadOptTex(path: String, linear: Boolean): Int {
                return try {
                    val bytes = assets.open(path).use { it.readBytes() }
                    texManager.uploadEncodedImageOrZero(bytes, linearData = linear)
                } catch (_: Throwable) {
                    0
                }
            }
            val plateTexId = loadOptTex("textures/challenger_plate.png", linear = false)
            val tailLedTexId = loadOptTex("textures/challenger_tail_led.png", linear = false)
            val carbonTexId = loadOptTex("textures/carbon_weave.png", linear = false)
            val carbonNmTexId = loadOptTex("textures/carbon_weave_normal.webp", linear = true)
            val ownedList = ArrayList<Int>(paintOwned.size + 4)
            for (id in paintOwned) ownedList.add(id)
            for (extraId in intArrayOf(plateTexId, tailLedTexId, carbonTexId, carbonNmTexId)) {
                if (extraId != 0 && extraId != texManager.whiteTexId && extraId != texManager.blackTexId) {
                    ownedList.add(extraId)
                }
            }
            val ownedTexIds = ownedList.toIntArray()

            val runtimeMats = Array(model.materials.size) { idx ->
                buildChallengerMaterial(model.materials[idx], glTexIds, texManager.whiteTexId, paintMrTexId, paintNmTexId, plateTexId)
            }
            val fallbackMat = MaterialRuntime("challenger_fallback", texManager.whiteTexId, false)

            // Глянцевый тканый карбон 2x2 для заднего дактейл-спойлера LB★PERFORMANCE
            val challengerCarbonSpoilerMat = MaterialRuntime(
                name = "challenger_lb_carbon_spoiler",
                textureId = if (carbonTexId != 0) carbonTexId else texManager.whiteTexId,
                hasTexture = (carbonTexId != 0),
                baseColor = if (carbonTexId != 0) floatArrayOf(1.0f, 1.0f, 1.0f) else floatArrayOf(0.055f, 0.058f, 0.066f),
                opacity = 1f,
                metallic = 0.24f,
                roughness = 0.30f,
                clearcoat = 0.90f,
                clearcoatRoughness = 0.055f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = carbonNmTexId,
                hasNormalTex = (carbonNmTexId != 0),
                normalScale = 0.55f,
                materialClass = 6
            )

            // Выделенные материалы шины и тормозного диска (в GLB они делят один материал Wheel1A_3D)
            val wheelBaseDef = model.materials.firstOrNull { it.name.contains("Wheel1A_3D", ignoreCase = true) }
            val wheelTexId = if (wheelBaseDef != null) resolveGpuTex(wheelBaseDef.baseColorImageIndex, glTexIds) else 0
            val wheelNmId = if (wheelBaseDef != null) resolveGpuTex(wheelBaseDef.normalImageIndex, glTexIds) else 0

            val challengerTireMat = MaterialRuntime(
                name = "challenger_tire_rubber",
                textureId = if (wheelTexId != 0) wheelTexId else texManager.whiteTexId,
                hasTexture = (wheelTexId != 0),
                baseColor = floatArrayOf(0.38f, 0.38f, 0.41f),
                opacity = 1f,
                metallic = 0.0f,
                roughness = 0.88f,
                clearcoat = 0.0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = wheelNmId,
                hasNormalTex = (wheelNmId != 0),
                normalScale = 1.05f,
                materialClass = 3
            )
            val challengerRotorMat = MaterialRuntime(
                name = "challenger_brake_rotor_steel",
                textureId = if (wheelTexId != 0) wheelTexId else texManager.whiteTexId,
                hasTexture = (wheelTexId != 0),
                baseColor = floatArrayOf(1.26f, 1.30f, 1.38f),
                opacity = 1f,
                metallic = 0.92f,
                roughness = 0.22f,
                clearcoat = 0.22f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = wheelNmId,
                hasNormalTex = (wheelNmId != 0),
                normalScale = 0.95f,
                materialClass = 4
            )

            // Чистые материалы оптики Challenger (без паразитного красного свечения на передних колпаках!)
            val lightDef = model.materials.firstOrNull { it.name.equals("Light", ignoreCase = true) }
            val lightTexId = if (lightDef != null) resolveGpuTex(lightDef.baseColorImageIndex, glTexIds) else 0
            val lightNmId = if (lightDef != null) resolveGpuTex(lightDef.normalImageIndex, glTexIds) else 0

            val challengerHeadCoreMat = MaterialRuntime(
                name = "challenger_headlight_core",
                textureId = if (lightTexId != 0) lightTexId else texManager.whiteTexId,
                hasTexture = (lightTexId != 0),
                baseColor = floatArrayOf(0.96f, 0.98f, 1.0f),
                opacity = 1f,
                metallic = 0.25f,
                roughness = 0.12f,
                clearcoat = 0.94f,
                clearcoatRoughness = 0.04f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = lightNmId,
                hasNormalTex = (lightNmId != 0),
                normalScale = 0.65f,
                materialClass = 5
            )
            val challengerHeadLensMat = MaterialRuntime(
                name = "challenger_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.04f, 0.055f, 0.075f),
                opacity = 0.15f,
                metallic = 0.0f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.035f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 1
            )
            // Внешний LED-ореол и продольные трубки задних фонарей: глубокий рубин с текстурой LED-рёбер (0% плоского пятна!)
            val challengerLedHaloMat = MaterialRuntime(
                name = "challenger_taillight_led_halo",
                textureId = if (tailLedTexId != 0) tailLedTexId else texManager.whiteTexId,
                hasTexture = (tailLedTexId != 0),
                baseColor = floatArrayOf(0.32f, 0.014f, 0.010f),
                opacity = 1f,
                metallic = 0.20f,
                roughness = 0.16f,
                clearcoat = 0.95f,
                clearcoatRoughness = 0.04f,
                emissiveColor = floatArrayOf(0.10f, 0.003f, 0.002f),
                emissiveStrength = 1.0f,
                emissiveTexId = tailLedTexId,
                hasEmissiveTex = (tailLedTexId != 0),
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = lightNmId,
                hasNormalTex = (lightNmId != 0),
                normalScale = 0.90f,
                materialClass = 5
            )
            // Глубокие внутренние рифлёные секции стоп-сигналов: тёмный тонированный рефлектор на габаритах -> яркие LED-ячейки при тормозе!
            val challengerBrakeChamberMat = MaterialRuntime(
                name = "challenger_brake_chamber_3d",
                textureId = if (lightTexId != 0) lightTexId else texManager.whiteTexId,
                hasTexture = (lightTexId != 0),
                baseColor = floatArrayOf(0.14f, 0.012f, 0.012f),
                opacity = 1f,
                metallic = 0.72f,
                roughness = 0.22f,
                clearcoat = 0.88f,
                clearcoatRoughness = 0.05f,
                emissiveTexId = tailLedTexId,
                hasEmissiveTex = (tailLedTexId != 0),
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                normalTexId = lightNmId,
                hasNormalTex = (lightNmId != 0),
                normalScale = 1.45f,
                materialClass = 5
            )
            // 3-й стоп-сигнал в верхней части заднего стекла (загорается строго при торможении)
            val challengerThirdBrakeMat = MaterialRuntime(
                name = "challenger_third_brake_core",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.18f, 0.010f, 0.008f),
                opacity = 1f,
                metallic = 0.12f,
                roughness = 0.16f,
                clearcoat = 0.90f,
                clearcoatRoughness = 0.045f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )
            // Центральная чёрная глянцевая вставка под хромированными буквами D O D G E (никогда не превращается в белый прямоугольник!)
            val challengerDodgeCenterBezelMat = MaterialRuntime(
                name = "challenger_dodge_center_bezel",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.014f, 0.015f, 0.019f),
                opacity = 1f,
                metallic = 0.18f,
                roughness = 0.16f,
                clearcoat = 0.96f,
                clearcoatRoughness = 0.035f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 6
            )
            // Узкие боковые секции заднего хода по краям тёмной панели (за пределами букв DODGE)
            val challengerReverseSlitMat = MaterialRuntime(
                name = "challenger_reverse_slit",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.16f, 0.17f, 0.20f),
                opacity = 1f,
                metallic = 0.55f,
                roughness = 0.16f,
                clearcoat = 0.92f,
                clearcoatRoughness = 0.04f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )
            // Боковые габаритные маркеры на заднем бампере
            val challengerSideMarkerMat = MaterialRuntime(
                name = "challenger_rear_side_marker",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.42f, 0.02f, 0.01f),
                opacity = 1f,
                metallic = 0.15f,
                roughness = 0.16f,
                clearcoat = 0.92f,
                emissiveColor = floatArrayOf(0.45f, 0.012f, 0.005f),
                emissiveStrength = 1.0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )
            // Мягкая LED-подсветка заднего номерного знака
            val challengerPlateLampMat = MaterialRuntime(
                name = "challenger_plate_lamp",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.95f, 0.96f, 1.0f),
                opacity = 1f,
                metallic = 0.10f,
                roughness = 0.20f,
                clearcoat = 0.60f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 5
            )
            // Наружное тонированное стекло задних фонарей: 0% собственного свечения, чистый глянец, просвечивает всю 3D-оптику внутри!
            val challengerSmokedRubyGlassMat = MaterialRuntime(
                name = "challenger_smoked_ruby_glass",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.11f, 0.005f, 0.005f),
                opacity = 0.25f,
                metallic = 0.0f,
                roughness = 0.025f,
                clearcoat = 1.0f,
                clearcoatRoughness = 0.025f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true,
                materialClass = 2,
                transparentLayer = 1
            )

            // Column-major нормализация Challenger: scale 100x в метры + посадка шин ровно на Y=0 + центровка колесной базы по Z
            val normMat = floatArrayOf(
                CHALLENGER_SCALE, 0f, 0f, 0f,
                0f, CHALLENGER_SCALE, 0f, 0f,
                0f, 0f, CHALLENGER_SCALE, 0f,
                0f, CHALLENGER_SHIFT_Y, CHALLENGER_SHIFT_Z, 1f
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val brakeLightsGroup = rootNode.addChild(SceneNode("brakeLightsGroup"))
            val reverseLightsGroup = rootNode.addChild(SceneNode("reverseLightsGroup"))

            val corners = arrayOf(
                SupraWheelCorner(WheelId.FL, +CHALLENGER_FRONT_CAMBER_DEG),
                SupraWheelCorner(WheelId.FR, -CHALLENGER_FRONT_CAMBER_DEG),
                SupraWheelCorner(WheelId.RL, +CHALLENGER_REAR_CAMBER_DEG),
                SupraWheelCorner(WheelId.RR, -CHALLENGER_REAR_CAMBER_DEG)
            )

            // Сначала находим точные родительские матрицы узлов 3DWheel Front/Rear L/R для 0.00 мм биения колёс
            for (nd in model.nodes) {
                val u = nd.name.uppercase()
                val cid = when {
                    u == "3DWHEEL FRONT L" -> WheelId.FL
                    u == "3DWHEEL FRONT R" -> WheelId.FR
                    u == "3DWHEEL REAR L" -> WheelId.RL
                    u == "3DWHEEL REAR R" -> WheelId.RR
                    else -> null
                }
                if (cid != null) {
                    val wm = model.computeWorldMatrix(nd.index)
                    corners[cid.index].wheelCarM = MeshGeometryUtils.mulMat4(normMat, wm)
                }
            }

            fun findChallengerCorner(nodeIndex: Int): Pair<WheelId, Boolean>? {
                var cur = nodeIndex
                var guard = 0
                while (cur in model.nodes.indices && guard < 24) {
                    val u = model.nodes[cur].name.uppercase()
                    when {
                        u.contains("3DWHEEL FRONT L") -> return Pair(WheelId.FL, false)
                        u.contains("3DWHEEL FRONT R") -> return Pair(WheelId.FR, false)
                        u.contains("3DWHEEL REAR L") -> return Pair(WheelId.RL, false)
                        u.contains("3DWHEEL REAR R") -> return Pair(WheelId.RR, false)
                        u.contains("CALLIPER FRONT L") -> return Pair(WheelId.FL, true)
                        u.contains("CALLIPER FRONT R") -> return Pair(WheelId.FR, true)
                        u.contains("CALLIPER REAR L") -> return Pair(WheelId.RL, true)
                        u.contains("CALLIPER REAR R") -> return Pair(WheelId.RR, true)
                    }
                    cur = model.nodes[cur].parentIndex
                    guard++
                }
                return null
            }

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val worldM = model.computeWorldMatrix(nodeData.index)
                val carM = MeshGeometryUtils.mulMat4(normMat, worldM)
                val upper = nodeData.name.uppercase()

                // 1. Все 4 колеса, тормозные роторы и суппорты
                val wheelHit = findChallengerCorner(nodeData.index)
                if (wheelHit != null) {
                    val (wid, fromCaliperBranch) = wheelHit
                    val bucket = corners[wid.index]
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        if (fromCaliperBranch) {
                            // Внутри узлов Calliper лежат и тормозные диски (Wheel1A_3D), и неподвижные суппорты (phong4/CalliperBadge)
                            if (mat.name.contains("Wheel1A_3D", ignoreCase = true)) {
                                bucket.rotorPrims.add(Pair(baked, challengerRotorMat))
                            } else {
                                bucket.caliperPrims.add(Pair(baked, mat))
                            }
                        } else {
                            if (mat.name.contains("Wheel1A_3D", ignoreCase = true)) {
                                bucket.tirePrims.add(Pair(baked, challengerTireMat))
                            } else {
                                bucket.rimPrims.add(Pair(baked, mat))
                            }
                        }
                    }
                    continue
                }

                // 2. Внутренняя оптика (Light_0): хирургическое разделение по геометрии + UV на все реальные 3D-слои!
                if (upper.contains("_LIGHT_0")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val (frontAll, rearAll) = MeshGeometryUtils.splitPrimitiveByZ(baked, 0f)
                        if (frontAll != null) {
                            val (mainHead, lowFog) = MeshGeometryUtils.splitPrimitiveByPredicate(frontAll) { _, cy, _ -> cy > 0.48f }
                            if (mainHead != null) {
                                val hn = headlightsGroup.addChild(SceneNode("challenger_quad_headlights"))
                                hn.addPart(IndexedMesh(mainHead.vertices, mainHead.indices), challengerHeadCoreMat)
                            }
                            if (lowFog != null) {
                                val fn = headlightsGroup.addChild(SceneNode("challenger_front_fogs"))
                                fn.addPart(IndexedMesh(lowFog.vertices, lowFog.indices), challengerHeadCoreMat)
                            }
                        }
                        if (rearAll != null) {
                            val (thirdBrake, r1) = MeshGeometryUtils.splitPrimitiveByPredicate(rearAll) { _, cy, _ -> cy > 1.05f }
                            if (thirdBrake != null) {
                                val bn = brakeLightsGroup.addChild(SceneNode("challenger_third_brake"))
                                bn.addPart(IndexedMesh(thirdBrake.vertices, thirdBrake.indices), challengerThirdBrakeMat)
                            }
                            if (r1 != null) {
                                val (lowParts, barAll) = MeshGeometryUtils.splitPrimitiveByPredicate(r1) { _, cy, _ -> cy < 0.58f }
                                if (lowParts != null) {
                                    val (plateLamp, sideMarkers) = MeshGeometryUtils.splitPrimitiveByPredicate(lowParts) { cx, _, _ -> abs(cx) < 0.15f }
                                    if (plateLamp != null) {
                                        val pn = headlightsGroup.addChild(SceneNode("challenger_plate_lamp"))
                                        pn.addPart(IndexedMesh(plateLamp.vertices, plateLamp.indices), challengerPlateLampMat)
                                    }
                                    if (sideMarkers != null) {
                                        val sn = chassisGroup.addChild(SceneNode("challenger_rear_side_markers"))
                                        sn.addPart(IndexedMesh(sideMarkers.vertices, sideMarkers.indices), challengerSideMarkerMat)
                                    }
                                }
                                if (barAll != null) {
                                    // Отделяем центральную чёрную панель за буквами DODGE + узкие боковые щели заднего хода
                                    val (centerPanel, opticsAll) = MeshGeometryUtils.splitPrimitiveByUvPredicate(barAll) { cx, cy, _, _, cv ->
                                        abs(cx) <= 0.205f && cy > 0.800f && cy < 0.860f && cv > 0.78f
                                    }
                                    if (centerPanel != null) {
                                        val (revSlits, blackBezel) = MeshGeometryUtils.splitPrimitiveByPredicate(centerPanel) { cx, cy, _ ->
                                            abs(cx) > 0.184f && cy > 0.812f && cy < 0.848f
                                        }
                                        if (blackBezel != null) {
                                            val bz = chassisGroup.addChild(SceneNode("challenger_dodge_black_bezel"))
                                            bz.addPart(IndexedMesh(blackBezel.vertices, blackBezel.indices), challengerDodgeCenterBezelMat)
                                        }
                                        if (revSlits != null) {
                                            val rv = reverseLightsGroup.addChild(SceneNode("challenger_reverse_slits"))
                                            rv.addPart(IndexedMesh(revSlits.vertices, revSlits.indices), challengerReverseSlitMat)
                                        }
                                    }
                                    if (opticsAll != null) {
                                        // Внешний LED-контур и верхняя/нижняя полосы (UV_v > 0.72) vs глубокие рифлёные секции стоп-сигнала (UV_v <= 0.72)
                                        val (ledHaloBars, deepBrakeChambers) = MeshGeometryUtils.splitPrimitiveByUvPredicate(opticsAll) { _, _, _, _, cv ->
                                            cv > 0.72f
                                        }
                                        if (ledHaloBars != null) {
                                            val tn = taillightsGroup.addChild(SceneNode("challenger_taillights_led_halo"))
                                            tn.addPart(IndexedMesh(ledHaloBars.vertices, ledHaloBars.indices), challengerLedHaloMat)
                                        }
                                        if (deepBrakeChambers != null) {
                                            val bk = brakeLightsGroup.addChild(SceneNode("challenger_brake_chambers_3d"))
                                            bk.addPart(IndexedMesh(deepBrakeChambers.vertices, deepBrakeChambers.indices), challengerBrakeChamberMat)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    continue
                }

                // 3. Передние прозрачные стёкла фар (Lgith_Glass_N) — чистый прозрачный поликарбонат без красной подсветки
                if (upper.contains("LGITH_GLASS_N")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val ln = headlightsGroup.addChild(SceneNode("challenger_headlight_lens"))
                        ln.addPart(IndexedMesh(baked.vertices, baked.indices), challengerHeadLensMat)
                    }
                    continue
                }

                // 4. Прозрачные стёкла ПТФ спереди и центральной рамки DODGE сзади (Light_Glass — без засвета белым!)
                if (upper.contains("_LIGHT_GLASS_0")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val (frontLens, rearLens) = MeshGeometryUtils.splitPrimitiveByZ(baked, 0f)
                        if (frontLens != null) {
                            val fn = headlightsGroup.addChild(SceneNode("challenger_headlight_lens_fog"))
                            fn.addPart(IndexedMesh(frontLens.vertices, frontLens.indices), challengerHeadLensMat)
                        }
                        if (rearLens != null) {
                            // Чистое глянцевое стекло поверх чёрной панели DODGE (в chassisGroup, никогда не светится белым прямоугольником!)
                            val rn = chassisGroup.addChild(SceneNode("challenger_center_glass_cover"))
                            rn.addPart(IndexedMesh(rearLens.vertices, rearLens.indices), challengerHeadLensMat)
                        }
                    }
                    continue
                }

                // 5. Наружное тонированное стекло задних фонарей (red_glass -> в chassisGroup БЕЗ плоского свечения!)
                if (upper.contains("_RED_GLASS_0")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val gn = chassisGroup.addChild(SceneNode("challenger_smoked_taillight_glass"))
                        gn.addPart(IndexedMesh(baked.vertices, baked.indices), challengerSmokedRubyGlassMat)
                    }
                    continue
                }

                // 5b. Дактейл-спойлер LB★PERFORMANCE (верхняя задняя часть CarPAint_Plastic) -> глянцевый карбон 2x2!
                if (upper.contains("CARPAINT_PLASTIC_0")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val (spoilerPart, trimRest) = MeshGeometryUtils.splitPrimitiveByPredicate(baked) { _, cy, cz ->
                            cy > 0.85f && cz < -2.15f
                        }
                        if (spoilerPart != null) {
                            val spn = chassisGroup.addChild(SceneNode("challenger_lb_carbon_spoiler"))
                            spn.addPart(IndexedMesh(spoilerPart.vertices, spoilerPart.indices), challengerCarbonSpoilerMat)
                        }
                        if (trimRest != null) {
                            val trn = chassisGroup.addChild(SceneNode(nodeData.name))
                            trn.addPart(IndexedMesh(trimRest.vertices, trimRest.indices), mat)
                        }
                    }
                    continue
                }

                // 6. Все остальные узлы кузова, стёкол, салона, хрома, решёток, шильдиков и выхлопа
                val sceneNode = chassisGroup.addChild(SceneNode(nodeData.name))
                for (prim in nodeData.primitives) {
                    val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                    val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                    sceneNode.addPart(IndexedMesh(baked.vertices, baked.indices), mat)
                }
            }

            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в 2015_dodge_challenger_lbperformance.glb")
                }
                buildChallengerWheelRig(bucket).also { rootNode.addChild(it.mountNode) }
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(96)
            val transparentList = ArrayList<DrawItem>(24)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                carId = CarId.DODGE_CHALLENGER,
                rimMaterial = runtimeMats.first { it.name.equals("rim_c1", true) },
                caliperMaterial = runtimeMats.first { it.name.equals("phong4", true) },
                cabinMaterial = runtimeMats.first { it.name.equals("windwos", true) },
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
                brakeLightsGroup = brakeLightsGroup,
                reverseLightsGroup = reverseLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList,
                ownedTexIds = ownedTexIds
            )
        }

        private fun buildChallengerWheelRig(bucket: SupraWheelCorner): WheelRig {
            val wm = bucket.wheelCarM
            val invWheelRigid: FloatArray
            val mountX: Float
            val mountY: Float
            val mountZ: Float
            val exactCamberDeg: Float
            val measuredRadius: Float

            if (wm != null) {
                val hubX = wm[12]
                val hubY = wm[13]
                val hubZ = wm[14]

                var exX = wm[0]
                var exY = wm[1]
                var exZ = wm[2]
                val exLen = max(1e-6f, sqrt(exX * exX + exY * exY + exZ * exZ))
                exX /= exLen; exY /= exLen; exZ /= exLen
                if (exX < 0f) {
                    exX = -exX; exY = -exY; exZ = -exZ
                }

                val ezLen = max(1e-6f, hypot(exX, exZ))
                val ezX = -exZ / ezLen
                val ezY = 0f
                val ezZ = exX / ezLen

                val eyX = ezY * exZ - ezZ * exY
                val eyY = ezZ * exX - ezX * exZ
                val eyZ = ezX * exY - ezY * exX

                // Выпрямляем колесо по точной оси GLB (0.00 мм биения), а на стойку knuckleNode задаём дрифт-развал Drift Spec (-5.5° / -2.0°)
                exactCamberDeg = bucket.camberDeg
                val camRad = Math.toRadians(exactCamberDeg.toDouble())
                val cosC = cos(camRad).toFloat()
                val sinC = sin(camRad).toFloat()

                val tx = -(exX * hubX + exY * hubY + exZ * hubZ)
                val ty = -(eyX * hubX + eyY * hubY + eyZ * hubZ)
                val tz = -(ezX * hubX + ezY * hubY + ezZ * hubZ)
                invWheelRigid = floatArrayOf(
                    exX, eyX, ezX, 0f,
                    exY, eyY, ezY, 0f,
                    exZ, eyZ, ezZ, 0f,
                    tx,  ty,  tz,  1f
                )

                var tireMinY_L = Float.POSITIVE_INFINITY
                var tireMaxY_L = Float.NEGATIVE_INFINITY
                var newMinY_Car = Float.POSITIVE_INFINITY
                for ((tp, _) in bucket.tirePrims) {
                    val u = MeshGeometryUtils.bakeMatrix4(tp, invWheelRigid)
                    if (u.aabb.minY < tireMinY_L) tireMinY_L = u.aabb.minY
                    if (u.aabb.maxY > tireMaxY_L) tireMaxY_L = u.aabb.maxY
                    // Точный расчёт нижней кромки шины после применения дрифт-развала exactCamberDeg
                    var vi = 0
                    while (vi + 2 < u.vertices.size) {
                        val lx = u.vertices[vi]
                        val ly = u.vertices[vi + 1]
                        val wy = hubY + lx * sinC + ly * cosC
                        if (wy < newMinY_Car) newMinY_Car = wy
                        vi += 8
                    }
                }
                measuredRadius = (0.5f * (tireMaxY_L - tireMinY_L)).coerceIn(0.30f, 0.42f)
                val groundDrop = if (newMinY_Car > -0.025f && newMinY_Car < 0.025f) newMinY_Car else 0f
                mountX = hubX
                mountY = hubY - groundDrop
                mountZ = hubZ
            } else {
                exactCamberDeg = bucket.camberDeg
                val unTiltDeg = -exactCamberDeg
                val radPos = Math.toRadians(exactCamberDeg.toDouble())
                val cosP = cos(radPos).toFloat()
                val sinP = sin(radPos).toFloat()
                var tireMinX = Float.POSITIVE_INFINITY; var tireMaxX = Float.NEGATIVE_INFINITY
                var tireMinY_U = Float.POSITIVE_INFINITY; var tireMaxY_U = Float.NEGATIVE_INFINITY
                var tireMinZ_U = Float.POSITIVE_INFINITY; var tireMaxZ_U = Float.NEGATIVE_INFINITY
                for ((tp, _) in bucket.tirePrims) {
                    val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, 0f, unTiltDeg, 0f, 0f, 0f)
                    if (u.aabb.minX < tireMinX) tireMinX = u.aabb.minX
                    if (u.aabb.maxX > tireMaxX) tireMaxX = u.aabb.maxX
                    if (u.aabb.minY < tireMinY_U) tireMinY_U = u.aabb.minY
                    if (u.aabb.maxY > tireMaxY_U) tireMaxY_U = u.aabb.maxY
                    if (u.aabb.minZ < tireMinZ_U) tireMinZ_U = u.aabb.minZ
                    if (u.aabb.maxZ > tireMaxZ_U) tireMaxZ_U = u.aabb.maxZ
                }
                val hubUX = 0.5f * (tireMinX + tireMaxX)
                val hubUY = 0.5f * (tireMinY_U + tireMaxY_U)
                val hubUZ = 0.5f * (tireMinZ_U + tireMaxZ_U)
                measuredRadius = (0.5f * (tireMaxY_U - tireMinY_U)).coerceIn(0.30f, 0.42f)
                mountX = hubUX * cosP - hubUY * sinP
                mountY = hubUX * sinP + hubUY * cosP
                mountZ = hubUZ
                invWheelRigid = floatArrayOf(
                    cosP, -sinP, 0f, 0f,
                    sinP,  cosP, 0f, 0f,
                    0f,    0f,   1f, 0f,
                    -hubUX, -hubUY, -hubUZ, 1f
                )
            }

            val mountSpec = WheelMountSpec(bucket.id, mountX, mountY, mountZ, measuredRadius)
            val mountNode = SceneNode("wheelMount_${bucket.id.name}").apply {
                setPosition(mountX, mountY, mountZ)
            }
            val knuckleNode = mountNode.addChild(SceneNode("knuckle_${bucket.id.name}")).apply {
                setRotationDeg(0f, 0f, exactCamberDeg)
            }
            val caliperNode = knuckleNode.addChild(SceneNode("caliper_${bucket.id.name}"))
            val spinNode = knuckleNode.addChild(SceneNode("wheelSpin_${bucket.id.name}"))
            val rotorNode = spinNode.addChild(SceneNode("rotor_${bucket.id.name}"))
            val rig = WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, exactCamberDeg)

            for ((rp, mat) in bucket.rimPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(rp, invWheelRigid)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((tp, mat) in bucket.tirePrims) {
                val c = MeshGeometryUtils.bakeMatrix4(tp, invWheelRigid)
                rig.includeTire(c.vertices)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((rotP, mat) in bucket.rotorPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(rotP, invWheelRigid)
                rotorNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((cp, mat) in bucket.caliperPrims) {
                val c = MeshGeometryUtils.bakeMatrix4(cp, invWheelRigid)
                caliperNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }

            return rig
        }

        private fun buildChallengerMaterial(
            def: MaterialDef,
            glTexIds: IntArray,
            whiteTexId: Int,
            paintMrTexId: Int,
            paintNmTexId: Int,
            plateTexId: Int
        ): MaterialRuntime {
            val bcTexId = resolveGpuTex(def.baseColorImageIndex, glTexIds)
            val hasTex = bcTexId != 0
            val texId = if (hasTex) bcTexId else whiteTexId
            val mrTexId = resolveGpuTex(def.metallicRoughnessImageIndex, glTexIds)
            val nmTexId = resolveGpuTex(def.normalImageIndex, glTexIds)
            val ocTexId = resolveGpuTex(def.occlusionImageIndex, glTexIds)
            val emTexId = resolveGpuTex(def.emissiveImageIndex, glTexIds)
            val ccRoughTexId = resolveGpuTex(def.clearcoatRoughnessImageIndex, glTexIds)
            val hasEmFactor = abs(def.emissive[0]) + abs(def.emissive[1]) + abs(def.emissive[2]) > 0.01f

            val lower = def.name.lowercase()
            val mat = MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = def.baseColor[3],
                metallic = def.metallic,
                roughness = def.roughness.coerceIn(0.05f, 0.98f),
                clearcoat = def.clearcoat,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = if (hasEmFactor) def.emissiveStrength else 0f,
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE),
                metallicRoughnessTexId = mrTexId,
                hasMetallicRoughnessTex = (mrTexId != 0),
                normalTexId = nmTexId,
                hasNormalTex = (nmTexId != 0),
                normalScale = def.normalScale,
                occlusionTexId = ocTexId,
                hasOcclusionTex = (ocTexId != 0),
                occlusionStrength = def.occlusionStrength,
                emissiveTexId = emTexId,
                hasEmissiveTex = (emTexId != 0),
                clearcoatRoughness = if (def.hasClearcoatExt) def.clearcoatRoughness.coerceIn(0.045f, 0.95f) else 0.08f,
                clearcoatRoughnessTexId = ccRoughTexId,
                hasClearcoatRoughnessTex = (ccRoughTexId != 0),
                clearcoatUvScaleX = def.clearcoatRoughnessUvScale?.getOrNull(0) ?: 1f,
                clearcoatUvScaleY = def.clearcoatRoughnessUvScale?.getOrNull(1) ?: 1f
            )

            when {
                lower == "carpaint" || lower == "carpaint_n" -> {
                    // Глубокий Pitch-Black Obsidian Metallic (оригинальный чёрный цвет LB★PERFORMANCE Challenger)
                    // + эталонные карты металлика car_paint_mr/normal + зеркальный керамический Clearcoat 1.0 / 0.024
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.009f; mat.baseColor[1] = 0.010f; mat.baseColor[2] = 0.015f
                    mat.metallic = 0.96f
                    if (paintMrTexId != 0) {
                        mat.metallicRoughnessTexId = paintMrTexId
                        mat.hasMetallicRoughnessTex = true
                        mat.roughness = 1.0f
                    } else {
                        mat.roughness = 0.247f
                    }
                    if (paintNmTexId != 0) {
                        mat.normalTexId = paintNmTexId
                        mat.hasNormalTex = true
                        mat.normalScale = 0.055f
                    }
                    mat.clearcoat = 1.0f
                    mat.clearcoatRoughness = 0.024f
                    mat.hasClearcoatRoughnessTex = false
                    mat.detailUvScale = 4.0f
                    mat.isCarPaint = true
                    mat.materialClass = 1
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "windwos" -> {
                    // Кристальные тонированные стёкла кабины Challenger (высокий глянец снаружи, чистый обзор изнутри в 1-м лице)
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.005f; mat.baseColor[1] = 0.009f; mat.baseColor[2] = 0.015f
                    mat.opacity = 0.58f; mat.metallic = 0.0f; mat.roughness = 0.025f
                    mat.clearcoat = 1.0f; mat.clearcoatRoughness = 0.025f
                    mat.materialClass = 2
                    mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                    mat.transparentLayer = 0
                }
                lower == "glass_surr" -> {
                    // Глянцевая чёрная окантовка стёкол и стоек
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.022f; mat.baseColor[1] = 0.024f; mat.baseColor[2] = 0.028f
                    mat.metallic = 0.04f; mat.roughness = 0.16f; mat.clearcoat = 0.85f; mat.clearcoatRoughness = 0.05f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "carpaint_plastic" || lower == "carpaint_trim" || lower == "plastic_r" || lower == "plastic_s" -> {
                    // Сатиново-графитовый обвес LB★PERFORMANCE, диффузор и окантовка фонарей (чёткий контраст с чёрным глянцем кузова!)
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.056f; mat.baseColor[1] = 0.060f; mat.baseColor[2] = 0.070f
                    mat.metallic = 0.28f
                    mat.roughness = if (lower == "plastic_s") 0.24f else 0.30f
                    mat.clearcoat = if (lower == "plastic_s") 0.56f else 0.44f
                    mat.clearcoatRoughness = 0.09f
                    mat.materialClass = 6
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "chrome" -> {
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.94f; mat.baseColor[2] = 0.98f
                    mat.metallic = 0.98f; mat.roughness = 0.07f; mat.clearcoat = 0.38f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "niquel" -> {
                    // Четверные патрубки выхлопа Challenger — зеркальная полированная нержавеющая сталь
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.94f; mat.baseColor[1] = 0.96f; mat.baseColor[2] = 1.00f
                    mat.metallic = 0.98f; mat.roughness = 0.09f; mat.clearcoat = 0.36f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "mirror" -> {
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.90f; mat.baseColor[1] = 0.92f; mat.baseColor[2] = 0.96f
                    mat.metallic = 0.96f; mat.roughness = 0.05f; mat.clearcoat = 0.35f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "black_metal_rim" -> {
                    // Зеркальная полированная полка кованых дисков LB (чётко ловит огни эстакады!)
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.90f; mat.baseColor[1] = 0.92f; mat.baseColor[2] = 0.96f
                    mat.metallic = 0.98f; mat.roughness = 0.07f; mat.clearcoat = 0.45f; mat.clearcoatRoughness = 0.04f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "rim_c1" -> {
                    // Кованый центр и спицы дисков LB (титаново-графитовый сплав с чётким металлическим рельефом)
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.26f; mat.baseColor[1] = 0.28f; mat.baseColor[2] = 0.32f
                    mat.metallic = 0.90f; mat.roughness = 0.19f; mat.clearcoat = 0.35f; mat.clearcoatRoughness = 0.05f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "rimb" -> {
                    // Центральный колпачок/наклейка диска с альфа-вырезом
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.78f; mat.roughness = 0.22f; mat.clearcoat = 0.40f
                    mat.alphaMode = AlphaMode.MASK; mat.alphaCutoff = 0.35f; mat.ignoreTextureAlpha = false
                    mat.materialClass = 4
                }
                lower == "phong4" -> {
                    // Суппорты Brembo (яркий гоночный красный глянец под лаком + нормал-мапа и AO из GLB)
                    mat.baseColor[0] = 1.65f; mat.baseColor[1] = 0.16f; mat.baseColor[2] = 0.12f
                    mat.metallic = 0.48f; mat.roughness = 0.20f; mat.clearcoat = 0.94f; mat.clearcoatRoughness = 0.045f
                    mat.occlusionStrength = 0.42f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower.contains("calliperscalliperba") -> {
                    // Логотип на суппорте (альфа-маска)
                    mat.baseColor[0] = 0.96f; mat.baseColor[1] = 0.96f; mat.baseColor[2] = 0.98f
                    mat.metallic = 0.35f; mat.roughness = 0.32f; mat.clearcoat = 0.45f
                    mat.alphaMode = AlphaMode.MASK; mat.alphaCutoff = 0.35f; mat.ignoreTextureAlpha = false
                }
                lower == "badges" -> {
                    // Яркие хромированные буквы D O D G E, шильдики SRT и клёпки расширителей LB★PERFORMANCE
                    mat.baseColor[0] = 1.42f; mat.baseColor[1] = 1.44f; mat.baseColor[2] = 1.50f
                    mat.metallic = 0.96f; mat.roughness = 0.11f; mat.clearcoat = 0.42f
                    mat.alphaMode = AlphaMode.MASK; mat.alphaCutoff = 0.35f; mat.ignoreTextureAlpha = false
                    mat.materialClass = 4
                }
                lower == "grille_a" -> {
                    // Решётка радиатора с альфа-вырезом и картой нормалей
                    mat.baseColor[0] = 0.55f; mat.baseColor[1] = 0.56f; mat.baseColor[2] = 0.60f
                    mat.metallic = 0.12f; mat.roughness = 0.48f; mat.clearcoat = 0.06f
                    mat.alphaMode = AlphaMode.MASK; mat.alphaCutoff = 0.35f; mat.ignoreTextureAlpha = false
                    mat.materialClass = 6
                }
                lower == "chassis" -> {
                    // Днище, подкрылки и арки: альфа-маска для вырезов, но непрозрачная запись в Z-буфер!
                    mat.baseColor[0] = 0.90f; mat.baseColor[1] = 0.90f; mat.baseColor[2] = 0.94f
                    mat.metallic = 0.18f; mat.roughness = 0.72f; mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.MASK; mat.alphaCutoff = 0.30f; mat.ignoreTextureAlpha = false
                    mat.materialClass = 6
                }
                lower == "inerior" -> {
                    // Салон Challenger: мягкая кожа/пластик + деликатная подсветка приборной панели из GLB
                    mat.baseColor[0] = 0.95f; mat.baseColor[1] = 0.95f; mat.baseColor[2] = 0.98f
                    mat.metallic = 0.08f; mat.roughness = 0.68f; mat.clearcoat = 0.05f
                    mat.emissiveColor[0] = 0.85f; mat.emissiveColor[1] = 0.92f; mat.emissiveColor[2] = 1.0f
                    mat.emissiveStrength = if (mat.hasEmissiveTex) 0.42f else 0f
                    mat.materialClass = 6
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "engine" -> {
                    mat.metallic = 0.74f; mat.roughness = 0.30f; mat.clearcoat = 0.20f
                    mat.materialClass = 4
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "plate" -> {
                    // Детализированный металлический номерной знак TOKYO • SHUTOKU LB 707 (вместо пустого серого прямоугольника!)
                    if (plateTexId != 0) {
                        mat.hasTexture = true; mat.textureId = plateTexId
                        mat.baseColor[0] = 1.05f; mat.baseColor[1] = 1.05f; mat.baseColor[2] = 1.08f
                    } else {
                        mat.hasTexture = false; mat.textureId = whiteTexId
                        mat.baseColor[0] = 0.10f; mat.baseColor[1] = 0.11f; mat.baseColor[2] = 0.14f
                    }
                    mat.metallic = 0.32f; mat.roughness = 0.26f; mat.clearcoat = 0.58f; mat.clearcoatRoughness = 0.08f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "orange_glass" -> {
                    // Передние боковые янтарные габариты
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.36f; mat.baseColor[2] = 0.02f
                    mat.opacity = 0.82f; mat.metallic = 0.05f; mat.roughness = 0.10f; mat.clearcoat = 0.95f
                    mat.emissiveColor[0] = 0.38f; mat.emissiveColor[1] = 0.14f; mat.emissiveColor[2] = 0.01f
                    mat.emissiveStrength = 1.0f
                    mat.materialClass = 5
                    mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                    mat.transparentLayer = 1
                }
            }
            return mat
        }
    }
}

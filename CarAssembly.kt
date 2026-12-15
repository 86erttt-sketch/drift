package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class WheelRig(
    val id: WheelId,
    val mountSpec: WheelMountSpec,
    val mountNode: SceneNode,
    val knuckleNode: SceneNode,
    val caliperNode: SceneNode,
    val spinNode: SceneNode,
    val rotorNode: SceneNode,
    val staticCamberDeg: Float
)

/**
 * Иерархическая 3D-сборка автомобилей Shutoku Drift (2 полноценные модели без старых заглушек):
 * 1. Nissan Skyline GT-R R34 V-Spec II (skyline_r34.glb) — полностью восстановленная исходная реализация
 *    с оригинальными материалами, текстурами, развалом ±5.0°, суппортами Brembo и оптикой R34.
 * 2. Mazda RX-7 FD3S (mazda_rx-7.glb) — отдельный второй автомобиль с полной 6-уровневой иерархией GLB,
 *    ориентацией +Z, посадкой Y = 0.000, 4 колёсами, исправленными спицами диска и калиброванными материалами.
 */
class CarAssembly private constructor(
    val carId: CarId,
    val rootNode: SceneNode,
    val chassisGroup: SceneNode,
    val headlightsGroup: SceneNode,
    val taillightsGroup: SceneNode,
    val reverseLightsGroup: SceneNode,
    val wheelRigs: Array<WheelRig>,
    val opaqueDrawList: List<DrawItem>,
    val transparentDrawList: List<DrawItem>,
    private val ownedTexIds: IntArray
) {
    val wheelMounts: List<WheelMountSpec> = wheelRigs.map { it.mountSpec }

    fun syncFromPhysics(
        vehicle: VehiclePhysics,
        braking: Boolean,
        reversing: Boolean = false,
        headlightsOn: Boolean = true,
        dt: Float = 0.016f
    ) {
        // 1. Положение и ориентация кузова напрямую из 6-DOF физического солвера
        rootNode.setPosition(vehicle.x, vehicle.y, vehicle.z)
        rootNode.setRotationDeg(
            Math.toDegrees(vehicle.pitch.toDouble()).toFloat(),
            Math.toDegrees(vehicle.yaw.toDouble()).toFloat(),
            Math.toDegrees(vehicle.roll.toDouble()).toFloat()
        )

        // 2. Все 4 колеса: вертикальный ход подвески + поворот передних колёс + концентричное вращение
        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val ws = vehicle.wheels[i]
            val steerDeg = Math.toDegrees(ws.steerAngle.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(ws.spinAngle.toDouble()).toFloat()

            rig.knuckleNode.setPosition(0f, ws.suspensionOffsetY, 0f)
            rig.knuckleNode.setRotationDeg(0f, steerDeg, rig.staticCamberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }

        // 3. Индивидуальная динамическая оптика каждой модели
        if (carId == CarId.SKYLINE_R34) {
            val headLevel = if (headlightsOn) 2.25f else 0.0f
            setGroupEmissive(headlightsGroup, headLevel, 0.94f, 0.97f, 1.0f)

            val tailLevel = when {
                braking -> 2.85f
                headlightsOn -> 1.12f
                else -> 0.0f
            }
            setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.042f, 0.018f)

            val revLevel = if (reversing) 1.85f else 0.0f
            setGroupEmissive(reverseLightsGroup, revLevel, 0.96f, 0.95f, 0.90f)
        } else {
            val headLevel = if (headlightsOn) 1.65f else 0.0f
            setGroupEmissive(headlightsGroup, headLevel, 0.94f, 0.97f, 1.0f)

            val tailLevel = when {
                braking -> 2.35f
                headlightsOn -> 0.92f
                else -> 0.0f
            }
            val tailR = if (reversing) 0.96f else 1.0f
            val tailG = if (reversing) 0.88f else 0.045f
            val tailB = if (reversing) 0.78f else 0.018f
            setGroupEmissive(taillightsGroup, tailLevel, tailR, tailG, tailB)
        }

        // 4. Обновляем мировые матрицы иерархии без аллокаций
        rootNode.updateWorldMatrices(null, false)
    }

    private fun setGroupEmissive(group: SceneNode, boost: Float, r: Float, g: Float, b: Float) {
        group.emissiveBoost = boost
        group.emissiveBoostColor[0] = r
        group.emissiveBoostColor[1] = g
        group.emissiveBoostColor[2] = b
        for (i in 0 until group.children.size) {
            val ch = group.children[i]
            val upper = ch.name.uppercase()
            val scale = when {
                upper.contains("GLASSLIGHT") -> 0.08f
                upper.contains("WHITE_LIGHT") -> 0.82f
                else -> 1.0f
            }
            ch.emissiveBoost = boost * scale
            ch.emissiveBoostColor[0] = r
            ch.emissiveBoostColor[1] = g
            ch.emissiveBoostColor[2] = b
        }
    }

    fun release(texManager: TextureManager? = null) {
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

    private class Rx7WheelCorner(val id: WheelId) {
        val rimPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(4)
        val tirePrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
    }

    companion object {
        // Исходные проверенные константы посадки Nissan Skyline GT-R R34 V-Spec II
        private const val SKYLINE_GROUND_SHIFT_Y = 0.0180f
        private const val SKYLINE_BAKED_CAMBER_DEG = 5.0f

        // Точные измеренные константы нормализации Mazda RX-7 FD3S (mazda_rx-7.glb)
        private const val RX7_RAW_CENTER_X = -3.4340f
        private const val RX7_RAW_CENTER_Z = -0.3340f
        private const val RX7_RAW_MIN_Y = -0.0872f

        fun load(
            assets: AssetManager,
            texManager: TextureManager,
            spec: CarSpec = CarCatalog.SKYLINE_R34
        ): CarAssembly {
            val assetPath = findModelPath(assets, spec.assetPaths)
            val model = ModelLoaderRegistry.load(assets, assetPath)
            return when (spec.id) {
                CarId.SKYLINE_R34 -> buildSkylineR34(model, texManager)
                CarId.MAZDA_RX7 -> buildMazdaRx7(model, texManager)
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
            val usedImageIndices = HashSet<Int>()
            for (m in model.materials) {
                if (m.baseColorImageIndex in model.images.indices) {
                    usedImageIndices.add(m.baseColorImageIndex)
                }
            }
            val ownedList = ArrayList<Int>(usedImageIndices.size)
            val glTexIds = IntArray(model.images.size) { idx ->
                if (idx in usedImageIndices) {
                    val tid = texManager.uploadEncodedImage(model.images[idx].bytes)
                    if (tid != texManager.whiteTexId && tid != texManager.blackTexId) {
                        ownedList.add(tid)
                    }
                    tid
                } else {
                    texManager.whiteTexId
                }
            }
            return Pair(glTexIds, ownedList.toIntArray())
        }

        // =========================================================================
        // 1. NISSAN SKYLINE GT-R R34 V-SPEC II (100% восстановленная исходная реализация)
        // =========================================================================
        private fun buildSkylineR34(model: ModelAsset, texManager: TextureManager): CarAssembly {
            val (glTexIds, ownedTexIds) = uploadUsedTextures(model, texManager)
            val runtimeMats = Array(model.materials.size) { idx ->
                buildSkylineMaterial(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("fallback", texManager.whiteTexId, false)

            val headlightLensMat = MaterialRuntime(
                name = "r34_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.80f, 0.88f, 0.96f),
                opacity = 0.24f,
                metallic = 0.06f,
                roughness = 0.04f,
                clearcoat = 0.95f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val detailsMat = runtimeMats.firstOrNull { it.name.lowercase().contains("initialshadinggroup") }
            val caliperMat = MaterialRuntime(
                name = "r34_brembo_caliper",
                textureId = detailsMat?.textureId ?: texManager.whiteTexId,
                hasTexture = detailsMat?.hasTexture ?: false,
                baseColor = floatArrayOf(1.0f, 0.92f, 0.80f),
                opacity = 1f,
                metallic = 0.70f,
                roughness = 0.24f,
                clearcoat = 0.50f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val headlightCoreMat = MaterialRuntime(
                name = "r34_headlight_reflector",
                textureId = detailsMat?.textureId ?: texManager.whiteTexId,
                hasTexture = detailsMat?.hasTexture ?: false,
                baseColor = floatArrayOf(0.95f, 0.97f, 1.0f),
                opacity = 1f,
                metallic = 0.72f,
                roughness = 0.14f,
                clearcoat = 0.85f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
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

            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в skyline_r34.glb")
                }
                val rig = buildSkylineWheelRig(bucket, runtimeMats, fallbackMat, caliperMat)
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
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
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
            caliperMat: MaterialRuntime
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

            for (rp in bucket.rimPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                val mat = runtimeMats.getOrNull(c.materialIndex) ?: fallbackMat
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for (tp in bucket.tirePrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                val mat = runtimeMats.getOrNull(c.materialIndex) ?: fallbackMat
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for (cp in bucket.caliperPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(cp, SKYLINE_GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                caliperNode.addPart(IndexedMesh(c.vertices, c.indices), caliperMat)
            }

            return WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, bucket.camberDeg)
        }

        private fun buildSkylineMaterial(def: MaterialDef, glTexIds: IntArray, whiteTexId: Int): MaterialRuntime {
            val hasTex = def.baseColorImageIndex in glTexIds.indices
            val texId = if (hasTex) glTexIds[def.baseColorImageIndex] else whiteTexId
            val lower = def.name.lowercase()
            val mat = MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = def.baseColor[3],
                metallic = def.metallic,
                roughness = def.roughness,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = if (abs(def.emissive[0]) + abs(def.emissive[1]) + abs(def.emissive[2]) > 0.01f) 1f else 0f,
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE)
            )
            when {
                lower == "carpaint" -> {
                    mat.baseColor[0] = 0.90f; mat.baseColor[1] = 0.90f; mat.baseColor[2] = 0.90f
                    mat.metallic = 0.18f; mat.roughness = 0.21f; mat.clearcoat = 0.82f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "glass" -> {
                    mat.hasTexture = false; mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.010f; mat.baseColor[1] = 0.015f; mat.baseColor[2] = 0.026f
                    mat.opacity = 0.68f; mat.metallic = 0.04f; mat.roughness = 0.04f; mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND; mat.doubleSided = true; mat.ignoreTextureAlpha = true
                }
                lower == "glow" -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.opacity = 0.88f; mat.metallic = 0.14f; mat.roughness = 0.16f; mat.clearcoat = 0.78f
                    mat.emissiveColor[0] = 0.45f; mat.emissiveColor[1] = 0.03f; mat.emissiveColor[2] = 0.015f
                    mat.emissiveStrength = 1.0f; mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                }
                lower == "material" -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.84f; mat.roughness = 0.20f; mat.clearcoat = 0.38f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "tire" -> {
                    mat.baseColor[0] = 0.46f; mat.baseColor[1] = 0.46f; mat.baseColor[2] = 0.46f
                    mat.metallic = 0.0f; mat.roughness = 0.92f; mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "carbon" -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.22f; mat.roughness = 0.30f; mat.clearcoat = 0.62f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "plate" -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.30f; mat.roughness = 0.42f; mat.clearcoat = 0.25f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "buttom" -> {
                    mat.baseColor[0] = 0.72f; mat.baseColor[1] = 0.72f; mat.baseColor[2] = 0.72f
                    mat.metallic = 0.10f; mat.roughness = 0.80f; mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower.contains("initialshadinggroup") -> {
                    mat.baseColor[0] = 1.0f; mat.baseColor[1] = 1.0f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.30f; mat.roughness = 0.42f; mat.clearcoat = 0.18f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
            }
            return mat
        }

        // =========================================================================
        // 2. MAZDA RX-7 FD3S (mazda_rx-7.glb) — отдельный второй автомобиль
        // =========================================================================
        private fun buildMazdaRx7(model: ModelAsset, texManager: TextureManager): CarAssembly {
            val (glTexIds, ownedTexIds) = uploadUsedTextures(model, texManager)
            val runtimeMats = Array(model.materials.size) { idx ->
                buildRx7Material(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("rx7_fallback", texManager.whiteTexId, false)

            val rx7RimMat = MaterialRuntime(
                name = "rx7_alloy_rim",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.34f, 0.36f, 0.41f),
                opacity = 1f,
                metallic = 0.86f,
                roughness = 0.19f,
                clearcoat = 0.42f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val rx7HubMat = MaterialRuntime(
                name = "rx7_brake_rotor_hub",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.22f, 0.24f, 0.27f),
                opacity = 1f,
                metallic = 0.80f,
                roughness = 0.34f,
                clearcoat = 0.12f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val rx7ExhaustMat = MaterialRuntime(
                name = "rx7_exhaust_metal",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.64f, 0.67f, 0.72f),
                opacity = 1f,
                metallic = 0.92f,
                roughness = 0.20f,
                clearcoat = 0.40f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            val normMat = floatArrayOf(
                -1f, 0f,  0f, 0f,
                 0f, 1f,  0f, 0f,
                 0f, 0f, -1f, 0f,
                RX7_RAW_CENTER_X, -RX7_RAW_MIN_Y, RX7_RAW_CENTER_Z, 1f
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val reverseLightsGroup = rootNode.addChild(SceneNode("reverseLightsGroup"))

            val corners = arrayOf(
                Rx7WheelCorner(WheelId.FL),
                Rx7WheelCorner(WheelId.FR),
                Rx7WheelCorner(WheelId.RL),
                Rx7WheelCorner(WheelId.RR)
            )

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val worldM = model.computeWorldMatrix(nodeData.index)
                val carM = MeshGeometryUtils.mulMat4(normMat, worldM)
                val upper = nodeData.name.uppercase()
                val parentUpper = if (nodeData.parentIndex in model.nodes.indices) {
                    model.nodes[nodeData.parentIndex].name.uppercase()
                } else ""
                val combined = "$parentUpper/$upper"

                val wheelCorner = when {
                    combined.contains("CIRCLE.009") -> WheelId.FL
                    combined.contains("CIRCLE.008") -> WheelId.FR
                    combined.contains("CIRCLE.012") -> WheelId.RL
                    combined.contains("CIRCLE.010") -> WheelId.RR
                    else -> null
                }

                if (wheelCorner != null) {
                    val bucket = corners[wheelCorner.index]
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val mLow = mat.name.lowercase()
                        when {
                            mLow.contains("tire") -> bucket.tirePrims.add(Pair(baked, mat))
                            mLow.contains("pure_black") -> bucket.rimPrims.add(Pair(baked, rx7HubMat))
                            else -> bucket.rimPrims.add(Pair(baked, rx7RimMat))
                        }
                    }
                    continue
                }

                for (prim in nodeData.primitives) {
                    val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                    val baseMat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                    val mLow = baseMat.name.lowercase()
                    val isExhaust = combined.contains("CYLINDER.003")
                    val isWingMount = combined.contains("POLYSURFACE5")

                    val finalMat = if (isExhaust) rx7ExhaustMat else baseMat
                    val targetGroup = when {
                        mLow.contains("frontlights") || mLow.contains("white_light") -> headlightsGroup
                        mLow.contains("rear_lights") && !isWingMount -> taillightsGroup
                        else -> chassisGroup
                    }
                    val sn = targetGroup.addChild(SceneNode(nodeData.name))
                    sn.addPart(IndexedMesh(baked.vertices, baked.indices), finalMat)
                }
            }

            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины для колеса ${bucket.id} в mazda_rx-7.glb")
                }
                buildRx7WheelRig(bucket).also { rootNode.addChild(it.mountNode) }
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(64)
            val transparentList = ArrayList<DrawItem>(16)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                carId = CarId.MAZDA_RX7,
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
                reverseLightsGroup = reverseLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList,
                ownedTexIds = ownedTexIds
            )
        }

        private fun buildRx7WheelRig(bucket: Rx7WheelCorner): WheelRig {
            var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
            for ((tp, _) in bucket.tirePrims) {
                if (tp.aabb.minX < minX) minX = tp.aabb.minX
                if (tp.aabb.maxX > maxX) maxX = tp.aabb.maxX
                if (tp.aabb.minY < minY) minY = tp.aabb.minY
                if (tp.aabb.maxY > maxY) maxY = tp.aabb.maxY
                if (tp.aabb.minZ < minZ) minZ = tp.aabb.minZ
                if (tp.aabb.maxZ > maxZ) maxZ = tp.aabb.maxZ
            }

            val cx = 0.5f * (minX + maxX)
            val cy = 0.5f * (minY + maxY)
            val cz = 0.5f * (minZ + maxZ)
            val measuredRadius = (0.5f * (maxY - minY)).coerceIn(0.28f, 0.42f)

            val mountSpec = WheelMountSpec(bucket.id, cx, cy, cz, measuredRadius)
            val mountNode = SceneNode("wheelMount_${bucket.id.name}").apply {
                setPosition(cx, cy, cz)
            }
            val knuckleNode = mountNode.addChild(SceneNode("knuckle_${bucket.id.name}"))
            val caliperNode = knuckleNode.addChild(SceneNode("caliper_${bucket.id.name}"))
            val spinNode = knuckleNode.addChild(SceneNode("wheelSpin_${bucket.id.name}"))
            val rotorNode = spinNode.addChild(SceneNode("rotor_${bucket.id.name}"))

            val idQuat = floatArrayOf(0f, 0f, 0f, 1f)
            val oneScale = floatArrayOf(1f, 1f, 1f)

            for ((rp, mat) in bucket.rimPrims) {
                val centered = MeshGeometryUtils.bakeRotationScaleAndShift(rp, idQuat, oneScale, -cx, -cy, -cz)
                spinNode.addPart(IndexedMesh(centered.vertices, centered.indices), mat)
            }
            for ((tp, mat) in bucket.tirePrims) {
                val centered = MeshGeometryUtils.bakeRotationScaleAndShift(tp, idQuat, oneScale, -cx, -cy, -cz)
                spinNode.addPart(IndexedMesh(centered.vertices, centered.indices), mat)
            }

            return WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, 0f)
        }

        private fun buildRx7Material(def: MaterialDef, glTexIds: IntArray, whiteTexId: Int): MaterialRuntime {
            val hasTex = def.baseColorImageIndex in glTexIds.indices
            val texId = if (hasTex) glTexIds[def.baseColorImageIndex] else whiteTexId
            val lower = def.name.lowercase()
            val mat = MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = def.baseColor[3],
                metallic = def.metallic,
                roughness = def.roughness.coerceAtLeast(0.08f),
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = true
            )
            when {
                lower.contains("car_paint") -> {
                    mat.baseColor[0] = 0.014f; mat.baseColor[1] = 0.068f; mat.baseColor[2] = 0.380f
                    mat.metallic = 0.20f; mat.roughness = 0.19f; mat.clearcoat = 0.84f
                    mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("transglass") -> {
                    mat.baseColor[0] = 0.76f; mat.baseColor[1] = 0.82f; mat.baseColor[2] = 0.90f
                    mat.opacity = 0.26f; mat.metallic = 0.05f; mat.roughness = 0.04f; mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND
                }
                lower.contains("glass") -> {
                    mat.baseColor[0] = 0.012f; mat.baseColor[1] = 0.018f; mat.baseColor[2] = 0.028f
                    mat.opacity = 0.62f; mat.metallic = 0.04f; mat.roughness = 0.04f; mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND
                }
                lower.contains("tire") -> {
                    mat.baseColor[0] = 0.58f; mat.baseColor[1] = 0.58f; mat.baseColor[2] = 0.58f
                    mat.metallic = 0.0f; mat.roughness = 0.92f; mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("rear_lights") -> {
                    mat.baseColor[0] = 0.86f; mat.baseColor[1] = 0.04f; mat.baseColor[2] = 0.02f
                    mat.metallic = 0.12f; mat.roughness = 0.14f; mat.clearcoat = 0.85f
                    mat.emissiveColor[0] = 0.34f; mat.emissiveColor[1] = 0.02f; mat.emissiveColor[2] = 0.01f
                    mat.emissiveStrength = 1.0f; mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("frontlights") -> {
                    mat.baseColor[0] = 0.95f; mat.baseColor[1] = 0.97f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.20f; mat.roughness = 0.12f; mat.clearcoat = 0.85f
                    mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("white_light") -> {
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.95f; mat.baseColor[2] = 1.0f
                    mat.metallic = 0.18f; mat.roughness = 0.14f; mat.clearcoat = 0.82f
                    mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("side_lights") -> {
                    mat.baseColor[0] = 0.86f; mat.baseColor[1] = 0.24f; mat.baseColor[2] = 0.02f
                    mat.metallic = 0.18f; mat.roughness = 0.18f; mat.clearcoat = 0.72f
                    mat.emissiveColor[0] = 0.35f; mat.emissiveColor[1] = 0.10f; mat.emissiveColor[2] = 0.01f
                    mat.emissiveStrength = 1.0f; mat.alphaMode = AlphaMode.OPAQUE
                }
                lower.contains("mirror") -> {
                    mat.baseColor[0] = 0.74f; mat.baseColor[1] = 0.78f; mat.baseColor[2] = 0.84f
                    mat.metallic = 0.92f; mat.roughness = 0.12f; mat.clearcoat = 0.50f
                }
                lower.contains("rear_mid") -> {
                    mat.baseColor[0] = 0.14f; mat.baseColor[1] = 0.018f; mat.baseColor[2] = 0.018f
                    mat.metallic = 0.10f; mat.roughness = 0.20f; mat.clearcoat = 0.75f
                }
                lower.contains("pure_black") || lower.contains("black") -> {
                    mat.baseColor[0] = 0.048f; mat.baseColor[1] = 0.052f; mat.baseColor[2] = 0.060f
                    mat.metallic = 0.16f; mat.roughness = 0.46f; mat.clearcoat = 0.22f
                    mat.alphaMode = AlphaMode.OPAQUE
                }
            }
            return mat
        }
    }
}

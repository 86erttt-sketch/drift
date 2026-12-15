package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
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
            rig.knuckleNode.setRotationDeg(0f, steerDeg, rig.staticCamberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }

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
            val headLevel = if (headlightsOn) 1.55f else 0.0f
            setGroupEmissive(headlightsGroup, headLevel, 0.94f, 0.97f, 1.0f)

            val tailLevel = when {
                braking -> 2.25f
                headlightsOn -> 0.95f
                else -> 0.0f
            }
            setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.045f, 0.020f)

            val brakeLevel = when {
                braking -> 2.45f
                headlightsOn -> 0.72f
                else -> 0.0f
            }
            setGroupEmissive(brakeLightsGroup, brakeLevel, 1.0f, 0.036f, 0.015f)
        }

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
            val lensScale = if (upper.contains("GLASSLIGHT") || upper.contains("HEADLIGHT_LENS")) 0.08f else 1.0f
            ch.emissiveBoost = boost * lensScale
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

    private class SupraWheelCorner(
        val id: WheelId,
        val camberDeg: Float
    ) {
        val rimPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
        val tirePrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
        val rotorPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
        val caliperPrims = ArrayList<Pair<PrimitiveData, MaterialRuntime>>(2)
    }

    companion object {
        private const val SKYLINE_GROUND_SHIFT_Y = 0.0180f
        private const val SKYLINE_BAKED_CAMBER_DEG = 5.0f

        private const val SUPRA_RAW_CENTER_X = -0.0053f
        private const val SUPRA_RAW_CENTER_Z = 0.1297f
        private const val SUPRA_RAW_MIN_Y = 0.0327f
        private const val SUPRA_FRONT_CAMBER_DEG = 18.3f
        private const val SUPRA_REAR_CAMBER_DEG = 7.8f

        fun load(
            assets: AssetManager,
            texManager: TextureManager,
            spec: CarSpec = CarCatalog.SKYLINE_R34
        ): CarAssembly {
            val assetPath = findModelPath(assets, spec.assetPaths)
            val model = ModelLoaderRegistry.load(assets, assetPath)
            return when (spec.id) {
                CarId.SKYLINE_R34 -> buildSkylineR34(model, texManager)
                CarId.TOYOTA_SUPRA -> buildToyotaSupra(model, texManager)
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
        // 1. NISSAN SKYLINE GT-R R34 V-SPEC II (сохранён 100% без изменений!)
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
        // 2. TOYOTA SUPRA MK4 A80 (toyota_supra_mk4_a80.glb)
        // =========================================================================
        private fun buildToyotaSupra(model: ModelAsset, texManager: TextureManager): CarAssembly {
            val (glTexIds, ownedTexIds) = uploadUsedTextures(model, texManager)
            val runtimeMats = Array(model.materials.size) { idx ->
                buildSupraMaterial(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("supra_fallback", texManager.whiteTexId, false)

            val supraHeadlightLensMat = MaterialRuntime(
                name = "supra_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.84f, 0.90f, 0.98f),
                opacity = 0.20f,
                metallic = 0.06f,
                roughness = 0.04f,
                clearcoat = 0.95f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true
            )
            val supraTaillightLensMat = MaterialRuntime(
                name = "supra_taillight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.75f, 0.78f, 0.84f),
                opacity = 0.22f,
                metallic = 0.05f,
                roughness = 0.04f,
                clearcoat = 0.95f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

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

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val worldM = model.computeWorldMatrix(nodeData.index)
                val carM = MeshGeometryUtils.mulMat4(normMat, worldM)
                val upper = nodeData.name.uppercase()
                val parentUpper = if (nodeData.parentIndex in model.nodes.indices) {
                    model.nodes[nodeData.parentIndex].name.uppercase()
                } else ""

                val wheelCorner = when {
                    parentUpper == "WHEEL_FL" || parentUpper == "CALIPER_FL" || upper.startsWith("WHEEL_FL") || upper.startsWith("CALIPER_FL") -> WheelId.FL
                    parentUpper == "WHEEL_FR" || parentUpper == "CALIPER_FR" || upper.startsWith("WHEEL_FR") || upper.startsWith("CALIPER_FR") -> WheelId.FR
                    parentUpper == "WHEEL_RL" || parentUpper == "CALIPER_RL" || upper.startsWith("WHEEL_RL") || upper.startsWith("CALIPER_RL") -> WheelId.RL
                    parentUpper == "WHEEL_RR" || parentUpper == "CALIPER_RR" || upper.startsWith("WHEEL_RR") || upper.startsWith("CALIPER_RR") -> WheelId.RR
                    else -> null
                }

                if (wheelCorner != null) {
                    val bucket = corners[wheelCorner.index]
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        when {
                            upper.contains("CALIPER") -> bucket.caliperPrims.add(Pair(baked, mat))
                            upper.contains("WHEEL2A") -> bucket.tirePrims.add(Pair(baked, mat))
                            upper.contains("DISK2") -> bucket.rotorPrims.add(Pair(baked, mat))
                            else -> bucket.rimPrims.add(Pair(baked, mat))
                        }
                    }
                    continue
                }

                if (parentUpper == "LIGHT" || upper.startsWith("LIGHT_LIGHTD")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val (frontL, rearL) = MeshGeometryUtils.splitPrimitiveByZ(baked, 0f)
                        if (frontL != null) {
                            val fn = headlightsGroup.addChild(SceneNode("supra_headlights_core"))
                            fn.addPart(IndexedMesh(frontL.vertices, frontL.indices), mat)
                        }
                        if (rearL != null) {
                            val rn = taillightsGroup.addChild(SceneNode("supra_taillights_core"))
                            rn.addPart(IndexedMesh(rearL.vertices, rearL.indices), mat)
                        }
                    }
                    continue
                }

                if (upper == "GLASSS_GLASSMTL.002_0") {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val (headLens, nonHead) = MeshGeometryUtils.splitPrimitiveByZ(baked, 1.35f)
                        if (headLens != null) {
                            val hn = headlightsGroup.addChild(SceneNode("supra_headlight_lens"))
                            hn.addPart(IndexedMesh(headLens.vertices, headLens.indices), supraHeadlightLensMat)
                        }
                        if (nonHead != null) {
                            val (cabGlass, tailLens) = MeshGeometryUtils.splitPrimitiveByZ(nonHead, -1.50f)
                            if (cabGlass != null) {
                                val cn = chassisGroup.addChild(SceneNode("supra_cabin_glass"))
                                cn.addPart(IndexedMesh(cabGlass.vertices, cabGlass.indices), mat)
                            }
                            if (tailLens != null) {
                                val tn = chassisGroup.addChild(SceneNode("supra_taillight_lens"))
                                tn.addPart(IndexedMesh(tailLens.vertices, tailLens.indices), supraTaillightLensMat)
                            }
                        }
                    }
                    continue
                }

                for (prim in nodeData.primitives) {
                    val baked = MeshGeometryUtils.bakeMatrix4(prim, carM)
                    val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                    val targetGroup = when {
                        upper.contains("TRUNKLIGHT") || upper.contains("GLASS_INSIDE_GLASSRED") -> brakeLightsGroup
                        upper.contains("GLASSS_GLASSRED") -> taillightsGroup
                        else -> chassisGroup
                    }
                    val sn = targetGroup.addChild(SceneNode(nodeData.name))
                    sn.addPart(IndexedMesh(baked.vertices, baked.indices), mat)
                }
            }

            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в toyota_supra_mk4_a80.glb")
                }
                buildSupraWheelRig(bucket).also { rootNode.addChild(it.mountNode) }
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(96)
            val transparentList = ArrayList<DrawItem>(24)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                carId = CarId.TOYOTA_SUPRA,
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

        private fun buildSupraWheelRig(bucket: SupraWheelCorner): WheelRig {
            val unTiltDeg = -bucket.camberDeg
            val radPos = Math.toRadians(bucket.camberDeg.toDouble())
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
            val measuredRadius = (0.5f * (tireMaxY_U - tireMinY_U)).coerceIn(0.28f, 0.42f)

            val mountX = hubUX * cosP - hubUY * sinP
            val groundDrop = if (tireMinY_Car > 0.001f && tireMinY_Car < 0.020f) tireMinY_Car else 0f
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

            for ((rp, mat) in bucket.rimPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, 0f, unTiltDeg, hubUX, hubUY, hubUZ)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((tp, mat) in bucket.tirePrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, 0f, unTiltDeg, hubUX, hubUY, hubUZ)
                spinNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((rotP, mat) in bucket.rotorPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(rotP, 0f, unTiltDeg, hubUX, hubUY, hubUZ)
                rotorNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }
            for ((cp, mat) in bucket.caliperPrims) {
                val c = MeshGeometryUtils.bakeGroundRotZAndRecenter(cp, 0f, unTiltDeg, hubUX, hubUY, hubUZ)
                caliperNode.addPart(IndexedMesh(c.vertices, c.indices), mat)
            }

            return WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, bucket.camberDeg)
        }

        private fun buildSupraMaterial(def: MaterialDef, glTexIds: IntArray, whiteTexId: Int): MaterialRuntime {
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
                clearcoat = def.clearcoat,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = 0f,
                alphaMode = def.alphaMode,
                alphaCutoff = def.alphaCutoff,
                doubleSided = true,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE)
            )

            when {
                lower == "paint" -> {
                    mat.baseColor[0] = 0.095f; mat.baseColor[1] = 0.048f; mat.baseColor[2] = 0.148f
                    mat.metallic = 0.22f; mat.roughness = 0.19f; mat.clearcoat = 0.86f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "glassmtl" -> {
                    mat.baseColor[0] = 0.022f; mat.baseColor[1] = 0.026f; mat.baseColor[2] = 0.036f
                    mat.opacity = 0.42f; mat.metallic = 0.05f; mat.roughness = 0.04f; mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                }
                lower.startsWith("glassmtl") -> {
                    mat.baseColor[0] = 0.014f; mat.baseColor[1] = 0.018f; mat.baseColor[2] = 0.028f
                    mat.opacity = 0.56f; mat.metallic = 0.04f; mat.roughness = 0.04f; mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                }
                lower.startsWith("glassred") -> {
                    mat.baseColor[0] = 0.90f; mat.baseColor[1] = 0.06f; mat.baseColor[2] = 0.04f
                    mat.opacity = 0.82f; mat.metallic = 0.14f; mat.roughness = 0.14f; mat.clearcoat = 0.85f
                    mat.emissiveColor[0] = 0.34f; mat.emissiveColor[1] = 0.024f; mat.emissiveColor[2] = 0.012f
                    mat.emissiveStrength = 1.0f; mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                }
                lower.startsWith("glassamber") -> {
                    mat.baseColor[0] = 0.94f; mat.baseColor[1] = 0.32f; mat.baseColor[2] = 0.02f
                    mat.opacity = 0.78f; mat.metallic = 0.14f; mat.roughness = 0.14f; mat.clearcoat = 0.80f
                    mat.emissiveColor[0] = 0.24f; mat.emissiveColor[1] = 0.08f; mat.emissiveColor[2] = 0.01f
                    mat.emissiveStrength = 1.0f; mat.alphaMode = AlphaMode.BLEND; mat.ignoreTextureAlpha = true
                }
                lower == "lightd" -> {
                    mat.baseColor[0] = 0.96f; mat.baseColor[1] = 0.96f; mat.baseColor[2] = 0.98f
                    mat.metallic = 0.32f; mat.roughness = 0.16f; mat.clearcoat = 0.80f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "license" -> {
                    mat.baseColor[0] = 0.92f; mat.baseColor[1] = 0.94f; mat.baseColor[2] = 0.94f
                    mat.metallic = 0.25f; mat.roughness = 0.28f; mat.clearcoat = 0.20f
                    mat.emissiveColor[0] = 0.94f; mat.emissiveColor[1] = 0.96f; mat.emissiveColor[2] = 1.0f
                    mat.emissiveStrength = 0.22f
                }
                lower == "wheel2a" -> {
                    mat.baseColor[0] = 0.48f; mat.baseColor[1] = 0.48f; mat.baseColor[2] = 0.50f
                    mat.metallic = 0.0f; mat.roughness = 0.92f; mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE; mat.ignoreTextureAlpha = true
                }
                lower == "disk1" -> {
                    mat.baseColor[0] = 0.86f; mat.baseColor[1] = 0.88f; mat.baseColor[2] = 0.92f
                    mat.metallic = 0.88f; mat.roughness = 0.18f; mat.clearcoat = 0.45f
                }
                lower == "disk2" -> {
                    mat.baseColor[0] = 0.70f; mat.baseColor[1] = 0.72f; mat.baseColor[2] = 0.76f
                    mat.metallic = 0.84f; mat.roughness = 0.28f; mat.clearcoat = 0.15f
                }
                lower.contains("caliper") -> {
                    mat.baseColor[0] = 0.68f; mat.baseColor[1] = 0.70f; mat.baseColor[2] = 0.74f
                    mat.metallic = 0.86f; mat.roughness = 0.16f; mat.clearcoat = 0.65f
                }
                lower.startsWith("carbon") -> {
                    mat.metallic = 0.22f; mat.roughness = 0.28f; mat.clearcoat = 0.62f
                    if (!mat.hasTexture) {
                        mat.baseColor[0] = max(0.06f, mat.baseColor[0])
                        mat.baseColor[1] = max(0.06f, mat.baseColor[1])
                        mat.baseColor[2] = max(0.07f, mat.baseColor[2])
                    }
                }
                lower == "enginea.002" -> {
                    mat.metallic = 0.72f; mat.roughness = 0.24f; mat.clearcoat = 0.35f
                }
                lower == "mirror" -> {
                    mat.baseColor[0] = 0.82f; mat.baseColor[1] = 0.84f; mat.baseColor[2] = 0.88f
                    mat.metallic = 0.92f; mat.roughness = 0.10f; mat.clearcoat = 0.50f
                }
                lower == "badged" || lower == "manufacturerplated" -> {
                    mat.metallic = 0.82f; mat.roughness = 0.18f; mat.clearcoat = 0.45f
                }
                lower.startsWith("grille") || lower.contains("hood3bgrille") -> {
                    mat.metallic = max(0.18f, mat.metallic * 0.65f)
                    mat.roughness = max(0.45f, mat.roughness)
                    mat.clearcoat = 0.08f
                }
                lower.startsWith("interior") -> {
                    if (!mat.hasTexture) {
                        mat.baseColor[0] = max(0.048f, mat.baseColor[0])
                        mat.baseColor[1] = max(0.048f, mat.baseColor[1])
                        mat.baseColor[2] = max(0.055f, mat.baseColor[2])
                    }
                    mat.metallic = 0.05f; mat.roughness = 0.68f; mat.clearcoat = 0.05f
                }
                lower.startsWith("base") || lower.startsWith("coloured") || lower.startsWith("material.") -> {
                    if (!mat.hasTexture) {
                        mat.baseColor[0] = max(0.045f, mat.baseColor[0])
                        mat.baseColor[1] = max(0.045f, mat.baseColor[1])
                        mat.baseColor[2] = max(0.052f, mat.baseColor[2])
                    }
                    mat.metallic = max(0.10f, mat.metallic * 0.6f)
                    mat.roughness = max(0.32f, mat.roughness)
                    mat.clearcoat = 0.22f
                }
            }
            return mat
        }
    }
}

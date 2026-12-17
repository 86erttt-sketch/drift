package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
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
 * Сборка иерархической 3D-сцены Nissan Skyline GT-R R34 V-Spec II Special Edition из GLB:
 * - Загружает исключительно skyline_r34.glb (без остатков Silvia S15) и все используемые встроенные текстуры
 * - Ставит автомобиль колёсами точно на поверхность дороги (Y = 0) с сохранением оригинальных пропорций (4.92 x 2.04 x 1.40 м)
 * - Выпрямляет запечённый в GLB развал колёс (±5.0°) вокруг точного центра ступицы, переносит развал на knuckleNode
 *   и вращает диски + шины строго концентрично вокруг локальной оси X (без биения)
 * - Разделяет суппорты (caliperNode в knuckleNode — поворачиваются с рулём и ходят с подвеской, не крутятся)
 *   и вращающиеся шины/диски (spinNode)
 * - Настраивает передние проекторные фары, прозрачные линзы, 4 круглых задних фонаря R34 (габариты + стоп) и фонарь заднего хода
 */
class CarAssembly private constructor(
    val rootNode: SceneNode,
    val chassisGroup: SceneNode,
    val headlightsGroup: SceneNode,
    val taillightsGroup: SceneNode,
    val reverseLightsGroup: SceneNode,
    val wheelRigs: Array<WheelRig>,
    val opaqueDrawList: List<DrawItem>,
    val transparentDrawList: List<DrawItem>
) {
    val wheelMounts: List<WheelMountSpec> = wheelRigs.map { it.mountSpec }

    fun syncFromPhysics(
        vehicle: VehiclePhysics,
        braking: Boolean,
        reversing: Boolean = false,
        headlightsOn: Boolean = true,
        dt: Float = 0.016f
    ) {
        // 1. Кузов напрямую из 6-DOF физического солвера
        rootNode.setPosition(vehicle.x, vehicle.y, vehicle.z)
        rootNode.setRotationDeg(
            Math.toDegrees(vehicle.pitch.toDouble()).toFloat(),
            Math.toDegrees(vehicle.yaw.toDouble()).toFloat(),
            Math.toDegrees(vehicle.roll.toDouble()).toFloat()
        )

        // 2. Все 4 колеса: вертикальный ход подвески + поворот передних колёс + концентричное вращение (суппорт не крутится!)
        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val ws = vehicle.wheels[i]
            val steerDeg = Math.toDegrees(ws.steerAngle.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(ws.spinAngle.toDouble()).toFloat()

            rig.knuckleNode.setPosition(0f, ws.suspensionOffsetY, 0f)
            rig.knuckleNode.setRotationDeg(0f, steerDeg, rig.staticCamberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }

        // 3. Динамическая оптика Nissan Skyline GT-R R34
        val headLevel = if (headlightsOn) 2.25f else 0.0f
        setGroupEmissive(headlightsGroup, headLevel, 0.94f, 0.97f, 1.0f)

        // 4 культовых круглых задних фонаря R34: горят габариты и заметно ярче вспыхивают при торможении
        val tailLevel = when {
            braking -> 2.85f
            headlightsOn -> 1.12f
            else -> 0.0f
        }
        setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.042f, 0.018f)

        // Выделенный белый фонарь заднего хода на заднем бампере R34
        val revLevel = if (reversing) 1.85f else 0.0f
        setGroupEmissive(reverseLightsGroup, revLevel, 0.96f, 0.95f, 0.90f)

        // 4. Обновляем мировые матрицы всей иерархии без аллокаций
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
            // Прозрачные стёкла-линзы фар не закрашиваем глухим белым — лишь лёгкое оптическое рассеивание
            val lensScale = if (upper.contains("GLASSLIGHT")) 0.08f else 1.0f
            ch.emissiveBoost = boost * lensScale
            ch.emissiveBoostColor[0] = r
            ch.emissiveBoostColor[1] = g
            ch.emissiveBoostColor[2] = b
        }
    }

    fun release() {
        rootNode.releaseMeshes()
    }

    private class WheelCornerParts(
        val id: WheelId,
        val camberDeg: Float
    ) {
        val rimPrims = ArrayList<PrimitiveData>(2)
        val tirePrims = ArrayList<PrimitiveData>(2)
        val caliperPrims = ArrayList<PrimitiveData>(2)
    }

    companion object {
        private val CANDIDATE_PATHS = arrayOf(
            "skyline_r34.glb",
            "models/skyline_r34.glb",
            "skyline_gt-r_v-spec_ii_special_edition_asphalt_8.glb",
            "models/skyline_gt-r_v-spec_ii_special_edition_asphalt_8.glb"
        )

        // Точная высота посадки R34: нижняя точка задних шин в исходном GLB = -0.0180 м -> поднимаем на +0.0180 м
        private const val GROUND_SHIFT_Y = 0.0180f
        private const val BAKED_CAMBER_DEG = 5.0f

        fun load(assets: AssetManager, texManager: TextureManager): CarAssembly {
            val assetPath = findModelPath(assets)
            val model = ModelLoaderRegistry.load(assets, assetPath)
            return buildFromAsset(model, texManager)
        }

        private fun findModelPath(assets: AssetManager): String {
            for (p in CANDIDATE_PATHS) {
                try {
                    assets.open(p).close()
                    return p
                } catch (_: Throwable) {
                }
            }
            throw IllegalStateException("Не найден skyline_r34.glb в assets APK. Проверьте .github/workflows/build.yml")
        }

        private fun buildFromAsset(model: ModelAsset, texManager: TextureManager): CarAssembly {
            // Загружаем в VRAM только реально используемые baseColor-текстуры (экономия видеопамяти и времени старта!)
            val usedImageIndices = HashSet<Int>()
            for (m in model.materials) {
                if (m.baseColorImageIndex in model.images.indices) {
                    usedImageIndices.add(m.baseColorImageIndex)
                }
            }
            val glTexIds = IntArray(model.images.size) { idx ->
                if (idx in usedImageIndices) texManager.uploadEncodedImage(model.images[idx].bytes)
                else texManager.whiteTexId
            }

            val runtimeMats = Array(model.materials.size) { idx ->
                buildMaterialRuntime(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("fallback", texManager.whiteTexId, false)

            // Прозрачные поликарбонатные линзы передних фар R34 (отдельно от тонированных стёкол кабины)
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

            // Выделенный металлический материал тормозных суппортов Brembo R34 (сохраняет встроенную текстуру!)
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

            // Отражатели и линзы внутри передних фар (выделены из передней части меша Exhaust)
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

            // 4 угла колёс R34: левые (+X) имеют запечённый развал +5.0°, правые (-X) — -5.0°
            val corners = arrayOf(
                WheelCornerParts(WheelId.FL, +BAKED_CAMBER_DEG),
                WheelCornerParts(WheelId.FR, -BAKED_CAMBER_DEG),
                WheelCornerParts(WheelId.RL, +BAKED_CAMBER_DEG),
                WheelCornerParts(WheelId.RR, -BAKED_CAMBER_DEG)
            )

            val identityQuat = floatArrayOf(0f, 0f, 0f, 1f)
            val unitScale = floatArrayOf(1f, 1f, 1f)

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val upper = nodeData.name.uppercase()

                // 1. Распределение всех 12 узлов колёс (4 диска, 4 шины, 4 тормозных суппорта) строго по их иерархии!
                val cornerId = detectWheelCorner(upper)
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

                // 2. Меш chassis_pivot_Exhaust в этой модели содержит и выхлоп (Z < 0), и оптику фар (Z > 1.5, |X| > 0.35)!
                if (upper.contains("EXHAUST")) {
                    for (prim in nodeData.primitives) {
                        val grounded = MeshGeometryUtils.bakeRotationScaleAndShift(
                            prim, identityQuat, unitScale, 0f, GROUND_SHIFT_Y, 0f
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

                // 3. Остальные узлы кузова, дверей, карбона, стёкол, фонарей и днища
                val targetGroup = when {
                    upper.contains("GLASSLIGHT") -> headlightsGroup
                    upper.contains("LIGHTS_POSITION_BACK") -> taillightsGroup
                    upper.contains("LIGHTS_REVERSE") -> reverseLightsGroup
                    else -> chassisGroup
                }

                val sceneNode = targetGroup.addChild(SceneNode(nodeData.name))
                for (prim in nodeData.primitives) {
                    val grounded = MeshGeometryUtils.bakeRotationScaleAndShift(
                        prim, identityQuat, unitScale, 0f, GROUND_SHIFT_Y, 0f
                    )
                    val mat = when {
                        upper.contains("GLASSLIGHT") -> headlightLensMat
                        else -> runtimeMats.getOrNull(grounded.materialIndex) ?: fallbackMat
                    }
                    sceneNode.addPart(IndexedMesh(grounded.vertices, grounded.indices), mat)
                }
            }

            // Собираем все 4 узла колёс с выпрямлением развала и точным контактом с дорогой Y = 0
            val finalRigs = Array(4) { idx ->
                val bucket = corners[idx]
                if (bucket.tirePrims.isEmpty() || bucket.rimPrims.isEmpty()) {
                    throw IllegalStateException("Отсутствует меш шины или диска для колеса ${bucket.id} в skyline_r34.glb")
                }
                val rig = buildWheelRig(bucket, runtimeMats, fallbackMat, caliperMat)
                rootNode.addChild(rig.mountNode)
                rig
            }

            rootNode.updateWorldMatrices(null, true)
            val opaqueList = ArrayList<DrawItem>(64)
            val transparentList = ArrayList<DrawItem>(16)
            rootNode.buildDrawLists(opaqueList, transparentList)
            opaqueList.sortBy { it.part.material.textureId }

            return CarAssembly(
                rootNode = rootNode,
                chassisGroup = chassisGroup,
                headlightsGroup = headlightsGroup,
                taillightsGroup = taillightsGroup,
                reverseLightsGroup = reverseLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList
            )
        }

        private fun detectWheelCorner(upperName: String): WheelId? {
            if (!upperName.contains("WHEEL") && !upperName.contains("CALIPER")) return null
            return when {
                upperName.contains("_FL_") || upperName.contains("WHEELFL") || upperName.contains("CALIPER_FL") -> WheelId.FL
                upperName.contains("_FR_") || upperName.contains("WHEELFR") || upperName.contains("CALIPER_FR") -> WheelId.FR
                upperName.contains("_BL_") || upperName.contains("WHEELBL") || upperName.contains("CALIPER_BL") -> WheelId.RL
                upperName.contains("_BR_") || upperName.contains("WHEELBR") || upperName.contains("CALIPER_BR") -> WheelId.RR
                else -> null
            }
        }

        private fun buildWheelRig(
            bucket: WheelCornerParts,
            runtimeMats: Array<MaterialRuntime>,
            fallbackMat: MaterialRuntime,
            caliperMat: MaterialRuntime
        ): WheelRig {
            val unTiltDeg = -bucket.camberDeg
            val radPos = Math.toRadians(bucket.camberDeg.toDouble())
            val cosP = cos(radPos).toFloat()
            val sinP = sin(radPos).toFloat()

            // 1. Временно выпрямляем диск и шину на -camberDeg вокруг Z, чтобы найти 100% точный центр оси вращения!
            var rimMinY = Float.POSITIVE_INFINITY; var rimMaxY = Float.NEGATIVE_INFINITY
            var rimMinZ = Float.POSITIVE_INFINITY; var rimMaxZ = Float.NEGATIVE_INFINITY
            for (rp in bucket.rimPrims) {
                val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, GROUND_SHIFT_Y, unTiltDeg, 0f, 0f, 0f)
                if (u.aabb.minY < rimMinY) rimMinY = u.aabb.minY
                if (u.aabb.maxY > rimMaxY) rimMaxY = u.aabb.maxY
                if (u.aabb.minZ < rimMinZ) rimMinZ = u.aabb.minZ
                if (u.aabb.maxZ > rimMaxZ) rimMaxZ = u.aabb.maxZ
            }

            var tireMinX = Float.POSITIVE_INFINITY; var tireMaxX = Float.NEGATIVE_INFINITY
            var tireMinY_U = Float.POSITIVE_INFINITY; var tireMaxY_U = Float.NEGATIVE_INFINITY
            var tireMinY_Car = Float.POSITIVE_INFINITY
            for (tp in bucket.tirePrims) {
                val u = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, GROUND_SHIFT_Y, unTiltDeg, 0f, 0f, 0f)
                if (u.aabb.minX < tireMinX) tireMinX = u.aabb.minX
                if (u.aabb.maxX > tireMaxX) tireMaxX = u.aabb.maxX
                if (u.aabb.minY < tireMinY_U) tireMinY_U = u.aabb.minY
                if (u.aabb.maxY > tireMaxY_U) tireMaxY_U = u.aabb.maxY
                val groundedMinY = tp.aabb.minY + GROUND_SHIFT_Y
                if (groundedMinY < tireMinY_Car) tireMinY_Car = groundedMinY
            }

            val hubUX = 0.5f * (tireMinX + tireMaxX)
            val hubUY = 0.5f * (rimMinY + rimMaxY)
            val hubUZ = 0.5f * (rimMinZ + rimMaxZ)
            val measuredRadius = (0.5f * (tireMaxY_U - tireMinY_U)).coerceIn(0.28f, 0.42f)

            // Возвращаем центр ступицы обратно в систему координат автомобиля (+camberDeg)
            val mountX = hubUX * cosP - hubUY * sinP
            // Доводим переднюю ось на оставшиеся ~6мм до идеального касания Y = 0.000 без потери посадки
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

            // 2. Переносим диски и шины в выпрямленную локальную СК spinNode (вращение вокруг X строго без биения!)
            for (rp in bucket.rimPrims) {
                val centered = MeshGeometryUtils.bakeGroundRotZAndRecenter(rp, GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                val mat = runtimeMats.getOrNull(centered.materialIndex) ?: fallbackMat
                spinNode.addPart(IndexedMesh(centered.vertices, centered.indices), mat)
            }
            for (tp in bucket.tirePrims) {
                val centered = MeshGeometryUtils.bakeGroundRotZAndRecenter(tp, GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                val mat = runtimeMats.getOrNull(centered.materialIndex) ?: fallbackMat
                spinNode.addPart(IndexedMesh(centered.vertices, centered.indices), mat)
            }
            // 3. Тормозные суппорты — в caliperNode (ходят с подвеской и поворачиваются с рулём, но не вращаются!)
            for (cp in bucket.caliperPrims) {
                val centered = MeshGeometryUtils.bakeGroundRotZAndRecenter(cp, GROUND_SHIFT_Y, unTiltDeg, hubUX, hubUY, hubUZ)
                caliperNode.addPart(IndexedMesh(centered.vertices, centered.indices), caliperMat)
            }

            return WheelRig(bucket.id, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode, bucket.camberDeg)
        }

        private fun buildMaterialRuntime(
            def: MaterialDef,
            glTexIds: IntArray,
            whiteTexId: Int
        ): MaterialRuntime {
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
                    // Оригинальная текстура кузова Skyline GT-R R34 Special Edition + реалистичный лак clearcoat под ночной свет v1.2
                    mat.baseColor[0] = 0.90f
                    mat.baseColor[1] = 0.90f
                    mat.baseColor[2] = 0.90f
                    mat.metallic = 0.18f
                    mat.roughness = 0.21f
                    mat.clearcoat = 0.82f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower == "glass" -> {
                    // Прозрачные тонированные стёкла салона (чёткие отражения ночных огней, не глухой чёрный!)
                    mat.hasTexture = false
                    mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.010f
                    mat.baseColor[1] = 0.015f
                    mat.baseColor[2] = 0.026f
                    mat.opacity = 0.68f
                    mat.metallic = 0.04f
                    mat.roughness = 0.04f
                    mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND
                    mat.doubleSided = true
                    mat.ignoreTextureAlpha = true
                }
                lower == "glow" -> {
                    // 4 круглых задних фонаря R34 с оригинальной текстурой glow_baseColor.png
                    mat.baseColor[0] = 1.0f
                    mat.baseColor[1] = 1.0f
                    mat.baseColor[2] = 1.0f
                    mat.opacity = 0.88f
                    mat.metallic = 0.14f
                    mat.roughness = 0.16f
                    mat.clearcoat = 0.78f
                    mat.emissiveColor[0] = 0.45f
                    mat.emissiveColor[1] = 0.03f
                    mat.emissiveColor[2] = 0.015f
                    mat.emissiveStrength = 1.0f
                    mat.alphaMode = AlphaMode.BLEND
                    mat.ignoreTextureAlpha = true
                }
                lower == "material" -> {
                    // Колёсные диски GT-R R34 с оригинальной текстурой material_baseColor.png
                    mat.baseColor[0] = 1.0f
                    mat.baseColor[1] = 1.0f
                    mat.baseColor[2] = 1.0f
                    mat.metallic = 0.84f
                    mat.roughness = 0.20f
                    mat.clearcoat = 0.38f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower == "tire" -> {
                    // Матовая резина с оригинальной текстурой протектора и боковины tire_baseColor.png (исправлен баг metallic=0.57 из экспорта)
                    mat.baseColor[0] = 0.46f
                    mat.baseColor[1] = 0.46f
                    mat.baseColor[2] = 0.46f
                    mat.metallic = 0.0f
                    mat.roughness = 0.92f
                    mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower == "carbon" -> {
                    // Карбоновые элементы V-Spec II (капот, спойлер, диффузор, сплиттер) с оригинальной текстурой карбона
                    mat.baseColor[0] = 1.0f
                    mat.baseColor[1] = 1.0f
                    mat.baseColor[2] = 1.0f
                    mat.metallic = 0.22f
                    mat.roughness = 0.30f
                    mat.clearcoat = 0.62f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower == "plate" -> {
                    // Номерной знак и элементы облицовки с оригинальной текстурой plate_baseColor.png
                    mat.baseColor[0] = 1.0f
                    mat.baseColor[1] = 1.0f
                    mat.baseColor[2] = 1.0f
                    mat.metallic = 0.30f
                    mat.roughness = 0.42f
                    mat.clearcoat = 0.25f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower == "buttom" -> {
                    // Днище автомобиля с текстурой buttom_baseColor.png
                    mat.baseColor[0] = 0.72f
                    mat.baseColor[1] = 0.72f
                    mat.baseColor[2] = 0.72f
                    mat.metallic = 0.10f
                    mat.roughness = 0.80f
                    mat.clearcoat = 0.0f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("initialshadinggroup") -> {
                    // Мелкие детали кузова, решётки, оптика и накладки с оригинальной текстурой
                    mat.baseColor[0] = 1.0f
                    mat.baseColor[1] = 1.0f
                    mat.baseColor[2] = 1.0f
                    mat.metallic = 0.30f
                    mat.roughness = 0.42f
                    mat.clearcoat = 0.18f
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                }
            }
            return mat
        }
    }
}

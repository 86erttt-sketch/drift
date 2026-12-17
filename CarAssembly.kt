package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class WheelRig(
    val id: WheelId,
    val mountSpec: WheelMountSpec,
    val mountNode: SceneNode,
    val knuckleNode: SceneNode,
    val caliperNode: SceneNode,
    val spinNode: SceneNode,
    val rotorNode: SceneNode
)

/**
 * Сборка иерархической 3D-сцены Nissan Silvia Spec-R (S15) из GLB без изменения геометрии.
 * Улучшения материалов этапа 2.1 Polish:
 * - Выделенный материал спортивных тормозных суппортов (красный металлик под лаком)
 * - Прозрачные оптические линзы передних фар отдельно от тонированных стёкол салона
 * - Отдельный узел тормозного диска (rotorNode) с лёгким физическим нагревом при жёстком торможении
 * - Улучшенный двухслойный металлик кузова, хром-диски и матовая резина
 */
class CarAssembly private constructor(
    val rootNode: SceneNode,
    val chassisGroup: SceneNode,
    val headlightsGroup: SceneNode,
    val taillightsGroup: SceneNode,
    val brakeLightsGroup: SceneNode,
    val wheelRigs: Array<WheelRig>,
    val opaqueDrawList: List<DrawItem>,
    val transparentDrawList: List<DrawItem>
) {
    val wheelMounts: List<WheelMountSpec> = wheelRigs.map { it.mountSpec }
    private var brakeHeat: Float = 0f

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

        // Плавный тепловой нагрев тормозных дисков при торможении на высокой скорости
        val heatInput = if (braking && vehicle.speed > 14f) min(1f, (vehicle.speed - 10f) / 36f) else 0f
        if (heatInput > 0f) {
            brakeHeat = min(1f, brakeHeat + dt * heatInput * 0.55f)
        } else {
            brakeHeat = max(0f, brakeHeat - dt * 0.22f)
        }

        // 2. Все 4 колеса: подвеска + поворот руля + вращение (суппорт не крутится!)
        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val ws = vehicle.wheels[i]
            val steerDeg = Math.toDegrees(ws.steerAngle.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(ws.spinAngle.toDouble()).toFloat()
            val camberDeg = if (ws.config.isSteerable) {
                if (ws.config.mountX > 0f) -1.5f else 1.5f
            } else 0f

            rig.knuckleNode.setPosition(0f, ws.suspensionOffsetY, 0f)
            rig.knuckleNode.setRotationDeg(0f, steerDeg, camberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)

            // Передние тормозные диски греются сильнее задних (как в реальном балансе 66/34)
            val rotorGlow = brakeHeat * (if (ws.config.isSteerable) 0.95f else 0.45f)
            rig.rotorNode.emissiveBoost = rotorGlow
            rig.rotorNode.emissiveBoostColor[0] = 1.0f
            rig.rotorNode.emissiveBoostColor[1] = 0.24f
            rig.rotorNode.emissiveBoostColor[2] = 0.04f
        }

        // 3. Динамическая оптика (калибровано под строгий HDR bloom >= 1.50, без засветки крыльев!)
        val headLevel = if (headlightsOn) 2.15f else 0.0f
        setGroupEmissive(headlightsGroup, headLevel, 0.94f, 0.97f, 1.0f)

        if (reversing) {
            setGroupEmissive(taillightsGroup, 1.45f, 0.96f, 0.92f, 0.85f)
        } else {
            val tailLevel = if (headlightsOn) 1.05f else 0.0f
            setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.042f, 0.018f)
        }

        val brakeLevel = if (braking) 2.85f else 0.36f
        setGroupEmissive(brakeLightsGroup, brakeLevel, 1.0f, 0.026f, 0.010f)

        // 4. Обновляем мировые матрицы иерархии (без аллокаций)
        rootNode.updateWorldMatrices(null, false)
    }

    private fun setGroupEmissive(group: SceneNode, boost: Float, r: Float, g: Float, b: Float) {
        group.emissiveBoost = boost
        group.emissiveBoostColor[0] = r
        group.emissiveBoostColor[1] = g
        group.emissiveBoostColor[2] = b
        for (i in 0 until group.children.size) {
            val ch = group.children[i]
            // Оптические стёкла линз фар не забиваем глухим белым — даём им лишь лёгкое рассеивание
            val lensScale = if (ch.name.uppercase().contains("HEADLIGHT_LENS")) 0.07f else 1.0f
            ch.emissiveBoost = boost * lensScale
            ch.emissiveBoostColor[0] = r
            ch.emissiveBoostColor[1] = g
            ch.emissiveBoostColor[2] = b
        }
    }

    fun release() {
        rootNode.releaseMeshes()
    }

    companion object {
        private val CANDIDATE_PATHS = arrayOf("silvia_s15.glb", "models/silvia_s15.glb")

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
            throw IllegalStateException("Не найден silvia_s15.glb в assets APK. Проверьте .github/workflows/build.yml")
        }

        private fun buildFromAsset(model: ModelAsset, texManager: TextureManager): CarAssembly {
            val glTexIds = IntArray(model.images.size) { idx ->
                texManager.uploadEncodedImage(model.images[idx].bytes)
            }

            val runtimeMats = Array(model.materials.size) { idx ->
                buildMaterialRuntime(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("fallback", texManager.whiteTexId, false)

            // Выделенный материал спортивного тормозного суппорта (красный металлик Brembo/Spec-R)
            val caliperMat = MaterialRuntime(
                name = "s15_performance_caliper",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.76f, 0.075f, 0.055f),
                opacity = 1f,
                metallic = 0.52f,
                roughness = 0.24f,
                clearcoat = 0.78f,
                alphaMode = AlphaMode.OPAQUE,
                ignoreTextureAlpha = true
            )

            // Прозрачная оптическая линза передних фар (вместо тёмной тонировки кабины!)
            val headlightLensMat = MaterialRuntime(
                name = "s15_headlight_lens_clear",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.78f, 0.86f, 0.96f),
                opacity = 0.24f,
                metallic = 0.08f,
                roughness = 0.035f,
                clearcoat = 1.0f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                ignoreTextureAlpha = true
            )

            // Хромированный выхлоп и полированные зеркала
            val exhaustChromeMat = MaterialRuntime(
                name = "s15_exhaust_chrome",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.76f, 0.79f, 0.86f),
                opacity = 1f,
                metallic = 0.94f,
                roughness = 0.14f,
                clearcoat = 0.65f,
                alphaMode = AlphaMode.OPAQUE,
                ignoreTextureAlpha = true
            )

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val brakeLightsGroup = rootNode.addChild(SceneNode("brakeLightsGroup"))

            val wheelRigsMap = arrayOfNulls<WheelRig>(4)

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val upper = nodeData.name.uppercase()

                if (upper.contains("ROTOR")) {
                    val wheelId = classifyWheelByPosition(nodeData.translation)
                    val rig = buildWheelRig(wheelId, nodeData, runtimeMats, fallbackMat, caliperMat)
                    rootNode.addChild(rig.mountNode)
                    wheelRigsMap[wheelId.index] = rig
                    continue
                }

                if (upper.contains("BODY_MM_LIGHTS")) {
                    for (prim in nodeData.primitives) {
                        val baked = MeshGeometryUtils.bakeRotationScaleAndShift(
                            prim, nodeData.rotation, nodeData.scale,
                            nodeData.translation[0], nodeData.translation[1], nodeData.translation[2]
                        )
                        val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                        val (frontPrim, rearPrim) = MeshGeometryUtils.splitPrimitiveByZ(baked, 0f)
                        if (frontPrim != null) {
                            val fn = headlightsGroup.addChild(SceneNode("${nodeData.name}_front"))
                            fn.addPart(IndexedMesh(frontPrim.vertices, frontPrim.indices), mat)
                        }
                        if (rearPrim != null) {
                            val rn = taillightsGroup.addChild(SceneNode("${nodeData.name}_rear"))
                            rn.addPart(IndexedMesh(rearPrim.vertices, rearPrim.indices), mat)
                        }
                    }
                    continue
                }

                val targetGroup = when {
                    upper.contains("BRAKES_") -> brakeLightsGroup
                    upper.contains("HEADLIGHT") -> headlightsGroup
                    upper.contains("TAILLIGHT") || upper.contains("BOOT_MM_LIGHTS") -> taillightsGroup
                    else -> chassisGroup
                }

                val sceneNode = targetGroup.addChild(SceneNode(nodeData.name))
                for (prim in nodeData.primitives) {
                    val baked = MeshGeometryUtils.bakeRotationScaleAndShift(
                        prim, nodeData.rotation, nodeData.scale,
                        nodeData.translation[0], nodeData.translation[1], nodeData.translation[2]
                    )
                    val mat = when {
                        upper.contains("HEADLIGHT_LENS") -> headlightLensMat
                        upper.contains("EXHAUST") || upper.contains("MIRROR_GLASS") -> exhaustChromeMat
                        else -> runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
                    }
                    sceneNode.addPart(IndexedMesh(baked.vertices, baked.indices), mat)
                }
            }

            val finalRigs = Array(4) { idx ->
                wheelRigsMap[idx] ?: throw IllegalStateException("Отсутствует колесо ${WheelId.values()[idx]} в модели")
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
                brakeLightsGroup = brakeLightsGroup,
                wheelRigs = finalRigs,
                opaqueDrawList = opaqueList,
                transparentDrawList = transparentList
            )
        }

        private fun classifyWheelByPosition(trans: FloatArray): WheelId {
            val isFront = trans[2] > 0f
            val isLeft = trans[0] > 0f
            return when {
                isFront && isLeft -> WheelId.FL
                isFront && !isLeft -> WheelId.FR
                !isFront && isLeft -> WheelId.RL
                else -> WheelId.RR
            }
        }

        private fun buildWheelRig(
            wheelId: WheelId,
            nodeData: ModelNodeData,
            runtimeMats: Array<MaterialRuntime>,
            fallbackMat: MaterialRuntime,
            caliperMat: MaterialRuntime
        ): WheelRig {
            val bakedLocal = nodeData.primitives.map { prim ->
                MeshGeometryUtils.bakeRotationScaleAndShift(prim, nodeData.rotation, nodeData.scale)
            }

            val tyrePrim = bakedLocal.firstOrNull { p ->
                val mName = runtimeMats.getOrNull(p.materialIndex)?.name?.lowercase() ?: ""
                mName.contains("tyre") || mName.contains("tire")
            } ?: bakedLocal.first()

            val pivotShiftX = tyrePrim.aabb.centerX
            val pivotShiftY = tyrePrim.aabb.centerY
            val pivotShiftZ = tyrePrim.aabb.centerZ
            val measuredRadius = (tyrePrim.aabb.sizeY * 0.5f).coerceIn(0.24f, 0.42f)

            val mountX = nodeData.translation[0] + pivotShiftX
            val mountY = nodeData.translation[1] + pivotShiftY
            val mountZ = nodeData.translation[2] + pivotShiftZ

            val mountSpec = WheelMountSpec(wheelId, mountX, mountY, mountZ, measuredRadius)
            val mountNode = SceneNode("wheelMount_${wheelId.name}").apply {
                setPosition(mountX, mountY, mountZ)
            }
            val knuckleNode = mountNode.addChild(SceneNode("knuckle_${wheelId.name}"))
            val caliperNode = knuckleNode.addChild(SceneNode("caliper_${wheelId.name}"))
            val spinNode = knuckleNode.addChild(SceneNode("wheelSpin_${wheelId.name}"))
            val rotorNode = spinNode.addChild(SceneNode("rotor_${wheelId.name}"))

            for (rawPrim in nodeData.primitives) {
                val centered = MeshGeometryUtils.bakeRotationScaleAndShift(
                    rawPrim,
                    nodeData.rotation,
                    nodeData.scale,
                    -pivotShiftX,
                    -pivotShiftY,
                    -pivotShiftZ
                )
                val mat = runtimeMats.getOrNull(centered.materialIndex) ?: fallbackMat
                val matLower = mat.name.lowercase()
                val mesh = IndexedMesh(centered.vertices, centered.indices)
                when {
                    matLower.contains("misc") || matLower.contains("caliper") -> {
                        caliperNode.addPart(mesh, caliperMat)
                    }
                    matLower.contains("rotor") -> {
                        rotorNode.addPart(mesh, mat)
                    }
                    else -> {
                        spinNode.addPart(mesh, mat)
                    }
                }
            }

            return WheelRig(wheelId, mountSpec, mountNode, knuckleNode, caliperNode, spinNode, rotorNode)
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
                doubleSided = def.doubleSided,
                ignoreTextureAlpha = (def.alphaMode == AlphaMode.OPAQUE)
            )

            when {
                lower.contains("mm_ext") -> {
                    // Реалистичное двухслойное ЛКП Active Red: глубокий базовый пигмент + тонкий лак clearcoat (без белой засветки!)
                    mat.metallic = 0.22f
                    mat.roughness = 0.24f
                    mat.clearcoat = 0.85f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_windows") -> {
                    // Тёмные тонированные стёкла с чётким зеркальным отражением (резко отличаются от краски!)
                    mat.hasTexture = false
                    mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.012f
                    mat.baseColor[1] = 0.018f
                    mat.baseColor[2] = 0.030f
                    mat.opacity = 0.72f
                    mat.metallic = 0.05f
                    mat.roughness = 0.04f
                    mat.clearcoat = 0.95f
                    mat.alphaMode = AlphaMode.BLEND
                    mat.doubleSided = true
                }
                lower.contains("mm_badges") -> {
                    mat.alphaMode = AlphaMode.MASK
                    mat.alphaCutoff = 0.40f
                    mat.ignoreTextureAlpha = false
                    mat.metallic = 0.88f
                    mat.roughness = 0.18f
                    mat.clearcoat = 0.35f
                    mat.doubleSided = true
                }
                lower.contains("mm_tyre") -> {
                    // Глубокая матовая резина шин (0% белого глянца!)
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                    mat.metallic = 0.0f
                    mat.roughness = 0.92f
                    mat.clearcoat = 0.0f
                }
                lower.contains("mm_wheel") -> {
                    // Литые алюминиевые диски Spec-R
                    mat.metallic = 0.88f
                    mat.roughness = 0.20f
                    mat.clearcoat = 0.35f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_rotor") -> {
                    // Шлифованные стальные тормозные диски
                    mat.metallic = 0.92f
                    mat.roughness = 0.26f
                    mat.clearcoat = 0.15f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_lights") -> {
                    mat.metallic = 0.18f
                    mat.roughness = 0.14f
                    mat.clearcoat = 0.85f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_cab") || lower.contains("mm_chassis") || lower.contains("mm_misc") -> {
                    // Матовый пластик, уплотнители, решётка и салон (чётко отделены от глянца кузова)
                    mat.metallic = 0.06f
                    mat.roughness = 0.76f
                    mat.clearcoat = 0.0f
                    mat.ignoreTextureAlpha = true
                }
            }
            return mat
        }
    }
}

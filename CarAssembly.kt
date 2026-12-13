package com.example.shutoku

import android.content.res.AssetManager
import kotlin.math.abs

class WheelRig(
    val id: WheelId,
    val mountSpec: WheelMountSpec,
    val mountNode: SceneNode,
    val knuckleNode: SceneNode,
    val caliperNode: SceneNode,
    val spinNode: SceneNode
)

/**
 * Сборка иерархической 3D-сцены Nissan Silvia Spec-R (S15) из GLB.
 * Сохраняет отдельные узлы GLB и разделяет динамические элементы:
 * - carRoot (позиция и крен/тангаж/рысканье из VehiclePhysics)
 *   - chassisGroup (все статические узлы кузова, салона, стёкол, шильдиков)
 *   - headlightsGroup (передние отражатели + линзы фар)
 *   - taillightsGroup (задние габариты + линзы)
 *   - brakeLightsGroup (стоп-сигналы левый, правый, багажник)
 *   - 4 независимых WheelRig (mount -> knuckle[подвеска+руль] -> caliper + spin[вращение колеса])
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

    fun syncFromPhysics(vehicle: VehiclePhysics, braking: Boolean, reversing: Boolean = false, headlightsOn: Boolean = true) {
        // 1. Кузов напрямую из 6-DOF физического солвера
        rootNode.setPosition(vehicle.x, vehicle.y, vehicle.z)
        rootNode.setRotationDeg(
            Math.toDegrees(vehicle.pitch.toDouble()).toFloat(),
            Math.toDegrees(vehicle.yaw.toDouble()).toFloat(),
            Math.toDegrees(vehicle.roll.toDouble()).toFloat()
        )

        // 2. Все 4 колеса: подвеска + поворот руля + вращение (суппорт не крутится!)
        for (i in 0 until 4) {
            val rig = wheelRigs[i]
            val ws = vehicle.wheels[i]
            val steerDeg = Math.toDegrees(ws.steerAngle.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(ws.spinAngle.toDouble()).toFloat()
            // Лёгкий спортивный развал спереди для S15 (-1.5 град)
            val camberDeg = if (ws.config.isSteerable) {
                if (ws.config.mountX > 0f) -1.5f else 1.5f
            } else 0f

            rig.knuckleNode.setPosition(0f, ws.suspensionOffsetY, 0f)
            rig.knuckleNode.setRotationDeg(0f, steerDeg, camberDeg)
            rig.spinNode.setRotationDeg(spinDeg, 0f, 0f)
        }

        // 3. Динамическая оптика (откалибрована под контролируемый HDR Bloom и ночную сцену)
        val headLevel = if (headlightsOn) 2.60f else 0.0f
        setGroupEmissive(headlightsGroup, headLevel, 0.92f, 0.96f, 1.0f)

        if (reversing) {
            // Белый свет заднего хода в сочетании с габаритами
            setGroupEmissive(taillightsGroup, 1.65f, 0.96f, 0.88f, 0.82f)
        } else {
            val tailLevel = if (headlightsOn) 1.15f else 0.0f
            setGroupEmissive(taillightsGroup, tailLevel, 1.0f, 0.05f, 0.025f)
        }

        val brakeLevel = if (braking) 3.35f else 0.42f
        setGroupEmissive(brakeLightsGroup, brakeLevel, 1.0f, 0.03f, 0.015f)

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
            ch.emissiveBoost = boost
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
            // Загружаем все встроенные текстуры из GLB в GPU с мипмапами
            val glTexIds = IntArray(model.images.size) { idx ->
                texManager.uploadEncodedImage(model.images[idx].bytes)
            }

            // Создаём runtime-материалы с корректной обработкой прозрачности и оптики S15
            val runtimeMats = Array(model.materials.size) { idx ->
                buildMaterialRuntime(model.materials[idx], glTexIds, texManager.whiteTexId)
            }
            val fallbackMat = MaterialRuntime("fallback", texManager.whiteTexId, false)

            val rootNode = SceneNode("carRoot")
            val chassisGroup = rootNode.addChild(SceneNode("chassisGroup"))
            val headlightsGroup = rootNode.addChild(SceneNode("headlightsGroup"))
            val taillightsGroup = rootNode.addChild(SceneNode("taillightsGroup"))
            val brakeLightsGroup = rootNode.addChild(SceneNode("brakeLightsGroup"))

            val wheelRigsMap = arrayOfNulls<WheelRig>(4)

            for (nodeData in model.nodes) {
                if (nodeData.primitives.isEmpty()) continue
                val upper = nodeData.name.uppercase()

                // Определяем колёсные узлы (LOD_A_ROTOR_mm_rotor*)
                if (upper.contains("ROTOR")) {
                    val wheelId = classifyWheelByPosition(nodeData.translation)
                    val rig = buildWheelRig(wheelId, nodeData, runtimeMats, fallbackMat)
                    rootNode.addChild(rig.mountNode)
                    wheelRigsMap[wheelId.index] = rig
                    continue
                }

                // Узел LOD_A_BODY_mm_lights содержит и передние фары (Z > 0), и задние фонари (Z <= 0) -> разделяем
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

                // Определяем родительскую группу для остальных деталей, сохраняя каждый узел отдельно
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
                    val mat = runtimeMats.getOrNull(baked.materialIndex) ?: fallbackMat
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

            // Сортируем непрозрачные детали по textureId для снижения переключений состояния GPU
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

        /**
         * Собирает независимый колёсный узел:
         * - Вычисляет точный центр шины по AABB после применения R * S
         * - Переносит пивот рулевого кулака с внешнего края покрышки точно в центр пятна контакта
         * - Отделяет тормозной суппорт (mm_misc) от вращающихся частей (ротор, шина, диск)
         */
        private fun buildWheelRig(
            wheelId: WheelId,
            nodeData: ModelNodeData,
            runtimeMats: Array<MaterialRuntime>,
            fallbackMat: MaterialRuntime
        ): WheelRig {
            // Сначала запекаем R * S (с исправлением отрицательного масштаба и обхода граней)
            val bakedLocal = nodeData.primitives.map { prim ->
                MeshGeometryUtils.bakeRotationScaleAndShift(prim, nodeData.rotation, nodeData.scale)
            }

            // Находим шину (mm_tyre) для точного расчёта геометрического центра колеса и радиуса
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

            // Повторно смещаем каждый примитив на (-pivotShift) так, чтобы (0,0,0) стал точным центром колеса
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
                // Суппорт в S15 GLB лежит на материале mm_misc -> не вращается вместе с колесом!
                if (matLower.contains("misc") || matLower.contains("caliper")) {
                    caliperNode.addPart(mesh, mat)
                } else {
                    spinNode.addPart(mesh, mat)
                }
            }

            return WheelRig(wheelId, mountSpec, mountNode, knuckleNode, caliperNode, spinNode)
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

            // Точная настройка материалов S15 под ночное освещение
            when {
                lower.contains("mm_ext") -> {
                    // Кузов Active Red: глубокий японский металлик + зеркальный clearcoat лак
                    mat.metallic = 0.44f
                    mat.roughness = 0.15f
                    mat.clearcoat = 1.0f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_windows") -> {
                    // Реалистичные тонированные стёкла и прозрачные линзы фар с резким отражением неба
                    mat.hasTexture = false
                    mat.textureId = whiteTexId
                    mat.baseColor[0] = 0.03f
                    mat.baseColor[1] = 0.05f
                    mat.baseColor[2] = 0.09f
                    mat.opacity = 0.56f
                    mat.metallic = 0.12f
                    mat.roughness = 0.05f
                    mat.clearcoat = 1.0f
                    mat.alphaMode = AlphaMode.BLEND
                    mat.doubleSided = true
                }
                lower.contains("mm_badges") -> {
                    // Шильдики с альфа-вырезом (RGBA PNG)
                    mat.alphaMode = AlphaMode.MASK
                    mat.alphaCutoff = 0.40f
                    mat.ignoreTextureAlpha = false
                    mat.metallic = 0.72f
                    mat.roughness = 0.25f
                    mat.doubleSided = true
                }
                lower.contains("mm_tyre") -> {
                    // В car_tyre_tread.etc альфа-канал — карта блеска, не прозрачность!
                    mat.alphaMode = AlphaMode.OPAQUE
                    mat.ignoreTextureAlpha = true
                    mat.metallic = 0.0f
                    mat.roughness = 0.82f
                }
                lower.contains("mm_wheel") -> {
                    mat.metallic = 0.86f
                    mat.roughness = 0.18f
                    mat.clearcoat = 0.55f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_rotor") -> {
                    mat.metallic = 0.94f
                    mat.roughness = 0.26f
                    mat.clearcoat = 0.2f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_lights") -> {
                    mat.metallic = 0.2f
                    mat.roughness = 0.14f
                    mat.clearcoat = 0.9f
                    mat.ignoreTextureAlpha = true
                }
                lower.contains("mm_cab") || lower.contains("mm_chassis") || lower.contains("mm_misc") -> {
                    mat.metallic = 0.15f
                    mat.roughness = 0.62f
                    mat.ignoreTextureAlpha = true
                }
            }
            return mat
        }
    }
}

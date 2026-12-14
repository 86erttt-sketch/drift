package com.example.shutoku

import android.content.res.AssetManager
import android.opengl.Matrix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

data class LandmarkPlacement(
    val id: String,
    val assetKey: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val yawDeg: Float,
    val scale: Float = 1f,
    val maxDrawDist: Float = 320f,
    val isTavernMain: Boolean = false
)

class MeshPartSpec(
    val mesh: IndexedMesh,
    val material: MaterialRuntime
)

class AssetMeshBundle(
    val key: String,
    val parts: List<MeshPartSpec>,
    val boundingRadius: Float,
    val maxHeight: Float
) {
    fun release() {
        for (i in 0 until parts.size) {
            parts[i].mesh.release()
        }
    }
}

class LandmarkInstance(
    val placement: LandmarkPlacement,
    val bundle: AssetMeshBundle,
    val worldMatrix: FloatArray,
    val worldAabb: Aabb
)

/**
 * Единый менеджер 3D-архитектуры и уличного окружения Японии из GLB:
 * - Загружает каждую уникальную 3D-модель ровно ОДИН раз в видеопамять и переиспользует
 *   геометрию и текстурные атласы во множестве композиций (без дублирования VRAM)
 * - Поддерживает многоматериальные GLB (стекло, металл, светящиеся вывески, витрины автоматов)
 * - Выполняет Frustum Culling по AABB и отсечение по дальности в зависимости от размера объекта и QualityLevel
 * - Интегрирует все 10 новых японских моделей из пакета + квартал Japanese Tavern (OPT + LOD)
 */
class LandmarkPropManager {
    private val bundles = HashMap<String, AssetMeshBundle>(16)
    private var tavernLodBundle: AssetMeshBundle? = null
    private var tavernContextParts: List<MeshPartSpec> = emptyList()

    val instances = ArrayList<LandmarkInstance>(128)
    val lanternLights = ArrayList<WorldPointLight>(48)

    var loaded: Boolean = false
        private set
    var statusNote: String = ""
        private set

    fun load(assets: AssetManager, texManager: TextureManager, track: Track) {
        release()
        try {
            val modelFiles = arrayOf(
                "tavern_opt" to "japanese_tavern_opt.glb",
                "jp_building" to "jp_building.glb",
                "jp_old_store" to "jp_old_store.glb",
                "jp_bakery" to "jp_bakery_shop.glb",
                "jp_ramen" to "jp_ramen_yatai.glb",
                "jp_vending" to "jp_vending.glb",
                "jp_traffic_light" to "jp_traffic_light.glb",
                "jp_elec_pole" to "jp_elec_pole.glb",
                "jp_wire_poles" to "jp_wire_poles.glb",
                "jp_sign_cluster" to "jp_street_sign_cluster.glb",
                "jp_backstreet" to "jp_backstreet_alley.glb"
            )

            for ((key, fileName) in modelFiles) {
                val asset = loadOptionalGlb(assets, arrayOf(fileName, "models/$fileName"))
                if (asset != null) {
                    val isUnlitTavern = (key == "tavern_opt")
                    bundles[key] = buildBundleFromAsset(key, asset, texManager, unlitNight = isUnlitTavern)
                }
            }

            val tavernLodAsset = loadOptionalGlb(assets, arrayOf("japanese_tavern_lod.glb", "models/japanese_tavern_lod.glb"))
            if (tavernLodAsset != null) {
                tavernLodBundle = buildBundleFromAsset("tavern_lod", tavernLodAsset, texManager, unlitNight = true)
            }

            tavernContextParts = buildTavernContextParts(texManager)

            buildJapaneseStreetEnvironments(track)

            instances.sortBy { it.placement.assetKey }

            loaded = instances.isNotEmpty()
            statusNote = "JP Env loaded: ${bundles.size} models, ${instances.size} props"
        } catch (t: Throwable) {
            statusNote = "JP Env error: ${t.message}"
            release()
        }
    }

    private fun addInstance(
        track: Track,
        id: String,
        assetKey: String,
        seg: Int,
        side: Float,
        offset: Float,
        yawOffsetDeg: Float = 0f,
        scale: Float = 1f,
        maxDrawDist: Float = 300f,
        isTavernMain: Boolean = false,
        lightColor: FloatArray? = null,
        lightY: Float = 3.8f,
        lightForwardPush: Float = 2.5f
    ) {
        val bundle = bundles[assetKey] ?: return
        val i = ((seg % track.n) + track.n) % track.n
        val lx = track.lx(i)
        val lz = track.lz(i)
        val px = track.cx[i] + lx * side * offset
        val pz = track.cz[i] + lz * side * offset

        val toRx = -lx * side
        val toRz = -lz * side
        val baseYaw = Math.toDegrees(atan2(toRx.toDouble(), toRz.toDouble())).toFloat()
        val finalYaw = baseYaw + yawOffsetDeg

        val wm = FloatArray(16)
        Matrix.setIdentityM(wm, 0)
        Matrix.translateM(wm, 0, px, 0f, pz)
        Matrix.rotateM(wm, 0, finalYaw, 0f, 1f, 0f)
        Matrix.scaleM(wm, 0, scale, scale, scale)

        val r = bundle.boundingRadius * scale * 1.12f
        val h = bundle.maxHeight * scale + 1.0f
        val aabb = Aabb(px - r, -0.5f, pz - r, px + r, h, pz + r)
        instances.add(LandmarkInstance(
            LandmarkPlacement(id, assetKey, px, 0f, pz, finalYaw, scale, maxDrawDist, isTavernMain),
            bundle,
            wm,
            aabb
        ))

        if (lightColor != null && lanternLights.size < 44) {
            val rad = Math.toRadians(finalYaw.toDouble()).toFloat()
            val lpx = px + sin(rad) * lightForwardPush
            val lpz = pz + cos(rad) * lightForwardPush
            lanternLights.add(WorldPointLight(lpx, lightY, lpz, lightColor[0], lightColor[1], lightColor[2]))
        }
    }

    private fun buildJapaneseStreetEnvironments(track: Track) {
        // 1. Два угловых квартала Japanese Tavern (Старт Секция A + Город Секция C)
        addInstance(
            track, "tavern_start", "tavern_opt", seg = 7, side = -1f, offset = 29.0f,
            yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 420f, isTavernMain = true,
            lightColor = floatArrayOf(1.0f, 0.74f, 0.40f), lightY = 4.2f, lightForwardPush = 14.8f
        )
        addInstance(
            track, "tavern_city_c", "tavern_opt", seg = 748, side = -1f, offset = 28.0f,
            yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 420f, isTavernMain = true,
            lightColor = floatArrayOf(1.0f, 0.74f, 0.40f), lightY = 4.2f, lightForwardPush = 14.8f
        )

        // 2. Японские магазины, пекарни, раменные Yatai и переулки вдоль всех 3 секций трассы
        addInstance(
            track, "start_ramen", "jp_ramen", seg = 5, side = 1f, offset = 17.8f,
            yawOffsetDeg = -14f, scale = 1.0f, maxDrawDist = 280f,
            lightColor = floatArrayOf(1.0f, 0.64f, 0.28f), lightY = 3.4f, lightForwardPush = 4.5f
        )
        addInstance(
            track, "start_vending_1", "jp_vending", seg = 8, side = 1f, offset = 13.6f,
            yawOffsetDeg = 6f, scale = 1.0f, maxDrawDist = 180f,
            lightColor = floatArrayOf(0.75f, 0.88f, 1.0f), lightY = 1.8f, lightForwardPush = 1.2f
        )
        addInstance(
            track, "start_bakery", "jp_bakery", seg = 10, side = 1f, offset = 17.6f,
            yawOffsetDeg = 4f, scale = 1.05f, maxDrawDist = 280f,
            lightColor = floatArrayOf(1.0f, 0.78f, 0.44f), lightY = 3.2f, lightForwardPush = 4.6f
        )

        // Секция A
        addInstance(
            track, "secA_building_1", "jp_building", seg = 78, side = -1f, offset = 27.5f,
            yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 380f
        )
        addInstance(
            track, "secA_store_1", "jp_old_store", seg = 96, side = 1f, offset = 17.2f,
            yawOffsetDeg = 0f, scale = 1.05f, maxDrawDist = 270f,
            lightColor = floatArrayOf(1.0f, 0.76f, 0.42f), lightY = 3.5f, lightForwardPush = 4.4f
        )
        addInstance(
            track, "secA_vending_2", "jp_vending", seg = 99, side = 1f, offset = 13.5f,
            yawOffsetDeg = -10f, scale = 1.0f, maxDrawDist = 175f
        )
        addInstance(
            track, "secA_building_2", "jp_building", seg = 165, side = 1f, offset = 28.0f,
            yawOffsetDeg = 90f, scale = 1.05f, maxDrawDist = 380f
        )
        addInstance(
            track, "secA_ramen_2", "jp_ramen", seg = 235, side = -1f, offset = 17.6f,
            yawOffsetDeg = 12f, scale = 1.0f, maxDrawDist = 270f,
            lightColor = floatArrayOf(1.0f, 0.62f, 0.26f), lightY = 3.4f, lightForwardPush = 4.4f
        )
        addInstance(
            track, "secA_backstreet_1", "jp_backstreet", seg = 240, side = -1f, offset = 16.5f,
            yawOffsetDeg = -90f, scale = 1.0f, maxDrawDist = 240f
        )

        // Техническая дрифт-секция B
        addInstance(
            track, "secB_bakery_1", "jp_bakery", seg = 365, side = 1f, offset = 15.2f,
            yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 260f,
            lightColor = floatArrayOf(1.0f, 0.80f, 0.46f), lightY = 3.2f, lightForwardPush = 4.2f
        )
        addInstance(
            track, "secB_vending_1", "jp_vending", seg = 368, side = 1f, offset = 11.2f,
            yawOffsetDeg = 8f, scale = 1.0f, maxDrawDist = 170f,
            lightColor = floatArrayOf(0.75f, 0.90f, 1.0f), lightY = 1.8f, lightForwardPush = 1.1f
        )
        addInstance(
            track, "secB_store_1", "jp_old_store", seg = 425, side = -1f, offset = 15.0f,
            yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 260f,
            lightColor = floatArrayOf(1.0f, 0.74f, 0.38f), lightY = 3.4f, lightForwardPush = 4.2f
        )
        addInstance(
            track, "secB_backstreet_1", "jp_backstreet", seg = 485, side = 1f, offset = 14.2f,
            yawOffsetDeg = -90f, scale = 1.05f, maxDrawDist = 240f
        )
        addInstance(
            track, "secB_ramen_1", "jp_ramen", seg = 535, side = -1f, offset = 15.4f,
            yawOffsetDeg = -15f, scale = 1.0f, maxDrawDist = 260f,
            lightColor = floatArrayOf(1.0f, 0.62f, 0.25f), lightY = 3.4f, lightForwardPush = 4.3f
        )
        addInstance(
            track, "secB_building_1", "jp_building", seg = 595, side = 1f, offset = 25.5f,
            yawOffsetDeg = 180f, scale = 0.96f, maxDrawDist = 360f
        )
        addInstance(
            track, "secB_store_2", "jp_old_store", seg = 630, side = -1f, offset = 15.2f,
            yawOffsetDeg = 0f, scale = 1.02f, maxDrawDist = 260f
        )

        // Городская секция C
        addInstance(
            track, "secC_bakery_1", "jp_bakery", seg = 724, side = 1f, offset = 15.8f,
            yawOffsetDeg = 0f, scale = 1.05f, maxDrawDist = 260f,
            lightColor = floatArrayOf(1.0f, 0.78f, 0.44f), lightY = 3.2f, lightForwardPush = 4.3f
        )
        addInstance(
            track, "secC_backstreet_1", "jp_backstreet", seg = 754, side = 1f, offset = 15.0f,
            yawOffsetDeg = 90f, scale = 1.0f, maxDrawDist = 240f
        )
        addInstance(
            track, "secC_ramen_1", "jp_ramen", seg = 795, side = -1f, offset = 16.5f,
            yawOffsetDeg = 10f, scale = 1.0f, maxDrawDist = 270f,
            lightColor = floatArrayOf(1.0f, 0.64f, 0.26f), lightY = 3.4f, lightForwardPush = 4.4f
        )
        addInstance(
            track, "secC_vending_1", "jp_vending", seg = 798, side = -1f, offset = 12.2f,
            yawOffsetDeg = -6f, scale = 1.0f, maxDrawDist = 175f,
            lightColor = floatArrayOf(0.75f, 0.90f, 1.0f), lightY = 1.8f, lightForwardPush = 1.1f
        )
        addInstance(
            track, "secC_building_1", "jp_building", seg = 832, side = 1f, offset = 27.0f,
            yawOffsetDeg = 270f, scale = 1.0f, maxDrawDist = 380f
        )
        addInstance(
            track, "secC_store_1", "jp_old_store", seg = 918, side = 1f, offset = 16.8f,
            yawOffsetDeg = 0f, scale = 1.05f, maxDrawDist = 270f,
            lightColor = floatArrayOf(1.0f, 0.76f, 0.42f), lightY = 3.4f, lightForwardPush = 4.4f
        )
        addInstance(
            track, "secC_vending_2", "jp_vending", seg = 944, side = -1f, offset = 13.4f,
            yawOffsetDeg = 5f, scale = 1.0f, maxDrawDist = 180f,
            lightColor = floatArrayOf(0.75f, 0.88f, 1.0f), lightY = 1.8f, lightForwardPush = 1.1f
        )

        // 3. Японские светофоры и дорожные знаки
        val trafficSegs = intArrayOf(11, 75, 130, 220, 355, 455, 560, 675, 745, 818, 925)
        for ((idx, s) in trafficSegs.withIndex()) {
            val side = if (idx % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.55f
            addInstance(
                track, "jp_tl_$idx", "jp_traffic_light", seg = s, side = side, offset = off,
                yawOffsetDeg = 90f, scale = 1.0f, maxDrawDist = 220f
            )
        }

        val signSegs = intArrayOf(3, 68, 152, 290, 390, 505, 615, 718, 780, 862, 948)
        for ((idx, s) in signSegs.withIndex()) {
            val side = if (idx % 2 == 0) -1f else 1f
            val off = track.halfWidth[s] + 1.45f
            addInstance(
                track, "jp_sign_$idx", "jp_sign_cluster", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 200f
            )
        }

        // 4. Японские столбы ЛЭП с трансформаторами и проводами
        for (s in 6 until track.n step 26) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            if (s in 5..9 || s in 746..750) continue
            val side = if ((s / 26) % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.85f
            val useWires = ((s / 26) % 2 == 0)
            val key = if (useWires) "jp_wire_poles" else "jp_elec_pole"
            val yawOff = if (useWires) 90f else 0f
            addInstance(
                track, "jp_pole_$s", key, seg = s, side = side, offset = off,
                yawOffsetDeg = yawOff, scale = 1.0f, maxDrawDist = 250f
            )
        }
    }

    private fun loadOptionalGlb(assets: AssetManager, candidates: Array<String>): ModelAsset? {
        for (p in candidates) {
            try {
                assets.open(p).close()
                return ModelLoaderRegistry.load(assets, p)
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun buildBundleFromAsset(
        key: String,
        asset: ModelAsset,
        texManager: TextureManager,
        unlitNight: Boolean
    ): AssetMeshBundle {
        val glTexIds = IntArray(asset.images.size) { idx ->
            texManager.uploadEncodedImage(asset.images[idx].bytes)
        }

        val matRuntimes = Array(asset.materials.size) { idx ->
            val def = asset.materials[idx]
            val hasTex = def.baseColorImageIndex in glTexIds.indices
            val texId = if (hasTex) glTexIds[def.baseColorImageIndex] else texManager.whiteTexId
            val hasEmi = (def.emissive[0] + def.emissive[1] + def.emissive[2]) > 0.01f
            MaterialRuntime(
                name = def.name,
                textureId = texId,
                hasTexture = hasTex,
                baseColor = floatArrayOf(def.baseColor[0], def.baseColor[1], def.baseColor[2]),
                opacity = 1f,
                metallic = def.metallic,
                roughness = def.roughness,
                clearcoat = if (def.metallic > 0.4f) 0.25f else 0f,
                emissiveColor = floatArrayOf(def.emissive[0], def.emissive[1], def.emissive[2]),
                emissiveStrength = if (hasEmi) 1.0f else 0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = def.doubleSided,
                ignoreTextureAlpha = true,
                unlitNightMix = if (unlitNight) 1.0f else 0.0f
            )
        }

        val fallbackMat = MaterialRuntime(
            name = "${key}_fallback",
            textureId = texManager.whiteTexId,
            hasTexture = false,
            unlitNightMix = if (unlitNight) 1.0f else 0.0f
        )

        val parts = ArrayList<MeshPartSpec>()
        var maxR = 1.0f
        var maxH = 1.0f

        for (node in asset.nodes) {
            for (prim in node.primitives) {
                val mesh = IndexedMesh(prim.vertices, prim.indices)
                val mat = matRuntimes.getOrNull(prim.materialIndex) ?: fallbackMat
                parts.add(MeshPartSpec(mesh, mat))
                val rx = max(kotlin.math.abs(prim.aabb.minX), kotlin.math.abs(prim.aabb.maxX))
                val rz = max(kotlin.math.abs(prim.aabb.minZ), kotlin.math.abs(prim.aabb.maxZ))
                val r = kotlin.math.sqrt(rx * rx + rz * rz)
                if (r > maxR) maxR = r
                if (prim.aabb.maxY > maxH) maxH = prim.aabb.maxY
            }
        }

        return AssetMeshBundle(key, parts, maxR, maxH)
    }

    private fun buildTavernContextParts(texManager: TextureManager): List<MeshPartSpec> {
        val concB = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val glowB = WorldBatchBuilder()

        concB.boxWorldUv(-1.2f, 0.08f, -0.8f, 32.0f, 0.16f, 33.0f, uvScale = 0.12f)
        concB.boxWorldUv(-2.2f, 5.4f, -2.0f, 19.6f, 10.8f, 21.8f, uvScale = 0.10f)
        concB.boxWorldUv(-2.2f, 3.8f, -2.0f, 20.4f, 0.36f, 22.6f, uvScale = 0.12f)
        concB.boxWorldUv(-2.2f, 7.4f, -2.0f, 20.4f, 0.36f, 22.6f, uvScale = 0.12f)
        concB.boxWorldUv(-2.2f, 11.1f, -2.0f, 20.2f, 0.65f, 22.4f, uvScale = 0.12f)
        concB.boxWorldUv(-5.4f, 12.6f, 5.0f, 9.6f, 5.2f, 10.0f, uvScale = 0.11f)

        for (dy in floatArrayOf(3.2f, 6.4f, 9.6f)) {
            concB.boxWorldUv(-13.8f, dy, 4.2f, 6.2f, 0.34f, 15.5f, uvScale = 0.12f)
            metalB.boxWorldUv(-16.8f, dy + 0.55f, 4.2f, 0.16f, 0.85f, 15.5f, uvScale = 0.2f)
            glowB.boxWorldUv(-13.8f, dy - 0.22f, 4.2f, 0.35f, 0.10f, 11.0f, uvScale = 0.2f)
        }
        for (pz in floatArrayOf(-3.2f, 4.2f, 11.6f)) {
            concB.boxWorldUv(-16.6f, 4.8f, pz, 0.55f, 9.6f, 0.55f, uvScale = 0.12f)
            concB.boxWorldUv(-11.0f, 4.8f, pz, 0.55f, 9.6f, 0.55f, uvScale = 0.12f)
        }
        for (lx in floatArrayOf(-4.5f, -1.5f, 1.5f, 4.5f)) {
            glowB.boxWorldUv(lx, 3.15f, 14.4f, 0.34f, 0.52f, 0.34f, uvScale = 0.2f)
        }

        val out = ArrayList<MeshPartSpec>(3)
        out.add(MeshPartSpec(
            concB.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
            MaterialRuntime("tavern_ctx_conc", texManager.whiteTexId, false, floatArrayOf(0.24f, 0.25f, 0.28f), roughness = 0.84f)
        ))
        out.add(MeshPartSpec(
            metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
            MaterialRuntime("tavern_ctx_metal", texManager.whiteTexId, false, floatArrayOf(0.11f, 0.12f, 0.15f), metallic = 0.72f, roughness = 0.32f)
        ))
        out.add(MeshPartSpec(
            glowB.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
            MaterialRuntime("tavern_ctx_glow", texManager.whiteTexId, false, floatArrayOf(1.0f, 0.78f, 0.48f), emissiveColor = floatArrayOf(1.55f, 0.96f, 0.46f), emissiveStrength = 1.0f)
        ))
        return out
    }

    fun selectPartsForInstance(inst: LandmarkInstance, distSq: Float, quality: QualityLevel): List<MeshPartSpec>? {
        val distScale = when (quality) {
            QualityLevel.LOW -> 0.58f
            QualityLevel.MEDIUM -> 0.78f
            QualityLevel.HIGH -> 1.0f
            QualityLevel.ULTRA -> 1.15f
        }
        val maxD = inst.placement.maxDrawDist * distScale
        if (distSq > maxD * maxD) return null

        if (inst.placement.isTavernMain) {
            val lodCutoff = if (quality == QualityLevel.LOW) 95f else 165f
            if (distSq > lodCutoff * lodCutoff && tavernLodBundle != null) {
                return tavernLodBundle!!.parts
            }
        }
        return inst.bundle.parts
    }

    fun getTavernContext(): List<MeshPartSpec> = tavernContextParts

    fun release() {
        for (b in bundles.values) b.release()
        bundles.clear()
        tavernLodBundle?.release()
        tavernLodBundle = null
        for (p in tavernContextParts) p.mesh.release()
        tavernContextParts = emptyList()
        instances.clear()
        lanternLights.clear()
        loaded = false
    }
}

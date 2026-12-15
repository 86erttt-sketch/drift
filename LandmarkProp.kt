package com.example.shutoku

import android.content.res.AssetManager
import android.opengl.Matrix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class LandmarkPlacement(
    val id: String,
    val assetKey: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val yawDeg: Float,
    val scale: Float = 1f,
    val maxDrawDist: Float = 260f,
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
 * Процедурный менеджер текстурированных японских уличных объектов:
 * - Автоматы Jihanki с реальной 1K-текстурой витрин банок и напитков (из streetPropAtlas)
 * - Японские консольные светофоры с детализированными линзами
 * - Японские дорожные знаки (止まれ STOP, P 24H)
 * - Столбы ЛЭП с траверсами, трансформаторами, изоляторами и провисающими кабелями
 * - Уличные мусорные баки, электрощитки и столбики со световозвращателями
 */
class LandmarkPropManager {
    private val bundles = HashMap<String, AssetMeshBundle>(12)

    val instances = ArrayList<LandmarkInstance>(180)
    val lanternLights = ArrayList<WorldPointLight>(48)

    var loaded: Boolean = false
        private set
    var statusNote: String = ""
        private set

    fun load(assets: AssetManager, texManager: TextureManager, track: Track, propAtlasTexId: Int) {
        release()
        try {
            bundles["jp_vending"] = buildVendingMachineBundle(texManager, propAtlasTexId)
            bundles["jp_pole_wires"] = buildUtilityPoleBundle(texManager, withSpanWires = true)
            bundles["jp_pole_box"] = buildUtilityPoleBundle(texManager, withSpanWires = false)
            bundles["jp_traffic_light"] = buildTrafficLightBundle(texManager, propAtlasTexId)
            bundles["jp_street_sign"] = buildStreetSignBundle(texManager, propAtlasTexId)
            bundles["jp_street_cluster"] = buildStreetClutterBundle(texManager)

            populateJapaneseStreetProps(track)
            instances.sortBy { it.placement.assetKey }

            loaded = instances.isNotEmpty()
            statusNote = "JP Street Kit: ${bundles.size} textured kits, ${instances.size} instances"
        } catch (t: Throwable) {
            statusNote = "JP Props error: ${t.message}"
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
        maxDrawDist: Float = 240f,
        lightColor: FloatArray? = null,
        lightY: Float = 2.0f,
        lightForwardPush: Float = 1.2f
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
        Matrix.translateM(wm, 0, px, 0.16f, pz)
        Matrix.rotateM(wm, 0, finalYaw, 0f, 1f, 0f)
        Matrix.scaleM(wm, 0, scale, scale, scale)

        val r = bundle.boundingRadius * scale * 1.15f
        val h = bundle.maxHeight * scale + 0.8f
        val aabb = Aabb(px - r, -0.3f, pz - r, px + r, h, pz + r)
        instances.add(LandmarkInstance(
            LandmarkPlacement(id, assetKey, px, 0.16f, pz, finalYaw, scale, maxDrawDist, false),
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

    private fun populateJapaneseStreetProps(track: Track) {
        // 1. Парные автоматы Jihanki на тротуарах (рядом с жилыми домами и торговыми улицами)
        val vendingSegs = intArrayOf(6, 10, 76, 98, 138, 162, 196, 236, 276, 326, 366, 402, 426, 462, 486, 512, 536, 582, 628, 725, 750, 796, 834, 864, 920, 945)
        for ((idx, s) in vendingSegs.withIndex()) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if (idx % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 2.65f
            val coolLight = (idx % 3 != 1)
            val lCol = if (coolLight) floatArrayOf(0.80f, 0.92f, 1.0f) else floatArrayOf(1.0f, 0.86f, 0.62f)
            addInstance(
                track, "jp_vm_$idx", "jp_vending", seg = s, side = side, offset = off,
                yawOffsetDeg = if (idx % 2 == 0) 3f else -4f, scale = 1.0f, maxDrawDist = 175f,
                lightColor = if (idx % 2 == 0) lCol else null, lightY = 1.75f, lightForwardPush = 1.15f
            )
        }

        // 2. Японские консольные светофоры
        val trafficSegs = intArrayOf(11, 74, 132, 222, 355, 455, 560, 675, 745, 818, 926)
        for ((idx, s) in trafficSegs.withIndex()) {
            val side = if (idx % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.48f
            addInstance(
                track, "jp_tl_$idx", "jp_traffic_light", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 230f
            )
        }

        // 3. Японские дорожные знаки (止まれ STOP / P 24H)
        val signSegs = intArrayOf(3, 66, 148, 286, 388, 504, 612, 718, 778, 860, 948)
        for ((idx, s) in signSegs.withIndex()) {
            val side = if (idx % 2 == 0) -1f else 1f
            val off = track.halfWidth[s] + 1.42f
            addInstance(
                track, "jp_sg_$idx", "jp_street_sign", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 195f
            )
        }

        // 4. Уличные мусорные баки, столбики и электрощиты
        for (s in 16 until track.n step 26) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if ((s / 26) % 2 == 0) -1f else 1f
            val off = track.halfWidth[s] + 1.55f
            addInstance(
                track, "jp_cl_$s", "jp_street_cluster", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 165f
            )
        }

        // 5. Японские электрические столбы с проводами вдоль улиц
        for (s in 8 until track.n step 20) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if ((s / 20) % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.85f
            val key = "jp_pole_box"
            addInstance(
                track, "jp_pl_$s", key, seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 250f
            )
        }
    }

    /** Парные текстурированные автоматы Jihanki (слоты 0 и 1 атласа streetPropAtlas). */
    private fun buildVendingMachineBundle(texManager: TextureManager, propAtlasTexId: Int): AssetMeshBundle {
        val bodyWhite = WorldBatchBuilder()
        val bodyRed = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val frontAtlas = WorldBatchBuilder()

        // Корпуса двух автоматов + урна для банок
        bodyWhite.boxWorldUv(-0.62f, 1.05f, 0f, 1.08f, 2.06f, 0.78f, uvScale = 0.25f)
        bodyRed.boxWorldUv(0.58f, 1.02f, 0.02f, 1.04f, 2.00f, 0.76f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.62f, 0.07f, 0f, 1.12f, 0.14f, 0.82f, uvScale = 0.3f)
        metalB.boxWorldUv(0.58f, 0.07f, 0.02f, 1.08f, 0.14f, 0.80f, uvScale = 0.3f)
        metalB.boxWorldUv(1.36f, 0.56f, 0.04f, 0.44f, 1.08f, 0.58f, uvScale = 0.3f)

        // Лицевая светящаяся панель автомата #1 (Слот 0: u = 0.004..0.246, v = 0.004..0.496)
        frontAtlas.quadUv(
            -1.15f, 0.12f, 0.405f, 0.004f, 0.496f,
            -0.09f, 0.12f, 0.405f, 0.246f, 0.496f,
            -0.09f, 2.04f, 0.405f, 0.246f, 0.004f,
            -1.15f, 2.04f, 0.405f, 0.004f, 0.004f,
            0f, 0f, 1f
        )
        // Лицевая светящаяся панель автомата #2 (Слот 1: u = 0.254..0.496, v = 0.004..0.496)
        frontAtlas.quadUv(
            0.07f, 0.12f, 0.415f, 0.254f, 0.496f,
            1.09f, 0.12f, 0.415f, 0.496f, 0.496f,
            1.09f, 2.00f, 0.415f, 0.496f, 0.004f,
            0.07f, 2.00f, 0.415f, 0.254f, 0.004f,
            0f, 0f, 1f
        )

        val parts = listOf(
            MeshPartSpec(
                bodyWhite.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("vm_white", texManager.whiteTexId, false, floatArrayOf(0.80f, 0.84f, 0.90f), metallic = 0.35f, roughness = 0.28f, clearcoat = 0.45f)
            ),
            MeshPartSpec(
                bodyRed.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("vm_red", texManager.whiteTexId, false, floatArrayOf(0.72f, 0.13f, 0.14f), metallic = 0.32f, roughness = 0.30f, clearcoat = 0.45f)
            ),
            MeshPartSpec(
                metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("vm_metal", texManager.whiteTexId, false, floatArrayOf(0.14f, 0.16f, 0.20f), metallic = 0.72f, roughness = 0.34f)
            ),
            MeshPartSpec(
                frontAtlas.buildBatch(WorldMaterialType.PROP_ATLAS)!!.mesh,
                MaterialRuntime(
                    name = "vm_front_textured",
                    textureId = propAtlasTexId,
                    hasTexture = true,
                    baseColor = floatArrayOf(1f, 1f, 1f),
                    metallic = 0.12f,
                    roughness = 0.18f,
                    clearcoat = 0.85f,
                    unlitNightMix = 1.0f // Слегка самосветящаяся витрина напитков в темноте!
                )
            )
        )
        return AssetMeshBundle("jp_vending", parts, 1.75f, 2.2f)
    }

    private fun buildUtilityPoleBundle(texManager: TextureManager, withSpanWires: Boolean): AssetMeshBundle {
        val poleConc = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val wireB = WorldBatchBuilder()
        val lampGlow = WorldBatchBuilder()

        val h = 11.4f
        poleConc.boxWorldUv(0f, 0.45f, 0f, 0.44f, 0.90f, 0.44f, uvScale = 0.2f)
        poleConc.boxWorldUv(0f, 3.4f, 0f, 0.32f, 5.8f, 0.32f, uvScale = 0.2f)
        poleConc.boxWorldUv(0f, 8.8f, 0f, 0.24f, 5.2f, 0.24f, uvScale = 0.2f)

        for (ty in floatArrayOf(9.2f, 10.3f, 11.1f)) {
            metalB.boxWorldUv(0f, ty, 0f, 0.12f, 0.12f, 2.15f, uvScale = 0.25f)
            metalB.cable(0f, ty - 0.55f, 0f, 0f, ty, 0.82f, 0.03f)
            metalB.cable(0f, ty - 0.55f, 0f, 0f, ty, -0.82f, 0.03f)
            for (iz in floatArrayOf(-0.92f, -0.45f, 0.45f, 0.92f)) {
                poleConc.boxWorldUv(0f, ty + 0.14f, iz, 0.11f, 0.18f, 0.11f, uvScale = 0.3f)
            }
        }

        metalB.boxWorldUv(0.38f, 7.6f, 0f, 0.54f, 0.96f, 0.54f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.28f, 6.2f, 0.22f, 0.36f, 0.68f, 0.28f, uvScale = 0.25f)

        metalB.boxWorldUv(0f, 5.55f, 0.68f, 0.10f, 0.10f, 1.35f, uvScale = 0.25f)
        lampGlow.boxWorldUv(0f, 5.46f, 1.18f, 0.24f, 0.08f, 0.48f, uvScale = 0.3f)

        if (withSpanWires) {
            val halfSpan = 8.4f
            for (wy in floatArrayOf(9.35f, 10.45f, 11.25f)) {
                for (wz in floatArrayOf(-0.88f, 0f, 0.88f)) {
                    wireB.cable(-halfSpan, wy, wz, 0f, wy - 0.42f, wz, 0.024f)
                    wireB.cable(0f, wy - 0.42f, wz, halfSpan, wy, wz, 0.024f)
                }
            }
        }

        val parts = ArrayList<MeshPartSpec>(4)
        parts.add(MeshPartSpec(
            poleConc.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
            MaterialRuntime("jp_pole_conc", texManager.whiteTexId, false, floatArrayOf(0.46f, 0.48f, 0.51f), roughness = 0.85f)
        ))
        parts.add(MeshPartSpec(
            metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
            MaterialRuntime("jp_pole_metal", texManager.whiteTexId, false, floatArrayOf(0.18f, 0.20f, 0.24f), metallic = 0.72f, roughness = 0.36f)
        ))
        parts.add(MeshPartSpec(
            lampGlow.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
            MaterialRuntime("jp_pole_lamp", texManager.whiteTexId, false, floatArrayOf(1.0f, 0.90f, 0.74f), emissiveColor = floatArrayOf(1.45f, 1.25f, 0.92f), emissiveStrength = 1.0f)
        ))
        if (withSpanWires) {
            parts.add(MeshPartSpec(
                wireB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("jp_pole_wires", texManager.whiteTexId, false, floatArrayOf(0.08f, 0.09f, 0.11f), metallic = 0.45f, roughness = 0.50f)
            ))
        }
        return AssetMeshBundle(if (withSpanWires) "jp_pole_wires" else "jp_pole_box", parts, if (withSpanWires) 8.6f else 1.8f, h + 0.5f)
    }

    /** Японский консольный светофор с текстурированной панелью линз (Слот 5 атласа). */
    private fun buildTrafficLightBundle(texManager: TextureManager, propAtlasTexId: Int): AssetMeshBundle {
        val poleB = WorldBatchBuilder()
        val housingB = WorldBatchBuilder()
        val lensFaceB = WorldBatchBuilder()

        poleB.boxWorldUv(0f, 3.4f, 0f, 0.22f, 6.8f, 0.22f, uvScale = 0.25f)
        poleB.boxWorldUv(0f, 6.25f, 1.85f, 0.14f, 0.14f, 3.7f, uvScale = 0.25f)
        poleB.cable(0f, 5.2f, 0.1f, 0f, 6.25f, 2.5f, 0.035f)

        poleB.boxWorldUv(0f, 6.15f, 3.35f, 0.18f, 0.58f, 1.50f, uvScale = 0.25f)
        housingB.boxWorldUv(-0.08f, 6.15f, 3.35f, 0.16f, 0.46f, 1.38f, uvScale = 0.25f)

        // Текстурированные линзы светофора (Слот 5: u = 0.254..0.496, v = 0.504..0.996 — поворот на 90° для горизонтального блока)
        lensFaceB.quadUv(
            -0.17f, 5.93f, 2.68f, 0.254f, 0.504f,
            -0.17f, 5.93f, 4.02f, 0.254f, 0.996f,
            -0.17f, 6.37f, 4.02f, 0.496f, 0.996f,
            -0.17f, 6.37f, 2.68f, 0.496f, 0.504f,
            -1f, 0f, 0f
        )

        housingB.boxWorldUv(0f, 3.15f, 0.34f, 0.26f, 0.72f, 0.30f, uvScale = 0.25f)

        val parts = listOf(
            MeshPartSpec(
                poleB.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("tl_pole", texManager.whiteTexId, false, floatArrayOf(0.76f, 0.79f, 0.83f), metallic = 0.55f, roughness = 0.36f)
            ),
            MeshPartSpec(
                housingB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("tl_box", texManager.whiteTexId, false, floatArrayOf(0.12f, 0.14f, 0.17f), metallic = 0.65f, roughness = 0.35f)
            ),
            MeshPartSpec(
                lensFaceB.buildBatch(WorldMaterialType.PROP_ATLAS)!!.mesh,
                MaterialRuntime("tl_lenses", propAtlasTexId, true, floatArrayOf(1f, 1f, 1f), metallic = 0.1f, roughness = 0.2f, unlitNightMix = 1.0f)
            )
        )
        return AssetMeshBundle("jp_traffic_light", parts, 4.1f, 6.9f)
    }

    /** Японские дорожные знаки 止まれ STOP и P 24H из текстурного атласа (Слот 6). */
    private fun buildStreetSignBundle(texManager: TextureManager, propAtlasTexId: Int): AssetMeshBundle {
        val poleB = WorldBatchBuilder()
        val signFaceB = WorldBatchBuilder()

        poleB.boxWorldUv(0f, 1.85f, 0f, 0.10f, 3.7f, 0.10f, uvScale = 0.3f)
        poleB.boxWorldUv(-0.04f, 3.15f, 0f, 0.05f, 1.38f, 0.88f, uvScale = 0.3f)

        // Слот 6 (u = 0.504..0.746, v = 0.504..0.996)
        signFaceB.quadUv(
            -0.08f, 2.48f, -0.43f, 0.504f, 0.996f,
            -0.08f, 2.48f,  0.43f, 0.746f, 0.996f,
            -0.08f, 3.82f,  0.43f, 0.746f, 0.504f,
            -0.08f, 3.82f, -0.43f, 0.504f, 0.504f,
            -1f, 0f, 0f
        )

        val parts = listOf(
            MeshPartSpec(
                poleB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("sign_pole", texManager.whiteTexId, false, floatArrayOf(0.58f, 0.62f, 0.68f), metallic = 0.72f, roughness = 0.32f)
            ),
            MeshPartSpec(
                signFaceB.buildBatch(WorldMaterialType.PROP_ATLAS)!!.mesh,
                MaterialRuntime("sign_face", propAtlasTexId, true, floatArrayOf(1f, 1f, 1f), metallic = 0.12f, roughness = 0.38f)
            )
        )
        return AssetMeshBundle("jp_street_sign", parts, 0.8f, 3.9f)
    }

    private fun buildStreetClutterBundle(texManager: TextureManager): AssetMeshBundle {
        val metalB = WorldBatchBuilder()
        val concB = WorldBatchBuilder()
        val reflB = WorldBatchBuilder()

        for (oz in floatArrayOf(-1.6f, 0f, 1.6f)) {
            metalB.boxWorldUv(0.15f, 0.42f, oz, 0.12f, 0.84f, 0.12f, uvScale = 0.3f)
            reflB.boxWorldUv(0.15f, 0.72f, oz, 0.135f, 0.10f, 0.135f, uvScale = 0.3f)
        }
        concB.boxWorldUv(-0.45f, 0.65f, -0.75f, 0.62f, 1.30f, 0.95f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.42f, 0.48f, 0.55f, 0.56f, 0.96f, 0.62f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.42f, 0.48f, 1.25f, 0.56f, 0.96f, 0.62f, uvScale = 0.25f)

        val parts = listOf(
            MeshPartSpec(
                metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("clutter_metal", texManager.whiteTexId, false, floatArrayOf(0.20f, 0.23f, 0.28f), metallic = 0.65f, roughness = 0.38f)
            ),
            MeshPartSpec(
                concB.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("clutter_conc", texManager.whiteTexId, false, floatArrayOf(0.45f, 0.48f, 0.52f), roughness = 0.82f)
            ),
            MeshPartSpec(
                reflB.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
                MaterialRuntime("clutter_refl", texManager.whiteTexId, false, floatArrayOf(1.0f, 0.62f, 0.18f), emissiveColor = floatArrayOf(1.1f, 0.62f, 0.16f), emissiveStrength = 1.0f)
            )
        )
        return AssetMeshBundle("jp_street_cluster", parts, 2.0f, 1.4f)
    }

    /** Обновляет ID текстурного атласа при переключении LOW / MED / HIGH / ULTRA без пересборки геометрии. */
    fun updatePropAtlasTexture(newPropAtlasTexId: Int) {
        for (bundle in bundles.values) {
            for (part in bundle.parts) {
                if (part.material.hasTexture) {
                    part.material.textureId = newPropAtlasTexId
                }
            }
        }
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
        return inst.bundle.parts
    }

    /**
     * Сброс устаревших OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*).
     */
    fun resetGlHandles() {
        bundles.clear()
        instances.clear()
        lanternLights.clear()
        loaded = false
        statusNote = ""
    }

    fun release() {
        for (b in bundles.values) b.release()
        bundles.clear()
        instances.clear()
        lanternLights.clear()
        loaded = false
    }
}

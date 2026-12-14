package com.example.shutoku

import android.content.res.AssetManager
import android.opengl.Matrix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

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
 * Процедурный менеджер уличной среды Японии (без сторонних GLB-моделей):
 * - Строит переиспользуемые 3D-компоненты японской улицы (автоматы Jihanki, столбы ЛЭП с трансформаторами
 *   и проводами, консольные светофоры, японские дорожные знаки, ограждения и мусорные баки)
 * - Хранит по одному экземпляру мешей на каждый тип объекта в видеопамяти
 * - Выполняет Frustum Culling по AABB и дистанционное отсечение под профиль графики
 */
class LandmarkPropManager {
    private val bundles = HashMap<String, AssetMeshBundle>(12)

    val instances = ArrayList<LandmarkInstance>(160)
    val lanternLights = ArrayList<WorldPointLight>(48)

    var loaded: Boolean = false
        private set
    var statusNote: String = ""
        private set

    fun load(assets: AssetManager, texManager: TextureManager, track: Track) {
        release()
        try {
            bundles["jp_vending"] = buildVendingMachineBundle(texManager)
            bundles["jp_pole_wires"] = buildUtilityPoleBundle(texManager, withSpanWires = true)
            bundles["jp_pole_box"] = buildUtilityPoleBundle(texManager, withSpanWires = false)
            bundles["jp_traffic_light"] = buildTrafficLightBundle(texManager)
            bundles["jp_street_sign"] = buildStreetSignBundle(texManager)
            bundles["jp_street_cluster"] = buildStreetClutterBundle(texManager)

            populateJapaneseStreetProps(track)
            instances.sortBy { it.placement.assetKey }

            loaded = instances.isNotEmpty()
            statusNote = "JP Procedural Props: ${bundles.size} kits, ${instances.size} instances"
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
        Matrix.translateM(wm, 0, px, 0f, pz)
        Matrix.rotateM(wm, 0, finalYaw, 0f, 1f, 0f)
        Matrix.scaleM(wm, 0, scale, scale, scale)

        val r = bundle.boundingRadius * scale * 1.15f
        val h = bundle.maxHeight * scale + 0.8f
        val aabb = Aabb(px - r, -0.3f, pz - r, px + r, h, pz + r)
        instances.add(LandmarkInstance(
            LandmarkPlacement(id, assetKey, px, 0f, pz, finalYaw, scale, maxDrawDist, false),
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
        // 1. Японские автоматы с напитками (Jihanki) — жилые переулки (A), торговые улицы (B), перекрёстки (C)
        val vendingSegs = intArrayOf(6, 10, 76, 98, 162, 236, 366, 426, 486, 536, 628, 725, 750, 796, 834, 920, 945)
        for ((idx, s) in vendingSegs.withIndex()) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if (idx % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.48f
            val coolLight = (idx % 3 != 1)
            val lCol = if (coolLight) floatArrayOf(0.76f, 0.90f, 1.0f) else floatArrayOf(1.0f, 0.82f, 0.56f)
            addInstance(
                track, "jp_vm_$idx", "jp_vending", seg = s, side = side, offset = off,
                yawOffsetDeg = if (idx % 2 == 0) 4f else -5f, scale = 1.0f, maxDrawDist = 175f,
                lightColor = if (idx % 2 == 0) lCol else null, lightY = 1.65f, lightForwardPush = 1.15f
            )
        }

        // 2. Японские консольные светофоры на перекрёстках и въездах в тоннели
        val trafficSegs = intArrayOf(11, 74, 132, 222, 355, 455, 560, 675, 745, 818, 926)
        for ((idx, s) in trafficSegs.withIndex()) {
            val side = if (idx % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.45f
            addInstance(
                track, "jp_tl_$idx", "jp_traffic_light", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 225f
            )
        }

        // 3. Японские дорожные знаки (止まれ, 40/60, пешеходный переход, парковка)
        val signSegs = intArrayOf(3, 66, 148, 286, 388, 504, 612, 718, 778, 860, 948)
        for ((idx, s) in signSegs.withIndex()) {
            val side = if (idx % 2 == 0) -1f else 1f
            val off = track.halfWidth[s] + 1.38f
            addInstance(
                track, "jp_sg_$idx", "jp_street_sign", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 195f
            )
        }

        // 4. Уличные мусорные контейнеры, дорожные столбики и электрощитки у тротуаров
        for (s in 16 until track.n step 28) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if ((s / 28) % 2 == 0) -1f else 1f
            val off = track.halfWidth[s] + 1.35f
            addInstance(
                track, "jp_cl_$s", "jp_street_cluster", seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 160f
            )
        }

        // 5. Японские электрические столбы с трансформаторами и проводами вдоль улиц
        for (s in 8 until track.n step 22) {
            if (track.isBridge[s] || track.isTunnel[s]) continue
            val side = if ((s / 22) % 2 == 0) 1f else -1f
            val off = track.halfWidth[s] + 1.72f
            val key = if ((s / 22) % 2 == 0) "jp_pole_wires" else "jp_pole_box"
            addInstance(
                track, "jp_pl_$s", key, seg = s, side = side, offset = off,
                yawOffsetDeg = 0f, scale = 1.0f, maxDrawDist = 245f
            )
        }
    }

    /** Парные японские автоматы с напитками (белый/синий и красный/белый) со светящимися витринами. */
    private fun buildVendingMachineBundle(texManager: TextureManager): AssetMeshBundle {
        val bodyWhite = WorldBatchBuilder()
        val bodyRed = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val glowCool = WorldBatchBuilder()
        val glowWarm = WorldBatchBuilder()

        // Автомат #1 (слева, белый/синий)
        bodyWhite.boxWorldUv(-0.62f, 1.05f, 0f, 1.08f, 2.06f, 0.78f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.62f, 0.08f, 0f, 1.12f, 0.16f, 0.82f, uvScale = 0.3f)
        // Ниша выдачи банок + купюроприёмник
        metalB.boxWorldUv(-0.62f, 0.44f, 0.38f, 0.88f, 0.26f, 0.08f, uvScale = 0.3f)
        // Светящаяся витрина с рядами напитков
        glowCool.boxWorldUv(-0.62f, 1.38f, 0.40f, 0.92f, 1.08f, 0.04f, uvScale = 0.25f)

        // Автомат #2 (справа, красный корпус — классика японских улиц)
        bodyRed.boxWorldUv(0.58f, 1.02f, 0.02f, 1.04f, 2.00f, 0.76f, uvScale = 0.25f)
        metalB.boxWorldUv(0.58f, 0.08f, 0.02f, 1.08f, 0.16f, 0.80f, uvScale = 0.3f)
        metalB.boxWorldUv(0.58f, 0.42f, 0.39f, 0.84f, 0.24f, 0.08f, uvScale = 0.3f)
        glowWarm.boxWorldUv(0.58f, 1.35f, 0.41f, 0.88f, 1.02f, 0.04f, uvScale = 0.25f)

        // Боковой ящик для пустых банок (Recycle Bin)
        metalB.boxWorldUv(1.36f, 0.56f, 0.04f, 0.44f, 1.08f, 0.58f, uvScale = 0.3f)

        val parts = listOf(
            MeshPartSpec(
                bodyWhite.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("vm_white", texManager.whiteTexId, false, floatArrayOf(0.84f, 0.88f, 0.94f), metallic = 0.35f, roughness = 0.28f, clearcoat = 0.45f)
            ),
            MeshPartSpec(
                bodyRed.buildBatch(WorldMaterialType.CONCRETE)!!.mesh,
                MaterialRuntime("vm_red", texManager.whiteTexId, false, floatArrayOf(0.76f, 0.12f, 0.14f), metallic = 0.32f, roughness = 0.30f, clearcoat = 0.45f)
            ),
            MeshPartSpec(
                metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("vm_metal", texManager.whiteTexId, false, floatArrayOf(0.14f, 0.16f, 0.20f), metallic = 0.72f, roughness = 0.34f)
            ),
            MeshPartSpec(
                glowCool.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
                MaterialRuntime("vm_glow_cool", texManager.whiteTexId, false, floatArrayOf(0.85f, 0.94f, 1.0f), emissiveColor = floatArrayOf(1.15f, 1.32f, 1.48f), emissiveStrength = 1.0f)
            ),
            MeshPartSpec(
                glowWarm.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
                MaterialRuntime("vm_glow_warm", texManager.whiteTexId, false, floatArrayOf(1.0f, 0.88f, 0.68f), emissiveColor = floatArrayOf(1.35f, 1.05f, 0.62f), emissiveStrength = 1.0f)
            )
        )
        return AssetMeshBundle("jp_vending", parts, 1.75f, 2.2f)
    }

    /** Японский электрический столб с траверсами, трансформаторами, уличным фонарём и воздушными кабелями. */
    private fun buildUtilityPoleBundle(texManager: TextureManager, withSpanWires: Boolean): AssetMeshBundle {
        val poleConc = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val wireB = WorldBatchBuilder()
        val lampGlow = WorldBatchBuilder()

        val h = 11.4f
        // Железобетонный конический столб (2 секции) + бетонное основание
        poleConc.boxWorldUv(0f, 0.45f, 0f, 0.44f, 0.90f, 0.44f, uvScale = 0.2f)
        poleConc.boxWorldUv(0f, 3.4f, 0f, 0.32f, 5.8f, 0.32f, uvScale = 0.2f)
        poleConc.boxWorldUv(0f, 8.8f, 0f, 0.24f, 5.2f, 0.24f, uvScale = 0.2f)

        // Стальные траверсы + раскосы на верхушке
        for (ty in floatArrayOf(9.2f, 10.3f, 11.1f)) {
            metalB.boxWorldUv(0f, ty, 0f, 0.12f, 0.12f, 2.15f, uvScale = 0.25f)
            metalB.cable(0f, ty - 0.55f, 0f, 0f, ty, 0.82f, 0.03f)
            metalB.cable(0f, ty - 0.55f, 0f, 0f, ty, -0.82f, 0.03f)
            // Керамические изоляторы
            for (iz in floatArrayOf(-0.92f, -0.45f, 0.45f, 0.92f)) {
                poleConc.boxWorldUv(0f, ty + 0.14f, iz, 0.11f, 0.18f, 0.11f, uvScale = 0.3f)
            }
        }

        // Цилиндрический понижающий трансформатор и распределительный щиток
        metalB.boxWorldUv(0.38f, 7.6f, 0f, 0.54f, 0.96f, 0.54f, uvScale = 0.25f)
        metalB.boxWorldUv(-0.28f, 6.2f, 0.22f, 0.36f, 0.68f, 0.28f, uvScale = 0.25f)

        // Консольный уличный светильник (Gairoto) на высоте 5.6м
        metalB.boxWorldUv(0f, 5.55f, 0.68f, 0.10f, 0.10f, 1.35f, uvScale = 0.25f)
        lampGlow.boxWorldUv(0f, 5.46f, 1.18f, 0.24f, 0.08f, 0.48f, uvScale = 0.3f)

        // Воздушные провода вдоль улицы (пролёт 16м с реалистичным провисанием!)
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

    /** Японский консольный светофор со стрелой над полосой, козырьками и пешеходной секцией. */
    private fun buildTrafficLightBundle(texManager: TextureManager): AssetMeshBundle {
        val poleB = WorldBatchBuilder()
        val housingB = WorldBatchBuilder()
        val greenGlow = WorldBatchBuilder()
        val redGlow = WorldBatchBuilder()

        // Опора и горизонтальная консоль над проезжей частью (+Z)
        poleB.boxWorldUv(0f, 3.4f, 0f, 0.22f, 6.8f, 0.22f, uvScale = 0.25f)
        poleB.boxWorldUv(0f, 6.25f, 1.85f, 0.14f, 0.14f, 3.7f, uvScale = 0.25f)
        poleB.cable(0f, 5.2f, 0.1f, 0f, 6.25f, 2.5f, 0.035f)

        // Корпус светофора и белая окантовка (характерная для Японии)
        poleB.boxWorldUv(0f, 6.15f, 3.35f, 0.18f, 0.56f, 1.48f, uvScale = 0.25f)
        housingB.boxWorldUv(-0.08f, 6.15f, 3.35f, 0.16f, 0.44f, 1.34f, uvScale = 0.25f)

        // 3 секции (Красный, Жёлтый, Сине-зелёный)
        redGlow.boxWorldUv(-0.16f, 6.15f, 2.94f, 0.05f, 0.24f, 0.24f, uvScale = 0.3f)
        housingB.boxWorldUv(-0.16f, 6.15f, 3.35f, 0.05f, 0.24f, 0.24f, uvScale = 0.3f)
        greenGlow.boxWorldUv(-0.16f, 6.15f, 3.76f, 0.05f, 0.24f, 0.24f, uvScale = 0.3f)

        // Пешеходный светофор на стойке (высота 3.1м)
        housingB.boxWorldUv(0f, 3.15f, 0.34f, 0.26f, 0.72f, 0.30f, uvScale = 0.25f)
        redGlow.boxWorldUv(-0.02f, 3.32f, 0.49f, 0.16f, 0.22f, 0.04f, uvScale = 0.3f)
        greenGlow.boxWorldUv(-0.02f, 2.98f, 0.49f, 0.16f, 0.22f, 0.04f, uvScale = 0.3f)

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
                greenGlow.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
                MaterialRuntime("tl_green", texManager.whiteTexId, false, floatArrayOf(0.12f, 0.96f, 0.68f), emissiveColor = floatArrayOf(0.18f, 1.55f, 1.12f), emissiveStrength = 1.0f)
            ),
            MeshPartSpec(
                redGlow.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh,
                MaterialRuntime("tl_red", texManager.whiteTexId, false, floatArrayOf(1.0f, 0.16f, 0.12f), emissiveColor = floatArrayOf(1.50f, 0.22f, 0.14f), emissiveStrength = 1.0f)
            )
        )
        return AssetMeshBundle("jp_traffic_light", parts, 4.1f, 6.9f)
    }

    /** Японские дорожные знаки (треугольный 止まれ Stop, синий переход, ограничение скорости) с текстурой атласа. */
    private fun buildStreetSignBundle(texManager: TextureManager): AssetMeshBundle {
        val poleB = WorldBatchBuilder()
        val signFaceB = WorldBatchBuilder()

        // Стойка знака
        poleB.boxWorldUv(0f, 1.85f, 0f, 0.10f, 3.7f, 0.10f, uvScale = 0.3f)
        // Лицевая и тыльная пластины знака (используют слоты атласа gantrySignAtlas!)
        // Слот 4 (0.0..0.5, 0.5..0.75) или Слот 5 (0.5..1.0, 0.5..0.75)
        val u0 = 0.504f; val v0 = 0.504f; val u1 = 0.996f; val v1 = 0.746f
        signFaceB.quadUv(
            -0.08f, 2.85f, -0.45f, u0, v1,
            -0.08f, 2.85f,  0.45f, u1, v1,
            -0.08f, 3.75f,  0.45f, u1, v0,
            -0.08f, 3.75f, -0.45f, u0, v0,
            -1f, 0f, 0f
        )
        poleB.boxWorldUv(-0.04f, 3.30f, 0f, 0.05f, 0.92f, 0.92f, uvScale = 0.3f)

        val parts = listOf(
            MeshPartSpec(
                poleB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh,
                MaterialRuntime("sign_pole", texManager.whiteTexId, false, floatArrayOf(0.58f, 0.62f, 0.68f), metallic = 0.72f, roughness = 0.32f)
            ),
            MeshPartSpec(
                signFaceB.buildBatch(WorldMaterialType.GANTRY_SIGN)!!.mesh,
                MaterialRuntime("sign_face", texManager.whiteTexId, false, floatArrayOf(0.82f, 0.85f, 0.90f), metallic = 0.15f, roughness = 0.42f)
            )
        )
        return AssetMeshBundle("jp_street_sign", parts, 0.8f, 3.9f)
    }

    /** Уличные мусорные баки, дорожные столбики со световозвращателями и распределительный шкаф. */
    private fun buildStreetClutterBundle(texManager: TextureManager): AssetMeshBundle {
        val metalB = WorldBatchBuilder()
        val concB = WorldBatchBuilder()
        val reflB = WorldBatchBuilder()

        // Дорожные столбики вдоль кромки тротуара
        for (oz in floatArrayOf(-1.6f, 0f, 1.6f)) {
            metalB.boxWorldUv(0.15f, 0.42f, oz, 0.12f, 0.84f, 0.12f, uvScale = 0.3f)
            reflB.boxWorldUv(0.15f, 0.72f, oz, 0.135f, 0.10f, 0.135f, uvScale = 0.3f)
        }
        // Наземный электрощит и пара мусорных контейнеров за столбиками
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

    fun getTavernContext(): List<MeshPartSpec> = emptyList()

    fun release() {
        for (b in bundles.values) b.release()
        bundles.clear()
        instances.clear()
        lanternLights.clear()
        loaded = false
    }
}

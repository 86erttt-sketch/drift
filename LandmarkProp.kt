package com.example.shutoku

import android.content.res.AssetManager
import android.opengl.Matrix
import kotlin.math.cos
import kotlin.math.sin

data class LandmarkPlacement(
    val id: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val yawDeg: Float,
    val scale: Float = 1f
)

class LandmarkInstance(
    val placement: LandmarkPlacement,
    val worldMatrix: FloatArray,
    val worldAabb: Aabb,
    val lanternPos: FloatArray
)

/**
 * Загрузчик и менеджер уникальных архитектурных комплексов на базе GLB с LOD и Frustum Culling.
 *
 * Интегрированный ресурс:
 * - "Japanese tavern / 居酒屋" (author: masanaga, https://sketchfab.com/tasklong, license: CC-BY-NC-4.0)
 * - Основная оптимизированная модель: `japanese_tavern_opt.glb` (27 994 треугольников, 1K текстура)
 * - Дальний LOD (>165 м): `japanese_tavern_lod.glb` (5 288 треугольников, 512px текстура)
 * - Вместо одиноко стоящего объекта вокруг полой тыльной стороны L-образного скана (-X, -Z)
 *   построен целостный токийский квартал: примыкающий 3-этажный дом Showa с карнизами и балконами,
 *   многоуровневая районная парковка с тёплым внутренним освещением, тротуарный бордюр,
 *   фонарные опоры, светящийся торговый автомат и подвесные фонари изакаи.
 */
class LandmarkPropManager {
    private var optMesh: IndexedMesh? = null
    private var optMaterial: MaterialRuntime? = null
    private var lodMesh: IndexedMesh? = null
    private var lodMaterial: MaterialRuntime? = null

    private var contextConcMesh: IndexedMesh? = null
    private var contextConcMat: MaterialRuntime? = null
    private var contextMetalMesh: IndexedMesh? = null
    private var contextMetalMat: MaterialRuntime? = null
    private var contextGlowMesh: IndexedMesh? = null
    private var contextGlowMat: MaterialRuntime? = null

    val instances = ArrayList<LandmarkInstance>(4)
    val lanternLights = ArrayList<WorldPointLight>(6)

    var loaded: Boolean = false
        private set
    var statusNote: String = ""
        private set

    fun load(assets: AssetManager, texManager: TextureManager, track: Track) {
        release()
        try {
            val optAsset = loadOptionalGlb(assets, arrayOf("japanese_tavern_opt.glb", "models/japanese_tavern_opt.glb"))
            if (optAsset == null) {
                statusNote = "Tavern GLB not found in assets"
                return
            }
            val (oMesh, oMat) = buildSingleMeshFromAsset(optAsset, texManager)
            optMesh = oMesh
            optMaterial = oMat

            val lodAsset = loadOptionalGlb(assets, arrayOf("japanese_tavern_lod.glb", "models/japanese_tavern_lod.glb"))
            if (lodAsset != null) {
                val (lMesh, lMat) = buildSingleMeshFromAsset(lodAsset, texManager)
                lodMesh = lMesh
                lodMaterial = lMat
            } else {
                lodMesh = oMesh
                lodMaterial = oMat
            }

            buildContextBlockMeshes(texManager)

            // 2 уникальных городских квартала вдоль трассы (без спама одинаковых копий):
            // 1. Правая сторона стартовой прямой (сегмент 7): угловая изакая + примыкающий квартал Showa
            // 2. Городская S-связка Секции C (сегмент 748): угловой квартал на входе в городской поворот
            val spots = arrayOf(
                buildPlacementOnTrack(track, "tavern_start_plaza", seg = 7, side = -1f, offset = 29.0f),
                buildPlacementOnTrack(track, "tavern_urban_c", seg = 748, side = -1f, offset = 28.0f)
            )
            for (pl in spots) {
                val wm = FloatArray(16)
                Matrix.setIdentityM(wm, 0)
                Matrix.translateM(wm, 0, pl.x, pl.y, pl.z)
                Matrix.rotateM(wm, 0, pl.yawDeg, 0f, 1f, 0f)
                Matrix.scaleM(wm, 0, pl.scale, pl.scale, pl.scale)

                val r = 24.0f * pl.scale
                val aabb = Aabb(pl.x - r, pl.y - 0.5f, pl.z - r, pl.x + r, pl.y + 18.0f * pl.scale, pl.z + r)

                val rad = Math.toRadians(pl.yawDeg.toDouble()).toFloat()
                val fx = sin(rad); val fz = cos(rad)
                val lx = fz; val lz = -fx

                // Тёплый фонарь входа изакаи (+Z) и бокового угла (+X)
                val mainLx = pl.x + fx * 15.0f
                val mainLz = pl.z + fz * 15.0f
                instances.add(LandmarkInstance(pl, wm, aabb, floatArrayOf(mainLx, 4.2f, mainLz)))
                lanternLights.add(WorldPointLight(mainLx, 4.2f, mainLz, 1.0f, 0.74f, 0.40f))

                val sideLx = pl.x + lx * 14.0f + fx * 3.0f
                val sideLz = pl.z + lz * 14.0f + fz * 3.0f
                lanternLights.add(WorldPointLight(sideLx, 3.8f, sideLz, 1.0f, 0.62f, 0.30f))
            }

            loaded = true
            statusNote = "Tavern block loaded (${instances.size} districts, OPT+LOD)"
        } catch (t: Throwable) {
            statusNote = "Tavern load failed: ${t.message}"
            release()
        }
    }

    private fun buildPlacementOnTrack(track: Track, id: String, seg: Int, side: Float, offset: Float): LandmarkPlacement {
        val i = ((seg % track.n) + track.n) % track.n
        val lx = track.lx(i)
        val lz = track.lz(i)
        val px = track.cx[i] + lx * side * offset
        val pz = track.cz[i] + lz * side * offset
        val toRx = -lx * side
        val toRz = -lz * side
        val yawDeg = Math.toDegrees(kotlin.math.atan2(toRx.toDouble(), toRz.toDouble())).toFloat()
        return LandmarkPlacement(id, px, 0f, pz, yawDeg, 1.0f)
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

    private fun buildSingleMeshFromAsset(asset: ModelAsset, texManager: TextureManager): Pair<IndexedMesh, MaterialRuntime> {
        val texId = if (asset.images.isNotEmpty()) {
            texManager.uploadEncodedImage(asset.images[0].bytes)
        } else {
            texManager.whiteTexId
        }
        val firstNode = asset.nodes.firstOrNull { it.primitives.isNotEmpty() }
            ?: throw IllegalStateException("No mesh primitives in ${asset.name}")
        val prim = firstNode.primitives[0]
        val mesh = IndexedMesh(prim.vertices, prim.indices)

        val matDef = asset.materials.getOrNull(prim.materialIndex)
        val mat = MaterialRuntime(
            name = matDef?.name ?: "japanese_tavern_mat",
            textureId = texId,
            hasTexture = true,
            baseColor = floatArrayOf(1f, 1f, 1f),
            opacity = 1f,
            metallic = 0.0f,
            roughness = 0.82f,
            clearcoat = 0.0f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = matDef?.doubleSided ?: true,
            ignoreTextureAlpha = true,
            unlitNightMix = 1.0f
        )
        return Pair(mesh, mat)
    }

    /**
     * Строит архитектурное окружение квартала вокруг таверны:
     * 1) Бетонный тротуарный подиум с бордюром + 3-этажный соседний дом Showa + 3-уровневая парковка позади (-X, -Z)
     * 2) Стальные перила, козырьки, опора ЛЭП с траверсами и корпус торгового автомата
     * 3) Тёплые бумажные фонари изакаи, подсветка витрины торгового автомата и потолочные лампы парковки
     */
    private fun buildContextBlockMeshes(texManager: TextureManager) {
        val concB = WorldBatchBuilder()
        val metalB = WorldBatchBuilder()
        val glowB = WorldBatchBuilder()

        // 1. Тротуарная плита квартала (y = 0..0.16 м) вокруг таверны
        concB.boxWorldUv(-1.2f, 0.08f, -0.8f, 32.0f, 0.16f, 33.0f, uvScale = 0.12f)

        // 2. Примыкающее 3-этажное здание японского квартала Showa в полой зоне (-X, -Z)
        // Закрывает тыльную сторону таверны и формирует полноценный уличный угол!
        concB.boxWorldUv(-2.2f, 5.4f, -2.0f, 19.6f, 10.8f, 21.8f, uvScale = 0.10f)
        // Межэтажные карнизы и парапет крыши примыкающего здания
        concB.boxWorldUv(-2.2f, 3.8f, -2.0f, 20.4f, 0.36f, 22.6f, uvScale = 0.12f)
        concB.boxWorldUv(-2.2f, 7.4f, -2.0f, 20.4f, 0.36f, 22.6f, uvScale = 0.12f)
        concB.boxWorldUv(-2.2f, 11.1f, -2.0f, 20.2f, 0.65f, 22.4f, uvScale = 0.12f)
        // Надстройка позади угловой башни таверны
        concB.boxWorldUv(-5.4f, 12.6f, 5.0f, 9.6f, 5.2f, 10.0f, uvScale = 0.11f)

        // 3. Примыкающая открытая 3-уровневая парковка со стороны -X / +Z (открытые плиты + колонны)
        val deckY = floatArrayOf(3.2f, 6.4f, 9.6f)
        for (dy in deckY) {
            concB.boxWorldUv(-13.8f, dy, 4.2f, 6.2f, 0.34f, 15.5f, uvScale = 0.12f)
            metalB.boxWorldUv(-16.8f, dy + 0.55f, 4.2f, 0.16f, 0.85f, 15.5f, uvScale = 0.2f)
            // Светящиеся потолочные лампы на каждом уровне парковки
            glowB.boxWorldUv(-13.8f, dy - 0.22f, 4.2f, 0.35f, 0.10f, 11.0f, uvScale = 0.2f)
        }
        for (pz in floatArrayOf(-3.2f, 4.2f, 11.6f)) {
            concB.boxWorldUv(-16.6f, 4.8f, pz, 0.55f, 9.6f, 0.55f, uvScale = 0.12f)
            concB.boxWorldUv(-11.0f, 4.8f, pz, 0.55f, 9.6f, 0.55f, uvScale = 0.12f)
        }

        // 4. Японский уличный столб с траверсами у угла тротуара (+X, +Z)
        concB.boxWorldUv(13.6f, 4.6f, 14.4f, 0.26f, 9.2f, 0.26f, uvScale = 0.15f)
        metalB.boxWorldUv(13.6f, 8.4f, 14.4f, 1.8f, 0.12f, 0.12f, uvScale = 0.2f)
        metalB.boxWorldUv(13.6f, 7.6f, 14.4f, 1.5f, 0.12f, 0.12f, uvScale = 0.2f)

        // 5. Японские торговые автоматы (Jihanki) у входа таверны (+Z) с яркой витриной напитков
        metalB.boxWorldUv(8.6f, 1.05f, 14.6f, 2.2f, 1.95f, 0.85f, uvScale = 0.2f)
        glowB.boxWorldUv(8.6f, 1.15f, 15.05f, 1.95f, 1.25f, 0.08f, uvScale = 0.2f)

        // 6. Тёплые подвесные фонари (Chochin) вдоль козырька изакаи
        for (lx in floatArrayOf(-4.5f, -1.5f, 1.5f, 4.5f)) {
            glowB.boxWorldUv(lx, 3.15f, 14.4f, 0.34f, 0.52f, 0.34f, uvScale = 0.2f)
        }

        contextConcMesh = concB.buildBatch(WorldMaterialType.CONCRETE)!!.mesh
        contextConcMat = MaterialRuntime(
            name = "tavern_block_concrete",
            textureId = texManager.whiteTexId,
            hasTexture = false,
            baseColor = floatArrayOf(0.24f, 0.25f, 0.28f),
            opacity = 1f,
            metallic = 0.04f,
            roughness = 0.84f,
            clearcoat = 0f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = false,
            ignoreTextureAlpha = true,
            unlitNightMix = 0f
        )

        contextMetalMesh = metalB.buildBatch(WorldMaterialType.DARK_METAL)!!.mesh
        contextMetalMat = MaterialRuntime(
            name = "tavern_block_metal",
            textureId = texManager.whiteTexId,
            hasTexture = false,
            baseColor = floatArrayOf(0.11f, 0.12f, 0.15f),
            opacity = 1f,
            metallic = 0.72f,
            roughness = 0.32f,
            clearcoat = 0.2f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = false,
            ignoreTextureAlpha = true,
            unlitNightMix = 0f
        )

        contextGlowMesh = glowB.buildBatch(WorldMaterialType.EMISSIVE_FIXTURE)!!.mesh
        contextGlowMat = MaterialRuntime(
            name = "tavern_block_lanterns",
            textureId = texManager.whiteTexId,
            hasTexture = false,
            baseColor = floatArrayOf(1.0f, 0.78f, 0.48f),
            opacity = 1f,
            metallic = 0f,
            roughness = 0.4f,
            clearcoat = 0f,
            emissiveColor = floatArrayOf(1.55f, 0.96f, 0.46f),
            emissiveStrength = 1.0f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = false,
            ignoreTextureAlpha = true,
            unlitNightMix = 0f
        )
    }

    fun selectMeshForDistance(distSq: Float, quality: QualityLevel): Pair<IndexedMesh?, MaterialRuntime?> {
        val lodCutoff = if (quality == QualityLevel.LOW) 95f else 165f
        val maxDrawDist = if (quality == QualityLevel.LOW) 280f else 420f
        if (distSq > maxDrawDist * maxDrawDist) return Pair(null, null)
        return if (distSq <= lodCutoff * lodCutoff) {
            Pair(optMesh, optMaterial)
        } else {
            Pair(lodMesh, lodMaterial)
        }
    }

    fun getContextParts(): Triple<Pair<IndexedMesh?, MaterialRuntime?>, Pair<IndexedMesh?, MaterialRuntime?>, Pair<IndexedMesh?, MaterialRuntime?>> {
        return Triple(
            Pair(contextConcMesh, contextConcMat),
            Pair(contextMetalMesh, contextMetalMat),
            Pair(contextGlowMesh, contextGlowMat)
        )
    }

    fun release() {
        optMesh?.release()
        if (lodMesh !== optMesh) lodMesh?.release()
        contextConcMesh?.release()
        contextMetalMesh?.release()
        contextGlowMesh?.release()
        optMesh = null; lodMesh = null
        contextConcMesh = null; contextMetalMesh = null; contextGlowMesh = null
        optMaterial = null; lodMaterial = null
        contextConcMat = null; contextMetalMat = null; contextGlowMat = null
        instances.clear()
        lanternLights.clear()
        loaded = false
    }
}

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
 * Загрузчик и менеджер уникальных 3D-ориентиров из GLB с поддержкой LOD и Frustum Culling.
 *
 * Интегрированный ресурс:
 * - "Japanese tavern / 居酒屋" (author: masanaga, https://sketchfab.com/tasklong, license: CC-BY-NC-4.0)
 * - Основная оптимизированная версия: `japanese_tavern_opt.glb` (~27 994 треугольников, 1K текстура)
 * - Дальний LOD (>165 м): `japanese_tavern_lod.glb` (~5 288 треугольников, 512px текстура)
 * - Скрывается дальше 420 м или вне пирамиды видимости камеры.
 * - Внутрь полой тыльной части L-образного скана встроен тёмный бетонный короб, чтобы здание
 *   выглядело монолитным с любого ракурса орбитальной камеры.
 */
class LandmarkPropManager {
    private var optMesh: IndexedMesh? = null
    private var optMaterial: MaterialRuntime? = null
    private var lodMesh: IndexedMesh? = null
    private var lodMaterial: MaterialRuntime? = null
    private var backingMesh: IndexedMesh? = null
    private var backingMaterial: MaterialRuntime? = null

    val instances = ArrayList<LandmarkInstance>(4)
    val lanternLights = ArrayList<WorldPointLight>(4)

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

            backingMesh = buildBackingBoxMesh()
            backingMaterial = MaterialRuntime(
                name = "tavern_backing_concrete",
                textureId = texManager.whiteTexId,
                hasTexture = false,
                baseColor = floatArrayOf(0.11f, 0.115f, 0.13f),
                opacity = 1f,
                metallic = 0.05f,
                roughness = 0.86f,
                clearcoat = 0f,
                alphaMode = AlphaMode.OPAQUE,
                doubleSided = false,
                ignoreTextureAlpha = true,
                unlitNightMix = 0f
            )

            // 2 уникальных видовых размещения вдоль трассы (без копирования по всему городу):
            // 1. Правая сторона главной стартовой прямой (сегмент 7): оба угловых фасада видны со старта
            // 2. Городской квартал Секции C (сегмент 748): угловая изакая на входе в городскую S-связку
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

                val r = 19.5f * pl.scale
                val aabb = Aabb(pl.x - r, pl.y - 0.5f, pl.z - r, pl.x + r, pl.y + 16.5f * pl.scale, pl.z + r)

                val rad = Math.toRadians(pl.yawDeg.toDouble()).toFloat()
                val fx = sin(rad); val fz = cos(rad)
                val lx = pl.x + fx * 15.2f
                val lz = pl.z + fz * 15.2f
                val ly = 4.2f
                instances.add(LandmarkInstance(pl, wm, aabb, floatArrayOf(lx, ly, lz)))
                lanternLights.add(WorldPointLight(lx, ly, lz, 1.0f, 0.72f, 0.36f))
            }

            loaded = true
            statusNote = "Tavern loaded (${instances.size} spots, OPT+LOD)"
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
            roughness = 0.80f,
            clearcoat = 0.0f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = matDef?.doubleSided ?: true,
            ignoreTextureAlpha = true,
            unlitNightMix = 1.0f
        )
        return Pair(mesh, mat)
    }

    private fun buildBackingBoxMesh(): IndexedMesh {
        val b = WorldBatchBuilder()
        b.boxWorldUv(-1.8f, 4.1f, -1.6f, 20.5f, 8.2f, 22.8f, uvScale = 0.1f)
        b.boxWorldUv(-5.2f, 11.2f, 5.2f, 9.8f, 6.4f, 10.2f, uvScale = 0.1f)
        val built = b.buildBatch(WorldMaterialType.CONCRETE)!!
        return built.mesh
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

    fun getBacking(): Pair<IndexedMesh?, MaterialRuntime?> = Pair(backingMesh, backingMaterial)

    fun release() {
        optMesh?.release()
        if (lodMesh !== optMesh) lodMesh?.release()
        backingMesh?.release()
        optMesh = null; lodMesh = null; backingMesh = null
        optMaterial = null; lodMaterial = null; backingMaterial = null
        instances.clear()
        lanternLights.clear()
        loaded = false
    }
}

package com.example.shutoku

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Нативный загрузчик формата glTF 2.0 Binary (.glb) на чистом Kotlin без сторонних библиотек.
 * Поддерживает:
 * - Полную иерархию узлов (parent/children, translation/rotation/scale и matrix)
 * - Меши с произвольным числом примитивов
 * - Атрибуты POSITION, NORMAL (с автогенерацией при отсутствии), TEXCOORD_0
 * - Индексы UNSIGNED_BYTE, UNSIGNED_SHORT, UNSIGNED_INT
 * - Материалы (pbrMetallicRoughness, emissive, alphaMode, doubleSided)
 * - Встроенные текстуры (PNG/JPEG из BIN-чанка)
 */
class GlbLoader : ModelLoader {

    override fun canLoad(path: String): Boolean = path.lowercase().endsWith(".glb")

    override fun load(assets: AssetManager, path: String): ModelAsset {
        val raw = assets.open(path).use { it.readBytes() }
        return parseGlb(raw, path)
    }

    fun parseGlb(raw: ByteArray, assetName: String): ModelAsset {
        if (raw.size < 20) throw IllegalArgumentException("GLB file too small: $assetName")
        val header = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val magic = header.getInt(0)
        val version = header.getInt(4)
        if (magic != 0x46546C67) throw IllegalArgumentException("Invalid GLB magic in $assetName")
        if (version != 2) throw IllegalArgumentException("Unsupported GLB version $version in $assetName")

        var offset = 12
        var jsonStr: String? = null
        var binOffset = -1
        var binLength = 0

        while (offset + 8 <= raw.size) {
            val chunkLen = header.getInt(offset)
            val chunkType = header.getInt(offset + 4)
            val dataStart = offset + 8
            if (dataStart + chunkLen > raw.size) break
            when (chunkType) {
                0x4E4F534A -> { // JSON
                    jsonStr = String(raw, dataStart, chunkLen, Charsets.UTF_8)
                }
                0x004E4942 -> { // BIN
                    binOffset = dataStart
                    binLength = chunkLen
                }
            }
            offset = dataStart + chunkLen
        }

        val root = JSONObject(jsonStr ?: throw IllegalArgumentException("Missing JSON chunk in $assetName"))
        if (binOffset < 0) throw IllegalArgumentException("Missing BIN chunk in $assetName")

        val binBuf = ByteBuffer.wrap(raw, binOffset, binLength).slice().order(ByteOrder.LITTLE_ENDIAN)
        val bufferViews = root.optJSONArray("bufferViews") ?: JSONArray()
        val accessors = root.optJSONArray("accessors") ?: JSONArray()
        val texturesJson = root.optJSONArray("textures") ?: JSONArray()
        val imagesJson = root.optJSONArray("images") ?: JSONArray()
        val materialsJson = root.optJSONArray("materials") ?: JSONArray()
        val meshesJson = root.optJSONArray("meshes") ?: JSONArray()
        val nodesJson = root.optJSONArray("nodes") ?: JSONArray()

        // 1. Встроенные изображения
        val images = ArrayList<EmbeddedImageData>(imagesJson.length())
        for (i in 0 until imagesJson.length()) {
            val imgObj = imagesJson.getJSONObject(i)
            val bvIdx = imgObj.optInt("bufferView", -1)
            val imgName = imgObj.optString("name", "image_$i")
            val mime = imgObj.optString("mimeType", "image/png")
            if (bvIdx >= 0 && bvIdx < bufferViews.length()) {
                val bv = bufferViews.getJSONObject(bvIdx)
                val bvOff = bv.optInt("byteOffset", 0)
                val bvLen = bv.getInt("byteLength")
                val bytes = ByteArray(bvLen)
                System.arraycopy(raw, binOffset + bvOff, bytes, 0, bvLen)
                images.add(EmbeddedImageData(imgName, mime, bytes))
            } else {
                images.add(EmbeddedImageData(imgName, mime, ByteArray(0)))
            }
        }

        fun resolveTextureImage(texInfo: JSONObject?): Int {
            if (texInfo == null) return -1
            val texIdx = texInfo.optInt("index", -1)
            if (texIdx !in 0 until texturesJson.length()) return -1
            val src = texturesJson.getJSONObject(texIdx).optInt("source", -1)
            return if (src in 0 until images.size) src else -1
        }

        fun parseUvTransform(texInfo: JSONObject?): Pair<Int?, FloatArray?> {
            if (texInfo == null) return Pair(null, null)
            val ext = texInfo.optJSONObject("extensions")?.optJSONObject("KHR_texture_transform")
                ?: return Pair(null, null)
            val offA = ext.optJSONArray("offset")
            val scA = ext.optJSONArray("scale")
            val offU = if (offA != null && offA.length() >= 2) offA.getDouble(0).toFloat() else 0f
            val offV = if (offA != null && offA.length() >= 2) offA.getDouble(1).toFloat() else 0f
            val rawScU = if (scA != null && scA.length() >= 2) scA.getDouble(0).toFloat() else 1f
            val rawScV = if (scA != null && scA.length() >= 2) scA.getDouble(1).toFloat() else 1f
            // Защита от вырожденного near-zero масштаба UV из экспортера (например -6.6e-16)
            val scU = if (kotlin.math.abs(rawScU) < 1e-4f) 1f else rawScU
            val scV = if (kotlin.math.abs(rawScV) < 1e-4f) 1f else rawScV
            val rot = ext.optDouble("rotation", 0.0).toFloat()
            val tcOverride = if (ext.has("texCoord")) ext.optInt("texCoord", 0) else null
            return Pair(tcOverride, floatArrayOf(offU, offV, scU, scV, rot))
        }

        // 2. Материалы (полный PBR glTF 2.0: BaseColor, MetallicRoughness, Normal, Occlusion, Emissive, Clearcoat)
        val materials = ArrayList<MaterialDef>(materialsJson.length())
        for (i in 0 until materialsJson.length()) {
            val m = materialsJson.getJSONObject(i)
            val name = m.optString("name", "mat_$i")
            val pbr = m.optJSONObject("pbrMetallicRoughness")

            val baseColor = floatArrayOf(1f, 1f, 1f, 1f)
            val bcf = pbr?.optJSONArray("baseColorFactor")
            if (bcf != null && bcf.length() >= 4) {
                for (c in 0 until 4) baseColor[c] = bcf.getDouble(c).toFloat()
            }

            val bct = pbr?.optJSONObject("baseColorTexture")
            val imgIndex = resolveTextureImage(bct)
            var bcTexCoord = bct?.optInt("texCoord", 0) ?: 0
            val (bcTcOverride, uvTransform) = parseUvTransform(bct)
            if (bcTcOverride != null) bcTexCoord = bcTcOverride

            val mrt = pbr?.optJSONObject("metallicRoughnessTexture")
            val mrImgIndex = resolveTextureImage(mrt)
            val mrTexCoord = mrt?.optInt("texCoord", 0) ?: 0

            // По спецификации glTF 2.0 значения по умолчанию metallicFactor = 1.0, roughnessFactor = 1.0
            val metallic = pbr?.optDouble("metallicFactor", 1.0)?.toFloat()?.coerceIn(0f, 1f) ?: 1.0f
            val roughness = pbr?.optDouble("roughnessFactor", 1.0)?.toFloat()?.coerceIn(0f, 1f) ?: 1.0f

            val nmt = m.optJSONObject("normalTexture")
            val normalImgIndex = resolveTextureImage(nmt)
            val normalScale = nmt?.optDouble("scale", 1.0)?.toFloat() ?: 1.0f
            val normalTexCoord = nmt?.optInt("texCoord", 0) ?: 0

            val oct = m.optJSONObject("occlusionTexture")
            val occImgIndex = resolveTextureImage(oct)
            val occStrength = oct?.optDouble("strength", 1.0)?.toFloat()?.coerceIn(0f, 1f) ?: 1.0f
            val occTexCoord = oct?.optInt("texCoord", 0) ?: 0

            val emissive = floatArrayOf(0f, 0f, 0f)
            val ef = m.optJSONArray("emissiveFactor")
            if (ef != null && ef.length() >= 3) {
                for (c in 0 until 3) emissive[c] = ef.getDouble(c).toFloat()
            }
            val emt = m.optJSONObject("emissiveTexture")
            val emissiveImgIndex = resolveTextureImage(emt)
            val emissiveTexCoord = emt?.optInt("texCoord", 0) ?: 0

            val alphaMode = when (m.optString("alphaMode", "OPAQUE")) {
                "MASK" -> AlphaMode.MASK
                "BLEND" -> AlphaMode.BLEND
                else -> AlphaMode.OPAQUE
            }
            val alphaCutoff = m.optDouble("alphaCutoff", 0.5).toFloat()
            val doubleSided = m.optBoolean("doubleSided", false)
            val extObj = m.optJSONObject("extensions")
            val isUnlit = extObj != null && extObj.has("KHR_materials_unlit")
            val emStrObj = extObj?.optJSONObject("KHR_materials_emissive_strength")
            val emissiveStrengthExt = emStrObj?.optDouble("emissiveStrength", 1.0)?.toFloat()?.coerceAtLeast(0f) ?: 1.0f

            val ccObj = extObj?.optJSONObject("KHR_materials_clearcoat")
            val hasClearcoatExt = ccObj != null
            val clearcoat = ccObj?.optDouble("clearcoatFactor", 0.0)?.toFloat()?.coerceIn(0f, 1f) ?: 0f
            val clearcoatRoughness = ccObj?.optDouble("clearcoatRoughnessFactor", 0.0)?.toFloat()?.coerceIn(0f, 1f) ?: 0.08f
            val ccTexObj = ccObj?.optJSONObject("clearcoatTexture")
            val ccImgIndex = resolveTextureImage(ccTexObj)
            val ccRoughTexObj = ccObj?.optJSONObject("clearcoatRoughnessTexture")
            val ccRoughImgIndex = resolveTextureImage(ccRoughTexObj)
            val (_, ccRoughXf) = parseUvTransform(ccRoughTexObj)
            val ccRoughUvScale = if (ccRoughXf != null) floatArrayOf(ccRoughXf[2], ccRoughXf[3]) else null

            materials.add(
                MaterialDef(
                    name = name,
                    baseColor = baseColor,
                    metallic = metallic,
                    roughness = roughness,
                    emissive = emissive,
                    alphaMode = alphaMode,
                    alphaCutoff = alphaCutoff,
                    doubleSided = doubleSided,
                    baseColorImageIndex = imgIndex,
                    unlit = isUnlit,
                    clearcoat = clearcoat,
                    baseColorTexCoord = bcTexCoord,
                    baseColorUvTransform = uvTransform,
                    metallicRoughnessImageIndex = mrImgIndex,
                    metallicRoughnessTexCoord = mrTexCoord,
                    normalImageIndex = normalImgIndex,
                    normalScale = normalScale,
                    normalTexCoord = normalTexCoord,
                    occlusionImageIndex = occImgIndex,
                    occlusionStrength = occStrength,
                    occlusionTexCoord = occTexCoord,
                    emissiveImageIndex = emissiveImgIndex,
                    emissiveStrength = emissiveStrengthExt,
                    emissiveTexCoord = emissiveTexCoord,
                    hasClearcoatExt = hasClearcoatExt,
                    clearcoatRoughness = clearcoatRoughness,
                    clearcoatImageIndex = ccImgIndex,
                    clearcoatRoughnessImageIndex = ccRoughImgIndex,
                    clearcoatRoughnessUvScale = ccRoughUvScale
                )
            )
        }

        // 3. Меши и примитивы
        val parsedMeshes = ArrayList<List<PrimitiveData>>(meshesJson.length())
        for (mi in 0 until meshesJson.length()) {
            val meshObj = meshesJson.getJSONObject(mi)
            val primsJson = meshObj.optJSONArray("primitives") ?: JSONArray()
            val primList = ArrayList<PrimitiveData>(primsJson.length())
            for (pi in 0 until primsJson.length()) {
                val p = primsJson.getJSONObject(pi)
                val mode = p.optInt("mode", 4) // 4 = TRIANGLES
                if (mode != 4) continue
                val attrs = p.getJSONObject("attributes")
                val posAccIdx = attrs.optInt("POSITION", -1)
                if (posAccIdx < 0) continue

                val positions = readFloatVecAccessor(binBuf, bufferViews, accessors, posAccIdx, 3)
                val vertCount = positions.size / 3
                val normals = if (attrs.has("NORMAL")) {
                    readFloatVecAccessor(binBuf, bufferViews, accessors, attrs.getInt("NORMAL"), 3)
                } else null
                val matIdx = p.optInt("material", -1)
                val matDef = if (matIdx in materials.indices) materials[matIdx] else null
                val uvKey = "TEXCOORD_${matDef?.baseColorTexCoord ?: 0}"
                val resolvedUvKey = when {
                    attrs.has(uvKey) -> uvKey
                    attrs.has("TEXCOORD_0") -> "TEXCOORD_0"
                    else -> null
                }
                val uvs = if (resolvedUvKey != null) {
                    readFloatVecAccessor(binBuf, bufferViews, accessors, attrs.getInt(resolvedUvKey), 2)
                } else null
                val uvXform = matDef?.baseColorUvTransform

                val indices = if (p.has("indices")) {
                    readIndexAccessor(binBuf, bufferViews, accessors, p.getInt("indices"))
                } else {
                    IntArray(vertCount) { it }
                }

                val finalNormals = normals ?: computeNormals(positions, indices)
                val packed = FloatArray(vertCount * 8)
                val rotCos = if (uvXform != null) cos(uvXform[4].toDouble()).toFloat() else 1f
                val rotSin = if (uvXform != null) sin(uvXform[4].toDouble()).toFloat() else 0f
                for (v in 0 until vertCount) {
                    val dst = v * 8
                    packed[dst] = positions[v * 3]
                    packed[dst + 1] = positions[v * 3 + 1]
                    packed[dst + 2] = positions[v * 3 + 2]
                    packed[dst + 3] = finalNormals[v * 3]
                    packed[dst + 4] = finalNormals[v * 3 + 1]
                    packed[dst + 5] = finalNormals[v * 3 + 2]
                    if (uvs != null) {
                        var u = uvs[v * 2]
                        var vt = uvs[v * 2 + 1]
                        if (uvXform != null) {
                            val su = u * uvXform[2]
                            val sv = vt * uvXform[3]
                            u = su * rotCos + sv * rotSin + uvXform[0]
                            vt = -su * rotSin + sv * rotCos + uvXform[1]
                        }
                        packed[dst + 6] = u
                        packed[dst + 7] = vt
                    }
                }
                primList.add(PrimitiveData(packed, indices, matIdx, Aabb.fromVertices(packed, 8)))
            }
            parsedMeshes.add(primList)
        }

        // 4. Узлы и иерархия
        val nodeCount = nodesJson.length()
        val parentIndices = IntArray(nodeCount) { -1 }
        val childArrays = Array(nodeCount) { IntArray(0) }
        for (i in 0 until nodeCount) {
            val nObj = nodesJson.getJSONObject(i)
            val ch = nObj.optJSONArray("children")
            if (ch != null && ch.length() > 0) {
                val arr = IntArray(ch.length())
                for (k in 0 until ch.length()) {
                    val cIdx = ch.getInt(k)
                    arr[k] = cIdx
                    if (cIdx in 0 until nodeCount) parentIndices[cIdx] = i
                }
                childArrays[i] = arr
            }
        }

        val nodes = ArrayList<ModelNodeData>(nodeCount)
        for (i in 0 until nodeCount) {
            val nObj = nodesJson.getJSONObject(i)
            val name = nObj.optString("name", "node_$i")
            val translation = floatArrayOf(0f, 0f, 0f)
            val rotation = floatArrayOf(0f, 0f, 0f, 1f)
            val scale = floatArrayOf(1f, 1f, 1f)

            val matArr = nObj.optJSONArray("matrix")
            val localMatrix: FloatArray
            if (matArr != null && matArr.length() == 16) {
                localMatrix = FloatArray(16) { k -> matArr.getDouble(k).toFloat() }
                decomposeMatrix(matArr, translation, rotation, scale)
            } else {
                val tArr = nObj.optJSONArray("translation")
                if (tArr != null && tArr.length() == 3) {
                    for (k in 0 until 3) translation[k] = tArr.getDouble(k).toFloat()
                }
                val rArr = nObj.optJSONArray("rotation")
                if (rArr != null && rArr.length() == 4) {
                    for (k in 0 until 4) rotation[k] = rArr.getDouble(k).toFloat()
                }
                val sArr = nObj.optJSONArray("scale")
                if (sArr != null && sArr.length() == 3) {
                    for (k in 0 until 3) scale[k] = sArr.getDouble(k).toFloat()
                }
                localMatrix = MeshGeometryUtils.composeTrsMatrix(translation, rotation, scale)
            }

            val meshIdx = nObj.optInt("mesh", -1)
            val prims = if (meshIdx in 0 until parsedMeshes.size) parsedMeshes[meshIdx] else emptyList()

            nodes.add(
                ModelNodeData(
                    index = i,
                    name = name,
                    parentIndex = parentIndices[i],
                    childIndices = childArrays[i],
                    translation = translation,
                    rotation = rotation,
                    scale = scale,
                    primitives = prims,
                    localMatrix = localMatrix
                )
            )
        }

        // Корневые узлы активной сцены
        val rootIndicesList = ArrayList<Int>()
        val scenesJson = root.optJSONArray("scenes")
        val defaultScene = root.optInt("scene", 0)
        if (scenesJson != null && defaultScene in 0 until scenesJson.length()) {
            val scNodes = scenesJson.getJSONObject(defaultScene).optJSONArray("nodes")
            if (scNodes != null) {
                for (k in 0 until scNodes.length()) rootIndicesList.add(scNodes.getInt(k))
            }
        }
        if (rootIndicesList.isEmpty()) {
            for (i in 0 until nodeCount) {
                if (parentIndices[i] == -1) rootIndicesList.add(i)
            }
        }

        return ModelAsset(
            name = assetName,
            nodes = nodes,
            rootNodeIndices = rootIndicesList.toIntArray(),
            materials = materials,
            images = images
        )
    }

    private fun readFloatVecAccessor(
        bin: ByteBuffer,
        bufferViews: JSONArray,
        accessors: JSONArray,
        accIdx: Int,
        components: Int
    ): FloatArray {
        val acc = accessors.getJSONObject(accIdx)
        val count = acc.getInt("count")
        val out = FloatArray(count * components)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx < 0 || bvIdx >= bufferViews.length()) return out
        val bv = bufferViews.getJSONObject(bvIdx)
        val baseOff = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val compType = acc.optInt("componentType", 5126)
        val normalized = acc.optBoolean("normalized", false)
        val elemSize = when (compType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            else -> 4
        }
        val rawStride = bv.optInt("byteStride", components * elemSize)
        val stride = if (rawStride > 0) rawStride else components * elemSize
        for (i in 0 until count) {
            val off = baseOff + i * stride
            for (c in 0 until components) {
                val p = off + c * elemSize
                out[i * components + c] = when (compType) {
                    5126 -> bin.getFloat(p)
                    5121 -> {
                        val v = (bin.get(p).toInt() and 0xFF).toFloat()
                        if (normalized) v / 255f else v
                    }
                    5120 -> {
                        val v = bin.get(p).toFloat()
                        if (normalized) kotlin.math.max(v / 127f, -1f) else v
                    }
                    5123 -> {
                        val v = (bin.getShort(p).toInt() and 0xFFFF).toFloat()
                        if (normalized) v / 65535f else v
                    }
                    5122 -> {
                        val v = bin.getShort(p).toFloat()
                        if (normalized) kotlin.math.max(v / 32767f, -1f) else v
                    }
                    else -> bin.getFloat(p)
                }
            }
        }
        return out
    }

    private fun readIndexAccessor(
        bin: ByteBuffer,
        bufferViews: JSONArray,
        accessors: JSONArray,
        accIdx: Int
    ): IntArray {
        val acc = accessors.getJSONObject(accIdx)
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOff = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val elemSize = when (compType) {
            5121 -> 1 // UNSIGNED_BYTE
            5123 -> 2 // UNSIGNED_SHORT
            5125 -> 4 // UNSIGNED_INT
            else -> throw IllegalArgumentException("Unsupported index componentType: $compType")
        }
        val stride = bv.optInt("byteStride", elemSize)
        val out = IntArray(count)
        for (i in 0 until count) {
            val off = baseOff + i * stride
            out[i] = when (compType) {
                5121 -> bin.get(off).toInt() and 0xFF
                5123 -> bin.getShort(off).toInt() and 0xFFFF
                else -> bin.getInt(off)
            }
        }
        return out
    }

    private fun computeNormals(positions: FloatArray, indices: IntArray): FloatArray {
        val normals = FloatArray(positions.size)
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t] * 3
            val i1 = indices[t + 1] * 3
            val i2 = indices[t + 2] * 3
            val e1x = positions[i1] - positions[i0]
            val e1y = positions[i1 + 1] - positions[i0 + 1]
            val e1z = positions[i1 + 2] - positions[i0 + 2]
            val e2x = positions[i2] - positions[i0]
            val e2y = positions[i2 + 1] - positions[i0 + 1]
            val e2z = positions[i2 + 2] - positions[i0 + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            for (idx in intArrayOf(i0, i1, i2)) {
                normals[idx] += nx
                normals[idx + 1] += ny
                normals[idx + 2] += nz
            }
            t += 3
        }
        var v = 0
        while (v + 2 < normals.size) {
            val l = sqrt(normals[v] * normals[v] + normals[v + 1] * normals[v + 1] + normals[v + 2] * normals[v + 2])
            if (l > 1e-6f) {
                normals[v] /= l; normals[v + 1] /= l; normals[v + 2] /= l
            } else {
                normals[v + 1] = 1f
            }
            v += 3
        }
        return normals
    }

    private fun decomposeMatrix(mArr: JSONArray, tOut: FloatArray, rOut: FloatArray, sOut: FloatArray) {
        val m = FloatArray(16) { mArr.getDouble(it).toFloat() }
        tOut[0] = m[12]; tOut[1] = m[13]; tOut[2] = m[14]
        var sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
        val det = m[0] * (m[5] * m[10] - m[6] * m[9]) -
            m[4] * (m[1] * m[10] - m[2] * m[9]) +
            m[8] * (m[1] * m[6] - m[2] * m[5])
        if (det < 0f) sx = -sx
        sOut[0] = if (sx != 0f) sx else 1f
        sOut[1] = if (sy != 0f) sy else 1f
        sOut[2] = if (sz != 0f) sz else 1f

        val r00 = m[0] / sOut[0]; val r10 = m[1] / sOut[0]; val r20 = m[2] / sOut[0]
        val r01 = m[4] / sOut[1]; val r11 = m[5] / sOut[1]; val r21 = m[6] / sOut[1]
        val r02 = m[8] / sOut[2]; val r12 = m[9] / sOut[2]; val r22 = m[10] / sOut[2]
        val trace = r00 + r11 + r22
        if (trace > 0f) {
            val s = 0.5f / sqrt(trace + 1f)
            rOut[3] = 0.25f / s
            rOut[0] = (r21 - r12) * s
            rOut[1] = (r02 - r20) * s
            rOut[2] = (r10 - r01) * s
        } else if (r00 > r11 && r00 > r22) {
            val s = 2f * sqrt(1f + r00 - r11 - r22)
            rOut[3] = (r21 - r12) / s
            rOut[0] = 0.25f * s
            rOut[1] = (r01 + r10) / s
            rOut[2] = (r02 + r20) / s
        } else if (r11 > r22) {
            val s = 2f * sqrt(1f + r11 - r00 - r22)
            rOut[3] = (r02 - r20) / s
            rOut[0] = (r01 + r10) / s
            rOut[1] = 0.25f * s
            rOut[2] = (r12 + r21) / s
        } else {
            val s = 2f * sqrt(1f + r22 - r00 - r11)
            rOut[3] = (r10 - r01) / s
            rOut[0] = (r02 + r20) / s
            rOut[1] = (r12 + r21) / s
            rOut[2] = 0.25f * s
        }
    }
}

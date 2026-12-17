package com.example.shutoku

import android.opengl.GLES30
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Компактный индексный меш OpenGL ES 3.0:
 * вершина = pos(3) + normal(3) + uv(2) = 32 байта + индексный буфер (GL_UNSIGNED_INT).
 */
class IndexedMesh(vertices: FloatArray, indices: IntArray) {
    private var vao: Int = 0
    private var vbo: Int = 0
    private var ibo: Int = 0
    val indexCount: Int = indices.size
    val centerX: Float
    val centerY: Float
    val centerZ: Float
    val boundRadius: Float

    init {
        var mnX = Float.POSITIVE_INFINITY
        var mnY = Float.POSITIVE_INFINITY
        var mnZ = Float.POSITIVE_INFINITY
        var mxX = Float.NEGATIVE_INFINITY
        var mxY = Float.NEGATIVE_INFINITY
        var mxZ = Float.NEGATIVE_INFINITY
        var vi = 0
        while (vi + 2 < vertices.size) {
            val vx = vertices[vi]
            val vy = vertices[vi + 1]
            val vz = vertices[vi + 2]
            if (vx < mnX) mnX = vx; if (vx > mxX) mxX = vx
            if (vy < mnY) mnY = vy; if (vy > mxY) mxY = vy
            if (vz < mnZ) mnZ = vz; if (vz > mxZ) mxZ = vz
            vi += 8
        }
        if (mnX <= mxX) {
            centerX = 0.5f * (mnX + mxX)
            centerY = 0.5f * (mnY + mxY)
            centerZ = 0.5f * (mnZ + mxZ)
            val hx = 0.5f * (mxX - mnX)
            val hy = 0.5f * (mxY - mnY)
            val hz = 0.5f * (mxZ - mnZ)
            boundRadius = kotlin.math.sqrt(hx * hx + hy * hy + hz * hz)
        } else {
            centerX = 0f; centerY = 0f; centerZ = 0f
            boundRadius = 0f
        }
        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]
        GLES30.glBindVertexArray(vao)

        val bufs = IntArray(2)
        GLES30.glGenBuffers(2, bufs, 0)
        vbo = bufs[0]
        ibo = bufs[1]

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val vBuf = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vBuf.put(vertices).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        val iBuf = ByteBuffer.allocateDirect(indices.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
        iBuf.put(indices).position(0)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, iBuf, GLES30.GL_STATIC_DRAW)

        val stride = 32
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)

        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        if (vao == 0 || indexCount <= 0) return
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
    }

    fun release() {
        if (vao != 0) {
            val vaos = intArrayOf(vao)
            GLES30.glDeleteVertexArrays(1, vaos, 0)
            vao = 0
        }
        if (vbo != 0 || ibo != 0) {
            val bufs = intArrayOf(vbo, ibo)
            GLES30.glDeleteBuffers(2, bufs, 0)
            vbo = 0
            ibo = 0
        }
    }
}

class MaterialRuntime(
    val name: String,
    var textureId: Int,
    var hasTexture: Boolean,
    val baseColor: FloatArray = floatArrayOf(1f, 1f, 1f),
    var opacity: Float = 1f,
    var metallic: Float = 0f,
    var roughness: Float = 0.5f,
    var clearcoat: Float = 0f,
    val emissiveColor: FloatArray = floatArrayOf(0f, 0f, 0f),
    var emissiveStrength: Float = 0f,
    var alphaMode: AlphaMode = AlphaMode.OPAQUE,
    var alphaCutoff: Float = 0.5f,
    var doubleSided: Boolean = false,
    var ignoreTextureAlpha: Boolean = true,
    var unlitNightMix: Float = 0f,
    // Полные PBR-карты glTF 2.0 (0 = не используется, без фиктивных текстур)
    var metallicRoughnessTexId: Int = 0,
    var hasMetallicRoughnessTex: Boolean = false,
    var normalTexId: Int = 0,
    var hasNormalTex: Boolean = false,
    var normalScale: Float = 1.0f,
    var occlusionTexId: Int = 0,
    var hasOcclusionTex: Boolean = false,
    var occlusionStrength: Float = 1.0f,
    var emissiveTexId: Int = 0,
    var hasEmissiveTex: Boolean = false,
    // KHR_materials_clearcoat
    var clearcoatRoughness: Float = 0.08f,
    var clearcoatRoughnessTexId: Int = 0,
    var hasClearcoatRoughnessTex: Boolean = false,
    var clearcoatUvScaleX: Float = 1.0f,
    var clearcoatUvScaleY: Float = 1.0f,
    // Масштаб тайлинга детальных карт Metallic-Roughness и Normal (4.0 для микро-зерна автокраски)
    var detailUvScale: Float = 1.0f,
    // Явный признак автокраски кузова (чтобы не путать с карбоном и суппортами)
    var isCarPaint: Boolean = false,
    // Класс автомобильного материала: 0 = стандартный PBR, 1 = автокраска+лак, 2 = стекло/линза, 3 = резина, 4 = металл/хром, 5 = оптика фар/фонарей, 6 = сатиновый пластик/обвес
    var materialClass: Int = 0,
    // Приоритет слоя прозрачности (0 = салон/стёкла кабины, 1 = внешние колпаки фар/фонарей, 2 = светящиеся линзы)
    var transparentLayer: Int = 0
)

class RenderPart(
    val mesh: IndexedMesh,
    val material: MaterialRuntime
)

class DrawItem(
    val node: SceneNode,
    val part: RenderPart
)

/**
 * Иерархический узел 3D-сцены без аллокаций в игровом цикле.
 * Порядок локальных поворотов: T * Ry(rotY) * Rx(rotX) * Rz(rotZ) * S.
 */
class SceneNode(val name: String) {
    var parent: SceneNode? = null
        private set
    val children = ArrayList<SceneNode>()
    val parts = ArrayList<RenderPart>()

    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f

    var rotX: Float = 0f // градусы (pitch / wheel spin)
    var rotY: Float = 0f // градусы (yaw / wheel steer)
    var rotZ: Float = 0f // градусы (roll / wheel camber)

    var scaleX: Float = 1f
    var scaleY: Float = 1f
    var scaleZ: Float = 1f

    var visible: Boolean = true
    var emissiveBoost: Float = 0f
    val emissiveBoostColor = floatArrayOf(0f, 0f, 0f)
    // Кэшированный множитель свечения для оптики (без аллокаций String.uppercase() каждый кадр)
    val emissiveLensScale: Float = run {
        val u = name.uppercase()
        when {
            u.contains("GLASSLIGHT") || u.contains("HEADLIGHT_LENS") -> 0.14f
            u.contains("PLATE_LAMP") -> 0.38f
            else -> 1.0f
        }
    }

    private val localMatrix = FloatArray(16)
    val worldMatrix = FloatArray(16)
    private var dirty: Boolean = true

    init {
        Matrix.setIdentityM(localMatrix, 0)
        Matrix.setIdentityM(worldMatrix, 0)
    }

    fun setPosition(x: Float, y: Float, z: Float) {
        if (posX != x || posY != y || posZ != z) {
            posX = x; posY = y; posZ = z
            dirty = true
        }
    }

    fun setRotationDeg(rx: Float, ry: Float, rz: Float) {
        if (rotX != rx || rotY != ry || rotZ != rz) {
            rotX = rx; rotY = ry; rotZ = rz
            dirty = true
        }
    }

    fun addChild(child: SceneNode): SceneNode {
        child.parent = this
        children.add(child)
        child.dirty = true
        return child
    }

    fun addPart(mesh: IndexedMesh, material: MaterialRuntime) {
        parts.add(RenderPart(mesh, material))
    }

    fun updateWorldMatrices(parentWorld: FloatArray? = null, parentDirty: Boolean = false) {
        val needUpdate = dirty || parentDirty
        if (dirty) {
            Matrix.setIdentityM(localMatrix, 0)
            if (posX != 0f || posY != 0f || posZ != 0f) {
                Matrix.translateM(localMatrix, 0, posX, posY, posZ)
            }
            if (rotY != 0f) Matrix.rotateM(localMatrix, 0, rotY, 0f, 1f, 0f)
            if (rotX != 0f) Matrix.rotateM(localMatrix, 0, rotX, 1f, 0f, 0f)
            if (rotZ != 0f) Matrix.rotateM(localMatrix, 0, rotZ, 0f, 0f, 1f)
            if (scaleX != 1f || scaleY != 1f || scaleZ != 1f) {
                Matrix.scaleM(localMatrix, 0, scaleX, scaleY, scaleZ)
            }
            dirty = false
        }
        if (needUpdate) {
            if (parentWorld == null) {
                System.arraycopy(localMatrix, 0, worldMatrix, 0, 16)
            } else {
                Matrix.multiplyMM(worldMatrix, 0, parentWorld, 0, localMatrix, 0)
            }
        }
        for (i in 0 until children.size) {
            children[i].updateWorldMatrices(worldMatrix, needUpdate)
        }
    }

    fun buildDrawLists(opaqueOut: MutableList<DrawItem>, transparentOut: MutableList<DrawItem>) {
        if (!visible) return
        for (i in 0 until parts.size) {
            val part = parts[i]
            val item = DrawItem(this, part)
            if (part.material.alphaMode == AlphaMode.BLEND) {
                transparentOut.add(item)
            } else {
                opaqueOut.add(item)
            }
        }
        for (i in 0 until children.size) {
            children[i].buildDrawLists(opaqueOut, transparentOut)
        }
    }

    fun releaseMeshes() {
        for (i in 0 until parts.size) parts[i].mesh.release()
        for (i in 0 until children.size) children[i].releaseMeshes()
    }
}

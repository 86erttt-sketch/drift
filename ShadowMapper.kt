package com.example.shutoku

import android.opengl.GLES30
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Реальная карта теней OpenGL ES 3.0 (Depth FBO 512 / 1024 / 2048px):
 * - Аппаратная фильтрация sampler2DShadow (GL_LINEAR + GL_COMPARE_REF_TO_TEXTURE + GL_LEQUAL):
 *   бесплатный 2x2 hardware PCF на каждую выборку даёт мягкие края без зерна при меньшем числе выборок
 * - Плотный каскад вокруг автомобиля (32м MED / 28м HIGH / 24м ULTRA) и узкий диапазон глубины (4..96м)
 * - Texel snapping в пространстве света полностью убирает мерцание краёв теней в движении
 * - Вспомогательная 1x1 depth-compare заглушка гарантирует валидную привязку sampler2DShadow даже на LOW
 */
class ShadowMapper {
    private var fbo = 0
    var depthTexId = 0
        private set
    private var dummyDepthTexId = 0
    var mapSize = 0
        private set
    var currentExtent = 28f
        private set
    var ready = false
        private set

    val bindTexId: Int
        get() = if (ready && depthTexId != 0) depthTexId else dummyDepthTexId

    private var depthProg = 0
    private var uLightVP = 0
    private var uModel = 0

    val lightVP = FloatArray(16)
    private val lightView = FloatArray(16)
    private val lightProj = FloatArray(16)
    private val identityMat = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    val texelUv: Float get() = if (ready && mapSize > 0) 1f / mapSize else 0f
    val texelMeters: Float get() = 2f * currentExtent * texelUv
    private val invDepthOnly = intArrayOf(GLES30.GL_DEPTH_ATTACHMENT)

    // Единое направление ночного света (синхронизировано с skyFS, worldFS и modelFS)
    private val lightDirX = -0.36f
    private val lightDirY = 0.72f
    private val lightDirZ = 0.59f

    private val depthVS = """#version 300 es
uniform mat4 uLightVP;
uniform mat4 uModel;
layout(location = 0) in vec3 aPos;
void main() {
    gl_Position = uLightVP * (uModel * vec4(aPos, 1.0));
}
"""

    private val depthFS = """#version 300 es
precision mediump float;
void main() {
    // Записывается только глубина в Depth24 FBO
}
"""

    /**
     * Сброс устаревших OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*).
     */
    fun resetGlHandles() {
        fbo = 0
        depthTexId = 0
        dummyDepthTexId = 0
        mapSize = 0
        ready = false
        depthProg = 0
        uLightVP = 0
        uModel = 0
    }

    fun init(linkProgram: (String, String) -> Int) {
        resetGlHandles()
        depthProg = linkProgram(depthVS, depthFS)
        uLightVP = GLES30.glGetUniformLocation(depthProg, "uLightVP")
        uModel = GLES30.glGetUniformLocation(depthProg, "uModel")
        createDummyDepthTexture()
    }

    private fun createDummyDepthTexture() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) return
        val buf = ByteBuffer.allocateDirect(2).order(ByteOrder.nativeOrder()).asShortBuffer()
        buf.put(0xFFFF.toShort()).position(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT16,
            1, 1, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_SHORT, buf
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        dummyDepthTexId = id
    }

    fun ensureSize(desiredSize: Int) {
        if (desiredSize <= 0 || depthProg == 0) {
            releaseTargets()
            return
        }
        if (desiredSize == mapSize && ready && fbo != 0 && depthTexId != 0) return
        releaseTargets()

        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        fbo = fbos[0]

        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        depthTexId = texs[0]
        if (fbo == 0 || depthTexId == 0) {
            releaseTargets()
            return
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24,
            desiredSize, desiredSize, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null as java.nio.Buffer?
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT,
            GLES30.GL_TEXTURE_2D, depthTexId, 0
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        if (status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            mapSize = desiredSize
            ready = true
        } else {
            releaseTargets()
        }
    }

    /** Обновляет ортографическую матрицу света вокруг центра сцены с точной привязкой к текселям. */
    fun updateLightMatrix(centerX: Float, centerZ: Float, orthoHalfExtent: Float, centerY: Float = 0f) {
        if (!ready || mapSize <= 0 || orthoHalfExtent <= 0f) return
        currentExtent = orthoHalfExtent
        // Постоянный базис света. При больших мировых координатах вычитание
        // двух близких позиций камеры в setLookAtM вызывало дрожание направления.
        val dist = 48f
        Matrix.setLookAtM(lightView, 0, 0f, 0f, 0f, -lightDirX, -lightDirY, -lightDirZ, 0f, 1f, 0f)
        val step = texelMeters
        val sx = lightView[0] * centerX + lightView[4] * centerY + lightView[8] * centerZ
        val sy = lightView[1] * centerX + lightView[5] * centerY + lightView[9] * centerZ
        val sz = lightView[2] * centerX + lightView[6] * centerY + lightView[10] * centerZ
        lightView[12] = -floor(sx / step + 0.5f) * step
        lightView[13] = -floor(sy / step + 0.5f) * step
        lightView[14] = -dist - sz
        Matrix.orthoM(
            lightProj, 0,
            -orthoHalfExtent, orthoHalfExtent,
            -orthoHalfExtent, orthoHalfExtent,
            4f, 96f
        )
        Matrix.multiplyMM(lightVP, 0, lightProj, 0, lightView, 0)
    }

    fun beginShadowPass() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, invDepthOnly, 0)
        GLES30.glViewport(0, 0, mapSize, mapSize)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        // Точный polygonOffset сохраняет тонкие тени деталей кузова (спойлер, зеркала, арки) без shadow acne
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(0.80f, 1.15f)

        GLES30.glUseProgram(depthProg)
        GLES30.glUniformMatrix4fv(uLightVP, 1, false, lightVP, 0)
        GLES30.glUniformMatrix4fv(uModel, 1, false, identityMat, 0)
    }

    fun setModelMatrix(mat: FloatArray) {
        GLES30.glUniformMatrix4fv(uModel, 1, false, mat, 0)
    }

    fun setIdentityModel() {
        GLES30.glUniformMatrix4fv(uModel, 1, false, identityMat, 0)
    }

    fun endShadowPass() {
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    fun releaseTargets() {
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (depthTexId != 0) GLES30.glDeleteTextures(1, intArrayOf(depthTexId), 0)
        fbo = 0
        depthTexId = 0
        mapSize = 0
        ready = false
    }
}

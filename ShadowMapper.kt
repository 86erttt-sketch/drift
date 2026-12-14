package com.example.shutoku

import android.opengl.GLES30
import android.opengl.Matrix
import kotlin.math.floor

/**
 * Реальная карта теней OpenGL ES 3.0 (Depth FBO 512 / 1024 / 2048px):
 * - Динамически следует за Silvia S15 (зона покрытия 76м x 76м) с привязкой к текселям (texel snapping),
 *   что полностью исключает мерцание краёв теней при движении
 * - Использует GL_DEPTH_COMPONENT24 + GL_NEAREST (100% совместимость со всеми Adreno/Mali GPU),
 *   а мягкость краёв формируется 3x3 PCF-фильтрацией в фрагментных шейдерах
 */
class ShadowMapper {
    private var fbo = 0
    var depthTexId = 0
        private set
    var mapSize = 0
        private set
    var ready = false
        private set

    private var depthProg = 0
    private var uLightVP = 0
    private var uModel = 0

    val lightVP = FloatArray(16)
    private val lightView = FloatArray(16)
    private val lightProj = FloatArray(16)
    private val identityMat = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val tmpVec = FloatArray(4)

    // Направление главного ночного света (высокий наклонный свет луны/городского неба — выразительные тени!)
    private val lightDirX = -0.34f
    private val lightDirY = 0.78f
    private val lightDirZ = 0.52f
    private val orthoHalfExtent = 38.0f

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
    // Записывается только буфер глубины
}
"""

    fun init(linkProgram: (String, String) -> Int) {
        depthProg = linkProgram(depthVS, depthFS)
        uLightVP = GLES30.glGetUniformLocation(depthProg, "uLightVP")
        uModel = GLES30.glGetUniformLocation(depthProg, "uModel")
    }

    fun ensureSize(desiredSize: Int) {
        if (desiredSize <= 0) {
            releaseTargets()
            return
        }
        if (desiredSize == mapSize && ready) return
        releaseTargets()

        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        fbo = fbos[0]

        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        depthTexId = texs[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24,
            desiredSize, desiredSize, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null as java.nio.Buffer?
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_NONE)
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

    /** Обновляет матрицу света вокруг центра зоны перед машиной с привязкой к сетке текселей. */
    fun updateLightMatrix(centerX: Float, centerZ: Float) {
        if (!ready || mapSize <= 0) return
        val dist = 62f
        val eyeX = centerX + lightDirX * dist
        val eyeY = lightDirY * dist
        val eyeZ = centerZ + lightDirZ * dist

        Matrix.setLookAtM(lightView, 0, eyeX, eyeY, eyeZ, centerX, 0f, centerZ, 0f, 1f, 0f)
        Matrix.orthoM(
            lightProj, 0,
            -orthoHalfExtent, orthoHalfExtent,
            -orthoHalfExtent, orthoHalfExtent,
            4f, 138f
        )
        Matrix.multiplyMM(lightVP, 0, lightProj, 0, lightView, 0)

        // Texel snapping в NDC-пространстве карты теней (убирает дрожание пикселей тени на асфальте)
        tmpVec[0] = 0f; tmpVec[1] = 0f; tmpVec[2] = 0f; tmpVec[3] = 1f
        Matrix.multiplyMV(tmpVec, 0, lightVP, 0, tmpVec, 0)
        val halfTex = mapSize * 0.5f
        val sx = tmpVec[0] * halfTex
        val sy = tmpVec[1] * halfTex
        val offX = (floor(sx + 0.5f) - sx) / halfTex
        val offY = (floor(sy + 0.5f) - sy) / halfTex
        lightVP[12] += offX
        lightVP[13] += offY
    }

    fun beginShadowPass() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, mapSize, mapSize)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(2.0f, 4.0f)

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

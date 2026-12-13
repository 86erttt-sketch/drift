package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Конвейер постобработки OpenGL ES 3.0:
 * - Offscreen scene FBO (автоматически пробует HDR GL_RGBA16F, при отсутствии расширения падает на GL_RGBA8)
 * - 1/4-resolution Bright Pass Extract -> Separable Gaussian Blur -> Bloom Composite
 * - ACES Filmic Tone Mapping, ночная виньетка и лёгкое ощущение скорости
 * - Полностью отключаемый через GraphicsSettings
 */
class PostProcessor {
    private var quadVao = 0
    private var quadVbo = 0

    private var brightProg = 0
    private var uBrightScene = 0
    private var uBrightThreshold = 0

    private var blurProg = 0
    private var uBlurTex = 0
    private var uBlurDir = 0

    private var compProg = 0
    private var uCompScene = 0
    private var uCompBloom = 0
    private var uCompBloomStr = 0
    private var uCompSpeedFx = 0

    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneDepthRb = 0

    private var bloomFboA = 0
    private var bloomTexA = 0
    private var bloomFboB = 0
    private var bloomTexB = 0

    private var width = 0
    private var height = 0
    private var bloomW = 0
    private var bloomH = 0

    var ready: Boolean = false
        private set
    var isHdrFbo: Boolean = false
        private set

    private val quadVS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    private val brightFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uScene;
uniform float uThreshold;
out vec4 outColor;
void main() {
    vec3 c = texture(uScene, vUv).rgb;
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float soft = smoothstep(uThreshold * 0.72, uThreshold * 1.45, lum);
    vec3 bright = c * soft * clamp((lum - uThreshold * 0.50) * 1.25, 0.0, 3.2);
    outColor = vec4(bright, 1.0);
}
"""

    private val blurFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uDir;
out vec4 outColor;
void main() {
    vec3 sum = texture(uTex, vUv).rgb * 0.227027;
    sum += texture(uTex, vUv + uDir * 1.384615).rgb * 0.316216;
    sum += texture(uTex, vUv - uDir * 1.384615).rgb * 0.316216;
    sum += texture(uTex, vUv + uDir * 3.230769).rgb * 0.070270;
    sum += texture(uTex, vUv - uDir * 3.230769).rgb * 0.070270;
    outColor = vec4(sum, 1.0);
}
"""

    private val compFS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uScene;
uniform sampler2D uBloom;
uniform float uBloomStr;
uniform float uSpeedFx;
out vec4 outColor;

vec3 acesFilm(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

void main() {
    vec2 fromCenter = vUv - vec2(0.5);
    float dist = length(fromCenter);

    vec3 sceneCol;
    if (uSpeedFx > 0.02) {
        vec2 dir = fromCenter * (uSpeedFx * dist * 0.018);
        vec3 s0 = texture(uScene, vUv).rgb;
        vec3 s1 = texture(uScene, vUv - dir).rgb;
        vec3 s2 = texture(uScene, vUv - dir * 2.0).rgb;
        sceneCol = s0 * 0.56 + s1 * 0.28 + s2 * 0.16;
        float chroma = uSpeedFx * dist * dist * 0.006;
        sceneCol.r = mix(sceneCol.r, texture(uScene, vUv + fromCenter * chroma).r, 0.45);
        sceneCol.b = mix(sceneCol.b, texture(uScene, vUv - fromCenter * chroma).b, 0.45);
    } else {
        sceneCol = texture(uScene, vUv).rgb;
    }

    vec3 bloomCol = texture(uBloom, vUv).rgb;
    vec3 col = sceneCol + bloomCol * uBloomStr;

    col = acesFilm(col * 1.06);
    float vig = 1.0 - smoothstep(0.45, 0.98, dist) * (0.26 + uSpeedFx * 0.14);
    col *= vig;

    col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    outColor = vec4(col, 1.0);
}
"""

    fun init(linkProgram: (String, String) -> Int) {
        releaseTargets()
        brightProg = linkProgram(quadVS, brightFS)
        uBrightScene = GLES30.glGetUniformLocation(brightProg, "uScene")
        uBrightThreshold = GLES30.glGetUniformLocation(brightProg, "uThreshold")

        blurProg = linkProgram(quadVS, blurFS)
        uBlurTex = GLES30.glGetUniformLocation(blurProg, "uTex")
        uBlurDir = GLES30.glGetUniformLocation(blurProg, "uDir")

        compProg = linkProgram(quadVS, compFS)
        uCompScene = GLES30.glGetUniformLocation(compProg, "uScene")
        uCompBloom = GLES30.glGetUniformLocation(compProg, "uBloom")
        uCompBloomStr = GLES30.glGetUniformLocation(compProg, "uBloomStr")
        uCompSpeedFx = GLES30.glGetUniformLocation(compProg, "uSpeedFx")

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        quadVao = vaos[0]
        GLES30.glBindVertexArray(quadVao)
        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVbo = vbos[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        val tri = floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)
        val fb = ByteBuffer.allocateDirect(tri.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(tri).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, tri.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)
    }

    fun resize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == width && h == height && ready) return
        releaseTargets()
        width = w
        height = h
        bloomW = max(64, w / 4)
        bloomH = max(64, h / 4)

        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        val tryFloat = ext.contains("EXT_color_buffer_float") || ext.contains("EXT_color_buffer_half_float")

        ready = if (tryFloat && createAllFbos(useFloat = true)) {
            isHdrFbo = true
            true
        } else if (createAllFbos(useFloat = false)) {
            isHdrFbo = false
            true
        } else {
            releaseTargets()
            false
        }
    }

    private fun createColorTex(w: Int, h: Int, useFloat: Boolean): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        val internalFmt = if (useFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8
        val dataType = if (useFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, GLES30.GL_RGBA, dataType, null as java.nio.Buffer?)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return id
    }

    private fun createAllFbos(useFloat: Boolean): Boolean {
        val fbos = IntArray(3)
        GLES30.glGenFramebuffers(3, fbos, 0)
        sceneFbo = fbos[0]; bloomFboA = fbos[1]; bloomFboB = fbos[2]

        sceneColorTex = createColorTex(width, height, useFloat)
        val rbs = IntArray(1)
        GLES30.glGenRenderbuffers(1, rbs, 0)
        sceneDepthRb = rbs[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, sceneDepthRb)
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, sceneColorTex, 0)
        GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, sceneDepthRb)
        val okScene = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE

        bloomTexA = createColorTex(bloomW, bloomH, useFloat)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFboA)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, bloomTexA, 0)
        val okA = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE

        bloomTexB = createColorTex(bloomW, bloomH, useFloat)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFboB)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, bloomTexB, 0)
        val okB = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return okScene && okA && okB
    }

    fun beginScene() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo)
        GLES30.glViewport(0, 0, width, height)
    }

    fun endSceneAndPresent(bloomStrength: Float, speedFx: Float) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(quadVao)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFboA)
        GLES30.glViewport(0, 0, bloomW, bloomH)
        GLES30.glUseProgram(brightProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneColorTex)
        GLES30.glUniform1i(uBrightScene, 0)
        GLES30.glUniform1f(uBrightThreshold, if (isHdrFbo) 0.92f else 0.68f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        GLES30.glUseProgram(blurProg)
        GLES30.glUniform1i(uBlurTex, 0)
        val invW = 1f / bloomW
        val invH = 1f / bloomH

        for (iter in 0 until 2) {
            val spread = if (iter == 0) 1.0f else 1.85f
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFboB)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexA)
            GLES30.glUniform2f(uBlurDir, invW * spread, 0f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFboA)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexB)
            GLES30.glUniform2f(uBlurDir, 0f, invH * spread)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(compProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneColorTex)
        GLES30.glUniform1i(uCompScene, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexA)
        GLES30.glUniform1i(uCompBloom, 1)
        GLES30.glUniform1f(uCompBloomStr, bloomStrength)
        GLES30.glUniform1f(uCompSpeedFx, speedFx)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun releaseTargets() {
        val fbos = intArrayOf(sceneFbo, bloomFboA, bloomFboB).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES30.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = intArrayOf(sceneColorTex, bloomTexA, bloomTexB).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES30.glDeleteTextures(texs.size, texs, 0)
        if (sceneDepthRb != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        sceneFbo = 0; bloomFboA = 0; bloomFboB = 0
        sceneColorTex = 0; bloomTexA = 0; bloomTexB = 0
        sceneDepthRb = 0
        ready = false
    }
}

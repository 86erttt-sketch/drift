package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Чистый конвейер постобработки OpenGL ES 3.0 (без паразитных полос и пересветов):
 * - HIGH: 1/4-res bloom, 2 прохода размытия Гаусса
 * - ULTRA: 1/2-res bloom, 3 прохода размытия Гаусса (чистый мягкий ореол без полосатости)
 * - Строгий порог яркости (1.22 HDR / 0.90 LDR) с мягким коленом: горят только реальные лампы, фары, стопы и неон
 * - Filmic ACES Tone Mapping с сохранением читаемости в тёмных участках ночной сцены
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
    private var uCompSharpen = 0
    private var uCompTexelSize = 0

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
    private var currentHalfRes = false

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
    // Защита от NaN/Inf и пересвеченных пиков (clamp до 6.0)
    c = clamp(c, vec3(0.0), vec3(6.0));
    float lum = max(max(c.r, c.g), c.b) * 0.40 + dot(c, vec3(0.2126, 0.7152, 0.0722)) * 0.60;
    float excess = max(lum - uThreshold, 0.0);
    float contrib = excess / (excess + 0.65);
    vec3 bright = c * contrib * min(excess * 1.15, 1.85);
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
uniform float uSharpen;
uniform vec2 uTexelSize;
out vec4 outColor;

vec3 acesFilmicBalanced(vec3 x) {
    // Мягкий подъём глубоких теней сохраняет рельеф бетона, фасадов и колёсных арок в темноте
    vec3 lifted = x + vec3(0.0065) * (1.0 - exp(-x * 14.0));
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((lifted * (a * lifted + b)) / (lifted * (c * lifted + d) + e), 0.0, 1.0);
}

void main() {
    vec2 fromCenter = vUv - vec2(0.5);
    float dist = length(fromCenter);

    vec3 sceneCol;
    if (uSpeedFx > 0.02) {
        vec2 dir = fromCenter * (uSpeedFx * dist * 0.013);
        vec3 s0 = texture(uScene, vUv).rgb;
        vec3 s1 = texture(uScene, vUv - dir).rgb;
        vec3 s2 = texture(uScene, vUv - dir * 2.0).rgb;
        sceneCol = s0 * 0.62 + s1 * 0.25 + s2 * 0.13;
    } else {
        sceneCol = texture(uScene, vUv).rgb;
        // Лёгкая контрастная резкость (CAS-lite) подчёркивает фактуру асфальта, трещины и грани кузова
        if (uSharpen > 0.01) {
            vec3 nN = texture(uScene, vUv + vec2(0.0, uTexelSize.y)).rgb;
            vec3 nS = texture(uScene, vUv - vec2(0.0, uTexelSize.y)).rgb;
            vec3 nE = texture(uScene, vUv + vec2(uTexelSize.x, 0.0)).rgb;
            vec3 nW = texture(uScene, vUv - vec2(uTexelSize.x, 0.0)).rgb;
            vec3 blurCross = (nN + nS + nE + nW) * 0.25;
            vec3 highFreq = clamp(sceneCol - blurCross, vec3(-0.18), vec3(0.18));
            sceneCol = max(vec3(0.0), sceneCol + highFreq * uSharpen);
        }
    }

    vec3 bloomCol = texture(uBloom, vUv).rgb * uBloomStr;
    vec3 col = sceneCol + bloomCol;

    col = acesFilmicBalanced(col * 1.04);
    float vig = 1.0 - smoothstep(0.52, 1.06, dist) * (0.18 + uSpeedFx * 0.10);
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
        uCompSharpen = GLES30.glGetUniformLocation(compProg, "uSharpen")
        uCompTexelSize = GLES30.glGetUniformLocation(compProg, "uTexelSize")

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

    fun resize(w: Int, h: Int, halfResBloom: Boolean = currentHalfRes) {
        if (w <= 0 || h <= 0) return
        if (w == width && h == height && halfResBloom == currentHalfRes && ready) return
        releaseTargets()
        width = w
        height = h
        currentHalfRes = halfResBloom
        val div = if (halfResBloom) 2 else 4
        bloomW = max(64, w / div)
        bloomH = max(64, h / div)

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

    fun endSceneAndPresent(bloomStrength: Float, bloomPasses: Int, speedFx: Float, sharpenStrength: Float = 0f) {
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
        GLES30.glUniform1f(uBrightThreshold, if (isHdrFbo) 1.28f else 0.92f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        GLES30.glUseProgram(blurProg)
        GLES30.glUniform1i(uBlurTex, 0)
        val invW = 1f / bloomW
        val invH = 1f / bloomH

        val passes = bloomPasses.coerceIn(1, 3)
        for (iter in 0 until passes) {
            val spread = when (iter) {
                0 -> 1.0f
                1 -> 1.75f
                else -> 2.65f
            }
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
        GLES30.glUniform1f(uCompSharpen, sharpenStrength)
        GLES30.glUniform2f(uCompTexelSize, 1f / max(1, width), 1f / max(1, height))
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
